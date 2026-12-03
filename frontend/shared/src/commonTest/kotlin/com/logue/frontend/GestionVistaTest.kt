package com.logue.frontend

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Cálculos de las secciones nuevas del panel (PanelGestion.kt) y de los avisos. */
class GestionVistaTest {

    @Test
    fun diasEntreFechas() {
        assertEquals(50, diasEntre("2026-11-04", "2026-12-24"))
        assertEquals(1, diasEntre("2026-12-31", "2027-01-01T05:00:00Z"))
        assertEquals(-3, diasEntre("2026-03-01", "2026-02-26"))
        assertEquals(29, diasEntre("2028-02-01", "2028-03-01"), "año bisiesto")
    }

    @Test
    fun fechaHoraEnHoraDeMexico() {
        assertEquals("04/11/2026 20:05", fechaHoraCorta("2026-11-05T02:05:00.123Z"))
        assertEquals("31/12/2025 22:00", fechaHoraCorta("2026-01-01T04:00:00Z"))
        assertEquals("29/02/2028 23:30", fechaHoraCorta("2028-03-01T05:30:00Z"))
        assertEquals("sin fecha", fechaHoraCorta("sin fecha"))
    }

    @Test
    fun semaforoYCsvDeCalles() {
        assertEquals("Con adeudos", etiquetaNivel("ROJO"))
        val e = Estadisticas(
            anio = 2026,
            calles = listOf(EstadisticasCalle("Calle Gardenia", ciudadanos = 2, alCorriente = 1, sinPago = 1, cumplimiento = 50, nivel = "AMARILLO"))
        )
        val csv = estadisticasCsv(e)
        assertTrue(csv.contains("Calle Gardenia,2,1,1,50,Intermedio"))
    }
}
