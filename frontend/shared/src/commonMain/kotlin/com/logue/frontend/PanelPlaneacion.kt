package com.logue.frontend

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/*
 * PLANEACIÓN DE PIPAS (panel web del delegado). SRS: RF-017 cálculo de litros, RF-019 planeación en
 * tres pipas, RF-020 reasignar a otra pipa, RNF-M-002 parámetros sin tocar el código.
 * Backend: GET /planeacion, POST /planeacion/recalcular, PATCH /solicitudes/{id}/pipa, GET y PUT /parametros.
 */

@Composable
fun SeccionPlaneacion(session: LoginResponse, recarga: Int, ancha: Boolean, onSessionExpired: () -> Unit, onCambio: () -> Unit) {
    var local by remember { mutableStateOf(0) }
    var aviso by remember { mutableStateOf<AvisoPantalla?>(null) }
    var trabajando by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val carga = cargarDatos(session, recarga * 1000 + local, onSessionExpired) { obtenerPlaneacion(it) }

    fun <T> hacer(textoOk: (T) -> String, llamada: suspend () -> ApiResult<T>) {
        trabajando = true
        scope.launch {
            when (val r = llamada()) {
                is ApiResult.Ok -> aviso = AvisoPantalla(textoOk(r.valor), AppColors.Green)
                ApiResult.SesionVencida -> onSessionExpired()
                else -> aviso = AvisoPantalla(r.mensajeDeError() ?: "No se pudo completar", AppColors.Red)
            }
            trabajando = false
            local++
            onCambio()
        }
    }

    aviso?.let { AvisoAccion(it.texto, it.color) { aviso = null }; Spacer(Modifier.height(12.dp)) }

    when (carga) {
        Carga.Cargando -> EstadoCargando("Armando la planeación de la semana...")
        is Carga.Fallo -> EstadoError(carga.mensaje) { local++ }
        is Carga.Lista -> {
            val plan = carga.datos
            val p = plan.parametros
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                // Resumen y botón de recalcular
                Tarjeta {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Semana del ${formatDia(plan.desde)} al ${formatDia(plan.hasta)}", fontWeight = FontWeight.Bold)
                            Text(
                                "${plan.totalCitas} citas · ${formatLitros(plan.totalLitros)} L en ${p.pipas.size} pipas. " +
                                    "Cada cita nueva va sola a la pipa con menos litros ese día; con los mismos datos el reparto siempre es igual.",
                                color = AppColors.TextMuted, style = MaterialTheme.typography.bodySmall
                            )
                        }
                        Spacer(Modifier.width(10.dp))
                        BotonColor(if (trabajando) "Planeando..." else "Volver a planear", AppColors.Accent, {
                            hacer<ResultadoRecalculo>({ "Planeación lista: ${it.total} citas repartidas, ${it.cambiadas} cambiaron de pipa" }) { recalcularPlaneacion(session.token, plan.desde) }
                        }, icono = Icono.ACTUALIZAR, enabled = !trabajando)
                    }
                }

                // Días de la semana con sus pipas
                val conCitas = plan.dias.filter { d -> d.pipas.any { it.citas.isNotEmpty() } || d.sinPipa.isNotEmpty() }
                if (conCitas.isEmpty()) {
                    EstadoVacio(Icono.CALENDARIO, "Sin citas esta semana", "Cuando los ciudadanos pidan pipas, aquí verás cómo se reparten entre las pipas.")
                }
                conCitas.forEach { d ->
                    TituloSeccion("${nombreDiaSemana(d.dia)} ${formatDia(d.dia)}", "${d.pipas.sumOf { it.viajes }} citas · ${formatLitros(d.pipas.sumOf { it.litros })} L")
                    val columnas = if (ancha) d.pipas.size.coerceAtMost(3) else 1
                    d.pipas.chunked(columnas.coerceAtLeast(1)).forEach { fila ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            fila.forEach { pipa ->
                                TarjetaPipa(pipa, p.pipas, Modifier.weight(1f), !trabajando) { cita, nueva ->
                                    hacer<Solicitud>({ "Cita ${cita.folio ?: ""} pasada a la pipa $nueva" }) { cambiarPipa(session.token, cita.id, nueva) }
                                }
                            }
                            repeat(columnas - fila.size) { Spacer(Modifier.weight(1f)) }
                        }
                        Spacer(Modifier.height(12.dp))
                    }
                    if (d.sinPipa.isNotEmpty()) {
                        AvisoAccion("${d.sinPipa.size} cita(s) sin pipa: pulsa «Volver a planear».", AppColors.Yellow) {}
                    }
                }

                CalculadoraLitros(p)
                ParametrosForm(p, !trabajando) { nuevos ->
                    hacer<Parametros>({ "Parámetros guardados" }) { guardarParametros(session.token, nuevos) }
                }
            }
        }
    }
}

@Composable
private fun TarjetaPipa(pipa: PipaDelDia, todas: List<Pipa>, modifier: Modifier, enabled: Boolean, onMover: (CitaPlaneada, Int) -> Unit) {
    val avance = if (pipa.capacidadDia > 0) (pipa.litros.toFloat() / pipa.capacidadDia).coerceIn(0f, 1f) else 0f
    Tarjeta(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(AppColors.AccentSoft), contentAlignment = Alignment.Center) {
                Text("${pipa.numero}", color = AppColors.Accent, fontWeight = FontWeight.ExtraBold)
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(pipa.nombre, fontWeight = FontWeight.Bold)
                Text("${formatLitros(pipa.litros)} de ${formatLitros(pipa.capacidadDia)} L · ${pipa.viajes} viajes", color = AppColors.TextMuted, style = MaterialTheme.typography.bodySmall)
            }
        }
        Spacer(Modifier.height(8.dp))
        LinearProgressIndicator(
            progress = { avance },
            modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(50)),
            color = if (avance >= 1f) AppColors.Red else AppColors.Accent,
            trackColor = AppColors.SurfaceAlt
        )
        Spacer(Modifier.height(8.dp))
        if (pipa.citas.isEmpty()) {
            Text("Sin citas", color = AppColors.TextMuted, style = MaterialTheme.typography.bodySmall)
        }
        pipa.citas.forEach { c ->
            Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                Text("${c.hora} h · ${formatLitros(c.litros)} L · ${c.folio ?: "sin folio"}", fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium)
                Text("${c.ciudadano} · ${c.domicilio}" + (c.repartidor?.let { " · $it" } ?: ""), color = AppColors.TextMuted, style = MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    todas.filter { it.numero != pipa.numero }.forEach { otra ->
                        TextButton(onClick = { onMover(c, otra.numero) }, enabled = enabled, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)) {
                            Text("→ ${otra.nombre}", color = AppColors.Accent, style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }
        }
    }
}

/** RF-017: el delegado calcula los litros semanales de una familia. */
@Composable
private fun CalculadoraLitros(p: Parametros) {
    var integrantes by remember { mutableStateOf("4") }
    val n = integrantes.toIntOrNull()
    Tarjeta {
        Text("Cálculo de litros por familia", fontWeight = FontWeight.Bold)
        Text("Litros a la semana = personas × ${formatLitros(p.litrosPorPersonaSemana)} L por persona.", color = AppColors.TextMuted, style = MaterialTheme.typography.bodySmall)
        Spacer(Modifier.height(8.dp))
        AquaGoTextField(integrantes, { integrantes = it.filter(Char::isDigit).take(2) }, "Personas en la casa", keyboardType = KeyboardType.Number)
        if (n != null && n in 1..30) {
            InfoRow(Icono.GOTA, "Esta familia necesita ${formatLitros(litrosSemanales(n, p))} L a la semana", color = AppColors.Accent, fuerte = true)
        }
    }
}

/** RNF-M-002: los parámetros se cambian aquí, sin tocar el código. */
@Composable
private fun ParametrosForm(p: Parametros, enabled: Boolean, onGuardar: (Parametros) -> Unit) {
    var litros by remember(p) { mutableStateOf(p.litrosPorPersonaSemana.toString()) }
    var viajes by remember(p) { mutableStateOf(p.viajesPorDia.toString()) }
    val capacidades = remember(p) { mutableStateListOf(*p.pipas.map { it.capacidadLitros.toString() }.toTypedArray()) }
    var error by remember(p) { mutableStateOf<String?>(null) }
    Tarjeta {
        Text("Parámetros del cálculo y de las pipas", fontWeight = FontWeight.Bold)
        Text("Se guardan en el servidor y se usan desde la siguiente cita.", color = AppColors.TextMuted, style = MaterialTheme.typography.bodySmall)
        Spacer(Modifier.height(8.dp))
        AquaGoTextField(litros, { litros = it.filter(Char::isDigit).take(4); error = null }, "Litros por persona a la semana", keyboardType = KeyboardType.Number)
        AquaGoTextField(viajes, { viajes = it.filter(Char::isDigit).take(2); error = null }, "Viajes por pipa al día", keyboardType = KeyboardType.Number)
        p.pipas.forEachIndexed { i, pipa ->
            AquaGoTextField(capacidades[i], { capacidades[i] = it.filter(Char::isDigit).take(5); error = null }, "Capacidad de ${pipa.nombre} (litros)", keyboardType = KeyboardType.Number)
        }
        FormError(error)
        Spacer(Modifier.height(6.dp))
        BotonColor("Guardar parámetros", AppColors.Accent, {
            val l = litros.toIntOrNull()
            val v = viajes.toIntOrNull()
            val caps = capacidades.map { it.toIntOrNull() }
            error = when {
                l == null || l !in 1..5_000 -> "Los litros por persona deben estar entre 1 y 5,000"
                v == null || v !in 1..20 -> "Los viajes por día deben estar entre 1 y 20"
                caps.any { it == null || it !in 1_000..50_000 } -> "La capacidad de cada pipa debe estar entre 1,000 y 50,000 litros"
                else -> null
            }
            if (error == null) {
                onGuardar(p.copy(litrosPorPersonaSemana = l!!, viajesPorDia = v!!, pipas = p.pipas.mapIndexed { i, pipa -> pipa.copy(capacidadLitros = caps[i]!!) }))
            }
        }, Modifier.fillMaxWidth(), icono = Icono.CHECK, enabled = enabled)
    }
}
