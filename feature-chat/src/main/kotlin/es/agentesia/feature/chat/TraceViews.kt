package es.agentesia.feature.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import es.agentesia.core.model.AgentTrace
import es.agentesia.core.model.SessionContext
import java.util.Locale

/**
 * Proceso interno de una respuesta (documentacion/39 §8), plegado por defecto: una línea con el número
 * de pasos y las herramientas; al desplegarlo, cada paso con su texto y el extracto del resultado.
 */
@Composable
internal fun TraceGroup(item: ChatItem.Trace) {
    var expanded by rememberSaveable(item.id) { mutableStateOf(false) }
    val stateText = stringResource(if (expanded) R.string.trace_hide else R.string.trace_show)
    val tools = item.steps.filter { it.kind == AgentTrace.TOOL }.mapNotNull { it.title?.let(::shortToolName) }.distinct()
    val header = if (item.steps.size == 1) stringResource(R.string.trace_header_one) else stringResource(R.string.trace_header, item.steps.size)
    Column(Modifier.fillMaxWidth().padding(end = 40.dp)) {
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier
                .clip(RoundedCornerShape(12.dp))
                .clickable { expanded = !expanded }
                .semantics { stateDescription = stateText },
        ) {
            Row(Modifier.padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                if (item.running) {
                    CircularProgressIndicator(Modifier.size(12.dp), strokeWidth = 2.dp)
                } else {
                    Icon(if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, contentDescription = null, modifier = Modifier.size(16.dp))
                }
                Spacer(Modifier.width(6.dp))
                Text(
                    header + if (tools.isEmpty()) "" else " · " + tools.joinToString(", "),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        AnimatedVisibility(expanded) {
            Row(Modifier.padding(start = 10.dp, top = 4.dp)) {
                Spacer(
                    Modifier
                        .width(2.dp)
                        .padding(vertical = 2.dp)
                        .background(MaterialTheme.colorScheme.outlineVariant),
                )
                Column(Modifier.padding(start = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    item.steps.forEach { TraceStepView(it) }
                }
            }
        }
    }
}

@Composable
private fun TraceStepView(step: TraceStep) {
    var open by rememberSaveable(step.id) { mutableStateOf(false) }
    val label = when (step.kind) {
        AgentTrace.TOOL -> step.title ?: AgentTrace.TOOL
        AgentTrace.THINKING -> stringResource(R.string.trace_thinking)
        AgentTrace.COMMENTARY -> stringResource(R.string.trace_commentary)
        else -> stringResource(R.string.trace_status)
    }
    val suffix = when (step.state) {
        TraceStep.RUNNING -> " …"
        TraceStep.DONE -> " ✓"
        TraceStep.FAILED -> " — " + stringResource(R.string.trace_failed)
        else -> ""
    }
    val lines = if (open) Int.MAX_VALUE else 4
    Column(Modifier.fillMaxWidth().clickable { open = !open }) {
        Text(
            label + suffix,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = if (step.state == TraceStep.FAILED) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
        )
        if (step.text.isNotBlank()) {
            Text(
                step.text,
                style = MaterialTheme.typography.bodySmall,
                fontFamily = if (step.kind == AgentTrace.TOOL) FontFamily.Monospace else FontFamily.Default,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = lines,
                overflow = TextOverflow.Ellipsis,
            )
        }
        step.result?.let { result ->
            Text(
                stringResource(R.string.trace_result, formatNumber(step.resultChars ?: result.length)),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 2.dp),
            )
            Text(
                result,
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = lines,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** «18k / 50k» en la cabecera, en verde, ámbar o rojo según lo cerca que esté de la compactación. */
@Composable
internal fun ContextChip(context: SessionContext?, onClick: () -> Unit) {
    val tokens = context?.tokens
    val threshold = context?.threshold
    val text = if (tokens != null && threshold != null) {
        stringResource(R.string.context_short, shortTokens(tokens), shortTokens(threshold))
    } else {
        stringResource(R.string.context_unknown)
    }
    val ratio = if (tokens != null && threshold != null && threshold > 0) tokens.toFloat() / threshold else 0f
    val color = when {
        tokens == null -> MaterialTheme.colorScheme.onSurfaceVariant
        ratio >= 0.9f -> MaterialTheme.colorScheme.error
        ratio >= 0.6f -> Color(0xFFF9A825)
        else -> Color(0xFF2E7D32)
    }
    Text(
        text,
        style = MaterialTheme.typography.labelSmall,
        color = color,
        maxLines = 1,
        modifier = Modifier
            .padding(start = 8.dp)
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 2.dp),
    )
}

/** Detalle del contexto con las acciones «Compactar» y «Nueva conversación». */
@Composable
internal fun ContextDialog(
    context: SessionContext?,
    onCompact: () -> Unit,
    onNewConversation: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.context_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val tokens = context?.tokens
                when {
                    context?.compacted == true && tokens == null -> Text(stringResource(R.string.context_after_compact))
                    tokens != null -> Text(stringResource(R.string.context_tokens, formatNumber(tokens)))
                    else -> Text(stringResource(R.string.context_none))
                }
                context?.threshold?.let { Text(stringResource(R.string.context_threshold, formatNumber(it))) }
                context?.turn?.let { turn ->
                    Text(
                        stringResource(
                            R.string.context_turn,
                            turn.apiCalls ?: 0,
                            turn.toolCalls ?: 0,
                            String.format(Locale.getDefault(), "%.1f", turn.durationS ?: 0.0),
                        ),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    turn.costUsd?.takeIf { it > 0 }?.let {
                        Text(
                            stringResource(R.string.context_turn_cost, String.format(Locale.getDefault(), "%.4f", it)),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
                Text(
                    stringResource(R.string.context_help),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onDismiss()
                onCompact()
            }) { Text(stringResource(R.string.compact)) }
        },
        dismissButton = {
            Row {
                TextButton(onClick = {
                    onDismiss()
                    onNewConversation()
                }) { Text(stringResource(R.string.new_conversation)) }
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) }
            }
        },
    )
}

/** `mcp__obsidian__vault_read` → `vault_read`; `tool_call→mcp__x__y` → `y`. */
internal fun shortToolName(name: String): String = name.substringAfterLast('→').substringAfterLast("__")

internal fun shortTokens(n: Int): String = when {
    n >= 10_000 -> "${(n + 500) / 1000}k"
    n >= 1_000 -> String.format(Locale.ROOT, "%.1fk", n / 1000.0)
    else -> n.toString()
}

private fun formatNumber(n: Int): String = String.format(Locale.getDefault(), "%,d", n)
