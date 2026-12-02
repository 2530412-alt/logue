package com.logue.frontend

import androidx.compose.ui.graphics.Color

/**
 * Paleta única de AquaGo, igual a la del diseño de la propuesta web (azul AquaGo #0B5CAD,
 * azul profundo #083F7A, cielo #3FA9E6). Todos los colores de la app salen de aquí.
 *
 * - Azul profundo ([Accent]) para acciones principales; azul noche ([AzulNoche]) para la barra lateral.
 * - Cielo ([AccentLight]) para el elemento activo del menú y detalles; espuma ([AccentSoft]) para fondos de acento.
 * - Fondo gris azulado muy claro ([Background]) y tarjetas blancas ([Surface]).
 * - Estados con texto oscuro sobre fondo suave: verde = entregada, rojo = cancelada / no entregada,
 *   ámbar = pendiente, cielo = en camino (contraste AA para leerse bien al sol).
 *
 * Los nombres son los mismos de antes, así todas las pantallas toman el diseño nuevo sin cambiar su lógica.
 */
object AppColors {
    val Background = Color(0xFFF3F7FB)
    val Surface = Color(0xFFFFFFFF)
    val SurfaceAlt = Color(0xFFEDF2F7)
    val Border = Color(0xFFDCE5EE)
    val BorderStrong = Color(0xFFB8C9DA)
    val Accent = Color(0xFF0B5CAD)
    val AccentDark = Color(0xFF083F7A)
    val AzulNoche = Color(0xFF062F5C)
    val AccentLight = Color(0xFF3FA9E6)
    val AccentSoft = Color(0xFFE3F1FC)
    val OnAccent = Color(0xFFFFFFFF)
    val TextPrimary = Color(0xFF13263D)
    val TextMuted = Color(0xFF475A70)
    val Green = Color(0xFF14744A)
    val Blue = Color(0xFF075E8F)
    val Yellow = Color(0xFF8A5300)
    val Red = Color(0xFFB3261E)

    /** Fondos suaves de las tarjetas de aviso (como las de "cuentas por revisar" de la propuesta). */
    val AmbarFondo = Color(0xFFFFF1D6)
    val VerdeFondo = Color(0xFFE1F4EA)
    val RojoFondo = Color(0xFFFDE7E5)
}
