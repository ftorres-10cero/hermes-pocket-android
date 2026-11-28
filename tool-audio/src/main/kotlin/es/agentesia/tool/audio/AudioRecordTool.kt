package es.agentesia.tool.audio

import android.Manifest
import android.content.Context
import es.agentesia.core.model.RiskLevel
import es.agentesia.core.model.ToolDescriptor
import es.agentesia.core.model.ToolErrorCodes
import es.agentesia.core.tools.DeviceTool
import es.agentesia.core.tools.ToolOutcome
import es.agentesia.core.tools.schema
import es.agentesia.core.tools.string
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put

/** Reglas de los argumentos de `audio.record`, separadas para probarlas en la JVM. */
object AudioRecordArgs {
    val ACTIONS = listOf("start", "stop", "status")
    const val MAX_SECONDS = 600

    fun validate(arguments: JsonObject): String? {
        val unknown = arguments.keys - setOf("action", "max_seconds")
        if (unknown.isNotEmpty()) return "Argumentos no admitidos: $unknown"
        val action = arguments.string("action") ?: return "Indica action"
        if (action !in ACTIONS) return "action debe ser uno de $ACTIONS"
        val max = arguments["max_seconds"] ?: return null
        if (action != "start") return "max_seconds solo se usa con start"
        val seconds = (max as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull
        return if (seconds == null || seconds !in 1..MAX_SECONDS) "max_seconds debe ser un entero entre 1 y $MAX_SECONDS" else null
    }

    fun maxSeconds(arguments: JsonObject): Int =
        (arguments["max_seconds"] as? JsonPrimitive)?.intOrNull ?: RecordingService.DEFAULT_MAX_SECONDS
}

/**
 * `audio.record`: grabadora dentro de la app. `start` arranca [RecordingService], `stop` la para y
 * devuelve el archivo, `status` informa. Si la grabación se paró sola (tope de duración o botón de
 * la notificación), el siguiente `stop` devuelve igualmente ese archivo.
 */
class AudioRecordTool(
    context: Context,
    private val isForeground: () -> Boolean,
    /** `true` mientras la voz del chat está escuchando: no se comparte el micrófono. */
    private val isVoiceListening: () -> Boolean,
    private val hub: RecordingHub = RecordingHub.shared,
) : DeviceTool {
    private val context = context.applicationContext

    override val descriptor = ToolDescriptor(
        name = "audio.record",
        version = "1",
        description = "Graba audio con el micrófono del móvil: start empieza (con notificación visible), " +
            "stop termina y devuelve el archivo, status informa. Tope de ${AudioRecordArgs.MAX_SECONDS} s.",
        risk = RiskLevel.HIGH,
        requiresConfirmation = true,
        parameters = schema {
            string("action", "start, stop o status", enum = AudioRecordArgs.ACTIONS, required = true)
            integer("max_seconds", "Duración máxima en segundos (solo start; 1-${AudioRecordArgs.MAX_SECONDS}, por defecto ${RecordingService.DEFAULT_MAX_SECONDS})", 1, AudioRecordArgs.MAX_SECONDS)
        },
    )

    override val permissionsAnyOf = listOf(Manifest.permission.RECORD_AUDIO)

    override fun validate(arguments: JsonObject) = AudioRecordArgs.validate(arguments)

    override fun describe(arguments: JsonObject): String = when (arguments.string("action")) {
        "start" -> "Empezar a grabar audio (máximo ${AudioRecordArgs.maxSeconds(arguments)} s)"
        "stop" -> "Terminar la grabación de audio"
        else -> "Consultar la grabación de audio"
    }

    override suspend fun execute(arguments: JsonObject): ToolOutcome = when (arguments.string("action")) {
        "start" -> start(AudioRecordArgs.maxSeconds(arguments))
        "stop" -> stop()
        else -> status()
    }

    private suspend fun start(maxSeconds: Int): ToolOutcome {
        if (hub.isRecording) return ToolOutcome.Failure(ToolErrorCodes.UNAVAILABLE, "Ya hay una grabación en curso")
        if (!isForeground()) return ToolOutcome.Failure(ToolErrorCodes.USER_UNAVAILABLE, "La app no está en primer plano")
        if (isVoiceListening()) return ToolOutcome.Failure(ToolErrorCodes.UNAVAILABLE, "El micrófono está en uso por la voz del chat")
        hub.clearError()
        hub.takeLast()
        RecordingService.start(context, maxSeconds)
        val status = withTimeoutOrNull(START_TIMEOUT_MS) {
            hub.status.first { it is RecorderStatus.Recording || (it as? RecorderStatus.Idle)?.error != null }
        } ?: return ToolOutcome.Failure(ToolErrorCodes.FAILED, "La grabación no llegó a empezar")
        return when (status) {
            is RecorderStatus.Recording -> ToolOutcome.Success(buildJsonObject {
                put("recording", true)
                put("uri", status.uri)
                put("max_seconds", status.maxSeconds)
            })
            is RecorderStatus.Idle -> ToolOutcome.Failure(ToolErrorCodes.FAILED, status.error ?: "No se pudo grabar")
        }
    }

    private suspend fun stop(): ToolOutcome {
        if (hub.isRecording) {
            RecordingService.stop(context)
            withTimeoutOrNull(START_TIMEOUT_MS) { hub.status.first { it is RecorderStatus.Idle } }
                ?: return ToolOutcome.Failure(ToolErrorCodes.FAILED, "La grabación no se detuvo")
        }
        val error = (hub.status.value as? RecorderStatus.Idle)?.error
        val last = hub.takeLast()
            ?: return ToolOutcome.Failure(if (error != null) ToolErrorCodes.FAILED else ToolErrorCodes.UNAVAILABLE, error ?: "No hay ninguna grabación en curso")
        return ToolOutcome.Success(finished(last))
    }

    private fun status(): ToolOutcome = ToolOutcome.Success(
        when (val s = hub.status.value) {
            is RecorderStatus.Recording -> buildJsonObject {
                put("recording", true)
                put("uri", s.uri)
                put("duration_ms", hub.elapsedMs(s))
            }
            is RecorderStatus.Idle -> buildJsonObject { put("recording", false) }
        },
    )

    private fun finished(f: FinishedRecording) = buildJsonObject {
        put("recording", false)
        put("uri", f.uri)
        put("duration_ms", f.durationMs)
        put("size_bytes", f.sizeBytes)
        put("mime", f.mime)
    }

    private companion object {
        const val START_TIMEOUT_MS = 5_000L
    }
}
