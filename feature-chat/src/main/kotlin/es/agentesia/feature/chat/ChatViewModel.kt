package es.agentesia.feature.chat

import es.agentesia.core.common.Strings
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import es.agentesia.core.common.AppSettings
import es.agentesia.core.common.SettingsRepository
import es.agentesia.core.model.SessionContext
import es.agentesia.core.network.ApiException
import es.agentesia.core.network.ConnectionState
import es.agentesia.core.network.ConnectionStatus
import es.agentesia.core.network.ModelInfo
import es.agentesia.core.network.ProviderInfo
import es.agentesia.core.tools.ConfirmAnswer
import es.agentesia.core.tools.InteractionBroker
import es.agentesia.core.tools.PendingInteraction
import es.agentesia.feature.voice.VoiceInputState
import es.agentesia.feature.voice.VoiceManager
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Lectura en voz alta: [speaking] mientras lee; [canResume] si se interrumpió y queda texto. */
data class SpeechUi(val speaking: Boolean = false, val canResume: Boolean = false)

/** Pantalla de historial: lista de conversaciones y, si se abrió una, su contenido. */
data class HistoryUi(
    val conversations: List<ConversationSummary> = emptyList(),
    val currentId: String? = null,
    val opened: SavedConversation? = null,
    /** Agentes del servidor, para poner nombre e icono al de cada conversación. */
    val agents: AgentsUi = AgentsUi(),
) {
    /** Agente de una conversación: el suyo, o el principal si se guardó sin agente (`null`). */
    fun agentOf(id: String?): es.agentesia.core.network.AgentInfo {
        val key = id ?: es.agentesia.core.network.AgentList.DEFAULT_AGENT
        return agents.agents.firstOrNull { it.id == key } ?: es.agentesia.core.network.AgentInfo(key, name = key)
    }

    /** Solo se indica el agente si el servidor ofrece varios o la conversación fue con uno que no es el principal. */
    fun showsAgent(id: String?): Boolean = agents.agents.size > 1 || id != null
}

/** Selector de modelo. [models] es `null` hasta que se carga la lista. */
data class ModelsUi(
    val active: String? = null,
    val models: List<ModelInfo>? = null,
    val default: String? = null,
    val providers: List<ProviderInfo> = emptyList(),
    val loading: Boolean = false,
    val changing: String? = null,
    val error: String? = null,
) {
    /** Nombre del modelo activo, o su id si la lista aún no se ha cargado. */
    val activeName: String? get() = active?.let { id -> models?.firstOrNull { it.id == id }?.name ?: id }

    /** Proveedor del modelo activo (con su saldo, si se conoce). */
    val activeProvider: ProviderInfo? get() {
        val provider = models?.firstOrNull { it.id == active }?.provider ?: return null
        return providers.firstOrNull { it.id == provider }
    }
}

/** Fichero elegido para el próximo mensaje: subiéndose ([fileId] `null`), listo o fallido ([error]). */
data class PendingAttachment(
    val localId: String,
    val name: String,
    val size: Long,
    val mime: String = "application/octet-stream",
    val sent: Long = 0,
    val fileId: String? = null,
    val error: String? = null,
) {
    val uploading: Boolean get() = fileId == null && error == null
}

/** Selector de agente (documentacion/39 §2.1). */
data class AgentsUi(
    val agents: List<es.agentesia.core.network.AgentInfo> = emptyList(),
    val active: String = "default",
    /** Iconos por id de agente (bytes de la imagen); sin icono se pinta la inicial. */
    val icons: Map<String, ByteArray> = emptyMap(),
) {
    /** Nombre del agente activo, o `null` si el servidor solo tiene el principal (se usa el nombre de ajustes). */
    val activeName: String? get() = if (agents.size <= 1) null else agents.firstOrNull { it.id == active }?.name
}

data class ChatUiState(
    val items: List<ChatItem> = emptyList(),
    val agentName: String = AppSettings.DEFAULT_AGENT_NAME,
    val agentBusy: Boolean = false,
    val status: ConnectionStatus = ConnectionStatus(),
    val setupProblem: String? = null,
    val pending: List<PendingInteraction> = emptyList(),
    val voice: VoiceInputState = VoiceInputState.Idle,
    val voiceChat: VoiceChatUi = VoiceChatUi(),
    val models: ModelsUi = ModelsUi(),
    val speech: SpeechUi = SpeechUi(),
    /** Tamaño del contexto de la sesión (documentacion/39 §8); `null` si el servidor no lo ha dicho. */
    val context: SessionContext? = null,
    /** Avisos de la bandeja sin leer. */
    val unreadNotifications: Int = 0,
    val attachments: List<PendingAttachment> = emptyList(),
    val agents: AgentsUi = AgentsUi(),
) {
    /** Nombre a mostrar: el del agente elegido o, con un solo agente, el que puso el usuario en ajustes. */
    val displayName: String get() = agents.activeName ?: agentName
}

class ChatViewModel(
    private val backend: ChatBackend,
    private val conversation: ConversationRepository,
    private val broker: InteractionBroker,
    private val voice: VoiceManager,
    private val voiceChat: VoiceChatController,
    private val history: ConversationHistory,
    private val inbox: NotificationInbox,
    settings: SettingsRepository,
    private val strings: Strings,
) : ViewModel() {

    private val settingsState = settings.settings.stateIn(viewModelScope, SharingStarted.Eagerly, AppSettings())
    private var lastInputWasVoice = false
    private var listenJob: Job? = null
    private val modelList = MutableStateFlow(ModelsUi())
    private val openedConversation = MutableStateFlow<SavedConversation?>(null)
    private val attachments = MutableStateFlow<List<PendingAttachment>>(emptyList())
    private val agentsUi = combine(backend.agents, backend.activeAgent, backend.agentIcons, ::AgentsUi)

    /** Modelo que el usuario acaba de pedir: ese cambio no necesita aviso. */
    @Volatile
    private var requestedModel: String? = null

    private val speech = combine(voice.speaking, voice.resumable) { speaking, rest -> SpeechUi(speaking, rest != null) }

    val state: StateFlow<ChatUiState> = combine(
        combine(conversation.items, conversation.agentBusy, settingsState, conversation.context, inbox.items, ::Conversational),
        combine(backend.status, backend.setupProblem, ::Pair),
        broker.pending,
        combine(voice.input, voiceChat.state, modelList, backend.activeModel, ::VoiceAndModels),
        combine(speech, attachments, agentsUi, ::Triple),
    ) { conv, (status, problem), pending, extra, (speech, files, agents) ->
        ChatUiState(
            conv.items, conv.settings.agentName, conv.busy, status, problem, pending, extra.voice, extra.chat,
            extra.models.copy(active = extra.active), speech, conv.context, conv.notifications.count { !it.read },
            files, agents,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ChatUiState())

    private data class Conversational(
        val items: List<ChatItem>,
        val busy: Boolean,
        val settings: AppSettings,
        val context: SessionContext?,
        val notifications: List<InboxItem>,
    )

    private data class VoiceAndModels(val voice: VoiceInputState, val chat: VoiceChatUi, val models: ModelsUi, val active: String?)

    val historyState: StateFlow<HistoryUi> = combine(history.summaries, conversation.current, openedConversation, agentsUi) { list, current, opened, agents ->
        HistoryUi(list, current.id, opened, agents)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), HistoryUi())

    init {
        // La lista se pide al conectar para poder mostrar el nombre del modelo activo.
        viewModelScope.launch {
            backend.status.first { it.state == ConnectionState.AUTHENTICATED }
            loadModels()
        }
        viewModelScope.launch {
            // El gateway puede cambiar el modelo por su cuenta (p. ej. el proveedor se quedó sin saldo).
            var previous: String? = null
            backend.activeModel.collect { current ->
                val before = previous
                previous = current
                if (before == null || current == null || before == current) return@collect
                if (current == requestedModel) {
                    requestedModel = null
                    return@collect
                }
                val name = modelList.value.models?.firstOrNull { it.id == current }?.name ?: current
                conversation.addNotice(
                    strings.get(R.string.notice_model_switched, name),
                    info = true,
                )
                loadModels()
            }
        }
        viewModelScope.launch {
            conversation.context.collect { context ->
                if (context?.compacted == true) conversation.addNotice(strings.get(R.string.notice_context_compacted), info = true)
            }
        }
        viewModelScope.launch {
            conversation.finalReplies.collect { reply ->
                // En la charla de voz el bucle de escucha lee la respuesta y espera a que termine.
                if (lastInputWasVoice && settingsState.value.speakReplies && !voiceChat.state.value.active) voice.speak(reply)
            }
        }
    }

    fun send(text: String) {
        val trimmed = text.trim()
        val ready = attachments.value.filter { it.fileId != null }
        if (trimmed.isEmpty() && ready.isEmpty()) return
        if (attachments.value.any { it.uploading }) return  // el botón de enviar espera a que terminen
        lastInputWasVoice = false
        voice.stopSpeaking()
        ready.forEach {
            conversation.addFile(ChatItem.File("file:${it.fileId}", it.name, it.mime, it.size, outgoing = true, fileId = it.fileId))
        }
        attachments.value = emptyList()
        backend.sendMessage(trimmed, ready.mapNotNull { it.fileId })
    }

    // --- Ficheros (documentacion/39 §11) ---

    /** Adjunta el fichero [uri] (elegido por el usuario): se sube ya y va con el próximo mensaje. */
    fun attach(uri: String) {
        viewModelScope.launch {
            val file = backend.describeFile(uri)
            if (file == null) {
                conversation.addNotice(strings.get(R.string.attach_unreadable))
                return@launch
            }
            val localId = java.util.UUID.randomUUID().toString()
            attachments.update { it + PendingAttachment(localId, file.name, file.size, file.mime) }
            var uploaded: es.agentesia.core.network.UploadedFile? = null
            val error = try {
                uploaded = backend.uploadFile(file) { sent ->
                    attachments.update { list -> list.map { if (it.localId == localId) it.copy(sent = sent) else it } }
                }
                null
            } catch (e: ApiException) {
                if (e.code == "file_too_large") strings.get(R.string.attach_too_large) else e.message
            } catch (e: IllegalStateException) {
                strings.get(R.string.attach_no_session)
            } catch (e: java.io.IOException) {
                e.message ?: strings.get(R.string.error_server_unreachable)
            }
            attachments.update { list ->
                list.map {
                    when {
                        it.localId != localId -> it
                        uploaded != null -> it.copy(fileId = uploaded.id, size = uploaded.size, sent = uploaded.size)
                        else -> it.copy(error = error)
                    }
                }
            }
        }
    }

    fun removeAttachment(localId: String) {
        attachments.update { list -> list.filterNot { it.localId == localId } }
    }

    /** Baja un fichero de la conversación a «Descargas»; después se puede abrir. */
    fun download(item: ChatItem.File) {
        val fileId = item.fileId ?: return
        if (item.state == ChatItem.File.State.Downloading) return
        conversation.updateFile(item.id) { it.copy(state = ChatItem.File.State.Downloading) }
        viewModelScope.launch {
            val state = try {
                ChatItem.File.State.Saved(backend.downloadFile(fileId, item.name, item.mime))
            } catch (e: ApiException) {
                ChatItem.File.State.Failed(if (e.code == "file_not_found") strings.get(R.string.file_gone) else e.message)
            } catch (e: java.io.IOException) {
                ChatItem.File.State.Failed(e.message ?: strings.get(R.string.error_server_unreachable))
            }
            conversation.updateFile(item.id) { it.copy(state = state) }
        }
    }

    // --- Agentes (documentacion/39 §2.1) ---

    fun selectAgent(id: String) {
        if (id == backend.activeAgent.value) return
        stopVoiceChat()
        attachments.value = emptyList()
        backend.selectAgent(id)
    }

    /** Continúa una conversación del historial (documentacion/39 §2.2). */
    fun resumeConversation(saved: SavedConversation) {
        stopVoiceChat()
        attachments.value = emptyList()
        openedConversation.value = null
        backend.resumeConversation(saved)
    }

    /** Pulsar para hablar; si ya está escuchando, termina la frase. Requiere permiso de micrófono. */
    fun onMicClick() {
        if (listenJob?.isActive == true) {
            voice.stopListening()
            return
        }
        voice.clearError()
        listenJob = viewModelScope.launch {
            val text = voice.listen()?.trim()
            if (!text.isNullOrEmpty()) {
                lastInputWasVoice = true
                voice.stopSpeaking()
                backend.sendText(text)
            }
        }
    }

    /** Corta la lectura en voz alta de la respuesta (en el chat o en la charla de voz). */
    fun interruptSpeech() {
        if (voiceChat.state.value.active) voiceChat.interrupt() else voice.interruptSpeaking()
    }

    /** Sigue leyendo la respuesta interrumpida desde la frase en que se cortó. */
    fun resumeSpeech() = voiceChat.resume()

    /** Olvida la lectura interrumpida (cierra el aviso de «Reanudar»). */
    fun discardSpeech() = voice.stopSpeaking()

    /** Empieza la charla manos libres. Requiere permiso de micrófono. */
    fun startVoiceChat() {
        listenJob?.cancel()
        voiceChat.start()
    }

    fun stopVoiceChat() = voiceChat.stop()

    fun setVoiceMuted(muted: Boolean) = voiceChat.setMuted(muted)

    fun openHistoryConversation(id: String) {
        viewModelScope.launch { openedConversation.value = history.load(id) }
    }

    fun closeHistoryConversation() {
        openedConversation.value = null
    }

    fun deleteHistoryConversation(id: String) {
        if (openedConversation.value?.id == id) openedConversation.value = null
        viewModelScope.launch { history.delete(id) }
    }

    /** Borra todo el historial menos la conversación en curso. */
    fun clearHistory() {
        viewModelScope.launch { history.deleteAll(keepId = conversation.current.value.id) }
    }

    fun loadModels() {
        if (modelList.value.loading) return
        modelList.update { it.copy(loading = true, error = null) }
        viewModelScope.launch {
            modelList.update {
                try {
                    val list = backend.availableModels()
                    it.copy(models = list.models, default = list.default, providers = list.providers, loading = false)
                } catch (e: ApiException) {
                    it.copy(loading = false, error = strings.get(R.string.error_models_load, e.message.orEmpty()))
                } catch (e: java.io.IOException) {
                    it.copy(loading = false, error = strings.get(R.string.error_server_unreachable))
                }
            }
        }
    }

    fun selectModel(id: String) {
        if (id == backend.activeModel.value || modelList.value.changing != null) return
        modelList.update { it.copy(changing = id, error = null) }
        requestedModel = id
        viewModelScope.launch {
            var reload = false
            val error = try {
                backend.selectModel(id)
                null
            } catch (e: ApiException) {
                when (e.code) {
                    "unknown_model" -> strings.get(R.string.error_model_gone).also { reload = true }
                    "no_credit" -> strings.get(R.string.error_no_credit, e.message).also { reload = true }
                    "model_unavailable" -> strings.get(R.string.error_model_unavailable, name(id)).also { reload = true }
                    else -> strings.get(R.string.error_model_change, e.message)
                }
            } catch (e: java.io.IOException) {
                strings.get(R.string.error_server_unreachable)
            }
            modelList.update { it.copy(changing = null, error = error) }
            if (error != null) requestedModel = null
            if (error == null) {
                val name = modelList.value.models?.firstOrNull { it.id == id }?.name ?: id
                conversation.addNotice(strings.get(R.string.notice_model_changed, name), info = true)
            } else if (reload) {
                loadModels()
            }
        }
    }

    private fun name(id: String) = modelList.value.models?.firstOrNull { it.id == id }?.name ?: id

    fun newConversation() {
        stopVoiceChat()
        attachments.value = emptyList()
        backend.newConversation()
    }

    fun compactConversation() = backend.compactConversation()

    /** Peticiones de permiso del agente (documentacion/39 §10). */
    val approvals = backend.approvals

    fun answerApproval(id: String, choice: String) = backend.answerApproval(id, choice)

    // --- Bandeja de avisos ---

    /** Avisos guardados, del más reciente al más antiguo. */
    val notifications: StateFlow<List<InboxItem>> = inbox.items

    private val _inboxOpen = MutableStateFlow(false)
    val inboxOpen: StateFlow<Boolean> = _inboxOpen.asStateFlow()

    private val _draft = MutableStateFlow<String?>(null)

    /** Texto que hay que poner en la caja de mensaje (p. ej. al hablar de un aviso); se consume una vez. */
    val draft: StateFlow<String?> = _draft.asStateFlow()

    fun openInbox() {
        _inboxOpen.value = true
    }

    fun closeInbox() {
        inbox.markAllRead()
        _inboxOpen.value = false
    }

    fun deleteNotification(id: String) = inbox.delete(id)

    fun clearNotifications() = inbox.clear()

    /** Conversación nueva con el aviso ya escrito en la caja de mensaje, para añadir la pregunta y enviarlo. */
    fun discussNotification(id: String) {
        viewModelScope.launch {
            inbox.loaded.first { it }
            val item = inbox.get(id) ?: return@launch
            closeInbox()
            newConversation()
            _draft.value = notificationDraft(item)
        }
    }

    fun draftConsumed() {
        _draft.value = null
    }

    private fun notificationDraft(item: InboxItem): String {
        val what = if (item.kind == InboxItem.REPLY) strings.get(R.string.inbox_reply_quote) else strings.get(R.string.inbox_notice_quote)
        val body = listOfNotNull(item.title, item.text).joinToString(": ")
        return strings.get(R.string.inbox_discuss_draft, what, body) + "\n\n"
    }

    fun onMicPermissionDenied() {
        conversation.addNotice(strings.get(R.string.notice_no_mic))
    }

    fun resolve(interaction: PendingInteraction, accepted: Boolean) = broker.resolve(interaction.id, accepted)

    /** «Permitir siempre»: ejecuta y deja de preguntar por esa herramienta y esa aplicación. */
    fun allowAlways(interaction: PendingInteraction) = broker.answer(interaction.id, ConfirmAnswer.ALLOW_ALWAYS)

    fun reconnect() = backend.reconnect()

    override fun onCleared() {
        listenJob?.cancel()
        // La charla de voz puede seguir sin pantalla (servicio en primer plano); entonces no se libera la voz.
        if (!voiceChat.state.value.active) voice.release()
    }
}
