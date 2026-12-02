package com.logue.frontend

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp

/**
 * Calles de Las Camelinas. Es la misma lista que guarda el servidor (GET /calles); esta copia sirve
 * cuando no hay red (por ejemplo, para pedir pipa sin conexión). Cuando llega la del servidor, se usa esa.
 */
val CALLES_CAMELINAS = listOf(
    "Avenida Camelinas",
    "Calle Azalea",
    "Calle Azucena",
    "Calle Clavel",
    "Calle Gardenia",
    "Cerrada de Gardenias",
    "Calle Orquídea",
    "Calle Tulipán",
    "Calle Violeta",
    "Cerrada Violeta"
)

/** Opción para quien no encuentra su calle: puede escribirla y el delegado la agrega después. */
const val OTRA_CALLE = "Otra calle (escribirla)"

/** Última lista recibida del servidor (se comparte entre pantallas). */
object CallesCache {
    var lista: List<String> = CALLES_CAMELINAS
}

/** La lista de calles: la guardada al instante y, si hay red, la del servidor. */
@Composable
fun rememberCalles(): List<String> {
    var lista by remember { mutableStateOf(CallesCache.lista) }
    LaunchedEffect(Unit) {
        obtenerCalles()?.map { it.nombre }?.takeIf { it.isNotEmpty() }?.let {
            CallesCache.lista = it
            lista = it
        }
    }
    return lista
}

/** Quita acentos y mayúsculas para comparar calles ("Orquídea" = "orquidea"). */
internal fun normalizarCalle(texto: String): String {
    val sinAcentos = buildString {
        texto.lowercase().forEach { c ->
            append(
                when (c) {
                    'á', 'à', 'ä' -> 'a'
                    'é', 'è', 'ë' -> 'e'
                    'í', 'ì', 'ï' -> 'i'
                    'ó', 'ò', 'ö' -> 'o'
                    'ú', 'ù', 'ü' -> 'u'
                    'ñ' -> 'n'
                    else -> c
                }
            )
        }
    }
    return sinAcentos.replace(Regex("[^a-z0-9 ]"), " ").replace(Regex("\\s+"), " ").trim()
}

/**
 * Separa un domicilio guardado en (calle de la lista, número). Busca la calle más larga de la lista con la
 * que empieza el domicilio; también reconoce el nombre sin "Calle"/"Avenida" ("Gardenia 12").
 * Si no coincide con ninguna, devuelve (null, "").
 */
internal fun separarDomicilio(domicilio: String, calles: List<String>): Pair<String?, String> {
    val d = normalizarCalle(domicilio)
    if (d.isEmpty()) return null to ""
    fun sinTipo(n: String) = n.removePrefix("calle ").removePrefix("avenida ").removePrefix("av ")
    val candidatos = calles.flatMap { c ->
        val n = normalizarCalle(c)
        listOf(c to n, c to sinTipo(n)).distinct()
    }.sortedByDescending { it.second.length }
    val (calle, clave) = candidatos.firstOrNull { (_, n) -> n.isNotEmpty() && (d == n || d.startsWith("$n ")) }
        ?: return null to ""
    val numero = d.removePrefix(clave).trim().removePrefix("no ").removePrefix("num ").trim()
    return calle to numero
}

/** Arma el domicilio que se guarda: "Calle Gardenia 12" (o solo la calle si no hay número). */
internal fun unirDomicilio(calle: String, numero: String): String =
    listOf(calle.trim(), numero.trim()).filter { it.isNotEmpty() }.joinToString(" ")

/**
 * Campo de domicilio: la calle se ELIGE de la lista de Las Camelinas y solo se escribe el número.
 * Devuelve por [onCambio] el texto completo ("Calle Gardenia 12"), igual que antes, así el resto de la
 * app y el servidor no cambian. Si la calle no está en la lista, "Otra calle" permite escribirla.
 */
@Composable
fun CampoCalle(valor: String, onCambio: (String) -> Unit, calles: List<String> = rememberCalles()) {
    val inicial = remember(valor, calles) { separarDomicilio(valor, calles) }
    var calle by remember(calles) { mutableStateOf(inicial.first) }
    var numero by remember(calles) { mutableStateOf(inicial.second) }
    var otra by remember { mutableStateOf(false) }
    var otraTexto by remember { mutableStateOf(if (inicial.first == null) valor else "") }
    var abierto by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxWidth()) {
        Box(Modifier.fillMaxWidth()) {
            OutlinedTextField(
                value = if (otra) OTRA_CALLE else calle.orEmpty(),
                onValueChange = {},
                readOnly = true,
                singleLine = true,
                label = { Text("Calle") },
                placeholder = { Text("Elige tu calle") },
                leadingIcon = { AppIcon(Icono.UBICACION, AppColors.Accent, 18.dp) },
                trailingIcon = { Flecha(abierto) },
                shape = RoundedCornerShape(14.dp),
                colors = authFieldColors(),
                modifier = Modifier.fillMaxWidth()
            )
            // Capa encima: el campo es de solo lectura, así que el toque abre la lista
            Box(Modifier.matchParentSize().clickable { abierto = true })
            DropdownMenu(expanded = abierto, onDismissRequest = { abierto = false }) {
                calles.forEach { opcion ->
                    DropdownMenuItem(
                        text = {
                            Text(
                                opcion,
                                fontWeight = if (opcion == calle && !otra) FontWeight.Bold else FontWeight.Normal
                            )
                        },
                        onClick = {
                            calle = opcion
                            otra = false
                            abierto = false
                            onCambio(unirDomicilio(opcion, numero))
                        }
                    )
                }
                DropdownMenuItem(
                    text = { Text(OTRA_CALLE, color = AppColors.TextMuted) },
                    onClick = {
                        otra = true
                        abierto = false
                        onCambio(otraTexto.trim())
                    }
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        if (otra) {
            AquaGoTextField(
                value = otraTexto,
                onValueChange = { nuevo -> otraTexto = nuevo.take(120); onCambio(otraTexto.trim()) },
                label = "Calle y número",
                capitalization = KeyboardCapitalization.Sentences,
                supportingText = "El delegado agregará tu calle a la lista"
            )
        } else {
            OutlinedTextField(
                value = numero,
                onValueChange = { nuevo ->
                    numero = nuevo.take(20)
                    calle?.let { onCambio(unirDomicilio(it, numero)) }
                },
                singleLine = true,
                label = { Text("Número (o s/n)") },
                shape = RoundedCornerShape(14.dp),
                colors = authFieldColors(),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters),
                modifier = Modifier.fillMaxWidth()
            )
            if (calle == null && valor.isNotBlank()) {
                Spacer(Modifier.height(6.dp))
                Text(
                    "Tenías guardado «$valor». Elige tu calle de la lista.",
                    color = AppColors.TextMuted,
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }
    }
}

/** Flechita del campo de lista (dibujada: la letra Archivo no trae ▼). */
@Composable
private fun Flecha(arriba: Boolean) {
    Canvas(Modifier.size(12.dp)) {
        val w = size.width
        val h = size.height
        val p = Path().apply {
            if (arriba) {
                moveTo(0f, h * 0.7f); lineTo(w, h * 0.7f); lineTo(w / 2f, h * 0.25f)
            } else {
                moveTo(0f, h * 0.3f); lineTo(w, h * 0.3f); lineTo(w / 2f, h * 0.75f)
            }
            close()
        }
        drawPath(p, AppColors.Accent)
    }
}
