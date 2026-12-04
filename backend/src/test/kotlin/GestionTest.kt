package com.logue

import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import io.ktor.server.testing.*
import kotlinx.serialization.json.Json
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Fases 3, 6, 7, 8, 9, 10 y 11: estadísticas, respaldos, papelera, duplicados, bitácora, avisos y tablero. */
class GestionTest {
    private val json = Json { ignoreUnknownKeys = true }
    private val diaValido = "2026-11-07"

    private fun solicitud(id: String, usuario: String, estado: String, domicilio: String = "Calle Gardenia 12", dia: String = diaValido, litros: Int = 2_500) =
        Solicitud(id, usuario, dia, "10:00", litros, domicilio, "Las Camelinas", estado, litrosEntregados = if (estado == EstadoSolicitud.ENTREGADA) litros else null)

    private fun usuariosConCalle() = JsonUserRepository(
        listOf(
            User("ciudadano", testPasswordHash(), Roles.CIUDADANO, nombre = "Ana", calle = "Calle Gardenia 12", colonia = "Las Camelinas"),
            User("vecino", testPasswordHash(), Roles.CIUDADANO, nombre = "Beto", calle = "Cerrada de Gardenias 3", colonia = "Las Camelinas"),
            User("operador", testPasswordHash(), Roles.OPERADOR),
            User("admin", testPasswordHash(), Roles.ADMIN)
        )
    )

    private suspend fun ApplicationTestBuilder.postJson(url: String, token: String, cuerpo: String = "{}") = client.post(url) {
        bearerAuth(token)
        contentType(ContentType.Application.Json)
        setBody(cuerpo)
    }

    // ---------------- Fase 3 ----------------

    @Test
    fun `las estadisticas se calculan por calle con los datos reales`() = testApplication {
        val store = SolicitudStore(
            initial = listOf(
                solicitud("s1", "ciudadano", EstadoSolicitud.ENTREGADA),
                solicitud("s2", "ciudadano", EstadoSolicitud.RECIBIDA, dia = "2026-11-08"),
                solicitud("s3", "vecino", EstadoSolicitud.CANCELADA, domicilio = "Cerrada de Gardenias 3")
            )
        )
        val pagos = setupAquaGo(users = usuariosConCalle(), solicitudes = store)
        val anio = java.time.LocalDate.now().year
        val pago = pagos.save("ciudadano", "", "image/jpeg", jpegUnico())
        pagos.actualizar(pago.copy(estado = EstadoPago.APROBADO, anioPagado = anio))
        // Un comprobante sin aprobar no cuenta como "al corriente"
        pagos.save("vecino", "", "image/jpeg", jpegUnico())

        val res = client.get("/estadisticas?anio=$anio") { bearerAuth(tokenOf("admin")) }
        assertEquals(HttpStatusCode.OK, res.status)
        val est = json.decodeFromString<Estadisticas>(res.bodyAsText())
        assertEquals(2, est.ciudadanos)
        assertEquals(1, est.alCorriente)
        assertEquals(50, est.cumplimiento)

        val gardenia = est.calles.first { it.calle == "Calle Gardenia" }
        assertEquals(1, gardenia.ciudadanos)
        assertEquals(100, gardenia.cumplimiento)
        assertEquals("VERDE", gardenia.nivel)
        assertEquals(2, gardenia.solicitudes)
        assertEquals(1, gardenia.atendidas)
        assertEquals(1, gardenia.pendientes)
        assertTrue(gardenia.trazos.isNotEmpty(), "trae el trazo para el mapa")

        val cerrada = est.calles.first { it.calle == "Cerrada de Gardenias" }
        assertEquals(0, cerrada.cumplimiento)
        assertEquals("ROJO", cerrada.nivel)
        assertEquals(1, cerrada.canceladas)

        assertEquals(HttpStatusCode.Forbidden, client.get("/estadisticas") { bearerAuth(tokenOf("ciudadano")) }.status)
    }

    // ---------------- Fase 7 y 9 ----------------

    @Test
    fun `al recuperar una cita cuyo folio ya tomo otra, recibe un folio nuevo`() = testApplication {
        val store = SolicitudStore(initial = listOf(solicitud("s1", "ciudadano", EstadoSolicitud.RECIBIDA).copy(folio = "AG-2026-00001")))
        setupAquaGo(solicitudes = store)
        val admin = tokenOf("admin")

        assertEquals(HttpStatusCode.OK, postJson("/solicitudes/s1/eliminar", admin).status)
        // Mientras s1 está en la papelera, una cita nueva recibe el mismo folio
        store.add(solicitud("s2", "vecino", EstadoSolicitud.RECIBIDA).copy(folio = "AG-2026-00001"))

        val elemento = json.decodeFromString<List<ElementoPapelera>>(client.get("/papelera") { bearerAuth(admin) }.bodyAsText()).single()
        val rec = json.decodeFromString<ResultadoRecuperar>(postJson("/papelera/recuperar", admin, """{"ids":["${elemento.id}"]}""").bodyAsText())
        assertEquals(1, rec.recuperados)
        assertEquals("AG-2026-00001", store.find("s2")?.folio)
        assertEquals("AG-2026-00002", store.find("s1")?.folio)
    }

    @Test
    fun `eliminar manda a la papelera, deja bitacora y se puede recuperar sin duplicar`() = testApplication {
        val store = SolicitudStore(initial = listOf(solicitud("s1", "ciudadano", EstadoSolicitud.RECIBIDA)))
        setupAquaGo(solicitudes = store)
        val admin = tokenOf("admin")

        assertEquals(HttpStatusCode.OK, postJson("/solicitudes/s1/eliminar", admin).status)
        assertNull(store.find("s1"))
        assertEquals(HttpStatusCode.NotFound, postJson("/solicitudes/s1/eliminar", admin).status)

        val papelera = json.decodeFromString<List<ElementoPapelera>>(client.get("/papelera") { bearerAuth(admin) }.bodyAsText())
        val elemento = papelera.single()
        assertEquals("SOLICITUD", elemento.tipo)
        assertEquals("admin", elemento.eliminadoPor)

        val rec = json.decodeFromString<ResultadoRecuperar>(postJson("/papelera/recuperar", admin, """{"ids":["${elemento.id}"]}""").bodyAsText())
        assertEquals(1, rec.recuperados)
        assertNotNull(store.find("s1"))
        assertTrue(json.decodeFromString<List<ElementoPapelera>>(client.get("/papelera") { bearerAuth(admin) }.bodyAsText()).isEmpty())

        val bitacora = json.decodeFromString<List<RegistroBitacora>>(client.get("/bitacora?entidad=SOLICITUD") { bearerAuth(admin) }.bodyAsText())
        assertEquals(listOf("RECUPERAR", "ELIMINAR"), bitacora.map { it.operacion })
    }

    @Test
    fun `el delegado no puede eliminar su propia cuenta y la cuenta eliminada no entra`() = testApplication {
        setupAquaGo()
        val admin = tokenOf("admin")
        assertEquals(HttpStatusCode.Conflict, postJson("/usuarios/admin/eliminar", admin).status)
        assertEquals(HttpStatusCode.OK, postJson("/usuarios/vecino/eliminar", admin).status)
        assertEquals(HttpStatusCode.Unauthorized, login("vecino").status)
        assertEquals(HttpStatusCode.Forbidden, postJson("/usuarios/operador/eliminar", tokenOf("ciudadano")).status)
    }

    // ---------------- Fase 6 ----------------

    @Test
    fun `un respaldo restaura solo lo que falta y antes respalda el estado actual`() = testApplication {
        val store = SolicitudStore(initial = listOf(solicitud("s1", "ciudadano", EstadoSolicitud.RECIBIDA), solicitud("s2", "vecino", EstadoSolicitud.RECIBIDA, dia = "2026-11-08")))
        val dir = Files.createTempDirectory("gestion-test").toFile()
        setupAquaGo(solicitudes = store, gestionDir = dir)
        val admin = tokenOf("admin")

        val creado = client.post("/respaldos") { bearerAuth(admin) }
        assertEquals(HttpStatusCode.Created, creado.status)
        val info = json.decodeFromString<InfoRespaldo>(creado.bodyAsText())
        assertEquals("EXITOSO", info.estado)
        assertEquals(2, info.solicitudes)
        assertEquals(64, info.huella.length)

        // Se pierde una solicitud y otra cambia
        postJson("/solicitudes/s1/eliminar", admin)
        store.replace(store.find("s2")!!.copy(estado = EstadoSolicitud.CANCELADA))

        val vista = json.decodeFromString<VistaRestauracion>(
            client.get("/respaldos/${info.id}/vista-previa?categorias=solicitudes&modo=FALTANTES") { bearerAuth(admin) }.bodyAsText()
        )
        assertTrue(vista.integridadOk)
        val cambio = vista.categorias.single()
        assertEquals(1, cambio.faltantes)
        assertEquals(1, cambio.modificados)

        assertEquals(HttpStatusCode.BadRequest, postJson("/respaldos/${info.id}/restaurar", admin, """{"categorias":["solicitudes"]}""").status, "sin confirmar")
        val res = json.decodeFromString<ResultadoRestauracion>(
            postJson("/respaldos/${info.id}/restaurar", admin, """{"categorias":["solicitudes"],"modo":"FALTANTES","confirmar":true}""").bodyAsText()
        )
        assertEquals(1, res.restaurados)
        assertEquals(0, res.actualizados)
        assertNotNull(res.respaldoPrevio)
        assertNotNull(store.find("s1"))
        assertEquals(EstadoSolicitud.CANCELADA, store.find("s2")?.estado, "en modo FALTANTES no toca lo que cambió")

        val lista = json.decodeFromString<List<InfoRespaldo>>(client.get("/respaldos") { bearerAuth(admin) }.bodyAsText())
        assertEquals(setOf("MANUAL", "PREVIO_RESTAURACION"), lista.map { it.tipo }.toSet())
    }

    @Test
    fun `un respaldo danado no se restaura`() = testApplication {
        val dir = Files.createTempDirectory("gestion-test").toFile()
        setupAquaGo(gestionDir = dir)
        val admin = tokenOf("admin")
        val info = json.decodeFromString<InfoRespaldo>(client.post("/respaldos") { bearerAuth(admin) }.bodyAsText())
        java.io.File(dir, "respaldos/${info.id}.json").appendText("alterado")
        val vista = json.decodeFromString<VistaRestauracion>(client.get("/respaldos/${info.id}/vista-previa") { bearerAuth(admin) }.bodyAsText())
        assertFalse(vista.integridadOk)
        assertEquals(HttpStatusCode.Conflict, postJson("/respaldos/${info.id}/restaurar", admin, """{"categorias":["usuarios"],"confirmar":true}""").status)
    }

    // ---------------- Fase 8 ----------------

    @Test
    fun `no se registra dos veces el mismo comprobante ni dos pipas el mismo dia`() = testApplication {
        setupAquaGo()
        val token = tokenOf("ciudadano")
        val foto = jpegUnico()
        assertEquals(HttpStatusCode.Created, subir(token, folio = "F-1", foto = foto).status)
        assertEquals(HttpStatusCode.Conflict, subir(token, folio = "", foto = foto).status, "misma foto")
        assertEquals(HttpStatusCode.Conflict, subir(tokenOf("vecino"), folio = "f-1").status, "mismo folio")

        val cuerpo = """{"dia":"$diaValido","hora":"10:00","capacidadLitros":1000,"domicilio":"Calle Gardenia 12"}"""
        assertEquals(HttpStatusCode.Created, postJson("/solicitudes", token, cuerpo).status)
        assertEquals(HttpStatusCode.Conflict, postJson("/solicitudes", token, cuerpo.replace("10:00", "12:00")).status)
    }

    // ---------------- Fase 10 y 11 ----------------

    @Test
    fun `el ciudadano recibe avisos y el delegado ve su tablero`() = testApplication {
        setupAquaGo()
        val ciudadano = tokenOf("ciudadano")
        val admin = tokenOf("admin")
        val cuerpo = """{"id":"s-9","dia":"$diaValido","hora":"10:00","capacidadLitros":1000,"domicilio":"Calle Gardenia 12"}"""
        assertEquals(HttpStatusCode.Created, postJson("/solicitudes", ciudadano, cuerpo).status)
        assertEquals(HttpStatusCode.OK, client.patch("/solicitudes/s-9/asignar") {
            bearerAuth(admin); contentType(ContentType.Application.Json); setBody("""{"repartidor":"operador"}""")
        }.status)

        val avisos = json.decodeFromString<List<Notificacion>>(client.get("/notificaciones") { bearerAuth(ciudadano) }.bodyAsText())
        assertEquals(listOf("Tu pipa ya está programada", "Recibimos tu solicitud"), avisos.map { it.titulo })
        assertEquals(HttpStatusCode.NoContent, client.post("/notificaciones/leidas") { bearerAuth(ciudadano) }.status)
        assertTrue(json.decodeFromString<List<Notificacion>>(client.get("/notificaciones") { bearerAuth(ciudadano) }.bodyAsText()).all { it.leida })

        val delDelegado = json.decodeFromString<List<Notificacion>>(client.get("/notificaciones") { bearerAuth(admin) }.bodyAsText())
        assertEquals("Nueva solicitud", delDelegado.first().titulo)

        val tablero = json.decodeFromString<Tablero>(client.get("/tablero") { bearerAuth(admin) }.bodyAsText())
        assertEquals(1, tablero.estadisticas.solicitudes)
        assertTrue(tablero.alertas.any { it.texto.contains("respaldo") }, "avisa que no hay respaldos")
        assertTrue(tablero.ultimos.any { it.operacion == "ASIGNAR" })
        assertEquals(HttpStatusCode.Forbidden, client.get("/tablero") { bearerAuth(ciudadano) }.status)
    }

    @Test
    fun `al delegado le llega un correo cuando alguien agenda una pipa`() = testApplication {
        val correos = RecordingCorreos()
        val users = JsonUserRepository(
            listOf(
                User("ciudadano", testPasswordHash(), Roles.CIUDADANO),
                User("operador", testPasswordHash(), Roles.OPERADOR),
                User("admin", testPasswordHash(), Roles.ADMIN, correo = "delegado@correo.mx", correoVerificado = true)
            )
        )
        setupAquaGo(users = users, integraciones = Integraciones(correos = correos))
        val cuerpo = """{"dia":"$diaValido","hora":"10:00","capacidadLitros":1000,"domicilio":"Calle Gardenia 12"}"""
        assertEquals(HttpStatusCode.Created, postJson("/solicitudes", tokenOf("ciudadano"), cuerpo).status)
        val correo = correos.enviados.single { it.para == "delegado@correo.mx" }
        assertTrue(correo.asunto.contains("Nueva solicitud"))
        assertTrue(correo.html.contains("Calle Gardenia 12"))
    }

    @Test
    fun `la portada recibe un resumen publico sin datos personales`() = testApplication {
        setupAquaGo()
        val res = client.get("/publico/resumen")
        assertEquals(HttpStatusCode.OK, res.status)
        val r = json.decodeFromString<ResumenPublico>(res.bodyAsText())
        assertEquals(10, r.calles)
        assertFalse(res.bodyAsText().contains("ciudadano"))
    }
}
