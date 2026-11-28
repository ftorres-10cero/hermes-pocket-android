package es.agentesia.tool.camera

import android.Manifest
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
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull

/** Reglas de los argumentos de `camera.capture`, separadas para probarlas en la JVM. */
object CameraArgs {
    val MODES = listOf("photo", "video")
    val LENSES = listOf("back", "front")
    const val MAX_COUNTDOWN = 5
    const val MAX_VIDEO_SECONDS = 20
    const val DEFAULT_VIDEO_SECONDS = 10

    fun validate(arguments: JsonObject): String? {
        val unknown = arguments.keys - setOf("mode", "lens", "countdown_seconds", "max_seconds")
        if (unknown.isNotEmpty()) return "Argumentos no admitidos: $unknown"
        val mode = arguments.string("mode") ?: return "Indica mode"
        if (mode !in MODES) return "mode debe ser uno de $MODES"
        if ("lens" in arguments && arguments.string("lens") !in LENSES) return "lens debe ser uno de $LENSES"
        if ("countdown_seconds" in arguments && int(arguments, "countdown_seconds") !in 0..MAX_COUNTDOWN) {
            return "countdown_seconds debe ser un entero entre 0 y $MAX_COUNTDOWN"
        }
        if ("max_seconds" in arguments) {
            if (mode != "video") return "max_seconds solo se usa con mode=video"
            if (int(arguments, "max_seconds") !in 1..MAX_VIDEO_SECONDS) return "max_seconds debe ser un entero entre 1 y $MAX_VIDEO_SECONDS"
        }
        return null
    }

    fun request(id: Long, arguments: JsonObject) = CaptureRequest(
        id = id,
        video = arguments.string("mode") == "video",
        frontLens = arguments.string("lens") == "front",
        countdownSeconds = int(arguments, "countdown_seconds") ?: 0,
        maxSeconds = int(arguments, "max_seconds") ?: DEFAULT_VIDEO_SECONDS,
    )

    /** Espera máxima de la herramienta: por debajo de los 30 s del ejecutor para responder a tiempo. */
    const val WAIT_MS = 28_500L

    private fun int(arguments: JsonObject, key: String): Int? =
        (arguments[key] as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull
}

/**
 * `camera.capture`: abre la pantalla de captura de la app, que hace la foto o el vídeo tras una
 * cuenta atrás visible (el usuario puede cancelar) y lo guarda en la galería. Solo devuelve metadatos.
 */
class CameraCaptureTool(
    context: Context,
    private val isForeground: () -> Boolean,
) : DeviceTool {
    private val context = context.applicationContext

    override val descriptor = ToolDescriptor(
        name = "camera.capture",
        version = "1",
        description = "Hace una foto o un vídeo corto (hasta ${CameraArgs.MAX_VIDEO_SECONDS} s) con la cámara del móvil y lo guarda " +
            "en la galería. El usuario ve la vista previa y puede cancelar. Devuelve solo metadatos, nunca la imagen.",
        risk = RiskLevel.HIGH,
        requiresConfirmation = true,
        parameters = schema {
            string("mode", "photo o video", enum = CameraArgs.MODES, required = true)
            string("lens", "Cámara trasera (back, por defecto) o delantera (front)", enum = CameraArgs.LENSES)
            integer("countdown_seconds", "Cuenta atrás antes de disparar (0-${CameraArgs.MAX_COUNTDOWN})", 0, CameraArgs.MAX_COUNTDOWN)
            integer("max_seconds", "Duración del vídeo (1-${CameraArgs.MAX_VIDEO_SECONDS}, por defecto ${CameraArgs.DEFAULT_VIDEO_SECONDS})", 1, CameraArgs.MAX_VIDEO_SECONDS)
        },
    )

    override val permissionsAnyOf = listOf(Manifest.permission.CAMERA)

    override fun validate(arguments: JsonObject) = CameraArgs.validate(arguments)

    override fun describe(arguments: JsonObject): String {
        val lens = if (arguments.string("lens") == "front") "delantera" else "trasera"
        return if (arguments.string("mode") == "video") {
            "Grabar un vídeo de ${arguments["max_seconds"] ?: CameraArgs.DEFAULT_VIDEO_SECONDS} s con la cámara $lens"
        } else {
            "Hacer una foto con la cámara $lens"
        }
    }

    override suspend fun execute(arguments: JsonObject): ToolOutcome {
        if (!isForeground()) return ToolOutcome.Failure(ToolErrorCodes.USER_UNAVAILABLE, "La app no está en primer plano")
        if (!context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)) {
            return ToolOutcome.Failure(ToolErrorCodes.UNAVAILABLE, "Este dispositivo no tiene cámara")
        }
        val (request, deferred) = CameraSession.begin { CameraArgs.request(it, arguments) }
            ?: return ToolOutcome.Failure(ToolErrorCodes.UNAVAILABLE, "Ya hay una captura en curso")
        try {
            context.startActivity(
                Intent(context, CameraCaptureActivity::class.java)
                    .putExtra(CameraCaptureActivity.EXTRA_REQUEST_ID, request.id)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        } catch (e: ActivityNotFoundException) {
            CameraSession.abandon(request.id)
            return ToolOutcome.Failure(ToolErrorCodes.UNAVAILABLE, "No se pudo abrir la cámara")
        }
        val outcome = withTimeoutOrNull(CameraArgs.WAIT_MS) { deferred.await() }
        return when (outcome) {
            is CaptureOutcome.Saved -> ToolOutcome.Success(outcome.result)
            is CaptureOutcome.Failed -> ToolOutcome.Failure(outcome.code, outcome.message)
            null -> {
                CameraSession.abandon(request.id)
                ToolOutcome.Failure(ToolErrorCodes.TIMEOUT, "La captura no terminó a tiempo")
            }
        }
    }
}
