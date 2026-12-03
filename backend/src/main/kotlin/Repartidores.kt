package com.logue

import io.ktor.http.*
import io.ktor.server.application.*
import io.ktor.server.request.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import kotlinx.serialization.Serializable
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.cos
import kotlin.math.sqrt

/*
 * PUNTO 14 — REPARTIDORES Y ASIGNACIÓN AUTOMÁTICA.
 *
 * Cada repartidor (cuenta OPERADOR) tiene una ficha: número de empleado, disponibilidad, calles (zonas) que
 * atiende, cuántas pipas puede llevar al día y su última ubicación (si la comparte).
 *
 * Cuando un ciudadano pide pipa, se busca al repartidor más adecuado:
 *   1. cuenta activa y DISPONIBLE;
 *   2. que atienda la calle del domicilio (o que no tenga zonas: atiende toda la colonia);
 *   3. que no tenga ya otra entrega a esa misma hora y que no haya llegado a su capacidad del día;
 *   4. entre los que quedan: primero quien tiene esa calle como zona propia, luego el de menos entregas ese día,
 *      luego el de menos pendientes en total y, si se sabe, el que está más cerca.
 * Si nadie cumple, la solicitud queda «Pendiente de asignación» (RECIBIDA) y se avisa al delegado.
 * El delegado siempre puede reasignar a mano.
 *
 * Punto 17: el ciudadano puede guardar la ubicación GPS de su casa; el repartidor la recibe con su ruta
 * (también se queda en el teléfono para usarla sin datos).
 */

object Disponibilidad {
    const val DISPONIBLE = "DISPONIBLE"
    const val OCUPADO = "OCUPADO"
    const val FUERA_DE_SERVICIO = "FUERA_DE_SERVICIO"
    const val INACTIVO = "INACTIVO"
    val TODAS = setOf(DISPONIBLE, OCUPADO, FUERA_DE_SERVICIO, INACTIVO)
}

@Serializable
data class PerfilRepartidor(
    val username: String,
    val numeroEmpleado: String = "",
    val disponibilidad: String = Disponibilidad.DISPONIBLE,
    /** Calles que atiende. Vacío = toda la colonia. */
    val zonas: List<String> = emptyList(),
    /** Pipas que puede llevar en un día. */
    val capacidadDiaria: Int = 8,
    val lat: Double? = null,
    val lon: Double? = null,
    val ubicacionEn: String? = null
)

/** Lo que ve el delegado de cada repartidor. */
@Serializable
data class ResumenRepartidor(
    val perfil: PerfilRepartidor,
    val nombre: String,
    val telefono: String,
    val cuenta: String,
    val pendientes: Int,
    val hoy: Int,
    val completadas: Int,
    val noRealizadas: Int,
    val historial: Int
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

private val FINALES = setOf(EstadoSolicitud.ENTREGADA, EstadoSolicitud.NO_ENTREGADA, EstadoSolicitud.CANCELADA)

class Repartidores(
    dir: File,
    private val users: UserRepository,
    private val solicitudes: SolicitudStore,
    private val gestion: Gestion,
    private val clock: Clock = Clock.systemUTC()
) {
    private val fichas = ColeccionJson(File(dir, "repartidores.json"), PerfilRepartidor.serializer())

    private fun hoy() = LocalDate.now(clock.withZone(appZone())).toString()

    fun perfil(username: String): PerfilRepartidor =
        fichas.todos().firstOrNull { it.username.equals(username, ignoreCase = true) } ?: PerfilRepartidor(username = username)

    private fun guardar(p: PerfilRepartidor) {
        fichas.cambiar { lista ->
            val i = lista.indexOfFirst { it.username.equals(p.username, ignoreCase = true) }
            if (i >= 0) lista[i] = p else lista.add(p)
        }
    }

    fun resumenes(): List<ResumenRepartidor> {
        val todas = solicitudes.all()
        val dia = hoy()
        return users.all().filter { it.role == Roles.OPERADOR }.map { u ->
            val suyas = todas.filter { it.repartidor.equals(u.username, ignoreCase = true) }
            ResumenRepartidor(
                perfil = perfil(u.username),
                nombre = u.nombre.ifBlank { u.username },
                telefono = u.telefono,
                cuenta = u.estado,
                pendientes = suyas.count { it.estado !in FINALES },
                hoy = suyas.count { it.dia == dia && it.estado != EstadoSolicitud.CANCELADA },
                completadas = suyas.count { it.estado == EstadoSolicitud.ENTREGADA },
                noRealizadas = suyas.count { it.estado == EstadoSolicitud.NO_ENTREGADA },
                historial = suyas.size
            )
        }.sortedBy { it.nombre }
    }

    /** El delegado cambia la ficha. Lanza [IllegalStateException] con el motivo si algo no es válido. */
    fun actualizar(username: String, cambio: CambioRepartidor, por: String): PerfilRepartidor {
        val u = users.find(username) ?: error("El repartidor no existe")
        check(u.role == Roles.OPERADOR) { "Esa cuenta no es de repartidor" }
        val antes = perfil(u.username)
        val disponibilidad = cambio.disponibilidad?.trim()?.uppercase() ?: antes.disponibilidad
        check(disponibilidad in Disponibilidad.TODAS) { "Disponibilidad no válida" }
        val numero = cambio.numeroEmpleado?.trim() ?: antes.numeroEmpleado
        check(numero.length <= 20) { "El número de empleado es demasiado largo" }
        if (numero.isNotEmpty()) {
            check(fichas.todos().none { !it.username.equals(u.username, true) && it.numeroEmpleado.equals(numero, true) }) {
                "Ese número de empleado ya lo tiene otro repartidor"
            }
        }
        val oficiales = Calles.catalogo().associateBy { claveCalle(it.nombre) }
        val zonas = cambio.zonas?.map { z ->
            oficiales[claveCalle(z)]?.nombre ?: error("La calle «$z» no está en la lista")
        }?.distinct() ?: antes.zonas
        val capacidad = cambio.capacidadDiaria ?: antes.capacidadDiaria
        check(capacidad in 1..50) { "La capacidad debe ser de 1 a 50 pipas por día" }
        val nuevo = antes.copy(username = u.username, numeroEmpleado = numero, disponibilidad = disponibilidad, zonas = zonas, capacidadDiaria = capacidad)
        guardar(nuevo)
        gestion.registrar(por, "EDITAR_REPARTIDOR", "USUARIO", u.username, "Ficha del repartidor",
            "${antes.disponibilidad} · ${antes.zonas.joinToString().ifEmpty { "toda la colonia" }} · ${antes.capacidadDiaria}/día",
            "${nuevo.disponibilidad} · ${nuevo.zonas.joinToString().ifEmpty { "toda la colonia" }} · ${nuevo.capacidadDiaria}/día")
        return nuevo
    }

    /** El repartidor cambia su disponibilidad desde su app (no puede ponerse INACTIVO: eso lo decide el delegado). */
    fun cambiarDisponibilidad(username: String, disponibilidad: String): PerfilRepartidor {
        val d = disponibilidad.trim().uppercase()
        check(d in setOf(Disponibilidad.DISPONIBLE, Disponibilidad.OCUPADO, Disponibilidad.FUERA_DE_SERVICIO)) { "Disponibilidad no válida" }
        val antes = perfil(username)
        check(antes.disponibilidad != Disponibilidad.INACTIVO) { "El delegado te marcó como inactivo" }
        val nuevo = antes.copy(disponibilidad = d)
        guardar(nuevo)
        gestion.registrar(username, "DISPONIBILIDAD", "USUARIO", username, "El repartidor cambió su disponibilidad", antes.disponibilidad, d)
        return nuevo
    }

    fun guardarUbicacion(username: String, u: Ubicacion): PerfilRepartidor {
        check(u.lat in -90.0..90.0 && u.lon in -180.0..180.0) { "Ubicación no válida" }
        val nuevo = perfil(username).copy(lat = u.lat, lon = u.lon, ubicacionEn = Instant.now(clock).toString())
        guardar(nuevo)
        return nuevo
    }

    /** El mejor repartidor para la solicitud, o `null` si nadie puede (queda pendiente de asignación). */
    fun elegir(s: Solicitud): String? {
        val todas = solicitudes.all().filter { it.estado != EstadoSolicitud.CANCELADA }
        val calle = nombreDeCalle(s.domicilio.replace(Regex("(?i)\\s*s\\s*/\\s*n\\s*$"), ""))?.let { claveCalle(it) }.orEmpty()
        val ciudadano = users.find(s.username)
        data class Candidato(val username: String, val zonaPropia: Boolean, val delDia: Int, val pendientes: Int, val distancia: Double)
        val candidatos = users.all()
            .filter { it.role == Roles.OPERADOR && it.estado == EstadoCuenta.ACTIVA }
            .mapNotNull { u ->
                val p = perfil(u.username)
                if (p.disponibilidad != Disponibilidad.DISPONIBLE) return@mapNotNull null
                val zonas = p.zonas.map { claveCalle(it) }
                if (zonas.isNotEmpty() && calle !in zonas) return@mapNotNull null
                val suyas = todas.filter { it.repartidor.equals(u.username, ignoreCase = true) && it.id != s.id }
                val delDia = suyas.count { it.dia == s.dia }
                if (delDia >= p.capacidadDiaria) return@mapNotNull null
                if (suyas.any { it.dia == s.dia && it.hora == s.hora && it.estado !in FINALES }) return@mapNotNull null
                val distancia = if (p.lat != null && p.lon != null && ciudadano?.lat != null && ciudadano.lon != null) {
                    distanciaKm(p.lat, p.lon, ciudadano.lat, ciudadano.lon)
                } else Double.MAX_VALUE
                Candidato(u.username, zonas.isNotEmpty(), delDia, suyas.count { it.estado !in FINALES }, distancia)
            }
        return candidatos.sortedWith(
            compareByDescending<Candidato> { it.zonaPropia }
                .thenBy { it.delDia }
                .thenBy { it.pendientes }
                .thenBy { it.distancia }
                .thenBy { it.username }
        ).firstOrNull()?.username
    }

    /** Asignaciones (automáticas y a mano), lo más reciente primero. */
    fun historial(): List<RegistroBitacora> =
        gestion.consultarBitacora(entidad = "SOLICITUD", limite = 1_000)
            .filter { it.operacion in setOf("ASIGNAR", "ASIGNAR_AUTO", "DESASIGNAR") }
            .take(300)

    /** La ruta del repartidor con lo que necesita en la calle: nombre, teléfono y ubicación de cada casa. */
    fun enriquecer(lista: List<Solicitud>): List<Solicitud> = lista.map { s ->
        val c = users.find(s.username)
        s.copy(
            nombreCiudadano = c?.nombre?.ifBlank { null } ?: c?.username,
            telefonoCiudadano = c?.telefono?.ifBlank { null },
            lat = c?.lat,
            lon = c?.lon
        )
    }
}

/** Distancia aproximada en km (suficiente dentro de una colonia). */
fun distanciaKm(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
    val x = (lon2 - lon1) * cos(Math.toRadians((lat1 + lat2) / 2)) * 111.32
    val y = (lat2 - lat1) * 110.57
    return sqrt(x * x + y * y)
}

/** `true` si el punto cae en Las Camelinas (el área de sus calles, con unos 400 m de margen). */
fun dentroDeLaColonia(lat: Double, lon: Double): Boolean {
    val puntos = Calles.semilla.flatMap { it.trazos.flatten() }.filter { it.size >= 2 }
    if (puntos.isEmpty()) return true
    val margen = 0.004
    return lat in (puntos.minOf { it[0] } - margen)..(puntos.maxOf { it[0] } + margen) &&
        lon in (puntos.minOf { it[1] } - margen)..(puntos.maxOf { it[1] } + margen)
}

private suspend inline fun <reified T : Any> ApplicationCall.leerJson(): T? = try {
    receive<T>()
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    respond(HttpStatusCode.BadRequest, "Solicitud inválida")
    null
}

/** Rutas del punto 14 y 17 (dentro de authenticate). */
fun Route.repartidoresRoutes(repartidores: Repartidores, users: UserRepository, gestion: Gestion) {
    get("/repartidores") {
        if (!call.requireRole(Roles.ADMIN)) return@get
        call.respond(repartidores.resumenes())
    }
    post("/repartidores/{username}") {
        if (!call.requireRole(Roles.ADMIN)) return@post
        val req = call.leerJson<CambioRepartidor>() ?: return@post
        try {
            call.respond(repartidores.actualizar(call.parameters["username"].orEmpty(), req, call.session.username))
        } catch (ex: IllegalStateException) {
            call.respond(HttpStatusCode.BadRequest, ex.message ?: "No se pudo guardar")
        }
    }
    get("/asignaciones/historial") {
        if (!call.requireRole(Roles.ADMIN)) return@get
        call.respond(repartidores.historial())
    }
    get("/repartidores/yo") {
        if (!call.requireRole(Roles.OPERADOR)) return@get
        call.respond(repartidores.perfil(call.session.username))
    }
    post("/repartidores/yo/disponibilidad") {
        if (!call.requireRole(Roles.OPERADOR)) return@post
        val req = call.leerJson<CambioDisponibilidad>() ?: return@post
        try {
            call.respond(repartidores.cambiarDisponibilidad(call.session.username, req.disponibilidad))
        } catch (ex: IllegalStateException) {
            call.respond(HttpStatusCode.BadRequest, ex.message ?: "No se pudo cambiar")
        }
    }
    post("/repartidores/yo/ubicacion") {
        if (!call.requireRole(Roles.OPERADOR)) return@post
        val req = call.leerJson<Ubicacion>() ?: return@post
        try {
            call.respond(repartidores.guardarUbicacion(call.session.username, req))
        } catch (ex: IllegalStateException) {
            call.respond(HttpStatusCode.BadRequest, ex.message ?: "Ubicación no válida")
        }
    }
    // POST /usuarios/yo/ubicacion {lat, lon} -> el ciudadano guarda dónde está su casa (debe estar en la colonia)
    post("/usuarios/yo/ubicacion") {
        if (!call.requireRole(Roles.CIUDADANO)) return@post
        val req = call.leerJson<Ubicacion>() ?: return@post
        val u = users.find(call.session.username)
        when {
            u == null -> call.respond(HttpStatusCode.NotFound)
            !dentroDeLaColonia(req.lat, req.lon) ->
                call.respond(HttpStatusCode.BadRequest, "Esa ubicación no está en $COLONIA_AUTORIZADA. Guárdala estando en tu casa")
            else -> {
                val nuevo = u.copy(lat = req.lat, lon = req.lon)
                users.update(nuevo)
                gestion.registrar(u.username, "GUARDAR_UBICACION", "USUARIO", u.username, "Ubicación GPS de la casa",
                    u.lat?.let { "${u.lat}, ${u.lon}" }, "${req.lat}, ${req.lon}")
                call.respond(nuevo.toPerfil())
            }
        }
    }
}
