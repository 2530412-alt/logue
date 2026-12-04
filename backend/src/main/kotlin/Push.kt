package com.logue

import com.auth0.jwt.JWT
import com.auth0.jwt.algorithms.Algorithm
import io.ktor.http.*
import io.ktor.server.request.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.buildJsonObject
import org.slf4j.LoggerFactory
import java.io.File
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.security.KeyFactory
import java.security.interfaces.RSAPrivateKey
import java.security.spec.PKCS8EncodedKeySpec
import java.time.Duration
import java.time.Instant
import java.util.Base64
import java.util.Date
import java.util.concurrent.Executors
import kotlin.coroutines.cancellation.CancellationException

// =====================================================================================================
//  NOTIFICACIONES PUSH CON FIREBASE CLOUD MESSAGING (SRS: RI-012, RF-016, RF-021; caso de prueba CP-012)
//
//  Cada aviso que el servidor guarda para un usuario (Gestion.avisar) también se manda a su teléfono,
//  aunque la app esté cerrada. La app registra su token con POST /usuarios/yo/push-token.
//
//  Se activa poniendo en Render UNA de estas variables con la cuenta de servicio de Firebase
//  (Firebase > Configuración del proyecto > Cuentas de servicio > Generar nueva clave privada):
//    FIREBASE_CREDENCIALES          el contenido completo del archivo JSON
//    FIREBASE_CREDENCIALES_ARCHIVO  la ruta del archivo JSON en el servidor
//  Sin esas variables el servidor funciona igual y solo quedan las notificaciones locales y el correo.
// =====================================================================================================

@Serializable
data class TokenPush(val token: String)

/** Tokens de cada usuario (`<DATA_DIR>/tokens_push.json`, respaldado en Postgres). Máximo 5 teléfonos por usuario. */
class TokensPush(private val file: File? = null) {
    private val serializer = MapSerializer(String.serializer(), ListSerializer(String.serializer()))
    private val tokens = HashMap<String, List<String>>()

    init {
        val archivo = file
        if (archivo != null && archivo.isFile) {
            runCatching { Json.decodeFromString(serializer, archivo.readText()) }.getOrNull()?.let { tokens.putAll(it) }
        }
    }

    @Synchronized
    fun de(username: String): List<String> = tokens[username.trim().lowercase()].orEmpty()

    @Synchronized
    fun registrar(username: String, token: String) {
        val clave = username.trim().lowercase()
        // Un teléfono pertenece a una sola cuenta: si otro usuario lo tenía, se le quita
        tokens.keys.toList().forEach { k -> tokens[k] = tokens[k].orEmpty().filterNot { it == token } }
        tokens[clave] = (tokens[clave].orEmpty().filterNot { it == token } + token).takeLast(5)
        guardar()
    }

    @Synchronized
    fun quitar(token: String) {
        tokens.keys.toList().forEach { k -> tokens[k] = tokens[k].orEmpty().filterNot { it == token } }
        guardar()
    }

    private fun guardar() {
        val target = file ?: return
        target.absoluteFile.parentFile?.mkdirs()
        target.writeText(Json.encodeToString(serializer, tokens.filterValues { it.isNotEmpty() }))
        BaseDatos.respaldar(target)
    }
}

/** Cliente de la API HTTP v1 de Firebase Cloud Messaging con una cuenta de servicio. */
class PushFirebase(
    private val projectId: String,
    private val clientEmail: String,
    private val privateKey: RSAPrivateKey,
    private val tokenUri: String = "https://oauth2.googleapis.com/token"
) {
    private val log = LoggerFactory.getLogger("Push")
    private val http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build()
    private val hilo = Executors.newSingleThreadExecutor { r -> Thread(r, "push-firebase").apply { isDaemon = true } }
    private var accessToken: String? = null
    private var venceEn: Instant = Instant.EPOCH

    /** Al quitar un token que Firebase ya no reconoce (la app se desinstaló). */
    var alTokenInvalido: ((String) -> Unit)? = null

    /** Manda la notificación a cada token, en segundo plano (no detiene la petición del usuario). */
    fun enviar(tokens: List<String>, titulo: String, texto: String) {
        if (tokens.isEmpty()) return
        hilo.execute {
            tokens.forEach { t ->
                try {
                    enviarUno(t, titulo, texto)
                } catch (e: Exception) {
                    log.warn("No se pudo mandar la notificación push: ${e.message}")
                }
            }
        }
    }

    private fun enviarUno(token: String, titulo: String, texto: String) {
        val cuerpo = buildJsonObject {
            put("message", buildJsonObject {
                put("token", token)
                put("notification", buildJsonObject {
                    put("title", titulo)
                    put("body", texto)
                })
                put("android", buildJsonObject {
                    put("priority", "high")
                    put("notification", buildJsonObject { put("channel_id", "aquago_avisos") })
                })
            })
        }
        val req = HttpRequest.newBuilder(URI("https://fcm.googleapis.com/v1/projects/$projectId/messages:send"))
            .timeout(Duration.ofSeconds(15))
            .header("Authorization", "Bearer ${token()}")
            .header("Content-Type", "application/json; charset=UTF-8")
            .POST(HttpRequest.BodyPublishers.ofString(cuerpo.toString()))
            .build()
        val res = http.send(req, HttpResponse.BodyHandlers.ofString())
        when {
            res.statusCode() in 200..299 -> Unit
            res.statusCode() == 404 || res.body().contains("UNREGISTERED") -> alTokenInvalido?.invoke(token)
            else -> log.warn("Firebase respondió ${res.statusCode()}: ${res.body().take(300)}")
        }
    }

    /** Token OAuth2 de la cuenta de servicio (dura 1 hora; se renueva 5 minutos antes). */
    @Synchronized
    private fun token(): String {
        val actual = accessToken
        if (actual != null && Instant.now().isBefore(venceEn.minusSeconds(300))) return actual
        val ahora = Instant.now()
        val firmado = JWT.create()
            .withIssuer(clientEmail)
            .withAudience(tokenUri)
            .withClaim("scope", "https://www.googleapis.com/auth/firebase.messaging")
            .withIssuedAt(Date.from(ahora))
            .withExpiresAt(Date.from(ahora.plusSeconds(3600)))
            .sign(Algorithm.RSA256(null, privateKey))
        val form = "grant_type=" + java.net.URLEncoder.encode("urn:ietf:params:oauth:grant-type:jwt-bearer", Charsets.UTF_8) + "&assertion=" + firmado
        val req = HttpRequest.newBuilder(URI(tokenUri))
            .timeout(Duration.ofSeconds(15))
            .header("Content-Type", "application/x-www-form-urlencoded")
            .POST(HttpRequest.BodyPublishers.ofString(form))
            .build()
        val res = http.send(req, HttpResponse.BodyHandlers.ofString())
        if (res.statusCode() !in 200..299) error("Google no entregó el token (${res.statusCode()})")
        val json = Json.parseToJsonElement(res.body()).jsonObject
        val nuevo = json["access_token"]?.jsonPrimitive?.contentOrNull ?: error("Respuesta sin access_token")
        val segundos = json["expires_in"]?.jsonPrimitive?.contentOrNull?.toLongOrNull() ?: 3600
        accessToken = nuevo
        venceEn = ahora.plusSeconds(segundos)
        return nuevo
    }

    companion object {
        private val log = LoggerFactory.getLogger("Push")

        /** Lee la cuenta de servicio de las variables de entorno; `null` si no está configurada o es inválida. */
        fun desdeEntorno(env: Map<String, String> = System.getenv()): PushFirebase? {
            val texto = env["FIREBASE_CREDENCIALES"]?.takeIf { it.isNotBlank() }
                ?: env["FIREBASE_CREDENCIALES_ARCHIVO"]?.let { runCatching { File(it).readText() }.getOrNull() }
            if (texto == null) {
                log.info("Notificaciones push desactivadas: falta FIREBASE_CREDENCIALES")
                return null
            }
            return try {
                desdeJson(texto).also { log.info("Notificaciones push con Firebase activas") }
            } catch (e: Exception) {
                log.error("FIREBASE_CREDENCIALES no es una cuenta de servicio válida: ${e.message}")
                null
            }
        }

        fun desdeJson(texto: String): PushFirebase {
            val j: JsonObject = Json.parseToJsonElement(texto).jsonObject
            fun campo(n: String) = j[n]?.jsonPrimitive?.contentOrNull ?: error("Falta $n")
            val pem = campo("private_key")
                .replace("-----BEGIN PRIVATE KEY-----", "")
                .replace("-----END PRIVATE KEY-----", "")
                .replace("\\n", "")
                .replace(Regex("\\s"), "")
            val llave = KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(Base64.getDecoder().decode(pem))) as RSAPrivateKey
            return PushFirebase(campo("project_id"), campo("client_email"), llave, j["token_uri"]?.jsonPrimitive?.contentOrNull ?: "https://oauth2.googleapis.com/token")
        }
    }
}

/** `POST /usuarios/yo/push-token {token}` -> 204. Cualquier usuario con sesión registra su teléfono. */
fun Route.pushRoutes(tokens: TokensPush) {
    post("/usuarios/yo/push-token") {
        val req = try {
            call.receive<TokenPush>()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            call.respond(HttpStatusCode.BadRequest, "Solicitud inválida")
            return@post
        }
        val token = req.token.trim()
        if (token.isEmpty() || token.length > 4_096) {
            call.respond(HttpStatusCode.BadRequest, "Token inválido")
            return@post
        }
        tokens.registrar(call.session.username, token)
        call.respond(HttpStatusCode.NoContent)
    }
}
