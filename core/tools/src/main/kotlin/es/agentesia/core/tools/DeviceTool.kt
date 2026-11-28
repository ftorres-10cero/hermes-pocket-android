package es.agentesia.core.tools

import es.agentesia.core.model.ToolDescriptor
import kotlinx.serialization.json.JsonObject

/** Capacidad del dispositivo que el agente puede solicitar mediante `tool.call`. */
interface DeviceTool {
    val descriptor: ToolDescriptor

    /** Versiones del contrato que acepta esta implementación. */
    val supportedVersions: Set<String> get() = setOf(descriptor.version)

    /**
     * Permisos Android necesarios; basta con que se conceda uno de ellos
     * (p. ej. ubicación precisa o aproximada). Vacío si no requiere permisos.
     */
    val permissionsAnyOf: List<String> get() = emptyList()

    /**
     * Paquete de la aplicación sobre la que actúa la llamada, o `null` si no actúa sobre ninguna.
     * El ejecutor aplica la política del usuario para esa aplicación (permitir, preguntar o bloquear).
     */
    fun targetPackage(arguments: JsonObject): String? = null

    /** Devuelve un mensaje de error si los argumentos no son válidos. */
    fun validate(arguments: JsonObject): String? = null

    /** Texto para el usuario cuando se pide confirmación, p. ej. «Abrir Maps hacia Casa». */
    fun describe(arguments: JsonObject): String = descriptor.description

    suspend fun execute(arguments: JsonObject): ToolOutcome
}

sealed interface ToolOutcome {
    data class Success(val result: JsonObject) : ToolOutcome
    data class Failure(val code: String, val message: String) : ToolOutcome
}

class ToolRegistry(tools: List<DeviceTool>) {
    private val byName = tools.associateBy { it.descriptor.name }

    init {
        require(byName.size == tools.size) { "Nombres de herramienta duplicados" }
    }

    val all: List<DeviceTool> get() = byName.values.toList()

    operator fun get(name: String): DeviceTool? = byName[name]
}
