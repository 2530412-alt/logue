package com.logue

import kotlinx.serialization.json.Json
import java.io.File
import java.time.Instant
import java.util.UUID

/** Tamaño máximo de la foto de un pago predial (10 MB). */
const val MAX_FOTO_BYTES = 10 * 1024 * 1024

/**
 * Detecta el tipo de imagen por sus primeros bytes ("magic bytes"), sin confiar en el nombre
 * ni en el Content-Type que manda el cliente. Devuelve `null` si no es JPEG ni PNG.
 */
fun detectImageType(bytes: ByteArray): String? = when {
    bytes.size >= 3 &&
        bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() && bytes[2] == 0xFF.toByte() -> "image/jpeg"
    bytes.size >= 4 &&
        bytes[0] == 0x89.toByte() && bytes[1] == 'P'.code.toByte() &&
        bytes[2] == 'N'.code.toByte() && bytes[3] == 'G'.code.toByte() -> "image/png"
    else -> null
}

private fun extensionFor(type: String) = if (type == "image/png") "png" else "jpg"

/** Huella SHA-256 en hexadecimal (comprobantes repetidos y verificación de respaldos). */
fun huellaDe(bytes: ByteArray): String =
    java.security.MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

/**
 * Guarda en disco las fotos de los pagos prediales: `<id>.jpg|png` con la imagen y `<id>.json`
 * con sus datos. El nombre del archivo lo genera el servidor (un UUID); nunca se usa
 * texto que venga del cliente como parte de una ruta.
 *
 * NOTA: es almacenamiento local de práctica; en un sistema real irían a una base de datos
 * y a un almacenamiento de archivos (por ejemplo S3), con respaldos.
 */
class PagoStore(private val dir: File) {
    private val json = Json { prettyPrint = true }

    init {
        dir.mkdirs()
    }

    fun save(username: String, folio: String, type: String, bytes: ByteArray): PagoPredial {
        val id = UUID.randomUUID().toString()
        val pago = PagoPredial(
            id = id,
            username = username,
            folio = folio,
            fecha = Instant.now().toString(),
            tipo = type,
            tamano = bytes.size.toLong()
        )
        val foto = File(dir, "$id.${extensionFor(type)}").also { it.writeBytes(bytes) }
        val datos = File(dir, "$id.json").also { it.writeText(json.encodeToString(PagoPredial.serializer(), pago)) }
        // La foto primero: así nunca queda en la base un pago sin su imagen.
        BaseDatos.respaldar(foto)
        BaseDatos.respaldar(datos)
        TablasDb.guardarPago(pago)
        return pago
    }

    // ---------------------------------------------------------------------------------------------
    //  Fase 8 (duplicados) y Fase 7 (papelera)
    // ---------------------------------------------------------------------------------------------

    /**
     * Revisa si el comprobante ya se había registrado: el mismo folio (si trae folio) o EXACTAMENTE la misma
     * foto (misma huella SHA-256), aunque la haya subido otra cuenta. Devuelve el mensaje para el usuario o `null`.
     */
    @Synchronized
    fun duplicado(folio: String, bytes: ByteArray): String? {
        val f = folio.trim()
        val todos = listAll()
        if (f.isNotEmpty() && todos.any { it.folio.trim().equals(f, ignoreCase = true) }) {
            return "Ese folio de pago predial ya está registrado"
        }
        val huella = huellaDe(bytes)
        val repetida = todos.any { p ->
            val archivo = File(dir, "${p.id}.${extensionFor(p.tipo)}")
            archivo.isFile && archivo.length() == bytes.size.toLong() && huellaDe(archivo.readBytes()) == huella
        }
        return if (repetida) "Esa foto de comprobante ya se había subido antes" else null
    }

    /** Quita el pago de la lista (la foto se conserva para poder recuperarlo desde la papelera). */
    @Synchronized
    fun remove(id: String, por: String = ""): PagoPredial? {
        val (pago, _) = photo(id) ?: return null
        val meta = File(dir, "${pago.id}.json")
        meta.delete()
        BaseDatos.borrar(meta)
        TablasDb.marcarEliminado("pagos", "id", pago.id, por)
        return pago
    }

    /** Guarda el resultado de la revisión de un pago (automática o del delegado). */
    @Synchronized
    fun actualizar(pago: PagoPredial): Boolean {
        val uuid = runCatching { UUID.fromString(pago.id).toString() }.getOrNull() ?: return false
        val datos = File(dir, "$uuid.json")
        if (!datos.isFile) return false
        datos.writeText(json.encodeToString(PagoPredial.serializer(), pago))
        BaseDatos.respaldar(datos)
        TablasDb.guardarPago(pago)
        return true
    }

    /** Vuelve a poner un pago (papelera o respaldo). `false` si su foto ya no existe. */
    @Synchronized
    fun restaurar(pago: PagoPredial): Boolean {
        val uuid = runCatching { UUID.fromString(pago.id).toString() }.getOrNull() ?: return false
        val foto = File(dir, "$uuid.${extensionFor(pago.tipo)}")
        if (!foto.isFile) return false
        val datos = File(dir, "$uuid.json").also { it.writeText(json.encodeToString(PagoPredial.serializer(), pago)) }
        BaseDatos.respaldar(datos)
        TablasDb.guardarPago(pago)
        return true
    }

    /** Borra la foto para siempre (cuando vence su tiempo en la papelera). */
    @Synchronized
    fun borrarFoto(pago: PagoPredial) {
        val uuid = runCatching { UUID.fromString(pago.id).toString() }.getOrNull() ?: return
        if (File(dir, "$uuid.json").isFile) return // el pago se recuperó: no se toca
        val foto = File(dir, "$uuid.${extensionFor(pago.tipo)}")
        foto.delete()
        BaseDatos.borrar(foto)
    }

    /** Pagos de un usuario, del más reciente al más antiguo. */
    fun list(username: String): List<PagoPredial> = listAll().filter { it.username == username }

    /** Todos los pagos, del más reciente al más antiguo (solo lo consulta el delegado). */
    fun listAll(): List<PagoPredial> =
        (dir.listFiles { f -> f.extension == "json" } ?: emptyArray())
            .mapNotNull { runCatching { json.decodeFromString(PagoPredial.serializer(), it.readText()) }.getOrNull() }
            .sortedByDescending { it.fecha }

    /** Los dos archivos de un pago (foto y datos), para copiarlos a otro equipo. Vacío si el id no existe. */
    fun files(id: String): List<File> {
        val (_, photo) = photo(id) ?: return emptyList()
        return listOf(photo, File(dir, "${photo.nameWithoutExtension}.json"))
    }

    /** Foto de un pago. El id debe ser un UUID válido: así no se puede salir de la carpeta (../). */
    fun photo(id: String): Pair<PagoPredial, File>? {
        val uuid = runCatching { UUID.fromString(id).toString() }.getOrNull() ?: return null
        val metaFile = File(dir, "$uuid.json")
        if (!metaFile.isFile) return null
        val pago = runCatching { json.decodeFromString(PagoPredial.serializer(), metaFile.readText()) }.getOrNull()
            ?: return null
        val file = File(dir, "$uuid.${extensionFor(pago.tipo)}")
        return if (file.isFile) pago to file else null
    }
}
