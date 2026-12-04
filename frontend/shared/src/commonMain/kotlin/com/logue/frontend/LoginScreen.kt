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
    initialMessage: String? = null,
    /** Regresa a la portada (si existe). */
    onVolver: (() -> Unit)? = null
) {
    onVolver?.let { PlatformBackHandler(it) }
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
        unfocusedBorderColor = AppColors.BorderStrong,
        cursorColor = AppColors.Accent,
        focusedContainerColor = AppColors.Surface,
        unfocusedContainerColor = AppColors.Surface
    )

    // 1) Validar los campos; 2) llamar al backend; 3) mostrar el mensaje que corresponda.
    val entrar: () -> Unit = {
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
    }

    // Formulario (el mismo en teléfono y computadora; solo cambia lo que lo rodea)
    val formulario: @Composable (Boolean) -> Unit = { ancha ->
        Column(Modifier.fillMaxWidth()) {
            Text(
                "Entrar",
                style = if (ancha) MaterialTheme.typography.displaySmall else MaterialTheme.typography.headlineLarge,
                fontWeight = FontWeight.ExtraBold,
                color = AppColors.TextPrimary
            )
            Spacer(Modifier.height(6.dp))
            Text(
                "Ciudadanos de Las Camelinas, repartidores y delegación.",
                style = MaterialTheme.typography.bodyLarge,
                color = AppColors.TextMuted
            )
            Spacer(Modifier.height(22.dp))
            if (esWeb && configWeb.googleClientId.isNotBlank()) {
                // Botón oficial «Iniciar sesión con Google»
                ZonaWeb("google", 44.dp)
                Spacer(Modifier.height(16.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    HorizontalDivider(Modifier.weight(1f), color = AppColors.Border)
                    Text("  o con tu usuario  ", color = AppColors.TextMuted, style = MaterialTheme.typography.bodyMedium)
                    HorizontalDivider(Modifier.weight(1f), color = AppColors.Border)
                }
                Spacer(Modifier.height(16.dp))
            }
            Text("Usuario", style = MaterialTheme.typography.titleSmall, color = AppColors.TextPrimary)
            Spacer(Modifier.height(6.dp))
            OutlinedTextField(
                value = user,
                onValueChange = { user = it },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                colors = fieldColors,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(16.dp))
            Text("Contraseña", style = MaterialTheme.typography.titleSmall, color = AppColors.TextPrimary)
            Spacer(Modifier.height(6.dp))
            OutlinedTextField(
                value = pass,
                onValueChange = { pass = it },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                colors = fieldColors,
                visualTransformation = if (showPass) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = {
                    TextButton(onClick = { showPass = !showPass }) {
                        Text(if (showPass) "Ocultar" else "Mostrar", color = AppColors.Accent, style = MaterialTheme.typography.labelLarge)
                    }
                },
                modifier = Modifier.fillMaxWidth()
            )
            TextButton(
                onClick = onForgotPassword,
                modifier = Modifier.align(Alignment.End),
                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 6.dp)
            ) {
                Text("¿Olvidaste tu contraseña?", color = AppColors.Accent, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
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
                        .background(AppColors.RojoFondo)
                        .padding(horizontal = 14.dp, vertical = 10.dp)
                )
                Spacer(Modifier.height(10.dp))
            }
            Spacer(Modifier.height(6.dp))
            Button(
                onClick = entrar,
                enabled = !loading,
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = AppColors.Accent,
                    contentColor = AppColors.OnAccent,
                    disabledContainerColor = AppColors.Accent.copy(alpha = 0.55f),
                    disabledContentColor = AppColors.OnAccent
                ),
                modifier = Modifier.fillMaxWidth().heightIn(min = 54.dp)
            ) {
                if (loading) {
                    CircularProgressIndicator(color = AppColors.OnAccent, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(10.dp))
                }
                Text(
                    when {
                        waking -> "Despertando el servidor..."
                        loading -> "Entrando..."
                        else -> "Entrar"
                    },
                    fontWeight = FontWeight.Bold,
                    style = MaterialTheme.typography.titleMedium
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
            // Registro de ciudadanos (repartidores y administradores los da de alta el delegado).
            // La página web es solo para el delegado, así que ahí no se ofrece.
            if (!Plataforma.esPanel) {
                Spacer(Modifier.height(14.dp))
                Text("¿Vives en Las Camelinas y no tienes cuenta?", color = AppColors.TextMuted, style = MaterialTheme.typography.bodyMedium)
                TextButton(onClick = onCreateAccount, contentPadding = PaddingValues(horizontal = 0.dp, vertical = 4.dp)) {
                    Text("Regístrate con tu recibo de predial", color = AppColors.Accent, fontWeight = FontWeight.Bold)
                }
            }
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize().background(AppColors.Background)) {
        val ancha = maxWidth >= 900.dp
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            BarraMarca(onVolver)
            if (ancha) {
                // Computadora: tarjeta dividida, a la izquierda el mensaje en azul y a la derecha el formulario
                Box(
                    Modifier
                        .padding(horizontal = 32.dp, vertical = 32.dp)
                        .widthIn(max = 1180.dp)
                        .fillMaxWidth()
                        .align(Alignment.CenterHorizontally)
                        .clip(RoundedCornerShape(24.dp))
                        .border(1.dp, AppColors.Border, RoundedCornerShape(24.dp))
                ) {
                    // Fondos de las dos mitades (ocupan toda la altura de la tarjeta)
                    Row(Modifier.matchParentSize()) {
                        Box(Modifier.weight(1f).fillMaxHeight().background(AppColors.AccentDark))
                        Box(Modifier.weight(1f).fillMaxHeight().background(AppColors.Surface))
                    }
                    Row(Modifier.fillMaxWidth()) {
                        Column(Modifier.weight(1f).padding(horizontal = 48.dp, vertical = 52.dp)) {
                            MensajePrincipal(MaterialTheme.typography.displayMedium)
                        }
                        Box(Modifier.weight(1f).padding(horizontal = 56.dp, vertical = 52.dp)) {
                            formulario(true)
                        }
                    }
                }
            } else {
                // Teléfono: bloque azul con el mensaje y una ola abajo; el formulario en una tarjeta blanca
                Column(Modifier.fillMaxWidth().background(AppColors.AccentDark).padding(horizontal = 24.dp, vertical = 28.dp)) {
                    MensajePrincipal(MaterialTheme.typography.headlineLarge)
                }
                Ola()
                Column(
                    Modifier
                        .padding(horizontal = 16.dp)
                        .widthIn(max = 520.dp)
                        .fillMaxWidth()
                        .align(Alignment.CenterHorizontally)
                        .clip(RoundedCornerShape(20.dp))
                        .background(AppColors.Surface)
                        .border(1.dp, AppColors.Border, RoundedCornerShape(20.dp))
                        .padding(horizontal = 22.dp, vertical = 26.dp)
                ) {
                    formulario(false)
                }
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

/** Barra blanca de arriba con el logotipo, como en la propuesta. */
@Composable
private fun BarraMarca(onVolver: (() -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth().background(AppColors.Surface).padding(horizontal = 20.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        LogoAquaGo(44.dp)
        Spacer(Modifier.width(12.dp))
        Column {
            Text("AquaGo", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.ExtraBold, color = AppColors.Marca)
            Text("Pipas para Las Camelinas", style = MaterialTheme.typography.bodySmall, color = AppColors.TextMuted)
        }
        Spacer(Modifier.weight(1f))
        BotonTema(AppColors.TextMuted)
        if (onVolver != null) {
            TextButton(onClick = onVolver) { Text("Inicio", color = AppColors.Accent, fontWeight = FontWeight.SemiBold) }
        }
    }
    HorizontalDivider(color = AppColors.Border)
}

/** "Tu pipa de agua, sin vueltas": el mensaje del bloque azul. */
@Composable
private fun MensajePrincipal(estiloTitulo: androidx.compose.ui.text.TextStyle) {
    Text("Tu pipa de agua, sin vueltas", style = estiloTitulo, fontWeight = FontWeight.ExtraBold, color = Color.White)
    Spacer(Modifier.height(14.dp))
    Text(
        "Pide tu pipa, sigue cuándo llega y recibe el aviso en tu correo.",
        style = MaterialTheme.typography.bodyLarge,
        color = Color.White.copy(alpha = 0.88f)
    )
    Spacer(Modifier.height(22.dp))
    listOf(
        "Pides tu pipa desde el teléfono",
        "El delegado la programa con día y hora",
        "Te avisamos cuando va en camino"
    ).forEach { paso ->
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 5.dp)) {
            Box(Modifier.size(22.dp).clip(CircleShape).background(AppColors.AccentLight), contentAlignment = Alignment.Center) {
                Box(Modifier.size(8.dp).clip(CircleShape).background(AppColors.AzulNoche))
            }
            Spacer(Modifier.width(12.dp))
            Text(paso, color = Color.White, style = MaterialTheme.typography.bodyLarge)
        }
    }
}

/** Ola que separa el bloque azul del fondo claro (como la portada de la propuesta). */
@Composable
private fun Ola() {
    Canvas(Modifier.fillMaxWidth().height(36.dp)) {
        val w = size.width
        val h = size.height
        val ola = Path().apply {
            moveTo(0f, 0f)
            lineTo(w, 0f)
            lineTo(w, h * 0.55f)
            cubicTo(w * 0.82f, h * 1.25f, w * 0.68f, h * 0.05f, w * 0.5f, h * 0.55f)
            cubicTo(w * 0.32f, h * 1.05f, w * 0.18f, h * 0.1f, 0f, h * 0.6f)
            close()
        }
        drawPath(ola, AppColors.AccentDark)
    }
    Spacer(Modifier.height(4.dp))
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
