package es.agentesia.core.tools

import es.agentesia.core.model.RiskLevel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID

/** Petición al usuario que la interfaz debe resolver. */
sealed interface PendingInteraction {
    val id: String
    val toolName: String

    data class Confirmation(
        override val id: String,
        override val toolName: String,
        val summary: String,
        val risk: RiskLevel,
        /** Se puede responder «Permitir siempre» (no en acciones de riesgo alto). */
        val canAllowAlways: Boolean = false,
    ) : PendingInteraction

    data class Permission(
        override val id: String,
        override val toolName: String,
        val permissionsAnyOf: List<String>,
    ) : PendingInteraction
}

/**
 * Cola de interacciones pendientes entre el ejecutor de herramientas y la interfaz.
 * El ejecutor suspende hasta que la UI responde o vence el plazo.
 */
/** Respuesta a una confirmación. */
enum class ConfirmAnswer { ALLOW_ONCE, ALLOW_ALWAYS, REJECT }

class InteractionBroker(
    private val timeoutMillis: Long = 120_000,
) {
    private val waiting = mutableMapOf<String, CompletableDeferred<ConfirmAnswer>>()
    private val _pending = MutableStateFlow<List<PendingInteraction>>(emptyList())
    val pending: StateFlow<List<PendingInteraction>> = _pending.asStateFlow()

    /** `true` aceptado, `false` rechazado, `null` sin respuesta a tiempo. */
    suspend fun confirm(toolName: String, summary: String, risk: RiskLevel): Boolean? =
        confirmWithAlways(toolName, summary, risk, canAllowAlways = false)?.let { it != ConfirmAnswer.REJECT }

    /** Como [confirm], pero la interfaz puede ofrecer «Permitir siempre»; `null` sin respuesta a tiempo. */
    suspend fun confirmWithAlways(toolName: String, summary: String, risk: RiskLevel, canAllowAlways: Boolean): ConfirmAnswer? =
        await(PendingInteraction.Confirmation(newId(), toolName, summary, risk, canAllowAlways))

    /** `true` concedido, `false` denegado, `null` sin respuesta a tiempo. */
    suspend fun requestPermission(toolName: String, anyOf: List<String>): Boolean? =
        await(PendingInteraction.Permission(newId(), toolName, anyOf))?.let { it != ConfirmAnswer.REJECT }

    fun resolve(id: String, accepted: Boolean) = answer(id, if (accepted) ConfirmAnswer.ALLOW_ONCE else ConfirmAnswer.REJECT)

    fun answer(id: String, answer: ConfirmAnswer) {
        val deferred = synchronized(waiting) { waiting.remove(id) } ?: return
        _pending.update { list -> list.filterNot { it.id == id } }
        deferred.complete(answer)
    }

    private suspend fun await(interaction: PendingInteraction): ConfirmAnswer? {
        val deferred = CompletableDeferred<ConfirmAnswer>()
        synchronized(waiting) { waiting[interaction.id] = deferred }
        _pending.update { it + interaction }
        try {
            return withTimeoutOrNull(timeoutMillis) { deferred.await() }
        } finally {
            synchronized(waiting) { waiting.remove(interaction.id) }
            _pending.update { list -> list.filterNot { it.id == interaction.id } }
        }
    }

    private fun newId() = UUID.randomUUID().toString()
}
