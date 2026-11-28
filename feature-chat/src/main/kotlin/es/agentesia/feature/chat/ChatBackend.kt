package es.agentesia.feature.chat

import es.agentesia.core.network.AgentInfo
import es.agentesia.core.network.ConnectionStatus
import es.agentesia.core.network.ModelSelection
import es.agentesia.core.network.UploadedFile
import kotlinx.coroutines.flow.StateFlow

/** Fichero del móvil elegido para adjuntar: nombre, tipo y tamaño (-1 si no se sabe). */
data class LocalFile(val uri: String, val name: String, val mime: String, val size: Long)

/** Lo que la pantalla de chat necesita de la capa que gestiona sesión y conexión. */
interface ChatBackend : ModelSelection {
    val status: StateFlow<ConnectionStatus>

    /** Problema de configuración o de alta de sesión que impide conectar, en lenguaje del usuario. */
    val setupProblem: StateFlow<String?>

    fun sendText(text: String) = sendMessage(text, emptyList())

    /** Envía [text] con los ficheros [attachments] (ids del Gateway, ya subidos). */
    fun sendMessage(text: String, attachments: List<String>)

    fun reconnect()

    /** Descarta la conversación actual y abre una sesión nueva. */
    fun newConversation()

    /** Pide al servidor que compacte el contexto de la sesión (documentacion/39 §8); la conversación sigue. */
    fun compactConversation()

    /** Peticiones de permiso del agente pendientes (documentacion/39 §10). */
    val approvals: StateFlow<List<es.agentesia.core.model.ApprovalRequest>>

    /** Responde a una petición de permiso: [choice] `once`, `session`, `always` o `deny`. */
    fun answerApproval(id: String, choice: String)

    // --- Agentes (documentacion/39 §2.1) ---

    /** Agentes que ofrece el servidor; vacía hasta conectar. */
    val agents: StateFlow<List<AgentInfo>>

    /** Iconos de los agentes (id → imagen PNG, JPEG o WebP); los que no tienen icono no aparecen. */
    val agentIcons: StateFlow<Map<String, ByteArray>>

    /** Agente de la conversación en pantalla. */
    val activeAgent: StateFlow<String>

    /** Cambia de agente: empieza una conversación nueva con él y lo recuerda para las siguientes. */
    fun selectAgent(id: String)

    // --- Historial (documentacion/39 §2.2) ---

    /** Vuelve a la conversación [saved] para seguirla: su sesión si el servidor aún la tiene; si no, una nueva con su texto. */
    fun resumeConversation(saved: SavedConversation)

    // --- Ficheros (documentacion/39 §11) ---

    /** Nombre, tipo y tamaño de un fichero del móvil elegido por el usuario; `null` si no se puede leer. */
    suspend fun describeFile(uri: String): LocalFile?

    /** Sube [file] a la sesión actual; [progress] recibe los bytes enviados. Lanza `IOException` si falla. */
    suspend fun uploadFile(file: LocalFile, progress: (Long) -> Unit): UploadedFile

    /** Baja un fichero a la carpeta de descargas del móvil; devuelve la URI para abrirlo. */
    suspend fun downloadFile(fileId: String, name: String, mime: String): String
}
