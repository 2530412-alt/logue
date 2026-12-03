package com.logue

import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import io.ktor.server.testing.*
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Fase 5: validación automática del recibo de predial y años de adeudo. */
class PredialTest {
    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `reconoce la fecha de inicio del periodo pagado aunque el OCR se equivoque`() {
        assertEquals(2026, analizarRecibo("PERIODO PAGADO DEL 01/01/2026 AL 31/12/2026", 2026).anio)
        assertEquals(2024, analizarRecibo("pagado desde el 1/01/2024", 2026).anio)
        assertEquals(2025, analizarRecibo("O1/O1/2O25 al 31/12/2025", 2026).anio, "O en lugar de 0")
        assertEquals(2026, analizarRecibo("PERIODO 0l-0l-2026", 2026).anio, "l en lugar de 1")
        assertEquals(2026, analizarRecibo("01/ENE/2026 - 31/DIC/2026", 2026).anio)
        assertEquals(2023, analizarRecibo("del 1 de enero de 2023", 2026).anio)
        assertEquals(2025, analizarRecibo("01/01/2024 ... 01/01/2025", 2026).anio, "el más reciente")
    }

    @Test
    fun `no acepta anios futuros ni recibos sin la fecha`() {
        val futuro = analizarRecibo("PAGADO 01/01/2027", 2026)
        assertNull(futuro.anio)
        assertTrue(futuro.motivo.contains("2027"))
        assertNull(analizarRecibo("fecha de pago 11/01/2026", 2026).anio)
        assertNull(analizarRecibo("", 2026).anio)
        assertNull(analizarRecibo(null, 2026).anio)
    }

    @Test
    fun `los anios de adeudo se cuentan desde el ultimo predial pagado`() {
        assertEquals(2, aniosDeAdeudo(2024, 2026))
        assertEquals(0, aniosDeAdeudo(2026, 2026))
        assertNull(aniosDeAdeudo(null, 2026))
    }

    @Test
    fun `un recibo legible se aprueba solo y el ciudadano queda al corriente`() = testApplication {
        // El reloj de las pruebas está en 2026
        setupAquaGo(lector = LectorRecibos { _, _ -> "RECIBO PREDIAL\nPERIODO PAGADO 01/01/2026 AL 31/12/2026" })
        val token = tokenOf("ciudadano")
        val res = subir(token)
        assertEquals(HttpStatusCode.Created, res.status)
        val pago = json.decodeFromString<PagoPredial>(res.bodyAsText())
        assertEquals(EstadoPago.APROBADO, pago.estado)
        assertEquals(2026, pago.anioPagado)
        assertEquals("sistema", pago.revisadoPor)

        val estado = json.decodeFromString<EstadoPredial>(client.get("/pagos-prediales/estado") { bearerAuth(token) }.bodyAsText())
        assertTrue(estado.alCorriente)
        assertEquals(0, estado.aniosAdeudo)
        // Al delegado no le llega nada que revisar
        val avisos = json.decodeFromString<List<Notificacion>>(client.get("/notificaciones") { bearerAuth(tokenOf("admin")) }.bodyAsText())
        assertTrue(avisos.none { it.titulo == "Comprobante por revisar" })
    }

    @Test
    fun `un recibo de 2024 deja dos anios de adeudo en 2026`() = testApplication {
        setupAquaGo(lector = LectorRecibos { _, _ -> "pagado desde el 1/01/2024" })
        val token = tokenOf("ciudadano")
        subir(token)
        val estado = json.decodeFromString<EstadoPredial>(client.get("/pagos-prediales/estado") { bearerAuth(token) }.bodyAsText())
        assertFalse(estado.alCorriente)
        assertEquals(2024, estado.ultimoAnio)
        assertEquals(2, estado.aniosAdeudo)
    }

    @Test
    fun `si no se lee la fecha va al delegado, que lo aprueba sin anios futuros`() = testApplication {
        setupAquaGo(lector = LectorRecibos { _, _ -> "foto borrosa sin fecha" })
        val token = tokenOf("ciudadano")
        val pago = json.decodeFromString<PagoPredial>(subir(token).bodyAsText())
        assertEquals(EstadoPago.EN_REVISION, pago.estado)
        val admin = tokenOf("admin")
        val delegado = json.decodeFromString<List<Notificacion>>(client.get("/notificaciones") { bearerAuth(admin) }.bodyAsText())
        assertTrue(delegado.any { it.titulo == "Comprobante por revisar" })

        fun cuerpo(t: String) = t
        val futuro = client.post("/pagos-prediales/${pago.id}/revision") {
            bearerAuth(admin); contentType(ContentType.Application.Json); setBody(cuerpo("""{"estado":"APROBADO","anio":2030}"""))
        }
        assertEquals(HttpStatusCode.BadRequest, futuro.status)
        val ok = client.post("/pagos-prediales/${pago.id}/revision") {
            bearerAuth(admin); contentType(ContentType.Application.Json); setBody("""{"estado":"APROBADO","anio":2026}""")
        }
        assertEquals(HttpStatusCode.OK, ok.status)
        assertEquals(EstadoPago.APROBADO, json.decodeFromString<PagoPredial>(ok.bodyAsText()).estado)
        assertEquals(HttpStatusCode.Forbidden, client.post("/pagos-prediales/${pago.id}/revision") {
            bearerAuth(token); contentType(ContentType.Application.Json); setBody("""{"estado":"APROBADO","anio":2026}""")
        }.status)

        val adeudos = json.decodeFromString<List<EstadoPredial>>(client.get("/predial/adeudos") { bearerAuth(admin) }.bodyAsText())
        assertEquals(true, adeudos.first { it.username == "ciudadano" }.alCorriente)
        assertNull(adeudos.first { it.username == "vecino" }.aniosAdeudo, "nunca ha pagado")
    }

    @Test
    fun `la cuenta se activa sola con recibo valido y calle de la lista`() = testApplication {
        setupAquaGo(lector = LectorRecibos { _, _ -> "PERIODO PAGADO 01/01/2026 AL 31/12/2026" })
        val res = registrar(calle = "Cerrada de Gardenias 3", usuario = "lucia", telefono = "7710001111")
        assertEquals(HttpStatusCode.Created, res.status)
        assertEquals(EstadoCuenta.ACTIVA, json.decodeFromString<RegistroResponse>(res.bodyAsText()).estado)
        assertEquals(HttpStatusCode.OK, login("lucia", "secreto1").status, "ya puede entrar sin el delegado")
    }

    @Test
    fun `con una calle que no esta en la lista la cuenta espera al delegado`() = testApplication {
        setupAquaGo(lector = LectorRecibos { _, _ -> "PERIODO PAGADO 01/01/2026 AL 31/12/2026" })
        val res = registrar(calle = "Insurgentes 40", usuario = "pedro", telefono = "7710002222")
        assertEquals(EstadoCuenta.EN_REVISION, json.decodeFromString<RegistroResponse>(res.bodyAsText()).estado)
        assertEquals(HttpStatusCode.Forbidden, login("pedro", "secreto1").status)
        val avisos = json.decodeFromString<List<Notificacion>>(client.get("/notificaciones") { bearerAuth(tokenOf("admin")) }.bodyAsText())
        assertTrue(avisos.any { it.titulo == "Cuenta por revisar" })
    }
}
