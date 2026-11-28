package es.agentesia.core.model

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

/** Versión del protocolo WebSocket que habla este cliente (documentacion/39). */
const val PROTOCOL_VERSION = "1"

@Serializable
sealed interface ProtocolMessage

@Serializable
data class MessageContent(
    val format: String = "text",
    val text: String,
    /** Ficheros subidos antes a la sesión (documentacion/39 §11); `null` = ninguno (no se envía). */
    val attachments: List<AttachmentRef>? = null,
)

/** Referencia a un fichero subido con `POST /api/v1/sessions/{id}/files`. */
@Serializable
data class AttachmentRef(val id: String)

/** Fichero que el agente ofrece o que subió el usuario (documentacion/39 §11): se baja con `GET /api/v1/files/{id}`. */
@Serializable
data class SharedFile(
    val id: String,
    val name: String,
    val mime: String = "application/octet-stream",
    val size: Long = 0,
)

// --- Cliente → servidor ---

@Serializable
@SerialName("message.user")
data class UserMessage(
    val id: String,
    @SerialName("session_id") val sessionId: String,
    val content: MessageContent,
) : ProtocolMessage

@Serializable
@SerialName("tool.result")
data class ToolResult(
    val id: String,
    val success: Boolean,
    val result: JsonObject? = null,
    val error: ToolError? = null,
) : ProtocolMessage

@Serializable
@SerialName("tools.catalog")
data class ToolsCatalog(
    val tools: List<ToolDescriptor>,
) : ProtocolMessage

/** Pide compactar la conversación ya (documentacion/39 §8); el `session_id` no cambia. */
@Serializable
@SerialName("session.compact")
data class SessionCompact(
    val id: String,
) : ProtocolMessage

/** Respuesta a una petición de permiso del agente (documentacion/39 §10). [choice]: `once`, `session`, `always` o `deny`. */
@Serializable
@SerialName("approval.response")
data class ApprovalResponse(
    val id: String,
    @SerialName("approval_id") val approvalId: String,
    val choice: String,
) : ProtocolMessage

// --- Servidor → cliente ---

/** El agente pide permiso para ejecutar un comando (documentacion/39 §10). */
@Serializable
@SerialName("approval.request")
data class ApprovalRequest(
    val id: String,
    @SerialName("session_id") val sessionId: String? = null,
    val command: String = "",
    val description: String = "",
    val choices: List<String> = listOf("once", "deny"),
    @SerialName("expires_at") val expiresAt: Long? = null,
) : ProtocolMessage

/** Petición de permiso resuelta: [status] `approved`, `denied` o `expired`. */
@Serializable
@SerialName("approval.resolved")
data class ApprovalResolved(
    val id: String,
    @SerialName("session_id") val sessionId: String? = null,
    val status: String,
    val choice: String? = null,
) : ProtocolMessage

@Serializable
@SerialName("session.state")
data class SessionState(
    val state: String,
    @SerialName("session_id") val sessionId: String? = null,
    val protocol: String? = null,
    /** Modelo activo de la sesión (solo en `ready`; opcional). */
    val model: String? = null,
) : ProtocolMessage {
    companion object {
        const val READY = "ready"
        const val BUSY = "busy"
        const val IDLE = "idle"
    }
}

/**
 * Respuesta del agente. Con `partial = true`, `text` es un fragmento que se añade al mensaje
 * con el mismo `id`; con `partial = false`, `text` es el texto completo y definitivo.
 */
@Serializable
@SerialName("message.agent")
data class AgentMessage(
    val id: String,
    @SerialName("session_id") val sessionId: String? = null,
    val content: MessageContent,
    val partial: Boolean = false,
) : ProtocolMessage

@Serializable
@SerialName("tool.call")
data class ToolCall(
    val id: String,
    val tool: String,
    val version: String = "1",
    val arguments: JsonObject = JsonObject(emptyMap()),
) : ProtocolMessage

/**
 * Paso del proceso interno del agente (documentacion/39 §8): razonamiento, herramienta, comentario o
 * aviso del gateway, ligado a la respuesta [messageId]. Los pasos con el mismo [id] se funden: con
 * [append], [text] se añade; si no, cada campo presente sustituye al anterior.
 */
@Serializable
@SerialName("agent.trace")
data class AgentTrace(
    val id: String,
    @SerialName("session_id") val sessionId: String? = null,
    @SerialName("message_id") val messageId: String? = null,
    val kind: String,
    val title: String? = null,
    val text: String? = null,
    val append: Boolean = false,
    val state: String? = null,
    val result: String? = null,
    @SerialName("result_chars") val resultChars: Int? = null,
) : ProtocolMessage {
    companion object {
        const val THINKING = "thinking"
        const val TOOL = "tool"
        const val COMMENTARY = "commentary"
        const val STATUS = "status"
    }
}

/** Datos del último turno que acompañan a [SessionContext]. */
@Serializable
data class TurnUsage(
    @SerialName("api_calls") val apiCalls: Int? = null,
    @SerialName("output_tokens") val outputTokens: Int? = null,
    @SerialName("cost_usd") val costUsd: Double? = null,
    @SerialName("duration_s") val durationS: Double? = null,
    @SerialName("tool_calls") val toolCalls: Int? = null,
)

/**
 * Tamaño aproximado del contexto (documentacion/39 §8): [tokens] de prompt por llamada del último turno
 * frente al [threshold] al que Hermes compacta solo. [compacted]: se acaba de compactar.
 */
@Serializable
@SerialName("session.context")
data class SessionContext(
    @SerialName("session_id") val sessionId: String? = null,
    val tokens: Int? = null,
    val threshold: Int? = null,
    val compacted: Boolean = false,
    val turn: TurnUsage? = null,
) : ProtocolMessage

/** El agente ofrece un fichero (herramienta `share_file`, documentacion/39 §11); [title] lo acompaña. */
@Serializable
@SerialName("file.shared")
data class FileShared(
    val id: String,
    @SerialName("session_id") val sessionId: String? = null,
    val file: SharedFile,
    val title: String? = null,
) : ProtocolMessage

/** Confirmación de recepción de un mensaje enviado por el cliente. */
@Serializable
@SerialName("ack")
data class Ack(
    val id: String,
) : ProtocolMessage

@Serializable
@SerialName("error")
data class ProtocolError(
    val code: String,
    val message: String,
    @SerialName("diagnostic_id") val diagnosticId: String? = null,
    @SerialName("ref_id") val refId: String? = null,
) : ProtocolMessage

@Serializable
data class ToolError(
    val code: String,
    val message: String,
)

object ProtocolCodec {
    @OptIn(ExperimentalSerializationApi::class)
    val json = Json {
        classDiscriminator = "type"
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
    }

    fun encode(message: ProtocolMessage): String =
        json.encodeToString(ProtocolMessage.serializer(), message)

    /** Devuelve `null` para tipos desconocidos o mensajes mal formados. */
    fun decode(text: String): ProtocolMessage? =
        try {
            json.decodeFromString(ProtocolMessage.serializer(), text)
        } catch (e: SerializationException) {
            null
        } catch (e: IllegalArgumentException) {
            null
        }
}
