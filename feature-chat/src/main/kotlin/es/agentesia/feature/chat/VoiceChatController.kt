package es.agentesia.feature.chat

import es.agentesia.feature.voice.SpeechText
import es.agentesia.feature.voice.VoiceInputState
import es.agentesia.feature.voice.VoiceManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.cancellation.CancellationException

enum class VoicePhase { LISTENING, THINKING, SPEAKING }

/** Estado de la charla de voz manos libres (pestaña «Voz»). */
data class VoiceChatUi(
    val active: Boolean = false,
    val phase: VoicePhase = VoicePhase.LISTENING,
    val muted: Boolean = false,
    /** Última frase reconocida y última respuesta del agente, para mostrarlas en pantalla. */
    val userText: String = "",
    val agentText: String = "",
)

/**
 * Bucle de la charla de voz: escuchar → enviar → leer la respuesta → escuchar. Vive en el ámbito de
 * la app (no en el ViewModel) para seguir activo al cambiar de pestaña o de app; el servicio en
 * primer plano de `app` mantiene el acceso al micrófono mientras [state] está activo.
 *
 * Mientras lee una respuesta se puede interrumpir ([interrupt]); lo que falta queda en
 * [VoiceManager.resumable] y se reanuda con [resume] o diciendo «continúa» / «sigue».
 */
class VoiceChatController(
    private val scope: CoroutineScope,
    private val backend: ChatBackend,
    private val conversation: ConversationRepository,
    private val voice: VoiceManager,
) {
    private val _state = MutableStateFlow(VoiceChatUi())
    val state: StateFlow<VoiceChatUi> = _state.asStateFlow()

    private val resumeRequested = MutableStateFlow(false)
    private var job: Job? = null

    /** Requiere permiso de micrófono. */
    fun start() {
        if (job?.isActive == true) return
        voice.clearError()
        _state.update { it.copy(active = true, phase = VoicePhase.LISTENING) }
        job = scope.launch {
            try {
                run()
            } finally {
                _state.update { it.copy(active = false) }
                resumeRequested.value = false
                voice.interruptSpeaking()
            }
        }
    }

    fun stop() {
        job?.cancel()
        job = null
    }

    fun setMuted(muted: Boolean) = _state.update { it.copy(muted = muted) }

    /** Corta la lectura de la respuesta; se puede reanudar después. */
    fun interrupt() {
        if (_state.value.phase == VoicePhase.SPEAKING) voice.interruptSpeaking()
    }

    /** Sigue leyendo la respuesta interrumpida (deja de escuchar si hacía falta). */
    fun resume() {
        if (voice.resumable.value == null) return
        if (_state.value.active) resumeRequested.value = true else voice.resumeSpeaking()
    }

    private suspend fun run() {
        while (true) {
            if (resumeRequested.value) {
                resumeRequested.value = false
                speakResumable()
                continue
            }
            if (_state.value.muted) {
                combine(_state, resumeRequested) { s, r -> !s.muted || r }.first { it }
                continue
            }
            _state.update { it.copy(phase = VoicePhase.LISTENING) }
            val text = listenUntilInterrupted()?.trim()
            if (text.isNullOrEmpty()) {
                if (voice.input.value is VoiceInputState.Error) return
                if (!resumeRequested.value) delay(RELISTEN_DELAY_MS)
                continue
            }
            if (voice.resumable.value != null && SpeechText.isResumeCommand(text)) {
                speakResumable()
                continue
            }
            // Una pregunta nueva descarta lo que quedara por leer de la anterior.
            voice.stopSpeaking()
            _state.update { it.copy(phase = VoicePhase.THINKING, userText = text) }
            val reply = sendAndAwaitReply(text) ?: continue
            _state.update { it.copy(phase = VoicePhase.SPEAKING, agentText = reply) }
            withTimeoutOrNull(SPEECH_TIMEOUT_MS) { voice.speakAndWait(reply) }
            delay(RELISTEN_DELAY_MS)
        }
    }

    private suspend fun speakResumable() {
        if (voice.resumable.value == null) return
        _state.update { it.copy(phase = VoicePhase.SPEAKING) }
        withTimeoutOrNull(SPEECH_TIMEOUT_MS) { voice.resumeSpeakingAndWait() }
        delay(RELISTEN_DELAY_MS)
    }

    /** Escucha una frase; si se silencia el micrófono o se pide reanudar a mitad, la descarta y devuelve `null`. */
    private suspend fun listenUntilInterrupted(): String? = coroutineScope {
        val listening = async { voice.listen() }
        val watcher = launch {
            combine(_state, resumeRequested) { s, r -> s.muted || r }.first { it }
            listening.cancel()
        }
        try {
            listening.await()
        } catch (e: CancellationException) {
            currentCoroutineContext().ensureActive()
            null
        } finally {
            watcher.cancel()
        }
    }

    /** Envía [text] y espera la respuesta final; `null` si hubo error del servidor o pasó el tiempo. */
    private suspend fun sendAndAwaitReply(text: String): String? = coroutineScope {
        // Se suscribe antes de enviar para no perder una respuesta que llegue enseguida.
        val reply = async(start = CoroutineStart.UNDISPATCHED) {
            withTimeoutOrNull(REPLY_TIMEOUT_MS) {
                merge(
                    conversation.finalReplies,
                    conversation.items.drop(1).filter { (it.lastOrNull() as? ChatItem.Notice)?.info == false }.map { "" },
                ).first()
            }
        }
        backend.sendText(text)
        reply.await()?.ifBlank { null }
    }

    private companion object {
        const val REPLY_TIMEOUT_MS = 120_000L
        const val SPEECH_TIMEOUT_MS = 120_000L
        const val RELISTEN_DELAY_MS = 400L
    }
}
