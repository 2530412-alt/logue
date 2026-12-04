package com.logue

import io.ktor.http.*
import io.ktor.server.request.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.time.Clock
import java.time.LocalDate
import kotlin.coroutines.cancellation.CancellationException

// =====================================================================================================
//  CÁLCULO DE LITROS, PLANEACIÓN EN TRES PIPAS Y FOLIO DE CITA (SRS: RF-017, RF-018, RF-019, RF-020,
//  RNF-F-001 y RNF-M-002; casos de prueba CP-030, CP-031, CP-032, CP-033, CP-058 y CP-065)
//
//  - Litros semanales por familia = integrantes × litros por persona a la semana.
//  - Cada cita recibe un folio único AG-AAAA-NNNNN que el ciudadano ve y el repartidor confirma.
//  - Las solicitudes activas de cada día se reparten entre las pipas: cada una va a la pipa con menos
//    litros asignados ese día (empate: la de número menor), en orden de hora. Con los mismos datos el
//    resultado siempre es el mismo.
//  - Los parámetros (litros por persona, pipas, capacidad y viajes por día) se cambian desde el panel
//    del delegado y se guardan en <DATA_DIR>/parametros.json (y en Postgres): no hay que tocar el código.
// =====================================================================================================

@Serializable
data class Pipa(val numero: Int, val nombre: String, val capacidadLitros: Int)

@Serializable
data class Parametros(
    /** Litros que necesita una persona a la semana (100 L al día por persona). */
    val litrosPorPersonaSemana: Int = 700,
    /** Viajes que puede hacer cada pipa en un día. */
    val viajesPorDia: Int = 4,
    val pipas: List<Pipa> = listOf(
        Pipa(1, "Pipa 1", 10_000),
        Pipa(2, "Pipa 2", 10_000),
        Pipa(3, "Pipa 3", 10_000)
    )
)

/** Revisa que los parámetros tengan sentido. Devuelve el mensaje de error o `null`. */
fun validarParametros(p: Parametros): String? = when {
    p.litrosPorPersonaSemana !in 1..5_000 -> "Los litros por persona deben estar entre 1 y 5,000"
    p.viajesPorDia !in 1..20 -> "Los viajes por día deben estar entre 1 y 20"
    p.pipas.isEmpty() -> "Debe haber al menos una pipa"
    p.pipas.size > 10 -> "Máximo 10 pipas"
    p.pipas.map { it.numero }.toSet().size != p.pipas.size -> "Hay números de pipa repetidos"
    p.pipas.any { it.numero !in 1..99 } -> "El número de pipa debe estar entre 1 y 99"
    p.pipas.any { it.nombre.isBlank() || it.nombre.length > 40 } -> "Escribe el nombre de cada pipa (máximo 40 letras)"
    p.pipas.any { it.capacidadLitros !in 1_000..50_000 } -> "La capacidad de cada pipa debe estar entre 1,000 y 50,000 litros"
    else -> null
}

/** Guarda los parámetros del cálculo y la planeación. */
class ParametrosStore(private val file: File? = null) {
    private val json = Json { prettyPrint = true; encodeDefaults = true; ignoreUnknownKeys = true }

    @Volatile
    private var actuales: Parametros = file?.takeIf { it.isFile }
        ?.let { runCatching { json.decodeFromString(Parametros.serializer(), it.readText()) }.getOrNull() }
        ?: Parametros()

    fun get(): Parametros = actuales

    @Synchronized
    fun set(p: Parametros) {
        actuales = p.copy(pipas = p.pipas.sortedBy { it.numero }.map { it.copy(nombre = it.nombre.trim()) })
        val target = file ?: return
        target.absoluteFile.parentFile?.mkdirs()
        target.writeText(json.encodeToString(Parametros.serializer(), actuales))
        BaseDatos.respaldar(target)
    }
}

fun defaultParametrosStore() = ParametrosStore(File(dataDir(), "parametros.json"))

/** RF-017: litros que necesita la familia en una semana. */
fun litrosSemanales(integrantes: Int, p: Parametros): Int = integrantes * p.litrosPorPersonaSemana

/** Estados que ya no cuentan para la planeación (la pipa no va a salir). */
private val FUERA_DE_PLANEACION = setOf(EstadoSolicitud.CANCELADA, EstadoSolicitud.NO_ENTREGADA)

private val FOLIO = Regex("""^AG-(\d{4})-(\d{5})$""")

/** RF-018: siguiente folio libre, AG-AAAA-NNNNN (el consecutivo sigue aunque cambie el año). */
fun siguienteFolio(existentes: List<Solicitud>, anio: Int): String {
    val ultimo = existentes.mapNotNull { s -> s.folio?.let { FOLIO.find(it)?.groupValues?.get(2)?.toIntOrNull() } }.maxOrNull() ?: 0
    return "AG-$anio-${(ultimo + 1).toString().padStart(5, '0')}"
}

object Planeador {
    /**
     * RF-019: reparte las solicitudes de UN día entre las pipas. Determinista (RNF-F-001):
     * ordena por hora e id y manda cada una a la pipa con menos litros ese día.
     * Devuelve id de solicitud -> número de pipa.
     */
    fun repartirDia(delDia: List<Solicitud>, p: Parametros): Map<String, Int> {
        if (p.pipas.isEmpty()) return emptyMap()
        val carga = p.pipas.associate { it.numero to 0 }.toMutableMap()
        val resultado = LinkedHashMap<String, Int>()
        delDia.filter { it.estado !in FUERA_DE_PLANEACION }
            .sortedWith(compareBy<Solicitud>({ it.hora }, { it.id }))
            .forEach { s ->
                val pipa = p.pipas.minWith(compareBy<Pipa>({ carga.getValue(it.numero) }, { it.numero })).numero
                carga[pipa] = carga.getValue(pipa) + s.capacidadLitros
                resultado[s.id] = pipa
            }
        return resultado
    }

    /** Pipa para una solicitud nueva, según lo que ya llevan las pipas ese día. */
    fun pipaParaNueva(existentesDelDia: List<Solicitud>, p: Parametros): Int? {
        if (p.pipas.isEmpty()) return null
        val activas = existentesDelDia.filter { it.estado !in FUERA_DE_PLANEACION }
        return p.pipas.minWith(compareBy<Pipa>({ pipa -> activas.filter { it.pipa == pipa.numero }.sumOf { it.capacidadLitros } }, { it.numero })).numero
    }
}

// ---------------------------------------------------------------------------------------------------
//  Respuestas
// ---------------------------------------------------------------------------------------------------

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
    val citas: List<CitaPlaneada>
)

@Serializable
data class DiaPlaneado(val dia: String, val pipas: List<PipaDelDia>, val sinPipa: List<CitaPlaneada> = emptyList())

@Serializable
data class PlaneacionSemana(
    val desde: String,
    val hasta: String,
    val parametros: Parametros,
    val dias: List<DiaPlaneado>,
    val totalLitros: Int,
    val totalCitas: Int
)

@Serializable
data class CambioPipa(val pipa: Int)

@Serializable
data class CalculoLitros(val integrantes: Int, val litrosPorPersonaSemana: Int, val litrosSemanales: Int)

@Serializable
data class ResultadoRecalculo(val desde: String, val hasta: String, val cambiadas: Int, val total: Int)

private fun Solicitud.comoCita() = CitaPlaneada(id, folio, hora, username, domicilio, capacidadLitros, estado, repartidor)

/** Arma la planeación de 7 días a partir de [desde]. */
fun planeacion(solicitudes: SolicitudStore, p: Parametros, desde: LocalDate): PlaneacionSemana {
    val hasta = desde.plusDays(6)
    val semana = solicitudes.all().filter { it.dia >= desde.toString() && it.dia <= hasta.toString() && it.estado !in FUERA_DE_PLANEACION }
    val dias = (0L..6L).map { n ->
        val dia = desde.plusDays(n).toString()
        val delDia = semana.filter { it.dia == dia }.sortedWith(compareBy<Solicitud>({ it.hora }, { it.id }))
        val numeros = p.pipas.map { it.numero }.toSet()
        DiaPlaneado(
            dia = dia,
            pipas = p.pipas.map { pipa ->
                val citas = delDia.filter { it.pipa == pipa.numero }
                PipaDelDia(
                    numero = pipa.numero,
                    nombre = pipa.nombre,
                    capacidadDia = pipa.capacidadLitros * p.viajesPorDia,
                    litros = citas.sumOf { it.capacidadLitros },
                    viajes = citas.size,
                    citas = citas.map { it.comoCita() }
                )
            },
            sinPipa = delDia.filter { it.pipa == null || it.pipa !in numeros }.map { it.comoCita() }
        )
    }
    return PlaneacionSemana(desde.toString(), hasta.toString(), p, dias, semana.sumOf { it.capacidadLitros }, semana.size)
}

/** RF-019: vuelve a repartir entre las pipas todas las solicitudes activas de la semana. */
fun recalcularSemana(solicitudes: SolicitudStore, p: Parametros, desde: LocalDate): ResultadoRecalculo {
    val hasta = desde.plusDays(6)
    var cambiadas = 0
    var total = 0
    (0L..6L).forEach { n ->
        val dia = desde.plusDays(n).toString()
        val delDia = solicitudes.all().filter { it.dia == dia }
        val reparto = Planeador.repartirDia(delDia, p)
        total += reparto.size
        reparto.forEach { (id, pipa) ->
            val s = solicitudes.find(id) ?: return@forEach
            if (s.pipa != pipa) {
                solicitudes.replace(s.copy(pipa = pipa))
                cambiadas++
            }
        }
    }
    return ResultadoRecalculo(desde.toString(), hasta.toString(), cambiadas, total)
}

/** Al arrancar: a las solicitudes de antes les pone folio y pipa (si aún no tienen). */
fun completarFoliosYPipas(solicitudes: SolicitudStore, parametros: ParametrosStore) {
    val p = parametros.get()
    solicitudes.all().filter { it.folio == null }
        .sortedWith(compareBy<Solicitud>({ it.creadaEn ?: it.dia }, { it.id }))
        .forEach { s ->
            val anio = s.dia.take(4).toIntOrNull() ?: LocalDate.now().year
            solicitudes.replace(s.copy(folio = siguienteFolio(solicitudes.all(), anio)))
        }
    solicitudes.all().filter { it.pipa == null && it.estado !in FUERA_DE_PLANEACION }.map { it.dia }.distinct().forEach { dia ->
        Planeador.repartirDia(solicitudes.all().filter { it.dia == dia }, p).forEach { (id, pipa) ->
            val s = solicitudes.find(id) ?: return@forEach
            if (s.pipa == null) solicitudes.replace(s.copy(pipa = pipa))
        }
    }
}

// ---------------------------------------------------------------------------------------------------
//  Rutas (dentro de authenticate(AUTH_JWT))
// ---------------------------------------------------------------------------------------------------

fun Route.planeacionRoutes(
    solicitudes: SolicitudStore,
    parametros: ParametrosStore,
    gestion: Gestion? = null,
    clock: Clock = Clock.systemUTC()
) {
    fun hoy(): LocalDate = LocalDate.now(clock.withZone(appZone()))

    suspend fun io.ktor.server.application.ApplicationCall.desde(): LocalDate? {
        val texto = request.queryParameters["desde"]?.trim()?.takeIf { it.isNotEmpty() } ?: return hoy()
        return runCatching { LocalDate.parse(texto) }.getOrNull() ?: run {
            respond(HttpStatusCode.BadRequest, "La fecha debe tener el formato AAAA-MM-DD")
            null
        }
    }

    // GET /parametros -> 200 + Parametros (cualquier usuario con sesión: la app los usa para el cálculo)
    get("/parametros") {
        call.respond(parametros.get())
    }

    // PUT /parametros {litrosPorPersonaSemana, viajesPorDia, pipas} -> 200 + Parametros | 400 (solo el delegado)
    put("/parametros") {
        if (!call.requireRole(Roles.ADMIN)) return@put
        val nuevos = try {
            call.receive<Parametros>()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            call.respond(HttpStatusCode.BadRequest, "Parámetros inválidos")
            return@put
        }
        validarParametros(nuevos)?.let {
            call.respond(HttpStatusCode.BadRequest, it)
            return@put
        }
        val antes = parametros.get()
        parametros.set(nuevos)
        gestion?.registrar(
            call.session.username, "PARAMETROS", "PLANEACION", "parametros",
            "Litros por persona: ${nuevos.litrosPorPersonaSemana} · pipas: ${nuevos.pipas.joinToString { "${it.nombre} ${it.capacidadLitros} L" }} · viajes: ${nuevos.viajesPorDia}",
            antes = antes.toString(), despues = parametros.get().toString()
        )
        call.respond(parametros.get())
    }

    // GET /calculo-litros?integrantes=4 -> 200 + CalculoLitros | 400
    get("/calculo-litros") {
        val n = call.request.queryParameters["integrantes"]?.toIntOrNull()
        if (n == null || n !in 1..30) {
            call.respond(HttpStatusCode.BadRequest, "Escribe cuántas personas viven en tu casa (1 a 30)")
            return@get
        }
        val p = parametros.get()
        call.respond(CalculoLitros(n, p.litrosPorPersonaSemana, litrosSemanales(n, p)))
    }

    // GET /planeacion?desde=AAAA-MM-DD -> 200 + PlaneacionSemana (7 días; por omisión desde hoy) (delegado)
    get("/planeacion") {
        if (!call.requireRole(Roles.ADMIN)) return@get
        val desde = call.desde() ?: return@get
        call.respond(planeacion(solicitudes, parametros.get(), desde))
    }

    // POST /planeacion/recalcular?desde=AAAA-MM-DD -> 200 + ResultadoRecalculo (delegado)
    post("/planeacion/recalcular") {
        if (!call.requireRole(Roles.ADMIN)) return@post
        val desde = call.desde() ?: return@post
        val r = recalcularSemana(solicitudes, parametros.get(), desde)
        gestion?.registrar(call.session.username, "PLANEAR", "PLANEACION", r.desde, "Semana ${r.desde} a ${r.hasta}: ${r.total} citas, ${r.cambiadas} cambiaron de pipa")
        call.respond(r)
    }

    // PATCH /solicitudes/{id}/pipa {pipa} -> 200 + Solicitud | 400 | 404 | 409 (RF-020, delegado)
    patch("/solicitudes/{id}/pipa") {
        if (!call.requireRole(Roles.ADMIN)) return@patch
        val req = try {
            call.receive<CambioPipa>()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            call.respond(HttpStatusCode.BadRequest, "Solicitud inválida")
            return@patch
        }
        val id = call.parameters["id"].orEmpty()
        val s = solicitudes.find(id)
        if (s == null) {
            call.respond(HttpStatusCode.NotFound, "La solicitud no existe")
            return@patch
        }
        if (parametros.get().pipas.none { it.numero == req.pipa }) {
            call.respond(HttpStatusCode.BadRequest, "Esa pipa no existe")
            return@patch
        }
        if (s.estado in setOf(EstadoSolicitud.ENTREGADA, EstadoSolicitud.NO_ENTREGADA, EstadoSolicitud.CANCELADA)) {
            call.respond(HttpStatusCode.Conflict, "La solicitud ya terminó")
            return@patch
        }
        val nueva = s.copy(pipa = req.pipa)
        solicitudes.replace(nueva)
        gestion?.registrar(call.session.username, "REASIGNAR_PIPA", "SOLICITUD", s.id, "${s.folio ?: s.id}: pipa ${s.pipa ?: "-"} → ${req.pipa}", antes = s.pipa?.toString(), despues = req.pipa.toString())
        call.respond(nueva)
    }
}
