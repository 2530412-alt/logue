package com.logue.frontend

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlin.math.cos
import kotlin.math.min

/*
 * PUNTO 17 — MAPA DE LA ENTREGA DENTRO DE LA APP (también sin datos móviles).
 *
 * Google Maps no permite descargar sus mapas desde otra app, así que el mapa de AquaGo se dibuja con el
 * trazo real de las calles de Las Camelinas (OpenStreetMap, GET /calles/mapa). Ese trazo se guarda en el
 * teléfono la primera vez (Offline.callesDelMapa), y la casa del ciudadano viene con la ruta: así el
 * repartidor ve dónde entregar aunque no tenga señal. Su propia posición sale del GPS, que no usa datos.
 * Para la ruta paso a paso se abre Google Maps (si el repartidor descargó la zona en Google Maps, también
 * le funciona sin datos).
 */

/** Pantalla de una entrega: mapa, dirección, referencias y botones para llegar. */
@Composable
fun MapaEntregaScreen(e: Solicitud, onBack: () -> Unit) {
    var calles by remember { mutableStateOf<List<CalleMapa>?>(null) }
    var yo by remember { mutableStateOf<Pair<Double, Double>?>(null) }
    var buscandoGps by remember { mutableStateOf(false) }
    var mensajeGps by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { calles = Offline.callesDelMapa() }

    val nombresOficiales = calles.orEmpty().filter { it.oficial }.map { it.nombre }
    val calleDestino = remember(calles, e.domicilio) { separarDomicilio(e.domicilio, nombresOficiales).first }
    val hayCasa = e.lat != null && e.lon != null

    Column(Modifier.fillMaxSize()) {
        TopBarSecundaria("Ubicación de la entrega", e.nombreCiudadano ?: e.username, onBack)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            when (val lista = calles) {
                null -> EstadoCargando("Abriendo el mapa...")
                else -> if (lista.isEmpty()) {
                    Tarjeta {
                        Text("El mapa no está disponible sin conexión", fontWeight = FontWeight.Bold)
                        Text(
                            "Abre esta pantalla una vez con internet para guardar el mapa de la colonia en tu teléfono.",
                            color = AppColors.TextMuted, style = MaterialTheme.typography.bodySmall
                        )
                    }
                } else {
                    MapaDeCalles(lista, calleDestino, e.lat, e.lon, yo, Modifier.fillMaxWidth().height(320.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        Leyenda(AppColors.Red, if (hayCasa) "Casa" else "Calle de la entrega")
                        if (yo != null) Leyenda(AppColors.Accent, "Tú")
                    }
                }
            }

            Tarjeta {
                InfoRow(Icono.UBICACION, listOf(e.domicilio, e.colonia).filter { it.isNotBlank() }.joinToString(", "), fuerte = true)
                InfoRow(Icono.MAPA, "Zona: ${calleDestino ?: "calle fuera de la lista"} · ${e.colonia.ifBlank { COLONIA_AUTORIZADA }}")
                e.referencia?.takeIf { it.isNotBlank() }?.let { InfoRow(Icono.NOTA, "Referencia: $it") }
                e.nombreCiudadano?.let { InfoRow(Icono.PERSONA, it) }
                e.telefonoCiudadano?.let { InfoRow(Icono.PERFIL, "Tel. $it") }
                InfoRow(
                    Icono.ALERTA,
                    if (hayCasa) "Ubicación exacta guardada por el ciudadano (${formatoCoord(e.lat!!)}, ${formatoCoord(e.lon!!)})"
                    else "El ciudadano no ha guardado la ubicación de su casa: se marca su calle",
                    color = AppColors.TextMuted
                )
            }

            val gps = Plataforma.obtenerUbicacion
            if (gps != null) {
                BotonSecundario(if (buscandoGps) "Buscando GPS..." else "Mostrar dónde estoy", {
                    buscandoGps = true
                    mensajeGps = null
                    gps { punto ->
                        buscandoGps = false
                        yo = punto
                        if (punto == null) mensajeGps = "No se pudo leer el GPS. Revisa que la ubicación esté encendida."
                    }
                }, Modifier.fillMaxWidth(), icono = Icono.UBICACION, enabled = !buscandoGps)
                mensajeGps?.let { Text(it, color = AppColors.Red, style = MaterialTheme.typography.bodySmall) }
            }
            BotonColor("Cómo llegar (Google Maps)", AppColors.Accent, { abrirRuta(e) }, Modifier.fillMaxWidth(), icono = Icono.MAPA)
            Text(
                if (Plataforma.hayConexion()) "Google Maps te traza la ruta desde donde estás."
                else "Sin datos: la ruta de Google Maps solo funciona si descargaste la zona en Google Maps. El mapa de arriba sí funciona sin datos.",
                color = AppColors.TextMuted, style = MaterialTheme.typography.bodySmall
            )
        }
    }
}

/** Abre Google Maps: con la ubicación exacta si existe; si no, con la dirección completa (nunca con datos inventados). */
fun abrirRuta(e: Solicitud) {
    val lat = e.lat
    val lon = e.lon
    if (lat != null && lon != null) {
        Plataforma.abrirMapa("$lat,$lon")
    } else {
        Plataforma.abrirMapa(listOf(e.domicilio, e.colonia.ifBlank { COLONIA_AUTORIZADA }, "Santiago Tulantepec, Hidalgo").filter { it.isNotBlank() }.joinToString(", "))
    }
}

private fun formatoCoord(v: Double): String {
    val n = (v * 100_000).toLong()
    val signo = if (n < 0) "-" else ""
    val a = kotlin.math.abs(n)
    return "$signo${a / 100_000}.${(a % 100_000).toString().padStart(5, '0')}"
}

@Composable
private fun Leyenda(color: Color, texto: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(12.dp).clip(RoundedCornerShape(6.dp)).background(color))
        Spacer(Modifier.width(6.dp))
        Text(texto, style = MaterialTheme.typography.bodySmall, color = AppColors.TextMuted)
    }
}

/** Calles de la colonia, la calle (o casa) de la entrega en rojo y la posición del repartidor en azul. */
@Composable
fun MapaDeCalles(
    calles: List<CalleMapa>,
    calleDestino: String?,
    latCasa: Double?,
    lonCasa: Double?,
    yo: Pair<Double, Double>?,
    modifier: Modifier = Modifier
) {
    val puntos = calles.flatMap { it.trazos.flatten() }.filter { it.size >= 2 }
    if (puntos.isEmpty()) return
    // El encuadre incluye la casa y al repartidor si están cerca (menos de ~2 km de la colonia)
    val extra = listOfNotNull(
        if (latCasa != null && lonCasa != null) listOf(latCasa, lonCasa) else null,
        yo?.let { listOf(it.first, it.second) }
    ).filter { p -> puntos.any { kotlin.math.abs(it[0] - p[0]) < 0.02 && kotlin.math.abs(it[1] - p[1]) < 0.02 } }
    val todos = puntos + extra
    val minLat = todos.minOf { it[0] }
    val maxLat = todos.maxOf { it[0] }
    val minLon = todos.minOf { it[1] }
    val maxLon = todos.maxOf { it[1] }
    val factorLon = cos(((minLat + maxLat) / 2.0) * kotlin.math.PI / 180.0)
    val anchoGeo = ((maxLon - minLon) * factorLon).coerceAtLeast(1e-6)
    val altoGeo = (maxLat - minLat).coerceAtLeast(1e-6)
    val claveDestino = calleDestino?.let { normalizarCalle(it) }
    val rojo = AppColors.Red
    val azul = AppColors.Accent
    val calleColor = AppColors.BorderStrong
    val fondo = AppColors.SurfaceAlt

    Box(modifier.clip(RoundedCornerShape(16.dp)).background(fondo).border(1.dp, AppColors.Border, RoundedCornerShape(16.dp))) {
        Canvas(Modifier.fillMaxSize()) {
            val margen = 20f
            val escala = min((size.width - 2 * margen) / anchoGeo, (size.height - 2 * margen) / altoGeo)
            val dx = (size.width - anchoGeo * escala) / 2.0
            val dy = (size.height - altoGeo * escala) / 2.0
            fun p(lat: Double, lon: Double) = Offset((dx + (lon - minLon) * factorLon * escala).toFloat(), (dy + (maxLat - lat) * escala).toFloat())
            val grosor = 4.dp.toPx()
            val destino = calles.filter { claveDestino != null && normalizarCalle(it.nombre) == claveDestino }
            calles.forEach { c ->
                c.trazos.forEach { t ->
                    t.zipWithNext().forEach { (a, b) ->
                        if (a.size >= 2 && b.size >= 2) drawLine(calleColor, p(a[0], a[1]), p(b[0], b[1]), grosor, StrokeCap.Round)
                    }
                }
            }
            if (latCasa == null || lonCasa == null) {
                destino.forEach { c ->
                    c.trazos.forEach { t ->
                        t.zipWithNext().forEach { (a, b) ->
                            if (a.size >= 2 && b.size >= 2) drawLine(rojo, p(a[0], a[1]), p(b[0], b[1]), grosor * 1.8f, StrokeCap.Round)
                        }
                    }
                }
            } else {
                // Pin de la casa
                val c = p(latCasa, lonCasa)
                val r = 10.dp.toPx()
                val pin = Path().apply {
                    moveTo(c.x, c.y)
                    lineTo(c.x - r * 0.7f, c.y - r * 1.3f)
                    lineTo(c.x + r * 0.7f, c.y - r * 1.3f)
                    close()
                }
                drawPath(pin, rojo)
                drawCircle(rojo, r, Offset(c.x, c.y - r * 1.6f))
                drawCircle(Color.White, r * 0.4f, Offset(c.x, c.y - r * 1.6f))
            }
            yo?.let { (lat, lon) ->
                val c = p(lat, lon)
                drawCircle(azul.copy(alpha = 0.25f), 16.dp.toPx(), c)
                drawCircle(Color.White, 8.dp.toPx(), c)
                drawCircle(azul, 6.dp.toPx(), c)
            }
        }
        Text(
            "© OpenStreetMap",
            style = MaterialTheme.typography.labelSmall,
            color = AppColors.TextMuted,
            modifier = Modifier.align(Alignment.BottomEnd).padding(6.dp)
        )
    }
}
