package com.logue

import io.ktor.http.*
import io.ktor.server.application.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId

/** Estados de una solicitud de pipa. Los cuatro de la propuesta (SEG-01) más "en camino" y "cancelada". */
object EstadoSolicitud {
    const val RECIBIDA = "RECIBIDA"
    const val EN_PROCESO = "EN_PROCESO"
    const val PROGRAMADA = "PROGRAMADA"
    const val EN_CAMINO = "EN_CAMINO"
    const val ENTREGADA = "ENTREGADA"
    const val CANCELADA = "CANCELADA"
    /** El repartidor llegó pero no pudo entregar (nadie en casa, acceso cerrado...). Integración con AquaGo móvil. */
    const val NO_ENTREGADA = "NO_ENTREGADA"
    /** Punto 14: el repartidor ya está en el domicilio llenando el tinaco. */
    const val EN_ATENCION = "EN_ATENCION"
}

/**
 * Solicitud de agua. [dia] (`2026-11-09`) y [hora] (`10:00`) son la fecha y la hora de la cita en
 * la zona horaria de la colonia (America/Mexico_City), guardadas como texto para que la app las
 * muestre sin convertir zonas. [repartidor] es el usuario del operador asignado, o `null` si falta asignar.
 */
@kotlinx.serialization.Serializable
data class Solicitud(
    val id: String,
    val username: String,
    val dia: String,
    val hora: String,
    val capacidadLitros: Int,
    val domicilio: String,
    val colonia: String,
    val estado: String,
    val repartidor: String? = null,
    // --- Campos agregados en la integración con AquaGo móvil (todos opcionales: los JSON viejos siguen sirviendo) ---
    /** Referencia del domicilio que escribe el ciudadano ("portón verde"). */
    val referencia: String? = null,
    /** Notas para el repartidor. */
    val notas: String? = null,
    /** Litros que el repartidor dejó al cerrar la entrega. */
    val litrosEntregados: Int? = null,
    /** Observación del repartidor (motivo de no entrega, etc.). */
    val observacion: String? = null,
    /** Lugar de la parada en la ruta del día (1, 2, 3...). Si falta, la ruta se ordena por hora. */
    val orden: Int? = null,
    /** Cuándo se creó y cuándo cambió por última vez (ISO-8601). Sirve para resolver conflictos de la sincronización. */
    val creadaEn: String? = null,
    val actualizadoEn: String? = null,
    // --- Planeación (Planeacion.kt): folio de la cita, pipa asignada y cálculo de litros de la familia ---
    /** Folio único de la cita (AG-AAAA-NNNNN). El repartidor lo confirma al entregar. */
    val folio: String? = null,
    /** Número de pipa que lleva el agua (1, 2 o 3 con los parámetros de fábrica). */
    val pipa: Int? = null,
    /** Personas que viven en la casa (las escribe el ciudadano al pedir la pipa). */
    val integrantes: Int? = null,
    /** Litros que necesita la familia a la semana (integrantes × litros por persona). */
    val litrosSemanales: Int? = null,
    // --- Puntos 14 y 17: solo en las respuestas al repartidor (no se guardan con la solicitud) ---
    val nombreCiudadano: String? = null,
    val telefonoCiudadano: String? = null,
    val lat: Double? = null,
    val lon: Double? = null
)

/**
 * Guarda las solicitudes en `<DATA_DIR>/solicitudes.json`. Hoy solo se leen (SOL-01, ENT-01, ADM-01);
 * crearlas es SOL-03 y asignarlas ADM-03/ADM-04, que usarán [add] y [replace].
 */
class SolicitudStore(
    private val file: File? = null,
    initial: List<Solicitud> = emptyList(),
    /** `false` cuando las solicitudes ya vienen de la tabla (Fase 2) y no hay que leer el archivo. */
    leerArchivo: Boolean = true
) {
    private val json = Json { prettyPrint = true; encodeDefaults = true }
    private val items = ArrayList<Solicitud>()

    init {
        val archivo = file
        if (leerArchivo && archivo != null && archivo.isFile) {
            runCatching { json.decodeFromString(ListSerializer(Solicitud.serializer()), archivo.readText()) }
                .getOrNull()?.let { items.addAll(it) }
        }
        initial.forEach { items.add(it) }
    }

    @Synchronized
    fun add(solicitud: Solicitud) {
        items.add(solicitud)
        persist()
        TablasDb.guardarSolicitud(solicitud)
    }

    @Synchronized
    fun replace(solicitud: Solicitud): Boolean {
        val i = items.indexOfFirst { it.id == solicitud.id }
        if (i < 0) return false
        items[i] = solicitud
        persist()
        TablasDb.guardarSolicitud(solicitud)
        return true
    }

    /** Quita la solicitud (Fase 7: va a la papelera; en la tabla solo se marca como eliminada). */
    @Synchronized
    fun remove(id: String, por: String = ""): Solicitud? {
        val i = items.indexOfFirst { it.id == id }
        if (i < 0) return null
        val quitada = items.removeAt(i)
        persist()
        TablasDb.marcarEliminado("solicitudes", "id", quitada.id, por)
        return quitada
    }

    /** Más recientes primero. */
    @Synchronized
    fun all(): List<Solicitud> = items.sortedWith(compareByDescending<Solicitud> { it.dia }.thenByDescending { it.hora })

    @Synchronized
    fun find(id: String): Solicitud? = items.firstOrNull { it.id == id }

    fun of(username: String): List<Solicitud> = all().filter { it.username.equals(username, ignoreCase = true) }

    /** Entregas de un repartidor en un día, en el orden de la ruta (por hora). */
    fun route(repartidor: String, dia: String): List<Solicitud> =
        all().filter { it.repartidor.equals(repartidor, ignoreCase = true) && it.dia == dia && it.estado != EstadoSolicitud.CANCELADA }
            .sortedWith(compareBy<Solicitud>({ it.orden ?: Int.MAX_VALUE }, { it.hora }))

    private fun persist() {
        val target = file ?: return
        target.absoluteFile.parentFile?.mkdirs()
        target.writeText(json.encodeToString(ListSerializer(Solicitud.serializer()), items))
        BaseDatos.respaldar(target)
    }
}

fun defaultSolicitudStore(): SolicitudStore {
    val file = File(dataDir(), "solicitudes.json")
    // Fase 2: con la base de datos activa, las solicitudes salen de la tabla `solicitudes`
    return if (TablasDb.activa) SolicitudStore(file, TablasDb.solicitudes(), leerArchivo = false) else SolicitudStore(file)
}

/** Zona horaria de la colonia (variable de entorno APP_TZ, por omisión America/Mexico_City). */
fun appZone(): ZoneId = ZoneId.of(System.getenv("APP_TZ") ?: "America/Mexico_City")

fun Route.solicitudesRoutes(
    solicitudes: SolicitudStore,
    clock: Clock = Clock.systemUTC(),
    /** Punto 14/17: agrega nombre, teléfono y ubicación del ciudadano a la ruta del repartidor. */
    enriquecer: (List<Solicitud>) -> List<Solicitud> = { it }
) {

    // GET /solicitudes -> el ciudadano recibe solo las suyas; el delegado, todas. Más recientes primero.
    //   -> 200 + [Solicitud] | 401 sin sesión | 403 operador
    get("/solicitudes") {
        if (!call.requireRole(Roles.CIUDADANO, Roles.ADMIN)) return@get
        val me = call.session
        call.respond(if (me.role == Roles.ADMIN) solicitudes.all() else solicitudes.of(me.username))
    }

    // GET /entregas?dia=2026-11-09 -> la ruta del repartidor (por omisión, la de hoy), en orden de hora.
    //   -> 200 + [Solicitud] | 400 día inválido | 403 si no es operador
    get("/entregas") {
        if (!call.requireRole(Roles.OPERADOR)) return@get
        val pedido = call.request.queryParameters["dia"]?.trim()?.takeIf { it.isNotEmpty() }
        val dia = if (pedido == null) {
            LocalDate.now(clock.withZone(appZone())).toString()
        } else {
            runCatching { LocalDate.parse(pedido).toString() }.getOrNull() ?: run {
                call.respond(HttpStatusCode.BadRequest, "El día debe tener el formato AAAA-MM-DD")
                return@get
            }
        }
        // ?proximas=true: la de hoy y las de los próximos días (para tenerlas en el teléfono sin datos)
        val proximas = call.request.queryParameters["proximas"] == "true" && pedido == null
        val lista = if (proximas) {
            solicitudes.all()
                .filter { it.repartidor.equals(call.session.username, ignoreCase = true) && it.dia >= dia && it.estado != EstadoSolicitud.CANCELADA }
                .filter { it.dia == dia || it.estado !in setOf(EstadoSolicitud.ENTREGADA, EstadoSolicitud.NO_ENTREGADA) }
                .sortedWith(compareBy<Solicitud>({ it.dia }, { it.orden ?: Int.MAX_VALUE }, { it.hora }))
        } else {
            solicitudes.route(call.session.username, dia)
        }
        call.respond(enriquecer(lista))
    }
}
