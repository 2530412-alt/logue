package com.logue.frontend

import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState

/** Aplicación de escritorio del delegado: abre el mismo panel que la web en una ventana. */
fun main() {
    PlataformaEscritorio.iniciar()
    application {
        Window(
            onCloseRequest = ::exitApplication,
            title = "AquaGo · Panel del delegado",
            state = rememberWindowState(width = 1280.dp, height = 820.dp)
        ) {
            App()
        }
    }
}
