package com.logue

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import org.slf4j.LoggerFactory
import java.io.File
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/*
 * GESTIÓN DEL DELEGADO (fases 3, 6, 7, 8, 9, 10 y 11 del documento):
 *
 *   Fase 3  — estadísticas por calle (zona), calculadas con los datos reales de cuentas, pagos y solicitudes.
 *   Fase 6  — respaldos automáticos (cada día) y manuales, con huella SHA-256, conservados 50 días, y
 *             restauración selectiva (solo cuentas, solo solicitudes o solo pagos) con vista previa.
 *   Fase 7  — papelera: lo que el delegado elimina no se borra; se recupera durante 50 días.
 *   Fase 9  — bitácora: quién hizo qué, cuándo, y el valor anterior y el nuevo.
 *   Fase 10 — avisos dentro de la app para el ciudadano y para el delegado.
 *   Fase 11 — tablero: el resumen de todo lo anterior en una sola llamada.
 *
 * La fase 8 (duplicados) está repartida donde se guardan las cosas: PagoStore.duplicado, Operaciones.crear
 * (una pipa activa por día y ciudadano) y los índices únicos de TablasDb.
 *
 * Todo se guarda como archivos JSON en la carpeta de datos y, si hay DATABASE_URL, también en Postgres
 * (BaseDatos.respaldar), igual que el resto del servidor: así sobrevive a los reinicios de Render.
 */

/** Días que se conservan los respaldos y lo que está en la papelera. */
const val DIAS_CONSERVACION = 50L

/** Quién recibe los avisos del delegado (cualquier cuenta ADMIN). */
const val PARA_DELEGADO = "*delegado*"

// =================================================================================================
//  Modelos (los mismos nombres existen en la app, Dtos.kt)
// =================================================================================================

@Serializable
data class RegistroBitacora(
    val id: String,
    val fecha: String,
    val usuario: String,
    val operacion: String,
    val entidad: String,
    val entidadId: String,
    val detalle: String,
    val antes: String? = null,
    val despues: String? = null,
    val resultado: String = "OK"
)

@Serializable
data class ElementoPapelera(
    val id: String,
    /** SOLICITUD, USUARIO o PAGO. */
    val tipo: String,
    val registroId: String,
    val resumen: String,
    /** El registro completo en JSON, para poder regresarlo tal cual. */
    val datos: String,
    val eliminadoPor: String,
    val eliminadoEn: String,
    val expiraEn: String
)

@Serializable
data class Notificacion(
    val id: String,
    val para: String,
    val titulo: String,
    val texto: String,
    /** SOLICITUD, CUENTA, PAGO, RESPALDO o ALERTA. */
    val tipo: String,
    val fecha: String,
    val leida: Boolean = false
)

@Serializable
data class InfoRespaldo(
    val id: String,
    val fecha: String,
    /** AUTOMATICO, MANUAL o PREVIO_RESTAURACION. */
    val tipo: String,
    /** EXITOSO o FALLIDO. */
    val estado: String,
    val creadoPor: String,
    val usuarios: Int = 0,
    val solicitudes: Int = 0,
    val pagos: Int = 0,
    val bytes: Long = 0,
    val huella: String = "",
    val mensaje: String? = null,
    val expiraEn: String
)

/** Lo que guarda un respaldo. Las fotos de los pagos no se copian (siguen en su carpeta y en Postgres). */
@Serializable
data class ContenidoRespaldo(
    val version: Int = 1,
    val fecha: String,
    val usuarios: List<User>,
    val solicitudes: List<Solicitud>,
    val pagos: List<PagoPredial>
)

@Serializable
data class CambioCategoria(
    val categoria: String,
    /** Están en el respaldo y ya no existen: se volverían a crear. */
    val faltantes: Int,
    /** Existen en los dos, pero con datos distintos. */
    val modificados: Int,
    val iguales: Int,
    /** Existen ahora pero no en el respaldo (solo la restauración completa los manda a la papelera). */
    val soloActuales: Int,
    /** Algunos ejemplos para que el delegado vea qué se va a tocar. */
    val ejemplos: List<String> = emptyList()
)

@Serializable
data class VistaRestauracion(
    val respaldo: InfoRespaldo,
    val integridadOk: Boolean,
    val modo: String,
    val categorias: List<CambioCategoria>,
    val advertencias: List<String> = emptyList()
)

@Serializable
data class PeticionRestauracion(
    val categorias: List<String>,
    /** FALTANTES, FALTANTES_Y_MODIFICADOS o COMPLETA. */
    val modo: String = MODO_FALTANTES,
    /** Debe venir en `true`: el delegado ya vio la vista previa. */
    val confirmar: Boolean = false
)

@Serializable
data class ResultadoRestauracion(
    val restaurados: Int,
    val actualizados: Int,
    val aPapelera: Int,
    val omitidos: Int,
    val respaldoPrevio: String?,
    val mensajes: List<String> = emptyList()
)

@Serializable
data class PeticionRecuperar(val ids: List<String>)

@Serializable
data class ResultadoRecuperar(val recuperados: Int, val errores: List<String> = emptyList())

@Serializable
data class EstadisticasCalle(
    val calle: String,
    val oficial: Boolean,
    val ciudadanos: Int,
    val alCorriente: Int,
    val sinPago: Int,
    /** Porcentaje de ciudadanos al corriente (0..100), o `null` si la calle no tiene ciudadanos. */
    val cumplimiento: Int?,
    val solicitudes: Int,
    val pendientes: Int,
    val atendidas: Int,
    val noEntregadas: Int,
    val canceladas: Int,
    val litrosPedidos: Int,
    val litrosEntregados: Int,
    val pagosAnio: Int,
    /** VERDE, AMARILLO, ROJO o SIN_DATOS (según los umbrales configurables). */
    val nivel: String,
    /** Trazo de la calle para el mapa: tramos de puntos [latitud, longitud]. Vacío si no tiene. */
    val trazos: List<List<List<Double>>> = emptyList()
)

@Serializable
data class Estadisticas(
    val anio: Int,
    val desde: String?,
    val hasta: String?,
    val umbralVerde: Int,
    val umbralAmarillo: Int,
    val ciudadanos: Int,
    val alCorriente: Int,
    val sinPago: Int,
    val cumplimiento: Int?,
    val solicitudes: Int,
    val pendientes: Int,
    val atendidas: Int,
    val noEntregadas: Int,
    val canceladas: Int,
    val litrosEntregados: Int,
    val calles: List<EstadisticasCalle>
)

@Serializable
data class Alerta(val texto: String, val nivel: String)

@Serializable
data class Tablero(
    val estadisticas: Estadisticas,
    val cuentasEnRevision: Int,
    val solicitudesHoy: Int,
    val sinRepartidor: Int,
    val pagosAnio: Int,
    val litrosMes: Int,
    val enPapelera: Int,
    val avisosSinLeer: Int,
    val alertas: List<Alerta>,
    val ultimos: List<RegistroBitacora>,
    val ultimoRespaldo: InfoRespaldo?
)

/**
 * Punto 13: el ciudadano pide cambiar su domicilio; el delegado lo autoriza o lo rechaza.
 * El domicilio de la cuenta no se toca hasta que se aprueba.
 */
@Serializable
data class CambioDomicilio(
    val id: String,
    val username: String,
    val nombre: String = "",
    val calleActual: String,
    val coloniaActual: String,
    val calleNueva: String,
    val coloniaNueva: String,
    val motivo: String,
    /** PENDIENTE, APROBADO o RECHAZADO. */
    val estado: String = "PENDIENTE",
    val creadoEn: String,
    val resueltoEn: String? = null,
    val resueltoPor: String? = null,
    val comentario: String? = null
)

@Serializable
data class PeticionCambioDomicilio(val calleNueva: String, val motivo: String)

@Serializable
data class ResolucionCambioDomicilio(val aprobar: Boolean, val comentario: String? = null)

/** La única colonia autorizada: el ciudadano no la elige, se le asigna. */
const val COLONIA_AUTORIZADA = "Las Camelinas"

/** Datos de la portada (públicos, sin nombres ni datos personales). */
@Serializable
data class ResumenPublico(val litrosMes: Int, val entregasMes: Int, val mes: String, val calles: Int)

const val MODO_FALTANTES = "FALTANTES"
const val MODO_FALTANTES_Y_MODIFICADOS = "FALTANTES_Y_MODIFICADOS"
const val MODO_COMPLETA = "COMPLETA"
val CATEGORIAS_RESPALDO = listOf("usuarios", "solicitudes", "pagos")

private val MESES = listOf("enero", "febrero", "marzo", "abril", "mayo", "junio", "julio", "agosto", "septiembre", "octubre", "noviembre", "diciembre")

private val ESTADOS_PENDIENTES = setOf(EstadoSolicitud.RECIBIDA, EstadoSolicitud.EN_PROCESO, EstadoSolicitud.PROGRAMADA, EstadoSolicitud.EN_CAMINO, EstadoSolicitud.EN_ATENCION)

// =================================================================================================
//  Lista guardada en un archivo JSON (y en Postgres)
// =================================================================================================

class ColeccionJson<T>(private val file: File, private val serializer: KSerializer<T>, private val maximo: Int = Int.MAX_VALUE) {
    private val json = Json { encodeDefaults = true; ignoreUnknownKeys = true }
    private val items = ArrayList<T>()
    private var cargada = false

    private fun cargar() {
        if (cargada) return
        cargada = true
        if (file.isFile) {
            runCatching { json.decodeFromString(ListSerializer(serializer), file.readText()) }.getOrNull()?.let { items.addAll(it) }
        }
    }

    @Synchronized
    fun todos(): List<T> {
        cargar()
        return items.toList()
    }

    @Synchronized
    fun agregar(item: T) {
        cargar()
        items.add(item)
        while (items.size > maximo) items.removeAt(0)
        guardar()
    }

    /** Cambia la lista y la guarda. */
    @Synchronized
    fun <R> cambiar(bloque: (MutableList<T>) -> R): R {
        cargar()
        val r = bloque(items)
        guardar()
        return r
    }

    private fun guardar() {
        file.absoluteFile.parentFile?.mkdirs()
        file.writeText(json.encodeToString(ListSerializer(serializer), items))
        BaseDatos.respaldar(file)
    }
}

// =================================================================================================
//  Gestión
// =================================================================================================

class Gestion(
    val dir: File,
    private val users: UserRepository,
    private val solicitudes: SolicitudStore,
    private val pagos: PagoStore,
    private val clock: Clock = Clock.systemUTC(),
    env: Map<String, String> = System.getenv(),
    /** OCR de los recibos de predial (Fase 5). */
    private val lector: LectorRecibos = LectorTesseract()
) {
    private val log = LoggerFactory.getLogger("Gestion")

    /** Cómo se manda por correo un aviso del delegado (lo conecta Routing.kt con el servicio de correo). */
    var correoDelegado: ((titulo: String, texto: String) -> Unit)? = null

    /** Correo «tu cuenta fue aprobada» (lo conecta Routing.kt con el servicio de correo). */
    var correoCuentaActivada: ((User) -> Unit)? = null

    /** Notificación push de cada aviso (la conecta Routing.kt con Firebase; `null` = sin push). */
    var pushAviso: ((para: String, titulo: String, texto: String) -> Unit)? = null
    private val json = Json { encodeDefaults = true; ignoreUnknownKeys = true }

    val bitacora = ColeccionJson(File(dir, "bitacora.json"), RegistroBitacora.serializer(), maximo = 5_000)
    val papelera = ColeccionJson(File(dir, "papelera.json"), ElementoPapelera.serializer())
    val notificaciones = ColeccionJson(File(dir, "notificaciones.json"), Notificacion.serializer(), maximo = 3_000)
    val respaldos = ColeccionJson(File(dir, "respaldos.json"), InfoRespaldo.serializer())
    val cambiosDomicilio = ColeccionJson(File(dir, "cambios_domicilio.json"), CambioDomicilio.serializer())
    private val carpetaRespaldos = File(dir, "respaldos")

    /** Umbrales del semáforo del mapa (variables de entorno UMBRAL_VERDE y UMBRAL_AMARILLO, en %). */
    val umbralVerde: Int = env["UMBRAL_VERDE"]?.toIntOrNull()?.coerceIn(1, 100) ?: 80
    val umbralAmarillo: Int = (env["UMBRAL_AMARILLO"]?.toIntOrNull() ?: 50).coerceIn(0, umbralVerde)

    private fun ahora(): Instant = Instant.now(clock)
    private fun hoy(): LocalDate = LocalDate.now(clock.withZone(appZone()))
    private fun nuevoId() = UUID.randomUUID().toString()

    // ---------------------------------------------------------------------------------------------
    //  Fase 9 — Bitácora
    // ---------------------------------------------------------------------------------------------

    fun registrar(
        usuario: String,
        operacion: String,
        entidad: String,
        entidadId: String,
        detalle: String,
        antes: String? = null,
        despues: String? = null,
        resultado: String = "OK"
    ) {
        try {
            bitacora.agregar(RegistroBitacora(nuevoId(), ahora().toString(), usuario, operacion, entidad, entidadId, detalle, antes, despues, resultado))
        } catch (e: Exception) {
            log.error("No se pudo escribir en la bitácora", e)
        }
    }

    /** Más recientes primero. */
    fun consultarBitacora(entidad: String? = null, usuario: String? = null, limite: Int = 200): List<RegistroBitacora> =
        bitacora.todos().asReversed()
            .filter { entidad == null || it.entidad.equals(entidad, ignoreCase = true) }
            .filter { usuario == null || it.usuario.equals(usuario, ignoreCase = true) }
            .take(limite.coerceIn(1, 1_000))

    // ---------------------------------------------------------------------------------------------
    //  Fase 10 — Avisos
    // ---------------------------------------------------------------------------------------------

    fun avisar(para: String, titulo: String, texto: String, tipo: String) {
        try {
            notificaciones.agregar(Notificacion(nuevoId(), para.trim().lowercase(), titulo, texto, tipo, ahora().toString()))
        } catch (e: Exception) {
            log.error("No se pudo guardar el aviso", e)
        }
        // Y al teléfono como notificación push, aunque la app esté cerrada (Push.kt)
        if (para != PARA_DELEGADO) {
            try {
                pushAviso?.invoke(para.trim().lowercase(), titulo, texto)
            } catch (e: Exception) {
                log.warn("No se pudo mandar la notificación push: ${e.message}")
            }
        }
        // Lo del delegado también le llega por correo (nueva cita, cuenta por revisar, entrega fallida...)
        if (para == PARA_DELEGADO) {
            try {
                correoDelegado?.invoke(titulo, texto)
            } catch (e: Exception) {
                log.warn("No se pudo mandar el correo al delegado: ${e.message}")
            }
        }
    }

    private fun destinatario(session: Session) = if (session.role == Roles.ADMIN) PARA_DELEGADO else session.username.trim().lowercase()

    fun avisosDe(session: Session): List<Notificacion> {
        val para = destinatario(session)
        return notificaciones.todos().asReversed().filter { it.para == para }.take(100)
    }

    fun marcarLeidos(session: Session): Int {
        val para = destinatario(session)
        return notificaciones.cambiar { lista ->
            var n = 0
            for (i in lista.indices) {
                val aviso = lista[i]
                if (aviso.para == para && !aviso.leida) {
                    lista[i] = aviso.copy(leida = true)
                    n++
                }
            }
            n
        }
    }

    /** Una solicitud se creó o cambió de estado: bitácora y avisos para el ciudadano y el delegado. */
    fun cambioSolicitud(actor: Session, antes: Solicitud?, despues: Solicitud, accion: String) {
        registrar(
            actor.username, accion, "SOLICITUD", despues.id,
            "Pipa de ${despues.capacidadLitros} L · ${despues.domicilio} · ${despues.dia} ${despues.hora}",
            antes = antes?.let { "${it.estado}${it.repartidor?.let { r -> " · $r" } ?: ""}" },
            despues = "${despues.estado}${despues.repartidor?.let { r -> " · $r" } ?: ""}"
        )
        val cuando = "${despues.dia} a las ${despues.hora} h"
        if (antes == null) {
            avisar(despues.username, "Recibimos tu solicitud", "Tu pipa de ${despues.capacidadLitros} L para el $cuando quedó registrada${despues.folio?.let { " con el folio $it" } ?: ""}. Te avisaremos cuando se programe.", "SOLICITUD")
            avisar(PARA_DELEGADO, "Nueva solicitud", "${despues.username} pidió ${despues.capacidadLitros} L para el $cuando (${despues.domicilio}).", "SOLICITUD")
            return
        }
        if (antes.estado == despues.estado) return
        val (titulo, texto) = when (despues.estado) {
            EstadoSolicitud.PROGRAMADA -> "Tu pipa ya está programada" to "Llegará el $cuando${despues.repartidor?.let { " con $it" } ?: ""}.${despues.folio?.let { " Folio: $it." } ?: ""}"
            EstadoSolicitud.EN_CAMINO -> "Tu pipa va en camino" to "El repartidor ya salió hacia ${despues.domicilio}."
            EstadoSolicitud.EN_ATENCION -> "Tu pipa llegó" to "El repartidor está surtiendo el agua en ${despues.domicilio}."
            EstadoSolicitud.ENTREGADA -> "Pipa entregada" to "Se entregaron ${despues.litrosEntregados ?: despues.capacidadLitros} L. ¡Gracias!"
            EstadoSolicitud.NO_ENTREGADA -> "No se pudo entregar tu pipa" to (despues.observacion ?: "El repartidor no pudo entregar. Puedes pedir otra.")
            EstadoSolicitud.CANCELADA -> "Solicitud cancelada" to "La pipa del $cuando se canceló."
            EstadoSolicitud.RECIBIDA -> "Tu solicitud volvió a revisión" to "El delegado la programará de nuevo."
            else -> "Tu solicitud cambió" to "Ahora está: ${despues.estado}."
        }
        if (!actor.username.equals(despues.username, ignoreCase = true)) avisar(despues.username, titulo, texto, "SOLICITUD")
        if (despues.estado == EstadoSolicitud.NO_ENTREGADA) {
            avisar(PARA_DELEGADO, "Entrega fallida", "La pipa de ${despues.username} (${despues.domicilio}) no se entregó: ${despues.observacion ?: "sin motivo"}.", "ALERTA")
        }
        if (despues.estado == EstadoSolicitud.CANCELADA && actor.role != Roles.ADMIN) {
            avisar(PARA_DELEGADO, "Solicitud cancelada", "${despues.username} canceló su pipa del $cuando.", "SOLICITUD")
        }
    }

    // ---------------------------------------------------------------------------------------------
    //  Fase 7 — Papelera
    // ---------------------------------------------------------------------------------------------

    private fun guardarEnPapelera(tipo: String, registroId: String, resumen: String, datos: String, por: String): ElementoPapelera {
        val momento = ahora()
        val e = ElementoPapelera(nuevoId(), tipo, registroId, resumen, datos, por, momento.toString(), momento.plus(Duration.ofDays(DIAS_CONSERVACION)).toString())
        papelera.agregar(e)
        return e
    }

    fun eliminarSolicitud(id: String, por: String): ElementoPapelera? {
        val s = solicitudes.remove(id, por) ?: return null
        val resumen = "Pipa de ${s.capacidadLitros} L de ${s.username} · ${s.domicilio} · ${s.dia} ${s.hora}"
        val e = guardarEnPapelera("SOLICITUD", s.id, resumen, json.encodeToString(Solicitud.serializer(), s), por)
        registrar(por, "ELIMINAR", "SOLICITUD", s.id, resumen, antes = s.estado, despues = "PAPELERA")
        return e
    }

    /** `null` si no existe; lanza [IllegalStateException] con el motivo si no se puede eliminar. */
    fun eliminarUsuario(username: String, por: String): ElementoPapelera? {
        val u = users.find(username) ?: return null
        check(!u.username.equals(por, ignoreCase = true)) { "No puedes eliminar tu propia cuenta" }
        check(!(u.role == Roles.ADMIN && users.all().count { it.role == Roles.ADMIN } <= 1)) { "Debe quedar al menos un delegado" }
        users.remove(u.username, por) ?: return null
        val resumen = "${u.nombre.ifBlank { u.username }} (${u.username}) · ${u.role}${u.calle.takeIf { it.isNotBlank() }?.let { " · $it" } ?: ""}"
        val e = guardarEnPapelera("USUARIO", u.username, resumen, json.encodeToString(User.serializer(), u), por)
        registrar(por, "ELIMINAR", "USUARIO", u.username, resumen, antes = u.estado, despues = "PAPELERA")
        return e
    }

    fun eliminarPago(id: String, por: String): ElementoPapelera? {
        val p = pagos.remove(id, por) ?: return null
        val resumen = "Comprobante de ${p.username}${p.folio.takeIf { it.isNotBlank() }?.let { " · folio $it" } ?: ""} · ${p.fecha.take(10)}"
        val e = guardarEnPapelera("PAGO", p.id, resumen, json.encodeToString(PagoPredial.serializer(), p), por)
        registrar(por, "ELIMINAR", "PAGO", p.id, resumen, despues = "PAPELERA")
        return e
    }

    /** Lo que está en la papelera, lo más reciente primero (ya sin lo vencido). */
    fun contenidoPapelera(): List<ElementoPapelera> {
        purgarPapelera()
        return papelera.todos().sortedByDescending { it.eliminadoEn }
    }

    /** Regresa los elementos elegidos a su lugar. No duplica: si ya existe un registro con ese id, lo informa. */
    fun recuperar(ids: List<String>, por: String): ResultadoRecuperar {
        val errores = mutableListOf<String>()
        var n = 0
        val elegidos = papelera.todos().filter { it.id in ids.toSet() }
        for (e in elegidos) {
            val error = try {
                regresar(e)
            } catch (ex: Exception) {
                "No se pudo recuperar «${e.resumen}»: ${ex.message}"
            }
            if (error == null) {
                n++
                papelera.cambiar { lista -> lista.removeAll { it.id == e.id } }
                registrar(por, "RECUPERAR", e.tipo, e.registroId, e.resumen, antes = "PAPELERA", despues = "ACTIVO")
            } else {
                errores += error
            }
        }
        if (elegidos.size < ids.size) errores += "${ids.size - elegidos.size} elemento(s) ya no estaban en la papelera"
        return ResultadoRecuperar(n, errores)
    }

    /** Pone el registro de vuelta. Devuelve el motivo si no se pudo (por ejemplo, ya existe otro igual). */
    private fun regresar(e: ElementoPapelera): String? = when (e.tipo) {
        "SOLICITUD" -> {
            val guardada = json.decodeFromString(Solicitud.serializer(), e.datos)
            // Mientras estuvo en la papelera, una cita nueva pudo recibir su mismo folio: entonces se le da uno nuevo
            val s = if (guardada.folio != null && solicitudes.all().any { it.folio == guardada.folio && it.id != guardada.id }) {
                guardada.copy(folio = siguienteFolio(solicitudes.all(), guardada.dia.take(4).toIntOrNull() ?: java.time.LocalDate.now().year))
            } else guardada
            if (solicitudes.find(s.id) != null) "La solicitud «${e.resumen}» ya existe" else { solicitudes.add(s); null }
        }
        "USUARIO" -> {
            val u = json.decodeFromString(User.serializer(), e.datos)
            when {
                users.find(u.username) != null -> "Ya existe otra cuenta con el usuario ${u.username}"
                u.telefono.isNotBlank() && users.findByPhone(u.telefono) != null -> "Otra cuenta ya usa el teléfono ${u.telefono}"
                u.correo.isNotBlank() && users.findByCorreo(u.correo) != null -> "Otra cuenta ya usa el correo ${u.correo}"
                !users.add(u) -> "No se pudo volver a crear la cuenta ${u.username}"
                else -> null
            }
        }
        "PAGO" -> {
            val p = json.decodeFromString(PagoPredial.serializer(), e.datos)
            when {
                pagos.photo(p.id) != null -> "El comprobante ya existe"
                !pagos.restaurar(p) -> "La foto del comprobante ya no existe"
                else -> null
            }
        }
        else -> "Tipo de registro desconocido"
    }

    /** Borra para siempre lo que lleva más de 50 días en la papelera. */
    fun purgarPapelera(): Int {
        val limite = ahora().toString()
        val vencidos = papelera.todos().filter { it.expiraEn < limite }
        if (vencidos.isEmpty()) return 0
        for (e in vencidos) {
            if (e.tipo == "PAGO") runCatching { pagos.borrarFoto(json.decodeFromString(PagoPredial.serializer(), e.datos)) }
        }
        val ids = vencidos.map { it.id }.toSet()
        papelera.cambiar { lista -> lista.removeAll { it.id in ids } }
        registrar("sistema", "PURGAR_PAPELERA", "PAPELERA", "-", "${vencidos.size} elemento(s) cumplieron $DIAS_CONSERVACION días y se borraron para siempre")
        return vencidos.size
    }

    // ---------------------------------------------------------------------------------------------
    //  Fase 6 — Respaldos
    // ---------------------------------------------------------------------------------------------

    private fun archivoRespaldo(id: String): File? {
        val uuid = runCatching { UUID.fromString(id).toString() }.getOrNull() ?: return null
        return File(carpetaRespaldos, "$uuid.json")
    }

    fun listaRespaldos(): List<InfoRespaldo> = respaldos.todos().sortedByDescending { it.fecha }

    fun ultimoRespaldo(): InfoRespaldo? = listaRespaldos().firstOrNull()

    /** Copia de cuentas, solicitudes y pagos en este momento. Siempre deja registro, aunque falle. */
    @Synchronized
    fun crearRespaldo(tipo: String, por: String): InfoRespaldo {
        val id = nuevoId()
        val momento = ahora()
        val expira = momento.plus(Duration.ofDays(DIAS_CONSERVACION)).toString()
        val info = try {
            val contenido = ContenidoRespaldo(
                fecha = momento.toString(),
                usuarios = users.all(),
                solicitudes = solicitudes.all(),
                pagos = pagos.listAll()
            )
            val bytes = json.encodeToString(ContenidoRespaldo.serializer(), contenido).toByteArray(Charsets.UTF_8)
            val archivo = archivoRespaldo(id)!!
            archivo.parentFile.mkdirs()
            archivo.writeBytes(bytes)
            // Se verifica de inmediato: se vuelve a leer y se compara la huella
            val huella = huellaDe(bytes)
            check(huellaDe(archivo.readBytes()) == huella) { "La copia escrita no coincide con los datos" }
            BaseDatos.respaldar(archivo)
            InfoRespaldo(id, momento.toString(), tipo, "EXITOSO", por, contenido.usuarios.size, contenido.solicitudes.size, contenido.pagos.size, bytes.size.toLong(), huella, null, expira)
        } catch (e: Exception) {
            log.error("Falló el respaldo", e)
            avisar(PARA_DELEGADO, "Falló un respaldo", "El respaldo ${tipo.lowercase()} no se pudo crear: ${e.message}", "RESPALDO")
            InfoRespaldo(id, momento.toString(), tipo, "FALLIDO", por, mensaje = e.message ?: "Error desconocido", expiraEn = expira)
        }
        respaldos.agregar(info)
        registrar(por, "RESPALDO_${tipo}", "RESPALDO", id, "${info.usuarios} cuentas, ${info.solicitudes} solicitudes, ${info.pagos} pagos", resultado = info.estado)
        return info
    }

    /** Lee un respaldo y revisa su huella. `null` si no existe; contenido `null` si está dañado. */
    fun leerRespaldo(id: String): Pair<InfoRespaldo, ContenidoRespaldo?>? {
        val info = respaldos.todos().firstOrNull { it.id == id } ?: return null
        val archivo = archivoRespaldo(id) ?: return null
        if (info.estado != "EXITOSO" || !archivo.isFile) return info to null
        val bytes = archivo.readBytes()
        if (huellaDe(bytes) != info.huella) return info to null
        val contenido = runCatching { json.decodeFromString(ContenidoRespaldo.serializer(), bytes.toString(Charsets.UTF_8)) }.getOrNull()
        return info to contenido
    }

    private fun <T> comparar(categoria: String, respaldo: List<T>, actuales: List<T>, llave: (T) -> String, nombre: (T) -> String): CambioCategoria {
        val ahora = actuales.associateBy(llave)
        val antes = respaldo.associateBy(llave)
        val faltantes = respaldo.filter { llave(it) !in ahora }
        val modificados = respaldo.filter { r -> ahora[llave(r)]?.let { it != r } == true }
        val soloActuales = actuales.filter { llave(it) !in antes }
        val ejemplos = (faltantes.take(3).map { "Vuelve: ${nombre(it)}" } + modificados.take(3).map { "Cambia: ${nombre(it)}" } +
            soloActuales.take(2).map { "Solo existe ahora: ${nombre(it)}" })
        return CambioCategoria(categoria, faltantes.size, modificados.size, respaldo.size - faltantes.size - modificados.size, soloActuales.size, ejemplos)
    }

    private fun normalizarCategorias(categorias: List<String>) =
        categorias.map { it.trim().lowercase() }.filter { it in CATEGORIAS_RESPALDO }.distinct()

    fun vistaPrevia(id: String, categorias: List<String>, modo: String): VistaRestauracion? {
        val (info, contenido) = leerRespaldo(id) ?: return null
        val cats = normalizarCategorias(categorias).ifEmpty { CATEGORIAS_RESPALDO }
        if (contenido == null) return VistaRestauracion(info, false, modo, emptyList(), listOf("El respaldo está dañado o incompleto: no se puede restaurar"))
        val cambios = cats.map { c ->
            when (c) {
                "usuarios" -> comparar(c, contenido.usuarios, users.all(), { claveUsuario(it.username) }, { "${it.username} (${it.role})" })
                "solicitudes" -> comparar(c, contenido.solicitudes, solicitudes.all(), { it.id }, { "${it.username} · ${it.dia} ${it.hora} · ${it.estado}" })
                else -> comparar(c, contenido.pagos, pagos.listAll(), { it.id }, { "${it.username} · ${it.fecha.take(10)}" })
            }
        }
        val advertencias = buildList {
            if (modo == MODO_COMPLETA && cambios.any { it.soloActuales > 0 }) {
                add("La restauración completa manda a la papelera los registros que no estaban en el respaldo (se pueden recuperar durante $DIAS_CONSERVACION días).")
            }
            if (modo != MODO_FALTANTES && cambios.any { it.modificados > 0 }) {
                add("Los registros modificados regresarán a como estaban el ${info.fecha.take(10)}.")
            }
            if ("usuarios" in cats && modo != MODO_FALTANTES) add("Si una cuenta cambió su contraseña después del respaldo, volverá a la contraseña anterior.")
            add("Antes de restaurar se hará un respaldo automático del estado actual.")
        }
        return VistaRestauracion(info, true, modo, cambios, advertencias)
    }

    /** Restaura lo elegido. Siempre crea antes un respaldo del estado actual. */
    @Synchronized
    fun restaurar(id: String, peticion: PeticionRestauracion, por: String): ResultadoRestauracion {
        val (info, contenido) = leerRespaldo(id) ?: error("El respaldo no existe")
        checkNotNull(contenido) { "El respaldo está dañado o incompleto: no se puede restaurar" }
        val cats = normalizarCategorias(peticion.categorias)
        check(cats.isNotEmpty()) { "Elige qué quieres restaurar" }
        val modo = peticion.modo.trim().uppercase()
        check(modo in setOf(MODO_FALTANTES, MODO_FALTANTES_Y_MODIFICADOS, MODO_COMPLETA)) { "Modo de restauración no válido" }

        val previo = crearRespaldo("PREVIO_RESTAURACION", por)
        check(previo.estado == "EXITOSO") { "No se pudo respaldar el estado actual; no se restauró nada" }

        var restaurados = 0
        var actualizados = 0
        var aPapelera = 0
        var omitidos = 0
        val mensajes = mutableListOf<String>()
        val conModificados = modo != MODO_FALTANTES

        // Las cuentas van primero: las solicitudes y los pagos dependen de ellas
        if ("usuarios" in cats) {
            for (u in contenido.usuarios) {
                val actual = users.find(u.username)
                when {
                    actual == null -> if (users.add(u)) { restaurados++; quitarDePapelera("USUARIO", u.username) } else omitidos++
                    actual != u && conModificados -> { users.update(u); actualizados++ }
                }
            }
            if (modo == MODO_COMPLETA) {
                val enRespaldo = contenido.usuarios.map { claveUsuario(it.username) }.toSet()
                users.all().filter { claveUsuario(it.username) !in enRespaldo && !it.username.equals(por, ignoreCase = true) }
                    .forEach { if (runCatching { eliminarUsuario(it.username, por) }.getOrNull() != null) aPapelera++ }
            }
        }
        if ("solicitudes" in cats) {
            for (s in contenido.solicitudes) {
                val actual = solicitudes.find(s.id)
                when {
                    actual == null -> { solicitudes.add(s); restaurados++; quitarDePapelera("SOLICITUD", s.id) }
                    actual != s && conModificados -> { solicitudes.replace(s); actualizados++ }
                }
            }
            if (modo == MODO_COMPLETA) {
                val enRespaldo = contenido.solicitudes.map { it.id }.toSet()
                solicitudes.all().filter { it.id !in enRespaldo }.forEach { if (eliminarSolicitud(it.id, por) != null) aPapelera++ }
            }
        }
        if ("pagos" in cats) {
            for (p in contenido.pagos) {
                val actual = pagos.photo(p.id)?.first
                when {
                    actual == null -> if (pagos.restaurar(p)) { restaurados++; quitarDePapelera("PAGO", p.id) } else omitidos++
                    actual != p && conModificados -> { pagos.restaurar(p); actualizados++ }
                }
            }
            if (modo == MODO_COMPLETA) {
                val enRespaldo = contenido.pagos.map { it.id }.toSet()
                pagos.listAll().filter { it.id !in enRespaldo }.forEach { if (eliminarPago(it.id, por) != null) aPapelera++ }
            }
        }
        if (omitidos > 0) mensajes += "$omitidos registro(s) no se pudieron regresar (por ejemplo, la foto del comprobante ya no existe)"

        registrar(
            por, "RESTAURAR", "RESPALDO", info.id,
            "Respaldo del ${info.fecha.take(16).replace('T', ' ')} · ${cats.joinToString()} · $modo",
            despues = "$restaurados restaurados, $actualizados actualizados, $aPapelera a la papelera"
        )
        avisar(PARA_DELEGADO, "Se restauró información", "$por restauró ${cats.joinToString()} del respaldo del ${info.fecha.take(10)}. Antes se guardó el respaldo ${previo.id.take(8)}.", "RESPALDO")
        return ResultadoRestauracion(restaurados, actualizados, aPapelera, omitidos, previo.id, mensajes)
    }

    private fun quitarDePapelera(tipo: String, registroId: String) {
        papelera.cambiar { lista -> lista.removeAll { it.tipo == tipo && it.registroId.equals(registroId, ignoreCase = true) } }
    }

    /** Borra los respaldos con más de 50 días. */
    fun purgarRespaldos(): Int {
        val limite = ahora().toString()
        val vencidos = respaldos.todos().filter { it.expiraEn < limite }
        if (vencidos.isEmpty()) return 0
        for (r in vencidos) {
            archivoRespaldo(r.id)?.let { f ->
                f.delete()
                BaseDatos.borrar(f)
            }
        }
        val ids = vencidos.map { it.id }.toSet()
        respaldos.cambiar { lista -> lista.removeAll { it.id in ids } }
        registrar("sistema", "PURGAR_RESPALDOS", "RESPALDO", "-", "${vencidos.size} respaldo(s) cumplieron $DIAS_CONSERVACION días y se borraron")
        return vencidos.size
    }

    /** Lo que hace el servidor solo, cada hora: respaldo diario y limpieza de lo vencido. */
    fun mantenimiento() {
        val ultimo = respaldos.todos().filter { it.tipo == "AUTOMATICO" && it.estado == "EXITOSO" }.maxByOrNull { it.fecha }
        val hace24h = ahora().minus(Duration.ofHours(24)).toString()
        if (ultimo == null || ultimo.fecha < hace24h) crearRespaldo("AUTOMATICO", "sistema")
        purgarRespaldos()
        purgarPapelera()
        // Comprobantes subidos antes de la Fase 5 (nunca leídos): se intenta validarlos solos, de 20 en 20
        pagos.listAll().filter { it.estado == EstadoPago.EN_REVISION && it.revisadoPor == null && it.textoLeido == null && it.motivo == null }
            .take(20)
            .forEach { p -> pagos.photo(p.id)?.let { (_, foto) -> revisarRecibo(p, foto.readBytes()) } }
    }

    // ---------------------------------------------------------------------------------------------
    //  Fase 5 — Pago predial: validación automática y situación de cada ciudadano
    // ---------------------------------------------------------------------------------------------

    /**
     * Lee el recibo y decide: si trae «01/01/AAAA» de un año que no es futuro, lo aprueba solo;
     * si no, lo deja EN_REVISION y avisa al delegado. Devuelve el pago ya actualizado.
     */
    fun revisarRecibo(pago: PagoPredial, foto: ByteArray): PagoPredial {
        val texto = try { lector.leerTexto(foto, pago.tipo) } catch (e: Exception) { null }
        val analisis = analizarRecibo(texto, hoy().year)
        val momento = ahora().toString()
        val nuevo = if (analisis.anio != null) {
            pago.copy(
                estado = EstadoPago.APROBADO, anioPagado = analisis.anio, motivo = analisis.motivo,
                textoLeido = texto?.take(2_000), revisadoPor = "sistema", revisadoEn = momento
            )
        } else {
            pago.copy(estado = EstadoPago.EN_REVISION, motivo = analisis.motivo, textoLeido = texto?.take(2_000) ?: "")
        }
        pagos.actualizar(nuevo)
        if (nuevo.estado == EstadoPago.APROBADO) activarSiCorresponde(pago.username, nuevo)
        if (nuevo.estado == EstadoPago.APROBADO) {
            val adeudo = aniosDeAdeudo(ultimoAnioPagado(pago.username), hoy().year) ?: 0
            registrar("sistema", "VALIDAR_PAGO", "PAGO", pago.id, "Predial ${nuevo.anioPagado} de ${pago.username}: ${analisis.motivo}", EstadoPago.EN_REVISION, EstadoPago.APROBADO)
            avisar(
                pago.username, "Tu pago predial ${nuevo.anioPagado} fue validado",
                if (adeudo == 0) "Se leyó tu recibo y quedó aprobado. Estás al corriente." else "Se leyó tu recibo y quedó aprobado, pero aún debes $adeudo año(s) de predial.",
                "PAGO"
            )
        } else {
            registrar("sistema", "VALIDAR_PAGO", "PAGO", pago.id, "No se validó solo: ${analisis.motivo}", resultado = EstadoPago.EN_REVISION)
            avisar(pago.username, "Recibimos tu comprobante", "No pudimos leer la fecha de tu recibo; el delegado lo revisará.", "PAGO")
            avisar(PARA_DELEGADO, "Comprobante por revisar", "El recibo de ${pago.username} no se pudo validar solo (${analisis.motivo}).", "PAGO")
        }
        return nuevo
    }

    /**
     * Cuenta nueva (EN_REVISION) cuyo recibo de predial se validó: se activa sola si su calle es una de la
     * lista oficial de Las Camelinas (la eligió de la lista al registrarse). Si escribió «otra calle», la
     * revisa el delegado: así no entran personas de otras colonias.
     */
    private fun activarSiCorresponde(username: String, pago: PagoPredial) {
        val u = users.find(username) ?: return
        if (u.role != Roles.CIUDADANO || u.estado != EstadoCuenta.EN_REVISION) return
        if (!calleDeLaColonia(u.calle)) {
            avisar(PARA_DELEGADO, "Cuenta por revisar", "${u.nombre.ifBlank { u.username }} pagó su predial ${pago.anioPagado}, pero su calle («${u.calle}») no está en la lista de Las Camelinas.", "CUENTA")
            return
        }
        val activa = u.copy(estado = EstadoCuenta.ACTIVA)
        users.update(activa)
        registrar("sistema", "ACTIVAR_CUENTA", "USUARIO", u.username, "Recibo de predial ${pago.anioPagado} validado y calle de la lista: ${u.calle}", EstadoCuenta.EN_REVISION, EstadoCuenta.ACTIVA)
        avisar(u.username, "Tu cuenta está activa", "Se validó tu recibo de predial. Ya puedes iniciar sesión y pedir pipas.", "CUENTA")
        try {
            correoCuentaActivada?.invoke(activa)
        } catch (e: Exception) {
            log.warn("No se pudo mandar el correo de cuenta activa: ${e.message}")
        }
    }

    /** El delegado aprueba (con el año que cubre) o rechaza un comprobante. */
    fun revisarManual(id: String, revision: RevisionPago, por: String): PagoPredial {
        val (pago, _) = pagos.photo(id) ?: error("El comprobante no existe")
        val estado = revision.estado.trim().uppercase()
        check(estado in setOf(EstadoPago.APROBADO, EstadoPago.RECHAZADO)) { "Elige aprobar o rechazar" }
        val anioActual = hoy().year
        val anio = revision.anio
        if (estado == EstadoPago.APROBADO) {
            check(anio != null) { "Escribe qué año cubre el pago" }
            check(anio <= anioActual) { "No se puede aprobar un año futuro ($anio)" }
            check(anio >= anioActual - 30) { "El año no es válido" }
        }
        val nuevo = pago.copy(
            estado = estado,
            anioPagado = if (estado == EstadoPago.APROBADO) anio else pago.anioPagado,
            motivo = revision.motivo?.trim()?.takeIf { it.isNotEmpty() }?.take(200)
                ?: if (estado == EstadoPago.APROBADO) "Aprobado por el delegado" else "Rechazado por el delegado",
            revisadoPor = por,
            revisadoEn = ahora().toString()
        )
        pagos.actualizar(nuevo)
        registrar(por, if (estado == EstadoPago.APROBADO) "APROBAR_PAGO" else "RECHAZAR_PAGO", "PAGO", id, "Comprobante de ${pago.username}: ${nuevo.motivo}", pago.estado, estado)
        if (estado == EstadoPago.APROBADO) {
            activarSiCorresponde(pago.username, nuevo)
            avisar(pago.username, "Tu pago predial $anio fue aprobado", "El delegado revisó tu comprobante.", "PAGO")
        } else {
            avisar(pago.username, "Tu comprobante fue rechazado", "${nuevo.motivo}. Sube una foto clara de tu recibo de predial.", "PAGO")
        }
        return nuevo
    }

    // ---------------------------------------------------------------------------------------------
    //  Punto 13 — Cambio de domicilio con autorización del delegado
    // ---------------------------------------------------------------------------------------------

    /** El ciudadano pide el cambio. Su domicilio actual NO cambia hasta que el delegado lo apruebe. */
    fun solicitarCambioDomicilio(username: String, peticion: PeticionCambioDomicilio): CambioDomicilio {
        val u = users.find(username) ?: error("La cuenta no existe")
        check(u.role == Roles.CIUDADANO) { "Solo los ciudadanos registran domicilio" }
        val calleNueva = peticion.calleNueva.trim().replace(Regex("\\s+"), " ")
        val motivo = peticion.motivo.trim()
        check(calleNueva.isNotEmpty() && calleNueva.length <= 120) { "Elige la calle nueva y escribe el número" }
        check(calleDeLaColonia(calleNueva)) { "La calle nueva debe ser de la lista de $COLONIA_AUTORIZADA" }
        check(nombreDeCalle(calleNueva) != null && calleNueva.any { it.isDigit() } || calleNueva.contains("s/n", ignoreCase = true)) { "Escribe el número de la casa (o s/n)" }
        check(motivo.length in 5..300) { "Explica el motivo del cambio (de 5 a 300 letras)" }
        check(!calleNueva.equals(u.calle.trim(), ignoreCase = true)) { "Ese ya es tu domicilio" }
        check(cambiosDomicilio.todos().none { it.username.equals(u.username, true) && it.estado == "PENDIENTE" }) {
            "Ya tienes una solicitud de cambio pendiente; espera la respuesta del delegado"
        }
        val cambio = CambioDomicilio(
            id = nuevoId(), username = u.username, nombre = u.nombre,
            calleActual = u.calle, coloniaActual = u.colonia,
            calleNueva = calleNueva, coloniaNueva = COLONIA_AUTORIZADA,
            motivo = motivo, creadoEn = ahora().toString()
        )
        cambiosDomicilio.agregar(cambio)
        registrar(u.username, "SOLICITAR_CAMBIO_DOMICILIO", "USUARIO", u.username, "Motivo: $motivo", "${u.calle}, ${u.colonia}", "$calleNueva, $COLONIA_AUTORIZADA (pendiente)")
        avisar(PARA_DELEGADO, "Cambio de domicilio por autorizar", "${u.nombre.ifBlank { u.username }} pide cambiar de «${u.calle}» a «$calleNueva». Motivo: $motivo", "CUENTA")
        return cambio
    }

    fun cambiosDomicilioDe(username: String): List<CambioDomicilio> =
        cambiosDomicilio.todos().filter { it.username.equals(username, ignoreCase = true) }.sortedByDescending { it.creadoEn }

    fun listaCambiosDomicilio(estado: String?): List<CambioDomicilio> =
        cambiosDomicilio.todos().filter { estado == null || it.estado == estado }
            .sortedWith(compareBy<CambioDomicilio> { it.estado != "PENDIENTE" }.thenByDescending { it.creadoEn })

    /** El delegado aprueba (se actualiza el domicilio y la colonia) o rechaza (no cambia nada). */
    @Synchronized
    fun resolverCambioDomicilio(id: String, resolucion: ResolucionCambioDomicilio, por: String): CambioDomicilio {
        val cambio = cambiosDomicilio.todos().firstOrNull { it.id == id } ?: error("La solicitud no existe")
        check(cambio.estado == "PENDIENTE") { "Esa solicitud ya se resolvió" }
        val comentario = resolucion.comentario?.trim()?.takeIf { it.isNotEmpty() }?.take(200)
        val resuelto = cambio.copy(
            estado = if (resolucion.aprobar) "APROBADO" else "RECHAZADO",
            resueltoEn = ahora().toString(), resueltoPor = por, comentario = comentario
        )
        if (resolucion.aprobar) {
            val u = users.find(cambio.username) ?: error("La cuenta ya no existe")
            // La ubicación GPS era de la casa anterior: se borra y el ciudadano guarda la nueva
            users.update(u.copy(calle = cambio.calleNueva, colonia = cambio.coloniaNueva, lat = null, lon = null))
            registrar(por, "AUTORIZAR_CAMBIO_DOMICILIO", "USUARIO", u.username, "Autorizado por $por${comentario?.let { " · $it" } ?: ""}",
                "${u.calle}, ${u.colonia}", "${cambio.calleNueva}, ${cambio.coloniaNueva}")
            avisar(u.username, "Tu cambio de domicilio fue autorizado", "Tu domicilio ahora es ${cambio.calleNueva}, ${cambio.coloniaNueva}.", "CUENTA")
        } else {
            registrar(por, "RECHAZAR_CAMBIO_DOMICILIO", "USUARIO", cambio.username, "Rechazado por $por${comentario?.let { " · $it" } ?: ""}",
                "${cambio.calleActual}, ${cambio.coloniaActual}", "Sin cambios (pedía ${cambio.calleNueva})")
            avisar(cambio.username, "Tu cambio de domicilio no fue autorizado", comentario ?: "Tu domicilio sigue siendo ${cambio.calleActual}.", "CUENTA")
        }
        cambiosDomicilio.cambiar { lista ->
            val i = lista.indexOfFirst { it.id == id }
            if (i >= 0) lista[i] = resuelto
        }
        return resuelto
    }

    /** `true` si el domicilio es de una calle de la lista oficial ("Calle Gardenia 12" o "Calle Gardenia S/N"). */
    fun calleDeLaColonia(domicilio: String): Boolean {
        val limpio = domicilio.replace(Regex("(?i)\\s*(s\\s*/\\s*n|sin\\s+n[uú]mero)\\s*$"), "")
        val clave = nombreDeCalle(limpio)?.let { claveCalle(it) } ?: return false
        return Calles.catalogo().any { claveCalle(it.nombre) == clave }
    }

    private fun ultimoAnioPagado(username: String): Int? =
        pagos.list(username).filter { it.estado == EstadoPago.APROBADO }.mapNotNull { it.anioPagado }.maxOrNull()

    fun estadoPredial(username: String): EstadoPredial {
        val u = users.find(username)
        val anioActual = hoy().year
        val propios = pagos.listAll().filter { claveUsuario(it.username) == claveUsuario(username) }
        val ultimo = propios.filter { it.estado == EstadoPago.APROBADO }.mapNotNull { it.anioPagado }.maxOrNull()
        val adeudo = aniosDeAdeudo(ultimo, anioActual)
        return EstadoPredial(
            username = u?.username ?: username,
            nombre = u?.nombre.orEmpty(),
            calle = u?.calle.orEmpty(),
            anioActual = anioActual,
            ultimoAnio = ultimo,
            aniosAdeudo = adeudo,
            alCorriente = adeudo == 0,
            enRevision = propios.count { it.estado == EstadoPago.EN_REVISION }
        )
    }

    /** Situación de todos los ciudadanos, primero los que más deben. */
    fun adeudos(): List<EstadoPredial> =
        users.all().filter { it.role == Roles.CIUDADANO }.map { estadoPredial(it.username) }
            .sortedWith(compareByDescending<EstadoPredial> { it.aniosAdeudo ?: Int.MAX_VALUE }.thenBy { it.username })

    // ---------------------------------------------------------------------------------------------
    //  Fase 3 — Estadísticas por calle
    // ---------------------------------------------------------------------------------------------

    fun estadisticas(desde: String? = null, hasta: String? = null, anio: Int = hoy().year): Estadisticas {
        val trazos = Calles.semilla.associate { claveCalle(it.nombre) to it.trazos }
        // Las calles de la lista oficial, en su orden; las demás que aparezcan en los datos van después
        val catalogo = Calles.catalogo().map { it.nombre }
        val nombres = LinkedHashMap<String, String>()
        catalogo.forEach { nombres.putIfAbsent(claveCalle(it), it) }
        val oficiales = nombres.keys.toSet()

        fun claveDe(domicilio: String): String = nombreDeCalle(domicilio)?.let { claveCalle(it) }.orEmpty()

        val ciudadanos = users.all().filter { it.role == Roles.CIUDADANO && it.estado != EstadoCuenta.INACTIVA }
        // Fase 5: al corriente = tiene APROBADO el predial de ese año
        val pagosAnio = pagos.listAll().filter { it.estado == EstadoPago.APROBADO && it.anioPagado == anio }
        val conPago = pagosAnio.map { claveUsuario(it.username) }.toSet()
        val lista = solicitudes.all().filter { s -> (desde == null || s.dia >= desde) && (hasta == null || s.dia <= hasta) }

        val porCalleCiudadanos = ciudadanos.groupBy { claveDe(it.calle) }
        val porCalleSolicitudes = lista.groupBy { claveDe(it.domicilio) }
        val calleDeUsuario = ciudadanos.associate { claveUsuario(it.username) to claveDe(it.calle) }
        val porCallePagos = pagosAnio.groupBy { calleDeUsuario[claveUsuario(it.username)].orEmpty() }

        (porCalleCiudadanos.keys + porCalleSolicitudes.keys).filter { it.isNotEmpty() }.forEach { clave ->
            if (clave !in nombres) {
                val ejemplo = porCalleCiudadanos[clave]?.firstOrNull()?.calle ?: porCalleSolicitudes[clave]?.firstOrNull()?.domicilio.orEmpty()
                nombres[clave] = nombreDeCalle(ejemplo) ?: ejemplo
            }
        }
        val claves = nombres.keys.toList() + if ((porCalleCiudadanos[""] ?: emptyList()).isNotEmpty() || (porCalleSolicitudes[""] ?: emptyList()).isNotEmpty()) listOf("") else emptyList()

        val calles = claves.map { clave ->
            val cs = porCalleCiudadanos[clave].orEmpty()
            val ss = porCalleSolicitudes[clave].orEmpty()
            val al = cs.count { claveUsuario(it.username) in conPago }
            val cumplimiento = if (cs.isEmpty()) null else al * 100 / cs.size
            EstadisticasCalle(
                calle = nombres[clave] ?: "Sin calle registrada",
                oficial = clave in oficiales,
                ciudadanos = cs.size,
                alCorriente = al,
                sinPago = cs.size - al,
                cumplimiento = cumplimiento,
                solicitudes = ss.size,
                pendientes = ss.count { it.estado in ESTADOS_PENDIENTES },
                atendidas = ss.count { it.estado == EstadoSolicitud.ENTREGADA },
                noEntregadas = ss.count { it.estado == EstadoSolicitud.NO_ENTREGADA },
                canceladas = ss.count { it.estado == EstadoSolicitud.CANCELADA },
                litrosPedidos = ss.filter { it.estado != EstadoSolicitud.CANCELADA }.sumOf { it.capacidadLitros },
                litrosEntregados = ss.filter { it.estado == EstadoSolicitud.ENTREGADA }.sumOf { it.litrosEntregados ?: it.capacidadLitros },
                pagosAnio = porCallePagos[clave]?.size ?: 0,
                nivel = nivel(cumplimiento),
                trazos = trazos[clave].orEmpty()
            )
        }
        val al = ciudadanos.count { claveUsuario(it.username) in conPago }
        val cumplimiento = if (ciudadanos.isEmpty()) null else al * 100 / ciudadanos.size
        return Estadisticas(
            anio = anio, desde = desde, hasta = hasta,
            umbralVerde = umbralVerde, umbralAmarillo = umbralAmarillo,
            ciudadanos = ciudadanos.size, alCorriente = al, sinPago = ciudadanos.size - al, cumplimiento = cumplimiento,
            solicitudes = lista.size,
            pendientes = lista.count { it.estado in ESTADOS_PENDIENTES },
            atendidas = lista.count { it.estado == EstadoSolicitud.ENTREGADA },
            noEntregadas = lista.count { it.estado == EstadoSolicitud.NO_ENTREGADA },
            canceladas = lista.count { it.estado == EstadoSolicitud.CANCELADA },
            litrosEntregados = lista.filter { it.estado == EstadoSolicitud.ENTREGADA }.sumOf { it.litrosEntregados ?: it.capacidadLitros },
            calles = calles
        )
    }

    fun nivel(cumplimiento: Int?): String = when {
        cumplimiento == null -> "SIN_DATOS"
        cumplimiento >= umbralVerde -> "VERDE"
        cumplimiento >= umbralAmarillo -> "AMARILLO"
        else -> "ROJO"
    }

    // ---------------------------------------------------------------------------------------------
    //  Fase 11 — Tablero del delegado
    // ---------------------------------------------------------------------------------------------

    fun tablero(): Tablero {
        val hoy = hoy()
        val est = estadisticas()
        val todas = solicitudes.all()
        val mes = hoy.toString().take(7)
        val enRevision = users.all().count { it.estado == EstadoCuenta.EN_REVISION }
        val sinRepartidor = todas.count { it.estado == EstadoSolicitud.RECIBIDA && it.repartidor == null && it.dia <= hoy.plusDays(2).toString() }
        val respaldo = ultimoRespaldo()
        val enPapelera = contenidoPapelera()
        val alertas = buildList {
            if (sinRepartidor > 0) add(Alerta("$sinRepartidor solicitud(es) para los próximos 2 días aún no tienen repartidor", "ROJO"))
            if (enRevision > 0) add(Alerta("$enRevision cuenta(s) esperan que revises su comprobante", "AMARILLO"))
            val domicilios = cambiosDomicilio.todos().count { it.estado == "PENDIENTE" }
            if (domicilios > 0) add(Alerta("$domicilios cambio(s) de domicilio esperan tu autorización (sección Domicilios)", "AMARILLO"))
            val pagosPorRevisar = pagos.listAll().count { it.estado == EstadoPago.EN_REVISION }
            if (pagosPorRevisar > 0) add(Alerta("$pagosPorRevisar comprobante(s) de predial no se pudieron validar solos: revísalos en Comprobantes", "AMARILLO"))
            est.calles.filter { it.pendientes >= 3 }.sortedByDescending { it.pendientes }.take(2).forEach {
                add(Alerta("Alta demanda en ${it.calle}: ${it.pendientes} pipas pendientes", "AMARILLO"))
            }
            est.calles.filter { it.nivel == "ROJO" && it.ciudadanos >= 2 }.take(2).forEach {
                add(Alerta("${it.calle}: solo ${it.cumplimiento} % de los vecinos tiene su predial ${est.anio} registrado", "ROJO"))
            }
            when {
                respaldo == null -> add(Alerta("Todavía no hay ningún respaldo. Crea uno en Respaldos", "ROJO"))
                respaldo.estado != "EXITOSO" -> add(Alerta("El último respaldo falló: ${respaldo.mensaje ?: "revisa Respaldos"}", "ROJO"))
                respaldo.fecha < ahora().minus(Duration.ofHours(48)).toString() -> add(Alerta("El último respaldo tiene más de 2 días", "AMARILLO"))
            }
            val porVencer = enPapelera.count { it.expiraEn < ahora().plus(Duration.ofDays(5)).toString() }
            if (porVencer > 0) add(Alerta("$porVencer elemento(s) de la papelera se borrarán para siempre en menos de 5 días", "AMARILLO"))
        }
        return Tablero(
            estadisticas = est,
            cuentasEnRevision = enRevision,
            solicitudesHoy = todas.count { it.dia == hoy.toString() && it.estado != EstadoSolicitud.CANCELADA },
            sinRepartidor = sinRepartidor,
            pagosAnio = pagos.listAll().count { it.estado == EstadoPago.APROBADO && it.anioPagado == hoy.year },
            litrosMes = todas.filter { it.estado == EstadoSolicitud.ENTREGADA && it.dia.startsWith(mes) }.sumOf { it.litrosEntregados ?: it.capacidadLitros },
            enPapelera = enPapelera.size,
            avisosSinLeer = notificaciones.todos().count { it.para == PARA_DELEGADO && !it.leida },
            alertas = alertas,
            ultimos = consultarBitacora(limite = 8),
            ultimoRespaldo = respaldo
        )
    }

    /** Para la portada: litros entregados este mes en la colonia. */
    fun resumenPublico(): ResumenPublico {
        val hoy = hoy()
        val mes = hoy.toString().take(7)
        val entregadas = solicitudes.all().filter { it.estado == EstadoSolicitud.ENTREGADA && it.dia.startsWith(mes) }
        return ResumenPublico(
            litrosMes = entregadas.sumOf { it.litrosEntregados ?: it.capacidadLitros },
            entregasMes = entregadas.size,
            mes = MESES[hoy.monthValue - 1],
            calles = Calles.catalogo().size
        )
    }
}
