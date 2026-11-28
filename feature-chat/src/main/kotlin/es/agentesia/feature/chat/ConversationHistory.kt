package es.agentesia.feature.chat

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException

@Serializable
data class SavedMessage(val role: Role, val text: String, val file: SavedFile? = null) {
    @Serializable
    enum class Role { USER, AGENT }
}

/** Fichero adjunto o compartido (documentacion/39 §11): [id] del Gateway para volver a bajarlo. */
@Serializable
data class SavedFile(val id: String, val name: String, val mime: String = "application/octet-stream", val size: Long = 0)

/** [sessionId] y [agent]: sesión del servidor y agente, para continuar la conversación (documentacion/39 §2.2). */
@Serializable
data class SavedConversation(
    val id: String,
    val startedAt: Long,
    val updatedAt: Long,
    val title: String,
    val messages: List<SavedMessage>,
    val sessionId: String? = null,
    val agent: String? = null,
)

/** Entrada de la lista del historial (sin los mensajes). */
data class ConversationSummary(
    val id: String,
    val title: String,
    val startedAt: Long,
    val updatedAt: Long,
    val messageCount: Int,
    /** Agente con que se habló (`null`: el principal). */
    val agent: String? = null,
)

/**
 * Historial de conversaciones pasadas, un JSON por conversación en [dir] (almacenamiento privado
 * de la app, sin copia de seguridad). Solo guarda los mensajes del usuario y las respuestas del
 * agente, y solo si el usuario llegó a escribir algo. Conserva las [maxConversations] más recientes.
 *
 * También recuerda cuál es la conversación en pantalla (`actual.txt`): al abrir la app, si
 * [restoreCurrent] lo permite (hay una sesión del servidor en curso), la vuelve a mostrar.
 */
class ConversationHistory(
    private val dir: File,
    private val scope: CoroutineScope,
    conversation: ConversationRepository,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val clock: () -> Long = System::currentTimeMillis,
    private val saveDelayMillis: Long = 800,
    private val maxConversations: Int = 200,
    private val restoreCurrent: suspend () -> Boolean = { false },
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val mutex = Mutex()
    private val _summaries = MutableStateFlow<List<ConversationSummary>>(emptyList())

    /** Conversaciones guardadas, de la más reciente a la más antigua. */
    val summaries: StateFlow<List<ConversationSummary>> = _summaries.asStateFlow()

    private var pending: Conversation? = null
    private var saveJob: Job? = null
    private val pointer = File(dir, "actual.txt")
    private var pointerId: String? = null

    init {
        scope.launch {
            loadIndex()
            // Antes de observar cambios: la conversación nueva y vacía del arranque pisaría el puntero.
            val saved = mutex.withLock { withContext(io) { readPointer()?.let { read(fileFor(it)) } } }
            if (saved != null && restoreCurrent()) conversation.restore(saved)
            conversation.current.collect(::onChanged)
        }
        // Al empezar otra conversación, la anterior se guarda ya: no puede esperar al retardo.
        scope.launch { conversation.finished.collect { save(it) } }
    }

    suspend fun load(id: String): SavedConversation? = mutex.withLock {
        withContext(io) { read(fileFor(id)) }
    }

    suspend fun delete(id: String) {
        mutex.withLock { withContext(io) { fileFor(id).delete() } }
        _summaries.update { list -> list.filterNot { it.id == id } }
    }

    /** Borra todo el historial salvo la conversación [keepId] (la que está en pantalla). */
    suspend fun deleteAll(keepId: String? = null) {
        mutex.withLock {
            withContext(io) { dir.listFiles()?.filter { it.nameWithoutExtension != keepId }?.forEach { it.delete() } }
        }
        _summaries.update { list -> list.filter { it.id == keepId } }
    }

    /** Guarda de inmediato lo pendiente (p. ej. antes de que el sistema cierre el proceso). */
    fun flush() {
        val conversation = pending ?: return
        saveJob?.cancel()
        scope.launch { save(conversation) }
    }

    private fun onChanged(conversation: Conversation) {
        if (conversation.id != pointerId) {
            pointerId = conversation.id
            val id = conversation.id
            scope.launch { mutex.withLock { withContext(io) { writePointer(id) } } }
        }
        pending = conversation
        saveJob?.cancel()
        saveJob = scope.launch {
            delay(saveDelayMillis)
            save(conversation)
        }
    }

    private suspend fun save(conversation: Conversation) {
        val messages = conversation.items.mapNotNull {
            when (it) {
                is ChatItem.User -> SavedMessage(SavedMessage.Role.USER, it.text)
                is ChatItem.Agent -> it.text.takeIf(String::isNotBlank)?.let { text -> SavedMessage(SavedMessage.Role.AGENT, text) }
                is ChatItem.File -> it.fileId?.let { id ->
                    SavedMessage(
                        if (it.outgoing) SavedMessage.Role.USER else SavedMessage.Role.AGENT,
                        it.title.orEmpty(),
                        SavedFile(id, it.name, it.mime, it.size),
                    )
                }
                else -> null
            }
        }
        if (messages.none { it.role == SavedMessage.Role.USER && it.file == null }) return
        val saved = SavedConversation(
            id = conversation.id,
            startedAt = conversation.startedAt,
            updatedAt = clock(),
            title = titleOf(messages),
            messages = messages,
            sessionId = conversation.sessionId,
            agent = conversation.agent,
        )
        val stale = mutex.withLock {
            withContext(io) {
                val existing = read(fileFor(saved.id))
                if (
                    existing?.messages == saved.messages && existing.sessionId == saved.sessionId &&
                    existing.agent == saved.agent
                ) return@withContext null
                dir.mkdirs()
                val tmp = File(dir, saved.id + ".tmp")
                tmp.writeText(json.encodeToString(SavedConversation.serializer(), saved))
                if (!tmp.renameTo(fileFor(saved.id))) tmp.delete()
                prune(saved.id)
            }
        } ?: return
        _summaries.update { list ->
            (listOf(saved.summary()) + list.filterNot { it.id == saved.id || it.id in stale }).sortedByDescending { it.updatedAt }
        }
    }

    /** Borra las conversaciones que sobran; devuelve sus ids. */
    private fun prune(justSaved: String): Set<String> {
        val files = dir.listFiles { f -> f.extension == "json" } ?: return emptySet()
        if (files.size <= maxConversations) return emptySet()
        return files.filter { it.nameWithoutExtension != justSaved }
            .sortedBy { it.lastModified() }
            .take(files.size - maxConversations)
            .onEach { it.delete() }
            .map { it.nameWithoutExtension }
            .toSet()
    }

    private suspend fun loadIndex() {
        val list = mutex.withLock {
            withContext(io) {
                dir.listFiles { f -> f.extension == "json" }.orEmpty().mapNotNull { read(it)?.summary() }
            }
        }
        _summaries.update { current -> (current + list).distinctBy { it.id }.sortedByDescending { it.updatedAt } }
    }

    private fun readPointer(): String? = try {
        pointer.takeIf { it.exists() }?.readText()?.trim()?.ifEmpty { null }
    } catch (e: IOException) {
        null
    }

    private fun writePointer(id: String) {
        try {
            dir.mkdirs()
            pointer.writeText(id)
        } catch (e: IOException) {
            // Sin puntero, al reabrir la app el chat empieza vacío (la conversación sigue en el historial).
        }
    }

    private fun read(file: File): SavedConversation? = try {
        if (file.exists()) json.decodeFromString(SavedConversation.serializer(), file.readText()) else null
    } catch (e: IOException) {
        null
    } catch (e: SerializationException) {
        null
    } catch (e: IllegalArgumentException) {
        null
    }

    // El id lo genera la app (UUID), pero se filtra por si acaso para no salir de [dir].
    private fun fileFor(id: String) = File(dir, id.filter { it.isLetterOrDigit() || it == '-' } + ".json")

    private fun SavedConversation.summary() = ConversationSummary(id, title, startedAt, updatedAt, messages.size, agent)

    private fun titleOf(messages: List<SavedMessage>): String {
        val first = messages.first { it.role == SavedMessage.Role.USER && it.file == null }.text.replace(Regex("\\s+"), " ").trim()
        return if (first.length <= TITLE_MAX) first else first.take(TITLE_MAX - 1).trimEnd() + "…"
    }

    private companion object {
        const val TITLE_MAX = 60
    }
}
