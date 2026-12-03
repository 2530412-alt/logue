package com.logue

import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import io.ktor.server.testing.*
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Punto 13: colonia asignada y cambio de domicilio solo con autorización del delegado. */
class DomicilioTest {
    private val json = Json { ignoreUnknownKeys = true }

    private fun usuarios() = JsonUserRepository(
        listOf(
            User("ana", testPasswordHash(), Roles.CIUDADANO, nombre = "Ana", calle = "Calle Gardenia 12", colonia = COLONIA_AUTORIZADA),
            User("operador", testPasswordHash(), Roles.OPERADOR),
            User("admin", testPasswordHash(), Roles.ADMIN)
        )
    )

    private suspend fun ApplicationTestBuilder.post(url: String, token: String, cuerpo: String) = client.post(url) {
        bearerAuth(token); contentType(ContentType.Application.Json); setBody(cuerpo)
    }

    @Test
    fun `el domicilio solo cambia cuando el delegado lo autoriza`() = testApplication {
        val users = usuarios()
        setupAquaGo(users = users)
        val ana = tokenOf("ana")
        val admin = tokenOf("admin")

        // Calle que no es de la colonia, sin motivo, o igual a la actual: no se acepta
        assertEquals(HttpStatusCode.BadRequest, post("/usuarios/yo/cambio-domicilio", ana, """{"calleNueva":"Insurgentes 40","motivo":"Me mudé de casa"}""").status)
        assertEquals(HttpStatusCode.BadRequest, post("/usuarios/yo/cambio-domicilio", ana, """{"calleNueva":"Calle Azalea 7","motivo":""}""").status)

        val res = post("/usuarios/yo/cambio-domicilio", ana, """{"calleNueva":"Calle Azalea 7","motivo":"Me mudé con mis papás"}""")
        assertEquals(HttpStatusCode.Created, res.status)
        val cambio = json.decodeFromString<CambioDomicilio>(res.bodyAsText())
        assertEquals("PENDIENTE", cambio.estado)
        assertEquals("Calle Gardenia 12", users.find("ana")!!.calle, "no cambia hasta que se autoriza")
        assertEquals(HttpStatusCode.Conflict, post("/usuarios/yo/cambio-domicilio", ana, """{"calleNueva":"Calle Clavel 1","motivo":"Otra vez me mudé"}""").status)

        // El delegado ve el actual y el nuevo, y recibe el aviso
        val pendientes = json.decodeFromString<List<CambioDomicilio>>(client.get("/cambios-domicilio?estado=PENDIENTE") { bearerAuth(admin) }.bodyAsText())
        assertEquals("Calle Gardenia 12", pendientes.single().calleActual)
        assertEquals("Calle Azalea 7", pendientes.single().calleNueva)
        assertEquals(HttpStatusCode.Forbidden, post("/cambios-domicilio/${cambio.id}/resolver", ana, """{"aprobar":true}""").status)

        val aprobado = post("/cambios-domicilio/${cambio.id}/resolver", admin, """{"aprobar":true,"comentario":"Comprobado"}""")
        assertEquals(HttpStatusCode.OK, aprobado.status)
        assertEquals("Calle Azalea 7", users.find("ana")!!.calle)
        assertEquals(HttpStatusCode.Conflict, post("/cambios-domicilio/${cambio.id}/resolver", admin, """{"aprobar":false}""").status, "ya resuelta")

        val avisos = json.decodeFromString<List<Notificacion>>(client.get("/notificaciones") { bearerAuth(ana) }.bodyAsText())
        assertTrue(avisos.any { it.titulo == "Tu cambio de domicilio fue autorizado" })
        val bitacora = json.decodeFromString<List<RegistroBitacora>>(client.get("/bitacora?entidad=USUARIO") { bearerAuth(admin) }.bodyAsText())
        val registro = bitacora.first { it.operacion == "AUTORIZAR_CAMBIO_DOMICILIO" }
        assertEquals("admin", registro.usuario)
        assertTrue(registro.antes!!.contains("Calle Gardenia 12") && registro.despues!!.contains("Calle Azalea 7"))
    }

    @Test
    fun `si el delegado rechaza el domicilio original se queda`() = testApplication {
        val users = usuarios()
        setupAquaGo(users = users)
        val ana = tokenOf("ana")
        val cambio = json.decodeFromString<CambioDomicilio>(
            post("/usuarios/yo/cambio-domicilio", ana, """{"calleNueva":"Calle Clavel S/N","motivo":"Cambio de casa"}""").bodyAsText()
        )
        assertEquals(HttpStatusCode.OK, post("/cambios-domicilio/${cambio.id}/resolver", tokenOf("admin"), """{"aprobar":false,"comentario":"No es de la colonia"}""").status)
        assertEquals("Calle Gardenia 12", users.find("ana")!!.calle)
        val mios = json.decodeFromString<List<CambioDomicilio>>(client.get("/usuarios/yo/cambio-domicilio") { bearerAuth(ana) }.bodyAsText())
        assertEquals("RECHAZADO", mios.single().estado)
    }

    @Test
    fun `la pipa va al domicilio registrado aunque la app mande otro`() = testApplication {
        setupAquaGo(users = usuarios())
        val res = post("/solicitudes", tokenOf("ana"), """{"dia":"2026-11-07","hora":"10:00","capacidadLitros":1000,"domicilio":"Otra Calle 99","colonia":"Centro"}""")
        assertEquals(HttpStatusCode.Created, res.status)
        val s = json.decodeFromString<Solicitud>(res.bodyAsText())
        assertEquals("Calle Gardenia 12", s.domicilio)
        assertEquals(COLONIA_AUTORIZADA, s.colonia)
    }
}
