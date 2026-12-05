package com.logue.frontend

import kotlin.time.Clock
import kotlin.time.ExperimentalTime

/*
 * Servicios del teléfono que necesita el modo sin conexión de AquaGo.
 *
 * Se resolvió con "ganchos" (variables con un valor por defecto) en lugar de expect/actual porque el
 * proyecto también compila para iOS, JS y Wasm: esas plataformas siguen funcionando con los valores
 * por defecto (memoria, sin notificaciones) y solo Android los reemplaza al arrancar
 * (PlataformaAndroid.iniciar, llamado desde MainActivity y desde el trabajo de sincronización).
 */

/** Almacenamiento de texto clave-valor que sobrevive al cerrar la app (en Android: SharedPreferences). */
interface AlmacenLocal {
    fun leer(clave: String): String?
    fun guardar(clave: String, valor: String)
    fun borrar(clave: String)
}

/** Por defecto (web / iOS / pruebas): solo en memoria. */
class AlmacenEnMemoria : AlmacenLocal {
    private val datos = mutableMapOf<String, String>()
    override fun leer(clave: String) = datos[clave]
    override fun guardar(clave: String, valor: String) { datos[clave] = valor }
    override fun borrar(clave: String) { datos.remove(clave) }
}

object Plataforma {
    /** Dónde se guardan la sesión, las listas descargadas y la cola de cambios pendientes. */
    var almacen: AlmacenLocal = AlmacenEnMemoria()

    /** `true` si el teléfono tiene red. Solo informa a la pantalla; quien decide es la respuesta del servidor. */
    var hayConexion: () -> Boolean = { true }

    /** Muestra una notificación local (título, texto). */
    var notificar: (String, String) -> Unit = { _, _ -> }

    /** Pide al sistema que suba los cambios pendientes en cuanto haya conexión (Android: WorkManager). */
    var programarSincronizacion: () -> Unit = {}

    /** Abre la dirección en la app de mapas. */
    var abrirMapa: (String) -> Unit = {}

    /** Fecha local `AAAA-MM-DD` dentro de [dias] días (0 = hoy). Por defecto usa UTC. */
    var fechaLocal: (Int) -> String = { dias -> fechaUtc(dias) }

    /** `true` en la app de teléfono: ahí el delegado no tiene acceso (su panel es la página web). */
    var esAppMovil: Boolean = false

    /** `true` en la aplicación de escritorio (PlataformaEscritorio): como la web, es solo para el delegado. */
    var esEscritorio: Boolean = false

    /** Web o escritorio: el panel del delegado. */
    val esPanel: Boolean get() = esWeb || esEscritorio

    // ---------------- Solo página web (WebPlataforma.kt en jsMain y wasmJsMain) ----------------

    /** `true` en el navegador: la página web es solo para el delegado. */
    var esWeb: Boolean = false

    /**
     * `true` cuando la portada ya se mostró en HTML (index.html) y el delegado presionó «Entrar al panel»:
     * la app abre directo en el inicio de sesión en lugar de repetir la portada.
     */
    var iniciarEnLogin: Boolean = false

    /** Muestra el botón «Iniciar sesión con Google» (Google Identity Services); llama al callback con el ID token. */
    var botonGoogle: ((clientId: String, alEntrar: (String) -> Unit) -> Unit)? = null

    /** Muestra la casilla «No soy un robot» (reCAPTCHA v2); llama al callback con la respuesta ("" si venció). */
    var casillaCaptcha: ((claveSitio: String, alResponder: (String) -> Unit) -> Unit)? = null

    /** Vuelve a mostrar el captcha sin marcar (cada respuesta sirve una sola vez). */
    var reiniciarCaptcha: () -> Unit = {}

    /**
     * Coloca un elemento HTML (el botón de Google o el captcha) encima del lugar que le reservó la
     * pantalla de Compose. [x], [y], [ancho] y [alto] están en pixeles del lienzo.
     */
    var ubicarElementoWeb: (id: String, x: Float, y: Float, ancho: Float, alto: Float, visible: Boolean) -> Unit = { _, _, _, _, _, _ -> }

    /** Descarga un archivo de texto (CSV del reporte). `null` donde no se puede. */
    var descargarTexto: ((nombre: String, contenido: String) -> Unit)? = null

    /**
     * Punto 17 (solo teléfono): ubicación GPS actual. Pide el permiso si hace falta y llama a [alTener]
     * con (latitud, longitud), o con `null` si no se pudo. El GPS funciona también sin datos móviles.
     */
    var obtenerUbicacion: ((alTener: (Pair<Double, Double>?) -> Unit) -> Unit)? = null

    /**
     * Solo página web: mapa real (OpenStreetMap / satélite) encima del lienzo, en el hueco de un ZonaWeb.
     * [datos] es el JSON de las calles con su semáforo; [alElegir] recibe la calle que se tocó.
     */
    var mapaWeb: ((id: String, datos: String, alElegir: (String) -> Unit) -> Unit)? = null

    /** Abre el diálogo de impresión con un reporte en HTML (web). `null` donde no se puede. */
    var imprimirHtml: ((html: String) -> Unit)? = null

    /**
     * Notificaciones push (solo Android con Firebase configurado): entrega el token del teléfono para que
     * el servidor le mande avisos aunque la app esté cerrada. `null` donde no hay push.
     */
    var obtenerTokenPush: ((alTener: (String) -> Unit) -> Unit)? = null

    /** Fecha y hora local para el encabezado de los reportes («27/11/2026 21:40»). */
    var fechaHoraLocal: () -> String = { formatDia(fechaUtc(0)) }
}

@OptIn(ExperimentalTime::class)
fun ahoraMs(): Long = Clock.System.now().toEpochMilliseconds()

/** Fecha y hora actual en formato ISO-8601 (UTC), la que espera el servidor en `creadaEn` / `actualizadoEn`. */
@OptIn(ExperimentalTime::class)
fun ahoraIso(): String = Clock.System.now().toString()

/** `AAAA-MM-DD` en UTC, [dias] días después de hoy (algoritmo de días civiles, sin bibliotecas extra). */
internal fun fechaUtc(dias: Int): String {
    val z = ahoraMs() / 86_400_000L + dias + 719_468L
    val era = (if (z >= 0) z else z - 146_096) / 146_097
    val doe = z - era * 146_097
    val yoe = (doe - doe / 1_460 + doe / 36_524 - doe / 146_096) / 365
    val doy = doe - (365 * yoe + yoe / 4 - yoe / 100)
    val mp = (5 * doy + 2) / 153
    val d = doy - (153 * mp + 2) / 5 + 1
    val m = if (mp < 10) mp + 3 else mp - 9
    val y = yoe + era * 400 + if (m <= 2) 1 else 0
    return "$y-${m.toString().padStart(2, '0')}-${d.toString().padStart(2, '0')}"
}
