package com.logue.frontend

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import kotlin.math.cos
import kotlin.math.min

/*
 * Secciones nuevas del panel del delegado (PanelDelegado.kt las muestra):
 *  - Inicio (Fase 11): tablero con cifras, alertas, demanda por calle, mapa y últimos movimientos.
 *  - Calles y mapa (fases 3 y 4): estadísticas por calle con filtros, gráficas, mapa y exportar CSV.
 *  - Respaldos (Fase 6): crear, ver huella y restaurar por partes con vista previa.
 *  - Papelera (Fase 7): recuperar uno o varios registros durante 50 días.
 *  - Bitácora (Fase 9): quién hizo qué y cuándo.
 * Todo sale del servidor (GestionApi.kt); nada es dato de ejemplo.
 */

// =================================================================================================
//  Piezas comunes
// =================================================================================================

/** Color del semáforo de una calle. */
fun colorNivel(nivel: String): Color = when (nivel) {
    "VERDE" -> AppColors.Green
    "AMARILLO" -> Color(0xFFD08A00)
    "ROJO" -> AppColors.Red
    else -> Color(0xFF8AA0B6)
}

fun etiquetaNivel(nivel: String): String = when (nivel) {
    "VERDE" -> "Al corriente"
    "AMARILLO" -> "Intermedio"
    "ROJO" -> "Con adeudos"
    else -> "Sin vecinos registrados"
}

@Composable
private fun Chip(texto: String, activo: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.clip(RoundedCornerShape(50))
            .background(if (activo) AppColors.Accent else AppColors.Surface)
            .border(1.dp, if (activo) AppColors.Accent else AppColors.Border, RoundedCornerShape(50))
            .clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(texto, color = if (activo) Color.White else AppColors.TextPrimary, style = MaterialTheme.typography.labelLarge, maxLines = 1)
    }
}

@Composable
private fun <T> Cuadricula(items: List<T>, columnas: Int, contenido: @Composable (T, Modifier) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        items.chunked(columnas).forEach { fila ->
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                fila.forEach { contenido(it, Modifier.weight(1f).fillMaxHeight()) }
                repeat(columnas - fila.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun Cifra(titulo: String, valor: String, color: Color, detalle: String? = null, modifier: Modifier = Modifier) {
    Tarjeta(modifier) {
        Text(valor, color = color, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.ExtraBold)
        Text(titulo, color = AppColors.TextPrimary, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
        if (detalle != null) Text(detalle, color = AppColors.TextMuted, style = MaterialTheme.typography.bodySmall)
    }
}

/** Gráfica circular (dona) con su leyenda. */
@Composable
private fun Dona(partes: List<Triple<String, Int, Color>>, centro: String, modifier: Modifier = Modifier) {
    val total = partes.sumOf { it.second }
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(130.dp), contentAlignment = Alignment.Center) {
            Canvas(Modifier.fillMaxSize()) {
                val grosor = size.minDimension * 0.16f
                val area = Size(size.minDimension - grosor, size.minDimension - grosor)
                val esquina = Offset(grosor / 2f, grosor / 2f)
                if (total == 0) {
                    drawArc(AppColors.Border, 0f, 360f, false, esquina, area, style = Stroke(grosor))
                } else {
                    var inicio = -90f
                    partes.filter { it.second > 0 }.forEach { (_, v, c) ->
                        val barrido = 360f * v / total
                        drawArc(c, inicio, barrido, false, esquina, area, style = Stroke(grosor, cap = StrokeCap.Butt))
                        inicio += barrido
                    }
                }
            }
            Text(centro, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.ExtraBold)
        }
        Spacer(Modifier.width(16.dp))
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            partes.forEach { (t, v, c) ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(10.dp).clip(CircleShape).background(c))
                    Spacer(Modifier.width(8.dp))
                    Text("$t: $v", style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}

/** Barra horizontal partida en dos colores (por ejemplo, atendidas y pendientes). */
@Composable
private fun BarraDoble(etiqueta: String, a: Int, b: Int, maximo: Int, colorA: Color, colorB: Color, texto: String) {
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Row {
            Text(etiqueta, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(texto, color = AppColors.TextMuted, style = MaterialTheme.typography.bodySmall)
        }
        Spacer(Modifier.height(4.dp))
        Box(Modifier.fillMaxWidth().height(10.dp).clip(RoundedCornerShape(5.dp)).background(AppColors.SurfaceAlt)) {
            val m = maximo.coerceAtLeast(1).toFloat()
            Row(Modifier.fillMaxHeight()) {
                if (a > 0) Box(Modifier.fillMaxHeight().fillMaxWidth(a / m).background(colorA))
                if (b > 0) Box(Modifier.fillMaxHeight().fillMaxWidth((b / (m - a).coerceAtLeast(1f)).coerceAtMost(1f)).background(colorB))
            }
        }
    }
}

/** Días entre dos fechas "AAAA-MM-DD" (para "quedan N días"). */
internal fun diasEntre(desde: String, hasta: String): Int {
    fun dias(f: String): Long? {
        val p = f.take(10).split('-').mapNotNull { it.toIntOrNull() }
        if (p.size != 3) return null
        var y = p[0].toLong()
        val m = p[1]
        val d = p[2]
        if (m <= 2) y -= 1
        val era = (if (y >= 0) y else y - 399) / 400
        val yoe = y - era * 400
        val doy = (153 * (if (m > 2) m - 3 else m + 9) + 2) / 5 + d - 1
        val doe = yoe * 365 + yoe / 4 - yoe / 100 + doy
        return era * 146_097 + doe - 719_468
    }
    val a = dias(desde) ?: return 0
    val b = dias(hasta) ?: return 0
    return (b - a).toInt()
}

// =================================================================================================
//  Mapa de calles (Fase 4)
// =================================================================================================

/**
 * Mapa de Las Camelinas dibujado con los trazos reales de cada calle (coordenadas de OpenStreetMap
 * guardadas en el servidor). Cada calle se pinta con el color de su semáforo; al tocarla se elige.
 */
/** Lo que recibe el mapa de la página web (aquago-web.js). */
@kotlinx.serialization.Serializable
private data class DatosMapa(val calles: List<EstadisticasCalle>, val seleccionada: String?)

private val jsonMapa = kotlinx.serialization.json.Json { encodeDefaults = true }

@Composable
fun MapaCalles(
    calles: List<EstadisticasCalle>,
    seleccionada: String?,
    onSeleccion: (String) -> Unit,
    alto: androidx.compose.ui.unit.Dp,
    idWeb: String,
    modifier: Modifier = Modifier,
    conNombres: Boolean = true,
    /** `true` mientras hay un diálogo abierto: el mapa web (HTML) se dibuja encima de todo y lo taparía. */
    oculto: Boolean = false
) {
    // En la página web: mapa real con calles y satélite (Leaflet + OpenStreetMap)
    val mapaWeb = Plataforma.mapaWeb
    if (mapaWeb != null) {
        val datos = remember(calles, seleccionada) {
            jsonMapa.encodeToString(DatosMapa.serializer(), DatosMapa(calles.filter { it.trazos.isNotEmpty() }, seleccionada))
        }
        val alElegir by rememberUpdatedState(onSeleccion)
        LaunchedEffect(datos) { mapaWeb(idWeb, datos) { calle -> alElegir(calle) } }
        if (oculto) {
            Box(modifier.fillMaxWidth().height(alto).clip(RoundedCornerShape(16.dp)).background(AppColors.SurfaceAlt))
        } else {
            ZonaWeb(idWeb, alto, modifier)
        }
        return
    }
    MapaDibujado(calles, seleccionada, onSeleccion, modifier.fillMaxWidth().height(alto), conNombres)
}

/** Mapa dibujado con los trazos (para la app, donde no hay página web). */
@Composable
private fun MapaDibujado(
    calles: List<EstadisticasCalle>,
    seleccionada: String?,
    onSeleccion: (String) -> Unit,
    modifier: Modifier,
    conNombres: Boolean
) {
    val conTrazo = calles.filter { it.trazos.isNotEmpty() }
    val medidor = rememberTextMeasurer()
    val letra = archivo()
    if (conTrazo.isEmpty()) {
        Box(modifier.clip(RoundedCornerShape(16.dp)).background(AppColors.SurfaceAlt), contentAlignment = Alignment.Center) {
            Text("Sin trazos de calles para dibujar", color = AppColors.TextMuted)
        }
        return
    }
    val puntos = conTrazo.flatMap { c -> c.trazos.flatten() }.filter { it.size >= 2 }
    val minLat = puntos.minOf { it[0] }
    val maxLat = puntos.maxOf { it[0] }
    val minLon = puntos.minOf { it[1] }
    val maxLon = puntos.maxOf { it[1] }
    // Proyección sencilla (en una colonia la Tierra es plana): la longitud se encoge con el coseno de la latitud
    val factorLon = cos(((minLat + maxLat) / 2.0) * kotlin.math.PI / 180.0)
    val anchoGeo = ((maxLon - minLon) * factorLon).coerceAtLeast(1e-6)
    val altoGeo = (maxLat - minLat).coerceAtLeast(1e-6)

    fun proyectar(ancho: Float, alto: Float): (List<Double>) -> Offset {
        val margen = 24f
        val escala = min((ancho - 2 * margen) / anchoGeo, (alto - 2 * margen) / altoGeo)
        val dx = (ancho - anchoGeo * escala) / 2.0
        val dy = (alto - altoGeo * escala) / 2.0
        return { p -> Offset((dx + (p[1] - minLon) * factorLon * escala).toFloat(), (dy + (maxLat - p[0]) * escala).toFloat()) }
    }

    fun distancia(p: Offset, a: Offset, b: Offset): Float {
        val ab = b - a
        val largo2 = ab.x * ab.x + ab.y * ab.y
        if (largo2 == 0f) return (p - a).getDistance()
        val t = (((p.x - a.x) * ab.x + (p.y - a.y) * ab.y) / largo2).coerceIn(0f, 1f)
        val cerca = Offset(a.x + ab.x * t, a.y + ab.y * t)
        return (p - cerca).getDistance()
    }

    Box(modifier.clip(RoundedCornerShape(16.dp)).background(AppColors.SurfaceAlt).border(1.dp, AppColors.Border, RoundedCornerShape(16.dp))) {
        Canvas(
            Modifier.fillMaxSize().pointerInput(conTrazo) {
                detectTapGestures { toque ->
                    val p = proyectar(size.width.toFloat(), size.height.toFloat())
                    var mejor: String? = null
                    var mejorDist = 28f * density
                    conTrazo.forEach { c ->
                        c.trazos.forEach { tramo ->
                            tramo.zipWithNext().forEach { (a, b) ->
                                if (a.size >= 2 && b.size >= 2) {
                                    val d = distancia(toque, p(a), p(b))
                                    if (d < mejorDist) { mejorDist = d; mejor = c.calle }
                                }
                            }
                        }
                    }
                    mejor?.let(onSeleccion)
                }
            }
        ) {
            val p = proyectar(size.width, size.height)
            val grosor = 5.dp.toPx()
            // Primero las calles, luego la elegida encima
            val orden = conTrazo.sortedBy { it.calle == seleccionada }
            orden.forEach { c ->
                val elegida = c.calle == seleccionada
                c.trazos.forEach { tramo ->
                    tramo.zipWithNext().forEach { (a, b) ->
                        if (a.size >= 2 && b.size >= 2) {
                            if (elegida) drawLine(AppColors.AzulNoche, p(a), p(b), grosor * 2.4f, StrokeCap.Round)
                            drawLine(colorNivel(c.nivel), p(a), p(b), if (elegida) grosor * 1.6f else grosor, StrokeCap.Round)
                        }
                    }
                }
            }
            if (conNombres) {
                conTrazo.filter { it.oficial }.forEach { c ->
                    val tramo = c.trazos.maxByOrNull { it.size } ?: return@forEach
                    val medio = tramo[tramo.size / 2].takeIf { it.size >= 2 } ?: return@forEach
                    val centro = p(medio)
                    val estilo = TextStyle(
                        fontFamily = letra,
                        fontSize = 11.sp,
                        fontWeight = if (c.calle == seleccionada) FontWeight.Bold else FontWeight.SemiBold,
                        color = AppColors.AzulNoche
                    )
                    val medido = medidor.measure(c.calle, estilo)
                    val esquina = Offset(centro.x - medido.size.width / 2f, centro.y - medido.size.height - 6f)
                    drawRoundRect(
                        Color.White.copy(alpha = 0.85f),
                        topLeft = esquina - Offset(4f, 1f),
                        size = Size(medido.size.width + 8f, medido.size.height + 2f),
                        cornerRadius = androidx.compose.ui.geometry.CornerRadius(6f)
                    )
                    drawText(medido, topLeft = esquina)
                }
            }
        }
    }
}

@Composable
private fun LeyendaMapa(umbralVerde: Int, umbralAmarillo: Int) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        listOf(
            "VERDE" to "≥ $umbralVerde % al corriente",
            "AMARILLO" to "$umbralAmarillo–${umbralVerde - 1} %",
            "ROJO" to "< $umbralAmarillo %",
            "SIN_DATOS" to "Sin vecinos"
        ).forEach { (n, t) ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(width = 18.dp, height = 6.dp).clip(RoundedCornerShape(3.dp)).background(colorNivel(n)))
                Spacer(Modifier.width(6.dp))
                Text(t, style = MaterialTheme.typography.bodySmall, color = AppColors.TextMuted)
            }
        }
    }
}

@Composable
private fun DetalleCalle(c: EstadisticasCalle, anio: Int, modifier: Modifier = Modifier) {
    Tarjeta(modifier, borde = colorNivel(c.nivel)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(c.calle, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.ExtraBold)
                Text(etiquetaNivel(c.nivel), color = colorNivel(c.nivel), fontWeight = FontWeight.SemiBold)
            }
            Text(c.cumplimiento?.let { "$it %" } ?: "—", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.ExtraBold, color = colorNivel(c.nivel))
        }
        Spacer(Modifier.height(10.dp))
        val filas = listOf(
            "Ciudadanos registrados" to "${c.ciudadanos}",
            "Con predial $anio registrado" to "${c.alCorriente}",
            "Sin pago $anio" to "${c.sinPago}",
            "Solicitudes" to "${c.solicitudes}",
            "Atendidas (entregadas)" to "${c.atendidas}",
            "Pendientes" to "${c.pendientes}",
            "No entregadas / canceladas" to "${c.noEntregadas} / ${c.canceladas}",
            "Litros entregados" to "${formatLitros(c.litrosEntregados)} L",
            "Litros pedidos" to "${formatLitros(c.litrosPedidos)} L"
        )
        filas.forEach { (t, v) ->
            Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                Text(t, color = AppColors.TextMuted, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                Text(v, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

// =================================================================================================
//  Inicio (Fase 11)
// =================================================================================================

@Composable
fun SeccionInicio(session: LoginResponse, recarga: Int, ancha: Boolean, onSessionExpired: () -> Unit, onIr: (String) -> Unit) {
    when (val c = cargarDatos(session, recarga, onSessionExpired) { obtenerTablero(it) }) {
        Carga.Cargando -> EstadoCargando("Preparando el resumen...")
        is Carga.Fallo -> EstadoError(c.mensaje) {}
        is Carga.Lista -> {
            val t = c.datos
            val e = t.estadisticas
            Cuadricula(
                listOf(
                    Triple("Ciudadanos", "${e.ciudadanos}", AppColors.Accent) to "registrados y activos",
                    Triple("Al corriente", "${e.alCorriente}", AppColors.Green) to "predial ${e.anio} registrado",
                    Triple("Sin pago ${e.anio}", "${e.sinPago}", AppColors.Red) to (e.cumplimiento?.let { "cumplimiento $it %" } ?: "sin datos"),
                    Triple("Comprobantes ${e.anio}", "${t.pagosAnio}", AppColors.Blue) to "pagos registrados",
                    Triple("Solicitudes pendientes", "${e.pendientes}", AppColors.Yellow) to "${t.sinRepartidor} sin repartidor",
                    Triple("Entregadas", "${e.atendidas}", AppColors.Green) to "${formatLitros(e.litrosEntregados)} L en total",
                    Triple("Litros este mes", formatLitros(t.litrosMes), AppColors.Blue) to "entregados",
                    Triple("Cuentas por revisar", "${t.cuentasEnRevision}", AppColors.Yellow) to "esperan validación"
                ),
                if (ancha) 4 else 2
            ) { (tri, det), mod -> Cifra(tri.first, tri.second, tri.third, det, mod) }

            Spacer(Modifier.height(16.dp))
            if (t.alertas.isNotEmpty()) {
                Tarjeta {
                    TituloSeccion("Alertas", "${t.alertas.size} por atender")
                    Spacer(Modifier.height(8.dp))
                    t.alertas.forEach { a ->
                        val color = if (a.nivel == "ROJO") AppColors.Red else AppColors.Yellow
                        Row(
                            Modifier.fillMaxWidth().padding(vertical = 4.dp).clip(RoundedCornerShape(12.dp))
                                .background(if (a.nivel == "ROJO") AppColors.RojoFondo else AppColors.AmbarFondo)
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            AppIcon(Icono.ALERTA, color, 18.dp)
                            Spacer(Modifier.width(10.dp))
                            Text(a.texto, color = AppColors.TextPrimary, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))
            }

            var elegida by remember { mutableStateOf<String?>(null) }
            val bloques = listOf<@Composable (Modifier) -> Unit>(
                { mod ->
                    Tarjeta(mod) {
                        TituloSeccion("Demanda por calle", "Solicitudes atendidas y pendientes") {
                            TextButton(onClick = { onIr("CALLES") }) { Text("Ver todo", color = AppColors.Accent) }
                        }
                        Spacer(Modifier.height(6.dp))
                        val top = e.calles.filter { it.solicitudes > 0 }.sortedByDescending { it.solicitudes }.take(6)
                        if (top.isEmpty()) Text("Todavía no hay solicitudes.", color = AppColors.TextMuted)
                        val maximo = top.maxOfOrNull { it.solicitudes } ?: 1
                        top.forEach { s ->
                            BarraDoble(s.calle, s.atendidas, s.pendientes, maximo, AppColors.Green, AppColors.Yellow, "${s.atendidas} entregadas · ${s.pendientes} pendientes")
                        }
                    }
                },
                { mod ->
                    Tarjeta(mod) {
                        TituloSeccion("Mapa de Las Camelinas", "Color según el pago del predial ${e.anio}") {
                            TextButton(onClick = { onIr("CALLES") }) { Text("Abrir", color = AppColors.Accent) }
                        }
                        Spacer(Modifier.height(8.dp))
                        MapaCalles(e.calles, elegida, { elegida = it }, alto = 260.dp, idWeb = "mapa-inicio", conNombres = false)
                        Spacer(Modifier.height(8.dp))
                        val sel = e.calles.firstOrNull { it.calle == elegida }
                        Text(
                            sel?.let { "${it.calle}: ${it.ciudadanos} vecinos · ${it.cumplimiento?.let { p -> "$p %" } ?: "sin datos"} · ${it.pendientes} pendientes" }
                                ?: "Toca una calle para ver sus datos",
                            color = AppColors.TextMuted, style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            )
            if (ancha) {
                Row(Modifier.fillMaxWidth().height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    bloques.forEach { it(Modifier.weight(1f).fillMaxHeight()) }
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(16.dp)) { bloques.forEach { it(Modifier) } }
            }

            Spacer(Modifier.height(16.dp))
            val abajo = listOf<@Composable (Modifier) -> Unit>(
                { mod ->
                    Tarjeta(mod) {
                        TituloSeccion("Últimos movimientos") {
                            TextButton(onClick = { onIr("BITACORA") }) { Text("Bitácora", color = AppColors.Accent) }
                        }
                        if (t.ultimos.isEmpty()) Text("Sin movimientos registrados todavía.", color = AppColors.TextMuted)
                        t.ultimos.forEach { r -> FilaBitacora(r, compacta = true) }
                    }
                },
                { mod ->
                    Tarjeta(mod) {
                        TituloSeccion("Respaldo de la información") {
                            TextButton(onClick = { onIr("RESPALDOS") }) { Text("Respaldos", color = AppColors.Accent) }
                        }
                        Spacer(Modifier.height(6.dp))
                        val r = t.ultimoRespaldo
                        if (r == null) {
                            Text("Aún no hay respaldos. El servidor hace uno automático cada día.", color = AppColors.TextMuted)
                        } else {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                StatusChip(if (r.estado == "EXITOSO") "Exitoso" else "Falló", if (r.estado == "EXITOSO") AppColors.Green else AppColors.Red)
                                Spacer(Modifier.width(8.dp))
                                Text(fechaHoraCorta(r.fecha), fontWeight = FontWeight.SemiBold)
                            }
                            Spacer(Modifier.height(6.dp))
                            Text("${r.usuarios} cuentas · ${r.solicitudes} solicitudes · ${r.pagos} comprobantes", color = AppColors.TextMuted)
                        }
                        Spacer(Modifier.height(10.dp))
                        Text("En la papelera: ${t.enPapelera}", color = AppColors.TextMuted, style = MaterialTheme.typography.bodySmall)
                        Text("Avisos sin leer: ${t.avisosSinLeer}", color = AppColors.TextMuted, style = MaterialTheme.typography.bodySmall)
                    }
                }
            )
            if (ancha) {
                Row(Modifier.fillMaxWidth().height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Box(Modifier.weight(2f).fillMaxHeight()) { abajo[0](Modifier.fillMaxHeight()) }
                    Box(Modifier.weight(1f).fillMaxHeight()) { abajo[1](Modifier.fillMaxHeight()) }
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(16.dp)) { abajo.forEach { it(Modifier) } }
            }
        }
    }
}

// =================================================================================================
//  Calles y mapa (fases 3 y 4)
// =================================================================================================

private enum class Periodo(val etiqueta: String, val dias: Int?) { TODO("Todo", null), MES("Últimos 30 días", 30), SEMANA("Últimos 7 días", 7) }

@Composable
fun SeccionCalles(session: LoginResponse, recarga: Int, ancha: Boolean, onSessionExpired: () -> Unit, onAgregarCalle: (String) -> Unit) {
    var periodo by remember { mutableStateOf(Periodo.TODO) }
    var nivel by remember { mutableStateOf<String?>(null) }
    var elegida by remember { mutableStateOf<String?>(null) }
    var agregar by remember { mutableStateOf(false) }
    val desde = periodo.dias?.let { Plataforma.fechaLocal(-(it - 1)) }
    val hasta = periodo.dias?.let { Plataforma.fechaLocal(0) }
    val carga = cargarDatos(session, recarga * 10 + periodo.ordinal, onSessionExpired) { obtenerEstadisticas(it, desde, hasta) }

    Row(verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Periodo.entries.forEach { p -> Chip(p.etiqueta, periodo == p) { periodo = p } }
        }
        Spacer(Modifier.width(8.dp))
        BotonSecundario("Agregar calle", { agregar = true }, icono = Icono.MAS)
    }
    Spacer(Modifier.height(10.dp))
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Chip("Todas las calles", nivel == null) { nivel = null }
        listOf("VERDE", "AMARILLO", "ROJO", "SIN_DATOS").forEach { n -> Chip(etiquetaNivel(n), nivel == n) { nivel = n } }
    }
    Spacer(Modifier.height(14.dp))

    when (carga) {
        Carga.Cargando -> EstadoCargando("Calculando estadísticas por calle...")
        is Carga.Fallo -> EstadoError(carga.mensaje) {}
        is Carga.Lista -> {
            val e = carga.datos
            val calles = e.calles.filter { nivel == null || it.nivel == nivel }
            Cuadricula(
                listOf(
                    Triple("Cumplimiento", e.cumplimiento?.let { "$it %" } ?: "—", colorNivel(if (e.cumplimiento == null) "SIN_DATOS" else if (e.cumplimiento >= e.umbralVerde) "VERDE" else if (e.cumplimiento >= e.umbralAmarillo) "AMARILLO" else "ROJO")),
                    Triple("Solicitudes", "${e.solicitudes}", AppColors.Accent),
                    Triple("Atendidas", "${e.atendidas}", AppColors.Green),
                    Triple("Pendientes", "${e.pendientes}", AppColors.Yellow)
                ),
                if (ancha) 4 else 2
            ) { (t, v, c), mod -> Cifra(t, v, c, modifier = mod) }
            Spacer(Modifier.height(16.dp))

            val bloques = listOf<@Composable (Modifier) -> Unit>(
                { mod ->
                    Tarjeta(mod) {
                        TituloSeccion("Mapa", "Toca una calle para ver sus datos · arriba a la derecha cambias a satélite")
                        Spacer(Modifier.height(8.dp))
                        MapaCalles(calles, elegida, { elegida = it }, alto = if (ancha) 420.dp else 300.dp, idWeb = "mapa-calles", oculto = agregar)
                        Spacer(Modifier.height(8.dp))
                        LeyendaMapa(e.umbralVerde, e.umbralAmarillo)
                        TextButton(onClick = {
                            Plataforma.abrirMapa((elegida?.let { "$it, " } ?: "") + "Las Camelinas, Santiago Tulantepec, Hidalgo")
                        }) {
                            AppIcon(Icono.MAPA, AppColors.Accent, 16.dp)
                            Spacer(Modifier.width(6.dp))
                            Text(if (elegida != null) "Ver $elegida en Google Maps" else "Abrir Las Camelinas en Google Maps", color = AppColors.Accent)
                        }
                    }
                },
                { mod ->
                    Column(mod, verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        val sel = e.calles.firstOrNull { it.calle == elegida }
                        if (sel != null) {
                            DetalleCalle(sel, e.anio)
                        } else {
                            Tarjeta {
                                TituloSeccion("Pago del predial ${e.anio}", "Toda la colonia")
                                Spacer(Modifier.height(10.dp))
                                Dona(
                                    listOf(
                                        Triple("Al corriente", e.alCorriente, AppColors.Green),
                                        Triple("Sin pago", e.sinPago, AppColors.Red)
                                    ),
                                    e.cumplimiento?.let { "$it %" } ?: "—"
                                )
                            }
                        }
                        Tarjeta {
                            TituloSeccion("Solicitudes por estado")
                            Spacer(Modifier.height(10.dp))
                            Dona(
                                listOf(
                                    Triple("Entregadas", e.atendidas, AppColors.Green),
                                    Triple("Pendientes", e.pendientes, Color(0xFFD08A00)),
                                    Triple("No entregadas", e.noEntregadas, AppColors.Red),
                                    Triple("Canceladas", e.canceladas, Color(0xFF8AA0B6))
                                ),
                                "${e.solicitudes}"
                            )
                        }
                    }
                }
            )
            if (ancha) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    bloques[0](Modifier.weight(3f))
                    bloques[1](Modifier.weight(2f))
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(16.dp)) { bloques.forEach { it(Modifier.fillMaxWidth()) } }
            }

            Spacer(Modifier.height(16.dp))
            Tarjeta {
                TituloSeccion("Comparación entre calles", "Ordenadas de más a menos adeudos") {
                    Plataforma.descargarTexto?.let { descargar ->
                        BotonSecundario("Exportar CSV", {
                            descargar("aquago_calles_${Plataforma.fechaLocal(0)}.csv", estadisticasCsv(e))
                        }, icono = Icono.NOTA)
                    }
                }
                Spacer(Modifier.height(8.dp))
                val ordenadas = calles.sortedWith(compareByDescending<EstadisticasCalle> { it.sinPago }.thenByDescending { it.solicitudes })
                if (ordenadas.isEmpty()) Text("Ninguna calle con este filtro.", color = AppColors.TextMuted)
                ordenadas.forEach { c ->
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                            .background(if (c.calle == elegida) AppColors.AccentSoft else Color.Transparent)
                            .clickable { elegida = c.calle }
                            .padding(horizontal = 8.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(Modifier.size(12.dp).clip(CircleShape).background(colorNivel(c.nivel)))
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(c.calle, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                "${c.ciudadanos} vecinos · ${c.sinPago} sin pago · ${c.solicitudes} solicitudes (${c.pendientes} pendientes)",
                                color = AppColors.TextMuted, style = MaterialTheme.typography.bodySmall
                            )
                        }
                        Text(c.cumplimiento?.let { "$it %" } ?: "—", fontWeight = FontWeight.Bold, color = colorNivel(c.nivel))
                    }
                }
            }
        }
    }

    if (agregar) {
        var nombre by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { agregar = false },
            containerColor = AppColors.Surface,
            shape = RoundedCornerShape(24.dp),
            title = { Text("Agregar una calle", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Aparecerá en la lista que eligen los vecinos al registrarse y al pedir pipa.", color = AppColors.TextMuted)
                    OutlinedTextField(
                        value = nombre, onValueChange = { nombre = it.take(60) }, singleLine = true,
                        label = { Text("Nombre (por ejemplo, Calle Jazmín)") },
                        shape = RoundedCornerShape(14.dp), colors = authFieldColors(), modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = { agregar = false; onAgregarCalle(nombre.trim()) },
                    enabled = nombre.trim().length >= 3,
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = AppColors.Accent, contentColor = Color.White)
                ) { Text("Agregar") }
            },
            dismissButton = { TextButton(onClick = { agregar = false }) { Text("Cancelar", color = AppColors.TextMuted) } }
        )
    }
}

/** Reporte de estadísticas por calle para Excel. */
fun estadisticasCsv(e: Estadisticas): String {
    fun campo(t: String) = if (t.any { it == ',' || it == '"' || it == '\n' }) "\"" + t.replace("\"", "\"\"") + "\"" else t
    val encabezado = "Calle,Ciudadanos,Con predial ${e.anio},Sin pago,Cumplimiento %,Semáforo,Solicitudes,Entregadas,Pendientes,No entregadas,Canceladas,Litros pedidos,Litros entregados"
    val filas = e.calles.map { c ->
        listOf(
            campo(c.calle), "${c.ciudadanos}", "${c.alCorriente}", "${c.sinPago}", c.cumplimiento?.toString().orEmpty(), etiquetaNivel(c.nivel),
            "${c.solicitudes}", "${c.atendidas}", "${c.pendientes}", "${c.noEntregadas}", "${c.canceladas}", "${c.litrosPedidos}", "${c.litrosEntregados}"
        ).joinToString(",")
    }
    val periodo = if (e.desde != null && e.hasta != null) "Periodo: ${e.desde} a ${e.hasta}" else "Periodo: todo"
    return (listOf("AquaGo - Estadísticas por calle de Las Camelinas", periodo, "", encabezado) + filas).joinToString("\r\n")
}

// =================================================================================================
//  Respaldos (Fase 6)
// =================================================================================================

private val NOMBRES_CATEGORIA = mapOf("usuarios" to "Cuentas", "solicitudes" to "Solicitudes", "pagos" to "Comprobantes")

@Composable
fun SeccionRespaldos(session: LoginResponse, recarga: Int, ancha: Boolean, onSessionExpired: () -> Unit, onCambio: () -> Unit) {
    var local by remember { mutableStateOf(0) }
    var aviso by remember { mutableStateOf<AvisoPantalla?>(null) }
    var trabajando by remember { mutableStateOf(false) }
    var restaurar by remember { mutableStateOf<InfoRespaldo?>(null) }
    val scope = rememberCoroutineScope()
    val carga = cargarDatos(session, recarga * 1000 + local, onSessionExpired) { obtenerRespaldos(it) }

    Tarjeta {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(44.dp).clip(RoundedCornerShape(14.dp)).background(AppColors.AccentSoft), contentAlignment = Alignment.Center) {
                AppIcon(Icono.RESPALDO, AppColors.Accent, 22.dp)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("Copias de seguridad", fontWeight = FontWeight.Bold)
                Text(
                    "El servidor respalda cuentas, solicitudes y comprobantes cada día y guarda cada copia 50 días. " +
                        "Cada respaldo lleva una huella (SHA-256): si alguien lo altera, no se deja restaurar.",
                    color = AppColors.TextMuted, style = MaterialTheme.typography.bodySmall
                )
            }
            Spacer(Modifier.width(10.dp))
            BotonColor(if (trabajando) "Respaldando..." else "Respaldar ahora", AppColors.Accent, {
                trabajando = true
                scope.launch {
                    when (val r = crearRespaldo(session.token)) {
                        is ApiResult.Ok -> aviso = AvisoPantalla("Respaldo creado: ${r.valor.usuarios} cuentas, ${r.valor.solicitudes} solicitudes y ${r.valor.pagos} comprobantes", AppColors.Green)
                        ApiResult.SesionVencida -> onSessionExpired()
                        else -> aviso = AvisoPantalla(r.mensajeDeError() ?: "No se pudo respaldar", AppColors.Red)
                    }
                    trabajando = false
                    local++
                }
            }, icono = Icono.MAS, enabled = !trabajando)
        }
    }
    Spacer(Modifier.height(12.dp))
    aviso?.let { AvisoAccion(it.texto, it.color) { aviso = null }; Spacer(Modifier.height(12.dp)) }

    when (carga) {
        Carga.Cargando -> EstadoCargando("Buscando respaldos...")
        is Carga.Fallo -> EstadoError(carga.mensaje) { local++ }
        is Carga.Lista -> if (carga.datos.isEmpty()) {
            EstadoVacio(Icono.RESPALDO, "Aún no hay respaldos", "El primero automático se hace al minuto de arrancar el servidor, o créalo ahora.")
        } else {
            Cuadricula(carga.datos, if (ancha) 2 else 1) { r, mod ->
                Tarjeta(mod, borde = if (r.estado == "EXITOSO") AppColors.Border else AppColors.Red) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(fechaHoraCorta(r.fecha), fontWeight = FontWeight.Bold)
                            Text(
                                when (r.tipo) { "AUTOMATICO" -> "Automático"; "MANUAL" -> "Manual · ${r.creadoPor}"; else -> "Antes de una restauración" },
                                color = AppColors.TextMuted, style = MaterialTheme.typography.bodySmall
                            )
                        }
                        StatusChip(if (r.estado == "EXITOSO") "Exitoso" else "Fallido", if (r.estado == "EXITOSO") AppColors.Green else AppColors.Red)
                    }
                    Spacer(Modifier.height(8.dp))
                    if (r.estado == "EXITOSO") {
                        InfoRow(Icono.LISTA, "${r.usuarios} cuentas · ${r.solicitudes} solicitudes · ${r.pagos} comprobantes")
                        InfoRow(Icono.CHECK, "Huella ${r.huella.take(12)}… · ${(r.bytes / 1024).coerceAtLeast(1)} KB")
                    } else {
                        InfoRow(Icono.ALERTA, r.mensaje ?: "No se pudo crear", color = AppColors.Red)
                    }
                    if (r.expiraEn.isNotBlank()) {
                        InfoRow(Icono.RELOJ, "Se conserva ${diasEntre(Plataforma.fechaLocal(0), r.expiraEn).coerceAtLeast(0)} días más")
                    }
                    if (r.estado == "EXITOSO") {
                        Spacer(Modifier.height(10.dp))
                        BotonSecundario("Restaurar…", { restaurar = r }, Modifier.fillMaxWidth(), icono = Icono.ACTUALIZAR)
                    }
                }
            }
        }
    }

    restaurar?.let { r ->
        DialogoRestaurar(session, r, onSessionExpired, onCerrar = { restaurar = null }) { resultado ->
            restaurar = null
            aviso = AvisoPantalla(resultado, AppColors.Green)
            local++
            onCambio()
        }
    }
}

@Composable
private fun DialogoRestaurar(session: LoginResponse, r: InfoRespaldo, onSessionExpired: () -> Unit, onCerrar: () -> Unit, onHecho: (String) -> Unit) {
    var categorias by remember { mutableStateOf(setOf("solicitudes")) }
    var modo by remember { mutableStateOf(ModoRestauracion.FALTANTES) }
    var vista by remember { mutableStateOf<VistaRestauracion?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var trabajando by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    fun cambiar() { vista = null; error = null }

    AlertDialog(
        onDismissRequest = { if (!trabajando) onCerrar() },
        containerColor = AppColors.Surface,
        shape = RoundedCornerShape(24.dp),
        title = { Text("Restaurar el respaldo del ${fechaHoraCorta(r.fecha)}", fontWeight = FontWeight.Bold) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("1. ¿Qué quieres recuperar?", fontWeight = FontWeight.SemiBold)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NOMBRES_CATEGORIA.forEach { (clave, nombre) ->
                        Chip(nombre, clave in categorias) {
                            categorias = if (clave in categorias) categorias - clave else categorias + clave
                            cambiar()
                        }
                    }
                }
                Text("2. ¿Cómo?", fontWeight = FontWeight.SemiBold)
                listOf(
                    ModoRestauracion.FALTANTES to "Solo lo que falta (no toca lo que existe ahora)",
                    ModoRestauracion.FALTANTES_Y_MODIFICADOS to "Lo que falta y lo que cambió (regresa esos registros a como estaban)",
                    ModoRestauracion.COMPLETA to "Completa: dejar todo como en el respaldo (lo nuevo va a la papelera)"
                ).forEach { (m, t) ->
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { modo = m; cambiar() }.padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = modo == m, onClick = { modo = m; cambiar() })
                        Text(t, style = MaterialTheme.typography.bodyMedium)
                    }
                }
                vista?.let { v ->
                    HorizontalDivider(color = AppColors.Border)
                    Text("3. Esto es lo que va a pasar", fontWeight = FontWeight.SemiBold)
                    if (!v.integridadOk) Text("El respaldo está dañado: no se puede restaurar.", color = AppColors.Red)
                    v.categorias.forEach { c ->
                        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(AppColors.SurfaceAlt).padding(10.dp)) {
                            Text(NOMBRES_CATEGORIA[c.categoria] ?: c.categoria, fontWeight = FontWeight.Bold)
                            Text("Vuelven: ${c.faltantes} · Cambiaron: ${c.modificados} · Iguales: ${c.iguales} · Solo existen ahora: ${c.soloActuales}", style = MaterialTheme.typography.bodySmall)
                            c.ejemplos.forEach { ej -> Text("• $ej", color = AppColors.TextMuted, style = MaterialTheme.typography.bodySmall) }
                        }
                    }
                    v.advertencias.forEach { a -> Text("⚠ $a", color = AppColors.Yellow, style = MaterialTheme.typography.bodySmall) }
                }
                error?.let { Text(it, color = AppColors.Red) }
            }
        },
        confirmButton = {
            val lista = vista
            Button(
                enabled = !trabajando && categorias.isNotEmpty() && (lista == null || lista.integridadOk),
                onClick = {
                    trabajando = true
                    scope.launch {
                        if (lista == null) {
                            when (val res = vistaPreviaRestauracion(session.token, r.id, categorias.toList(), modo)) {
                                is ApiResult.Ok -> vista = res.valor
                                ApiResult.SesionVencida -> onSessionExpired()
                                else -> error = res.mensajeDeError()
                            }
                        } else {
                            when (val res = restaurarRespaldo(session.token, r.id, categorias.toList(), modo)) {
                                is ApiResult.Ok -> {
                                    val x = res.valor
                                    onHecho("Restauración lista: ${x.restaurados} recuperados, ${x.actualizados} actualizados, ${x.aPapelera} a la papelera. Antes se guardó un respaldo del estado anterior." +
                                        (if (x.mensajes.isNotEmpty()) " " + x.mensajes.joinToString(" ") else ""))
                                }
                                ApiResult.SesionVencida -> onSessionExpired()
                                else -> error = res.mensajeDeError()
                            }
                        }
                        trabajando = false
                    }
                },
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = if (lista == null) AppColors.Accent else AppColors.Red, contentColor = Color.White)
            ) { Text(if (trabajando) "Un momento..." else if (lista == null) "Ver qué cambiaría" else "Confirmar y restaurar") }
        },
        dismissButton = { TextButton(onClick = onCerrar, enabled = !trabajando) { Text("Cancelar", color = AppColors.TextMuted) } }
    )
}

// =================================================================================================
//  Papelera (Fase 7)
// =================================================================================================

@Composable
fun SeccionPapelera(session: LoginResponse, recarga: Int, ancha: Boolean, onSessionExpired: () -> Unit, onCambio: () -> Unit) {
    var local by remember { mutableStateOf(0) }
    var tipo by remember { mutableStateOf<String?>(null) }
    var elegidos by remember { mutableStateOf(setOf<String>()) }
    var aviso by remember { mutableStateOf<AvisoPantalla?>(null) }
    val scope = rememberCoroutineScope()
    val carga = cargarDatos(session, recarga * 1000 + local, onSessionExpired) { obtenerPapelera(it) }

    fun recuperar(ids: List<String>) {
        scope.launch {
            when (val r = recuperarDePapelera(session.token, ids)) {
                is ApiResult.Ok -> aviso = AvisoPantalla(
                    "${r.valor.recuperados} recuperado(s)." + (if (r.valor.errores.isNotEmpty()) " " + r.valor.errores.joinToString(" ") else ""),
                    if (r.valor.errores.isEmpty()) AppColors.Green else AppColors.Yellow
                )
                ApiResult.SesionVencida -> onSessionExpired()
                else -> aviso = AvisoPantalla(r.mensajeDeError() ?: "No se pudo recuperar", AppColors.Red)
            }
            elegidos = emptySet()
            local++
            onCambio()
        }
    }

    Text(
        "Lo que se elimina no se borra de inmediato: se queda aquí 50 días y se puede regresar a su lugar. Después se borra solo.",
        color = AppColors.TextMuted
    )
    Spacer(Modifier.height(12.dp))
    Row(verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(null to "Todo", "SOLICITUD" to "Solicitudes", "USUARIO" to "Cuentas", "PAGO" to "Comprobantes").forEach { (t, e) ->
                Chip(e, tipo == t) { tipo = t }
            }
        }
        if (elegidos.isNotEmpty()) {
            Spacer(Modifier.width(8.dp))
            BotonColor("Recuperar (${elegidos.size})", AppColors.Green, { recuperar(elegidos.toList()) }, icono = Icono.ACTUALIZAR)
        }
    }
    Spacer(Modifier.height(12.dp))
    aviso?.let { AvisoAccion(it.texto, it.color) { aviso = null }; Spacer(Modifier.height(12.dp)) }

    when (carga) {
        Carga.Cargando -> EstadoCargando("Abriendo la papelera...")
        is Carga.Fallo -> EstadoError(carga.mensaje) { local++ }
        is Carga.Lista -> {
            val lista = carga.datos.filter { tipo == null || it.tipo == tipo }
            if (lista.isEmpty()) {
                EstadoVacio(Icono.PAPELERA, "La papelera está vacía", "Aquí aparecerá lo que elimines de Solicitudes o Usuarios.")
            } else {
                Cuadricula(lista, if (ancha) 2 else 1) { e, mod ->
                    val marcado = e.id in elegidos
                    Tarjeta(mod, borde = if (marcado) AppColors.Accent else AppColors.Border) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = marcado, onCheckedChange = { elegidos = if (marcado) elegidos - e.id else elegidos + e.id })
                            Column(Modifier.weight(1f)) {
                                Text(e.resumen, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                Text("Eliminado por ${e.eliminadoPor} el ${fechaHoraCorta(e.eliminadoEn)}", color = AppColors.TextMuted, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            StatusChip(when (e.tipo) { "SOLICITUD" -> "Solicitud"; "USUARIO" -> "Cuenta"; "PAGO" -> "Comprobante"; else -> e.tipo }, AppColors.Accent)
                            Spacer(Modifier.width(8.dp))
                            val quedan = diasEntre(Plataforma.fechaLocal(0), e.expiraEn).coerceAtLeast(0)
                            Text("Quedan $quedan días", color = if (quedan <= 5) AppColors.Red else AppColors.TextMuted, style = MaterialTheme.typography.bodySmall)
                            Spacer(Modifier.weight(1f))
                            BotonSecundario("Recuperar", { recuperar(listOf(e.id)) }, icono = Icono.ACTUALIZAR)
                        }
                    }
                }
            }
        }
    }
}

// =================================================================================================
//  Bitácora (Fase 9)
// =================================================================================================

private val OPERACIONES = mapOf(
    "CREAR" to "Creó", "CANCELAR" to "Canceló", "ASIGNAR" to "Asignó", "DESASIGNAR" to "Quitó repartidor", "ENTREGA" to "Entrega",
    "ELIMINAR" to "Eliminó", "RECUPERAR" to "Recuperó", "RESTAURAR" to "Restauró", "ALTA" to "Dio de alta", "REGISTRO" to "Se registró",
    "CAMBIAR_ESTADO" to "Cambió estado", "EDITAR_PERFIL" to "Editó perfil", "RESPALDO_MANUAL" to "Respaldo manual",
    "RESPALDO_AUTOMATICO" to "Respaldo automático", "RESPALDO_PREVIO_RESTAURACION" to "Respaldo previo", "PURGAR_PAPELERA" to "Limpió papelera",
    "PURGAR_RESPALDOS" to "Limpió respaldos"
)

@Composable
private fun FilaBitacora(r: RegistroBitacora, compacta: Boolean = false) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.Top) {
        Box(
            Modifier.padding(top = 6.dp).size(8.dp).clip(CircleShape)
                .background(if (r.resultado == "OK" || r.resultado == "EXITOSO") AppColors.Accent else AppColors.Red)
        )
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                "${r.usuario} · ${OPERACIONES[r.operacion] ?: OPERACIONES[r.operacion.removePrefix("SYNC_")] ?: r.operacion} · ${r.entidad.lowercase()}",
                fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium
            )
            Text(r.detalle, color = AppColors.TextMuted, style = MaterialTheme.typography.bodySmall, maxLines = if (compacta) 1 else 3, overflow = TextOverflow.Ellipsis)
            if (!compacta && (r.antes != null || r.despues != null)) {
                Text("${r.antes ?: "—"} → ${r.despues ?: "—"}", color = AppColors.Blue, style = MaterialTheme.typography.bodySmall)
            }
            if (r.resultado != "OK" && r.resultado != "EXITOSO") Text("Resultado: ${r.resultado}", color = AppColors.Red, style = MaterialTheme.typography.bodySmall)
        }
        Text(fechaHoraCorta(r.fecha), color = AppColors.TextMuted, style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
fun SeccionBitacora(session: LoginResponse, recarga: Int, ancha: Boolean, onSessionExpired: () -> Unit) {
    var entidad by remember { mutableStateOf<String?>(null) }
    var texto by remember { mutableStateOf("") }
    val entidades = listOf(null to "Todo", "SOLICITUD" to "Solicitudes", "USUARIO" to "Cuentas", "PAGO" to "Pagos", "RESPALDO" to "Respaldos", "CALLE" to "Calles", "PAPELERA" to "Papelera")
    val clave = entidades.indexOfFirst { it.first == entidad }.coerceAtLeast(0)
    val carga = cargarDatos(session, recarga * 10 + clave, onSessionExpired) { obtenerBitacora(it, entidad) }

    Row(verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            entidades.forEach { (e, t) -> Chip(t, entidad == e) { entidad = e } }
        }
        val lista = (carga as? Carga.Lista)?.datos
        if (lista != null) {
            Plataforma.descargarTexto?.let { descargar ->
                Spacer(Modifier.width(8.dp))
                BotonSecundario("Exportar CSV", { descargar("aquago_bitacora_${Plataforma.fechaLocal(0)}.csv", bitacoraCsv(lista)) }, icono = Icono.NOTA)
            }
        }
    }
    Spacer(Modifier.height(10.dp))
    OutlinedTextField(
        value = texto, onValueChange = { texto = it }, singleLine = true,
        label = { Text("Buscar por usuario o detalle") },
        shape = RoundedCornerShape(14.dp), colors = authFieldColors(), modifier = Modifier.fillMaxWidth()
    )
    Spacer(Modifier.height(12.dp))
    when (carga) {
        Carga.Cargando -> EstadoCargando("Leyendo la bitácora...")
        is Carga.Fallo -> EstadoError(carga.mensaje) {}
        is Carga.Lista -> {
            val q = texto.trim().lowercase()
            val visibles = carga.datos.filter { q.isEmpty() || it.usuario.lowercase().contains(q) || it.detalle.lowercase().contains(q) }
            if (visibles.isEmpty()) {
                EstadoVacio(Icono.LISTA, "Sin movimientos", "Aquí queda registrado quién hizo qué y cuándo.")
            } else {
                Tarjeta {
                    visibles.forEachIndexed { i, r ->
                        if (i > 0) HorizontalDivider(color = AppColors.Border)
                        FilaBitacora(r)
                    }
                }
            }
        }
    }
}

fun bitacoraCsv(lista: List<RegistroBitacora>): String {
    fun campo(t: String?) = (t ?: "").let { if (it.any { c -> c == ',' || c == '"' || c == '\n' }) "\"" + it.replace("\"", "\"\"") + "\"" else it }
    val filas = lista.map { r ->
        listOf(fechaHoraCorta(r.fecha), r.usuario, r.operacion, r.entidad, r.entidadId, r.detalle, r.antes, r.despues, r.resultado).joinToString(",") { campo(it) }
    }
    return (listOf("Fecha,Usuario,Operación,Entidad,Id,Detalle,Antes,Después,Resultado") + filas).joinToString("\r\n")
}


// =================================================================================================
//  Domicilios (punto 13): el delegado autoriza o rechaza los cambios de domicilio
// =================================================================================================

@Composable
fun SeccionDomicilios(session: LoginResponse, recarga: Int, ancha: Boolean, onSessionExpired: () -> Unit, onCambio: () -> Unit) {
    var local by remember { mutableStateOf(0) }
    var soloPendientes by remember { mutableStateOf(true) }
    var aviso by remember { mutableStateOf<AvisoPantalla?>(null) }
    var porResolver by remember { mutableStateOf<Pair<CambioDomicilio, Boolean>?>(null) }
    val scope = rememberCoroutineScope()
    val carga = cargarDatos(session, recarga * 1000 + local, onSessionExpired) { listarCambiosDomicilio(it) }

    Text(
        "Los ciudadanos no pueden cambiar su domicilio ni su colonia por su cuenta: lo solicitan y aquí lo autorizas. " +
            "Hasta que lo apruebes, su domicilio no cambia.",
        color = AppColors.TextMuted
    )
    Spacer(Modifier.height(12.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Chip("Pendientes", soloPendientes) { soloPendientes = true }
        Chip("Historial", !soloPendientes) { soloPendientes = false }
    }
    Spacer(Modifier.height(12.dp))
    aviso?.let { AvisoAccion(it.texto, it.color) { aviso = null }; Spacer(Modifier.height(12.dp)) }

    when (carga) {
        Carga.Cargando -> EstadoCargando("Buscando solicitudes de cambio...")
        is Carga.Fallo -> EstadoError(carga.mensaje) { local++ }
        is Carga.Lista -> {
            val lista = carga.datos.filter { (it.estado == "PENDIENTE") == soloPendientes }
            if (lista.isEmpty()) {
                EstadoVacio(Icono.UBICACION, if (soloPendientes) "Nada por autorizar" else "Sin historial", "Aquí aparecen las solicitudes de cambio de domicilio de los ciudadanos.")
            } else {
                Cuadricula(lista, if (ancha) 2 else 1) { c, mod ->
                    Tarjeta(mod, borde = if (c.estado == "PENDIENTE") AppColors.AccentLight else AppColors.Border) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(c.nombre.ifBlank { c.username }, fontWeight = FontWeight.Bold)
                                Text("@${c.username} · ${fechaHoraCorta(c.creadoEn)}", color = AppColors.TextMuted, style = MaterialTheme.typography.bodySmall)
                            }
                            StatusChip(
                                when (c.estado) { "APROBADO" -> "Autorizado"; "RECHAZADO" -> "Rechazado"; else -> "Pendiente" },
                                when (c.estado) { "APROBADO" -> AppColors.Green; "RECHAZADO" -> AppColors.Red; else -> AppColors.Yellow }
                            )
                        }
                        Spacer(Modifier.height(10.dp))
                        InfoRow(Icono.UBICACION, "Actual: ${c.calleActual}, ${c.coloniaActual}")
                        InfoRow(Icono.MAPA, "Nuevo: ${c.calleNueva}, ${c.coloniaNueva}", color = AppColors.Accent, fuerte = true)
                        InfoRow(Icono.NOTA, "Motivo: ${c.motivo}")
                        if (c.estado != "PENDIENTE") {
                            InfoRow(Icono.CHECK, "Resuelto por ${c.resueltoPor ?: "—"} el ${c.resueltoEn?.let { fechaHoraCorta(it) } ?: "—"}${c.comentario?.let { " · $it" } ?: ""}")
                        } else {
                            Spacer(Modifier.height(10.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                BotonColor("Autorizar", AppColors.Green, { porResolver = c to true }, Modifier.weight(1f), icono = Icono.CHECK)
                                BotonSecundario("Rechazar", { porResolver = c to false }, Modifier.weight(1f), color = AppColors.Red)
                            }
                        }
                    }
                }
            }
        }
    }

    porResolver?.let { (c, aprobar) ->
        var comentario by remember(c.id, aprobar) { mutableStateOf("") }
        DialogoConfirmacion(
            titulo = if (aprobar) "¿Autorizar el cambio de domicilio?" else "¿Rechazar el cambio de domicilio?",
            texto = if (aprobar) "El domicilio de ${c.username} pasará de «${c.calleActual}» a «${c.calleNueva}». Sus próximas pipas irán ahí."
            else "${c.username} conservará su domicilio actual («${c.calleActual}»). Se le avisará.",
            confirmar = if (aprobar) "Sí, autorizar" else "Sí, rechazar",
            peligroso = !aprobar,
            onCerrar = { porResolver = null },
            onConfirmar = {
                porResolver = null
                scope.launch {
                    when (val r = resolverCambioDomicilio(session.token, c.id, aprobar, comentario.ifBlank { null })) {
                        is ApiResult.Ok -> aviso = AvisoPantalla(if (aprobar) "Domicilio de ${c.username} actualizado" else "Cambio rechazado; el domicilio no cambió", AppColors.Green)
                        ApiResult.SesionVencida -> onSessionExpired()
                        else -> aviso = AvisoPantalla(r.mensajeDeError() ?: "No se pudo guardar", AppColors.Red)
                    }
                    local++
                    onCambio()
                }
            }
        ) {
            OutlinedTextField(
                value = comentario, onValueChange = { comentario = it.take(200) }, singleLine = true,
                label = { Text("Comentario (opcional)") }, shape = RoundedCornerShape(14.dp),
                colors = authFieldColors(), modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

// ---------------------------------------------------------------------------------------------------
//  PUNTO 14 — REPARTIDORES: fichas, disponibilidad, zonas, carga y bitácora de asignaciones
// ---------------------------------------------------------------------------------------------------

@Composable
fun SeccionRepartidores(session: LoginResponse, recarga: Int, ancha: Boolean, onSessionExpired: () -> Unit, onCambio: () -> Unit) {
    var local by remember { mutableStateOf(0) }
    var verHistorial by remember { mutableStateOf(false) }
    var aviso by remember { mutableStateOf<AvisoPantalla?>(null) }
    var editando by remember { mutableStateOf<ResumenRepartidor?>(null) }
    val scope = rememberCoroutineScope()
    val carga = cargarDatos(session, recarga * 1000 + local, onSessionExpired) { listarRepartidores(it) }

    Text(
        "Las solicitudes nuevas se asignan solas: al repartidor disponible que atiende esa calle, con menos carga ese día " +
            "y sin otra entrega a la misma hora. Si no hay nadie, te llega un aviso para asignarla a mano.",
        color = AppColors.TextMuted
    )
    Spacer(Modifier.height(12.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Chip("Repartidores", !verHistorial) { verHistorial = false }
        Chip("Historial de asignaciones", verHistorial) { verHistorial = true }
    }
    Spacer(Modifier.height(12.dp))
    aviso?.let { AvisoAccion(it.texto, it.color) { aviso = null }; Spacer(Modifier.height(12.dp)) }

    if (verHistorial) {
        HistorialAsignaciones(session, recarga * 1000 + local, onSessionExpired)
        return
    }

    when (carga) {
        Carga.Cargando -> EstadoCargando("Buscando repartidores...")
        is Carga.Fallo -> EstadoError(carga.mensaje) { local++ }
        is Carga.Lista -> if (carga.datos.isEmpty()) {
            EstadoVacio(Icono.CAMION, "Sin repartidores", "Da de alta cuentas con rol Repartidor en «Usuarios».")
        } else {
            Cuadricula(carga.datos, if (ancha) 2 else 1) { r, mod ->
                val p = r.perfil
                val color = when (p.disponibilidad) {
                    Disponibilidad.DISPONIBLE -> AppColors.Green
                    Disponibilidad.OCUPADO -> AppColors.Yellow
                    else -> AppColors.Red
                }
                Tarjeta(mod) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(r.nombre.ifBlank { p.username }, fontWeight = FontWeight.Bold)
                            Text(
                                "@${p.username}" + (if (p.numeroEmpleado.isNotBlank()) " · Empleado ${p.numeroEmpleado}" else ""),
                                color = AppColors.TextMuted, style = MaterialTheme.typography.bodySmall
                            )
                        }
                        StatusChip(etiquetaDisponibilidad(p.disponibilidad), color)
                    }
                    Spacer(Modifier.height(10.dp))
                    if (r.telefono.isNotBlank()) InfoRow(Icono.PERFIL, "Tel. ${r.telefono}")
                    InfoRow(Icono.MAPA, "Zona: " + (p.zonas.joinToString(", ").ifBlank { "toda la colonia" }))
                    InfoRow(Icono.CAMION, "Hoy: ${r.hoy} de ${p.capacidadDiaria} · Pendientes: ${r.pendientes}", fuerte = true)
                    InfoRow(Icono.CHECK, "Completadas: ${r.completadas} · No realizadas: ${r.noRealizadas}")
                    p.ubicacionEn?.let { InfoRow(Icono.UBICACION, "Última ubicación: ${fechaHoraCorta(it)}") }
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        BotonSecundario("Editar ficha", { editando = r }, Modifier.weight(1f), icono = Icono.NOTA)
                        val lat = p.lat
                        val lon = p.lon
                        if (lat != null && lon != null) {
                            BotonSecundario("Ver en mapa", { Plataforma.abrirMapa("$lat,$lon") }, Modifier.weight(1f), icono = Icono.MAPA)
                        }
                    }
                }
            }
        }
    }

    editando?.let { r ->
        val calles = rememberCalles()
        var numero by remember(r) { mutableStateOf(r.perfil.numeroEmpleado) }
        var disponibilidad by remember(r) { mutableStateOf(r.perfil.disponibilidad) }
        var capacidad by remember(r) { mutableStateOf(r.perfil.capacidadDiaria.toString()) }
        var zonas by remember(r) { mutableStateOf(r.perfil.zonas.toSet()) }
        var error by remember(r) { mutableStateOf<String?>(null) }
        DialogoConfirmacion(
            titulo = "Ficha de ${r.nombre.ifBlank { r.perfil.username }}",
            texto = "Sin calles marcadas atiende toda la colonia.",
            confirmar = "Guardar",
            onCerrar = { editando = null },
            onConfirmar = {
                val cap = capacidad.trim().toIntOrNull()
                if (cap == null || cap !in 1..50) error = "La capacidad diaria va de 1 a 50 entregas"
                else {
                    editando = null
                    scope.launch {
                        val cambio = CambioRepartidor(numero.trim(), disponibilidad, zonas.toList(), cap)
                        when (val res = actualizarRepartidor(session.token, r.perfil.username, cambio)) {
                            is ApiResult.Ok -> aviso = AvisoPantalla("Ficha de ${r.perfil.username} guardada", AppColors.Green)
                            ApiResult.SesionVencida -> onSessionExpired()
                            else -> aviso = AvisoPantalla(res.mensajeDeError() ?: "No se pudo guardar", AppColors.Red)
                        }
                        local++
                        onCambio()
                    }
                }
            }
        ) {
            OutlinedTextField(
                value = numero, onValueChange = { numero = it.take(20) }, singleLine = true,
                label = { Text("Número de empleado") }, shape = RoundedCornerShape(14.dp),
                colors = authFieldColors(), modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = capacidad, onValueChange = { capacidad = it.filter(Char::isDigit).take(2); error = null }, singleLine = true,
                label = { Text("Entregas por día (capacidad)") }, shape = RoundedCornerShape(14.dp),
                colors = authFieldColors(), modifier = Modifier.fillMaxWidth()
            )
            Text("Disponibilidad", fontWeight = FontWeight.SemiBold)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(Disponibilidad.DISPONIBLE, Disponibilidad.OCUPADO, Disponibilidad.FUERA_DE_SERVICIO, Disponibilidad.INACTIVO).forEach { d ->
                    Chip(etiquetaDisponibilidad(d), disponibilidad == d) { disponibilidad = d }
                }
            }
            Text("Calles que atiende (${zonas.size})", fontWeight = FontWeight.SemiBold)
            Column(Modifier.heightIn(max = 220.dp).verticalScroll(rememberScrollState())) {
                calles.forEach { c ->
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                            .clickable { zonas = if (c in zonas) zonas - c else zonas + c },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(checked = c in zonas, onCheckedChange = { zonas = if (it) zonas + c else zonas - c },
                            colors = CheckboxDefaults.colors(checkedColor = AppColors.Accent))
                        Text(c, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
            error?.let { Text(it, color = AppColors.Red, style = MaterialTheme.typography.bodySmall) }
        }
    }
}

@Composable
private fun HistorialAsignaciones(session: LoginResponse, recarga: Int, onSessionExpired: () -> Unit) {
    var local by remember { mutableStateOf(0) }
    when (val carga = cargarDatos(session, recarga * 1000 + local, onSessionExpired) { historialAsignaciones(it) }) {
        Carga.Cargando -> EstadoCargando("Cargando historial...")
        is Carga.Fallo -> EstadoError(carga.mensaje) { local++ }
        is Carga.Lista -> if (carga.datos.isEmpty()) {
            EstadoVacio(Icono.LISTA, "Sin asignaciones", "Aquí quedan las asignaciones automáticas, manuales y los conflictos de sincronización.")
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                carga.datos.take(200).forEach { b ->
                    val conflicto = b.resultado != "OK"
                    Tarjeta(borde = if (conflicto) AppColors.Red else AppColors.Border) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(fechaHoraCorta(b.fecha), color = AppColors.TextMuted, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                            StatusChip(if (conflicto) "Conflicto" else b.usuario, if (conflicto) AppColors.Red else AppColors.Blue)
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(b.detalle, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
    }
}
