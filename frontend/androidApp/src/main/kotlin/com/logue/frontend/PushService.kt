package com.logue.frontend

import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage

/**
 * NOTIFICACIONES PUSH (SRS: RI-012, RF-016, RF-021; caso de prueba CP-012).
 *
 * El servidor (backend/Push.kt) manda por Firebase Cloud Messaging cada aviso de la app: pipa programada,
 * en camino, entregada, no entregada, cuenta aprobada... Llegan aunque la app esté cerrada.
 *
 * Para activarlas: crear el proyecto en Firebase, agregar la app Android com.logue.frontend, poner
 * google-services.json en frontend/androidApp/ y la cuenta de servicio en la variable
 * FIREBASE_CREDENCIALES de Render. Sin eso, la app sigue con las notificaciones locales.
 */
class PushService : FirebaseMessagingService() {

    /** Con la app abierta Firebase no muestra la notificación solo: se muestra con el mismo canal de AquaGo. */
    override fun onMessageReceived(message: RemoteMessage) {
        val titulo = message.notification?.title ?: message.data["titulo"] ?: return
        val texto = message.notification?.body ?: message.data["texto"].orEmpty()
        PlataformaAndroid.iniciar(applicationContext, null)
        Plataforma.notificar(titulo, texto)
    }

    /** El token cambió (app reinstalada, datos borrados): se registra en el servidor la próxima vez que haya sesión. */
    override fun onNewToken(token: String) {
        PlataformaAndroid.iniciar(applicationContext, null)
        Plataforma.almacen.guardar("token_push", token)
    }

    companion object {
        /** Entrega el token del teléfono. Si Firebase no está configurado (sin google-services.json), no hace nada. */
        fun obtenerToken(alTener: (String) -> Unit) {
            try {
                FirebaseMessaging.getInstance().token.addOnSuccessListener { t -> if (!t.isNullOrBlank()) alTener(t) }
            } catch (e: IllegalStateException) {
                // FirebaseApp no inicializado: falta google-services.json
            }
        }
    }
}
