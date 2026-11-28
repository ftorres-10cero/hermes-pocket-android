package es.agentesia.tool.audio

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** Grabación terminada, tal como se devuelve al agente. */
data class FinishedRecording(val uri: String, val durationMs: Long, val sizeBytes: Long, val mime: String)

sealed interface RecorderStatus {
    /** [last]: última grabación terminada que aún no se ha entregado; [error]: fallo del último intento. */
    data class Idle(val last: FinishedRecording? = null, val error: String? = null) : RecorderStatus

    data class Recording(val uri: String, val startedAtMillis: Long, val maxSeconds: Int) : RecorderStatus
}

/**
 * Estado compartido entre [RecordingService] (que graba) y [AudioRecordTool] (que atiende al agente).
 * Vive en el proceso: el servicio lo instancia Android, así que ambos usan [shared].
 */
class RecordingHub(private val clock: () -> Long = System::currentTimeMillis) {
    private val _status = MutableStateFlow<RecorderStatus>(RecorderStatus.Idle())
    val status: StateFlow<RecorderStatus> = _status.asStateFlow()

    val isRecording: Boolean get() = _status.value is RecorderStatus.Recording

    fun started(uri: String, maxSeconds: Int) {
        _status.value = RecorderStatus.Recording(uri, clock(), maxSeconds)
    }

    fun finished(recording: FinishedRecording) {
        _status.value = RecorderStatus.Idle(last = recording)
    }

    fun failed(message: String) {
        _status.value = RecorderStatus.Idle(error = message)
    }

    /** Limpia el error del intento anterior antes de uno nuevo. */
    fun clearError() = _status.update { if (it is RecorderStatus.Idle) it.copy(error = null) else it }

    /** Devuelve la última grabación terminada y la marca como entregada. */
    fun takeLast(): FinishedRecording? {
        val current = _status.value as? RecorderStatus.Idle ?: return null
        _status.value = current.copy(last = null)
        return current.last
    }

    fun elapsedMs(recording: RecorderStatus.Recording): Long = (clock() - recording.startedAtMillis).coerceAtLeast(0)

    companion object {
        val shared = RecordingHub()
    }
}
