package es.agentesia.tool.apps

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import es.agentesia.core.model.RiskLevel
import es.agentesia.core.model.ToolDescriptor
import es.agentesia.core.model.ToolErrorCodes
import es.agentesia.core.tools.DeviceTool
import es.agentesia.core.tools.ToolOutcome
import es.agentesia.core.tools.schema
import es.agentesia.core.tools.string
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * `maps.open`: búsqueda (`query`) o ruta hacia un destino (`destination`).
 * Las búsquedas usan `geo:` para que el usuario elija su app de mapas; las rutas usan la
 * URL universal de Google Maps, que abre la app si está instalada o el navegador si no.
 */
class MapsOpenTool(
    context: Context,
    private val isForeground: () -> Boolean,
) : DeviceTool {
    private val context = context.applicationContext

    override val descriptor = ToolDescriptor(
        name = "maps.open",
        version = "1",
        description = "Abre la app de mapas con una búsqueda o con la ruta hacia un destino.",
        risk = RiskLevel.MEDIUM,
        requiresConfirmation = true,
        parameters = schema {
            string("query", "Lugar o búsqueda, p. ej. «farmacias cerca»")
            string("destination", "Dirección o lugar de destino para calcular la ruta")
            string("mode", "Medio de transporte para la ruta", enum = MODES.keys.toList())
        },
    )

    override fun validate(arguments: JsonObject): String? {
        val unknown = arguments.keys - setOf("query", "destination", "mode")
        if (unknown.isNotEmpty()) return "Argumentos no admitidos: $unknown"
        val query = arguments.string("query")
        val destination = arguments.string("destination")
        if (query.isNullOrBlank() == destination.isNullOrBlank()) return "Indica query o destination (solo uno)"
        val mode = arguments["mode"] ?: return null
        if (destination == null) return "mode solo se usa con destination"
        return if (arguments.string("mode") in MODES) null else "mode debe ser uno de ${MODES.keys} (recibido $mode)"
    }

    override fun describe(arguments: JsonObject): String {
        arguments.string("destination")?.let { dest ->
            val mode = MODES[arguments.string("mode")]?.second
            return "Abrir mapas con ruta hacia «$dest»" + (mode?.let { " $it" } ?: "")
        }
        return "Buscar «${arguments.string("query")}» en mapas"
    }

    override suspend fun execute(arguments: JsonObject): ToolOutcome {
        if (!isForeground()) return ToolOutcome.Failure(ToolErrorCodes.USER_UNAVAILABLE, "La app no está en primer plano")
        val destination = arguments.string("destination")
        val uri = if (destination != null) {
            Uri.parse("https://www.google.com/maps/dir/").buildUpon()
                .appendQueryParameter("api", "1")
                .appendQueryParameter("destination", destination)
                .apply { MODES[arguments.string("mode")]?.let { appendQueryParameter("travelmode", it.first) } }
                .build()
        } else {
            Uri.parse("geo:0,0?q=" + Uri.encode(arguments.string("query")))
        }
        return try {
            context.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            ToolOutcome.Success(buildJsonObject { put("opened", true) })
        } catch (e: ActivityNotFoundException) {
            ToolOutcome.Failure(ToolErrorCodes.UNAVAILABLE, "No hay ninguna app de mapas instalada")
        }
    }

    private companion object {
        /** modo → (travelmode de Google Maps, texto para el usuario) */
        val MODES = mapOf(
            "driving" to ("driving" to "en coche"),
            "walking" to ("walking" to "a pie"),
            "bicycling" to ("bicycling" to "en bicicleta"),
            "transit" to ("transit" to "en transporte público"),
        )
    }
}
