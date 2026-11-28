package es.agentesia.feature.chat

import es.agentesia.core.model.AgentMessage
import es.agentesia.core.model.AgentTrace
import es.agentesia.core.model.FileShared
import es.agentesia.core.model.ProtocolError
import es.agentesia.core.model.ProtocolMessage
import es.agentesia.core.model.SessionContext
import es.agentesia.core.model.SessionState
import es.agentesia.core.model.ToolResult
import es.agentesia.core.network.ConnectionState
import es.agentesia.core.network.ConnectionStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch
import java.util.UUID

/**
 * Conversación en pantalla: [id] local y sus elementos. [sessionId] y [agent] son la sesión del servidor y el
 * agente con que se habló (documentacion/39 §2), para poder continuarla desde el historial.
 */
data class Conversation(
    val id: String,
    val startedAt: Long,
    val items: List<ChatItem>,
    val sessionId: String? = null,
    val agent: String? = null,
)

/**
 * Conversación en curso, en memoria. [ConversationHistory] guarda una copia en el almacenamiento
 * privado de la app para consultarla después.
 */
class ConversationRepository(
    scope: CoroutineScope,
    incoming: Flow<ProtocolMessage>,
    status: Flow<ConnectionStatus>,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val _current = MutableStateFlow(newConversation())

    /** Id y elementos juntos, para que quien la guarda nunca los mezcle al empezar otra. */
    val current: StateFlow<Conversation> = _current.asStateFlow()

    private val _finished = MutableSharedFlow<Conversation>(extraBufferCapacity = 8)

    /** Cada conversación que se cierra con [clear], completa (el [current] puede no haber llegado a verse). */
    val finished: SharedFlow<Conversation> = _finished.asSharedFlow()

    private val _items = MutableStateFlow<List<ChatItem>>(emptyList())
    val items: StateFlow<List<ChatItem>> = _items.asStateFlow()

    private val _agentBusy = MutableStateFlow(false)
    /** El agente está preparando la respuesta: desde que se envía el mensaje hasta la respuesta final. */
    val agentBusy: StateFlow<Boolean> = _agentBusy.asStateFlow()

    private val _context = MutableStateFlow<SessionContext?>(null)

    /** Último tamaño de contexto que ha dado el servidor (documentacion/39 §8); `null` si no se sabe. */
    val context: StateFlow<SessionContext?> = _context.asStateFlow()

    private val _finalReplies = MutableSharedFlow<String>(extraBufferCapacity = 8)

    /** Texto completo de cada respuesta terminada, para leerla en voz alta. */
    val finalReplies: SharedFlow<String> = _finalReplies.asSharedFlow()

    init {
        scope.launch { incoming.collect(::onMessage) }
        scope.launch {
            status.collect {
                if (it.state == ConnectionState.AUTHENTICATED) markQueuedAsSent()
                if (it.state == ConnectionState.DISCONNECTED) _agentBusy.value = false
            }
        }
    }

    fun addUserMessage(id: String, text: String, sent: Boolean) {
        edit { it + ChatItem.User(id, text, queued = !sent) }
        // No espera al `session.state=busy` del servidor para mostrar que el agente escribe.
        if (sent) _agentBusy.value = true
    }

    fun toolStarted(callId: String, tool: String) {
        edit { items ->
            if (items.any { it.id == callId }) items
            else items + ChatItem.ToolActivity(callId, tool, ChatItem.ToolActivity.Status.Running)
        }
    }

    fun toolFinished(result: ToolResult) {
        val status = if (result.success) {
            ChatItem.ToolActivity.Status.Done
        } else {
            ChatItem.ToolActivity.Status.Failed(result.error?.message ?: "Error")
        }
        replace(result.id) { (it as? ChatItem.ToolActivity)?.copy(status = status) }
    }

    fun addNotice(text: String, info: Boolean = false) {
        edit { it + ChatItem.Notice(UUID.randomUUID().toString(), text, info) }
    }

    /** Anota la sesión del servidor y el agente de la conversación en pantalla (no toca los mensajes). */
    fun bindSession(sessionId: String?, agent: String?) {
        _current.updateAndGet { it.copy(sessionId = sessionId, agent = agent) }
    }

    fun addFile(file: ChatItem.File) {
        edit { items -> if (items.any { it.id == file.id }) items else items + file }
    }

    fun updateFile(id: String, transform: (ChatItem.File) -> ChatItem.File) {
        replace(id) { (it as? ChatItem.File)?.let(transform) }
    }

    /** Texto de la conversación en pantalla (usuario y agente), para continuarla en una sesión nueva. */
    fun transcript(maxChars: Int = 40_000): String {
        val lines = _current.value.items.mapNotNull {
            when (it) {
                is ChatItem.User -> "Usuario: ${it.text}"
                is ChatItem.Agent -> it.text.takeIf(String::isNotBlank)?.let { text -> "Agente: $text" }
                is ChatItem.File -> if (it.outgoing) "Usuario adjuntó: ${it.name}" else "Agente compartió: ${it.name}"
                else -> null
            }
        }
        val text = lines.joinToString("\n\n")
        return if (text.length <= maxChars) text else "…" + text.takeLast(maxChars - 1)
    }

    /**
     * Vuelve a mostrar una conversación guardada (la que estaba en curso al cerrar la app). Solo si el
     * chat sigue vacío: no pisa mensajes que ya hayan llegado. Los avisos y el proceso interno no se guardan.
     */
    fun restore(saved: SavedConversation) {
        if (_current.value.items.isNotEmpty()) return
        val items = saved.messages.mapIndexed { i, m ->
            val id = "h_${saved.id}_$i"
            val file = m.file
            when {
                file != null -> ChatItem.File(id, file.name, file.mime, file.size, outgoing = m.role == SavedMessage.Role.USER,
                    fileId = file.id, title = m.text.ifBlank { null })
                m.role == SavedMessage.Role.USER -> ChatItem.User(id, m.text, queued = false)
                else -> ChatItem.Agent(id, m.text, streaming = false)
            }
        }
        _items.value = _current.updateAndGet {
            Conversation(saved.id, saved.startedAt, items, saved.sessionId, saved.agent)
        }.items
    }

    /** Empieza una conversación vacía; la anterior queda en el historial. */
    fun clear() {
        val previous = _current.getAndUpdate { newConversation() }
        _items.value = emptyList()
        _agentBusy.value = false
        _context.value = null
        _finished.tryEmit(previous)
    }

    private suspend fun onMessage(message: ProtocolMessage) {
        when (message) {
            is AgentMessage -> onAgentMessage(message)
            is AgentTrace -> onTrace(message)
            is SessionContext -> _context.value = message
            is FileShared -> addFile(
                ChatItem.File(
                    "file:${message.file.id}", message.file.name, message.file.mime, message.file.size,
                    outgoing = false, fileId = message.file.id, title = message.title,
                ),
            )
            is SessionState -> _agentBusy.value = message.state == SessionState.BUSY
            is ProtocolError -> {
                _agentBusy.value = false
                addNotice("${message.message} (${message.code}" + (message.diagnosticId?.let { ", $it" } ?: "") + ")")
            }
            else -> Unit
        }
    }

    private suspend fun onAgentMessage(message: AgentMessage) {
        val text = message.content.text
        edit { items ->
            val index = items.indexOfFirst { it.id == message.id }
            val existing = items.getOrNull(index) as? ChatItem.Agent
            when {
                existing == null && index >= 0 -> items
                existing == null -> items + ChatItem.Agent(message.id, text, streaming = message.partial)
                message.partial -> items.toMutableList().also { it[index] = existing.copy(text = existing.text + text) }
                else -> items.toMutableList().also { it[index] = existing.copy(text = text, streaming = false) }
            }
        }
        if (!message.partial) {
            _agentBusy.value = false
            _finalReplies.emit(text)
        }
    }

    /** Funde el paso en el proceso de su respuesta; el grupo se crea donde llega el primer paso. */
    private fun onTrace(trace: AgentTrace) {
        val groupId = "trace:" + (trace.messageId ?: trace.id)
        edit { items ->
            val index = items.indexOfFirst { it.id == groupId }
            val group = items.getOrNull(index) as? ChatItem.Trace
            when {
                group == null && index >= 0 -> items
                group == null -> items + ChatItem.Trace(groupId, listOf(mergeStep(null, trace)))
                else -> {
                    val stepIndex = group.steps.indexOfFirst { it.id == trace.id }
                    val steps = if (stepIndex < 0) {
                        group.steps + mergeStep(null, trace)
                    } else {
                        group.steps.toMutableList().also { it[stepIndex] = mergeStep(it[stepIndex], trace) }
                    }
                    items.toMutableList().also { it[index] = group.copy(steps = steps) }
                }
            }
        }
    }

    private fun mergeStep(old: TraceStep?, trace: AgentTrace): TraceStep {
        val base = old ?: TraceStep(trace.id, trace.kind)
        return base.copy(
            kind = trace.kind,
            title = trace.title ?: base.title,
            text = when {
                trace.text == null -> base.text
                trace.append -> base.text + trace.text.orEmpty()
                else -> trace.text.orEmpty()
            },
            state = trace.state ?: base.state,
            result = trace.result ?: base.result,
            resultChars = trace.resultChars ?: base.resultChars,
        )
    }

    private fun markQueuedAsSent() {
        if (_items.value.none { it is ChatItem.User && it.queued }) return
        edit { items -> items.map { if (it is ChatItem.User && it.queued) it.copy(queued = false) else it } }
        _agentBusy.value = true
    }

    private fun replace(id: String, transform: (ChatItem) -> ChatItem?) {
        edit { items -> items.map { item -> if (item.id == id) transform(item) ?: item else item } }
    }

    private fun edit(transform: (List<ChatItem>) -> List<ChatItem>) {
        _items.value = _current.updateAndGet { it.copy(items = transform(it.items)) }.items
    }

    private fun newConversation() = Conversation(UUID.randomUUID().toString(), clock(), emptyList())
}
