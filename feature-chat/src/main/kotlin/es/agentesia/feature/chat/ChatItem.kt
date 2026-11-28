package es.agentesia.feature.chat

sealed interface ChatItem {
    val id: String

    /** [queued]: pendiente de enviar hasta que haya conexión. */
    data class User(override val id: String, val text: String, val queued: Boolean) : ChatItem

    /** [streaming]: el agente sigue escribiendo este mensaje. */
    data class Agent(override val id: String, val text: String, val streaming: Boolean) : ChatItem

    /** Uso de una herramienta del dispositivo por parte del agente ([id] = id de la llamada). */
    data class ToolActivity(override val id: String, val tool: String, val status: Status) : ChatItem {
        sealed interface Status {
            data object Running : Status
            data object Done : Status
            data class Failed(val message: String) : Status
        }
    }

    /**
     * Fichero de la conversación (documentacion/39 §11). [outgoing]: lo adjuntó el usuario; si no, lo ofrece el agente.
     * [fileId] es el id del Gateway para bajarlo; [title] el texto con que lo acompaña el agente.
     */
    data class File(
        override val id: String,
        val name: String,
        val mime: String,
        val size: Long,
        val outgoing: Boolean,
        val fileId: String? = null,
        val title: String? = null,
        val state: State = State.Ready,
    ) : ChatItem {
        sealed interface State {
            data object Ready : State
            data object Downloading : State
            /** Guardado en el móvil: [uri] para abrirlo. */
            data class Saved(val uri: String) : State
            data class Failed(val message: String) : State
        }
    }

    /** Aviso del sistema; [info] = informativo (no es un error). */
    data class Notice(override val id: String, val text: String, val info: Boolean = false) : ChatItem

    /**
     * Proceso interno del agente para una respuesta (documentacion/39 §8): lo que se cruzan Hermes y el
     * modelo, en una subconversación plegable. [id] = `trace:<messageId>`.
     */
    data class Trace(override val id: String, val steps: List<TraceStep>) : ChatItem {
        val running: Boolean get() = steps.any { it.state == TraceStep.RUNNING }
    }
}

/** Un paso de [ChatItem.Trace]; [kind] y [state] con los valores de `AgentTrace`. */
data class TraceStep(
    val id: String,
    val kind: String,
    val title: String? = null,
    val text: String = "",
    val state: String? = null,
    val result: String? = null,
    val resultChars: Int? = null,
) {
    companion object {
        const val RUNNING = "running"
        const val DONE = "done"
        const val FAILED = "failed"
    }
}
