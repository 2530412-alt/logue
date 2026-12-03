package com.logue.frontend

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color

/**
 * MODO CLARO / MODO OSCURO.
 *
 * Por omisión sigue al teléfono o a la computadora (si el sistema está en oscuro, la app también).
 * El botón de luna/sol lo cambia y la elección se guarda en el dispositivo.
 */
object Tema {
    private const val CLAVE = "tema"

    /** AUTO (como el sistema), CLARO u OSCURO. */
    private var modo by mutableStateOf(runCatching { Plataforma.almacen.leer(CLAVE) }.getOrNull() ?: "AUTO")

    /** Lo pone AquaGoTheme con lo que diga el sistema. */
    var sistemaOscuro by mutableStateOf(false)

    val oscuro: Boolean
        get() = when (modo) {
            "OSCURO" -> true
            "CLARO" -> false
            else -> sistemaOscuro
        }

    fun alternar() {
        modo = if (oscuro) "CLARO" else "OSCURO"
        runCatching { Plataforma.almacen.guardar(CLAVE, modo) }
    }
}

/**
 * TAMAÑO DE LETRA Y CONTRASTE (SRS: RNF-U-002, caso de prueba CP-045).
 * Se cambian en «Mi perfil» y se guardan en el dispositivo. La letra se agranda en toda la app
 * (AquaGoTheme multiplica la escala de fuente) y el alto contraste oscurece textos y bordes.
 */
object Accesibilidad {
    private const val CLAVE_ESCALA = "accesibilidad_escala"
    private const val CLAVE_CONTRASTE = "accesibilidad_contraste"

    /** Escalas que se ofrecen: normal, grande y muy grande. */
    val ESCALAS = listOf(1.0f to "Normal", 1.15f to "Grande", 1.3f to "Muy grande")

    var escala by mutableStateOf(runCatching { Plataforma.almacen.leer(CLAVE_ESCALA)?.toFloatOrNull() }.getOrNull()?.coerceIn(0.8f, 1.6f) ?: 1.0f)
        private set

    var altoContraste by mutableStateOf(runCatching { Plataforma.almacen.leer(CLAVE_CONTRASTE) == "1" }.getOrDefault(false))
        private set

    fun cambiarEscala(nueva: Float) {
        escala = nueva.coerceIn(0.8f, 1.6f)
        runCatching { Plataforma.almacen.guardar(CLAVE_ESCALA, escala.toString()) }
    }

    fun cambiarContraste(activo: Boolean) {
        altoContraste = activo
        runCatching { Plataforma.almacen.guardar(CLAVE_CONTRASTE, if (activo) "1" else "0") }
    }
}

private fun c(claro: Long, oscuro: Long): Color = Color(if (Tema.oscuro) oscuro else claro)

/** Como [c], pero con alto contraste usa [claroHC] / [oscuroHC]. */
private fun hc(claro: Long, oscuro: Long, claroHC: Long, oscuroHC: Long): Color =
    if (Accesibilidad.altoContraste) c(claroHC, oscuroHC) else c(claro, oscuro)

/**
 * Paleta única de AquaGo, igual a la del diseño de la propuesta web (azul AquaGo #0B5CAD,
 * azul profundo #083F7A, cielo #3FA9E6). Todos los colores de la app salen de aquí.
 *
 * Cada color tiene su versión clara y oscura. El modo claro ya no usa blanco puro de fondo
 * (cansaba la vista): el fondo es gris azulado suave y las tarjetas son blanco hueso.
 * Los estados conservan su significado: verde = entregada, rojo = cancelada / no entregada,
 * ámbar = pendiente, cielo = en camino.
 *
 * Los nombres son los mismos de antes, así todas las pantallas toman el tema sin cambiar su lógica.
 */
object AppColors {
    val Background: Color get() = hc(0xFFE6ECF2, 0xFF0E1620, 0xFFFFFFFF, 0xFF000000)
    val Surface: Color get() = hc(0xFFF6F8FA, 0xFF16212C, 0xFFFFFFFF, 0xFF000000)
    val SurfaceAlt: Color get() = c(0xFFE2E9F0, 0xFF1D2A37)
    val Border: Color get() = hc(0xFFD2DCE6, 0xFF2A3A4A, 0xFF000000, 0xFFFFFFFF)
    val BorderStrong: Color get() = hc(0xFFAFC1D3, 0xFF3C5064, 0xFF000000, 0xFFFFFFFF)
    val Accent: Color get() = hc(0xFF0B5CAD, 0xFF2E7FD0, 0xFF003A80, 0xFF8CC8FF)
    val AccentDark: Color get() = c(0xFF083F7A, 0xFF0D2B4B)
    val AzulNoche: Color get() = c(0xFF062F5C, 0xFF09203A)
    val AccentLight: Color get() = c(0xFF3FA9E6, 0xFF5AB6EC)
    val AccentSoft: Color get() = c(0xFFDCEBF8, 0xFF1A3450)
    /** Texto sobre [AccentSoft] (iniciales del avatar). */
    val OnSoft: Color get() = c(0xFF083F7A, 0xFF9FD3FF)
    /** El nombre «AquaGo» sobre fondo claro u oscuro. */
    val Marca: Color get() = c(0xFF083F7A, 0xFFE2E9F1)
    val OnAccent: Color get() = Color(0xFFFFFFFF)
    val TextPrimary: Color get() = hc(0xFF13263D, 0xFFE2E9F1, 0xFF000000, 0xFFFFFFFF)
    val TextMuted: Color get() = hc(0xFF475A70, 0xFF9CADBF, 0xFF1A1A1A, 0xFFEDEDED)
    val Green: Color get() = c(0xFF14744A, 0xFF5BC98E)
    val Blue: Color get() = c(0xFF075E8F, 0xFF6CB9E8)
    val Yellow: Color get() = c(0xFF8A5300, 0xFFE3AB4F)
    val Red: Color get() = c(0xFFB3261E, 0xFFF27C72)

    /** Fondos suaves de las tarjetas de aviso (como las de "cuentas por revisar" de la propuesta). */
    val AmbarFondo: Color get() = c(0xFFF8EBD0, 0xFF3A2D12)
    val VerdeFondo: Color get() = c(0xFFDCEFE4, 0xFF14302A)
    val RojoFondo: Color get() = c(0xFFF7E1DF, 0xFF3B1E1C)
}
