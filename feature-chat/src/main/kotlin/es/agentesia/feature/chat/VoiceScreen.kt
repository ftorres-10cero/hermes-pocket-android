package es.agentesia.feature.chat

import androidx.compose.ui.res.stringResource
import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Surface
import androidx.compose.material3.TextButton
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.clickable
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import es.agentesia.core.network.ConnectionState
import es.agentesia.feature.voice.VoiceInputState

/** Paleta fija de la pantalla de voz: siempre oscura, con independencia del tema del sistema. */
private object VoiceColors {
    val Background = Color(0xFF0D1A2D)
    val Ring = Color(0xFF3F6FB5)
    val OrbListening = Color(0xFF8FB8FF)
    val OrbSpeaking = Color(0xFFFFFFFF)
    val OnOrb = Color(0xFF0D1A2D)
    val Label = Color(0xFF8FB8FF)
    val Muted = Color(0xFFB7C4D9)
    val Control = Color(0xFF22334D)
    val End = Color(0xFFE8635B)
    val Chip = Color(0xFF1D3557)
    val ChipText = Color(0xFFCFE0FF)
    val Online = Color(0xFF4FD1A0)
}

/**
 * Charla de voz manos libres. Empieza al entrar (si hay permiso de micrófono) y sigue activa al
 * cambiar de pestaña o de app hasta que se pulsa «Terminar» (o «Parar» en la burbuja, la
 * notificación o la píldora de la app).
 */
@Composable
fun VoiceScreen(viewModel: ChatViewModel, onClose: () -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var denied by rememberSaveable { mutableStateOf(false) }

    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        denied = !granted
        if (granted) viewModel.startVoiceChat() else viewModel.onMicPermissionDenied()
    }
    fun start() {
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        if (granted) {
            denied = false
            viewModel.startVoiceChat()
        } else {
            micPermission.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    LaunchedEffect(Unit) {
        if (!denied && !viewModel.state.value.voiceChat.active) start()
    }
    // Se comprueba al volver de los ajustes del sistema.
    var canOverlay by remember { mutableStateOf(canDrawOverlays(context)) }
    LifecycleResumeEffect(Unit) {
        canOverlay = canDrawOverlays(context)
        onPauseOrDispose { }
    }

    val chat = state.voiceChat
    val listeningPartial = (state.voice as? VoiceInputState.Listening)?.partial.orEmpty()
    val error = (state.voice as? VoiceInputState.Error)?.message

    val label: String
    val caption: String
    val previous: String
    when {
        chat.active && state.pending.isNotEmpty() -> {
            label = stringResource(R.string.voice_waiting_you)
            caption = stringResource(R.string.voice_needs_permission, state.agentName)
            previous = ""
        }
        !chat.active -> {
            label = stringResource(R.string.voice_paused)
            caption = error ?: stringResource(if (denied) R.string.voice_need_mic else R.string.voice_tap_resume)
            previous = ""
        }
        chat.muted -> {
            label = stringResource(R.string.voice_muted)
            caption = stringResource(R.string.voice_muted_caption)
            previous = ""
        }
        chat.phase == VoicePhase.LISTENING -> {
            label = stringResource(R.string.voice_listening)
            caption = listeningPartial
            previous = if (chat.agentText.isNotEmpty()) "${state.agentName}: ${chat.agentText}" else ""
        }
        chat.phase == VoicePhase.THINKING -> {
            label = stringResource(R.string.voice_thinking, state.agentName)
            caption = chat.userText
            previous = ""
        }
        else -> {
            label = stringResource(R.string.voice_speaking_tap, state.agentName)
            caption = chat.agentText
            previous = stringResource(R.string.voice_you_said, chat.userText)
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(VoiceColors.Background)
            .statusBarsPadding(),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = 20.dp, end = 20.dp, top = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(stringResource(R.string.voice_title), color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            ConnectionChip(state.agentName, state.status.state)
        }

        Column(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Text(
                previous,
                color = VoiceColors.Muted,
                fontSize = 15.sp,
                lineHeight = 22.sp,
                textAlign = TextAlign.Center,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.height(66.dp),
            )
            Spacer(Modifier.height(12.dp))
            Orb(
                phase = if (chat.active && !chat.muted) chat.phase else null,
                muted = chat.muted,
                onClick = when {
                    !chat.active -> ::start
                    chat.phase == VoicePhase.SPEAKING && !chat.muted -> viewModel::interruptSpeech
                    else -> null
                },
            )
            Spacer(Modifier.height(24.dp))
            Text(
                label.uppercase(),
                color = VoiceColors.Label,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 0.6.sp,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(10.dp))
            Text(
                caption,
                color = Color.White,
                fontSize = 24.sp,
                lineHeight = 30.sp,
                fontWeight = FontWeight.Medium,
                textAlign = TextAlign.Center,
                maxLines = 5,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.height(150.dp),
            )
        }

        if (state.speech.canResume && chat.phase != VoicePhase.SPEAKING) {
            Button(
                onClick = viewModel::resumeSpeech,
                colors = ButtonDefaults.buttonColors(containerColor = VoiceColors.Chip, contentColor = VoiceColors.ChipText),
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .padding(bottom = 12.dp),
            ) {
                Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(if (chat.active) R.string.voice_resume_reply_say else R.string.voice_resume_reply))
            }
        }

        if (chat.active && !canOverlay) {
            TextButton(
                onClick = { openOverlaySettings(context) },
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .padding(horizontal = 20.dp),
            ) {
                Text(
                    stringResource(R.string.voice_overlay_hint),
                    color = VoiceColors.Muted,
                    fontSize = 13.sp,
                    textAlign = TextAlign.Center,
                )
            }
        }

        PendingInteractionsPanel(viewModel, Modifier.padding(bottom = 8.dp))

        if (!chat.active && denied) {
            Button(
                onClick = ::start,
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .padding(bottom = 16.dp),
            ) { Text(stringResource(R.string.voice_grant_mic)) }
        }

        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = 20.dp, end = 20.dp, bottom = 24.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.Top,
        ) {
            Control(
                icon = if (chat.muted) Icons.Filled.Mic else Icons.Filled.MicOff,
                label = stringResource(if (chat.muted) R.string.voice_unmute else R.string.voice_mute),
                description = stringResource(if (chat.muted) R.string.voice_unmute_desc else R.string.voice_mute_desc),
                onClick = { viewModel.setVoiceMuted(!chat.muted) },
                enabled = chat.active,
            )
            Control(
                icon = Icons.Filled.CallEnd,
                label = stringResource(R.string.voice_end),
                description = stringResource(R.string.voice_end_desc),
                onClick = {
                    viewModel.stopVoiceChat()
                    onClose()
                },
                size = 76,
                background = VoiceColors.End,
            )
            Control(
                icon = Icons.Filled.Keyboard,
                label = stringResource(R.string.voice_write),
                description = stringResource(R.string.voice_write_desc),
                onClick = {
                    viewModel.stopVoiceChat()
                    onClose()
                },
            )
        }
    }
}

@Composable
private fun ConnectionChip(agentName: String, state: ConnectionState) {
    val (dot, text) = when (state) {
        ConnectionState.AUTHENTICATED -> VoiceColors.Online to stringResource(R.string.voice_chip_connected, agentName)
        ConnectionState.CONNECTED, ConnectionState.CONNECTING -> Color(0xFFF9C74F) to stringResource(R.string.status_connecting)
        ConnectionState.DISCONNECTED -> VoiceColors.End to stringResource(R.string.status_offline)
    }
    Row(
        Modifier
            .background(VoiceColors.Chip, RoundedCornerShape(16.dp))
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(8.dp)
                .background(dot, CircleShape),
        )
        Spacer(Modifier.width(8.dp))
        Text(text, color = VoiceColors.ChipText, fontSize = 13.sp, fontWeight = FontWeight.Medium)
    }
}

/** Orbe central: pulsa al escuchar, "respira" al hablar el agente y muestra progreso al pensar. */
@Composable
private fun Orb(phase: VoicePhase?, muted: Boolean, onClick: (() -> Unit)?) {
    val transition = rememberInfiniteTransition(label = "orbe")
    val pulse by transition.animateFloat(
        initialValue = 1f,
        targetValue = 1.08f,
        animationSpec = infiniteRepeatable(
            animation = tween(if (phase == VoicePhase.SPEAKING) 600 else 1400, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "pulso",
    )
    val animated = if (phase == VoicePhase.LISTENING || phase == VoicePhase.SPEAKING) pulse else 1f
    val core = if (phase == VoicePhase.SPEAKING) VoiceColors.OrbSpeaking else VoiceColors.OrbListening
    val ringAlpha = if (phase == null) 0.08f else 1f
    val interruptDesc = stringResource(R.string.voice_interrupt_desc)
    val resumeDesc = stringResource(R.string.voice_resume_chat_desc)
    val modifier = Modifier
        .size(260.dp)
        .let {
            when {
                onClick == null -> it
                phase == VoicePhase.SPEAKING -> it.semantics { contentDescription = interruptDesc }
                else -> it.semantics { contentDescription = resumeDesc }
            }
        }
    Box(modifier, contentAlignment = Alignment.Center) {
        Box(
            Modifier
                .size(260.dp)
                .scale(animated)
                .background(VoiceColors.Ring.copy(alpha = 0.14f * ringAlpha), CircleShape),
        )
        Box(
            Modifier
                .size(200.dp)
                .scale(1f + (animated - 1f) * 0.6f)
                .background(VoiceColors.Ring.copy(alpha = 0.24f * ringAlpha), CircleShape),
        )
        val coreModifier = Modifier
            .size(146.dp)
            .background(if (phase == null) VoiceColors.Control else core, CircleShape)
        if (onClick != null && phase == VoicePhase.SPEAKING) {
            IconButton(onClick = onClick, modifier = coreModifier) { OrbIcon(Icons.Filled.GraphicEq, VoiceColors.OnOrb) }
        } else if (onClick != null) {
            IconButton(onClick = onClick, modifier = coreModifier) { OrbIcon(Icons.Filled.Mic, VoiceColors.Muted) }
        } else {
            Box(coreModifier, contentAlignment = Alignment.Center) {
                when {
                    muted -> OrbIcon(Icons.Filled.MicOff, VoiceColors.Muted)
                    phase == VoicePhase.THINKING ->
                        CircularProgressIndicator(Modifier.size(48.dp), color = VoiceColors.OnOrb, strokeWidth = 4.dp)
                    phase == VoicePhase.SPEAKING -> OrbIcon(Icons.Filled.GraphicEq, VoiceColors.OnOrb)
                    else -> OrbIcon(Icons.Filled.Mic, VoiceColors.OnOrb)
                }
            }
        }
    }
}

@Composable
private fun OrbIcon(icon: ImageVector, tint: Color) {
    Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(56.dp))
}

@Composable
private fun Control(
    icon: ImageVector,
    label: String,
    description: String,
    onClick: () -> Unit,
    size: Int = 64,
    background: Color = VoiceColors.Control,
    enabled: Boolean = true,
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        IconButton(
            onClick = onClick,
            enabled = enabled,
            modifier = Modifier
                .size(size.dp)
                .background(if (enabled) background else VoiceColors.Control.copy(alpha = 0.5f), CircleShape)
                .semantics { contentDescription = description },
        ) {
            Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(28.dp))
        }
        Spacer(Modifier.height(8.dp))
        Text(label, color = VoiceColors.Muted, fontSize = 13.sp)
    }
}

/**
 * Aviso flotante dentro de la app mientras la charla de voz sigue activa en otra pestaña:
 * tocarlo vuelve a la pantalla de voz y «Parar» la termina.
 */
@Composable
fun VoiceChatPill(viewModel: ChatViewModel, onOpen: () -> Unit, modifier: Modifier = Modifier) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val chat = state.voiceChat
    if (!chat.active) return
    val text = when {
        chat.muted -> stringResource(R.string.voice_muted)
        chat.phase == VoicePhase.LISTENING -> stringResource(R.string.voice_listening)
        chat.phase == VoicePhase.THINKING -> stringResource(R.string.voice_thinking, state.agentName)
        else -> stringResource(R.string.voice_speaking, state.agentName)
    }
    val transition = rememberInfiniteTransition(label = "pildora")
    val pulse by transition.animateFloat(
        initialValue = 0.85f,
        targetValue = 1.15f,
        animationSpec = infiniteRepeatable(tween(900, easing = LinearEasing), RepeatMode.Reverse),
        label = "pulso",
    )
    Surface(
        color = VoiceColors.Background,
        contentColor = Color.White,
        shape = RoundedCornerShape(28.dp),
        shadowElevation = 6.dp,
        modifier = modifier,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier
                    .clickable(onClickLabel = stringResource(R.string.voice_back_to_chat), onClick = onOpen)
                    .padding(start = 14.dp, top = 10.dp, bottom = 10.dp, end = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier
                        .size(28.dp)
                        .scale(if (chat.muted) 1f else pulse)
                        .background(if (chat.muted) VoiceColors.Control else VoiceColors.OrbListening, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        if (chat.muted) Icons.Filled.MicOff else Icons.Filled.Mic,
                        contentDescription = null,
                        tint = if (chat.muted) VoiceColors.Muted else VoiceColors.OnOrb,
                        modifier = Modifier.size(16.dp),
                    )
                }
                Spacer(Modifier.width(10.dp))
                Text(text, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            val stopDesc = stringResource(R.string.voice_stop_chat_desc)
            IconButton(
                onClick = viewModel::stopVoiceChat,
                modifier = Modifier.semantics { contentDescription = stopDesc },
            ) {
                Box(Modifier.size(30.dp).background(VoiceColors.End, CircleShape), contentAlignment = Alignment.Center) {
                    Icon(Icons.Filled.Stop, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                }
            }
        }
    }
}

private fun canDrawOverlays(context: Context) = Settings.canDrawOverlays(context)

private fun openOverlaySettings(context: Context) {
    val intent = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + context.packageName))
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { context.startActivity(intent) }
}
