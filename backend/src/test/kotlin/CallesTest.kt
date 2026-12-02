package com.logue

import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.testApplication
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Catálogo de calles de Las Camelinas (la lista que se elige en la app). */
class CallesTest {

    @Test
    fun `el archivo del proyecto trae las calles con su trazo`() {
        val oficiales = Calles.semilla.filter { it.oficial }
        assertEquals(10, oficiales.size)
        assertEquals("Avenida Camelinas", oficiales.first().nombre)
        assertTrue(Calles.semilla.all { c -> c.trazos.isNotEmpty() && c.trazos.all { it.size >= 2 } })
        // Todos los puntos caen en Las Camelinas (Santiago Tulantepec), no en otro lado
        val puntos = Calles.semilla.flatMap { it.trazos.flatten() }
        assertTrue(puntos.all { it[0] in 20.050..20.062 && it[1] in -98.428..-98.415 })
    }

    @Test
    fun `GET calles es publico y devuelve la lista para elegir`() = testApplication {
        setupAquaGo()
        val res = client.get("/calles")
        assertEquals(HttpStatusCode.OK, res.status)
        val calles = Json.decodeFromString(ListSerializer(CalleCatalogo.serializer()), res.bodyAsText())
        assertEquals(10, calles.size)
        assertEquals("Avenida Camelinas", calles.first().nombre)
        assertTrue(calles.map { it.nombre }.containsAll(listOf("Calle Gardenia", "Cerrada de Gardenias", "Calle Violeta")))
    }
}
