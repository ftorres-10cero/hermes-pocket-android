package es.agentesia.feature.chat

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import es.agentesia.core.model.ApprovalRequest
import es.agentesia.core.model.ApprovalResolved
import es.agentesia.core.model.ProtocolMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Peticiones de permiso del agente pendientes (documentacion/39 §10): entran con `approval.request`, salen
 * con `approval.resolved`, al responder o al caducar (`expires_at`).
 */
class AgentApprovals(
    private val scope: CoroutineScope,
    incoming: Flow<ProtocolMessage>,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val _pending = MutableStateFlow<List<ApprovalRequest>>(emptyList())
    val pending: StateFlow<List<ApprovalRequest>> = _pending.asStateFlow()

    init {
        scope.launch {
            incoming.collect { message ->
                when (message) {
                    is ApprovalRequest -> add(message)
                    is ApprovalResolved -> remove(message.id)
                    else -> Unit
                }
            }
        }
    }

    private fun add(request: ApprovalRequest) {
        _pending.update { list -> list.filterNot { it.id == request.id } + request }
        request.expiresAt?.let { expires ->
            scope.launch {
                delay(maxOf(0L, expires * 1000 - clock()) + 2_000)
                remove(request.id)
            }
        }
    }

    fun remove(id: String) {
        _pending.update { list -> list.filterNot { it.id == id } }
    }
}

/** Texto de cada opción de Hermes. */
@Composable
internal fun approvalChoiceLabel(choice: String): String = stringResource(
    when (choice) {
        "once" -> R.string.approval_once
        "session" -> R.string.approval_session
        "always" -> R.string.approval_always
        else -> R.string.approval_deny
    },
)

/** Peticiones de permiso del agente, encima de la barra de escritura. */
@Composable
fun AgentApprovalsPanel(viewModel: ChatViewModel, modifier: Modifier = Modifier) {
    val pending by viewModel.approvals.collectAsStateWithLifecycle()
    if (pending.isEmpty()) return
    val state by viewModel.state.collectAsStateWithLifecycle()
    Column(modifier) {
        pending.forEach { request -> ApprovalCard(request, state, onAnswer = { viewModel.answerApproval(request.id, it) }) }
    }
}

/**
 * Una petición: quién la pide, qué quiere hacer (el comando se despliega si es largo), cuánto falta para que
 * caduque y las opciones de más estrecha a más amplia. «En esta conversación» deja de preguntar por lo mismo.
 */
@Composable
private fun ApprovalCard(request: ApprovalRequest, state: ChatUiState, onAnswer: (String) -> Unit) {
    val agent = state.agents.agents.firstOrNull { it.id == state.agents.active }
    val agentName = state.displayName
    var expanded by rememberSaveable(request.id) { mutableStateOf(false) }
    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.tertiary.copy(alpha = 0.6f)),
        elevation = CardDefaults.cardElevation(defaultElevation = 6.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp)
            .animateContentSize(),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (agent != null) {
                    AgentAvatar(agent.id, agent.name, state.agents.icons[agent.id], 36.dp)
                } else {
                    Icon(Icons.Filled.Lock, contentDescription = null, tint = MaterialTheme.colorScheme.tertiary, modifier = Modifier.size(28.dp))
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        stringResource(R.string.approval_title, agentName),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    request.expiresAt?.let { Countdown(it) }
                }
            }
            if (request.description.isNotBlank()) {
                Text(request.description, style = MaterialTheme.typography.bodyLarge)
            }
            if (request.command.isNotBlank()) {
                val long = request.command.lines().size > 4 || request.command.length > 200
                Column(
                    Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surfaceContainerLowest, RoundedCornerShape(12.dp))
                        .then(if (long) Modifier.clickable { expanded = !expanded } else Modifier)
                        .padding(10.dp),
                ) {
                    Text(
                        request.command,
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        maxLines = if (expanded || !long) Int.MAX_VALUE else 4,
                        overflow = TextOverflow.Ellipsis,
                        modifier = if (expanded) Modifier.heightIn(max = 260.dp).verticalScroll(rememberScrollState()) else Modifier,
                    )
                    if (long) {
                        Text(
                            stringResource(if (expanded) R.string.approval_show_less else R.string.approval_show_more),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.align(Alignment.End).padding(top = 4.dp),
                        )
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if ("deny" in request.choices) {
                    OutlinedButton(
                        onClick = { onAnswer("deny") },
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error),
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Filled.Block, contentDescription = null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(approvalChoiceLabel("deny"), color = MaterialTheme.colorScheme.error)
                    }
                }
                if ("once" in request.choices) {
                    Button(onClick = { onAnswer("once") }, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(approvalChoiceLabel("once"), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            if ("session" in request.choices) {
                FilledTonalButton(onClick = { onAnswer("session") }, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Filled.DoneAll, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(approvalChoiceLabel("session"))
                }
                Text(
                    stringResource(R.string.approval_session_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
            }
            if ("always" in request.choices) {
                OutlinedButton(onClick = { onAnswer("always") }, modifier = Modifier.fillMaxWidth()) {
                    Text(approvalChoiceLabel("always"))
                }
            }
        }
    }
}

/** Tiempo que le queda a la petición (`expires_at`, segundos Unix). */
@Composable
private fun Countdown(expiresAt: Long) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(expiresAt) {
        while (true) {
            now = System.currentTimeMillis()
            delay(1_000)
        }
    }
    val left = maxOf(0L, expiresAt - now / 1000)
    Text(
        stringResource(R.string.approval_expires_in, "%d:%02d".format(left / 60, left % 60)),
        style = MaterialTheme.typography.labelMedium,
        color = if (left < 60) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
    )
}
