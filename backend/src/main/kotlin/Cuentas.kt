package com.logue

import io.ktor.http.*
import io.ktor.http.content.PartData
import io.ktor.http.content.forEachPart
import io.ktor.server.application.*
import io.ktor.server.plugins.ratelimit.*
import io.ktor.server.request.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import io.ktor.utils.io.toByteArray
import org.slf4j.LoggerFactory
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Clock
import java.time.Duration
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.cancellation.CancellationException

private val log = LoggerFactory.getLogger("com.logue.Cuentas")

/** Misma regla que la app (MIN_PASSWORD_LENGTH en AuthValidation.kt). */
const val MIN_PASSWORD_LENGTH = 6

/** BCrypt solo usa los primeros 72 bytes de la contraseña; más largas se rechazan para no aceptar algo que no se comprueba. */
const val MAX_PASSWORD_BYTES = 72

// ------------------------------------------------------------------------------------------
//  Validaciones (las mismas reglas que la app, pero ahora también se comprueban en el servidor)
// ------------------------------------------------------------------------------------------

fun validarContrasenaNueva(contrasena: String): String? = when {
    contrasena.length < MIN_PASSWORD_LENGTH -> "La contraseña debe tener al menos $MIN_PASSWORD_LENGTH caracteres"
    contrasena.toByteArray().size > MAX_PASSWORD_BYTES -> "La contraseña es demasiado larga"
    else -> null
}

fun validarTelefono(telefono: String): String? =
    if (telefono.length != 10 || !telefono.all { it.isDigit() }) "El teléfono debe tener 10 dígitos" else null

/** Datos personales y de domicilio. Se usa en el registro y al editar el perfil (campos `null` = sin cambio). */
fun validarDatosPersonales(nombre: String?, telefono: String?, calle: String?, colonia: String?): String? = when {
    nombre != null && nombre.isBlank() -> "Escribe tu nombre completo"
    nombre != null && nombre.length > 100 -> "El nombre es demasiado largo"
    telefono != null && validarTelefono(telefono) != null -> validarTelefono(telefono)
    calle != null && calle.isBlank() -> "Escribe la calle y el número de tu domicilio"
    calle != null && calle.length > 120 -> "La calle es demasiado larga"
    colonia != null && colonia.isBlank() -> "Escribe tu colonia o localidad"
    colonia != null && colonia.length > 120 -> "La colonia es demasiado larga"
    else -> null
}

fun validarUsuarioNuevo(usuario: String): String? = when {
    usuario.length < 4 -> "El usuario debe tener al menos 4 caracteres"
    usuario.length > 40 -> "El usuario es demasiado largo"
    usuario.any { it.isWhitespace() } -> "El usuario no puede llevar espacios"
    else -> null
}

// ------------------------------------------------------------------------------------------
//  Recuperación de contraseña (USR-12)
// ------------------------------------------------------------------------------------------

/**
 * Códigos de recuperación: 6 dígitos al azar, válidos [validity] y con [maxAttempts] intentos.
 * Se guardan en memoria: si el servidor se reinicia, el ciudadano pide un código nuevo.
 */
class RecoveryCodes(
    private val clock: Clock = Clock.systemUTC(),
    private val validity: Duration = Duration.ofMinutes(10),
    private val maxAttempts: Int = 5
) {
    private data class Entry(val code: String, val expiresAt: Long, val attempts: Int)

    private val entries = ConcurrentHashMap<String, Entry>()
    private val random = SecureRandom()

    private fun key(username: String) = username.trim().lowercase()

    /** Genera un código nuevo para la cuenta (el anterior deja de servir). */
    fun issue(username: String): String {
        val code = "%06d".format(random.nextInt(1_000_000))
        entries[key(username)] = Entry(code, clock.millis() + validity.toMillis(), 0)
        return code
    }

    /** `true` si el código es el vigente. Al acertar se consume; al fallar cuenta un intento. */
    fun verify(username: String, code: String): Boolean {
        var ok = false
        entries.computeIfPresent(key(username)) { _, entry ->
            when {
                clock.millis() > entry.expiresAt || entry.attempts >= maxAttempts -> null
                MessageDigest.isEqual(entry.code.toByteArray(), code.trim().toByteArray()) -> {
                    ok = true
                    null
                }
                else -> entry.copy(attempts = entry.attempts + 1)
            }
        }
        return ok
    }
}

/** Busca la cuenta por usuario, por teléfono de 10 dígitos o por correo verificado. */
private fun UserRepository.findByAccount(account: String): User? {
    val value = account.trim()
    if (value.isEmpty()) return null
    return find(value) ?: when {
        value.all { it.isDigit() } -> findByPhone(value)
        // Integración correo: también se puede recuperar con el correo, si ya está verificado
        '@' in value -> findByCorreo(value)?.takeIf { it.correoVerificado }
        else -> null
    }
}

// ------------------------------------------------------------------------------------------
//  Lectura del formulario multipart (registro con foto del comprobante)
// ------------------------------------------------------------------------------------------

private class Formulario(val campos: Map<String, String>, val foto: ByteArray?)

private suspend fun ApplicationCall.leerFormulario(): Formulario {
    val campos = mutableMapOf<String, String>()
    var foto: ByteArray? = null
    // formFieldLimit: igual que en /pagos-prediales, Ktor deja de leer al pasar 10 MB (StatusPages lo vuelve 413)
    receiveMultipart(formFieldLimit = MAX_FOTO_BYTES.toLong() + 1).forEachPart { part ->
        when (part) {
            is PartData.FormItem -> part.name?.let { campos[it] = part.value }
            is PartData.FileItem -> if (part.name == "foto") foto = part.provider().toByteArray()
            else -> {}
        }
        part.release()
    }
    return Formulario(campos, foto)
}

// ------------------------------------------------------------------------------------------
//  Rutas públicas: registro (USR-08, USR-10, USR-11, PRE-13) y recuperación (USR-12)
// ------------------------------------------------------------------------------------------

fun Route.cuentasPublicas(
    users: UserRepository,
    pagos: PagoStore,
    remote: RemoteCopier?,
    recovery: RecoveryCodes,
    avisos: Avisos? = null,
    verificaciones: RecoveryCodes = RecoveryCodes(),
    gestion: Gestion? = null
) {
    rateLimit(ACCOUNTS_LIMIT) {

        // POST /registro (multipart: nombre, telefono, calle, colonia, usuario, contrasena, folio opcional, foto)
        //   -> 201 + RegistroResponse (cuenta EN_REVISION) | 400 datos inválidos
        //      409 usuario o teléfono ya registrado | 413 foto muy grande | 415 no es JPEG ni PNG
        // La foto del comprobante se guarda como el primer pago predial de la cuenta (PRE-13); el delegado la valida.
        post("/registro") {
            val form = try {
                call.leerFormulario()
            } catch (e: CancellationException) {
                throw e
            } catch (e: java.io.IOException) {
                throw e // configureErrors() la convierte en 413
            } catch (e: Exception) {
                call.respond(HttpStatusCode.BadRequest, "Solicitud inválida")
                return@post
            }

            val nombre = form.campos["nombre"].orEmpty().trim()
            val telefono = form.campos["telefono"].orEmpty().trim()
            val calle = form.campos["calle"].orEmpty().trim()
            val colonia = form.campos["colonia"].orEmpty().trim()
            val usuario = form.campos["usuario"].orEmpty().trim()
            val contrasena = form.campos["contrasena"].orEmpty()
            val folio = form.campos["folio"].orEmpty().trim()
            // Opcional: si viene, se manda un código para verificarlo (servicio de correo)
            val correo = form.campos["correo"].orEmpty().trim()
            val foto = form.foto ?: ByteArray(0)

            val error = validarDatosPersonales(nombre, telefono, calle, colonia)
                ?: validarUsuarioNuevo(usuario)
                ?: validarContrasenaNueva(contrasena)
                ?: (if (correo.isNotEmpty()) validarCorreo(correo) else null)
                ?: when {
                    folio.length > 40 -> "El folio no puede pasar de 40 caracteres"
                    foto.isEmpty() -> "Adjunta tu comprobante de pago predial"
                    else -> null
                }
            if (error != null) {
                call.respond(HttpStatusCode.BadRequest, error)
                return@post
            }
            if (foto.size > MAX_FOTO_BYTES) {
                call.respond(HttpStatusCode.PayloadTooLarge, "La foto pesa más de 10 MB")
                return@post
            }
            val tipo = detectImageType(foto)
            if (tipo == null) {
                call.respond(HttpStatusCode.UnsupportedMediaType, "La foto debe ser JPEG o PNG")
                return@post
            }
            if (users.find(usuario) != null) {
                call.respond(HttpStatusCode.Conflict, "Ese usuario ya existe, elige otro")
                return@post
            }
            if (users.findByPhone(telefono) != null) {
                call.respond(HttpStatusCode.Conflict, "Ese teléfono ya tiene una cuenta")
                return@post
            }
            if (correo.isNotEmpty() && users.findByCorreo(correo) != null) {
                call.respond(HttpStatusCode.Conflict, "Ese correo ya tiene una cuenta")
                return@post
            }
            // Fase 8: el mismo comprobante (folio o foto) no se puede usar para dos cuentas
            pagos.duplicado(folio, foto)?.let {
                call.respond(HttpStatusCode.Conflict, it)
                return@post
            }

            val cuenta = User(
                username = usuario,
                passwordHash = Passwords.hash(contrasena),
                role = Roles.CIUDADANO,
                nombre = nombre,
                telefono = telefono,
                calle = calle,
                // Punto 13: el ciudadano no elige colonia; se le asigna la autorizada
                colonia = COLONIA_AUTORIZADA,
                estado = EstadoCuenta.EN_REVISION,
                correo = correo
            )
            if (!users.add(cuenta)) {
                // Otro registro con el mismo usuario llegó un instante antes
                call.respond(HttpStatusCode.Conflict, "Ese usuario ya existe, elige otro")
                return@post
            }
            if (correo.isNotEmpty()) {
                avisos?.codigoVerificacion(correo, nombre, verificaciones.issue(usuario))
            }
            val pago = pagos.save(usuario, folio, tipo, foto)
            call.copiarARemoto(pagos, remote, pago.id)
            // Fase 5: se intenta validar el recibo solo (OCR); si no, queda para el delegado
            gestion?.let { g -> kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { g.revisarRecibo(pago, foto) } }
            // Si el recibo se validó y su calle es de la lista, la cuenta ya quedó ACTIVA
            val estadoFinal = users.find(usuario)?.estado ?: EstadoCuenta.EN_REVISION
            gestion?.registrar(usuario, "REGISTRO", "USUARIO", usuario, "$nombre · $calle", despues = estadoFinal)
            if (estadoFinal == EstadoCuenta.EN_REVISION) {
                gestion?.avisar(PARA_DELEGADO, "Nueva cuenta por revisar", "$nombre ($usuario) se registró en $calle y espera que revises su comprobante.", "CUENTA")
            }
            call.respond(HttpStatusCode.Created, RegistroResponse(usuario, estadoFinal, pago.id))
        }

        // POST /recuperacion/solicitar {cuenta} -> 202 siempre (no revela si la cuenta existe) | 400 dato inválido
        post("/recuperacion/solicitar") {
            val req = try {
                call.receive<RecuperacionSolicitud>()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                call.respond(HttpStatusCode.BadRequest, "Solicitud inválida")
                return@post
            }
            val cuenta = req.cuenta.trim()
            when {
                cuenta.isEmpty() -> {
                    call.respond(HttpStatusCode.BadRequest, "Escribe tu usuario, teléfono o correo")
                    return@post
                }
                cuenta.all { it.isDigit() } && cuenta.length != 10 -> {
                    call.respond(HttpStatusCode.BadRequest, "El teléfono debe tener 10 dígitos")
                    return@post
                }
            }
            // La recuperación es solo por correo: el código llega al correo verificado de la cuenta
            val user = users.findByAccount(cuenta)
            if (user != null && user.correoVerificado && user.correo.isNotBlank() && user.estado != EstadoCuenta.INACTIVA) {
                val codigo = recovery.issue(user.username)
                avisos?.codigoRecuperacion(user, codigo)
            }
            call.respond(HttpStatusCode.Accepted, "Si la cuenta existe y tiene correo verificado, enviamos un código a ese correo")
        }

        // POST /recuperacion/confirmar {cuenta, codigo, contrasena} -> 204 contraseña cambiada | 400 código o datos inválidos
        post("/recuperacion/confirmar") {
            val req = try {
                call.receive<RecuperacionConfirmacion>()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                call.respond(HttpStatusCode.BadRequest, "Solicitud inválida")
                return@post
            }
            validarContrasenaNueva(req.contrasena)?.let {
                call.respond(HttpStatusCode.BadRequest, it)
                return@post
            }
            val user = users.findByAccount(req.cuenta)
            if (user == null || !recovery.verify(user.username, req.codigo)) {
                call.respond(HttpStatusCode.BadRequest, "Código incorrecto o vencido. Pide uno nuevo")
                return@post
            }
            users.update(user.copy(passwordHash = Passwords.hash(req.contrasena)))
            call.respond(HttpStatusCode.NoContent)
        }
    }
}

// ------------------------------------------------------------------------------------------
//  Rutas con sesión: perfil (USR-21) y activación de cuentas por el delegado (USR-11)
// ------------------------------------------------------------------------------------------

internal fun User.toPerfil() = Perfil(username, role, nombre, telefono, calle, colonia, estado, correo, correoVerificado, lat, lon)

fun Route.cuentasAutenticadas(users: UserRepository, avisos: Avisos? = null, gestion: Gestion? = null) {

    // GET /usuarios/yo -> el perfil de la cuenta del token
    get("/usuarios/yo") {
        val user = users.find(call.session.username)
        if (user == null) call.respond(HttpStatusCode.NotFound) else call.respond(user.toPerfil())
    }

    // PATCH /usuarios/yo {nombre?, telefono?, calle?, colonia?} -> 200 + Perfil | 400 datos inválidos | 409 teléfono repetido
    patch("/usuarios/yo") {
        val cambio = try {
            call.receive<PerfilCambio>()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            call.respond(HttpStatusCode.BadRequest, "Solicitud inválida")
            return@patch
        }
        val nombre = cambio.nombre?.trim()
        val telefono = cambio.telefono?.trim()
        val calle = cambio.calle?.trim()
        val colonia = cambio.colonia?.trim()
        val correo = cambio.correo?.trim()
        (validarDatosPersonales(nombre, telefono, calle, colonia)
            ?: correo?.takeIf { it.isNotEmpty() }?.let { validarCorreo(it) })?.let {
            call.respond(HttpStatusCode.BadRequest, it)
            return@patch
        }
        val actual = users.find(call.session.username)
        if (actual == null) {
            call.respond(HttpStatusCode.NotFound)
            return@patch
        }
        // Punto 13: el domicilio del ciudadano queda bloqueado una vez registrado; para cambiarlo pide
        // autorización al delegado (POST /usuarios/yo/cambio-domicilio). La colonia la asigna el sistema.
        val esCiudadano = actual.role == Roles.CIUDADANO
        if (esCiudadano && calle != null && actual.calle.isNotBlank() && !calle.equals(actual.calle, ignoreCase = true)) {
            call.respond(HttpStatusCode.Conflict, "Tu domicilio está bloqueado. Para cambiarlo usa «Solicitar cambio de domicilio» y el delegado lo autorizará")
            return@patch
        }
        if (telefono != null && telefono != actual.telefono) {
            val otro = users.findByPhone(telefono)
            if (otro != null && !otro.username.equals(actual.username, ignoreCase = true)) {
                call.respond(HttpStatusCode.Conflict, "Ese teléfono ya tiene una cuenta")
                return@patch
            }
        }
        val cambiaCorreo = correo != null && !correo.equals(actual.correo, ignoreCase = true)
        if (cambiaCorreo && correo!!.isNotEmpty()) {
            val otro = users.findByCorreo(correo)
            if (otro != null && !otro.username.equals(actual.username, ignoreCase = true)) {
                call.respond(HttpStatusCode.Conflict, "Ese correo ya tiene una cuenta")
                return@patch
            }
        }
        val nuevo = actual.copy(
            nombre = nombre ?: actual.nombre,
            telefono = telefono ?: actual.telefono,
            calle = calle ?: actual.calle,
            colonia = if (esCiudadano) COLONIA_AUTORIZADA else colonia ?: actual.colonia,
            // Un correo nuevo hay que volver a verificarlo (POST /usuarios/yo/correo/codigo)
            correo = if (cambiaCorreo) correo!! else actual.correo,
            correoVerificado = if (cambiaCorreo) false else actual.correoVerificado
        )
        users.update(nuevo)
        if (nuevo != actual) {
            fun resumen(u: User) = "${u.nombre} · ${u.telefono} · ${u.calle}${u.correo.takeIf { it.isNotBlank() }?.let { " · $it" } ?: ""}"
            gestion?.registrar(actual.username, "EDITAR_PERFIL", "USUARIO", actual.username, "Cambio de datos del perfil", resumen(actual), resumen(nuevo))
        }
        call.respond(nuevo.toPerfil())
    }

    // PATCH /usuarios/{username}/estado {estado} -> 200 + Perfil | 400 estado inválido | 403 no es delegado | 404
    // El delegado activa la cuenta cuando valida el comprobante (USR-11). La pantalla del delegado es PRE-12.
    patch("/usuarios/{username}/estado") {
        if (!call.requireRole(Roles.ADMIN)) return@patch
        val cambio = try {
            call.receive<CambioEstado>()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            call.respond(HttpStatusCode.BadRequest, "Solicitud inválida")
            return@patch
        }
        if (cambio.estado !in setOf(EstadoCuenta.ACTIVA, EstadoCuenta.EN_REVISION, EstadoCuenta.INACTIVA)) {
            call.respond(HttpStatusCode.BadRequest, "Estado no válido")
            return@patch
        }
        val objetivo = users.find(call.parameters["username"].orEmpty())
        if (objetivo == null) {
            call.respond(HttpStatusCode.NotFound)
            return@patch
        }
        val nuevo = objetivo.copy(estado = cambio.estado)
        users.update(nuevo)
        // Servicio de correo: avisar al ciudadano que ya puede entrar
        if (cambio.estado == EstadoCuenta.ACTIVA && objetivo.estado != EstadoCuenta.ACTIVA) avisos?.cuentaActivada(nuevo)
        if (objetivo.estado != nuevo.estado) {
            gestion?.registrar(call.session.username, "CAMBIAR_ESTADO", "USUARIO", objetivo.username, "Estado de la cuenta", objetivo.estado, nuevo.estado)
            when (nuevo.estado) {
                EstadoCuenta.ACTIVA -> gestion?.avisar(objetivo.username, "Tu cuenta está activa", "El delegado validó tu comprobante. Ya puedes pedir pipas.", "CUENTA")
                EstadoCuenta.INACTIVA -> gestion?.avisar(objetivo.username, "Tu cuenta se desactivó", "Comunícate con el delegado si crees que es un error.", "CUENTA")
            }
        }
        call.respond(nuevo.toPerfil())
    }
}
