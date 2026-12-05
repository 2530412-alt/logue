package com.logue.frontend

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json

/** Pantallas que se ven antes de iniciar sesión. */
enum class AuthScreen { PORTADA, LOGIN, REGISTER, RECOVER_PASSWORD }

/**
 * Guarda la sesión como texto JSON en el estado que Android conserva al girar el teléfono o
 * cambiar el tamaño de letra. Con `remember` normal, esos cambios cerraban la sesión (USR-19).
 */
private val SessionSaver = Saver<LoginResponse?, String>(
    save = { session -> session?.let { Json.encodeToString(LoginResponse.serializer(), it) } ?: "" },
    restore = { text -> if (text.isEmpty()) null else Json.decodeFromString(LoginResponse.serializer(), text) }
)

private val AuthScreenSaver = Saver<AuthScreen, String>(save = { it.name }, restore = { AuthScreen.valueOf(it) })

/** Pantallas a las que se llega desde la pantalla principal de cada rol. */
enum class SubScreen { HOME, PAGO_PREDIAL, PAGOS, PERFIL, PEDIR_PIPA, AVISOS }

private val SubScreenSaver = Saver<SubScreen, String>(save = { it.name }, restore = { SubScreen.valueOf(it) })

/**
 * Ancho máximo del contenido (ADM-07). En el teléfono ocupa todo el ancho; en el navegador de una
 * computadora se centra en lugar de estirarse por toda la pantalla.
 */
private val ANCHO_MAXIMO_CONTENIDO = 1080.dp

/**
 * Raíz de la app. Mantiene la sesión:
 * sin sesión -> LoginScreen (o Crear cuenta / Recuperar contraseña);
 * con sesión -> pantalla según el rol.
 */
@Composable
fun App() {
    AquaGoTheme {
        // La sesión también se guarda en el teléfono (Offline) para poder abrir la app sin señal;
        // se descarta sola cuando vence el token (12 h).
        var session by rememberSaveable(stateSaver = SessionSaver) { mutableStateOf(Offline.sesionGuardada()) }
        var authScreen by rememberSaveable(stateSaver = AuthScreenSaver) { mutableStateOf(if (Plataforma.iniciarEnLogin) AuthScreen.LOGIN else AuthScreen.PORTADA) }
        var sub by rememberSaveable(stateSaver = SubScreenSaver) { mutableStateOf(SubScreen.HOME) }
        var loginMessage by remember { mutableStateOf<String?>(null) }
        var avisoCiudadano by remember { mutableStateOf<AvisoPantalla?>(null) }
        val logout = {
            Offline.borrarSesion()
            session = null
            authScreen = AuthScreen.LOGIN
            sub = SubScreen.HOME
        }
        // El servidor respondió 401: el token venció (dura 12 h). Se regresa al login con un aviso.
        val sessionExpired = {
            loginMessage = "Tu sesión expiró. Inicia sesión de nuevo"
            logout()
        }
        val backToLogin = { authScreen = AuthScreen.LOGIN }
        val current = session
        val scope = rememberCoroutineScope()
        // Con sesión: se guardan los parámetros de las pipas y se registra el teléfono para las notificaciones push
        LaunchedEffect(current?.token) {
            val s = current ?: return@LaunchedEffect
            obtenerParametros(s.token)
            Plataforma.obtenerTokenPush?.invoke { tokenPush -> scope.launch { registrarTokenPush(s.token, tokenPush) } }
        }

        Surface(
            modifier = Modifier.fillMaxSize(),
            color = AppColors.Background,
            contentColor = AppColors.TextPrimary
        ) {
            Box(Modifier.fillMaxSize().safeDrawingPadding(), contentAlignment = Alignment.TopCenter) {
                // El panel web del delegado usa toda la pantalla (menú lateral + contenido)
                val anchoMaximo = if (Plataforma.esPanel && current?.role == Roles.ADMIN && sub == SubScreen.HOME) 1600.dp else ANCHO_MAXIMO_CONTENIDO
                Box(Modifier.widthIn(max = anchoMaximo).fillMaxSize()) {
                    if (current == null) {
                        when (authScreen) {
                            // Portada con la pipa (como la de la propuesta web)
                            AuthScreen.PORTADA -> PortadaScreen(
                                onRegistrarme = { authScreen = AuthScreen.REGISTER },
                                onEntrar = { authScreen = AuthScreen.LOGIN }
                            )
                            AuthScreen.LOGIN -> LoginScreen(
                                onLoggedIn = {
                                    loginMessage = null
                                    Offline.guardarSesion(it)
                                    session = it
                                },
                                onCreateAccount = { authScreen = AuthScreen.REGISTER },
                                onForgotPassword = { authScreen = AuthScreen.RECOVER_PASSWORD },
                                initialMessage = loginMessage,
                                onVolver = { authScreen = AuthScreen.PORTADA }
                            )
                            AuthScreen.REGISTER -> RegisterScreen(
                                onBack = backToLogin,
                                // Punto 15: si la cuenta quedó activa, entra directo a la app
                                onLoggedIn = {
                                    loginMessage = null
                                    Offline.guardarSesion(it)
                                    session = it
                                }
                            )
                            AuthScreen.RECOVER_PASSWORD -> RecoverPasswordScreen(onBack = backToLogin)
                        }
                    } else {
                        val home = { sub = SubScreen.HOME }
                        when {
                            current.role !in setOf(Roles.CIUDADANO, Roles.OPERADOR, Roles.ADMIN) ->
                                UnknownRoleScreen(current.role, logout)
                            // El delegado no tiene app de teléfono: usa el panel web
                            current.role == Roles.ADMIN && Plataforma.esAppMovil ->
                                AdminSoloWebScreen(current, logout)
                            // Y la página web es solo para el delegado
                            current.role != Roles.ADMIN && Plataforma.esPanel ->
                                SoloDelegadoWebScreen(current, logout)
                            sub == SubScreen.PEDIR_PIPA && current.role == Roles.CIUDADANO ->
                                PedirPipaScreen(
                                    current,
                                    onBack = home,
                                    onEnviada = { avisoCiudadano = it; sub = SubScreen.HOME },
                                    onSessionExpired = sessionExpired
                                )
                            sub == SubScreen.AVISOS ->
                                AvisosScreen(current, onBack = home, onSessionExpired = sessionExpired)
                            sub == SubScreen.PERFIL ->
                                PerfilScreen(current, onBack = home, onSessionExpired = sessionExpired)
                            sub == SubScreen.PAGOS ->
                                PagosPredialesScreen(
                                    current, onBack = home, onSessionExpired = sessionExpired,
                                    onRegistrar = if (current.role == Roles.CIUDADANO) ({ sub = SubScreen.PAGO_PREDIAL }) else null
                                )
                            sub == SubScreen.PAGO_PREDIAL && current.role == Roles.CIUDADANO ->
                                PagoPredialScreen(current, onBack = { sub = SubScreen.PAGOS }, onSessionExpired = sessionExpired)
                            current.role == Roles.CIUDADANO -> CiudadanoScreen(
                                current, logout,
                                onPagoPredial = { sub = SubScreen.PAGO_PREDIAL },
                                onHistorialPagos = { sub = SubScreen.PAGOS },
                                onPerfil = { sub = SubScreen.PERFIL },
                                onSessionExpired = sessionExpired,
                                onPedirPipa = { sub = SubScreen.PEDIR_PIPA },
                                onAvisos = { sub = SubScreen.AVISOS },
                                avisoInicial = avisoCiudadano,
                                onAvisoVisto = { avisoCiudadano = null }
                            )
                            current.role == Roles.OPERADOR -> OperadorScreen(
                                current, logout,
                                onPerfil = { sub = SubScreen.PERFIL },
                                onSessionExpired = sessionExpired
                            )
                            // Panel web del delegado (PanelDelegado.kt)
                            else -> PanelDelegado(
                                current, logout,
                                onPerfil = { sub = SubScreen.PERFIL },
                                onComprobantes = { sub = SubScreen.PAGOS },
                                onSessionExpired = sessionExpired
                            )
                        }
                    }
                }
            }
        }
    }
}
