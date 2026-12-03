package com.logue

import org.slf4j.LoggerFactory
import java.io.File
import java.net.URI
import java.net.URLDecoder
import java.sql.Connection
import java.sql.DriverManager

/**
 * BASE DE DATOS (Postgres): para que nada se borre cuando Render se duerme o se redespliega.
 *
 * El servidor sigue trabajando con sus archivos de siempre (users.json, solicitudes.json,
 * sync_operaciones.json y las fotos de los pagos), pero cada vez que escribe uno guarda también una
 * copia en la tabla `archivos` de Postgres. Al arrancar, antes de cargar nada, baja esas copias a la
 * carpeta de datos. Así las cuentas, solicitudes, citas y pagos sobreviven a cualquier reinicio.
 *
 * Se activa solo si existe la variable de entorno DATABASE_URL, con cualquiera de estos formatos:
 *   postgresql://usuario:contraseña@servidor/basededatos?sslmode=require   (Neon, Render, Supabase)
 *   jdbc:postgresql://servidor:5432/basededatos?user=...&password=...
 * Sin la variable (en la computadora y en las pruebas) no hace nada y todo queda como antes.
 */
object BaseDatos {
    private val log = LoggerFactory.getLogger("BaseDatos")
    private var url: String? = null
    private var conexion: Connection? = null

    val activa: Boolean get() = url != null

    /** Dirección JDBC de la base (la usan las tablas de la Fase 2, [TablasDb]). `null` si no hay DATABASE_URL. */
    val jdbcUrl: String? get() = url

    /** Conecta con la base, crea la tabla si falta y baja los archivos guardados. Se llama una vez en `main`. */
    @Synchronized
    fun iniciar(env: Map<String, String> = System.getenv()) {
        val texto = env["DATABASE_URL"]?.trim()?.takeIf { it.isNotEmpty() } ?: run {
            log.info("Sin DATABASE_URL: los datos solo se guardan en disco")
            return
        }
        url = aJdbc(texto)
        conectar().createStatement().use {
            it.execute(
                "CREATE TABLE IF NOT EXISTS archivos (" +
                    "ruta TEXT PRIMARY KEY, contenido BYTEA NOT NULL, actualizado TIMESTAMPTZ NOT NULL DEFAULT now())"
            )
        }
        val n = restaurar()
        log.info("Base de datos conectada: $n archivo(s) restaurado(s)")
    }

    /** Guarda en la base la versión actual de [archivo]. No hace nada si la base no está activa. */
    fun respaldar(archivo: File) {
        if (!activa) return
        val ruta = rutaDe(archivo) ?: return
        val bytes = runCatching { archivo.readBytes() }.getOrElse { return }
        conReintento {
            it.prepareStatement(
                "INSERT INTO archivos (ruta, contenido, actualizado) VALUES (?, ?, now()) " +
                    "ON CONFLICT (ruta) DO UPDATE SET contenido = EXCLUDED.contenido, actualizado = now()"
            ).use { st ->
                st.setString(1, ruta)
                st.setBytes(2, bytes)
                st.executeUpdate()
            }
        } ?: log.error("No se pudo guardar $ruta en la base de datos")
    }

    /** Quita de la base la copia de [archivo] (respaldos vencidos, papelera vencida). */
    fun borrar(archivo: File) {
        if (!activa) return
        val ruta = rutaDe(archivo) ?: return
        conReintento {
            it.prepareStatement("DELETE FROM archivos WHERE ruta = ?").use { st ->
                st.setString(1, ruta)
                st.executeUpdate()
            }
        } ?: log.error("No se pudo borrar $ruta de la base de datos")
    }

    /** Baja todos los archivos de la base a su carpeta. Devuelve cuántos restauró. */
    @Synchronized
    fun restaurar(): Int {
        if (!activa) return 0
        var n = 0
        conectar().createStatement().use { st ->
            st.executeQuery("SELECT ruta, contenido FROM archivos").use { rs ->
                while (rs.next()) {
                    val destino = archivoDe(rs.getString(1)) ?: continue
                    destino.parentFile?.mkdirs()
                    destino.writeBytes(rs.getBytes(2))
                    n++
                }
            }
        }
        return n
    }

    /** Solo para las pruebas: apaga la base y cierra la conexión. */
    @Synchronized
    fun detener() {
        runCatching { conexion?.close() }
        conexion = null
        url = null
    }

    // ---- Rutas: "datos/users.json" o "pagos/<uuid>.jpg". Nunca se sale de esas dos carpetas. ----

    private fun pagosDir(): File = File(System.getenv("PAGOS_DIR") ?: "uploads/pagos").absoluteFile.normalize()
    private fun datosDir(): File = dataDir().absoluteFile.normalize()

    internal fun rutaDe(archivo: File): String? {
        val f = archivo.absoluteFile.normalize()
        // Primero la carpeta de pagos: por defecto está dentro de la de datos (uploads/pagos).
        for ((prefijo, dir) in listOf("pagos" to pagosDir(), "datos" to datosDir())) {
            if (f.toPath().startsWith(dir.toPath())) {
                return prefijo + "/" + dir.toPath().relativize(f.toPath()).toString().replace('\\', '/')
            }
        }
        return null
    }

    internal fun archivoDe(ruta: String): File? {
        val (prefijo, resto) = ruta.split('/', limit = 2).takeIf { it.size == 2 } ?: return null
        val dir = when (prefijo) { "pagos" -> pagosDir(); "datos" -> datosDir(); else -> return null }
        val destino = File(dir, resto).absoluteFile.normalize()
        return if (destino.toPath().startsWith(dir.toPath())) destino else null
    }

    // ---- Conexión ----

    @Synchronized
    private fun conectar(): Connection {
        conexion?.let { if (runCatching { it.isValid(3) }.getOrDefault(false)) return it }
        runCatching { conexion?.close() }
        // En el .jar "gordo" el registro automático del driver puede perderse: se carga a mano.
        Class.forName("org.postgresql.Driver")
        return DriverManager.getConnection(url ?: error("Base de datos no activa")).also { conexion = it }
    }

    /** Neon y Render cierran las conexiones inactivas: si falla, reconecta y vuelve a intentar una vez. */
    @Synchronized
    private fun <T> conReintento(bloque: (Connection) -> T): T? {
        repeat(2) { intento ->
            try {
                return bloque(conectar())
            } catch (e: Exception) {
                log.warn("Fallo con la base de datos (intento ${intento + 1}): ${e.message}")
                runCatching { conexion?.close() }
                conexion = null
            }
        }
        return null
    }

    /** Convierte "postgresql://u:p@host:puerto/db?sslmode=require" al formato JDBC. */
    internal fun aJdbc(texto: String): String {
        if (texto.startsWith("jdbc:")) return texto
        val uri = URI(texto.replaceFirst(Regex("^postgres(ql)?://"), "http://"))
        val params = mutableListOf<String>()
        uri.rawUserInfo?.let { info ->
            val partes = info.split(':', limit = 2)
            params += "user=" + URLDecoder.decode(partes[0], Charsets.UTF_8)
            if (partes.size == 2) params += "password=" + URLDecoder.decode(partes[1], Charsets.UTF_8)
        }
        val consulta = uri.rawQuery?.split('&')?.filter { it.isNotBlank() && !it.startsWith("channel_binding") }.orEmpty()
        params += consulta
        if (consulta.none { it.startsWith("sslmode") } && uri.host != "localhost" && uri.host != "127.0.0.1") {
            params += "sslmode=require"
        }
        val puerto = if (uri.port > 0) ":${uri.port}" else ""
        return "jdbc:postgresql://${uri.host}$puerto${uri.rawPath}" +
            (if (params.isEmpty()) "" else "?" + params.joinToString("&") { p ->
                val (k, v) = p.split('=', limit = 2).let { it[0] to it.getOrElse(1) { "" } }
                k + "=" + java.net.URLEncoder.encode(v, Charsets.UTF_8)
            })
    }
}
