package com.logue.frontend

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/**
 * Pagos prediales registrados. El ciudadano ve su historial (PRE-10) y el delegado ve los comprobantes
 * de todos (PRE-11); en los dos casos se puede abrir la foto del recibo. El servidor entrega a cada
 * quien solo lo que le corresponde (`GET /pagos-prediales` y `/pagos-prediales/{id}/foto`).
 */
@Composable
fun PagosPredialesScreen(
    session: LoginResponse,
    onBack: () -> Unit,
    onSessionExpired: () -> Unit = onBack,
    /** Solo ciudadano: abre «Registrar pago». Así registrar y consultar pagos quedan en una sola opción del menú. */
    onRegistrar: (() -> Unit)? = null
) {
    val esDelegado = session.role == Roles.ADMIN
    var recarga by remember { mutableStateOf(0) }
    var abierto by remember { mutableStateOf<PagoPredialResponse?>(null) }
    var soloPorRevisar by remember { mutableStateOf(esDelegado) }
    var porAprobar by remember { mutableStateOf<PagoPredialResponse?>(null) }
    var porRechazar by remember { mutableStateOf<PagoPredialResponse?>(null) }
    var aviso by remember { mutableStateOf<AvisoPantalla?>(null) }
    val scope = rememberCoroutineScope()
    val carga = cargarDatos(session, recarga, onSessionExpired) { listarPagosPrediales(it) }
    // Ciudadano: su situación. Delegado: la de todos (quién debe y cuántos años)
    val estado = if (esDelegado) null else cargarDatos(session, recarga, onSessionExpired) { obtenerEstadoPredial(it) }
    val adeudos = if (esDelegado) cargarDatos(session, recarga, onSessionExpired) { obtenerAdeudos(it) } else null

    fun revisar(p: PagoPredialResponse, revision: RevisionPago) {
        scope.launch {
            when (val r = revisarPago(session.token, p.id, revision)) {
                is ApiResult.Ok -> aviso = AvisoPantalla(
                    if (r.valor.estado == EstadoPago.APROBADO) "Comprobante de ${p.username} aprobado (predial ${r.valor.anioPagado})" else "Comprobante de ${p.username} rechazado",
                    AppColors.Green
                )
                ApiResult.SesionVencida -> onSessionExpired()
                else -> aviso = AvisoPantalla(r.mensajeDeError() ?: "No se pudo guardar", AppColors.Red)
            }
            recarga++
        }
    }

    val pago = abierto
    if (pago != null) {
        FotoDePagoScreen(session, pago, onClose = { abierto = null }, onSessionExpired = onSessionExpired)
        return
    }
    PlatformBackHandler(onBack)

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        AuthHeader(
            title = if (esDelegado) "Comprobantes de pago" else "Mis pagos prediales",
            subtitle = if (esDelegado) "Los recibos legibles se validan solos; aquí quedan los que necesitan tu revisión"
            else "Los pagos que has registrado, del más reciente al más antiguo",
            onBack = onBack
        )
        aviso?.let { AvisoAccion(it.texto, it.color) { aviso = null } }
        if (!esDelegado && onRegistrar != null) PrimaryButton("Registrar pago predial", onClick = onRegistrar)

        (estado as? Carga.Lista)?.datos?.let { e ->
            Tarjeta(borde = if (e.alCorriente) AppColors.Green else AppColors.Yellow) {
                Text(textoPredial(e), fontWeight = FontWeight.Bold, color = if (e.alCorriente) AppColors.Green else AppColors.TextPrimary)
                if (!e.alCorriente) {
                    Text(
                        "El predial se paga cada año. Sube el recibo de ${e.anioActual} para quedar al corriente.",
                        color = AppColors.TextMuted, style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        }

        (adeudos as? Carga.Lista)?.datos?.let { lista ->
            Tarjeta {
                Text("Situación del predial por ciudadano", fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(6.dp))
                val alCorriente = lista.count { it.alCorriente }
                Text("$alCorriente de ${lista.size} al corriente", color = AppColors.TextMuted, style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.height(8.dp))
                lista.forEach { e ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(e.nombre.ifBlank { e.username }, fontWeight = FontWeight.SemiBold)
                            Text(listOf("@${e.username}", e.calle).filter { it.isNotBlank() }.joinToString(" · "), color = AppColors.TextMuted, style = MaterialTheme.typography.bodySmall)
                        }
                        StatusChip(
                            when {
                                e.alCorriente -> "Al corriente"
                                e.aniosAdeudo == null -> if (e.enRevision > 0) "En revisión" else "Sin pago"
                                else -> "Debe ${e.aniosAdeudo} año(s)"
                            },
                            when {
                                e.alCorriente -> AppColors.Green
                                e.aniosAdeudo == null && e.enRevision > 0 -> AppColors.Yellow
                                else -> AppColors.Red
                            }
                        )
                    }
                }
            }
        }

        if (esDelegado) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Opcion("Por revisar", soloPorRevisar) { soloPorRevisar = true }
                Opcion("Todos", !soloPorRevisar) { soloPorRevisar = false }
            }
        }

        when (carga) {
            Carga.Cargando -> Text("Cargando...", color = AppColors.TextMuted)
            is Carga.Fallo -> AppCard {
                Text(carga.mensaje, color = AppColors.Red)
                Spacer(Modifier.height(10.dp))
                OutlinedButton(onClick = { recarga++ }) { Text("Reintentar", color = AppColors.Accent) }
            }
            is Carga.Lista -> {
                val visibles = carga.datos.filter { !soloPorRevisar || it.estado == EstadoPago.EN_REVISION }
                if (visibles.isEmpty()) {
                    Text(
                        when {
                            esDelegado && soloPorRevisar -> "No hay comprobantes por revisar: todos se validaron"
                            esDelegado -> "Todavía no hay comprobantes"
                            else -> "Aún no has registrado pagos prediales"
                        },
                        color = AppColors.TextMuted
                    )
                }
                visibles.forEach { p ->
                    AppCard {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(fechaLegible(p.fecha), fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                            StatusChip(
                                when (p.estado) {
                                    EstadoPago.APROBADO -> "Aprobado ${p.anioPagado ?: ""}".trim()
                                    EstadoPago.RECHAZADO -> "Rechazado"
                                    else -> "En revisión"
                                },
                                when (p.estado) {
                                    EstadoPago.APROBADO -> AppColors.Green
                                    EstadoPago.RECHAZADO -> AppColors.Red
                                    else -> AppColors.Yellow
                                }
                            )
                        }
                        if (esDelegado) {
                            Text("Ciudadano: ${p.username}", color = AppColors.TextMuted, style = MaterialTheme.typography.bodySmall)
                        }
                        if (p.folio.isNotBlank()) {
                            Text("Folio: ${p.folio}", color = AppColors.TextMuted, style = MaterialTheme.typography.bodySmall)
                        }
                        p.motivo?.let {
                            Text(
                                (if (p.revisadoPor == "sistema") "Validado solo: " else "") + it,
                                color = AppColors.TextMuted, style = MaterialTheme.typography.bodySmall
                            )
                        }
                        if (esDelegado && p.estado == EstadoPago.EN_REVISION && !p.textoLeido.isNullOrBlank()) {
                            Text(
                                "Texto leído: " + p.textoLeido.replace('\n', ' ').take(180) + if (p.textoLeido.length > 180) "…" else "",
                                color = AppColors.TextMuted, style = MaterialTheme.typography.bodySmall
                            )
                        }
                        Spacer(Modifier.height(10.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { abierto = p }) { Text("Ver foto", color = AppColors.Accent) }
                            if (esDelegado && p.estado == EstadoPago.EN_REVISION) {
                                Button(
                                    onClick = { porAprobar = p },
                                    colors = ButtonDefaults.buttonColors(containerColor = AppColors.Green, contentColor = AppColors.OnAccent)
                                ) { Text("Aprobar") }
                                OutlinedButton(onClick = { porRechazar = p }) { Text("Rechazar", color = AppColors.Red) }
                            }
                        }
                    }
                }
            }
        }
    }

    porAprobar?.let { p ->
        val anioActual = Plataforma.fechaLocal(0).take(4).toIntOrNull() ?: 2026
        var anio by remember(p.id) { mutableStateOf(anioActual) }
        DialogoConfirmacion(
            titulo = "Aprobar el comprobante de ${p.username}",
            texto = "¿Qué año cubre el recibo? (la fecha «01/01/año» del periodo pagado). No se aceptan años futuros.",
            confirmar = "Aprobar predial $anio",
            onCerrar = { porAprobar = null },
            onConfirmar = { porAprobar = null; revisar(p, RevisionPago(EstadoPago.APROBADO, anio)) }
        ) {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                (anioActual downTo anioActual - 4).forEach { a ->
                    Opcion("$a", anio == a) { anio = a }
                }
            }
        }
    }
    porRechazar?.let { p ->
        var motivo by remember(p.id) { mutableStateOf("") }
        DialogoConfirmacion(
            titulo = "Rechazar el comprobante de ${p.username}",
            texto = "Se le avisará para que suba una foto clara de su recibo de predial.",
            confirmar = "Rechazar",
            peligroso = true,
            onCerrar = { porRechazar = null },
            onConfirmar = { porRechazar = null; revisar(p, RevisionPago(EstadoPago.RECHAZADO, motivo = motivo)) }
        ) {
            OutlinedTextField(
                value = motivo, onValueChange = { motivo = it.take(150) }, singleLine = true,
                label = { Text("Motivo (opcional)") }, modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

/** Botón de opción (filtro o año): relleno si está elegido. */
@Composable
private fun Opcion(texto: String, elegido: Boolean, onClick: () -> Unit) {
    if (elegido) {
        Button(onClick = onClick, colors = ButtonDefaults.buttonColors(containerColor = AppColors.Accent, contentColor = AppColors.OnAccent)) { Text(texto) }
    } else {
        OutlinedButton(onClick = onClick) { Text(texto, color = AppColors.Accent) }
    }
}

/** La foto de un comprobante, a pantalla completa. */
@Composable
private fun FotoDePagoScreen(
    session: LoginResponse,
    pago: PagoPredialResponse,
    onClose: () -> Unit,
    onSessionExpired: () -> Unit
) {
    PlatformBackHandler(onClose)
    val descarga = produceState<ApiResult<ByteArray>?>(null, pago.id) {
        value = descargarFotoDePago(session.token, pago.id)
    }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        AuthHeader(title = "Comprobante", subtitle = "Pago del ${fechaLegible(pago.fecha)}", onBack = onClose)
        when (val result = descarga.value) {
            null -> Text("Cargando foto...", color = AppColors.TextMuted)
            is ApiResult.Ok -> {
                val imagen = remember(result.valor) { decodeImage(result.valor) }
                if (imagen != null) {
                    Image(
                        bitmap = imagen,
                        contentDescription = "Foto del comprobante de pago predial",
                        contentScale = ContentScale.FillWidth,
                        modifier = Modifier.fillMaxWidth()
                    )
                } else {
                    Text("No se pudo mostrar la imagen", color = AppColors.Red)
                }
            }
            ApiResult.SesionVencida -> LaunchedEffect(Unit) { onSessionExpired() }
            else -> Text(result.mensajeDeError() ?: "No se pudo cargar la foto", color = AppColors.Red)
        }
        PrimaryButton("Cerrar", onClick = onClose)
    }
}

/** "2026-11-04T18:30:12.345Z" -> "04/11/2026 18:30" (hora UTC, tal como la guarda el servidor). */
fun fechaLegible(fecha: String): String {
    val dia = fecha.substringBefore('T')
    val hora = fecha.substringAfter('T', "").take(5)
    return if (hora.isEmpty()) formatDia(dia) else "${formatDia(dia)} $hora"
}
