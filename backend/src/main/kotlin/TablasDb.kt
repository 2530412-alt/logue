package com.logue

import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import org.slf4j.LoggerFactory
import java.io.File
import java.sql.Connection
import java.sql.DriverManager
import java.sql.ResultSet
import java.sql.Types
import java.text.Normalizer

/**
 * FASE 2 — TABLAS REALES EN POSTGRES.
 *
 * Antes, el servidor guardaba cada lista completa (usuarios, solicitudes, pagos) como un archivo JSON y
 * [BaseDatos] copiaba ese archivo a una sola tabla `archivos`. Funciona, pero no permite relaciones,
 * restricciones UNIQUE, transacciones, papelera ni restauración selectiva (lo que piden las fases 3 a 12).
 *
 * Ahora cada cosa vive en su tabla:
 *
 *   calles        — las zonas de Las Camelinas (una calle = una zona); la geometría para el mapa llega en la Fase 4.
 *   usuarios      — una fila por cuenta, ligada a su calle.
 *   solicitudes   — una fila por pipa pedida, ligada al ciudadano y a la calle.
 *   pagos         — una fila por recibo predial subido (la foto sigue en `archivos`).
 *   esquema_version — qué migraciones ya se aplicaron.
 *
 * MIGRACIÓN SIN PERDER DATOS. La primera vez que el servidor arranca con esta versión:
 *   1. copia la tabla `archivos` completa a `respaldo_migracion` (respaldo de cómo estaba todo);
 *   2. pasa usuarios, solicitudes y pagos a sus tablas y crea las calles a partir de los domicilios,
 *      TODO EN UNA SOLA TRANSACCIÓN: si algo falla, no se cambia nada y el servidor sigue con los archivos;
 *   3. anota la versión 2 en `esquema_version` para no volver a migrar.
 *
 * Durante la transición se siguen escribiendo también los archivos JSON (y su copia en `archivos`):
 * así siempre hay un camino de regreso.
 *
 * Sin DATABASE_URL (computadora, pruebas) no hace nada: todo funciona como antes.
 */
object TablasDb {
    private val log = LoggerFactory.getLogger("TablasDb")
    private const val VERSION = 2

    /** Versión 3: catálogo oficial de calles de Las Camelinas (con su trazo para el mapa). */
    private const val VERSION_CALLES = 3
    private var url: String? = null
    private var conexion: Connection? = null

    /** `true` cuando las tablas están listas y son la fuente de los datos. */
    @Volatile
    var activa: Boolean = false
        private set

    /**
     * Prepara las tablas y, si hace falta, migra los datos. Se llama en `main` después de [BaseDatos.iniciar].
     * Las fuentes se pueden cambiar en las pruebas.
     */
    @Synchronized
    fun iniciar(
        jdbcUrl: String? = BaseDatos.jdbcUrl,
        usuariosActuales: () -> List<User> = ::usuariosDeArchivos,
        solicitudesActuales: () -> List<Solicitud> = ::solicitudesDeArchivo,
        pagosActuales: () -> List<PagoPredial> = { defaultPagoStore().listAll() }
    ) {
        if (jdbcUrl == null) return
        url = jdbcUrl
        try {
            val c = conectar()
            crearTablas(c)
            if (!versionAplicada(c, VERSION)) migrar(c, usuariosActuales(), solicitudesActuales(), pagosActuales())
            if (!versionAplicada(c, VERSION_CALLES)) sembrarCalles(c)
            crearIndicesUnicos(c)
            activa = true
            log.info("Tablas listas: ${contar("usuarios")} usuarios, ${contar("solicitudes")} solicitudes, ${contar("pagos")} pagos, ${contar("calles")} calles")
        } catch (e: Exception) {
            // Nunca se cae el servidor por esto: sigue trabajando con los archivos como antes.
            activa = false
            log.error("No se pudieron preparar las tablas; el servidor sigue con los archivos JSON", e)
        }
    }

    /** Solo para las pruebas. */
    @Synchronized
    fun detener() {
        runCatching { conexion?.close() }
        conexion = null
        url = null
        activa = false
    }

    // =============================================================================================
    //  Esquema
    // =============================================================================================

    private fun crearTablas(c: Connection) = c.createStatement().use { st ->
        st.execute(
            """
            CREATE TABLE IF NOT EXISTS esquema_version (
                version INT PRIMARY KEY,
                aplicada_en TIMESTAMPTZ NOT NULL DEFAULT now()
            )
            """.trimIndent()
        )
        st.execute(
            """
            CREATE TABLE IF NOT EXISTS calles (
                id SERIAL PRIMARY KEY,
                nombre TEXT NOT NULL,
                nombre_clave TEXT NOT NULL UNIQUE,
                colonia TEXT NOT NULL DEFAULT 'Las Camelinas',
                geometria TEXT,
                creada_en TIMESTAMPTZ NOT NULL DEFAULT now(),
                eliminada_en TIMESTAMPTZ
            )
            """.trimIndent()
        )
        st.execute(
            """
            CREATE TABLE IF NOT EXISTS usuarios (
                clave TEXT PRIMARY KEY,
                username TEXT NOT NULL,
                password_hash TEXT NOT NULL,
                rol TEXT NOT NULL,
                nombre TEXT NOT NULL DEFAULT '',
                telefono TEXT NOT NULL DEFAULT '',
                calle TEXT NOT NULL DEFAULT '',
                colonia TEXT NOT NULL DEFAULT '',
                calle_id INT REFERENCES calles(id),
                estado TEXT NOT NULL,
                correo TEXT NOT NULL DEFAULT '',
                correo_verificado BOOLEAN NOT NULL DEFAULT FALSE,
                creado_en TIMESTAMPTZ NOT NULL DEFAULT now(),
                actualizado_en TIMESTAMPTZ NOT NULL DEFAULT now(),
                eliminado_en TIMESTAMPTZ,
                eliminado_por TEXT
            )
            """.trimIndent()
        )
        st.execute(
            """
            CREATE TABLE IF NOT EXISTS solicitudes (
                id TEXT PRIMARY KEY,
                usuario_clave TEXT NOT NULL,
                dia TEXT NOT NULL,
                hora TEXT NOT NULL,
                capacidad_litros INT NOT NULL,
                domicilio TEXT NOT NULL,
                colonia TEXT NOT NULL,
                calle_id INT REFERENCES calles(id),
                estado TEXT NOT NULL,
                repartidor TEXT,
                referencia TEXT,
                notas TEXT,
                litros_entregados INT,
                observacion TEXT,
                orden INT,
                creada_en TEXT,
                actualizado_en TEXT,
                eliminada_en TIMESTAMPTZ,
                eliminada_por TEXT
            )
            """.trimIndent()
        )
        st.execute(
            """
            CREATE TABLE IF NOT EXISTS pagos (
                id TEXT PRIMARY KEY,
                usuario_clave TEXT NOT NULL,
                folio TEXT NOT NULL,
                fecha TEXT NOT NULL,
                tipo TEXT NOT NULL,
                tamano BIGINT NOT NULL,
                estado TEXT NOT NULL DEFAULT 'EN_REVISION',
                creado_en TIMESTAMPTZ NOT NULL DEFAULT now(),
                eliminado_en TIMESTAMPTZ,
                eliminado_por TEXT
            )
            """.trimIndent()
        )
        // Versión 3: las calles oficiales (las que se eligen en la app) y su orden en la lista
        st.execute("ALTER TABLE calles ADD COLUMN IF NOT EXISTS oficial BOOLEAN NOT NULL DEFAULT FALSE")
        st.execute("ALTER TABLE calles ADD COLUMN IF NOT EXISTS orden INT NOT NULL DEFAULT 1000")
        // Fase 5: año que cubre cada pago predial (el estado ya existía)
        st.execute("ALTER TABLE pagos ADD COLUMN IF NOT EXISTS anio_pagado INT")
        // Punto 17: ubicación GPS de la casa del ciudadano
        st.execute("ALTER TABLE usuarios ADD COLUMN IF NOT EXISTS lat DOUBLE PRECISION")
        st.execute("ALTER TABLE usuarios ADD COLUMN IF NOT EXISTS lon DOUBLE PRECISION")
        // Planeación: folio de la cita, pipa y cálculo de litros de la familia (Planeacion.kt)
        st.execute("ALTER TABLE solicitudes ADD COLUMN IF NOT EXISTS folio TEXT")
        st.execute("ALTER TABLE solicitudes ADD COLUMN IF NOT EXISTS pipa INT")
        st.execute("ALTER TABLE solicitudes ADD COLUMN IF NOT EXISTS integrantes INT")
        st.execute("ALTER TABLE solicitudes ADD COLUMN IF NOT EXISTS litros_semanales INT")
        st.execute("CREATE INDEX IF NOT EXISTS solicitudes_usuario ON solicitudes (usuario_clave)")
        st.execute("CREATE INDEX IF NOT EXISTS solicitudes_dia ON solicitudes (dia)")
        st.execute("CREATE INDEX IF NOT EXISTS solicitudes_calle ON solicitudes (calle_id)")
        st.execute("CREATE INDEX IF NOT EXISTS pagos_usuario ON pagos (usuario_clave)")
        st.execute("CREATE INDEX IF NOT EXISTS usuarios_calle ON usuarios (calle_id)")
    }

    /**
     * FASE 8 — DUPLICADOS EN LA BASE. Además de lo que revisa el servidor, la base misma impide repetir:
     * un teléfono o un correo en dos cuentas activas, y un folio de pago predial en dos pagos.
     * Cada índice se crea por separado: si los datos viejos ya traen un repetido, ese índice no se crea
     * (se avisa en el registro del servidor) y todo lo demás sigue funcionando.
     */
    private fun crearIndicesUnicos(c: Connection) {
        val indices = listOf(
            "CREATE UNIQUE INDEX IF NOT EXISTS usuarios_telefono_unico ON usuarios (telefono) WHERE telefono <> '' AND eliminado_en IS NULL",
            "CREATE UNIQUE INDEX IF NOT EXISTS usuarios_correo_unico ON usuarios (lower(correo)) WHERE correo <> '' AND eliminado_en IS NULL",
            "CREATE UNIQUE INDEX IF NOT EXISTS pagos_folio_unico ON pagos (lower(folio)) WHERE folio <> '' AND eliminado_en IS NULL",
            "CREATE UNIQUE INDEX IF NOT EXISTS solicitudes_folio_unico ON solicitudes (folio) WHERE folio IS NOT NULL AND eliminada_en IS NULL"
        )
        for (sql in indices) {
            try {
                c.createStatement().use { it.execute(sql) }
            } catch (e: Exception) {
                log.warn("No se creó un índice único (hay datos repetidos de antes): ${e.message}")
            }
        }
    }

    /**
     * Llaves foráneas de solicitudes y pagos hacia usuarios. Se agregan con NOT VALID: se exigen para todo lo
     * nuevo, pero no fallan si algún registro viejo apunta a una cuenta que ya no existe (así no se pierde nada).
     */
    private fun agregarLlaves(c: Connection) = c.createStatement().use { st ->
        for ((tabla, nombre) in listOf("solicitudes" to "solicitudes_usuario_fk", "pagos" to "pagos_usuario_fk")) {
            val existe = st.executeQuery("SELECT 1 FROM pg_constraint WHERE conname = '$nombre'").use { it.next() }
            if (!existe) {
                st.execute("ALTER TABLE $tabla ADD CONSTRAINT $nombre FOREIGN KEY (usuario_clave) REFERENCES usuarios(clave) NOT VALID")
            }
        }
    }

    private fun versionAplicada(c: Connection, version: Int): Boolean =
        c.prepareStatement("SELECT 1 FROM esquema_version WHERE version = ?").use { ps ->
            ps.setInt(1, version)
            ps.executeQuery().use { it.next() }
        }

    // =============================================================================================
    //  Migración (una sola vez, en una transacción)
    // =============================================================================================

    private fun migrar(c: Connection, usuarios: List<User>, solicitudes: List<Solicitud>, pagos: List<PagoPredial>) {
        log.info("Migrando a tablas: ${usuarios.size} usuarios, ${solicitudes.size} solicitudes, ${pagos.size} pagos")
        c.autoCommit = false
        try {
            c.createStatement().use { st ->
                // 1. Respaldo de cómo estaba todo antes de migrar (solo si existe la tabla de archivos)
                val hayArchivos = st.executeQuery("SELECT to_regclass('public.archivos') IS NOT NULL").use { it.next() && it.getBoolean(1) }
                if (hayArchivos) {
                    st.execute("CREATE TABLE IF NOT EXISTS respaldo_migracion AS SELECT ruta, contenido, now() AS copiado_en FROM archivos")
                }
            }
            // 2. Datos
            usuarios.forEach { guardarUsuario(c, it) }
            solicitudes.forEach { guardarSolicitud(c, it) }
            pagos.forEach { guardarPago(c, it) }
            agregarLlaves(c)
            // 3. Versión
            c.prepareStatement("INSERT INTO esquema_version (version) VALUES (?) ON CONFLICT DO NOTHING").use { ps ->
                ps.setInt(1, VERSION)
                ps.executeUpdate()
            }
            c.commit()
            log.info("Migración terminada")
        } catch (e: Exception) {
            runCatching { c.rollback() }
            throw e
        } finally {
            runCatching { c.autoCommit = true }
        }
    }

    /**
     * Versión 3: guarda las calles de Las Camelinas (archivo del proyecto) como oficiales, con su trazo.
     * Si una calle ya existía porque salió de algún domicilio ("Gardenia 12"), se reutiliza la misma fila
     * (mismo id) y solo se le pone el nombre oficial: así las cuentas y solicitudes quedan bien ligadas.
     */
    private fun sembrarCalles(c: Connection) {
        c.autoCommit = false
        try {
            val geo = kotlinx.serialization.json.Json
            val serializadorTrazos = ListSerializer(ListSerializer(ListSerializer(Double.serializer())))
            Calles.semilla.forEach { calle ->
                c.prepareStatement(
                    """
                    INSERT INTO calles (nombre, nombre_clave, colonia, geometria, oficial, orden) VALUES (?, ?, 'Las Camelinas', ?, ?, ?)
                    ON CONFLICT (nombre_clave) DO UPDATE SET nombre = EXCLUDED.nombre, oficial = EXCLUDED.oficial,
                        orden = EXCLUDED.orden, geometria = COALESCE(calles.geometria, EXCLUDED.geometria)
                    """.trimIndent()
                ).use { ps ->
                    ps.setString(1, calle.nombre)
                    ps.setString(2, claveCalle(calle.nombre))
                    ps.setString(3, geo.encodeToString(serializadorTrazos, calle.trazos))
                    ps.setBoolean(4, calle.oficial)
                    ps.setInt(5, calle.orden)
                    ps.executeUpdate()
                }
            }
            c.prepareStatement("INSERT INTO esquema_version (version) VALUES (?) ON CONFLICT DO NOTHING").use { ps ->
                ps.setInt(1, VERSION_CALLES)
                ps.executeUpdate()
            }
            c.commit()
            log.info("Calles de Las Camelinas registradas: ${Calles.semilla.count { it.oficial }} oficiales")
        } catch (e: Exception) {
            runCatching { c.rollback() }
            throw e
        } finally {
            runCatching { c.autoCommit = true }
        }
    }

    // =============================================================================================
    //  Lectura (al arrancar)
    // =============================================================================================

    /** Todas las cuentas que no están en la papelera. */
    @Synchronized
    fun usuarios(): List<User> = conReintento { c ->
        c.createStatement().use { st ->
            st.executeQuery(
                "SELECT username, password_hash, rol, nombre, telefono, calle, colonia, estado, correo, correo_verificado, lat, lon " +
                    "FROM usuarios WHERE eliminado_en IS NULL ORDER BY creado_en, username"
            ).use { rs ->
                buildList {
                    while (rs.next()) add(
                        User(
                            username = rs.getString(1),
                            passwordHash = rs.getString(2),
                            role = rs.getString(3),
                            nombre = rs.getString(4),
                            telefono = rs.getString(5),
                            calle = rs.getString(6),
                            colonia = rs.getString(7),
                            estado = rs.getString(8),
                            correo = rs.getString(9),
                            correoVerificado = rs.getBoolean(10),
                            lat = rs.getDouble(11).let { if (rs.wasNull()) null else it },
                            lon = rs.getDouble(12).let { if (rs.wasNull()) null else it }
                        )
                    )
                }
            }
        }
    } ?: emptyList()

    /** Todas las solicitudes que no están en la papelera. */
    @Synchronized
    fun solicitudes(): List<Solicitud> = conReintento { c ->
        c.createStatement().use { st ->
            st.executeQuery(
                "SELECT s.id, COALESCE(u.username, s.usuario_clave), s.dia, s.hora, s.capacidad_litros, s.domicilio, s.colonia, s.estado, " +
                    "s.repartidor, s.referencia, s.notas, s.litros_entregados, s.observacion, s.orden, s.creada_en, s.actualizado_en, " +
                    "s.folio, s.pipa, s.integrantes, s.litros_semanales " +
                    "FROM solicitudes s LEFT JOIN usuarios u ON u.clave = s.usuario_clave WHERE s.eliminada_en IS NULL"
            ).use { rs ->
                buildList {
                    while (rs.next()) add(
                        Solicitud(
                            id = rs.getString(1),
                            username = rs.getString(2),
                            dia = rs.getString(3),
                            hora = rs.getString(4),
                            capacidadLitros = rs.getInt(5),
                            domicilio = rs.getString(6),
                            colonia = rs.getString(7),
                            estado = rs.getString(8),
                            repartidor = rs.getString(9),
                            referencia = rs.getString(10),
                            notas = rs.getString(11),
                            litrosEntregados = rs.intONull(12),
                            observacion = rs.getString(13),
                            orden = rs.intONull(14),
                            creadaEn = rs.getString(15),
                            actualizadoEn = rs.getString(16),
                            folio = rs.getString(17),
                            pipa = rs.intONull(18),
                            integrantes = rs.intONull(19),
                            litrosSemanales = rs.intONull(20)
                        )
                    )
                }
            }
        }
    } ?: emptyList()

    // =============================================================================================
    //  Escritura (cada vez que el servidor guarda algo)
    // =============================================================================================

    /** Guarda o actualiza una cuenta. No hace nada si las tablas no están activas. */
    fun guardarUsuario(user: User) {
        if (!activa) return
        conReintento { guardarUsuario(it, user) } ?: log.error("No se pudo guardar el usuario ${user.username} en la tabla")
    }

    fun guardarSolicitud(solicitud: Solicitud) {
        if (!activa) return
        conReintento { guardarSolicitud(it, solicitud) } ?: log.error("No se pudo guardar la solicitud ${solicitud.id} en la tabla")
    }

    fun guardarPago(pago: PagoPredial) {
        if (!activa) return
        conReintento { guardarPago(it, pago) } ?: log.error("No se pudo guardar el pago ${pago.id} en la tabla")
    }

    private fun guardarUsuario(c: Connection, u: User) {
        val calleId = idDeCalle(c, nombreDeCalle(u.calle), u.colonia)
        c.prepareStatement(
            """
            INSERT INTO usuarios (clave, username, password_hash, rol, nombre, telefono, calle, colonia, calle_id, estado, correo, correo_verificado, lat, lon)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            ON CONFLICT (clave) DO UPDATE SET
                username = EXCLUDED.username, password_hash = EXCLUDED.password_hash, rol = EXCLUDED.rol,
                nombre = EXCLUDED.nombre, telefono = EXCLUDED.telefono, calle = EXCLUDED.calle, colonia = EXCLUDED.colonia,
                calle_id = EXCLUDED.calle_id, estado = EXCLUDED.estado, correo = EXCLUDED.correo,
                correo_verificado = EXCLUDED.correo_verificado, lat = EXCLUDED.lat, lon = EXCLUDED.lon, actualizado_en = now(),
                eliminado_en = NULL, eliminado_por = NULL
            """.trimIndent()
        ).use { ps ->
            ps.setString(1, claveUsuario(u.username))
            ps.setString(2, u.username)
            ps.setString(3, u.passwordHash)
            ps.setString(4, u.role)
            ps.setString(5, u.nombre)
            ps.setString(6, u.telefono)
            ps.setString(7, u.calle)
            ps.setString(8, u.colonia)
            ps.setIntONull(9, calleId)
            ps.setString(10, u.estado)
            ps.setString(11, u.correo)
            ps.setBoolean(12, u.correoVerificado)
            if (u.lat != null) ps.setDouble(13, u.lat) else ps.setNull(13, Types.DOUBLE)
            if (u.lon != null) ps.setDouble(14, u.lon) else ps.setNull(14, Types.DOUBLE)
            ps.executeUpdate()
        }
    }

    private fun guardarSolicitud(c: Connection, s: Solicitud) {
        val calleId = idDeCalle(c, nombreDeCalle(s.domicilio), s.colonia)
        c.prepareStatement(
            """
            INSERT INTO solicitudes (id, usuario_clave, dia, hora, capacidad_litros, domicilio, colonia, calle_id, estado, repartidor,
                                     referencia, notas, litros_entregados, observacion, orden, creada_en, actualizado_en,
                                     folio, pipa, integrantes, litros_semanales)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            ON CONFLICT (id) DO UPDATE SET
                usuario_clave = EXCLUDED.usuario_clave, dia = EXCLUDED.dia, hora = EXCLUDED.hora,
                capacidad_litros = EXCLUDED.capacidad_litros, domicilio = EXCLUDED.domicilio, colonia = EXCLUDED.colonia,
                calle_id = EXCLUDED.calle_id, estado = EXCLUDED.estado, repartidor = EXCLUDED.repartidor,
                referencia = EXCLUDED.referencia, notas = EXCLUDED.notas, litros_entregados = EXCLUDED.litros_entregados,
                observacion = EXCLUDED.observacion, orden = EXCLUDED.orden, creada_en = EXCLUDED.creada_en,
                actualizado_en = EXCLUDED.actualizado_en, folio = EXCLUDED.folio, pipa = EXCLUDED.pipa,
                integrantes = EXCLUDED.integrantes, litros_semanales = EXCLUDED.litros_semanales,
                eliminada_en = NULL, eliminada_por = NULL
            """.trimIndent()
        ).use { ps ->
            ps.setString(1, s.id)
            ps.setString(2, claveUsuario(s.username))
            ps.setString(3, s.dia)
            ps.setString(4, s.hora)
            ps.setInt(5, s.capacidadLitros)
            ps.setString(6, s.domicilio)
            ps.setString(7, s.colonia)
            ps.setIntONull(8, calleId)
            ps.setString(9, s.estado)
            ps.setString(10, s.repartidor)
            ps.setString(11, s.referencia)
            ps.setString(12, s.notas)
            ps.setIntONull(13, s.litrosEntregados)
            ps.setString(14, s.observacion)
            ps.setIntONull(15, s.orden)
            ps.setString(16, s.creadaEn)
            ps.setString(17, s.actualizadoEn)
            ps.setString(18, s.folio)
            ps.setIntONull(19, s.pipa)
            ps.setIntONull(20, s.integrantes)
            ps.setIntONull(21, s.litrosSemanales)
            ps.executeUpdate()
        }
    }

    private fun guardarPago(c: Connection, p: PagoPredial) {
        c.prepareStatement(
            """
            INSERT INTO pagos (id, usuario_clave, folio, fecha, tipo, tamano, estado, anio_pagado) VALUES (?, ?, ?, ?, ?, ?, ?, ?)
            ON CONFLICT (id) DO UPDATE SET usuario_clave = EXCLUDED.usuario_clave, folio = EXCLUDED.folio,
                fecha = EXCLUDED.fecha, tipo = EXCLUDED.tipo, tamano = EXCLUDED.tamano,
                estado = EXCLUDED.estado, anio_pagado = EXCLUDED.anio_pagado,
                eliminado_en = NULL, eliminado_por = NULL
            """.trimIndent()
        ).use { ps ->
            ps.setString(1, p.id)
            ps.setString(2, claveUsuario(p.username))
            ps.setString(3, p.folio)
            ps.setString(4, p.fecha)
            ps.setString(5, p.tipo)
            ps.setLong(6, p.tamano)
            ps.setString(7, p.estado)
            ps.setIntONull(8, p.anioPagado)
            ps.executeUpdate()
        }
    }

    /**
     * FASE 7 — PAPELERA. No se borra la fila: se marca cuándo y quién la eliminó. Las consultas de
     * arriba ya ignoran las filas marcadas, y guardar de nuevo el registro (recuperarlo) quita la marca.
     */
    fun marcarEliminado(tabla: String, columnaId: String, id: String, por: String) {
        if (!activa) return
        val (cuando, quien) = when (tabla) {
            "solicitudes" -> "eliminada_en" to "eliminada_por"
            "usuarios", "pagos" -> "eliminado_en" to "eliminado_por"
            else -> return
        }
        if (columnaId !in setOf("id", "clave")) return
        conReintento { c ->
            c.prepareStatement("UPDATE $tabla SET $cuando = now(), $quien = ? WHERE $columnaId = ?").use { ps ->
                ps.setString(1, por)
                ps.setString(2, id)
                ps.executeUpdate()
            }
        } ?: log.error("No se pudo marcar como eliminado $tabla/$id")
    }

    /** El delegado agrega una calle a la lista oficial. Devuelve la calle, o `null` si no se pudo guardar. */
    @Synchronized
    fun agregarCalle(nombre: String, colonia: String = "Las Camelinas"): CalleCatalogo? = conReintento { c ->
        val clave = claveCalle(nombre)
        c.prepareStatement(
            "INSERT INTO calles (nombre, nombre_clave, colonia, oficial, orden) VALUES (?, ?, ?, TRUE, 900) " +
                "ON CONFLICT (nombre_clave) DO UPDATE SET oficial = TRUE, eliminada_en = NULL"
        ).use { ps ->
            ps.setString(1, nombre)
            ps.setString(2, clave)
            ps.setString(3, colonia)
            ps.executeUpdate()
        }
        c.prepareStatement("SELECT id, nombre FROM calles WHERE nombre_clave = ?").use { ps ->
            ps.setString(1, clave)
            ps.executeQuery().use { if (it.next()) CalleCatalogo(it.getInt(1), it.getString(2)) else null }
        }
    }

    // =============================================================================================
    //  Calles (zonas)
    // =============================================================================================

    /** Id de la calle (la crea si no existe). `null` si el domicilio no trae calle. */
    private fun idDeCalle(c: Connection, nombre: String?, colonia: String): Int? {
        if (nombre.isNullOrBlank()) return null
        val clave = claveCalle(nombre)
        if (clave.isEmpty()) return null
        c.prepareStatement(
            "INSERT INTO calles (nombre, nombre_clave, colonia) VALUES (?, ?, ?) ON CONFLICT (nombre_clave) DO NOTHING"
        ).use { ps ->
            ps.setString(1, nombre)
            ps.setString(2, clave)
            ps.setString(3, colonia.ifBlank { "Las Camelinas" })
            ps.executeUpdate()
        }
        return c.prepareStatement("SELECT id FROM calles WHERE nombre_clave = ?").use { ps ->
            ps.setString(1, clave)
            ps.executeQuery().use { if (it.next()) it.getInt(1) else null }
        }
    }

    /** Calles que se ofrecen para elegir en la app, en su orden. */
    @Synchronized
    fun callesOficiales(): List<CalleCatalogo> = conReintento { c ->
        c.createStatement().use { st ->
            st.executeQuery("SELECT id, nombre FROM calles WHERE oficial AND eliminada_en IS NULL ORDER BY orden, nombre").use { rs ->
                buildList { while (rs.next()) add(CalleCatalogo(rs.getInt(1), rs.getString(2))) }
            }
        }
    } ?: emptyList()

    /** Nombres de las calles registradas (para pruebas y para las fases siguientes). */
    @Synchronized
    fun calles(): List<String> = conReintento { c ->
        c.createStatement().use { st ->
            st.executeQuery("SELECT nombre FROM calles WHERE eliminada_en IS NULL ORDER BY nombre").use { rs ->
                buildList { while (rs.next()) add(rs.getString(1)) }
            }
        }
    } ?: emptyList()

    // =============================================================================================
    //  Conexión
    // =============================================================================================

    @Synchronized
    private fun conectar(): Connection {
        conexion?.let { if (runCatching { it.isValid(3) }.getOrDefault(false)) return it }
        runCatching { conexion?.close() }
        Class.forName("org.postgresql.Driver")
        return DriverManager.getConnection(url ?: error("Tablas no activas")).also { conexion = it }
    }

    /** Neon cierra las conexiones inactivas: si falla, reconecta y vuelve a intentar una vez. */
    @Synchronized
    private fun <T> conReintento(bloque: (Connection) -> T): T? {
        if (url == null) return null
        repeat(2) { intento ->
            try {
                return bloque(conectar())
            } catch (e: Exception) {
                log.warn("Fallo con las tablas (intento ${intento + 1}): ${e.message}")
                runCatching { conexion?.close() }
                conexion = null
            }
        }
        return null
    }

    @Synchronized
    private fun contar(tabla: String): Int = conReintento { c ->
        c.createStatement().use { st -> st.executeQuery("SELECT count(*) FROM $tabla").use { if (it.next()) it.getInt(1) else 0 } }
    } ?: 0
}

// =================================================================================================
//  Ayudas (públicas para poder probarlas)
// =================================================================================================

/** Llave de una cuenta: el usuario sin espacios y en minúsculas (igual que en [JsonUserRepository]). */
fun claveUsuario(username: String): String = username.trim().lowercase()

/**
 * Nombre de la calle a partir de un domicilio: quita el número y lo que sigue.
 * "Calle Camelia 14" -> "Calle Camelia"; "Azalea #7, portón verde" -> "Azalea"; "Gardenia No. 40" -> "Gardenia".
 */
fun nombreDeCalle(domicilio: String): String? {
    val texto = domicilio.trim().replace(Regex("\\s+"), " ")
    if (texto.isEmpty()) return null
    val antesDeLaComa = texto.substringBefore(',').trim()
    // El ÚLTIMO número de la parte antes de la coma es el número exterior ("5 de Mayo 12" -> "5 de Mayo")
    val sinNumero = Regex("^(.*\\D)\\s*\\d+[A-Za-z]?\\s*$").find(antesDeLaComa)?.groupValues?.get(1)
        ?.replace(Regex("(?:#|No\\.?|N[º°o]\\.?|Núm\\.?|Num\\.?|Número|Numero)\\s*$", RegexOption.IGNORE_CASE), "")
        ?.trim()?.trimEnd(',', '.', '-', '#')?.trim()
    val nombre = sinNumero?.takeIf { it.isNotBlank() && it.any(Char::isLetter) } ?: antesDeLaComa
    return nombre.ifBlank { null }
}

/**
 * Llave para no repetir calles: sin acentos, en minúsculas y sin "calle"/"c."/"avenida"/"av." al inicio.
 * "Calle Camelia", "Av. Camelia" y "camelia" son la misma calle; "Cerrada Violeta" y "Violeta" no.
 */
fun claveCalle(nombre: String): String {
    val sinAcentos = Normalizer.normalize(nombre, Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")
    return sinAcentos.lowercase()
        .replace(Regex("[^a-z0-9 ]"), " ")
        .replace(Regex("\\s+"), " ")
        .trim()
        .removePrefix("calle ")
        .removePrefix("c ")
        .removePrefix("avenida ")
        .removePrefix("av ")
        .trim()
}

private fun ResultSet.intONull(columna: Int): Int? = getInt(columna).let { if (wasNull()) null else it }

private fun java.sql.PreparedStatement.setIntONull(indice: Int, valor: Int?) {
    if (valor == null) setNull(indice, Types.INTEGER) else setInt(indice, valor)
}

/** Usuarios como los cargaba el servidor antes de las tablas (archivo restaurado o los de prueba). */
internal fun usuariosDeArchivos(): List<User> {
    val file = File(dataDir(), "users.json")
    return if (file.isFile) {
        runCatching { kotlinx.serialization.json.Json.decodeFromString<List<User>>(file.readText()) }.getOrNull() ?: loadUsers()
    } else {
        loadUsers()
    }
}

/** Solicitudes como las cargaba el servidor antes de las tablas. */
internal fun solicitudesDeArchivo(): List<Solicitud> = SolicitudStore(File(dataDir(), "solicitudes.json")).all()
