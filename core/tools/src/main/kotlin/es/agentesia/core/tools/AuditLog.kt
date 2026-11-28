package es.agentesia.core.tools

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** Registro de una ejecución. No guarda argumentos ni resultados para no retener datos sensibles. */
data class AuditEntry(
    val timestampMillis: Long,
    val callId: String,
    val tool: String,
    val decision: Decision,
    val outcomeCode: String?,
    /** Paquete de la aplicación afectada, si la herramienta actúa sobre una. */
    val target: String? = null,
) {
    enum class Decision { AUTO, CONFIRMED, REJECTED, BLOCKED }

    val success: Boolean get() = outcomeCode == null
}

/** Registro en memoria, acotado; se pierde al cerrar el proceso. */
class AuditLog(private val capacity: Int = 100) {
    private val _entries = MutableStateFlow<List<AuditEntry>>(emptyList())
    val entries: StateFlow<List<AuditEntry>> = _entries.asStateFlow()

    fun record(entry: AuditEntry) {
        _entries.update { (listOf(entry) + it).take(capacity) }
    }

    fun clear() {
        _entries.value = emptyList()
    }
}
