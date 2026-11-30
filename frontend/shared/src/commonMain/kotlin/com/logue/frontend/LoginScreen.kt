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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Pantalla de inicio de sesión. Llama a [onLoggedIn] con los datos de la sesión si el login es correcto.
 * [onCreateAccount] y [onForgotPassword] abren las pantallas de Crear cuenta y Recuperar contraseña.
 * [initialMessage] se muestra al abrir la pantalla (por ejemplo, «Tu sesión expiró»).
 */
@Composable
fun LoginScreen(
    onLoggedIn: (LoginResponse) -> Unit,
    onCreateAccount: () -> Unit = {},
    onForgotPassword: () -> Unit = {},
    initialMessage: String? = null
) {
    // rememberSaveable: el usuario escrito no se borra al girar el teléfono o cambiar el tamaño de letra.
    // La contraseña se queda en remember a propósito, para no guardarla en el estado del sistema.
    var user by rememberSaveable { mutableStateOf("") }
    var pass by remember { mutableStateOf("") }
    var showPass by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf(initialMessage) }
    var loading by remember { mutableStateOf(false) }
    var waking by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    // Despierta al servidor mientras el usuario escribe (API-08). Render gratuito tarda ~1 min en despertar.
    LaunchedEffect(Unit) { despertarServidor() }

    // ---- Solo página web (panel del delegado): reCAPTCHA y «Iniciar sesión con Google» ----
    val esWeb = Plataforma.esWeb
    var configWeb by remember { mutableStateOf(ConfigWeb()) }
    var captcha by remember { mutableStateOf<String?>(null) }
    var credencialGoogle by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { if (esWeb) configWeb = obtenerConfigWeb() }
    LaunchedEffect(configWeb.recaptchaSiteKey) {
        if (configWeb.recaptchaSiteKey.isNotBlank()) {
            Plataforma.casillaCaptcha?.invoke(configWeb.recaptchaSiteKey) { respuesta -> captcha = respuesta.ifBlank { null } }
        }
    }
    LaunchedEffect(configWeb.googleClientId) {
        if (configWeb.googleClientId.isNotBlank()) {
            Plataforma.botonGoogle?.invoke(configWeb.googleClientId) { credencial -> credencialGoogle = credencial }
        }
    }
    val pideCaptcha = esWeb && configWeb.recaptchaSiteKey.isNotBlank()

    /** Muestra el resultado del login (contraseña o Google). Si falló, el captcha se vuelve a pedir. */
    fun mostrar(result: LoginResult) {
        if (result is LoginResult.Success) {
            onLoggedIn(result.session)
            return
        }
        error = when (result) {
            LoginResult.InvalidCredentials -> "Usuario o contraseña incorrectos"
            is LoginResult.Locked -> lockedMessage(result.retryAfterSeconds)
            is LoginResult.AccountBlocked -> result.mensaje
            is LoginResult.Rechazo -> result.mensaje
            LoginResult.ServerError -> "El servidor tuvo un problema. Intenta de nuevo"
            LoginResult.NetworkError -> MENSAJE_SIN_CONEXION
            is LoginResult.Success -> null
        }
        if (pideCaptcha) {
            captcha = null
            Plataforma.reiniciarCaptcha()
        }
    }

    // El botón de Google entregó la credencial: se valida en el servidor
    // OJO: credencialGoogle es la llave de este LaunchedEffect. Si se pone en null ANTES de terminar,
    // Compose cancela esta corrutina a la mitad de la petición y el botón se queda en "Entrando...".
    // Por eso se limpia hasta el final.
    LaunchedEffect(credencialGoogle) {
        val credencial = credencialGoogle ?: return@LaunchedEffect
        if (pideCaptcha && captcha == null) {
            error = "Primero marca la casilla «No soy un robot»"
            credencialGoogle = null
            return@LaunchedEffect
        }
        loading = true
        error = null
        val result = try {
            loginConGoogle(credencial, captcha)
        } finally {
            loading = false
        }
        mostrar(result)
        credencialGoogle = null
    }

    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedBorderColor = AppColors.Accent,
        unfocusedBorderColor = AppColors.Border,
        focusedLabelColor = AppColors.Accent,
        unfocusedLabelColor = AppColors.TextMuted,
        cursorColor = AppColors.Accent,
        focusedContainerColor = AppColors.Surface,
        unfocusedContainerColor = AppColors.SurfaceAlt
    )

    // Fondo: degradado azul suave con dos "burbujas" decorativas
    Box(
        Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(AppColors.AccentSoft, AppColors.Background, AppColors.Surface)))
    ) {
        Canvas(Modifier.fillMaxSize()) {
            drawCircle(
                color = AppColors.AccentLight.copy(alpha = 0.14f),
                radius = size.minDimension * 0.42f,
                center = Offset(size.width * 0.95f, size.height * 0.08f)
            )
            drawCircle(
                color = AppColors.Accent.copy(alpha = 0.07f),
                radius = size.minDimension * 0.36f,
                center = Offset(size.width * 0.02f, size.height * 0.95f)
            )
        }

        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Column(
                Modifier.widthIn(max = 430.dp).fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                LogoGota()
                Spacer(Modifier.height(16.dp))
                Text(
                    "AquaGo",
                    style = MaterialTheme.typography.headlineLarge,
                    fontWeight = FontWeight.ExtraBold,
                    color = AppColors.TextPrimary
                )
                Text ("Brenda")
                Spacer(Modifier.height(2.dp))
                Text(
                    if (esWeb) "Panel del delegado · Las Camelinas" else "Solicita tu agua desde casa",
                    color = AppColors.TextMuted,
                    style = MaterialTheme.typography.bodyMedium,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(28.dp))

                // Tarjeta del formulario
                Column(
                    Modifier
                        .fillMaxWidth()
                        .shadow(24.dp, RoundedCornerShape(28.dp), ambientColor = AppColors.Accent.copy(alpha = 0.25f), spotColor = AppColors.Accent.copy(alpha = 0.25f))
                        .clip(RoundedCornerShape(28.dp))
                        .background(AppColors.Surface)
                        .border(1.dp, AppColors.Border.copy(alpha = 0.6f), RoundedCornerShape(28.dp))
                        .padding(horizontal = 24.dp, vertical = 28.dp)
                ) {
                    Text(
                        "Bienvenido de nuevo",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = AppColors.TextPrimary
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "Ingresa tus datos para continuar",
                        style = MaterialTheme.typography.bodyMedium,
                        color = AppColors.TextMuted
                    )
                    Text("Sebas", color = AppColors.Accent, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(22.dp))
                    OutlinedTextField(
                        value = user,
                        onValueChange = { user = it },
                        label = { Text("Usuario") },
                        singleLine = true,
                        shape = RoundedCornerShape(16.dp),
                        colors = fieldColors,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(14.dp))
                    OutlinedTextField(
                        value = pass,
                        onValueChange = { pass = it },
                        label = { Text("Contraseña") },
                        singleLine = true,
                        shape = RoundedCornerShape(16.dp),
                        colors = fieldColors,
                        visualTransformation = if (showPass) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            TextButton(onClick = { showPass = !showPass }) {
                                Text(
                                    if (showPass) "Ocultar" else "Mostrar",
                                    color = AppColors.Accent,
                                    style = MaterialTheme.typography.labelLarge
                                )
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                    TextButton(
                        onClick = onForgotPassword,
                        modifier = Modifier.align(Alignment.End),
                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 6.dp)
                    ) {
                        Text(
                            "¿Olvidaste tu contraseña?",
                            color = AppColors.Accent,
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    if (pideCaptcha) {
                        // Aquí se dibuja la casilla «No soy un robot» de Google (elemento HTML encima del lienzo)
                        ZonaWeb("captcha", 80.dp)
                        Spacer(Modifier.height(4.dp))
                    }
                    error?.let {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            it,
                            color = AppColors.Red,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(AppColors.Red.copy(alpha = 0.08f))
                                .padding(horizontal = 14.dp, vertical = 10.dp)
                        )
                        Spacer(Modifier.height(10.dp))
                    }
                    Spacer(Modifier.height(6.dp))
                    Button(
                        onClick = {
                            // 1) Validar los campos; 2) llamar al backend; 3) mostrar el mensaje que corresponda.
                            val validation = validateCredentials(user, pass)
                                ?: if (pideCaptcha && captcha == null) "Marca la casilla «No soy un robot»" else null
                            if (validation != null) {
                                error = validation
                            } else {
                                scope.launch {
                                    loading = true
                                    error = null
                                    // Si tarda más de 4 s, casi seguro el servidor estaba dormido: se avisa en lugar de parecer trabado
                                    val aviso = launch { delay(4_000); waking = true }
                                    val result = try {
                                        login(user, pass, captcha)
                                    } finally {
                                        aviso.cancel()
                                        waking = false
                                        loading = false
                                    }
                                    mostrar(result)
                                }
                            }
                        },
                        enabled = !loading,
                        shape = RoundedCornerShape(16.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = AppColors.Accent,
                            contentColor = AppColors.OnAccent,
                            disabledContainerColor = AppColors.Accent.copy(alpha = 0.55f),
                            disabledContentColor = AppColors.OnAccent
                        ),
                        elevation = ButtonDefaults.buttonElevation(defaultElevation = 2.dp, pressedElevation = 0.dp),
                        modifier = Modifier.fillMaxWidth().heightIn(min = 54.dp)
                    ) {
                        if (loading) {
                            CircularProgressIndicator(
                                color = AppColors.OnAccent,
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(10.dp))
                        }
                        Text(
                            when {
                                waking -> "Despertando el servidor..."
                                loading -> "Entrando..."
                                else -> "Iniciar sesión"
                            },
                            fontWeight = FontWeight.Bold,
                            style = MaterialTheme.typography.titleSmall
                        )
                    }
                    if (waking) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "La primera conexión después de un rato puede tardar hasta un minuto.",
                            color = AppColors.TextMuted,
                            style = MaterialTheme.typography.bodySmall,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    if (esWeb && configWeb.googleClientId.isNotBlank()) {
                        Spacer(Modifier.height(20.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            HorizontalDivider(Modifier.weight(1f), color = AppColors.Border)
                            Text(
                                "  o continúa con  ",
                                color = AppColors.TextMuted,
                                style = MaterialTheme.typography.bodySmall
                            )
                            HorizontalDivider(Modifier.weight(1f), color = AppColors.Border)
                        }
                        Spacer(Modifier.height(14.dp))
                        // Botón oficial «Iniciar sesión con Google»
                        ZonaWeb("google", 44.dp)
                    }
                }

                // Registro de ciudadanos (repartidores y administradores los da de alta el delegado).
                // La página web es solo para el delegado, así que ahí no se ofrece.
                Spacer(Modifier.height(20.dp))
                if (!esWeb) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("¿No tienes cuenta?", color = AppColors.TextMuted, style = MaterialTheme.typography.bodyMedium)
                        TextButton(onClick = onCreateAccount) {
                            Text("Regístrate", color = AppColors.Accent, fontWeight = FontWeight.Bold)
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                }
                Text(
                    "Delegación Las Camelinas · Santiago Tulantepec, Hgo.",
                    color = AppColors.TextMuted.copy(alpha = 0.8f),
                    style = MaterialTheme.typography.labelSmall,
                    textAlign = TextAlign.Center
                )
                               Text("Valeria", color = AppColors.Accent, fontWeight = FontWeight.Bold)
            }
        }
    }
}

/** Logotipo: círculo con degradado azul y una gota de agua blanca dibujada a mano (sin imágenes). */
@Composable
private fun LogoGota() {
    Box(
        Modifier
            .size(88.dp)
            .shadow(16.dp, CircleShape, ambientColor = AppColors.Accent.copy(alpha = 0.4f), spotColor = AppColors.Accent.copy(alpha = 0.4f))
            .clip(CircleShape)
            .background(Brush.linearGradient(listOf(AppColors.AccentLight, AppColors.Accent, AppColors.AccentDark))),
        contentAlignment = Alignment.Center
    ) {
        Canvas(Modifier.size(width = 34.dp, height = 44.dp)) {
            val w = size.width
            val h = size.height
            val gota = Path().apply {
                moveTo(w / 2f, 0f)
                cubicTo(w * 0.62f, h * 0.22f, w, h * 0.45f, w, h * 0.66f)
                cubicTo(w, h * 0.86f, w * 0.78f, h, w / 2f, h)
                cubicTo(w * 0.22f, h, 0f, h * 0.86f, 0f, h * 0.66f)
                cubicTo(0f, h * 0.45f, w * 0.38f, h * 0.22f, w / 2f, 0f)
                close()
            }
            drawPath(gota, Color.White)
            // Brillo de la gota
            drawCircle(
                color = AppColors.AccentLight.copy(alpha = 0.55f),
                radius = w * 0.11f,
                center = Offset(w * 0.33f, h * 0.68f)
            )
        }
    }
}
