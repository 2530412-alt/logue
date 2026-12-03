package com.logue.frontend

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/**
 * Crear cuenta: registro del ciudadano (USR-08).
 *
 * Pide nombre, teléfono de contacto, domicilio y la foto del comprobante de pago predial, que se
 * toma con la cámara de la app (PRE-13). Todo se envía a `POST /registro`: el servidor rechaza un
 * usuario repetido (USR-10) y deja la cuenta "en revisión" hasta que el delegado valida el
 * comprobante (USR-11).
 *
 * Solo los ciudadanos se registran desde la app; las cuentas de repartidor y de
 * administrador las da de alta el delegado.
 */
@Composable
fun RegisterScreen(onBack: () -> Unit, onLoggedIn: ((LoginResponse) -> Unit)? = null) {
    var fullName by rememberSaveable { mutableStateOf("") }
    var phone by rememberSaveable { mutableStateOf("") }
    var email by rememberSaveable { mutableStateOf("") }
    var emailCode by remember { mutableStateOf("") }
    var emailVerified by rememberSaveable { mutableStateOf(false) }
    var emailMessage by remember { mutableStateOf<String?>(null) }
    var street by rememberSaveable { mutableStateOf("") }
    // Punto 13: la colonia no se elige, el sistema asigna la autorizada
    val neighborhood = COLONIA_AUTORIZADA
    // La foto se queda en remember: varios MB no caben en el estado que Android guarda al girar la pantalla
    var receiptPhoto by remember { mutableStateOf<ByteArray?>(null) }
    var showCamera by remember { mutableStateOf(false) }
    var username by rememberSaveable { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var confirmation by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(false) }
    var registered by rememberSaveable { mutableStateOf(false) }
    // El servidor lee el recibo: si se valida y la calle es de la lista, la cuenta queda activa al momento
    var cuentaActiva by rememberSaveable { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    // La cámara ocupa toda la pantalla. Si el usuario cancela se conserva la foto anterior, si había.
    if (showCamera) {
        CameraCaptureScreen(
            onPhoto = { bytes ->
                receiptPhoto = bytes
                error = null
                showCamera = false
            },
            onClose = { showCamera = false }
        )
        return
    }
    PlatformBackHandler(onBack = onBack)

    if (registered) {
        PantallaVerificacion(
            nombre = fullName.trim().substringBefore(' '),
            usuario = username,
            contrasena = password,
            correo = email.trim(),
            telefono = phone,
            cuentaActiva = cuentaActiva,
            onBack = onBack,
            onLoggedIn = onLoggedIn
        )
        return
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp)) {
        AuthHeader(
            title = "Crear cuenta",
            subtitle = "Registro de ciudadano. Las cuentas de repartidor y de administrador las da de alta el delegado.",
            onBack = onBack
        )
        Spacer(Modifier.height(20.dp))

        AppCard {
            FormSectionTitle("Datos personales")
            AquaGoTextField(
                value = fullName,
                onValueChange = { fullName = it },
                label = "Nombre completo",
                capitalization = KeyboardCapitalization.Words
            )
            Spacer(Modifier.height(12.dp))
            AquaGoTextField(
                value = phone,
                onValueChange = { phone = it.filter { c -> c.isDigit() }.take(10) },
                label = "Teléfono de contacto",
                keyboardType = KeyboardType.Phone,
                supportingText = "10 dígitos"
            )
            Spacer(Modifier.height(12.dp))
            AquaGoTextField(
                value = email,
                onValueChange = { email = it.trim().take(100) },
                label = "Correo electrónico (opcional)",
                keyboardType = KeyboardType.Email,
                supportingText = "Para recibir avisos de tus pipas y recuperar tu contraseña"
            )
        }
        Spacer(Modifier.height(14.dp))

        AppCard {
            FormSectionTitle("Domicilio de entrega")
            // La calle se elige de la lista de Las Camelinas; solo se escribe el número
            CampoCalle(street, { street = it })
            Spacer(Modifier.height(12.dp))
            InfoRow(Icono.MAPA, "Colonia: $neighborhood (asignada, no se puede cambiar)")
        }
        Spacer(Modifier.height(14.dp))

        AppCard {
            FormSectionTitle("Comprobante de pago predial")
            Text(
                "Sirve para validar que el domicilio está al corriente.",
                color = AppColors.TextMuted,
                style = MaterialTheme.typography.bodySmall
            )
            Spacer(Modifier.height(12.dp))
            val photo = receiptPhoto
            if (!isCameraSupported) {
                Text(
                    "La cámara solo está disponible en la app de Android por ahora.",
                    color = AppColors.TextMuted,
                    style = MaterialTheme.typography.bodySmall
                )
            } else if (photo == null) {
                OutlinedButton(
                    onClick = { showCamera = true },
                    shape = CircleShape,
                    border = BorderStroke(1.dp, AppColors.Accent),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Tomar foto del comprobante", color = AppColors.Accent)
                }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Foto del comprobante", fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(6.dp))
                        Pill("Lista · ${(photo.size / 1024).coerceAtLeast(1)} KB", AppColors.Green)
                    }
                    TextButton(onClick = { showCamera = true }) {
                        Text("Repetir", color = AppColors.Accent)
                    }
                    TextButton(onClick = { receiptPhoto = null }) {
                        Text("Quitar", color = AppColors.Red)
                    }
                }
            }
        }
        Spacer(Modifier.height(14.dp))

        AppCard {
            FormSectionTitle("Datos de acceso")
            AquaGoTextField(
                value = username,
                onValueChange = { username = it.filterNot { c -> c.isWhitespace() } },
                label = "Usuario"
            )
            Spacer(Modifier.height(12.dp))
            AquaGoPasswordField(
                value = password,
                onValueChange = { password = it },
                label = "Contraseña",
                supportingText = "Mínimo $MIN_PASSWORD_LENGTH caracteres"
            )
            Spacer(Modifier.height(12.dp))
            AquaGoPasswordField(
                value = confirmation,
                onValueChange = { confirmation = it },
                label = "Confirmar contraseña"
            )
        }
        Spacer(Modifier.height(20.dp))

        PrimaryButton(if (loading) "Creando cuenta..." else "Crear cuenta", enabled = !loading) {
            val photo = receiptPhoto
            val validation = validateRegistration(
                fullName, phone, street, neighborhood, photo != null, username, password, confirmation, email
            )
            if (validation != null || photo == null) {
                error = validation
            } else if (!loading) {
                // Punto 15: se bloquea ANTES de lanzar la petición, así dos toques rápidos no crean dos cuentas
                loading = true
                error = null
                scope.launch {
                    val result = registrarCuenta(
                        DatosRegistro(fullName, phone, street, neighborhood, username, password, email),
                        photo
                    )
                    loading = false
                    when (result) {
                        is ApiResult.Ok -> {
                            cuentaActiva = result.valor.estado == EstadoCuenta.ACTIVA
                            registered = true
                        }
                        // 409 si el usuario o el teléfono ya existen, 400 si el servidor rechaza un dato
                        else -> error = result.mensajeDeError() ?: "No se pudo crear la cuenta"
                    }
                }
            }
        }
        FormError(error)
    }
}


/**
 * Punto 15: pantalla que aparece en cuanto se crea la cuenta. Dice a qué correo se mandó el código, deja
 * escribirlo, reenviarlo cuando pasa el tiempo de espera y, si la cuenta ya está activa, entra solo a la app.
 * Nunca se queda trabada: si no hay red lo dice y deja reintentar.
 */
@Composable
private fun PantallaVerificacion(
    nombre: String,
    usuario: String,
    contrasena: String,
    correo: String,
    telefono: String,
    cuentaActiva: Boolean,
    onBack: () -> Unit,
    onLoggedIn: ((LoginResponse) -> Unit)?
) {
    var codigo by remember { mutableStateOf("") }
    var verificado by rememberSaveable { mutableStateOf(correo.isBlank()) }
    var trabajando by remember { mutableStateOf(false) }
    var mensaje by remember { mutableStateOf<Pair<String, Boolean>?>(null) }
    var espera by remember { mutableStateOf(60) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(espera) {
        if (espera > 0) {
            kotlinx.coroutines.delay(1_000)
            espera -= 1
        }
    }

    /** Entra a la app con lo que acaba de escribir (solo si la cuenta ya está activa). */
    fun entrar() {
        val alEntrar = onLoggedIn ?: run { onBack(); return }
        trabajando = true
        scope.launch {
            when (val r = login(usuario, contrasena)) {
                is LoginResult.Success -> alEntrar(r.session)
                LoginResult.NetworkError -> mensaje = MENSAJE_SIN_CONEXION to false
                else -> { mensaje = "Tu cuenta se creó; inicia sesión con tu usuario" to false; onBack() }
            }
            trabajando = false
        }
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Spacer(Modifier.height(24.dp))
        LogoAquaGo(64.dp)
        Spacer(Modifier.height(16.dp))
        Text("¡Cuenta creada, $nombre!", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        if (cuentaActiva) Pill("Cuenta activa", AppColors.Green) else Pill("En revisión", AppColors.Yellow)
        Spacer(Modifier.height(8.dp))
        Text(
            if (cuentaActiva) "Se leyó tu recibo de predial y tu calle es de Las Camelinas: ya puedes usar AquaGo."
            else "No pudimos validar tu recibo automáticamente: el delegado lo revisará y te avisará. " +
                "Si tiene dudas te llamará al ${formatPhone(telefono)}.",
            color = AppColors.TextMuted, style = MaterialTheme.typography.bodyMedium
        )
        Spacer(Modifier.height(20.dp))

        if (!verificado) {
            AppCard {
                FormSectionTitle("Verifica tu correo")
                Text("Te enviamos un código de 6 dígitos a:", color = AppColors.TextMuted, style = MaterialTheme.typography.bodySmall)
                Text(correo, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(10.dp))
                AquaGoTextField(
                    value = codigo,
                    onValueChange = { codigo = it.filter { c -> c.isDigit() }.take(6); mensaje = null },
                    label = "Código de 6 dígitos",
                    keyboardType = KeyboardType.Number
                )
                Spacer(Modifier.height(10.dp))
                PrimaryButton(if (trabajando) "Verificando..." else "Verificar", enabled = !trabajando && codigo.length == 6) {
                    trabajando = true
                    scope.launch {
                        when (val r = verificarCorreoDeRegistro(usuario, codigo)) {
                            is ApiResult.Ok -> {
                                verificado = true
                                mensaje = "¡Correo verificado!" to true
                                trabajando = false
                                if (cuentaActiva) entrar()
                            }
                            else -> {
                                mensaje = (r.mensajeDeError() ?: "Código incorrecto o vencido. Pide uno nuevo") to false
                                trabajando = false
                            }
                        }
                    }
                }
                if (trabajando) {
                    Spacer(Modifier.height(8.dp))
                    LinearProgressIndicator(Modifier.fillMaxWidth(), color = AppColors.Accent)
                }
                Spacer(Modifier.height(6.dp))
                TextButton(
                    onClick = {
                        trabajando = true
                        scope.launch {
                            when (val r = reenviarCodigoRegistro(usuario)) {
                                is ApiResult.Ok -> { mensaje = "Te mandamos otro código a $correo" to true; espera = 60 }
                                else -> mensaje = (r.mensajeDeError() ?: "No se pudo reenviar") to false
                            }
                            trabajando = false
                        }
                    },
                    enabled = espera == 0 && !trabajando,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(if (espera > 0) "Reenviar código en $espera s" else "Reenviar código", color = if (espera > 0) AppColors.TextMuted else AppColors.Accent)
                }
                Text("El código vence en 10 minutos. Revisa también tu carpeta de spam.", color = AppColors.TextMuted, style = MaterialTheme.typography.bodySmall)
            }
            Spacer(Modifier.height(10.dp))
        }
        mensaje?.let { (t, ok) ->
            Text(t, color = if (ok) AppColors.Green else AppColors.Red, style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(10.dp))
        }
        if (cuentaActiva) {
            PrimaryButton(if (trabajando) "Entrando..." else "Entrar a AquaGo", enabled = !trabajando) { entrar() }
            if (!verificado) Text("Puedes verificar tu correo después, desde Mi perfil.", color = AppColors.TextMuted, style = MaterialTheme.typography.bodySmall)
        } else {
            PrimaryButton("Volver al inicio de sesión", onClick = onBack)
        }
    }
}
