package es.agentesia.cliente

import androidx.compose.ui.res.stringResource
import android.app.Activity
import android.content.Context
import android.content.Intent
import es.agentesia.core.common.AppLanguage
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Image
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import es.agentesia.cliente.ui.AgentTheme
import es.agentesia.feature.chat.ChatScreen
import es.agentesia.feature.chat.ChatViewModel
import es.agentesia.feature.chat.ModelSettingsCard
import es.agentesia.feature.chat.PendingInteractionsPanel
import es.agentesia.feature.chat.VoiceChatPill
import es.agentesia.feature.chat.VoiceScreen
import es.agentesia.feature.settings.SettingsScreen
import es.agentesia.feature.settings.SettingsViewModel
import es.agentesia.feature.settings.SetupScreen

class MainActivity : ComponentActivity() {
    /** Pantalla pedida desde fuera (burbuja o notificación de la charla de voz). */
    private var requested by mutableStateOf<Destination?>(null)

    /** Petición de una notificación: abrir la bandeja o hablar de un aviso (`OPEN_*`, id del aviso). */
    private var inboxRequest by mutableStateOf<Pair<String, String?>?>(null)

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLanguage.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val container = (application as AgentApp).container
        if (savedInstanceState == null) {
            // Abrir la app (no girar la pantalla ni volver de otra) lleva a una conversación nueva.
            if (intent?.getStringExtra(EXTRA_OPEN) == null) container.coordinator.startFresh()
            handleOpen(intent)
        }
        setContent {
            AgentTheme {
                AppNavigation(container, requested, inboxRequest, onInboxRequestHandled = { inboxRequest = null }) { requested = null }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleOpen(intent)
    }

    private fun handleOpen(intent: Intent?) {
        when (val open = intent?.getStringExtra(EXTRA_OPEN)) {
            OPEN_VOICE -> requested = Destination.VOICE
            OPEN_INBOX, OPEN_DISCUSS -> {
                requested = Destination.CHAT
                inboxRequest = open to intent.getStringExtra(EXTRA_INBOX_ID)
            }
        }
    }

    companion object {
        const val EXTRA_OPEN = "abrir"
        const val EXTRA_INBOX_ID = "aviso"
        const val OPEN_VOICE = "voz"
        const val OPEN_INBOX = "avisos"
        const val OPEN_DISCUSS = "hablar"
    }
}

/** Destinos de la barra inferior. El chat y la voz son lo principal; los ajustes se abren pocas veces. */
private enum class Destination(val label: Int, val icon: ImageVector) {
    CHAT(R.string.nav_chat, Icons.AutoMirrored.Filled.Chat),
    VOICE(R.string.nav_voice, Icons.Filled.Mic),
    SETTINGS(R.string.nav_settings, Icons.Filled.Settings),
}

@Composable
private fun AppNavigation(
    c: AppContainer,
    requested: Destination?,
    inboxRequest: Pair<String, String?>?,
    onInboxRequestHandled: () -> Unit,
    onRequestHandled: () -> Unit,
) {
    val settingsViewModel: SettingsViewModel = viewModel(
        factory = viewModelFactory {
            initializer {
                SettingsViewModel(c.settings, c.secrets, c.registry.all, c.audit, c.coordinator, c.appCatalog)
            }
        },
    )
    // La primera configuración se muestra solo si al arrancar no hay credencial: ni token fijo ni móvil emparejado.
    var needsSetup by rememberSaveable { mutableStateOf(c.secrets.deviceToken.value == null && c.secrets.pairedDevice.value == null) }
    var destination by rememberSaveable { mutableStateOf(Destination.CHAT) }

    if (needsSetup) {
        SetupScreen(settingsViewModel, onDone = { needsSetup = false }, logo = { LogoMark(88) })
        return
    }

    val chatViewModel: ChatViewModel = viewModel(
        factory = viewModelFactory {
            initializer { ChatViewModel(c.coordinator, c.conversation, c.broker, c.voice, c.voiceChat, c.history, c.inbox, c.settings, c.strings) }
        },
    )
    LaunchedEffect(requested) {
        if (requested != null) {
            destination = requested
            onRequestHandled()
        }
    }
    LaunchedEffect(inboxRequest) {
        val (what, id) = inboxRequest ?: return@LaunchedEffect
        if (what == MainActivity.OPEN_DISCUSS && id != null) chatViewModel.discussNotification(id) else chatViewModel.openInbox()
        onInboxRequestHandled()
    }
    val voiceScreen = destination == Destination.VOICE
    val keyboardOpen = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    BackHandler(enabled = destination != Destination.CHAT) { destination = Destination.CHAT }
    StatusBarIcons(lightIcons = !voiceScreen && !isSystemInDarkTheme())

    Scaffold(
        contentWindowInsets = WindowInsets(0),
        bottomBar = {
            if (!keyboardOpen) BottomBar(destination, voiceScreen) { destination = it }
        },
    ) { padding ->
        Box(Modifier.padding(padding).consumeWindowInsets(padding)) {
            when (destination) {
                Destination.CHAT -> ChatScreen(
                    viewModel = chatViewModel,
                    onOpenSettings = { destination = Destination.SETTINGS },
                    onOpenVoice = { destination = Destination.VOICE },
                    logo = { LogoMark(72) },
                )
                Destination.VOICE -> VoiceScreen(chatViewModel, onClose = { destination = Destination.CHAT })
                Destination.SETTINGS -> SettingsScreen(
                    settingsViewModel,
                    modelSection = { ModelSettingsCard(chatViewModel) },
                    pushSection = { PushSettingsCard(c.push) },
                )
            }
            // El chat y la voz ya muestran las peticiones del agente; en ajustes van encima, abajo.
            if (destination == Destination.SETTINGS) {
                PendingInteractionsPanel(chatViewModel, Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp))
            }
            if (!voiceScreen) {
                VoiceChatPill(
                    chatViewModel,
                    onOpen = { destination = Destination.VOICE },
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .statusBarsPadding()
                        .padding(top = 64.dp),
                )
            }
        }
    }
}

@Composable
private fun BottomBar(selected: Destination, dark: Boolean, onSelect: (Destination) -> Unit) {
    val bar = if (dark) Color(0xFF13233A) else Color.Unspecified
    NavigationBar(containerColor = if (dark) bar else MaterialTheme.colorScheme.surfaceContainer) {
        Destination.entries.forEach { destination ->
            NavigationBarItem(
                selected = destination == selected,
                onClick = { onSelect(destination) },
                icon = { Icon(destination.icon, contentDescription = null) },
                label = { Text(stringResource(destination.label)) },
                colors = if (dark) {
                    NavigationBarItemDefaults.colors(
                        selectedIconColor = Color.White,
                        selectedTextColor = Color.White,
                        indicatorColor = Color(0xFF2C4A73),
                        unselectedIconColor = Color(0xFFA9B7CC),
                        unselectedTextColor = Color(0xFFA9B7CC),
                    )
                } else {
                    NavigationBarItemDefaults.colors()
                },
            )
        }
    }
}

/** Iconos de la barra de estado claros u oscuros según el fondo que haya detrás. */
@Composable
private fun StatusBarIcons(lightIcons: Boolean) {
    val view = LocalView.current
    SideEffect {
        val window = (view.context as? Activity)?.window ?: return@SideEffect
        val controller = WindowCompat.getInsetsController(window, view)
        controller.isAppearanceLightStatusBars = lightIcons
        controller.isAppearanceLightNavigationBars = lightIcons
    }
}

@Composable
private fun LogoMark(size: Int) {
    Image(painterResource(R.drawable.ic_logo_mark), contentDescription = stringResource(R.string.logo_desc), modifier = Modifier.size(size.dp))
}
