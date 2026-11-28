package es.agentesia.core.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
enum class RiskLevel {
    @SerialName("low") LOW,
    @SerialName("medium") MEDIUM,
    @SerialName("high") HIGH,
}

/** Descripción pública de una herramienta, tal como se anuncia al servidor. */
@Serializable
data class ToolDescriptor(
    val name: String,
    val version: String,
    val description: String,
    val risk: RiskLevel,
    @SerialName("requires_confirmation") val requiresConfirmation: Boolean,
    /** JSON Schema de los argumentos. */
    val parameters: kotlinx.serialization.json.JsonObject,
)

/** Códigos de error estables devueltos en `tool.result`. */
object ToolErrorCodes {
    const val UNKNOWN_TOOL = "unknown_tool"
    const val UNSUPPORTED_VERSION = "unsupported_version"
    const val TOOL_DISABLED = "tool_disabled"
    const val INVALID_ARGUMENTS = "invalid_arguments"
    const val PERMISSION_DENIED = "permission_denied"
    const val USER_REJECTED = "user_rejected"
    const val USER_UNAVAILABLE = "user_unavailable"
    const val UNAVAILABLE = "unavailable"
    const val TIMEOUT = "timeout"
    const val FAILED = "failed"
}
