package es.agentesia.core.tools

import es.agentesia.core.model.RiskLevel
import es.agentesia.core.model.ToolCall
import es.agentesia.core.model.ToolDescriptor
import es.agentesia.core.model.ToolError
import es.agentesia.core.model.ToolErrorCodes
import es.agentesia.core.model.ToolResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout

/**
 * Ejecuta `tool.call` siguiendo `validar → política de la app → permisos → confirmación → ejecutar` (doc 31).
 *
 * Las llamadas son idempotentes por `id`: si el servidor repite una llamada tras una
 * reconexión, se devuelve el resultado ya obtenido sin volver a ejecutar la acción.
 */
class ToolExecutor(
    private val registry: ToolRegistry,
    private val policies: ToolPolicyProvider,
    private val permissions: PermissionGate,
    private val broker: InteractionBroker,
    private val audit: AuditLog,
    private val appPolicies: AppPolicyProvider = AllowAllApps,
    /** Si no es `null`, las confirmaciones de riesgo no alto ofrecen «Permitir siempre». */
    private val policyEditor: PolicyEditor? = null,
    private val clock: () -> Long = System::currentTimeMillis,
    private val executionTimeoutMillis: Long = 30_000,
    private val idempotencyCapacity: Int = 64,
) {
    private val calls = object : LinkedHashMap<String, CompletableDeferred<ToolResult>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CompletableDeferred<ToolResult>>) =
            size > idempotencyCapacity
    }

    /** Descriptores de las herramientas no desactivadas, para anunciarlas al servidor. */
    suspend fun catalog(): List<ToolDescriptor> =
        registry.all.map { it.descriptor }.filter { policies.policyFor(it) != ToolPolicy.DISABLED }

    suspend fun handle(call: ToolCall): ToolResult {
        val (deferred, owner) = synchronized(calls) {
            calls[call.id]?.let { it to false }
                ?: CompletableDeferred<ToolResult>().also { calls[call.id] = it }.let { it to true }
        }
        if (!owner) return deferred.await()
        val result = try {
            run(call)
        } catch (e: CancellationException) {
            synchronized(calls) { calls.remove(call.id) }
            deferred.cancel(e)
            throw e
        }
        deferred.complete(result)
        return result
    }

    private suspend fun run(call: ToolCall): ToolResult {
        val tool = registry[call.tool]
            ?: return fail(call, AuditEntry.Decision.BLOCKED, ToolErrorCodes.UNKNOWN_TOOL, "Herramienta no disponible")
        if (call.version !in tool.supportedVersions) {
            return fail(call, AuditEntry.Decision.BLOCKED, ToolErrorCodes.UNSUPPORTED_VERSION, "Versión ${call.version} no soportada")
        }
        val policy = policies.policyFor(tool.descriptor)
        if (policy == ToolPolicy.DISABLED) {
            return fail(call, AuditEntry.Decision.BLOCKED, ToolErrorCodes.TOOL_DISABLED, "El usuario ha desactivado esta herramienta")
        }
        tool.validate(call.arguments)?.let {
            return fail(call, AuditEntry.Decision.BLOCKED, ToolErrorCodes.INVALID_ARGUMENTS, it)
        }
        val target = tool.targetPackage(call.arguments)
        val appPolicy = target?.let { appPolicies.appPolicyFor(it) }
        if (appPolicy == ToolPolicy.DISABLED) {
            return fail(call, AuditEntry.Decision.BLOCKED, ToolErrorCodes.PERMISSION_DENIED, "El usuario ha bloqueado esta aplicación", target)
        }
        if (tool.permissionsAnyOf.isNotEmpty() && !permissions.isGranted(tool.permissionsAnyOf)) {
            val granted = broker.requestPermission(call.tool, tool.permissionsAnyOf)
            if (granted == null) {
                return fail(call, AuditEntry.Decision.BLOCKED, ToolErrorCodes.USER_UNAVAILABLE, "El usuario no respondió", target)
            }
            if (!granted || !permissions.isGranted(tool.permissionsAnyOf)) {
                return fail(call, AuditEntry.Decision.BLOCKED, ToolErrorCodes.PERMISSION_DENIED, "Permiso de Android denegado", target)
            }
        }
        // Una sola pregunta aunque pidan confirmación a la vez la herramienta y la aplicación.
        val decision = if (policy == ToolPolicy.ASK || appPolicy == ToolPolicy.ASK) {
            val canAlways = policyEditor != null && tool.descriptor.risk != RiskLevel.HIGH
            when (broker.confirmWithAlways(call.tool, tool.describe(call.arguments), tool.descriptor.risk, canAlways)) {
                ConfirmAnswer.ALLOW_ONCE -> AuditEntry.Decision.CONFIRMED
                ConfirmAnswer.ALLOW_ALWAYS -> {
                    // Deja de preguntar por esta herramienta y, si la hay, por esta aplicación.
                    if (policy == ToolPolicy.ASK) policyEditor?.allowToolAlways(call.tool)
                    if (target != null && appPolicy == ToolPolicy.ASK) policyEditor?.allowAppAlways(target)
                    AuditEntry.Decision.CONFIRMED
                }
                ConfirmAnswer.REJECT -> return fail(call, AuditEntry.Decision.REJECTED, ToolErrorCodes.USER_REJECTED, "El usuario canceló la acción", target)
                null -> return fail(call, AuditEntry.Decision.BLOCKED, ToolErrorCodes.USER_UNAVAILABLE, "El usuario no respondió", target)
            }
        } else {
            AuditEntry.Decision.AUTO
        }
        val outcome = try {
            withTimeout(executionTimeoutMillis) { tool.execute(call.arguments) }
        } catch (e: TimeoutCancellationException) {
            ToolOutcome.Failure(ToolErrorCodes.TIMEOUT, "La herramienta no respondió a tiempo")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ToolOutcome.Failure(ToolErrorCodes.FAILED, "Error al ejecutar la herramienta")
        }
        return when (outcome) {
            is ToolOutcome.Success -> {
                record(call, decision, null, target)
                ToolResult(call.id, success = true, result = outcome.result)
            }
            is ToolOutcome.Failure -> fail(call, decision, outcome.code, outcome.message, target)
        }
    }

    private fun fail(call: ToolCall, decision: AuditEntry.Decision, code: String, message: String, target: String? = null): ToolResult {
        record(call, decision, code, target)
        return ToolResult(call.id, success = false, error = ToolError(code, message))
    }

    private fun record(call: ToolCall, decision: AuditEntry.Decision, code: String?, target: String? = null) {
        audit.record(AuditEntry(clock(), call.id, call.tool, decision, code, target))
    }
}
