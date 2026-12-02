package com.logue.frontend

import kotlin.test.Test
import kotlin.test.assertEquals

/** Lista de calles de Las Camelinas (CampoCalle.kt). */
class CampoCalleTest {
    private val calles = CALLES_CAMELINAS

    @Test
    fun separaCalleYNumero() {
        assertEquals("Cerrada de Gardenias" to "12", separarDomicilio("Cerrada de Gardenias 12", calles))
        assertEquals("Calle Gardenia" to "5", separarDomicilio("Calle Gardenia 5", calles))
    }

    @Test
    fun reconoceSinAcentosNiTipo() {
        assertEquals("Calle Orquídea" to "3b", separarDomicilio("orquidea 3B", calles))
        assertEquals("Avenida Camelinas" to "", separarDomicilio("Camelinas", calles))
    }

    @Test
    fun domicilioDesconocido() {
        assertEquals(null to "", separarDomicilio("Insurgentes 40", calles))
        assertEquals(null to "", separarDomicilio("", calles))
    }

    @Test
    fun unirDomicilioOmiteNumeroVacio() {
        assertEquals("Calle Clavel 8", unirDomicilio("Calle Clavel", " 8 "))
        assertEquals("Calle Clavel", unirDomicilio("Calle Clavel", ""))
    }
}
