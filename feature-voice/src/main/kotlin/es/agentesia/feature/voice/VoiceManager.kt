package es.agentesia.feature.voice

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.Locale
import kotlin.coroutines.resume

sealed interface VoiceInputState {
    data object Idle : VoiceInputState

    /** El micrófono está activo; [partial] es la transcripción provisional. */
    data class Listening(val partial: String = "") : VoiceInputState

    data class Error(val message: String) : VoiceInputState
}

/**
 * Voz del MVP (doc 33, modo «pulsar para hablar»): la transcripción se hace en el dispositivo
 * con [SpeechRecognizer] y se envía como texto; las respuestas se leen con [TextToSpeech].
 * El envío de audio al servidor (`audio.input`) queda para la fase 2.
 *
 * Todos los métodos deben llamarse desde el hilo principal.
 */
class VoiceManager(
    context: Context,
    /** `true` si otra función de la app (la grabadora) está usando el micrófono. */
    private val microphoneBusy: () -> Boolean = { false },
) {
    private val context = context.applicationContext
    private var recognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var pendingSpeech: String? = null

    @Volatile
    private var speechDone: CompletableDeferred<Unit>? = null

    /** Texto que se está leyendo, id de su locución y posición (carácter) por la que va. */
    @Volatile
    private var currentText: String? = null

    @Volatile
    private var currentUtterance: String? = null

    @Volatile
    private var spokenUpTo = 0
    private var utteranceSeq = 0

    private val _speaking = MutableStateFlow(false)

    /** `true` mientras el motor de síntesis está leyendo una respuesta. */
    val speaking: StateFlow<Boolean> = _speaking.asStateFlow()

    private val _resumable = MutableStateFlow<String?>(null)

    /** Lo que quedó por leer de una respuesta interrumpida con [interruptSpeaking]; `null` si no hay nada. */
    val resumable: StateFlow<String?> = _resumable.asStateFlow()

    private val _input = MutableStateFlow<VoiceInputState>(VoiceInputState.Idle)
    val input: StateFlow<VoiceInputState> = _input.asStateFlow()

    val isRecognitionAvailable: Boolean get() = SpeechRecognizer.isRecognitionAvailable(context)

    /** Escucha una frase. Devuelve el texto reconocido o `null` si no hubo resultado. */
    suspend fun listen(locale: Locale = Locale.getDefault()): String? {
        if (!isRecognitionAvailable) {
            _input.value = VoiceInputState.Error(context.getString(R.string.voice_unavailable))
            return null
        }
        if (microphoneBusy()) {
            _input.value = VoiceInputState.Error(context.getString(R.string.voice_mic_busy))
            return null
        }
        // Si había una lectura interrumpida se conserva: el usuario puede pedir que siga.
        haltSpeech()
        recognizer?.destroy()
        val sr = SpeechRecognizer.createSpeechRecognizer(context).also { recognizer = it }
        return suspendCancellableCoroutine { cont ->
            sr.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    _input.value = VoiceInputState.Listening()
                }

                override fun onPartialResults(partialResults: Bundle?) {
                    val text = partialResults.firstResult() ?: return
                    _input.value = VoiceInputState.Listening(text)
                }

                override fun onResults(results: Bundle?) {
                    _input.value = VoiceInputState.Idle
                    finish(results.firstResult()?.takeIf { it.isNotBlank() })
                }

                override fun onError(error: Int) {
                    _input.value = if (error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) {
                        VoiceInputState.Idle
                    } else {
                        VoiceInputState.Error(errorMessage(error))
                    }
                    finish(null)
                }

                private fun finish(text: String?) {
                    sr.destroy()
                    if (recognizer === sr) recognizer = null
                    if (cont.isActive) cont.resume(text)
                }

                override fun onBeginningOfSpeech() = Unit
                override fun onRmsChanged(rmsdB: Float) = Unit
                override fun onBufferReceived(buffer: ByteArray?) = Unit
                override fun onEndOfSpeech() = Unit
                override fun onEvent(eventType: Int, params: Bundle?) = Unit
            })
            cont.invokeOnCancellation {
                sr.cancel()
                sr.destroy()
                if (recognizer === sr) recognizer = null
                _input.value = VoiceInputState.Idle
            }
            _input.value = VoiceInputState.Listening()
            sr.startListening(
                Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE, locale.toLanguageTag())
                    .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true),
            )
        }
    }

    /** Termina la escucha y procesa lo dicho hasta ahora. */
    fun stopListening() {
        recognizer?.stopListening()
    }

    fun clearError() {
        if (_input.value is VoiceInputState.Error) _input.value = VoiceInputState.Idle
    }

    fun speak(text: String) {
        _resumable.value = null
        val engine = tts
        if (engine == null) {
            pendingSpeech = text
            tts = TextToSpeech(context) { status ->
                ttsReady = status == TextToSpeech.SUCCESS
                if (ttsReady) {
                    tts?.setOnUtteranceProgressListener(progressListener)
                    pendingSpeech?.let { speakNow(it) }
                } else {
                    speechDone?.complete(Unit)
                }
                pendingSpeech = null
            }
            return
        }
        if (ttsReady) speakNow(text) else pendingSpeech = text
    }

    /** Lee [text] y no vuelve hasta que termina, se interrumpe o el motor falla. */
    suspend fun speakAndWait(text: String) {
        val done = CompletableDeferred<Unit>()
        speechDone?.complete(Unit)
        speechDone = done
        try {
            speak(text)
            done.await()
        } finally {
            if (speechDone === done) speechDone = null
        }
    }

    /** Para la lectura y descarta lo que quedara por leer. */
    fun stopSpeaking() {
        _resumable.value = null
        haltSpeech()
    }

    /** Para la lectura guardando lo que falta en [resumable] para poder reanudarla. */
    fun interruptSpeaking() {
        val text = currentText ?: pendingSpeech
        if (text != null) _resumable.value = SpeechText.remainder(text, if (currentText != null) spokenUpTo else 0)
        haltSpeech()
    }

    /** Sigue leyendo la respuesta interrumpida desde el principio de la frase en que se cortó. */
    fun resumeSpeaking() {
        _resumable.value?.let(::speak)
    }

    /** Como [resumeSpeaking], pero no vuelve hasta que termina la lectura. */
    suspend fun resumeSpeakingAndWait() {
        _resumable.value?.let { speakAndWait(it) }
    }

    private fun haltSpeech() {
        pendingSpeech = null
        currentText = null
        currentUtterance = null
        tts?.stop()
        _speaking.value = false
        speechDone?.complete(Unit)
    }

    fun release() {
        recognizer?.destroy()
        recognizer = null
        tts?.shutdown()
        tts = null
        ttsReady = false
        currentText = null
        currentUtterance = null
        _speaking.value = false
        speechDone?.complete(Unit)
    }

    private val progressListener = object : UtteranceProgressListener() {
        override fun onStart(utteranceId: String?) {
            _speaking.value = true
        }

        override fun onRangeStart(utteranceId: String?, start: Int, end: Int, frame: Int) {
            if (utteranceId == currentUtterance) spokenUpTo = start
        }

        override fun onDone(utteranceId: String?) = finished(utteranceId)

        @Deprecated("Sustituido por onError(String?, Int)")
        override fun onError(utteranceId: String?) = finished(utteranceId)

        override fun onStop(utteranceId: String?, interrupted: Boolean) = finished(utteranceId)

        private fun finished(utteranceId: String?) {
            // Una locución ya sustituida por otra no debe dar por terminada la nueva.
            if (currentUtterance != null && utteranceId != currentUtterance) return
            currentText = null
            currentUtterance = null
            _speaking.value = false
            speechDone?.complete(Unit)
        }
    }

    private fun speakNow(text: String) {
        // Idioma de la app (el elegido en Ajustes), no el del motor de voz del sistema.
        tts?.let { engine ->
            val locale = Locale.getDefault()
            if (engine.voice?.locale?.language != locale.language) runCatching { engine.language = locale }
        }
        val id = "reply-" + ++utteranceSeq
        currentText = text
        currentUtterance = id
        spokenUpTo = 0
        tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, id)
    }

    private fun Bundle?.firstResult(): String? =
        this?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()

    private fun errorMessage(error: Int) = when (error) {
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> context.getString(R.string.voice_err_permission)
        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> context.getString(R.string.voice_err_network)
        SpeechRecognizer.ERROR_AUDIO -> context.getString(R.string.voice_err_audio)
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> context.getString(R.string.voice_err_busy)
        else -> context.getString(R.string.voice_err_other, error)
    }
}
