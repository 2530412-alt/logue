package com.logue.frontend

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect

// En la computadora no hay cámara ni huella: el delegado revisa los comprobantes que suben los ciudadanos.

actual val isCameraSupported: Boolean = false

@Composable
actual fun CameraCaptureScreen(onPhoto: (ByteArray) -> Unit, onClose: () -> Unit) {
    // No debería llegar aquí (la pantalla no ofrece el botón), pero por si acaso se cierra sola
    LaunchedEffect(Unit) { onClose() }
}

@Composable
actual fun rememberBiometricAuth(): BiometricAuth = UnsupportedBiometricAuth
