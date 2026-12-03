package com.logue

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Cálculo de litros (RF-017), folio (RF-018), planeación en pipas (RF-019, RNF-F-001) y parámetros (RNF-M-002). */
class PlaneacionTest {

    private fun s(id: String, hora: String, litros: Int, dia: String = "2026-12-07", estado: String = EstadoSolicitud.RECIBIDA, pipa: Int? = null, folio: String? = null) =
        Solicitud(id, "ciudadano", dia, hora, litros, "Calle Gardenia 15", "Las Camelinas", estado, folio = folio, pipa = pipa)

    @Test
    fun `los litros semanales son integrantes por litros por persona`() {
        val p = Parametros(litrosPorPersonaSemana = 700)
        assertEquals(2_800, litrosSemanales(4, p))
        assertEquals(4_200, litrosSemanales(6, p))
        // RNF-M-002: al cambiar el parámetro el cálculo usa el valor nuevo
        assertEquals(3_360, litrosSemanales(4, p.copy(litrosPorPersonaSemana = 840)))
    }

    @Test
    fun `el folio es consecutivo y no se repite`() {
        assertEquals("AG-2026-00001", siguienteFolio(emptyList(), 2026))
        val existentes = listOf(s("a", "08:00", 1_000, folio = "AG-2026-00001"), s("b", "09:00", 1_000, folio = "AG-2026-00007"))
        assertEquals("AG-2026-00008", siguienteFolio(existentes, 2026))
    }

    @Test
    fun `cada solicitud del dia queda en una de las tres pipas, la de menos carga`() {
        val dia = listOf(s("1", "08:00", 10_000), s("2", "09:00", 5_000), s("3", "10:00", 2_500), s("4", "11:00", 1_000))
        val reparto = Planeador.repartirDia(dia, Parametros())
        assertEquals(mapOf("1" to 1, "2" to 2, "3" to 3, "4" to 3), reparto)
        assertTrue(reparto.values.all { it in 1..3 })
    }

    @Test
    fun `con los mismos datos la planeacion da siempre el mismo resultado`() {
        val dia = listOf(s("x", "12:00", 2_500), s("y", "08:00", 5_000), s("z", "08:00", 1_000))
        val p = Parametros()
        assertEquals(Planeador.repartirDia(dia, p), Planeador.repartirDia(dia.reversed(), p))
    }

    @Test
    fun `las canceladas no se planean y una nueva va a la pipa con menos litros`() {
        val dia = listOf(s("1", "08:00", 10_000, pipa = 1), s("2", "09:00", 5_000, pipa = 2), s("3", "10:00", 10_000, pipa = 3, estado = EstadoSolicitud.CANCELADA))
        assertNull(Planeador.repartirDia(dia, Parametros())["3"])
        assertEquals(3, Planeador.pipaParaNueva(dia, Parametros()))
    }

    @Test
    fun `los parametros invalidos se rechazan`() {
        assertNull(validarParametros(Parametros()))
        assertNotNull(validarParametros(Parametros(litrosPorPersonaSemana = 0)))
        assertNotNull(validarParametros(Parametros(pipas = emptyList())))
        assertNotNull(validarParametros(Parametros(pipas = listOf(Pipa(1, "A", 10_000), Pipa(1, "B", 10_000)))))
    }

    @Test
    fun `recalcular la semana asigna pipa a todas las activas`() {
        val store = SolicitudStore(initial = listOf(s("1", "08:00", 10_000), s("2", "09:00", 5_000, dia = "2026-12-08")))
        val r = recalcularSemana(store, Parametros(), java.time.LocalDate.parse("2026-12-07"))
        assertEquals(2, r.total)
        assertTrue(store.all().all { it.pipa != null })
        val semana = planeacion(store, Parametros(), java.time.LocalDate.parse("2026-12-07"))
        assertEquals(15_000, semana.totalLitros)
        assertEquals(7, semana.dias.size)
    }
}
