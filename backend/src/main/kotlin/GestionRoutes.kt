package com.logue

import io.ktor.http.*
import io.ktor.server.application.*
import io.ktor.server.request.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import kotlinx.serialization.Serializable
import java.time.LocalDate
import kotlin.coroutines.cancellation.CancellationException

/** Cuerpo de `POST /calles` (el delegado agrega una calle). */
@Serializable
data class NuevaCalle(val nombre: String)

private suspend inline fun <reified T : Any> ApplicationCall.cuerpo(): T? = try {
    receive<T>()
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    respond(HttpStatusCode.BadRequest, "Solicitud inválida")
    null
}

private fun fechaValida(texto: String?): String? =
    texto?.trim()?.takeIf { it.isNotEmpty() }?.let { runCatching { LocalDate.parse(it).toString() }.getOrNull() }

/** Datos de la portada: públicos y sin información personal. */
fun Route.publicoRoutes(gestion: Gestion) {
    // GET /publico/resumen -> {litrosMes, entregasMes, mes, calles}
    get("/publico/resumen") {
        call.response.headers.append(HttpHeaders.CacheControl, "max-age=300")
        call.respond(gestion.resumenPublico())
    }
}

/** Rutas de las fases 3, 6, 7, 9, 10 y 11. Todas dentro de authenticate(AUTH_JWT). */
fun Route.gestionRoutes(gestion: Gestion) {

    // ---------------- Fase 11: tablero ----------------
    get("/tablero") {
        if (!call.requireRole(Roles.ADMIN)) return@get
        call.respond(gestion.tablero())
    }

    // ---------------- Fase 3: estadísticas por calle ----------------
    // GET /estadisticas?desde=2026-11-01&hasta=2026-11-30&anio=2026
    get("/estadisticas") {
        if (!call.requireRole(Roles.ADMIN)) return@get
        val q = call.request.queryParameters
        val desde = fechaValida(q["desde"])
        val hasta = fechaValida(q["hasta"])
        if ((q["desde"]?.isNotBlank() == true && desde == null) || (q["hasta"]?.isNotBlank() == true && hasta == null)) {
            call.respond(HttpStatusCode.BadRequest, "Las fechas deben tener el formato AAAA-MM-DD")
            return@get
        }
        val anio = q["anio"]?.toIntOrNull()?.takeIf { it in 2000..2100 } ?: LocalDate.now(appZone()).year
        call.respond(gestion.estadisticas(desde, hasta, anio))
    }

    // ---------------- Fase 4: el delegado agrega calles ----------------
    post("/calles") {
        if (!call.requireRole(Roles.ADMIN)) return@post
        val req = call.cuerpo<NuevaCalle>() ?: return@post
        val nombre = req.nombre.trim().replace(Regex("\\s+"), " ")
        when {
            nombre.length < 3 || nombre.length > 60 || !nombre.any(Char::isLetter) ->
                call.respond(HttpStatusCode.BadRequest, "Escribe el nombre de la calle (de 3 a 60 letras)")
            Calles.catalogo().any { claveCalle(it.nombre) == claveCalle(nombre) } ->
                call.respond(HttpStatusCode.Conflict, "Esa calle ya está en la lista")
            !TablasDb.activa ->
                call.respond(HttpStatusCode.ServiceUnavailable, "Para agregar calles se necesita la base de datos")
            else -> {
                val calle = TablasDb.agregarCalle(nombre)
                if (calle == null) {
                    call.respond(HttpStatusCode.InternalServerError, "No se pudo guardar la calle")
                } else {
                    gestion.registrar(call.session.username, "CREAR", "CALLE", calle.id.toString(), calle.nombre)
                    call.respond(HttpStatusCode.Created, calle)
                }
            }
        }
    }

    // ---------------- Fase 5: pago predial ----------------
    // GET /pagos-prediales/estado -> situación del predial (el ciudadano la suya; el delegado, ?username=)
    get("/pagos-prediales/estado") {
        if (!call.requireRole(Roles.CIUDADANO, Roles.ADMIN)) return@get
        val me = call.session
        val pedido = call.request.queryParameters["username"]?.trim()?.takeIf { it.isNotEmpty() }
        call.respond(gestion.estadoPredial(if (me.role == Roles.ADMIN && pedido != null) pedido else me.username))
    }
    // GET /predial/adeudos -> todos los ciudadanos con su último año pagado y sus años de adeudo
    get("/predial/adeudos") {
        if (!call.requireRole(Roles.ADMIN)) return@get
        call.respond(gestion.adeudos())
    }
    // POST /pagos-prediales/{id}/revision {estado: APROBADO|RECHAZADO, anio?, motivo?} -> el delegado decide
    post("/pagos-prediales/{id}/revision") {
        if (!call.requireRole(Roles.ADMIN)) return@post
        val req = call.cuerpo<RevisionPago>() ?: return@post
        try {
            call.respond(gestion.revisarManual(call.parameters["id"].orEmpty(), req, call.session.username))
        } catch (ex: IllegalStateException) {
            call.respond(HttpStatusCode.BadRequest, ex.message ?: "No se pudo revisar")
        }
    }

    // ---------------- Punto 13: cambio de domicilio con autorización ----------------
    // POST /usuarios/yo/cambio-domicilio {calleNueva, motivo} -> 201 (PENDIENTE) | 400 | 409 ya hay una pendiente
    post("/usuarios/yo/cambio-domicilio") {
        if (!call.requireRole(Roles.CIUDADANO)) return@post
        val req = call.cuerpo<PeticionCambioDomicilio>() ?: return@post
        try {
            call.respond(HttpStatusCode.Created, gestion.solicitarCambioDomicilio(call.session.username, req))
        } catch (ex: IllegalStateException) {
            val msg = ex.message.orEmpty()
            call.respond(if (msg.contains("pendiente")) HttpStatusCode.Conflict else HttpStatusCode.BadRequest, msg)
        }
    }
    get("/usuarios/yo/cambio-domicilio") {
        if (!call.requireRole(Roles.CIUDADANO)) return@get
        call.respond(gestion.cambiosDomicilioDe(call.session.username))
    }
    // GET /cambios-domicilio?estado=PENDIENTE -> el delegado ve el domicilio actual y el nuevo
    get("/cambios-domicilio") {
        if (!call.requireRole(Roles.ADMIN)) return@get
        call.respond(gestion.listaCambiosDomicilio(call.request.queryParameters["estado"]?.trim()?.uppercase()?.takeIf { it.isNotEmpty() }))
    }
    // POST /cambios-domicilio/{id}/resolver {aprobar, comentario?}
    post("/cambios-domicilio/{id}/resolver") {
        if (!call.requireRole(Roles.ADMIN)) return@post
        val req = call.cuerpo<ResolucionCambioDomicilio>() ?: return@post
        try {
            call.respond(gestion.resolverCambioDomicilio(call.parameters["id"].orEmpty(), req, call.session.username))
        } catch (ex: IllegalStateException) {
            call.respond(HttpStatusCode.Conflict, ex.message ?: "No se pudo resolver")
        }
    }

    // ---------------- Fase 9: bitácora ----------------
    // GET /bitacora?entidad=SOLICITUD&usuario=admin&limite=200
    get("/bitacora") {
        if (!call.requireRole(Roles.ADMIN)) return@get
        val q = call.request.queryParameters
        call.respond(
            gestion.consultarBitacora(
                entidad = q["entidad"]?.trim()?.takeIf { it.isNotEmpty() },
                usuario = q["usuario"]?.trim()?.takeIf { it.isNotEmpty() },
                limite = q["limite"]?.toIntOrNull() ?: 200
            )
        )
    }

    // ---------------- Fase 10: avisos (cualquier rol: cada quien ve los suyos) ----------------
    get("/notificaciones") {
        call.respond(gestion.avisosDe(call.session))
    }
    post("/notificaciones/leidas") {
        gestion.marcarLeidos(call.session)
        call.respond(HttpStatusCode.NoContent)
    }

    // ---------------- Fase 7: papelera ----------------
    get("/papelera") {
        if (!call.requireRole(Roles.ADMIN)) return@get
        call.respond(gestion.contenidoPapelera())
    }
    post("/papelera/recuperar") {
        if (!call.requireRole(Roles.ADMIN)) return@post
        val req = call.cuerpo<PeticionRecuperar>() ?: return@post
        if (req.ids.isEmpty()) {
            call.respond(HttpStatusCode.BadRequest, "Elige qué quieres recuperar")
            return@post
        }
        call.respond(gestion.recuperar(req.ids, call.session.username))
    }
    post("/solicitudes/{id}/eliminar") {
        if (!call.requireRole(Roles.ADMIN)) return@post
        val e = gestion.eliminarSolicitud(call.parameters["id"].orEmpty(), call.session.username)
        if (e == null) call.respond(HttpStatusCode.NotFound, "La solicitud no existe") else call.respond(e)
    }
    post("/usuarios/{username}/eliminar") {
        if (!call.requireRole(Roles.ADMIN)) return@post
        try {
            val e = gestion.eliminarUsuario(call.parameters["username"].orEmpty(), call.session.username)
            if (e == null) call.respond(HttpStatusCode.NotFound, "La cuenta no existe") else call.respond(e)
        } catch (ex: IllegalStateException) {
            call.respond(HttpStatusCode.Conflict, ex.message ?: "No se puede eliminar")
        }
    }
    post("/pagos-prediales/{id}/eliminar") {
        if (!call.requireRole(Roles.ADMIN)) return@post
        val e = gestion.eliminarPago(call.parameters["id"].orEmpty(), call.session.username)
        if (e == null) call.respond(HttpStatusCode.NotFound, "El comprobante no existe") else call.respond(e)
    }

    // ---------------- Fase 6: respaldos ----------------
    get("/respaldos") {
        if (!call.requireRole(Roles.ADMIN)) return@get
        call.respond(gestion.listaRespaldos())
    }
    post("/respaldos") {
        if (!call.requireRole(Roles.ADMIN)) return@post
        val info = gestion.crearRespaldo("MANUAL", call.session.username)
        call.respond(if (info.estado == "EXITOSO") HttpStatusCode.Created else HttpStatusCode.InternalServerError, info)
    }
    // GET /respaldos/{id}/vista-previa?categorias=usuarios,solicitudes&modo=FALTANTES
    get("/respaldos/{id}/vista-previa") {
        if (!call.requireRole(Roles.ADMIN)) return@get
        val q = call.request.queryParameters
        val categorias = q["categorias"].orEmpty().split(',').filter { it.isNotBlank() }
        val modo = q["modo"]?.trim()?.uppercase()?.takeIf { it.isNotEmpty() } ?: MODO_FALTANTES
        val vista = gestion.vistaPrevia(call.parameters["id"].orEmpty(), categorias, modo)
        if (vista == null) call.respond(HttpStatusCode.NotFound, "El respaldo no existe") else call.respond(vista)
    }
    // POST /respaldos/{id}/restaurar {categorias, modo, confirmar: true}
    post("/respaldos/{id}/restaurar") {
        if (!call.requireRole(Roles.ADMIN)) return@post
        val req = call.cuerpo<PeticionRestauracion>() ?: return@post
        if (!req.confirmar) {
            call.respond(HttpStatusCode.BadRequest, "Revisa la vista previa y confirma la restauración")
            return@post
        }
        try {
            call.respond(gestion.restaurar(call.parameters["id"].orEmpty(), req, call.session.username))
        } catch (ex: IllegalStateException) {
            gestion.registrar(call.session.username, "RESTAURAR", "RESPALDO", call.parameters["id"].orEmpty(), ex.message.orEmpty(), resultado = "ERROR")
            call.respond(HttpStatusCode.Conflict, ex.message ?: "No se pudo restaurar")
        }
    }
}
