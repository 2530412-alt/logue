package com.logue

import io.ktor.http.HttpHeaders
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * CATÁLOGO DE CALLES DE LAS CAMELINAS (zonas).
 *
 * El ciudadano ya no escribe su calle: la elige de esta lista en el registro, el perfil y «Pedir pipa».
 * Así no existen "Camelia", "camelia" y "Calle Camelia" como si fueran tres calles, y las estadísticas por
 * calle (Fase 3) y el mapa (Fase 4) salen exactos.
 *
 * La lista inicial está en `resources/calles_camelinas.json`: las calles que caen dentro del límite de la
 * colonia en Google Maps, con su trazo tomado de OpenStreetMap (para el mapa). Las calles sin nombre se
 * guardan con su trazo pero no aparecen en la lista hasta que el delegado les ponga nombre.
 */
@Serializable
data class CalleSemilla(
    val nombre: String,
    val oficial: Boolean,
    val orden: Int,
    /** Tramos de la calle: cada uno es una lista de puntos [latitud, longitud]. */
    val trazos: List<List<List<Double>>>
)

@Serializable
private data class ArchivoCalles(val fuente: String, val colonia: String, val calles: List<CalleSemilla>)

/** Una calle de la lista (lo que recibe la app en GET /calles). */
@Serializable
data class CalleCatalogo(val id: Int, val nombre: String)

object Calles {
    private val json = Json { ignoreUnknownKeys = true }

    /** Calles iniciales (con trazo), leídas del archivo del proyecto. */
    val semilla: List<CalleSemilla> by lazy {
        val texto = Calles::class.java.getResource("/calles_camelinas.json")?.readText()
            ?: error("No se encontró calles_camelinas.json en src/main/resources")
        json.decodeFromString(ArchivoCalles.serializer(), texto).calles.sortedBy { it.orden }
    }

    /**
     * Calles que se ofrecen para elegir. Con base de datos salen de la tabla `calles` (así el delegado
     * podrá agregar o renombrar); sin ella, del archivo del proyecto.
     */
    fun catalogo(): List<CalleCatalogo> {
        if (TablasDb.activa) {
            val deTabla = TablasDb.callesOficiales()
            if (deTabla.isNotEmpty()) return deTabla
        }
        return semilla.filter { it.oficial }.mapIndexed { i, c -> CalleCatalogo(i + 1, c.nombre) }
    }
}

/** Una calle con su trazo (para dibujar el mapa en el teléfono, también sin datos). */
@Serializable
data class CalleMapa(val nombre: String, val oficial: Boolean, val trazos: List<List<List<Double>>>)

fun Route.callesMapaRoutes() {
    get("/calles/mapa") {
        call.response.headers.append(HttpHeaders.CacheControl, "max-age=3600")
        call.respond(Calles.semilla.map { CalleMapa(it.nombre, it.oficial, it.trazos) })
    }
}

fun Route.callesRoutes() {
    // GET /calles -> [{id, nombre}] — la lista para elegir calle. Pública: se usa también en el registro.
    get("/calles") {
        call.response.headers.append(HttpHeaders.CacheControl, "max-age=300")
        call.respond(Calles.catalogo())
    }
}
