package es.agentesia.feature.chat

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.remember
import androidx.compose.ui.res.stringResource
import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.offset
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.InsertDriveFile
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AssistChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.InputChip
import android.content.Intent
import android.net.Uri
import android.text.format.Formatter
import androidx.compose.material.icons.filled.Compress
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.ui.draw.alpha
import kotlin.math.PI
import kotlin.math.sin
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import es.agentesia.core.network.ConnectionError
import es.agentesia.core.network.CreditInfo
import es.agentesia.core.network.ConnectionState
import es.agentesia.core.network.ConnectionStatus
import es.agentesia.feature.voice.VoiceInputState

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(
    viewModel: ChatViewModel,
    onOpenSettings: () -> Unit,
    onOpenVoice: () -> Unit,
    logo: @Composable () -> Unit = {},
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current

    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) viewModel.onMicClick() else viewModel.onMicPermissionDenied()
    }
    val inboxOpen by viewModel.inboxOpen.collectAsStateWithLifecycle()
    if (inboxOpen) {
        NotificationsScreen(viewModel, state.agentName, onClose = viewModel::closeInbox)
        return
    }
    val draft by viewModel.draft.collectAsStateWithLifecycle()

    var showHistory by rememberSaveable { mutableStateOf(false) }
    if (showHistory) {
        HistoryScreen(viewModel, onClose = { showHistory = false })
        return
    }

    var showContext by rememberSaveable { mutableStateOf(false) }
    if (showContext) {
        ContextDialog(
            context = state.context,
            onCompact = viewModel::compactConversation,
            onNewConversation = viewModel::newConversation,
            onDismiss = { showContext = false },
        )
    }

    var showAgents by rememberSaveable { mutableStateOf(false) }
    val canChangeAgent = state.agents.agents.size > 1

    var showModels by rememberSaveable { mutableStateOf(false) }
    if (showModels) {
        ModelPickerSheet(
            models = state.models,
            onOpen = viewModel::loadModels,
            onSelect = viewModel::selectModel,
            onDismiss = { showModels = false },
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        AgentSelector(state, open = showAgents, onOpenChange = { showAgents = it }, onSelect = viewModel::selectAgent)
                        Row(
                            Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable(onClickLabel = stringResource(R.string.change_model)) { showModels = true },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            ConnectionIndicator(state.status, state.agentBusy)
                            state.models.activeName?.let { name ->
                                Text(
                                    "  ·  $name",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                )
                                if (state.models.activeProvider?.credit?.status == CreditInfo.EMPTY) {
                                    Text(
                                        stringResource(R.string.no_credit_suffix),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.error,
                                        maxLines = 1,
                                    )
                                }
                                Icon(Icons.Filled.ArrowDropDown, contentDescription = null, modifier = Modifier.size(16.dp))
                            }
                            ContextChip(state.context, onClick = { showContext = true })
                        }
                    }
                },
                actions = {
                    InboxButton(state.unreadNotifications, onClick = viewModel::openInbox)
                    ChatMenu(
                        onChangeAgent = if (canChangeAgent) ({ showAgents = true }) else null,
                        onNewConversation = viewModel::newConversation,
                        onOpenHistory = { showHistory = true },
                        onOpenContext = { showContext = true },
                    )
                },
            )
        },
    ) { padding ->
        Column(
            Modifier
                .padding(padding)
                .consumeWindowInsets(padding)
                .fillMaxSize()
                .imePadding(),
        ) {
            StatusBanner(state, onOpenSettings, viewModel::reconnect)
            Messages(
                state, logo, Modifier.weight(1f), onDownload = viewModel::download,
                onChangeAgent = if (canChangeAgent) ({ showAgents = true }) else null,
            )
            AgentApprovalsPanel(viewModel)
            PendingInteractionsPanel(viewModel)
            SpeechBar(
                speech = state.speech,
                voiceChatActive = state.voiceChat.active,
                onStop = viewModel::interruptSpeech,
                onResume = viewModel::resumeSpeech,
                onDiscard = viewModel::discardSpeech,
            )
            (state.voice as? VoiceInputState.Error)?.let {
                Text(
                    it.message,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }
            AttachmentChips(state.attachments, onRemove = viewModel::removeAttachment)
            InputBar(
                draft = draft,
                onDraftConsumed = viewModel::draftConsumed,
                voice = state.voice,
                attachments = state.attachments,
                onAttach = viewModel::attach,
                onSend = viewModel::send,
                onOpenVoice = onOpenVoice,
                onMic = {
                    val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                        PackageManager.PERMISSION_GRANTED
                    if (granted) viewModel.onMicClick() else micPermission.launch(Manifest.permission.RECORD_AUDIO)
                },
            )
        }
    }
}

@Composable
private fun ChatMenu(
    onChangeAgent: (() -> Unit)?,
    onNewConversation: () -> Unit,
    onOpenHistory: () -> Unit,
    onOpenContext: () -> Unit,
) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    var confirming by rememberSaveable { mutableStateOf(false) }
    Box {
        IconButton(onClick = { expanded = true }) {
            Icon(Icons.Filled.MoreVert, contentDescription = stringResource(R.string.more_options))
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            if (onChangeAgent != null) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.change_agent)) },
                    leadingIcon = { Icon(Icons.Filled.SmartToy, contentDescription = null) },
                    onClick = {
                        expanded = false
                        onChangeAgent()
                    },
                )
            }
            DropdownMenuItem(
                text = { Text(stringResource(R.string.history)) },
                leadingIcon = { Icon(Icons.Filled.History, contentDescription = null) },
                onClick = {
                    expanded = false
                    onOpenHistory()
                },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.compact_conversation)) },
                leadingIcon = { Icon(Icons.Filled.Compress, contentDescription = null) },
                onClick = {
                    expanded = false
                    onOpenContext()
                },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.new_conversation)) },
                leadingIcon = { Icon(Icons.Filled.Add, contentDescription = null) },
                onClick = {
                    expanded = false
                    confirming = true
                },
            )
        }
    }
    if (confirming) {
        AlertDialog(
            onDismissRequest = { confirming = false },
            title = { Text(stringResource(R.string.new_conversation_title)) },
            text = { Text(stringResource(R.string.new_conversation_text)) },
            confirmButton = {
                TextButton(onClick = {
                    confirming = false
                    onNewConversation()
                }) { Text(stringResource(R.string.start)) }
            },
            dismissButton = { TextButton(onClick = { confirming = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
private fun ConnectionIndicator(status: ConnectionStatus, busy: Boolean) {
    val (color, text) = when (status.state) {
        ConnectionState.AUTHENTICATED -> Color(0xFF2E7D32) to stringResource(if (busy) R.string.status_typing else R.string.status_connected)
        ConnectionState.CONNECTED, ConnectionState.CONNECTING -> Color(0xFFF9A825) to stringResource(R.string.status_connecting)
        ConnectionState.DISCONNECTED -> MaterialTheme.colorScheme.error to stringResource(R.string.status_offline)
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .size(8.dp)
                .background(color, CircleShape),
        )
        Spacer(Modifier.width(6.dp))
        Text(text, style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
private fun StatusBanner(state: ChatUiState, onOpenSettings: () -> Unit, onRetry: () -> Unit) {
    val problem = state.setupProblem
    val authFailed = state.status.error == ConnectionError.AUTH
    val retrying = state.status.state == ConnectionState.DISCONNECTED && state.status.attempt > 0
    if (problem == null && !authFailed && !retrying) return
    Surface(color = MaterialTheme.colorScheme.errorContainer, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                problem ?: if (authFailed) {
                    stringResource(R.string.banner_auth)
                } else {
                    stringResource(R.string.banner_retrying, state.status.attempt)
                },
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodySmall,
            )
            if (problem != null || authFailed) {
                TextButton(onClick = onOpenSettings) { Text(stringResource(R.string.settings)) }
            }
            TextButton(onClick = onRetry) { Text(stringResource(R.string.retry)) }
        }
    }
}

@Composable
private fun Messages(
    state: ChatUiState,
    logo: @Composable () -> Unit,
    modifier: Modifier,
    onDownload: (ChatItem.File) -> Unit,
    onChangeAgent: (() -> Unit)?,
) {
    val listState = rememberLazyListState()
    val last = state.items.lastOrNull()
    // Mientras el agente prepara la respuesta y aún no ha empezado a escribirla, se ven los puntos.
    val typing = state.agentBusy && !(last is ChatItem.Agent && last.streaming && last.text.isNotEmpty())
    LaunchedEffect(state.items.size, (last as? ChatItem.Agent)?.text?.length, typing) {
        if (state.items.isNotEmpty()) listState.animateScrollToItem(state.items.lastIndex + if (typing) 1 else 0)
    }
    if (state.items.isEmpty()) {
        Column(
            modifier.fillMaxWidth().padding(32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            logo()
            Spacer(Modifier.height(16.dp))
            Text(
                stringResource(R.string.empty_chat, state.displayName),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            if (onChangeAgent != null) {
                Spacer(Modifier.height(12.dp))
                AssistChip(
                    onClick = onChangeAgent,
                    label = { Text(stringResource(R.string.change_agent)) },
                    leadingIcon = { Icon(Icons.Filled.SmartToy, contentDescription = null, modifier = Modifier.size(18.dp)) },
                )
            }
        }
        return
    }
    LazyColumn(
        modifier = modifier.fillMaxWidth(),
        state = listState,
        contentPadding = androidx.compose.foundation.layout.PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(state.items, key = { it.id }) { item ->
            when (item) {
                is ChatItem.User -> Bubble(item.text, mine = true, footer = if (item.queued) stringResource(R.string.pending_send) else null)
                is ChatItem.Agent -> if (item.text.isEmpty()) {
                    if (!typing) TypingBubble(state.displayName)
                } else {
                    Bubble(item.text, mine = false, footer = null)
                }
                is ChatItem.ToolActivity -> ToolActivityRow(item, state.displayName)
                is ChatItem.File -> FileCard(item, onDownload)
                is ChatItem.Trace -> TraceGroup(item)
                is ChatItem.Notice -> Text(
                    item.text,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (item.info) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
                    textAlign = if (item.info) TextAlign.Center else TextAlign.Start,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        if (typing) {
            item(key = "typing") { TypingBubble(state.displayName) }
        }
    }
}

/** Burbuja del agente con tres puntos que suben y bajan: está escribiendo la respuesta. */
@Composable
private fun TypingBubble(agentName: String) {
    val typingDescription = stringResource(R.string.agent_typing, agentName)
    val transition = rememberInfiniteTransition(label = "escribiendo")
    val progress by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1200, easing = LinearEasing)),
        label = "puntos",
    )
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterStart) {
        Surface(
            color = MaterialTheme.colorScheme.surface,
            shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomEnd = 20.dp, bottomStart = 6.dp),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier.semantics { contentDescription = typingDescription },
        ) {
            Row(
                Modifier
                    .padding(horizontal = 18.dp, vertical = 16.dp)
                    .height(12.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                repeat(3) { index ->
                    // Cada punto sube un poco después del anterior.
                    val phase = ((progress - index * 0.18f) % 1f + 1f) % 1f
                    val lift = if (phase < 0.5f) sin(phase * 2f * PI.toFloat()) else 0f
                    Box(
                        Modifier
                            .offset(y = (-4 * lift).dp)
                            .size(8.dp)
                            .alpha(0.4f + 0.6f * lift)
                            .background(MaterialTheme.colorScheme.onSurfaceVariant, CircleShape),
                    )
                }
            }
        }
    }
}

/** Aviso de lectura en voz alta: «Parar» mientras lee y «Reanudar» si se interrumpió. */
@Composable
private fun SpeechBar(
    speech: SpeechUi,
    voiceChatActive: Boolean,
    onStop: () -> Unit,
    onResume: () -> Unit,
    onDiscard: () -> Unit,
) {
    // En la charla de voz estos controles están en su propia pantalla (orbe y botón «Reanudar»).
    if (voiceChatActive || (!speech.speaking && !speech.canResume)) return
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp),
    ) {
        Row(Modifier.padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(
                if (speech.speaking) Icons.AutoMirrored.Filled.VolumeUp else Icons.AutoMirrored.Filled.VolumeOff,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(10.dp))
            Text(
                stringResource(if (speech.speaking) R.string.reading_reply else R.string.reading_interrupted),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f),
            )
            if (speech.speaking) {
                TextButton(onClick = onStop) {
                    Icon(Icons.Filled.Stop, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(R.string.stop))
                }
            } else {
                TextButton(onClick = onResume) {
                    Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(R.string.resume))
                }
                IconButton(onClick = onDiscard) {
                    Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.discard_reading), modifier = Modifier.size(18.dp))
                }
            }
        }
    }
}

@Composable
internal fun Bubble(text: String, mine: Boolean, footer: String?) {
    val shape = if (mine) {
        RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomEnd = 6.dp, bottomStart = 20.dp)
    } else {
        RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomEnd = 20.dp, bottomStart = 6.dp)
    }
    Box(Modifier.fillMaxWidth(), contentAlignment = if (mine) Alignment.CenterEnd else Alignment.CenterStart) {
        Surface(
            color = if (mine) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
            contentColor = if (mine) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
            shape = shape,
            border = if (mine) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier.widthIn(max = 320.dp),
        ) {
            Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                Text(linkified(text, MaterialTheme.colorScheme.primary), style = MaterialTheme.typography.bodyLarge)
                footer?.let {
                    Text(it, style = MaterialTheme.typography.labelSmall, fontStyle = FontStyle.Italic)
                }
            }
        }
    }
}

@Composable
private fun ToolActivityRow(item: ChatItem.ToolActivity, agentName: String) {
    val suffix = when (val s = item.status) {
        ChatItem.ToolActivity.Status.Running -> "…"
        ChatItem.ToolActivity.Status.Done -> " ✓"
        is ChatItem.ToolActivity.Status.Failed -> " — ${s.message}"
    }
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (item.status == ChatItem.ToolActivity.Status.Running) {
            CircularProgressIndicator(Modifier.size(12.dp), strokeWidth = 2.dp)
            Spacer(Modifier.width(6.dp))
        }
        Text(
            toolRequestText(agentName, item.tool) + suffix,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun InputBar(
    draft: String?,
    onDraftConsumed: () -> Unit,
    voice: VoiceInputState,
    attachments: List<PendingAttachment>,
    onAttach: (String) -> Unit,
    onSend: (String) -> Unit,
    onOpenVoice: () -> Unit,
    onMic: () -> Unit,
) {
    var text by rememberSaveable { mutableStateOf("") }
    // Texto propuesto (p. ej. «hablar de este aviso»): se pone en la caja para completarlo y enviarlo.
    LaunchedEffect(draft) {
        if (draft != null) {
            text = draft
            onDraftConsumed()
        }
    }
    val listening = voice is VoiceInputState.Listening
    val pickFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) onAttach(uri.toString())
    }
    val hasReady = attachments.any { it.fileId != null }
    val uploading = attachments.any { it.uploading }
    val micDescription = stringResource(if (listening) R.string.stop_dictation else R.string.dictate)
    val voiceDescription = stringResource(R.string.start_voice_chat)
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        OutlinedTextField(
            value = if (listening) (voice as VoiceInputState.Listening).partial else text,
            onValueChange = { if (!listening) text = it },
            placeholder = { Text(stringResource(if (listening) R.string.listening else R.string.type_message)) },
            readOnly = listening,
            maxLines = 5,
            shape = RoundedCornerShape(28.dp),
            leadingIcon = {
                IconButton(onClick = { pickFile.launch(arrayOf("*/*")) }, enabled = !listening) {
                    Icon(Icons.Filled.AttachFile, contentDescription = stringResource(R.string.attach_file))
                }
            },
            trailingIcon = {
                IconButton(
                    onClick = onMic,
                    modifier = Modifier.semantics { contentDescription = micDescription },
                ) {
                    Icon(if (listening) Icons.Filled.Stop else Icons.Filled.Mic, contentDescription = null)
                }
            },
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(8.dp))
        if ((text.isBlank() && !hasReady && !uploading) || listening) {
            FilledIconButton(
                onClick = onOpenVoice,
                modifier = Modifier
                    .size(56.dp)
                    .semantics { contentDescription = voiceDescription },
                colors = IconButtonDefaults.filledIconButtonColors(),
            ) {
                Icon(Icons.Filled.GraphicEq, contentDescription = null, modifier = Modifier.size(28.dp))
            }
        } else {
            FilledIconButton(
                onClick = {
                    onSend(text)
                    text = ""
                },
                enabled = !uploading,
                modifier = Modifier.size(56.dp),
            ) {
                if (uploading) {
                    CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                } else {
                    Icon(Icons.AutoMirrored.Filled.Send, contentDescription = stringResource(R.string.send))
                }
            }
        }
    }
}


private val AGENT_COLORS = listOf(
    Color(0xFF2C5FA8), Color(0xFF1E7D4F), Color(0xFF8A5300), Color(0xFF6B3FA0),
    Color(0xFFB3261E), Color(0xFF00838F), Color(0xFF5D4037), Color(0xFFC2185B),
)

/** Icono del agente (el del gateway) o, si no tiene o no se puede leer, su inicial sobre un color fijo por id. */
@Composable
internal fun AgentAvatar(id: String, name: String, icon: ByteArray?, size: Dp) {
    val bitmap = remember(icon) { icon?.let { BitmapFactory.decodeByteArray(it, 0, it.size)?.asImageBitmap() } }
    val shape = RoundedCornerShape(size * 0.3f)
    if (bitmap != null) {
        Image(bitmap, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.size(size).clip(shape))
    } else {
        // Mismo color que en /admin › Agentes (hash del id).
        var h = 0L
        for (c in id) h = (h * 31 + c.code) and 0xFFFFFFFFL
        Box(Modifier.size(size).clip(shape).background(AGENT_COLORS[(h % AGENT_COLORS.size).toInt()]), contentAlignment = Alignment.Center) {
            Text(
                name.trim().take(1).uppercase().ifEmpty { "?" },
                color = Color.White, fontWeight = FontWeight.Bold, fontSize = (size.value * 0.45f).sp,
            )
        }
    }
}

/** Nombre del agente; si el servidor ofrece varios, se pulsa para elegir otro (documentacion/39 §2.1). */
@Composable
private fun AgentSelector(state: ChatUiState, open: Boolean, onOpenChange: (Boolean) -> Unit, onSelect: (String) -> Unit) {
    val choosable = state.agents.agents.size > 1
    Box {
        Row(
            Modifier
                .clip(RoundedCornerShape(8.dp))
                .then(if (choosable) Modifier.clickable(onClickLabel = stringResource(R.string.change_agent)) { onOpenChange(true) } else Modifier),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (choosable) {
                state.agents.agents.firstOrNull { it.id == state.agents.active }?.let { active ->
                    AgentAvatar(active.id, active.name, state.agents.icons[active.id], 28.dp)
                    Spacer(Modifier.width(8.dp))
                }
            }
            Text(state.displayName, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, maxLines = 1)
            if (choosable) Icon(Icons.Filled.ArrowDropDown, contentDescription = null)
        }
        DropdownMenu(expanded = open && choosable, onDismissRequest = { onOpenChange(false) }) {
            Text(
                stringResource(R.string.agents_title),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
            state.agents.agents.forEach { agent ->
                DropdownMenuItem(
                    text = {
                        Column {
                            Text(agent.name, fontWeight = if (agent.id == state.agents.active) FontWeight.Bold else FontWeight.Normal)
                            if (agent.description.isNotBlank()) {
                                Text(agent.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    },
                    leadingIcon = { AgentAvatar(agent.id, agent.name, state.agents.icons[agent.id], 36.dp) },
                    trailingIcon = if (agent.id == state.agents.active) {
                        { Icon(Icons.Filled.Check, contentDescription = null) }
                    } else null,
                    onClick = {
                        onOpenChange(false)
                        onSelect(agent.id)
                    },
                )
            }
            HorizontalDivider()
            Text(
                stringResource(R.string.agents_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp).widthIn(max = 280.dp),
            )
        }
    }
}

/** Ficheros elegidos para el próximo mensaje, con su subida en curso. */
@Composable
private fun AttachmentChips(attachments: List<PendingAttachment>, onRemove: (String) -> Unit) {
    if (attachments.isEmpty()) return
    val context = LocalContext.current
    Row(
        Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        attachments.forEach { a ->
            val detail = when {
                a.error != null -> a.error
                a.uploading && a.size > 0 -> "${(a.sent * 100 / a.size).coerceIn(0, 100)} %"
                a.uploading -> stringResource(R.string.uploading)
                else -> Formatter.formatShortFileSize(context, a.size)
            }
            InputChip(
                selected = false,
                onClick = { onRemove(a.localId) },
                label = { Text("${a.name} · $detail", maxLines = 1) },
                leadingIcon = {
                    if (a.uploading) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                    else Icon(Icons.Filled.InsertDriveFile, contentDescription = null, modifier = Modifier.size(16.dp))
                },
                trailingIcon = { Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.remove_attachment), modifier = Modifier.size(16.dp)) },
            )
        }
    }
}

/** Fichero de la conversación: el que adjuntó el usuario o el que ofrece el agente, con «Descargar» y «Abrir». */
@Composable
private fun FileCard(item: ChatItem.File, onDownload: (ChatItem.File) -> Unit) {
    val context = LocalContext.current
    Box(Modifier.fillMaxWidth(), contentAlignment = if (item.outgoing) Alignment.CenterEnd else Alignment.CenterStart) {
        Surface(
            color = if (item.outgoing) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
            shape = RoundedCornerShape(16.dp),
            border = if (item.outgoing) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier.widthIn(max = 320.dp),
        ) {
            Column(Modifier.padding(12.dp)) {
                item.title?.let { Text(linkified(it, MaterialTheme.colorScheme.primary), style = MaterialTheme.typography.bodyMedium) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.InsertDriveFile, contentDescription = null, modifier = Modifier.size(28.dp))
                    Spacer(Modifier.width(8.dp))
                    Column(Modifier.weight(1f, fill = false)) {
                        Text(item.name, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, maxLines = 2)
                        val size = if (item.size > 0) Formatter.formatShortFileSize(context, item.size) else ""
                        Text(size, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Spacer(Modifier.width(8.dp))
                    when (val st = item.state) {
                        ChatItem.File.State.Downloading -> CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                        is ChatItem.File.State.Saved -> AssistChip(
                            onClick = { openFile(context, st.uri, item.mime) },
                            label = { Text(stringResource(R.string.open_file)) },
                            leadingIcon = { Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        )
                        else -> if (item.fileId != null) AssistChip(
                            onClick = { onDownload(item) },
                            label = { Text(stringResource(R.string.download_file)) },
                            leadingIcon = { Icon(Icons.Filled.Download, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        )
                    }
                }
                (item.state as? ChatItem.File.State.Failed)?.let {
                    Text(it.message, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
}

private fun openFile(context: android.content.Context, uri: String, mime: String) {
    val intent = Intent(Intent.ACTION_VIEW)
        .setDataAndType(Uri.parse(uri), mime.ifBlank { "*/*" })
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    try {
        context.startActivity(Intent.createChooser(intent, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (e: android.content.ActivityNotFoundException) {
        android.widget.Toast.makeText(context, context.getString(R.string.no_app_to_open), android.widget.Toast.LENGTH_SHORT).show()
    }
}
