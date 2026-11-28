package es.agentesia.core.tools

import es.agentesia.core.model.ToolDescriptor

/** Política del usuario para una herramienta. */
enum class ToolPolicy {
    /** Se ejecuta sin preguntar (si hay permisos Android). */
    ALLOW,

    /** Cada ejecución requiere confirmación explícita. */
    ASK,

    /** El agente no puede usarla y no se anuncia en el catálogo. */
    DISABLED,
    ;

    companion object {
        fun default(descriptor: ToolDescriptor): ToolPolicy =
            if (descriptor.requiresConfirmation) ASK else ALLOW
    }
}

interface ToolPolicyProvider {
    suspend fun policyFor(descriptor: ToolDescriptor): ToolPolicy
}

/** Guarda «Permitir siempre» elegido en una confirmación; lo implementan los ajustes. */
interface PolicyEditor {
    suspend fun allowToolAlways(tool: String)
    suspend fun allowAppAlways(packageName: String)
}

/** Estado de los permisos Android, implementado por la capa de UI. */
interface PermissionGate {
    fun isGranted(anyOf: List<String>): Boolean
}
