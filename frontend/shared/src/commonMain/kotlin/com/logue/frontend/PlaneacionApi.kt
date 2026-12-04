package com.logue.frontend

import io.ktor.client.call.*
import io.ktor.client.plugins.timeout
import io.ktor.client.request.*
import io.ktor.http.*
import kotlinx.serialization.Serializable

/*
 * Cálculo de litros semanales, planeación en pipas, parámetros y notificaciones push
 * (backend: Planeacion.kt y Push.kt). Mismo token y mismo manejo de errores (ApiResult).
 */

@Serializable
data class Pipa(val numero: Int, val nombre: String, val capacidadLitros: Int)

@Serializable
data class Parametros(
    val litrosPorPersonaSemana: Int = 700,
    val viajesPorDia: Int = 4,
    val pipas: List<Pipa> = listOf(Pipa(1, "Pipa 1", 10_000), Pipa(2, "Pipa 2", 10_000), Pipa(3, "Pipa 3", 10_000))
)

@Serializable
data class CitaPlaneada(
    val id: String,
    val folio: String? = null,
    val hora: String,
    val ciudadano: String,
    val domicilio: String,
    val litros: Int,
    val estado: String,
    val repartidor: String? = null
)

@Serializable
data class PipaDelDia(
    val numero: Int,
    val nombre: String,
    val capacidadDia: Int,
    val litros: Int,
    val viajes: Int,
    val citas: List<CitaPlaneada> = emptyList()
)

@Serializable
data class DiaPlaneado(val dia: String, val pipas: List<PipaDelDia> = emptyList(), val sinPipa: List<CitaPlaneada> = emptyList())

@Serializable
data class PlaneacionSemana(
    val desde: String,
    val hasta: String,
    val parametros: Parametros = Parametros(),
    val dias: List<DiaPlaneado> = emptyList(),
    val totalLitros: Int = 0,
    val totalCitas: Int = 0
)

@Serializable
data class ResultadoRecalculo(val desde: String, val hasta: String, val cambiadas: Int, val total: Int)

@Serializable
data class CambioPipa(val pipa: Int)

@Serializable
data class TokenPush(val token: String)

/** Litros que necesita la familia en una semana (igual que en el servidor). */
fun litrosSemanales(integrantes: Int, p: Parametros): Int = integrantes * p.litrosPorPersonaSemana

/** Últimos parámetros que respondió el servidor (para calcular y elegir pipa aun sin conexión). */
object ParametrosLocales {
    private const val CLAVE = "parametros"
    private val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }

    fun leer(): Parametros = runCatching {
        Plataforma.almacen.leer(CLAVE)?.let { json.decodeFromString(Parametros.serializer(), it) }
    }.getOrNull() ?: Parametros()

    fun guardar(p: Parametros) {
        runCatching { Plataforma.almacen.guardar(CLAVE, json.encodeToString(Parametros.serializer(), p)) }
    }
}

suspend fun obtenerParametros(token: String): ApiResult<Parametros> = peticion(
    hacer = {
        client.get("$BASE_URL/parametros") {
            bearerAuth(token)
            timeout { requestTimeoutMillis = ESPERA_SERVIDOR_DORMIDO_MS }
        }
    },
    leer = { it.body<Parametros>().also { p -> ParametrosLocales.guardar(p) } }
)

suspend fun guardarParametros(token: String, p: Parametros): ApiResult<Parametros> = peticion(
    hacer = {
        client.put("$BASE_URL/parametros") {
            bearerAuth(token)
            contentType(ContentType.Application.Json)
            setBody(p)
            timeout { requestTimeoutMillis = ESPERA_SERVIDOR_DORMIDO_MS }
        }
    },
    leer = { it.body<Parametros>().also { nuevo -> ParametrosLocales.guardar(nuevo) } }
)

suspend fun obtenerPlaneacion(token: String, desde: String? = null): ApiResult<PlaneacionSemana> = peticion(
    hacer = {
        client.get("$BASE_URL/planeacion") {
            bearerAuth(token)
            if (desde != null) parameter("desde", desde)
            timeout { requestTimeoutMillis = ESPERA_SERVIDOR_DORMIDO_MS }
        }
    },
    leer = { it.body<PlaneacionSemana>() }
)

suspend fun recalcularPlaneacion(token: String, desde: String? = null): ApiResult<ResultadoRecalculo> = peticion(
    hacer = {
        client.post("$BASE_URL/planeacion/recalcular") {
            bearerAuth(token)
            if (desde != null) parameter("desde", desde)
            timeout { requestTimeoutMillis = ESPERA_SERVIDOR_DORMIDO_MS }
        }
    },
    leer = { it.body<ResultadoRecalculo>() }
)

suspend fun cambiarPipa(token: String, id: String, pipa: Int): ApiResult<Solicitud> = peticion(
    hacer = {
        client.patch("$BASE_URL/solicitudes/$id/pipa") {
            bearerAuth(token)
            contentType(ContentType.Application.Json)
            setBody(CambioPipa(pipa))
            timeout { requestTimeoutMillis = ESPERA_SERVIDOR_DORMIDO_MS }
        }
    },
    leer = { it.body<Solicitud>() }
)

/** Registra el teléfono para recibir notificaciones push (Firebase). */
suspend fun registrarTokenPush(token: String, tokenPush: String): ApiResult<Unit> = peticion(
    hacer = {
        client.post("$BASE_URL/usuarios/yo/push-token") {
            bearerAuth(token)
            contentType(ContentType.Application.Json)
            setBody(TokenPush(tokenPush))
        }
    },
    leer = { }
)
