package com.logue

import io.ktor.http.*
import io.ktor.server.application.*
import io.ktor.server.plugins.calllogging.*
import io.ktor.server.plugins.cors.routing.*
import io.ktor.server.plugins.statuspages.*
import io.ktor.server.request.*
import io.ktor.server.response.*
import kotlinx.coroutines.launch
import org.slf4j.LoggerFactory
import java.io.IOException

/** Módulo que arranca `main.kt`: toma la configuración real (users.json, variables de entorno). */
fun Application.rootModule() = aquaGoModule(mantenimiento = true, parametros = defaultParametrosStore(), servidorReal = true)

/**
 * Arma el servidor. Cada pieza se puede reemplazar en las pruebas (usuarios, almacén de fotos,
 * reloj de los tokens, etc.), así las pruebas no dependen de archivos ni de variables de entorno.
 */
fun Application.aquaGoModule(
    users: UserRepository = defaultUserRepository(),
    pagos: PagoStore = defaultPagoStore(),
    remote: RemoteCopier? = loadRemoteCopier(),
    tokens: TokenService = TokenService.fromEnvironment(),
    attempts: LoginAttempts = LoginAttempts(),
    corsOrigins: List<String> = corsOriginsFromEnvironment(),
    loginsPerMinute: Int = 20,
    recovery: RecoveryCodes = RecoveryCodes(),
    solicitudes: SolicitudStore = defaultSolicitudStore(),
    clock: java.time.Clock = java.time.Clock.systemUTC(),
    syncLog: SyncLog = defaultSyncLog(),
    integraciones: Integraciones = integracionesDesdeEntorno(),
    /** Carpeta de la bitácora, papelera, avisos y respaldos (Gestion.kt). */
    gestionDir: java.io.File = dataDir(),
    /** `true` en el servidor real: respaldo diario automático y limpieza de lo vencido (no en las pruebas). */
    mantenimiento: Boolean = false,
    /** OCR de los recibos de predial (Fase 5). En las pruebas se cambia por uno de mentiras. */
    lector: LectorRecibos = LectorTesseract(),
    /** Punto 14: buscar repartidor automáticamente al crear cada solicitud. */
    asignacionAutomatica: Boolean = true,
    /** Parametros del calculo de litros y de la planeacion en pipas (Planeacion.kt). En las pruebas, en memoria. */
    parametros: ParametrosStore = ParametrosStore(),
    /** `true` en el servidor real: completa folio y pipa de las solicitudes de antes y activa el envio push. */
    servidorReal: Boolean = false
) {
    configureLogging()
    configureCors(corsOrigins)
    configureSerialization()
    configureErrors()
    configureSecurity(tokens)
    configureRateLimit(loginsPerMinute)
    val gestion = Gestion(gestionDir, users, solicitudes, pagos, clock, lector = lector)
    if (servidorReal) {
        runCatching { completarFoliosYPipas(solicitudes, parametros) }
            .onFailure { LoggerFactory.getLogger("com.logue.Planeacion").error("No se pudieron completar folios y pipas", it) }
    }
    val push = if (servidorReal) PushFirebase.desdeEntorno() else null
    configureRouting(users, pagos, remote, tokens, attempts, recovery, solicitudes, clock, syncLog, integraciones, gestion, asignacionAutomatica, parametros, push)
    if (mantenimiento) programarMantenimiento(gestion)
}

/**
 * FASE 6: cada hora revisa si toca el respaldo diario y borra lo que ya cumplió 50 días
 * (respaldos y papelera). El primer repaso es al minuto de arrancar, para no retrasar el arranque.
 */
fun Application.programarMantenimiento(gestion: Gestion) {
    launch(kotlinx.coroutines.Dispatchers.IO) {
        kotlinx.coroutines.delay(60_000)
        while (true) {
            try {
                gestion.mantenimiento()
            } catch (e: kotlin.coroutines.cancellation.CancellationException) {
                throw e
            } catch (e: Exception) {
                log.error("Falló el mantenimiento automático", e)
            }
            kotlinx.coroutines.delay(60 * 60_000L)
        }
    }
}

/**
 * REGISTRO DE PETICIONES (SRV-12): una línea por petición con método, ruta, código, duración e IP.
 * Nunca registra el token ni la contraseña (no se imprimen encabezados ni cuerpos).
 * En la nube se lee con `railway logs` o en la pestaña Logs de Render.
 */
fun Application.configureLogging() {
    install(CallLogging) {
        format { call ->
            val status = call.response.status()?.value ?: "-"
            val ms = call.processingTimeMillis()
            "${call.request.httpMethod.value} ${call.request.path()} -> $status (${ms} ms) desde ${call.clientIp()}"
        }
    }
}

/**
 * CORS (SRV-07): solo los navegadores lo aplican; la app de Android no lo necesita.
 *
 * VARIABLE DE ENTORNO `CORS_ORIGINS`: dominios permitidos separados por comas, por ejemplo
 * `https://2530412-alt.github.io`. Si no existe (desarrollo local), se acepta cualquier origen.
 */
fun Application.configureCors(origins: List<String>) {
    install(CORS) {
        allowMethod(HttpMethod.Get)
        allowMethod(HttpMethod.Post)
        // PATCH: editar el perfil y activar cuentas (USR-21, USR-11)
        allowMethod(HttpMethod.Patch)
        allowMethod(HttpMethod.Options)
        allowHeader(HttpHeaders.ContentType)
        // Sin esto el navegador no deja mandar el token (Authorization: Bearer ...)
        allowHeader(HttpHeaders.Authorization)
        exposeHeader(HttpHeaders.RetryAfter)
        if (origins.isEmpty()) {
            LoggerFactory.getLogger("com.logue.Cors").warn("CORS_ORIGINS no está definido: se acepta cualquier origen")
            anyHost()
        } else {
            origins.forEach { origin ->
                val scheme = origin.substringBefore("://", "https")
                allowHost(origin.substringAfter("://").trimEnd('/'), schemes = listOf(scheme))
            }
        }
    }
}

fun corsOriginsFromEnvironment(env: Map<String, String> = System.getenv()): List<String> {
    val lista = env["CORS_ORIGINS"].orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }
    if (lista.isEmpty()) return lista
    // La app web se sirve desde este mismo servidor (/web). Detrás del proxy de Render el servidor no
    // reconoce su propia dirección como "mismo origen", así que se agrega su URL pública (RENDER_EXTERNAL_URL).
    val propia = env["RENDER_EXTERNAL_URL"]?.trim()?.trimEnd('/')?.takeIf { it.isNotEmpty() }
    return if (propia != null && propia !in lista) lista + propia else lista
}

/**
 * Errores que no atrapa cada ruta. Ktor deja de leer una foto al pasar el límite de
 * `receiveMultipart(formFieldLimit)` y lanza una IOException; aquí se convierte en 413.
 */
fun Application.configureErrors() {
    install(StatusPages) {
        exception<IOException> { call, cause ->
            if (cause.message.orEmpty().startsWith("Limit of")) {
                call.respond(HttpStatusCode.PayloadTooLarge, "La foto pesa más de 10 MB")
            } else {
                call.application.log.warn("Error de lectura: ${cause.message}")
                call.respond(HttpStatusCode.BadRequest, "Solicitud inválida")
            }
        }
    }
}
// Prueba de conexi�n SSH
