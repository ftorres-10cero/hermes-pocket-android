package es.agentesia.feature.chat

import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.pluralStringResource
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.text.DateFormat
import java.util.Date

/** Conversaciones pasadas guardadas en el teléfono: lista y lectura de cada una. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HistoryScreen(viewModel: ChatViewModel, onClose: () -> Unit) {
    val history by viewModel.historyState.collectAsStateWithLifecycle()
    val opened = history.opened
    BackHandler { if (opened != null) viewModel.closeHistoryConversation() else onClose() }

    var confirmClearAll by rememberSaveable { mutableStateOf(false) }
    var confirmDelete by rememberSaveable { mutableStateOf<String?>(null) }
    val deletable = history.conversations.any { it.id != history.currentId }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        opened?.title ?: stringResource(R.string.history),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                navigationIcon = {
                    IconButton(onClick = { if (opened != null) viewModel.closeHistoryConversation() else onClose() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back))
                    }
                },
                actions = {
                    if (opened != null && opened.id != history.currentId) {
                        // Documentacion/39 §2.2: seguir la conversación (su sesión o una nueva con su texto).
                        TextButton(onClick = {
                            viewModel.resumeConversation(opened)
                            onClose()
                        }) {
                            Text(
                                if (history.showsAgent(opened.agent)) {
                                    stringResource(R.string.continue_with_agent, history.agentOf(opened.agent).name)
                                } else {
                                    stringResource(R.string.continue_conversation)
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        IconButton(onClick = { confirmDelete = opened.id }) {
                            Icon(Icons.Filled.Delete, contentDescription = stringResource(R.string.delete_this_conversation))
                        }
                    } else if (opened == null && deletable) {
                        IconButton(onClick = { confirmClearAll = true }) {
                            Icon(Icons.Filled.DeleteSweep, contentDescription = stringResource(R.string.delete_all_history))
                        }
                    }
                },
            )
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            if (opened != null) {
                Transcript(opened, history)
            } else {
                ConversationList(
                    history = history,
                    onOpen = { id -> if (id == history.currentId) onClose() else viewModel.openHistoryConversation(id) },
                    onDelete = { confirmDelete = it },
                )
            }
        }
    }

    confirmDelete?.let { id ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text(stringResource(R.string.delete_conversation_title)) },
            text = { Text(stringResource(R.string.delete_conversation_text)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = null
                    viewModel.deleteHistoryConversation(id)
                }) { Text(stringResource(R.string.delete)) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    if (confirmClearAll) {
        AlertDialog(
            onDismissRequest = { confirmClearAll = false },
            title = { Text(stringResource(R.string.delete_all_title)) },
            text = { Text(stringResource(R.string.delete_all_text)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmClearAll = false
                    viewModel.clearHistory()
                }) { Text(stringResource(R.string.delete_all)) }
            },
            dismissButton = { TextButton(onClick = { confirmClearAll = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
private fun ConversationList(history: HistoryUi, onOpen: (String) -> Unit, onDelete: (String) -> Unit) {
    if (history.conversations.isEmpty()) {
        Column(
            Modifier.fillMaxSize().padding(32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Text(
                stringResource(R.string.history_empty),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
        return
    }
    LazyColumn(
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(history.conversations, key = { it.id }) { item ->
            val current = item.id == history.currentId
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(
                    containerColor = if (current) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onOpen(item.id) },
            ) {
                Row(Modifier.padding(start = 16.dp, top = 12.dp, bottom = 12.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        if (history.showsAgent(item.agent)) AgentLabel(history, item.agent)
                        Text(
                            item.title,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            (if (current) stringResource(R.string.history_current) else "") + formatDate(item.updatedAt) + " · " +
                                pluralStringResource(R.plurals.messages_count, item.messageCount, item.messageCount),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (!current) {
                        IconButton(onClick = { onDelete(item.id) }) {
                            Icon(Icons.Filled.Delete, contentDescription = stringResource(R.string.delete_conversation))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Transcript(conversation: SavedConversation, history: HistoryUi) {
    LazyColumn(
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (history.showsAgent(conversation.agent)) {
            item {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) { AgentLabel(history, conversation.agent) }
            }
        }
        item {
            Text(
                formatDate(conversation.startedAt),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        items(conversation.messages) { message ->
            val text = message.file?.let { f -> listOf("📎 ${f.name}", message.text).filter(String::isNotBlank).joinToString("\n") } ?: message.text
            Bubble(text, mine = message.role == SavedMessage.Role.USER, footer = null)
        }
    }
}

/** Icono y nombre del agente de una conversación. */
@Composable
private fun AgentLabel(history: HistoryUi, agent: String?) {
    val info = history.agentOf(agent)
    Row(Modifier.padding(bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        AgentAvatar(info.id, info.name, history.agents.icons[info.id], 18.dp)
        Spacer(Modifier.width(6.dp))
        Text(
            info.name,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private fun formatDate(millis: Long): String =
    DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(millis))
