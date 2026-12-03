package com.logue

import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import io.ktor.server.testing.*
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Punto 14 (repartidores y asignación automática), 16 (conflictos) y 17 (ubicación). */
class RepartidoresTest {
    private val json = Json { ignoreUnknownKeys = true }
    private val dia = "2026-11-07"

    private fun usuarios() = JsonUserRepository(
        listOf(
            User("ana", testPasswordHash(), Roles.CIUDADANO, nombre = "Ana", telefono = "7710000001", calle = "Calle Gardenia 12", colonia = COLONIA_AUTORIZADA),
            User("beto", testPasswordHash(), Roles.CIUDADANO, nombre = "Beto", calle = "Calle Azalea 3", colonia = COLONIA_AUTORIZADA),
            User("pedro", testPasswordHash(), Roles.OPERADOR, nombre = "Pedro"),
            User("luis", testPasswordHash(), Roles.OPERADOR, nombre = "Luis"),
            User("admin", testPasswordHash(), Roles.ADMIN)
        )
    )

    private suspend fun ApplicationTestBuilder.post(url: String, token: String, cuerpo: String = "{}") = client.post(url) {
        bearerAuth(token); contentType(ContentType.Application.Json); setBody(cuerpo)
    }

    private fun pipa(hora: String) = """{"dia":"$dia","hora":"$hora","capacidadLitros":1000}"""

    @Test
    fun `la solicitud se asigna sola al repartidor de la zona y con menos carga`() = testApplication {
        setupAquaGo(users = usuarios(), asignacionAutomatica = true)
        val admin = tokenOf("admin")
        // Luis atiende Calle Gardenia; Pedro toda la colonia
        assertEquals(HttpStatusCode.OK, post("/repartidores/luis", admin, """{"zonas":["Gardenia"],"numeroEmpleado":"R-02"}""").status)

        val s1 = json.decodeFromString<Solicitud>(post("/solicitudes", tokenOf("ana"), pipa("10:00")).bodyAsText())
        assertEquals("luis", s1.repartidor, "Ana vive en Gardenia: zona de Luis")
        assertEquals(EstadoSolicitud.PROGRAMADA, s1.estado)

        val s2 = json.decodeFromString<Solicitud>(post("/solicitudes", tokenOf("beto"), pipa("11:00")).bodyAsText())
        assertEquals("pedro", s2.repartidor, "Azalea no es zona de Luis")

        val avisos = json.decodeFromString<List<Notificacion>>(client.get("/notificaciones") { bearerAuth(tokenOf("luis")) }.bodyAsText())
        assertTrue(avisos.any { it.titulo == "Nueva entrega asignada" })

        val resumen = json.decodeFromString<List<ResumenRepartidor>>(client.get("/repartidores") { bearerAuth(admin) }.bodyAsText())
        assertEquals(1, resumen.first { it.perfil.username == "luis" }.pendientes)
        val historial = json.decodeFromString<List<RegistroBitacora>>(client.get("/asignaciones/historial") { bearerAuth(admin) }.bodyAsText())
        assertEquals(2, historial.count { it.operacion == "ASIGNAR_AUTO" })
    }

    @Test
    fun `sin repartidor disponible queda pendiente de asignacion y se avisa al delegado`() = testApplication {
        setupAquaGo(users = usuarios(), asignacionAutomatica = true)
        assertEquals(HttpStatusCode.OK, post("/repartidores/yo/disponibilidad", tokenOf("pedro"), """{"disponibilidad":"FUERA_DE_SERVICIO"}""").status)
        assertEquals(HttpStatusCode.OK, post("/repartidores/luis", tokenOf("admin"), """{"disponibilidad":"INACTIVO"}""").status)
        val s = json.decodeFromString<Solicitud>(post("/solicitudes", tokenOf("ana"), pipa("10:00")).bodyAsText())
        assertEquals(EstadoSolicitud.RECIBIDA, s.estado)
        assertNull(s.repartidor)
        val avisos = json.decodeFromString<List<Notificacion>>(client.get("/notificaciones") { bearerAuth(tokenOf("admin")) }.bodyAsText())
        assertTrue(avisos.any { it.titulo == "Solicitud pendiente de asignación" })
        assertEquals(HttpStatusCode.BadRequest, post("/repartidores/yo/disponibilidad", tokenOf("luis"), """{"disponibilidad":"DISPONIBLE"}""").status, "inactivo lo decide el delegado")
    }

    @Test
    fun `el repartidor ve sus proximas entregas con nombre telefono y ubicacion y marca en atencion`() = testApplication {
        val users = usuarios()
        setupAquaGo(users = users, asignacionAutomatica = true)
        val ana = tokenOf("ana")
        assertEquals(HttpStatusCode.BadRequest, post("/usuarios/yo/ubicacion", ana, """{"lat":19.43,"lon":-99.13}""").status, "fuera de la colonia")
        assertEquals(HttpStatusCode.OK, post("/usuarios/yo/ubicacion", ana, """{"lat":20.0555,"lon":-98.4210}""").status)
        val s = json.decodeFromString<Solicitud>(post("/solicitudes", ana, pipa("09:00")).bodyAsText())
        val rep = s.repartidor!!
        val token = tokenOf(rep)

        val ruta = json.decodeFromString<List<Solicitud>>(client.get("/entregas?proximas=true") { bearerAuth(token) }.bodyAsText())
        val parada = ruta.single()
        assertEquals("Ana", parada.nombreCiudadano)
        assertEquals("7710000001", parada.telefonoCiudadano)
        assertEquals(20.0555, parada.lat)

        val enAtencion = client.patch("/entregas/${s.id}") { bearerAuth(token); contentType(ContentType.Application.Json); setBody("""{"estado":"EN_ATENCION"}""") }
        assertEquals(HttpStatusCode.OK, enAtencion.status)
        assertEquals(EstadoSolicitud.EN_ATENCION, json.decodeFromString<Solicitud>(enAtencion.bodyAsText()).estado)
        val mapa = client.get("/calles/mapa")
        assertEquals(HttpStatusCode.OK, mapa.status)
        assertTrue(mapa.bodyAsText().contains("Cerrada de Gardenias"))
    }

    @Test
    fun `un cambio sin conexion que choca con el servidor no se aplica y queda como conflicto`() = testApplication {
        val store = SolicitudStore(initial = listOf(Solicitud("s1", "ana", dia, "10:00", 1000, "Calle Gardenia 12", COLONIA_AUTORIZADA, EstadoSolicitud.CANCELADA, repartidor = "pedro")))
        setupAquaGo(users = usuarios(), solicitudes = store)
        val op = """{"operaciones":[{"id":"op-1","tipo":"ACTUALIZAR_ENTREGA","entidadId":"s1","payload":{"estado":"ENTREGADA"}}]}"""
        val res = json.decodeFromString<SyncRespuesta>(post("/sync", tokenOf("pedro"), op).bodyAsText())
        assertTrue(!res.resultados.single().ok)
        assertEquals(EstadoSolicitud.CANCELADA, store.find("s1")?.estado)
        val bitacora = json.decodeFromString<List<RegistroBitacora>>(client.get("/bitacora?entidad=SOLICITUD") { bearerAuth(tokenOf("admin")) }.bodyAsText())
        assertTrue(bitacora.any { it.operacion == "CONFLICTO_SYNC" && it.resultado == "CONFLICTO" })
    }
}
