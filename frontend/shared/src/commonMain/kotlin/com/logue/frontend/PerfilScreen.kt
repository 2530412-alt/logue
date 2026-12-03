package com.logue.frontend

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/**
 * Perfil de la cuenta (USR-21): consulta y edición del nombre, el teléfono y el domicilio.
 * Lee `GET /usuarios/yo` y guarda con `PATCH /usuarios/yo`. Sirve a los tres roles.
 */
@Composable
fun PerfilScreen(session: LoginResponse, onBack: () -> Unit, onSessionExpired: () -> Unit = onBack) {
    PlatformBackHandler(onBack)
    var recarga by remember { mutableStateOf(0) }
    val carga = cargarDatos(session, recarga, onSessionExpired) { obtenerPerfil(it) }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        AuthHeader(title = "Mi perfil", subtitle = "Consulta y corrige tus datos de contacto", onBack = onBack)
        // Tamaño de letra y contraste: funciona aun sin conexión (se guarda en el dispositivo)
        TarjetaAccesibilidad()
        when (carga) {
            Carga.Cargando -> Text("Cargando...", color = AppColors.TextMuted)
            is Carga.Fallo -> AppCard {
                Text(carga.mensaje, color = AppColors.Red)
                Spacer(Modifier.height(10.dp))
                OutlinedButton(onClick = { recarga++ }) { Text("Reintentar", color = AppColors.Accent) }
            }
            is Carga.Lista -> PerfilFormulario(session, carga.datos, onSessionExpired)
        }
    }
}

@Composable
private fun PerfilFormulario(session: LoginResponse, perfil: Perfil, onSessionExpired: () -> Unit) {
    // Lo que se muestra como "guardado" es el último perfil que confirmó el servidor
    var guardado by remember(perfil) { mutableStateOf(perfil) }
    var nombre by remember(perfil) { mutableStateOf(perfil.nombre) }
    var telefono by remember(perfil) { mutableStateOf(perfil.telefono) }
    var calle by remember(perfil) { mutableStateOf(perfil.calle) }
    var colonia by remember(perfil) { mutableStateOf(perfil.colonia) }
    var error by remember { mutableStateOf<String?>(null) }
    var info by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    AppCard {
        FormSectionTitle("Cuenta")
        Row(verticalAlignment = Alignment.CenterVertically) {
            Pill(etiquetaRol(guardado.role), AppColors.Accent)
            Spacer(Modifier.width(10.dp))
            Text(guardado.username, fontWeight = FontWeight.SemiBold)
        }
        Spacer(Modifier.height(8.dp))
        Text(
            "Estado de la cuenta: ${etiquetaEstadoCuenta(guardado.estado)}",
            color = AppColors.TextMuted,
            style = MaterialTheme.typography.bodySmall
        )
    }

    AppCard {
        FormSectionTitle("Datos personales")
        AquaGoTextField(
            value = nombre,
            onValueChange = { nombre = it },
            label = "Nombre completo",
            capitalization = KeyboardCapitalization.Words
        )
        Spacer(Modifier.height(12.dp))
        AquaGoTextField(
            value = telefono,
            onValueChange = { telefono = it.filter { c -> c.isDigit() }.take(10) },
            label = "Teléfono de contacto",
            keyboardType = KeyboardType.Phone,
            supportingText = "10 dígitos"
        )
    }

    // Servicio de correo: avisos de tus pipas y recuperar la contraseña por correo
    TarjetaCorreo(session, guardado, onActualizado = { guardado = it }, onSessionExpired = onSessionExpired)

    val esCiudadano = guardado.role == Roles.CIUDADANO
    if (esCiudadano && guardado.calle.isNotBlank()) {
        // Punto 13: el domicilio registrado está bloqueado; se cambia solo con autorización del delegado
        TarjetaDomicilioBloqueado(session, guardado, onSessionExpired)
    } else {
        AppCard {
            FormSectionTitle("Domicilio")
            // La calle se elige de la lista de Las Camelinas; solo se escribe el número
            CampoCalle(calle, { calle = it })
            Spacer(Modifier.height(12.dp))
            if (esCiudadano) {
                InfoRow(Icono.MAPA, "Colonia: $COLONIA_AUTORIZADA (asignada)")
                Text(
                    "Una vez guardado, tu domicilio solo se podrá cambiar con autorización del delegado.",
                    color = AppColors.TextMuted, style = MaterialTheme.typography.bodySmall
                )
            } else {
                AquaGoTextField(
                    value = colonia,
                    onValueChange = { colonia = it },
                    label = "Colonia o localidad",
                    capitalization = KeyboardCapitalization.Words
                )
            }
        }
    }

    PrimaryButton(if (saving) "Guardando..." else "Guardar cambios", enabled = !saving) {
        val cambio = profileChange(guardado, nombre, telefono, calle, colonia)
        val validation = validateProfileChange(cambio)
        info = null
        when {
            validation != null -> error = validation
            cambio.isEmpty() -> {
                error = null
                info = "No hay cambios por guardar"
            }
            else -> scope.launch {
                saving = true
                error = null
                when (val result = guardarPerfil(session.token, cambio)) {
                    is ApiResult.Ok -> {
                        guardado = result.valor
                        nombre = result.valor.nombre
                        telefono = result.valor.telefono
                        calle = result.valor.calle
                        colonia = result.valor.colonia
                        info = "Cambios guardados"
                    }
                    ApiResult.SesionVencida -> onSessionExpired()
                    else -> error = result.mensajeDeError()
                }
                saving = false
            }
        }
    }
    FormError(error)
    info?.let { Text(it, color = AppColors.Green, style = MaterialTheme.typography.bodySmall) }
}

/**
 * Domicilio bloqueado (punto 13): se muestra el actual y la opción «Solicitar cambio de domicilio».
 * La solicitud queda «Pendiente de autorización» hasta que el delegado la aprueba o la rechaza.
 */
@Composable
private fun TarjetaDomicilioBloqueado(session: LoginResponse, perfil: Perfil, onSessionExpired: () -> Unit) {
    var recarga by remember { mutableStateOf(0) }
    var formulario by remember { mutableStateOf(false) }
    var calleNueva by remember { mutableStateOf("") }
    var motivo by remember { mutableStateOf("") }
    var mensaje by remember { mutableStateOf<Pair<String, Boolean>?>(null) }
    var enviando by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val solicitudes = cargarDatos(session, recarga, onSessionExpired) { misCambiosDomicilio(it) }
    val lista = (solicitudes as? Carga.Lista)?.datos.orEmpty()
    val pendiente = lista.firstOrNull { it.estado == "PENDIENTE" }

    AppCard {
        FormSectionTitle("Domicilio")
        InfoRow(Icono.UBICACION, perfil.calle, fuerte = true)
        InfoRow(Icono.MAPA, "Colonia: ${perfil.colonia.ifBlank { COLONIA_AUTORIZADA }}")
        Spacer(Modifier.height(6.dp))
        Text(
            "Tu domicilio está protegido: para cambiarlo, el delegado debe autorizarlo.",
            color = AppColors.TextMuted, style = MaterialTheme.typography.bodySmall
        )
        Spacer(Modifier.height(10.dp))
        when {
            pendiente != null -> {
                StatusChip("Pendiente de autorización", AppColors.Yellow)
                Spacer(Modifier.height(6.dp))
                Text("Pediste cambiar a «${pendiente.calleNueva}». Motivo: ${pendiente.motivo}", color = AppColors.TextMuted, style = MaterialTheme.typography.bodySmall)
            }
            !formulario -> OutlinedButton(
                onClick = { formulario = true; mensaje = null },
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            ) { Text("Solicitar cambio de domicilio", color = AppColors.Accent) }
            else -> {
                Text("Nuevo domicilio", fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(6.dp))
                CampoCalle(calleNueva, { calleNueva = it })
                Spacer(Modifier.height(10.dp))
                AquaGoTextField(
                    value = motivo,
                    onValueChange = { motivo = it.take(300) },
                    label = "Motivo del cambio",
                    capitalization = KeyboardCapitalization.Sentences
                )
                Spacer(Modifier.height(10.dp))
                PrimaryButton(if (enviando) "Enviando..." else "Enviar solicitud al delegado", enabled = !enviando) {
                    when {
                        calleNueva.isBlank() -> mensaje = "Elige la calle nueva y escribe el número" to false
                        motivo.trim().length < 5 -> mensaje = "Escribe el motivo del cambio" to false
                        else -> {
                            enviando = true
                            scope.launch {
                                when (val r = pedirCambioDomicilio(session.token, calleNueva, motivo)) {
                                    is ApiResult.Ok -> {
                                        mensaje = "Solicitud enviada. Te avisaremos cuando el delegado responda." to true
                                        formulario = false
                                        calleNueva = ""
                                        motivo = ""
                                        recarga++
                                    }
                                    ApiResult.SesionVencida -> onSessionExpired()
                                    else -> mensaje = (r.mensajeDeError() ?: "No se pudo enviar") to false
                                }
                                enviando = false
                            }
                        }
                    }
                }
                TextButton(onClick = { formulario = false }, modifier = Modifier.fillMaxWidth()) {
                    Text("Cancelar", color = AppColors.TextMuted)
                }
            }
        }
        mensaje?.let { (texto, ok) ->
            Spacer(Modifier.height(8.dp))
            Text(texto, color = if (ok) AppColors.Green else AppColors.Red, style = MaterialTheme.typography.bodySmall)
        }
        lista.filter { it.estado != "PENDIENTE" }.take(3).forEach { c ->
            Spacer(Modifier.height(8.dp))
            Text(
                (if (c.estado == "APROBADO") "✓ Autorizado: " else "✗ Rechazado: ") + c.calleNueva +
                    (c.comentario?.let { " · $it" } ?: ""),
                color = if (c.estado == "APROBADO") AppColors.Green else AppColors.Red,
                style = MaterialTheme.typography.bodySmall
            )
        }
        UbicacionDeCasa(session, perfil, onSessionExpired)
    }
}

/**
 * Punto 17: el ciudadano guarda la ubicación exacta de su casa con el GPS (estando en ella).
 * Así el repartidor ve el punto en el mapa y Google Maps lo lleva directo. Solo en el teléfono.
 */
@Composable
private fun UbicacionDeCasa(session: LoginResponse, perfil: Perfil, onSessionExpired: () -> Unit) {
    val gps = Plataforma.obtenerUbicacion ?: return
    var lat by remember(perfil) { mutableStateOf(perfil.lat) }
    var lon by remember(perfil) { mutableStateOf(perfil.lon) }
    var mensaje by remember { mutableStateOf<Pair<String, Boolean>?>(null) }
    var ocupado by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    Spacer(Modifier.height(14.dp))
    Text("Ubicación exacta de tu casa", fontWeight = FontWeight.SemiBold)
    Text(
        if (lat != null && lon != null) "Guardada ✓ El repartidor verá el punto exacto en su mapa."
        else "Opcional: estando en tu casa, guárdala para que la pipa llegue directo.",
        color = AppColors.TextMuted, style = MaterialTheme.typography.bodySmall
    )
    Spacer(Modifier.height(8.dp))
    OutlinedButton(
        onClick = {
            ocupado = true
            mensaje = null
            gps { punto ->
                if (punto == null) {
                    ocupado = false
                    mensaje = "No se pudo leer el GPS. Enciende la ubicación del teléfono e inténtalo otra vez." to false
                } else scope.launch {
                    when (val r = guardarUbicacionCasa(session.token, punto.first, punto.second)) {
                        is ApiResult.Ok -> {
                            lat = r.valor.lat
                            lon = r.valor.lon
                            mensaje = "Ubicación guardada" to true
                        }
                        ApiResult.SesionVencida -> onSessionExpired()
                        else -> mensaje = (r.mensajeDeError() ?: "No se pudo guardar") to false
                    }
                    ocupado = false
                }
            }
        },
        enabled = !ocupado,
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(
            if (ocupado) "Leyendo GPS..." else if (lat != null) "Actualizar ubicación de mi casa" else "Guardar la ubicación de mi casa",
            color = AppColors.Accent
        )
    }
    mensaje?.let { (texto, ok) ->
        Text(texto, color = if (ok) AppColors.Green else AppColors.Red, style = MaterialTheme.typography.bodySmall)
    }
}

/** Correo de la cuenta: guardarlo, pedir el código y verificarlo. */
@Composable
private fun TarjetaCorreo(
    session: LoginResponse,
    perfil: Perfil,
    onActualizado: (Perfil) -> Unit,
    onSessionExpired: () -> Unit
) {
    var correo by remember(perfil.correo) { mutableStateOf(perfil.correo) }
    var codigo by remember { mutableStateOf("") }
    var esperandoCodigo by remember { mutableStateOf(false) }
    var mensaje by remember { mutableStateOf<Pair<String, Boolean>?>(null) }
    var trabajando by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    fun <T> manejar(r: ApiResult<T>, alOk: (T) -> Unit) {
        when (r) {
            is ApiResult.Ok -> alOk(r.valor)
            ApiResult.SesionVencida -> onSessionExpired()
            else -> mensaje = (r.mensajeDeError() ?: "No se pudo completar") to false
        }
    }

    AppCard {
        FormSectionTitle("Correo electrónico")
        AquaGoTextField(
            value = correo,
            onValueChange = { correo = it.trim().take(100) },
            label = "Correo",
            keyboardType = KeyboardType.Email,
            supportingText = when {
                perfil.correo.isBlank() -> "Para recibir avisos de tus pipas y recuperar tu contraseña"
                perfil.correoVerificado -> "Verificado ✓"
                else -> "Sin verificar: pide un código y escríbelo abajo"
            }
        )
        Spacer(Modifier.height(10.dp))
        if (!correo.equals(perfil.correo, ignoreCase = true)) {
            PrimaryButton(if (trabajando) "Guardando..." else "Guardar correo", enabled = !trabajando) {
                trabajando = true
                scope.launch {
                    manejar(guardarPerfil(session.token, PerfilCambio(correo = correo))) {
                        onActualizado(it)
                        mensaje = (if (correo.isBlank()) "Correo eliminado" else "Correo guardado. Ahora verifícalo") to true
                    }
                    trabajando = false
                }
            }
        } else if (perfil.correo.isNotBlank() && !perfil.correoVerificado) {
            OutlinedButton(
                onClick = {
                    trabajando = true
                    scope.launch {
                        manejar(pedirCodigoCorreo(session.token)) {
                            esperandoCodigo = true
                            mensaje = "Te enviamos un código a ${perfil.correo}" to true
                        }
                        trabajando = false
                    }
                },
                enabled = !trabajando,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            ) { Text(if (esperandoCodigo) "Enviar otro código" else "Enviarme un código", color = AppColors.Accent) }
            if (esperandoCodigo) {
                Spacer(Modifier.height(10.dp))
                AquaGoTextField(
                    value = codigo,
                    onValueChange = { codigo = it.filter(Char::isDigit).take(6) },
                    label = "Código de 6 dígitos",
                    keyboardType = KeyboardType.Number
                )
                Spacer(Modifier.height(10.dp))
                PrimaryButton("Verificar correo", enabled = codigo.length == 6 && !trabajando) {
                    trabajando = true
                    scope.launch {
                        manejar(verificarCorreo(session.token, codigo)) {
                            onActualizado(it)
                            esperandoCodigo = false
                            codigo = ""
                            mensaje = "¡Listo! Tu correo quedó verificado" to true
                        }
                        trabajando = false
                    }
                }
            }
        }
        mensaje?.let { (texto, ok) ->
            Spacer(Modifier.height(8.dp))
            Text(texto, color = if (ok) AppColors.Green else AppColors.Red, style = MaterialTheme.typography.bodySmall)
        }
    }
}

/** RNF-U-002 / CP-045: el usuario agranda la letra y activa el alto contraste. */
@Composable
fun TarjetaAccesibilidad() {
    AppCard {
        FormSectionTitle("Tamaño de letra y contraste")
        Text("Elige cómo quieres ver AquaGo. Se aplica en todas las pantallas.", color = AppColors.TextMuted, style = MaterialTheme.typography.bodySmall)
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Accesibilidad.ESCALAS.forEach { (escala, nombre) ->
                val activa = Accesibilidad.escala == escala
                if (activa) BotonColor(nombre, AppColors.Accent, { Accesibilidad.cambiarEscala(escala) }, Modifier.weight(1f))
                else BotonSecundario(nombre, { Accesibilidad.cambiarEscala(escala) }, Modifier.weight(1f))
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Alto contraste", fontWeight = FontWeight.SemiBold)
                Text("Textos y bordes más oscuros, fondo blanco", color = AppColors.TextMuted, style = MaterialTheme.typography.bodySmall)
            }
            Switch(
                checked = Accesibilidad.altoContraste,
                onCheckedChange = { Accesibilidad.cambiarContraste(it) },
                colors = SwitchDefaults.colors(checkedTrackColor = AppColors.Accent)
            )
        }
    }
}
