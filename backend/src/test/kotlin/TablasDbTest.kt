package com.logue

import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import java.sql.DriverManager
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Fase 2: con un Postgres real (embedded-postgres) se prueba que la migración pasa todos los datos a las
 * tablas sin perder nada, que lo nuevo se guarda en las tablas y que sobrevive a un "reinicio".
 */
class TablasDbTest {

    @AfterTest
    fun apagar() = TablasDb.detener()

    private val ana = User("ana", Passwords.hash("1234"), Roles.CIUDADANO, nombre = "Ana López", telefono = "7751234567",
        calle = "Calle Camelia 14", colonia = "Las Camelinas", correo = "ana@correo.mx", correoVerificado = true)
    private val beto = User("Beto", Passwords.hash("1234"), Roles.CIUDADANO, nombre = "Beto Ruiz", calle = "camelia 20", colonia = "Las Camelinas")
    private val pedro = User("pedro", Passwords.hash("1234"), Roles.OPERADOR, nombre = "Pedro")

    private fun solicitud(id: String, user: String, domicilio: String) = Solicitud(
        id = id, username = user, dia = "2026-12-05", hora = "10:00", capacidadLitros = 2500,
        domicilio = domicilio, colonia = "Las Camelinas", estado = EstadoSolicitud.RECIBIDA,
        referencia = "portón verde", litrosEntregados = null, orden = 2, creadaEn = "2026-12-01T10:00:00Z"
    )

    @Test
    fun `sin base de datos no hace nada`() {
        TablasDb.iniciar(jdbcUrl = null)
        assertFalse(TablasDb.activa)
        TablasDb.guardarUsuario(ana) // no truena
    }

    @Test
    fun `migra usuarios, solicitudes y pagos y crea las calles`() {
        EmbeddedPostgres.start().use { pg ->
            val url = pg.getJdbcUrl("postgres", "postgres")
            val pago = PagoPredial("11111111-1111-1111-1111-111111111111", "ana", "PRE-2026-1", "2026-01-15T10:00:00Z", "image/jpeg", 1234)
            TablasDb.iniciar(url, { listOf(ana, beto, pedro) },
                { listOf(solicitud("s1", "ana", "Calle Camelia 14"), solicitud("s2", "Beto", "Azalea #7, junto a la tienda")) },
                { listOf(pago) })
            assertTrue(TablasDb.activa)

            val usuarios = TablasDb.usuarios()
            assertEquals(3, usuarios.size)
            assertEquals(ana, usuarios.first { it.username == "ana" }) // todos los campos iguales
            val sol = TablasDb.solicitudes().associateBy { it.id }
            assertEquals(2, sol.size)
            assertEquals("portón verde", sol.getValue("s1").referencia)
            assertEquals(2, sol.getValue("s1").orden)
            assertEquals("Beto", sol.getValue("s2").username)
            // "Calle Camelia 14" y "camelia 20" son la misma calle; "Azalea #7" se une a la calle oficial "Calle Azalea"
            val calles = TablasDb.calles()
            assertTrue("Calle Camelia" in calles)
            assertTrue("Calle Azalea" in calles)
            assertFalse("Azalea" in calles)
            // Catálogo oficial de Las Camelinas: 10 calles para elegir, la avenida primero
            val oficiales = TablasDb.callesOficiales().map { it.nombre }
            assertEquals(10, oficiales.size)
            assertEquals("Avenida Camelinas", oficiales.first())
            assertTrue("Cerrada de Gardenias" in oficiales)
            assertFalse(oficiales.any { it.startsWith("Calle sin nombre") }, "las calles sin nombre no se ofrecen")

            DriverManager.getConnection(url).use { c ->
                c.createStatement().use { st ->
                    st.executeQuery("SELECT count(*) FROM pagos").use { it.next(); assertEquals(1, it.getInt(1)) }
                    st.executeQuery("SELECT string_agg(version::text, ',' ORDER BY version) FROM esquema_version").use {
                        it.next(); assertEquals("2,3", it.getString(1))
                    }
                    // Cada calle oficial guarda su trazo (para el mapa de la Fase 4)
                    st.executeQuery("SELECT count(*) FROM calles WHERE oficial AND geometria IS NOT NULL").use {
                        it.next(); assertEquals(10, it.getInt(1))
                    }
                    // Las dos casas de Camelia quedan en la misma zona
                    st.executeQuery("SELECT count(DISTINCT calle_id) FROM usuarios WHERE clave IN ('ana','beto')").use {
                        it.next(); assertEquals(1, it.getInt(1))
                    }
                }
            }
        }
    }

    @Test
    fun `lo nuevo se guarda en las tablas y sobrevive a un reinicio sin volver a migrar`() {
        EmbeddedPostgres.start().use { pg ->
            val url = pg.getJdbcUrl("postgres", "postgres")
            TablasDb.iniciar(url, { listOf(ana, pedro) }, { emptyList() }, { emptyList() })

            // El servidor trabaja como siempre: registra una cuenta, una solicitud y la cambia
            val repo = JsonUserRepository(TablasDb.usuarios())
            assertTrue(repo.add(beto))
            assertTrue(repo.update(ana.copy(telefono = "7759999999")))
            val store = SolicitudStore(initial = TablasDb.solicitudes(), leerArchivo = false)
            store.add(solicitud("s9", "Beto", "Gardenia No. 40"))
            store.replace(store.find("s9")!!.copy(estado = EstadoSolicitud.ENTREGADA, litrosEntregados = 2400))

            // "Reinicio": se apaga y se vuelve a encender. Las fuentes viejas ya no deben usarse.
            TablasDb.detener()
            TablasDb.iniciar(url, { error("no debe volver a migrar") }, { error("no debe volver a migrar") }, { error("no") })
            assertTrue(TablasDb.activa)

            val usuarios = TablasDb.usuarios().associateBy { it.username }
            assertEquals(setOf("ana", "pedro", "Beto"), usuarios.keys)
            assertEquals("7759999999", usuarios.getValue("ana").telefono)
            val s9 = TablasDb.solicitudes().single()
            assertEquals(EstadoSolicitud.ENTREGADA, s9.estado)
            assertEquals(2400, s9.litrosEntregados)
            assertTrue("Calle Gardenia" in TablasDb.calles())
        }
    }

    @Test
    fun `la papelera marca la fila, recuperar la quita y la base no acepta telefonos repetidos`() {
        EmbeddedPostgres.start().use { pg ->
            val url = pg.getJdbcUrl("postgres", "postgres")
            TablasDb.iniciar(url, { listOf(ana, pedro) }, { emptyList() }, { emptyList() })
            val repo = JsonUserRepository(TablasDb.usuarios())
            assertNotNull(repo.remove("ana", "admin"))
            assertEquals(setOf("pedro"), TablasDb.usuarios().map { it.username }.toSet())
            // Recuperarla (volver a guardarla) le quita la marca, sin duplicarla
            assertTrue(repo.add(ana))
            assertEquals(setOf("ana", "pedro"), TablasDb.usuarios().map { it.username }.toSet())

            // Fase 8: índice único de teléfono en la base
            val repetido = runCatching {
                DriverManager.getConnection(url).use { c ->
                    c.createStatement().use {
                        it.execute("INSERT INTO usuarios (clave, username, password_hash, rol, estado, telefono) VALUES ('otra', 'otra', 'x', 'CIUDADANO', 'ACTIVA', '7751234567')")
                    }
                }
            }
            assertTrue(repetido.isFailure, "la base rechaza un teléfono repetido")
            assertNotNull(TablasDb.agregarCalle("Calle Nueva"))
            assertTrue(TablasDb.callesOficiales().any { it.nombre == "Calle Nueva" })
        }
    }

    @Test
    fun `si la migracion falla no queda nada a medias`() {
        EmbeddedPostgres.start().use { pg ->
            val url = pg.getJdbcUrl("postgres", "postgres")
            TablasDb.iniciar(url, { listOf(ana) }, { error("archivo dañado") }, { emptyList() })
            assertFalse(TablasDb.activa, "con error, el servidor sigue con los archivos")
            DriverManager.getConnection(url).use { c ->
                c.createStatement().use { st ->
                    st.executeQuery("SELECT count(*) FROM usuarios").use { it.next(); assertEquals(0, it.getInt(1)) }
                    st.executeQuery("SELECT count(*) FROM esquema_version").use { it.next(); assertEquals(0, it.getInt(1)) }
                }
            }
        }
    }

    @Test
    fun `nombre y clave de la calle`() {
        assertEquals("Calle Camelia", nombreDeCalle("Calle Camelia 14"))
        assertEquals("Azalea", nombreDeCalle("Azalea #7, portón verde"))
        assertEquals("Gardenia", nombreDeCalle("Gardenia No. 40"))
        assertEquals("Calle 5 de Mayo", nombreDeCalle("Calle 5 de Mayo 12"))
        assertEquals("Jazmín", nombreDeCalle("Jazmín"))
        assertEquals(null, nombreDeCalle("  "))
        assertEquals(claveCalle("Calle Camelia"), claveCalle("camelia"))
        assertEquals("jazmin", claveCalle("Jazmín"))
        assertEquals(claveCalle("Avenida Camelinas"), claveCalle("Calle Camelinas"))
        assertNotNull(claveCalle("Andador Gardenia").takeIf { it != claveCalle("Gardenia") })
    }
}
