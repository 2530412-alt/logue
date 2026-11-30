package com.logue

import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Prueba con un Postgres real (embedded-postgres lo levanta en un puerto libre) que lo que se guarda
 * sobrevive a "reiniciar" el servidor: se borra la carpeta de datos y se restaura desde la base.
 */
class BaseDatosTest {

    @AfterTest
    fun apagar() = BaseDatos.detener()

    @Test
    fun `sin DATABASE_URL no hace nada`() {
        BaseDatos.iniciar(emptyMap())
        assertFalse(BaseDatos.activa)
        BaseDatos.respaldar(File(dataDir(), "users.json")) // no truena
    }

    @Test
    fun `convierte la URL de Neon o Render al formato JDBC`() {
        assertEquals(
            "jdbc:postgresql://ep-x.neon.tech/aquago?user=yo&password=p%40ss&sslmode=require",
            BaseDatos.aJdbc("postgresql://yo:p%40ss@ep-x.neon.tech/aquago?sslmode=require&channel_binding=require")
        )
        assertEquals(
            "jdbc:postgresql://dpg-abc.oregon-postgres.render.com:5432/db?user=u&password=x&sslmode=require",
            BaseDatos.aJdbc("postgres://u:x@dpg-abc.oregon-postgres.render.com:5432/db")
        )
        assertEquals("jdbc:postgresql://h/db", BaseDatos.aJdbc("jdbc:postgresql://h/db"))
    }

    @Test
    fun `no deja salir de las carpetas de datos`() {
        assertNull(BaseDatos.archivoDe("datos/../../etc/passwd"))
        assertNull(BaseDatos.archivoDe("otra/users.json"))
        assertEquals("datos/users.json", BaseDatos.rutaDe(File(dataDir(), "users.json")))
        assertEquals("pagos/a.jpg", BaseDatos.rutaDe(File("uploads/pagos/a.jpg")))
    }

    @Test
    fun `las cuentas, solicitudes y pagos sobreviven a un reinicio`() {
        EmbeddedPostgres.start().use { pg ->
            val url = pg.getJdbcUrl("postgres", "postgres")
            val datos = dataDir()
            val usuarios = File(datos, "users.json")
            val solicitudes = File(datos, "solicitudes.json")
            val respaldoUsuarios = usuarios.takeIf { it.isFile }?.readBytes()
            val respaldoSolicitudes = solicitudes.takeIf { it.isFile }?.readBytes()
            try {
                BaseDatos.iniciar(mapOf("DATABASE_URL" to url))
                assertTrue(BaseDatos.activa)

                // 1. El servidor guarda como siempre (cuenta nueva, solicitud y foto de pago)
                val repo = JsonUserRepository(loadUsers(), usuarios)
                val nueva = repo.all().first().copy(username = "vecina_nueva")
                assertTrue(repo.add(nueva))
                solicitudes.parentFile.mkdirs(); solicitudes.writeText("[]"); BaseDatos.respaldar(solicitudes)
                val pago = PagoStore(File("uploads/pagos")).save("vecina_nueva", "F-1", "image/jpeg", byteArrayOf(-1, -40, -1, 1, 2, 3))

                // 2. Render se duerme: el disco se borra
                usuarios.delete(); solicitudes.delete()
                File("uploads/pagos").listFiles()?.filter { it.name.startsWith(pago.id) }?.forEach { it.delete() }
                assertFalse(usuarios.isFile)

                // 3. Arranca de nuevo y restaura todo desde Postgres
                BaseDatos.detener()
                BaseDatos.iniciar(mapOf("DATABASE_URL" to url))
                assertNotNullUser(defaultUserRepository(), "vecina_nueva")
                assertTrue(solicitudes.isFile)
                val (_, foto) = PagoStore(File("uploads/pagos")).photo(pago.id) ?: error("el pago no se restauró")
                assertEquals(6, foto.readBytes().size)
                File("uploads/pagos").listFiles()?.filter { it.name.startsWith(pago.id) }?.forEach { it.delete() }
            } finally {
                BaseDatos.detener()
                if (respaldoUsuarios != null) usuarios.writeBytes(respaldoUsuarios) else usuarios.delete()
                if (respaldoSolicitudes != null) solicitudes.writeBytes(respaldoSolicitudes) else solicitudes.delete()
            }
        }
    }

    private fun assertNotNullUser(repo: UserRepository, username: String) =
        assertTrue(repo.find(username) != null, "la cuenta $username se perdió al reiniciar")
}
