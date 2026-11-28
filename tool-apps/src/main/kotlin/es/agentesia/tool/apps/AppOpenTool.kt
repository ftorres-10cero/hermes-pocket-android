package es.agentesia.tool.apps

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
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
import java.text.Normalizer

/**
 * `app.open`: abre una app instalada mediante su Intent de lanzamiento.
 * Solo se permiten apps con actividad de lanzador; nunca Intents arbitrarios del agente.
 */
class AppOpenTool(
    context: Context,
    private val isForeground: () -> Boolean,
) : DeviceTool {
    private val context = context.applicationContext
    private val pm = this.context.packageManager

    override val descriptor = ToolDescriptor(
        name = "app.open",
        version = "1",
        description = "Abre una aplicación instalada, indicada por paquete Android o por su nombre visible.",
        risk = RiskLevel.MEDIUM,
        requiresConfirmation = true,
        parameters = schema {
            string("package", "Nombre de paquete, p. ej. com.spotify.music")
            string("name", "Nombre visible de la app, p. ej. Spotify")
        },
    )

    override fun validate(arguments: JsonObject): String? {
        val unknown = arguments.keys - setOf("package", "name")
        if (unknown.isNotEmpty()) return "Argumentos no admitidos: $unknown"
        val pkg = arguments.string("package")
        val name = arguments.string("name")
        if (pkg == null && name.isNullOrBlank()) return "Indica package o name"
        if (pkg != null && !PACKAGE_REGEX.matches(pkg)) return "Nombre de paquete no válido"
        return null
    }

    /** La app que se abriría; si no se encuentra, `null` y la ejecución falla con `unavailable`. */
    override fun targetPackage(arguments: JsonObject): String? = resolve(arguments)?.packageName

    override fun describe(arguments: JsonObject): String {
        val target = resolve(arguments)
        return "Abrir ${target?.label ?: arguments.string("name") ?: arguments.string("package")}"
    }

    override suspend fun execute(arguments: JsonObject): ToolOutcome {
        if (!isForeground()) return ToolOutcome.Failure(ToolErrorCodes.USER_UNAVAILABLE, "La app no está en primer plano")
        val target = resolve(arguments)
            ?: return ToolOutcome.Failure(ToolErrorCodes.UNAVAILABLE, "Aplicación no instalada")
        val intent = pm.getLaunchIntentForPackage(target.packageName)
            ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ?: return ToolOutcome.Failure(ToolErrorCodes.UNAVAILABLE, "La aplicación no se puede abrir")
        return try {
            context.startActivity(intent)
            ToolOutcome.Success(buildJsonObject {
                put("opened", true)
                put("package", target.packageName)
                put("label", target.label)
            })
        } catch (e: ActivityNotFoundException) {
            ToolOutcome.Failure(ToolErrorCodes.UNAVAILABLE, "La aplicación no se puede abrir")
        }
    }

    private data class Target(val packageName: String, val label: String)

    private fun resolve(arguments: JsonObject): Target? {
        arguments.string("package")?.let { pkg ->
            if (pm.getLaunchIntentForPackage(pkg) == null) return null
            return Target(pkg, labelOf(pkg) ?: pkg)
        }
        val wanted = normalize(arguments.string("name") ?: return null)
        val launchable = pm.queryIntentActivities(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER),
            PackageManager.MATCH_DEFAULT_ONLY,
        ).map { Target(it.activityInfo.packageName, it.loadLabel(pm).toString()) }.distinctBy { it.packageName }
        return launchable.firstOrNull { normalize(it.label) == wanted }
            ?: launchable.filter { normalize(it.label).contains(wanted) }.singleOrNull()
    }

    private fun labelOf(pkg: String): String? = try {
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
    } catch (e: PackageManager.NameNotFoundException) {
        null
    }

    private fun normalize(text: String) =
        Normalizer.normalize(text.trim().lowercase(), Normalizer.Form.NFD).replace(DIACRITICS, "")

    private companion object {
        val PACKAGE_REGEX = Regex("^[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z0-9_]+)+$")
        val DIACRITICS = Regex("\\p{Mn}+")
    }
}
