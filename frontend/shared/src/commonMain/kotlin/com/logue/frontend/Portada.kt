package com.logue.frontend

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/*
 * PORTADA (antes de iniciar sesión), igual a la de la propuesta web: bloque azul con
 * «Tu pipa de agua, sin vueltas», el dibujo de la pipa AquaGo, los litros entregados este mes
 * (dato real del servidor: GET /publico/resumen), «Cómo funciona» y «Una sola app para la colonia».
 */

/** Tinta de los contornos del dibujo. */
private val Tinta = Color(0xFF13263D)

/**
 * Dibujo de la pipa (el mismo de la propuesta, trazado aquí con Canvas para no depender de imágenes).
 * Se dibuja en una cuadrícula de 640 × 300 y se escala al ancho disponible.
 */
@Composable
fun PipaDibujo(modifier: Modifier = Modifier, nombre: String = "AQUAGO", placas: String? = "HJ-27-418", tanque: Color = AppColors.Accent) {
    val medidor = rememberTextMeasurer()
    val ancha = archivoAncha()
    val normal = archivo()
    Canvas(modifier.fillMaxWidth().aspectRatio(640f / 300f)) {
        val s = size.width / 640f
        // Tamaño de letra en unidades del dibujo (se escala junto con todo lo demás)
        fun letra(unidades: Float) = (unidades / (density * fontScale)).sp
        val contorno = Stroke(width = 6f, cap = StrokeCap.Round, join = StrokeJoin.Round)

        fun DrawScope.figura(p: Path, relleno: Color, grosor: Float = 6f) {
            drawPath(p, relleno)
            drawPath(p, Tinta, style = if (grosor == 6f) contorno else Stroke(width = grosor, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
        fun rect(x: Float, y: Float, w: Float, h: Float, r: Float) = Path().apply { addRoundRect(RoundRect(x, y, x + w, y + h, CornerRadius(r))) }
        fun DrawScope.rueda(x: Float) {
            drawCircle(Tinta, 34f, Offset(x, 252f))
            drawCircle(Color(0xFFDCE5EE), 12f, Offset(x, 252f))
            drawCircle(Tinta, 12f, Offset(x, 252f), style = Stroke(5f))
        }
        fun DrawScope.texto(t: String, cx: Float, base: Float, estilo: TextStyle) {
            val medido = medidor.measure(t, estilo)
            val alto = medido.firstBaseline
            drawText(medido, topLeft = Offset(cx - medido.size.width / 2f, base - alto))
        }

        withTransform({ scale(s, s, pivot = Offset.Zero) }) {
            // Resplandor detrás de la pipa
            drawCircle(
                Brush.radialGradient(listOf(Color.White.copy(alpha = 0.10f), Color.Transparent), center = Offset(330f, 170f), radius = 330f),
                radius = 330f, center = Offset(330f, 170f)
            )
            // Chasis
            figura(rect(96f, 226f, 492f, 22f, 6f), Color(0xFF33475B))
            // Tanque
            figura(rect(200f, 96f, 384f, 134f, 62f), tanque)
            drawLine(Color(0xFF083F7A), Offset(206f, 184f), Offset(578f, 184f), strokeWidth = 16f)
            listOf(268f to 100f, 392f to 98f, 516f to 100f).forEach { (x, y) ->
                drawLine(Tinta.copy(alpha = 0.35f), Offset(x, y), Offset(x, 226f), strokeWidth = 4f, cap = StrokeCap.Round)
            }
            drawPath(rect(200f, 96f, 384f, 134f, 62f), Tinta, style = contorno)
            // Tapa del tanque
            figura(rect(360f, 78f, 64f, 22f, 6f), Color(0xFFDCE5EE))
            // Cabina
            val cabina = Path().apply {
                moveTo(40f, 226f); lineTo(40f, 150f)
                quadraticTo(40f, 120f, 70f, 116f)
                lineTo(150f, 108f)
                quadraticTo(176f, 106f, 186f, 130f)
                lineTo(196f, 160f); lineTo(196f, 226f); close()
            }
            figura(cabina, Color(0xFFF7FAFC))
            val ventana = Path().apply {
                moveTo(64f, 136f); lineTo(138f, 128f)
                quadraticTo(154f, 128f, 160f, 146f)
                lineTo(166f, 168f); lineTo(64f, 168f); close()
            }
            figura(ventana, Color(0xFFB9DEF5))
            // Faro
            figura(rect(28f, 208f, 24f, 16f, 4f), Color(0xFFFFD166))
            // Llantas
            rueda(118f); rueda(420f); rueda(510f)
            // Gancho trasero
            val gancho = Path().apply { moveTo(584f, 200f); lineTo(606f, 200f); lineTo(606f, 226f) }
            drawPath(gancho, Tinta, style = Stroke(width = 7f, cap = StrokeCap.Round, join = StrokeJoin.Round))
            // Rótulos
            texto(nombre, 392f, 160f, TextStyle(fontFamily = ancha, fontWeight = FontWeight.ExtraBold, fontSize = letra(30f), color = Color.White))
            texto("AGUA POTABLE", 392f, 215f, TextStyle(fontFamily = normal, fontWeight = FontWeight.Bold, fontSize = letra(15f), letterSpacing = letra(2f), color = Color.White))
            if (placas != null) {
                figura(rect(78f, 176f, 78f, 20f, 4f), Color.White, grosor = 3f)
                texto(placas, 117f, 191f, TextStyle(fontFamily = normal, fontWeight = FontWeight.Bold, fontSize = letra(12f), color = Tinta))
            }
        }
    }
}

/** Ola de la portada (la misma curva de la propuesta). */
@Composable
private fun OlaPortada(color: Color, fondo: Color) {
    Canvas(Modifier.fillMaxWidth().height(44.dp).background(fondo)) {
        val sx = size.width / 1440f
        val sy = size.height / 70f
        fun p(x: Float, y: Float) = Offset(x * sx, y * sy)
        val ola = Path().apply {
            moveTo(0f, 0f)
            lineTo(size.width, 0f)
            lineTo(p(1440f, 38f).x, p(1440f, 38f).y)
            // La curva va de derecha a izquierda: así el relleno de arriba es el azul
            cubicTo(p(1320f, 60f).x, p(1320f, 60f).y, p(1200f, 60f).x, p(1200f, 60f).y, p(1080f, 38f).x, p(1080f, 38f).y)
            cubicTo(p(960f, 16f).x, p(960f, 16f).y, p(840f, 16f).x, p(840f, 16f).y, p(720f, 38f).x, p(720f, 38f).y)
            cubicTo(p(600f, 60f).x, p(600f, 60f).y, p(480f, 60f).x, p(480f, 60f).y, p(360f, 38f).x, p(360f, 38f).y)
            cubicTo(p(240f, 16f).x, p(240f, 16f).y, p(120f, 16f).x, p(120f, 16f).y, 0f, p(0f, 38f).y)
            close()
        }
        drawPath(ola, color)
    }
}

@Composable
fun PortadaScreen(onRegistrarme: () -> Unit, onEntrar: () -> Unit) {
    var resumen by remember { mutableStateOf<ResumenPublico?>(null) }
    // Además del dato, despierta al servidor (Render gratuito) mientras la persona lee
    LaunchedEffect(Unit) { resumen = obtenerResumenPublico() }
    // En la web y en la aplicación de escritorio la portada es la del panel del delegado
    val esWeb = Plataforma.esPanel

    BoxWithConstraints(Modifier.fillMaxSize().background(AppColors.Background)) {
        val ancha = maxWidth >= 860.dp
        val margen = if (ancha) 48.dp else 20.dp
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            // ---- Barra de arriba ----
            Row(
                Modifier.fillMaxWidth().background(AppColors.Surface).padding(horizontal = margen, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                LogoAquaGo(if (ancha) 44.dp else 38.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text("AquaGo", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.ExtraBold, color = AppColors.Marca)
                    Text("Pipas para Las Camelinas", style = MaterialTheme.typography.bodySmall, color = AppColors.TextMuted)
                }
                BotonTema(AppColors.TextMuted)
                Spacer(Modifier.width(6.dp))
                Button(
                    onClick = onEntrar,
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = AppColors.Accent, contentColor = AppColors.OnAccent)
                ) { Text("Entrar", fontWeight = FontWeight.Bold) }
            }
            HorizontalDivider(color = AppColors.Border)

            // ---- Bloque azul ----
            Column(Modifier.fillMaxWidth().background(AppColors.AccentDark).padding(horizontal = margen, vertical = if (ancha) 56.dp else 28.dp)) {
                val titulo = TextStyle(
                    fontFamily = archivoAncha(),
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = if (ancha) 60.sp else 36.sp,
                    lineHeight = if (ancha) 64.sp else 40.sp,
                    color = Color.White
                )
                val texto = if (esWeb) {
                    "Panel de la delegación de Las Camelinas: programa las pipas, revisa cuentas y comprobantes, y consulta cómo va cada calle."
                } else {
                    "En Las Camelinas ya no tienes que ir con el delegado ni esperar respuesta por WhatsApp. Pide tu pipa desde el teléfono y te avisamos el día, la hora y cuando va en camino."
                }
                val botones: @Composable () -> Unit = {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        if (!esWeb) {
                            Button(
                                onClick = onRegistrarme,
                                shape = RoundedCornerShape(12.dp),
                                contentPadding = PaddingValues(horizontal = 22.dp, vertical = 14.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = AppColors.AccentLight, contentColor = AppColors.AzulNoche)
                            ) { Text("Registrarme", fontWeight = FontWeight.Bold) }
                        }
                        OutlinedButton(
                            onClick = onEntrar,
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 22.dp, vertical = 14.dp),
                            border = androidx.compose.foundation.BorderStroke(1.dp, Color.White.copy(alpha = 0.7f)),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White)
                        ) { Text(if (esWeb) "Entrar al panel" else "Ya tengo cuenta", fontWeight = FontWeight.Bold) }
                    }
                }
                val dato: @Composable () -> Unit = {
                    resumen?.takeIf { it.litrosMes > 0 }?.let { r ->
                        Row(
                            Modifier.clip(RoundedCornerShape(14.dp)).background(Color.White.copy(alpha = 0.10f)).padding(horizontal = 18.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.Bottom
                        ) {
                            Text(formatLitros(r.litrosMes), color = Color.White, fontFamily = archivoAncha(), fontWeight = FontWeight.ExtraBold, fontSize = if (ancha) 30.sp else 24.sp)
                            Text(" L", color = Color.White, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.width(10.dp))
                            Text("entregados en ${r.mes}", color = Color.White.copy(alpha = 0.88f), style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                }
                if (ancha) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Tu pipa de agua, sin vueltas", style = titulo)
                            Spacer(Modifier.height(20.dp))
                            Text(texto, color = Color.White.copy(alpha = 0.9f), style = MaterialTheme.typography.bodyLarge, fontSize = 19.sp, lineHeight = 30.sp)
                            Spacer(Modifier.height(28.dp))
                            botones()
                        }
                        Spacer(Modifier.width(40.dp))
                        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                            PipaDibujo()
                            Spacer(Modifier.height(20.dp))
                            dato()
                        }
                    }
                } else {
                    Text("Tu pipa de agua, sin vueltas", style = titulo)
                    Spacer(Modifier.height(14.dp))
                    Text(texto, color = Color.White.copy(alpha = 0.9f), style = MaterialTheme.typography.bodyLarge)
                    Spacer(Modifier.height(18.dp))
                    PipaDibujo(Modifier.padding(horizontal = 4.dp))
                    Spacer(Modifier.height(14.dp))
                    dato()
                    Spacer(Modifier.height(18.dp))
                    botones()
                }
            }
            OlaPortada(AppColors.AccentDark, AppColors.Background)

            // ---- Cómo funciona ----
            Column(Modifier.fillMaxWidth().padding(horizontal = margen, vertical = 20.dp)) {
                Text("Cómo funciona", style = if (ancha) MaterialTheme.typography.displaySmall else MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.ExtraBold)
                Spacer(Modifier.height(18.dp))
                val pasos = listOf(
                    "Crea tu cuenta" to "Regístrate desde la app con tu calle de Las Camelinas y tu recibo de predial. El delegado confirma que vives en la colonia.",
                    "Pide tu pipa en tres pasos" to "Cuánta agua necesitas, de 1,000 a 10,000 litros; qué día y a qué hora, y dónde la dejamos.",
                    "Sigue cuándo llega" to "En la app ves cuando se programa, cuando el repartidor sale hacia tu casa y cuando se entrega."
                )
                Bloques(ancha, pasos.size) { i, mod ->
                    val (t, d) = pasos[i]
                    Row(mod.clip(RoundedCornerShape(18.dp)).background(AppColors.AccentSoft).padding(18.dp)) {
                        Box(Modifier.size(38.dp).clip(CircleShape).background(AppColors.AccentDark), contentAlignment = Alignment.Center) {
                            Text("${i + 1}", color = Color.White, fontWeight = FontWeight.ExtraBold)
                        }
                        Spacer(Modifier.width(14.dp))
                        Column {
                            Text(t, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.height(4.dp))
                            Text(d, color = AppColors.TextMuted, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }

                Spacer(Modifier.height(32.dp))
                Text("Una sola app para la colonia", style = if (ancha) MaterialTheme.typography.displaySmall else MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.ExtraBold)
                Spacer(Modifier.height(18.dp))
                val roles = listOf(
                    Triple(Icono.GOTA, "Ciudadanos", "Piden su pipa, la cancelan si ya no la necesitan y ven el historial de agua que han recibido."),
                    Triple(Icono.CAMION, "Repartidores", "Ven su ruta del día en orden, con la referencia de cada casa, y cierran cada entrega con los litros que dejaron."),
                    Triple(Icono.CHECK, "Delegación", "Aprueba cuentas, programa cada solicitud y consulta cómo va cada calle, con respaldos de toda la información.")
                )
                Bloques(ancha, roles.size) { i, mod ->
                    val (icono, t, d) = roles[i]
                    Column(mod.clip(RoundedCornerShape(18.dp)).background(AppColors.Surface).border(1.dp, AppColors.Border, RoundedCornerShape(18.dp)).padding(20.dp)) {
                        Box(Modifier.size(46.dp).clip(RoundedCornerShape(14.dp)).background(AppColors.AccentSoft), contentAlignment = Alignment.Center) {
                            AppIcon(icono, AppColors.Accent, 24.dp)
                        }
                        Spacer(Modifier.height(12.dp))
                        Text(t, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(4.dp))
                        Text(d, color = AppColors.TextMuted, style = MaterialTheme.typography.bodyMedium)
                    }
                }
                Spacer(Modifier.height(28.dp))
                Text(
                    "AquaGo · Colonia Las Camelinas, Santiago Tulantepec, Hidalgo",
                    color = AppColors.TextMuted,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.align(Alignment.CenterHorizontally)
                )
                Spacer(Modifier.height(16.dp))
            }
        }
    }
}

/** En computadora, los bloques van en una fila; en el teléfono, uno debajo del otro. */
@Composable
private fun Bloques(ancha: Boolean, cuantos: Int, contenido: @Composable (Int, Modifier) -> Unit) {
    if (ancha) {
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            repeat(cuantos) { contenido(it, Modifier.weight(1f).fillMaxHeight()) }
        }
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            repeat(cuantos) { contenido(it, Modifier.fillMaxWidth()) }
        }
    }
}
