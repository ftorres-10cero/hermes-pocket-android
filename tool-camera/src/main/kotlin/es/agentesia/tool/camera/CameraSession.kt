package es.agentesia.tool.camera

import kotlinx.coroutines.CompletableDeferred
import kotlinx.serialization.json.JsonObject

/** Petición de captura que [CameraCaptureTool] entrega a [CameraCaptureActivity]. */
data class CaptureRequest(
    val id: Long,
    val video: Boolean,
    val frontLens: Boolean,
    val countdownSeconds: Int,
    val maxSeconds: Int,
)

sealed interface CaptureOutcome {
    data class Saved(val result: JsonObject) : CaptureOutcome
    data class Failed(val code: String, val message: String) : CaptureOutcome
}

/**
 * Enlace entre la herramienta y la actividad de captura (que crea Android, así que no se le pueden
 * pasar objetos): una sola captura a la vez dentro del proceso.
 */
object CameraSession {
    private class Pending(val request: CaptureRequest, val result: CompletableDeferred<CaptureOutcome>)

    @Volatile
    private var pending: Pending? = null

    /** Lo pone la actividad: se llama si la herramienta deja de esperar (plazo agotado). */
    @Volatile
    var onAbandoned: (() -> Unit)? = null

    private var nextId = 1L

    @Synchronized
    fun begin(build: (Long) -> CaptureRequest): Pair<CaptureRequest, CompletableDeferred<CaptureOutcome>>? {
        if (pending?.result?.isActive == true) return null
        val request = build(nextId++)
        val deferred = CompletableDeferred<CaptureOutcome>()
        pending = Pending(request, deferred)
        return request to deferred
    }

    fun request(id: Long): CaptureRequest? = pending?.takeIf { it.request.id == id }?.request

    fun complete(id: Long, outcome: CaptureOutcome) {
        pending?.takeIf { it.request.id == id }?.result?.complete(outcome)
    }

    fun abandon(id: Long) {
        val current = pending?.takeIf { it.request.id == id } ?: return
        current.result.cancel()
        onAbandoned?.invoke()
    }
}
