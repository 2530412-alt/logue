package com.logue.frontend

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.logue.frontend.resources.Res
import com.logue.frontend.resources.archivo_ancha_bold
import com.logue.frontend.resources.archivo_ancha_extrabold
import com.logue.frontend.resources.archivo_bold
import com.logue.frontend.resources.archivo_medium
import com.logue.frontend.resources.archivo_regular
import com.logue.frontend.resources.archivo_semibold
import org.jetbrains.compose.resources.Font

/**
 * Letra Archivo (licencia SIL OFL), la misma del diseño de la propuesta web:
 * normal para el texto y ANCHA para títulos y cifras grandes (como la rotulación de una pipa).
 */
@Composable
fun archivo(): FontFamily = FontFamily(
    Font(Res.font.archivo_regular, FontWeight.Normal),
    Font(Res.font.archivo_medium, FontWeight.Medium),
    Font(Res.font.archivo_semibold, FontWeight.SemiBold),
    Font(Res.font.archivo_bold, FontWeight.Bold),
    Font(Res.font.archivo_bold, FontWeight.ExtraBold),
    Font(Res.font.archivo_bold, FontWeight.Black)
)

/** Archivo ancha: solo para títulos grandes, saludos y litros. */
@Composable
fun archivoAncha(): FontFamily = FontFamily(
    Font(Res.font.archivo_ancha_bold, FontWeight.Normal),
    Font(Res.font.archivo_ancha_bold, FontWeight.Medium),
    Font(Res.font.archivo_ancha_bold, FontWeight.SemiBold),
    Font(Res.font.archivo_ancha_bold, FontWeight.Bold),
    Font(Res.font.archivo_ancha_extrabold, FontWeight.ExtraBold),
    Font(Res.font.archivo_ancha_extrabold, FontWeight.Black)
)

@Composable
private fun tipografiaAquaGo(): Typography {
    val texto = archivo()
    val ancha = archivoAncha()
    val base = Typography()
    fun TextStyle.titulo(peso: FontWeight = FontWeight.ExtraBold) =
        copy(fontFamily = ancha, fontWeight = peso, letterSpacing = (-0.2).sp)
    fun TextStyle.normal() = copy(fontFamily = texto)
    return Typography(
        displayLarge = base.displayLarge.titulo(),
        displayMedium = base.displayMedium.titulo(),
        displaySmall = base.displaySmall.titulo(),
        headlineLarge = base.headlineLarge.titulo(),
        headlineMedium = base.headlineMedium.titulo(),
        headlineSmall = base.headlineSmall.titulo(FontWeight.Bold),
        titleLarge = base.titleLarge.titulo(FontWeight.Bold),
        titleMedium = base.titleMedium.normal().copy(fontWeight = FontWeight.SemiBold),
        titleSmall = base.titleSmall.normal().copy(fontWeight = FontWeight.SemiBold),
        bodyLarge = base.bodyLarge.normal(),
        bodyMedium = base.bodyMedium.normal(),
        bodySmall = base.bodySmall.normal(),
        labelLarge = base.labelLarge.normal().copy(fontWeight = FontWeight.SemiBold),
        labelMedium = base.labelMedium.normal().copy(fontWeight = FontWeight.SemiBold),
        labelSmall = base.labelSmall.normal()
    )
}

/** Tema Material 3 de la app (claro u oscuro), construido con la paleta de [AppColors] y la letra Archivo. */
@Composable
fun AquaGoTheme(content: @Composable () -> Unit) {
    // Modo oscuro: por omisión el del sistema (Tema.kt guarda si la persona eligió otro)
    val sistemaOscuro = isSystemInDarkTheme()
    SideEffect { Tema.sistemaOscuro = sistemaOscuro }
    val base = if (Tema.oscuro) darkColorScheme() else lightColorScheme()
    MaterialTheme(
        colorScheme = base.copy(
            primary = AppColors.Accent,
            onPrimary = AppColors.OnAccent,
            primaryContainer = AppColors.AccentSoft,
            onPrimaryContainer = if (Tema.oscuro) AppColors.AccentLight else AppColors.AccentDark,
            secondary = AppColors.AccentLight,
            onSecondary = AppColors.AzulNoche,
            background = AppColors.Background,
            onBackground = AppColors.TextPrimary,
            surface = AppColors.Surface,
            onSurface = AppColors.TextPrimary,
            surfaceVariant = AppColors.SurfaceAlt,
            onSurfaceVariant = AppColors.TextMuted,
            surfaceContainer = AppColors.Surface,
            surfaceContainerHigh = AppColors.Surface,
            surfaceContainerHighest = AppColors.SurfaceAlt,
            outline = AppColors.BorderStrong,
            outlineVariant = AppColors.Border,
            error = AppColors.Red,
            surfaceContainerLow = AppColors.Surface,
            surfaceContainerLowest = AppColors.Surface
        ),
        typography = tipografiaAquaGo(),
        shapes = Shapes(
            small = RoundedCornerShape(10.dp),
            medium = RoundedCornerShape(14.dp),
            large = RoundedCornerShape(20.dp)
        ),
        content = {
            // Tamaño de letra elegido en «Mi perfil» (Accesibilidad, Theme.kt) sobre el del sistema
            val densidad = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(densidad.density, densidad.fontScale * Accesibilidad.escala), content = content)
        }
    )
}
