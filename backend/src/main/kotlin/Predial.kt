package com.logue

import kotlinx.serialization.Serializable
import org.slf4j.LoggerFactory
import java.io.File
import java.util.concurrent.TimeUnit

/*
 * FASE 5 — VALIDACIÓN AUTOMÁTICA DEL PAGO PREDIAL.
 *
 * Cuando el ciudadano sube la foto de su recibo, el servidor le saca el texto (OCR con Tesseract) y busca
 * la fecha de inicio del periodo pagado: «01/01/AAAA» (también «1/01/AAAA», «01-01-AAAA», «01/ENE/AAAA» o
 * «1 de enero de AAAA»).
 *   - Si la encuentra y el año no es futuro: el pago queda APROBADO para ese año, sin que el delegado intervenga.
 *   - Si no la encuentra, el texto no se pudo leer o el año es futuro: queda EN_REVISION y se avisa al delegado.
 * El predial es anual: un ciudadano está al corriente solo si tiene aprobado el año actual. Si lo último que
 * pagó fue 2024, en 2026 debe 2 años.
 */

object EstadoPago {
    const val EN_REVISION = "EN_REVISION"
    const val APROBADO = "APROBADO"
    const val RECHAZADO = "RECHAZADO"
}

/** Saca el texto de la foto de un recibo. `null` si no se pudo (sin OCR instalado, foto ilegible...). */
fun interface LectorRecibos {
    fun leerTexto(foto: ByteArray, tipo: String): String?
}

/**
 * OCR con el programa `tesseract` (se instala en la imagen de Docker con el idioma español).
 * Variables de entorno opcionales: TESSERACT_CMD (ruta del programa) y TESSERACT_LANG (por omisión "spa").
 */
class LectorTesseract(
    private val comando: String = System.getenv("TESSERACT_CMD") ?: "tesseract",
    private val idioma: String = System.getenv("TESSERACT_LANG") ?: "spa",
    private val segundos: Long = 60
) : LectorRecibos {
    private val log = LoggerFactory.getLogger("Predial")

    override fun leerTexto(foto: ByteArray, tipo: String): String? {
        val preparada = prepararImagen(foto)
        val archivo = File.createTempFile("recibo", if (preparada != null || tipo == "image/png") ".png" else ".jpg")
        return try {
            archivo.writeBytes(preparada ?: foto)
            // --psm 1: detecta solo si la foto está girada
            val pb = ProcessBuilder(comando, archivo.absolutePath, "stdout", "-l", idioma, "--psm", "1")
                .redirectError(ProcessBuilder.Redirect.DISCARD)
            // Un solo hilo: el servidor gratuito tiene poca memoria y CPU
            pb.environment()["OMP_THREAD_LIMIT"] = "1"
            val p = pb.start()
            if (!p.waitFor(segundos, TimeUnit.SECONDS)) {
                p.destroyForcibly()
                log.warn("El OCR tardó más de $segundos s y se canceló")
                return null
            }
            val texto = p.inputStream.bufferedReader(Charsets.UTF_8).readText()
            if (p.exitValue() != 0) null else texto.trim().ifEmpty { null }
        } catch (e: Exception) {
            log.warn("No se pudo usar el OCR ($comando): ${e.message}")
            null
        } finally {
            archivo.delete()
        }
    }
}

/**
 * Las fotos del teléfono son muy grandes (12 MP o más): leerlas así tarda y gasta mucha memoria.
 * Se reducen a 2,200 pixeles de ancho como máximo y se pasan a gris. `null` si no se pudo (se usa la original).
 */
private fun prepararImagen(foto: ByteArray): ByteArray? = try {
    val original = javax.imageio.ImageIO.read(foto.inputStream())
    if (original == null) {
        null
    } else {
        val escala = minOf(1.0, 2_200.0 / maxOf(original.width, original.height))
        val ancho = (original.width * escala).toInt().coerceAtLeast(1)
        val alto = (original.height * escala).toInt().coerceAtLeast(1)
        val gris = java.awt.image.BufferedImage(ancho, alto, java.awt.image.BufferedImage.TYPE_BYTE_GRAY)
        val g = gris.createGraphics()
        g.setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION, java.awt.RenderingHints.VALUE_INTERPOLATION_BILINEAR)
        g.drawImage(original, 0, 0, ancho, alto, null)
        g.dispose()
        val salida = java.io.ByteArrayOutputStream()
        javax.imageio.ImageIO.write(gris, "png", salida)
        salida.toByteArray()
    }
} catch (e: Exception) {
    null
}

/** Resultado de leer el recibo: el año pagado (si se reconoció) y la explicación. */
data class AnalisisRecibo(val anio: Int?, val motivo: String)

private val FECHA_NUMERICA = Regex("""(?<!\d)0?1\s*[/\-.]\s*0?1\s*[/\-.]\s*((?:19|20)\d{2})(?!\d)""")
private val FECHA_MES_CORTO = Regex("""(?<!\d)0?1\s*[/\-.\s]\s*ene(?:r[o0])?\.?\s*[/\-.\s]\s*(?:del?\s+)?((?:19|20)\d{2})(?!\d)""", RegexOption.IGNORE_CASE)
private val FECHA_TEXTO = Regex("""(?<!\d)1\s*(?:°|º|ro\.?)?\s*de\s+ener[o0]\s+(?:de|del)\s+((?:19|20)\d{2})(?!\d)""", RegexOption.IGNORE_CASE)

/**
 * Busca en el texto del recibo la fecha 1 de enero de algún año. El OCR suele confundir la O con el 0 y la
 * l con el 1, así que se corrigen antes de buscar. Si hay varias fechas válidas se toma el año más reciente.
 */
fun analizarRecibo(texto: String?, anioActual: Int): AnalisisRecibo {
    if (texto.isNullOrBlank()) return AnalisisRecibo(null, "No se pudo leer texto en la foto del recibo")
    val corregido = texto.replace(Regex("[Oo](?=\\s*[/\\-.]|\\d)|(?<=[/\\-.\\d])[Oo]"), "0")
        .replace(Regex("[lI|](?=\\s*[/\\-.]\\s*\\d|\\d)"), "1")
    val anios = (FECHA_NUMERICA.findAll(corregido) + FECHA_MES_CORTO.findAll(corregido) + FECHA_TEXTO.findAll(corregido))
        .map { it.groupValues[1].toInt() }
        .toList()
    if (anios.isEmpty()) return AnalisisRecibo(null, "No se encontró la fecha «01/01/año» del periodo pagado")
    val validos = anios.filter { it in (anioActual - 30)..anioActual }
    if (validos.isEmpty()) {
        val futuro = anios.filter { it > anioActual }.minOrNull()
        return AnalisisRecibo(
            null,
            if (futuro != null) "El recibo dice 01/01/$futuro: ese año todavía no empieza" else "El año del recibo no es válido"
        )
    }
    val anio = validos.max()
    return AnalisisRecibo(anio, "Se leyó «pagado desde el 01/01/$anio» en el recibo")
}

/** Situación del predial de un ciudadano. */
@Serializable
data class EstadoPredial(
    val username: String,
    val nombre: String = "",
    val calle: String = "",
    val anioActual: Int,
    /** Último año con pago aprobado, o `null` si nunca ha tenido uno. */
    val ultimoAnio: Int? = null,
    /** Años que debe (0 = al corriente); `null` si no hay ningún pago aprobado. */
    val aniosAdeudo: Int? = null,
    val alCorriente: Boolean = false,
    /** Comprobantes suyos esperando al delegado. */
    val enRevision: Int = 0
)

/** Cuerpo de `POST /pagos-prediales/{id}/revision` (el delegado decide un comprobante que no se pudo leer). */
@Serializable
data class RevisionPago(val estado: String, val anio: Int? = null, val motivo: String? = null)

/** Años de adeudo: si lo último pagado fue 2024, en 2026 debe 2. */
fun aniosDeAdeudo(ultimoAnio: Int?, anioActual: Int): Int? = ultimoAnio?.let { (anioActual - it).coerceAtLeast(0) }
