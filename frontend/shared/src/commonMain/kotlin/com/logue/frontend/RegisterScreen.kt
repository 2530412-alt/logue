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
fun RegisterScreen(onBack: () -> Unit) {
    var fullName by rememberSaveable { mutableStateOf("") }
    var phone by rememberSaveable { mutableStateOf("") }
    var email by rememberSaveable { mutableStateOf("") }
    var emailCode by remember { mutableStateOf("") }
    var emailVerified by rememberSaveable { mutableStateOf(false) }
    var emailMessage by remember { mutableStateOf<String?>(null) }
    var street by rememberSaveable { mutableStateOf("") }
    var neighborhood by rememberSaveable { mutableStateOf("") }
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
        val firstName = fullName.trim().substringBefore(' ')
        SuccessMessage(
            title = "¡Cuenta creada!",
            message = if (cuentaActiva) {
                "Gracias, $firstName. Se leyó tu recibo de predial y tu cuenta ya está activa: " +
                    "inicia sesión con el usuario que elegiste y pide tu pipa."
            } else {
                "Gracias, $firstName. No pudimos validar tu recibo automáticamente, así que el delegado lo revisará. " +
                    "Cuando valide tu cuenta podrás iniciar sesión con el usuario que elegiste; " +
                    "si tienes dudas, el delegado te contactará al ${formatPhone(phone)}."
            },
            buttonText = if (cuentaActiva) "Iniciar sesión" else "Volver a iniciar sesión",
            onClick = onBack
        ) {
            Spacer(Modifier.height(16.dp))
            if (cuentaActiva) Pill("Cuenta activa", AppColors.Green) else Pill("En revisión", AppColors.Yellow)
            // Servicio de correo: confirmar el correo con el código que acaba de llegar
            if (email.isNotBlank()) {
                Spacer(Modifier.height(20.dp))
                if (emailVerified) {
                    Pill("Correo verificado", AppColors.Green)
                } else {
                    Text(
                        "Te enviamos un código de 6 dígitos a $email. Escríbelo para recibir avisos de tus pipas por correo.",
                        color = AppColors.TextMuted,
                        style = MaterialTheme.typography.bodySmall
                    )
                    Spacer(Modifier.height(10.dp))
                    AquaGoTextField(
                        value = emailCode,
                        onValueChange = { emailCode = it.filter { c -> c.isDigit() }.take(6) },
                        label = "Código del correo",
                        keyboardType = KeyboardType.Number
                    )
                    Spacer(Modifier.height(10.dp))
                    PrimaryButton(if (loading) "Verificando..." else "Verificar correo", enabled = !loading && emailCode.length == 6) {
                        scope.launch {
                            loading = true
                            when (val r = verificarCorreoDeRegistro(username, emailCode)) {
                                is ApiResult.Ok -> { emailVerified = true; emailMessage = null }
                                else -> emailMessage = r.mensajeDeError() ?: "No se pudo verificar"
                            }
                            loading = false
                        }
                    }
                    emailMessage?.let { FormError(it) }
                }
            }
        }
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
            AquaGoTextField(
                value = neighborhood,
                onValueChange = { neighborhood = it },
                label = "Colonia o localidad",
                capitalization = KeyboardCapitalization.Words
            )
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
            } else {
                scope.launch {
                    loading = true
                    error = null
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
