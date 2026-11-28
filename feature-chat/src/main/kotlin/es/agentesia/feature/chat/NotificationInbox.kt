package es.agentesia.feature.chat

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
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
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import java.util.UUID

/** Un aviso guardado en la bandeja. [kind]: `reply` (respuesta con la app fuera) o `notify` (aviso del agente). */
@Serializable
data class InboxItem(
    val id: String,
    val kind: String,
    val title: String? = null,
    val text: String,
    val at: Long,
    val read: Boolean = false,
) {
    companion object {
        const val REPLY = "reply"
        const val NOTIFY = "notify"
    }
}

/**
 * Bandeja de avisos: todo lo que la app ha notificado (respuestas con la app en segundo plano o
 * cerrada y avisos del agente), para consultarlo, borrarlo o seguir hablando de ello. Se guarda en
 * [file] (almacenamiento privado, sin copia de seguridad); conserva los [max] más recientes.
 */
class NotificationInbox(
    private val file: File,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val clock: () -> Long = System::currentTimeMillis,
    private val max: Int = 300,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val serializer = ListSerializer(InboxItem.serializer())
    private val mutex = Mutex()
    private val _items = MutableStateFlow<List<InboxItem>>(emptyList())

    /** Avisos, del más reciente al más antiguo. */
    val items: StateFlow<List<InboxItem>> = _items.asStateFlow()

    private val _loaded = MutableStateFlow(false)

    /** Ya se leyó el fichero (al abrir la app desde una notificación puede no haber terminado). */
    val loaded: StateFlow<Boolean> = _loaded.asStateFlow()

    init {
        scope.launch { load() }
    }

    /** Guarda un aviso y devuelve su id. Se puede llamar desde cualquier hilo. */
    fun add(kind: String, title: String?, text: String): String {
        val item = InboxItem(UUID.randomUUID().toString(), kind, title, text, clock())
        _items.update { (listOf(item) + it).take(max) }
        persist()
        return item.id
    }

    fun get(id: String): InboxItem? = _items.value.firstOrNull { it.id == id }

    fun markAllRead() {
        if (_items.value.none { !it.read }) return
        _items.update { list -> list.map { it.copy(read = true) } }
        persist()
    }

    fun delete(id: String) {
        _items.update { list -> list.filterNot { it.id == id } }
        persist()
    }

    fun clear() {
        _items.value = emptyList()
        persist()
    }

    private suspend fun load() = mutex.withLock {
        val loaded = withContext(io) {
            try {
                if (file.exists()) json.decodeFromString(serializer, file.readText()) else emptyList()
            } catch (e: IOException) {
                emptyList()
            } catch (e: SerializationException) {
                emptyList()
            } catch (e: IllegalArgumentException) {
                emptyList()
            }
        }
        // Lo que haya llegado mientras se leía el fichero va delante.
        _items.update { current -> (current + loaded).distinctBy { it.id }.sortedByDescending { it.at }.take(max) }
        _loaded.value = true
    }

    private fun persist() {
        scope.launch {
            mutex.withLock {
                val snapshot = _items.value
                withContext(io) {
                    try {
                        file.parentFile?.mkdirs()
                        val tmp = File(file.parentFile, file.name + ".tmp")
                        tmp.writeText(json.encodeToString(serializer, snapshot))
                        if (!tmp.renameTo(file)) {
                            file.writeText(json.encodeToString(serializer, snapshot))
                            tmp.delete()
                        }
                    } catch (e: IOException) {
                        // Sin espacio o sin permisos: se conserva en memoria.
                    }
                }
            }
        }
    }
}
