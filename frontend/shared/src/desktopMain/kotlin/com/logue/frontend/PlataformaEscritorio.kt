package com.logue.frontend

import java.awt.Desktop
import java.awt.SystemTray
import java.awt.Toolkit
import java.awt.TrayIcon
import java.io.File
import java.net.URI
import java.net.URLEncoder
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.prefs.Preferences

/**
 * APLICACIÓN DE ESCRITORIO DEL DELEGADO (SRS: RI-011, RF-027, RNF-B-001; defecto DEF-01).
 *
 * Es la misma app de Kotlin Multiplatform que la web y el teléfono, compilada para la computadora
 * (Windows, macOS o Linux). Habla con la misma API y, por lo tanto, con la misma base de datos
 * Postgres: lo que el delegado cambia aquí se ve en la web y en la app del teléfono, y al revés.
 *
 * Conecta los ganchos de [Plataforma] con la computadora: preferencias del usuario para guardar la
 * sesión, fecha local, avisos en la bandeja del sistema, mapas y reportes en el navegador.
 */
object PlataformaEscritorio {
    private val prefs: Preferences = Preferences.userRoot().node("aquago")
    private var icono: TrayIcon? = null

    fun iniciar() {
        Plataforma.esEscritorio = true
        Plataforma.almacen = object : AlmacenLocal {
            override fun leer(clave: String): String? = prefs.get(clave, null)
            override fun guardar(clave: String, valor: String) { prefs.put(clave, valor); runCatching { prefs.flush() } }
            override fun borrar(clave: String) { prefs.remove(clave); runCatching { prefs.flush() } }
        }
        Plataforma.fechaLocal = { dias -> LocalDate.now().plusDays(dias.toLong()).toString() }
        Plataforma.fechaHoraLocal = { LocalDateTime.now().format(DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm")) }
        Plataforma.notificar = { titulo, texto -> notificar(titulo, texto) }
        Plataforma.abrirMapa = { direccion ->
            abrir("https://www.google.com/maps/search/?api=1&query=" + URLEncoder.encode(direccion, Charsets.UTF_8))
        }
        // Reporte CSV: se guarda en la carpeta Descargas y se abre
        Plataforma.descargarTexto = { nombre, contenido ->
            val carpeta = File(System.getProperty("user.home"), "Downloads").takeIf { it.isDirectory }
                ?: File(System.getProperty("user.home"))
            val archivo = File(carpeta, nombre)
            archivo.writeText("﻿" + contenido, Charsets.UTF_8) // con BOM para que Excel lea los acentos
            notificar("Reporte guardado", archivo.absolutePath)
            runCatching { Desktop.getDesktop().open(archivo) }
        }
        // Reporte imprimible: se abre en el navegador, que ya tiene el diálogo de impresión
        Plataforma.imprimirHtml = { html ->
            val archivo = File.createTempFile("aquago_reporte_", ".html")
            archivo.writeText(html, Charsets.UTF_8)
            abrir(archivo.toURI().toString())
        }
    }

    private fun abrir(direccion: String) {
        runCatching { if (Desktop.isDesktopSupported()) Desktop.getDesktop().browse(URI(direccion)) }
    }

    /** Aviso en la bandeja del sistema (esquina de la pantalla). Si no hay bandeja, no hace nada. */
    private fun notificar(titulo: String, texto: String) {
        runCatching {
            if (!SystemTray.isSupported()) return
            val tray = icono ?: TrayIcon(Toolkit.getDefaultToolkit().createImage(ByteArray(0)), "AquaGo").also {
                it.isImageAutoSize = true
                SystemTray.getSystemTray().add(it)
                icono = it
            }
            tray.displayMessage(titulo, texto, TrayIcon.MessageType.INFO)
        }
    }
}
