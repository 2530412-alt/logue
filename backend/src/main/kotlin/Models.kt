package com.logue

import kotlinx.serialization.Serializable

/** Roles del sistema. En el SRS: CIUDADANO = Ciudadano, OPERADOR = Repartidor, ADMIN = Delegado. */
object Roles {
    const val CIUDADANO = "CIUDADANO"
    const val OPERADOR = "OPERADOR"
    const val ADMIN = "ADMIN"
}

/**
 * Usuario guardado en `users.json`. Solo se guarda el hash BCrypt de la contraseña (USR-15),
 * nunca el texto. Para generar un hash: `gradlew run --args="hash MiContraseña"`.
 */
@Serializable
data class User(
    val username: String,
    val passwordHash: String,
    val role: String,
    // Datos del perfil (USR-21). Los usuarios de prueba de users.json no los traen, por eso tienen valor por omisión.
    val nombre: String = "",
    val telefono: String = "",
    val calle: String = "",
    val colonia: String = "",
    /** ACTIVA, EN_REVISION (registro nuevo, USR-11) o INACTIVA. Ver [EstadoCuenta]. */
    val estado: String = EstadoCuenta.ACTIVA,
    // --- Servicio de correo e inicio con Google (opcionales: los users.json anteriores siguen sirviendo) ---
    /** Correo electrónico de la cuenta (avisos, códigos y «Iniciar sesión con Google»). */
    val correo: String = "",
    /** `true` cuando el usuario escribió el código que le llegó al correo (o entró con esa cuenta de Google). */
    val correoVerificado: Boolean = false,
    // --- Punto 17: ubicación GPS de la casa (la guarda el ciudadano desde su teléfono) ---
    val lat: Double? = null,
    val lon: Double? = null
)

/** Estados de una cuenta. Una cuenta nueva queda EN_REVISION hasta que el delegado valida su comprobante (USR-11). */
object EstadoCuenta {
    const val ACTIVA = "ACTIVA"
    const val EN_REVISION = "EN_REVISION"
    const val INACTIVA = "INACTIVA"
}

/** Respuesta de `POST /registro` (201): la cuenta existe pero queda en revisión (USR-08, USR-11). */
@Serializable
data class RegistroResponse(val username: String, val estado: String, val pagoId: String)

/** Perfil de la cuenta (USR-21): `GET /usuarios/yo`. */
@Serializable
data class Perfil(
    val username: String,
    val role: String,
    val nombre: String,
    val telefono: String,
    val calle: String,
    val colonia: String,
    val estado: String,
    val correo: String = "",
    val correoVerificado: Boolean = false,
    val lat: Double? = null,
    val lon: Double? = null
)

/** Cuerpo de `PATCH /usuarios/yo`: solo se cambian los campos que vengan. */
@Serializable
data class PerfilCambio(
    val nombre: String? = null,
    val telefono: String? = null,
    val calle: String? = null,
    val colonia: String? = null,
    /** Al cambiar el correo deja de estar verificado y se manda un código nuevo. Vacío = quitarlo. */
    val correo: String? = null
)

/** Cuerpo de `PATCH /usuarios/{username}/estado` (solo el delegado). */
@Serializable
data class CambioEstado(val estado: String)

/** Cuerpo de `POST /recuperacion/solicitar` (USR-12): usuario, teléfono de 10 dígitos o correo. El código llega solo al correo verificado. */
@Serializable
data class RecuperacionSolicitud(val cuenta: String)

/** Cuerpo de `POST /recuperacion/confirmar` (USR-12). */
@Serializable
data class RecuperacionConfirmacion(val cuenta: String, val codigo: String, val contrasena: String)

/**
 * [captcha]: respuesta de reCAPTCHA ("No soy un robot"). La exige el servidor solo a los
 * navegadores (la app web), si la variable RECAPTCHA_SECRET está configurada. Ver Google.kt.
 */
@Serializable
data class LoginRequest(val username: String, val password: String, val captcha: String? = null)

/**
 * Respuesta de `POST /login`. La app guarda el [token] y lo manda en cada petición como
 * `Authorization: Bearer <token>` (USR-16). [expiresIn] son los segundos que dura el token.
 */
@Serializable
data class LoginResponse(val username: String, val role: String, val token: String, val expiresIn: Long)

/** Respuesta de `GET /salud`: confirma que el servidor está vivo y qué commit quedó desplegado (SRV-13). */
@Serializable
data class Salud(
    val estado: String,
    val servicio: String,
    val plataforma: String,
    val commit: String?,
    val segundosActivo: Long,
    /** `true` si los datos se guardan en Postgres (DATABASE_URL); si no, solo en disco. */
    val baseDatos: Boolean = false,
    /** `true` si los datos ya viven en las tablas de la Fase 2 (usuarios, calles, solicitudes, pagos). */
    val tablas: Boolean = false
)

/** Datos de un pago predial guardado: la foto del recibo vive en disco, con este mismo id. */
@Serializable
data class PagoPredial(
    val id: String,
    val username: String,
    val folio: String,
    val fecha: String,
    val tipo: String,
    val tamano: Long,
    // --- Fase 5 (opcionales: los pagos guardados antes siguen sirviendo) ---
    /** EN_REVISION, APROBADO o RECHAZADO (ver [EstadoPago]). */
    val estado: String = EstadoPago.EN_REVISION,
    /** Año que cubre el pago (el «01/01/AAAA» del recibo). */
    val anioPagado: Int? = null,
    /** Por qué quedó así (lo que encontró el OCR, o lo que escribió el delegado). */
    val motivo: String? = null,
    /** Texto que se leyó del recibo (recortado), para que el delegado vea qué entendió el sistema. */
    val textoLeido: String? = null,
    /** "sistema" si se validó solo, o el usuario del delegado que lo revisó. */
    val revisadoPor: String? = null,
    val revisadoEn: String? = null
)
