package com.logue.frontend

import io.ktor.client.call.*
import io.ktor.client.plugins.timeout
import io.ktor.client.request.*
import io.ktor.http.*
import kotlinx.serialization.Serializable

/*
 * Llamadas de las fases 3, 6, 7, 9, 10 y 11 (backend: Gestion.kt y GestionRoutes.kt).
 * Los modelos son los mismos del servidor; los campos que la app no usa se ignoran.
 */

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
    val tipo: String,
    val registroId: String,
    val resumen: String,
    val eliminadoPor: String,
    val eliminadoEn: String,
    val expiraEn: String
)

@Serializable
data class Notificacion(
    val id: String,
    val titulo: String,
    val texto: String,
    val tipo: String,
    val fecha: String,
    val leida: Boolean = false
)

@Serializable
data class InfoRespaldo(
    val id: String,
    val fecha: String,
    val tipo: String,
    val estado: String,
    val creadoPor: String = "",
    val usuarios: Int = 0,
    val solicitudes: Int = 0,
    val pagos: Int = 0,
    val bytes: Long = 0,
    val huella: String = "",
    val mensaje: String? = null,
    val expiraEn: String = ""
)

@Serializable
data class CambioCategoria(
    val categoria: String,
    val faltantes: Int,
    val modificados: Int,
    val iguales: Int,
    val soloActuales: Int,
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
data class PeticionRestauracion(val categorias: List<String>, val modo: String, val confirmar: Boolean = true)

@Serializable
data class ResultadoRestauracion(
    val restaurados: Int,
    val actualizados: Int,
    val aPapelera: Int,
    val omitidos: Int,
    val respaldoPrevio: String? = null,
    val mensajes: List<String> = emptyList()
)

@Serializable
data class PeticionRecuperar(val ids: List<String>)

@Serializable
data class ResultadoRecuperar(val recuperados: Int, val errores: List<String> = emptyList())

@Serializable
data class EstadisticasCalle(
    val calle: String,
    val oficial: Boolean = false,
    val ciudadanos: Int = 0,
    val alCorriente: Int = 0,
    val sinPago: Int = 0,
    val cumplimiento: Int? = null,
    val solicitudes: Int = 0,
    val pendientes: Int = 0,
    val atendidas: Int = 0,
    val noEntregadas: Int = 0,
    val canceladas: Int = 0,
    val litrosPedidos: Int = 0,
    val litrosEntregados: Int = 0,
    val pagosAnio: Int = 0,
    val nivel: String = "SIN_DATOS",
    val trazos: List<List<List<Double>>> = emptyList()
)

@Serializable
data class Estadisticas(
    val anio: Int,
    val desde: String? = null,
    val hasta: String? = null,
    val umbralVerde: Int = 80,
    val umbralAmarillo: Int = 50,
    val ciudadanos: Int = 0,
    val alCorriente: Int = 0,
    val sinPago: Int = 0,
    val cumplimiento: Int? = null,
    val solicitudes: Int = 0,
    val pendientes: Int = 0,
    val atendidas: Int = 0,
    val noEntregadas: Int = 0,
    val canceladas: Int = 0,
    val litrosEntregados: Int = 0,
    val calles: List<EstadisticasCalle> = emptyList()
)

@Serializable
data class Alerta(val texto: String, val nivel: String)

@Serializable
data class Tablero(
    val estadisticas: Estadisticas,
    val cuentasEnRevision: Int = 0,
    val solicitudesHoy: Int = 0,
    val sinRepartidor: Int = 0,
    val pagosAnio: Int = 0,
    val litrosMes: Int = 0,
    val enPapelera: Int = 0,
    val avisosSinLeer: Int = 0,
    val alertas: List<Alerta> = emptyList(),
    val ultimos: List<RegistroBitacora> = emptyList(),
    val ultimoRespaldo: InfoRespaldo? = null
)

@Serializable
data class ResumenPublico(val litrosMes: Int = 0, val entregasMes: Int = 0, val mes: String = "", val calles: Int = 0)

@Serializable
data class NuevaCalle(val nombre: String)

/** Punto 13: solicitud de cambio de domicilio (la autoriza el delegado). */
@Serializable
data class CambioDomicilio(
    val id: String,
    val username: String,
    val nombre: String = "",
    val calleActual: String,
    val coloniaActual: String = "",
    val calleNueva: String,
    val coloniaNueva: String = "",
    val motivo: String,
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

/** Punto 17: una calle con su trazo, para dibujar el mapa en el teléfono (también sin datos). */
@Serializable
data class CalleMapa(val nombre: String, val oficial: Boolean = false, val trazos: List<List<List<Double>>> = emptyList())

/** Punto 14: ficha del repartidor. */
@Serializable
data class PerfilRepartidor(
    val username: String,
    val numeroEmpleado: String = "",
    val disponibilidad: String = "DISPONIBLE",
    val zonas: List<String> = emptyList(),
    val capacidadDiaria: Int = 8,
    val lat: Double? = null,
    val lon: Double? = null,
    val ubicacionEn: String? = null
)

@Serializable
data class ResumenRepartidor(
    val perfil: PerfilRepartidor,
    val nombre: String,
    val telefono: String = "",
    val cuenta: String = "",
    val pendientes: Int = 0,
    val hoy: Int = 0,
    val completadas: Int = 0,
    val noRealizadas: Int = 0,
    val historial: Int = 0
)

@Serializable
data class CambioRepartidor(
    val numeroEmpleado: String? = null,
    val disponibilidad: String? = null,
    val zonas: List<String>? = null,
    val capacidadDiaria: Int? = null
)

@Serializable
data class CambioDisponibilidad(val disponibilidad: String)

@Serializable
data class Ubicacion(val lat: Double, val lon: Double)

object Disponibilidad {
    const val DISPONIBLE = "DISPONIBLE"
    const val OCUPADO = "OCUPADO"
    const val FUERA_DE_SERVICIO = "FUERA_DE_SERVICIO"
    const val INACTIVO = "INACTIVO"
}

fun etiquetaDisponibilidad(d: String): String = when (d) {
    Disponibilidad.DISPONIBLE -> "Disponible"
    Disponibilidad.OCUPADO -> "Ocupado"
    Disponibilidad.FUERA_DE_SERVICIO -> "Fuera de servicio"
    Disponibilidad.INACTIVO -> "Inactivo"
    else -> d
}

/** La colonia que el sistema asigna a los ciudadanos (no se elige). */
const val COLONIA_AUTORIZADA = "Las Camelinas"

object ModoRestauracion {
    const val FALTANTES = "FALTANTES"
    const val FALTANTES_Y_MODIFICADOS = "FALTANTES_Y_MODIFICADOS"
    const val COMPLETA = "COMPLETA"
}

// ---------------------------------------------------------------------------------------------------
//  Llamadas
// ---------------------------------------------------------------------------------------------------

private suspend inline fun <reified T> obtener(token: String, ruta: String, crossinline parametros: HttpRequestBuilder.() -> Unit = {}): ApiResult<T> = peticion(
    hacer = {
        client.get("$BASE_URL$ruta") {
            bearerAuth(token)
            parametros()
            timeout { requestTimeoutMillis = ESPERA_SERVIDOR_DORMIDO_MS }
        }
    },
    leer = { it.body<T>() }
)

suspend fun obtenerTablero(token: String): ApiResult<Tablero> = obtener(token, "/tablero")

suspend fun obtenerEstadisticas(token: String, desde: String? = null, hasta: String? = null): ApiResult<Estadisticas> =
    obtener(token, "/estadisticas") {
        if (desde != null) parameter("desde", desde)
        if (hasta != null) parameter("hasta", hasta)
    }

suspend fun obtenerBitacora(token: String, entidad: String? = null): ApiResult<List<RegistroBitacora>> =
    obtener(token, "/bitacora") { if (entidad != null) parameter("entidad", entidad) }

suspend fun obtenerPapelera(token: String): ApiResult<List<ElementoPapelera>> = obtener(token, "/papelera")

suspend fun obtenerRespaldos(token: String): ApiResult<List<InfoRespaldo>> = obtener(token, "/respaldos")

suspend fun obtenerAvisos(token: String): ApiResult<List<Notificacion>> = obtener(token, "/notificaciones")

suspend fun vistaPreviaRestauracion(token: String, id: String, categorias: List<String>, modo: String): ApiResult<VistaRestauracion> =
    obtener(token, "/respaldos/$id/vista-previa") {
        parameter("categorias", categorias.joinToString(","))
        parameter("modo", modo)
    }

private suspend inline fun <reified T> enviar(token: String, ruta: String): ApiResult<T> = peticion(
    hacer = {
        client.post("$BASE_URL$ruta") {
            bearerAuth(token)
            timeout { requestTimeoutMillis = ESPERA_SERVIDOR_DORMIDO_MS }
        }
    },
    leer = { it.body<T>() }
)

private suspend inline fun <reified B, reified T> enviarJson(token: String, ruta: String, cuerpo: B): ApiResult<T> = peticion(
    hacer = {
        client.post("$BASE_URL$ruta") {
            bearerAuth(token)
            contentType(ContentType.Application.Json)
            setBody(cuerpo)
            timeout { requestTimeoutMillis = ESPERA_SERVIDOR_DORMIDO_MS }
        }
    },
    leer = { it.body<T>() }
)

suspend fun marcarAvisosLeidos(token: String): ApiResult<Unit> = peticion(
    hacer = { client.post("$BASE_URL/notificaciones/leidas") { bearerAuth(token) } },
    leer = { }
)

suspend fun crearRespaldo(token: String): ApiResult<InfoRespaldo> = enviar(token, "/respaldos")

// ---- Punto 14: repartidores ----
suspend fun listarRepartidores(token: String): ApiResult<List<ResumenRepartidor>> = obtener(token, "/repartidores")

suspend fun actualizarRepartidor(token: String, username: String, cambio: CambioRepartidor): ApiResult<PerfilRepartidor> =
    enviarJson(token, "/repartidores/${username.encodeURLPathPart()}", cambio)

suspend fun historialAsignaciones(token: String): ApiResult<List<RegistroBitacora>> = obtener(token, "/asignaciones/historial")

suspend fun miFichaRepartidor(token: String): ApiResult<PerfilRepartidor> = obtener(token, "/repartidores/yo")

suspend fun cambiarMiDisponibilidad(token: String, disponibilidad: String): ApiResult<PerfilRepartidor> =
    enviarJson(token, "/repartidores/yo/disponibilidad", CambioDisponibilidad(disponibilidad))

suspend fun enviarMiUbicacionRepartidor(token: String, lat: Double, lon: Double): ApiResult<PerfilRepartidor> =
    enviarJson(token, "/repartidores/yo/ubicacion", Ubicacion(lat, lon))

// ---- Punto 17: ubicación de la casa y mapa ----
suspend fun guardarUbicacionCasa(token: String, lat: Double, lon: Double): ApiResult<Perfil> =
    enviarJson(token, "/usuarios/yo/ubicacion", Ubicacion(lat, lon))

/** Público. `null` si no hay red. */
suspend fun obtenerCallesMapa(): List<CalleMapa>? = try {
    client.get("$BASE_URL/calles/mapa") { timeout { requestTimeoutMillis = ESPERA_SERVIDOR_DORMIDO_MS } }
        .takeIf { it.status.isSuccess() }?.body<List<CalleMapa>>()
} catch (e: kotlin.coroutines.cancellation.CancellationException) {
    throw e
} catch (e: Throwable) {
    null
}

// ---- Punto 13: cambio de domicilio ----
suspend fun pedirCambioDomicilio(token: String, calleNueva: String, motivo: String): ApiResult<CambioDomicilio> =
    enviarJson(token, "/usuarios/yo/cambio-domicilio", PeticionCambioDomicilio(calleNueva, motivo))

suspend fun misCambiosDomicilio(token: String): ApiResult<List<CambioDomicilio>> = obtener(token, "/usuarios/yo/cambio-domicilio")

suspend fun listarCambiosDomicilio(token: String): ApiResult<List<CambioDomicilio>> = obtener(token, "/cambios-domicilio")

suspend fun resolverCambioDomicilio(token: String, id: String, aprobar: Boolean, comentario: String?): ApiResult<CambioDomicilio> =
    enviarJson(token, "/cambios-domicilio/$id/resolver", ResolucionCambioDomicilio(aprobar, comentario))

// ---- Fase 5: pago predial ----
suspend fun obtenerEstadoPredial(token: String): ApiResult<EstadoPredial> = obtener(token, "/pagos-prediales/estado")

suspend fun obtenerAdeudos(token: String): ApiResult<List<EstadoPredial>> = obtener(token, "/predial/adeudos")

suspend fun revisarPago(token: String, id: String, revision: RevisionPago): ApiResult<PagoPredialResponse> =
    enviarJson(token, "/pagos-prediales/$id/revision", revision)

suspend fun restaurarRespaldo(token: String, id: String, categorias: List<String>, modo: String): ApiResult<ResultadoRestauracion> =
    enviarJson(token, "/respaldos/$id/restaurar", PeticionRestauracion(categorias, modo, confirmar = true))

suspend fun recuperarDePapelera(token: String, ids: List<String>): ApiResult<ResultadoRecuperar> =
    enviarJson(token, "/papelera/recuperar", PeticionRecuperar(ids))

suspend fun eliminarSolicitud(token: String, id: String): ApiResult<ElementoPapelera> = enviar(token, "/solicitudes/$id/eliminar")

suspend fun eliminarUsuario(token: String, username: String): ApiResult<ElementoPapelera> =
    enviar(token, "/usuarios/${username.encodeURLPathPart()}/eliminar")

suspend fun eliminarPago(token: String, id: String): ApiResult<ElementoPapelera> = enviar(token, "/pagos-prediales/$id/eliminar")

suspend fun agregarCalle(token: String, nombre: String): ApiResult<CalleCatalogo> = enviarJson(token, "/calles", NuevaCalle(nombre))

/** Portada: público, sin sesión. `null` si no hay red. */
suspend fun obtenerResumenPublico(): ResumenPublico? = try {
    client.get("$BASE_URL/publico/resumen") { timeout { requestTimeoutMillis = ESPERA_SERVIDOR_DORMIDO_MS } }
        .takeIf { it.status.isSuccess() }?.body<ResumenPublico>()
} catch (e: kotlin.coroutines.cancellation.CancellationException) {
    throw e
} catch (e: Throwable) {
    null
}
