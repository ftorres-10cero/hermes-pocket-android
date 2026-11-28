package es.agentesia.cliente

import es.agentesia.core.common.Strings
import android.content.Context
import es.agentesia.core.common.AppSettings
import es.agentesia.core.common.LocationPrecision
import es.agentesia.core.common.SettingsRepository
import es.agentesia.core.network.AgentConnection
import es.agentesia.core.network.DeviceAuthApi
import es.agentesia.core.security.DeviceKey
import es.agentesia.core.network.SessionApi
import es.agentesia.core.security.AndroidPermissionGate
import es.agentesia.core.security.SecretStore
import es.agentesia.core.tools.AuditLog
import es.agentesia.core.tools.InteractionBroker
import es.agentesia.core.tools.ToolExecutor
import es.agentesia.core.tools.ToolRegistry
import es.agentesia.feature.chat.AgentApprovals
import es.agentesia.feature.chat.ConversationHistory
import es.agentesia.feature.chat.ConversationRepository
import es.agentesia.feature.chat.NotificationInbox
import es.agentesia.feature.chat.VoiceChatController
import es.agentesia.feature.voice.ReplyChime
import es.agentesia.feature.voice.VoiceInputState
import es.agentesia.feature.voice.VoiceManager
import es.agentesia.tool.apps.AppOpenTool
import es.agentesia.tool.apps.MapsOpenTool
import es.agentesia.tool.apps.PackageAppCatalog
import es.agentesia.tool.apps.SpotifyPlayTool
import es.agentesia.tool.apps.SpotifySearchTool
import es.agentesia.tool.audio.AudioRecordTool
import es.agentesia.tool.audio.RecordingHub
import es.agentesia.tool.accessibility.ControlNotifier
import es.agentesia.tool.accessibility.ScreenActTool
import es.agentesia.tool.accessibility.ScreenControl
import es.agentesia.tool.accessibility.ScreenReadTool
import es.agentesia.tool.camera.CameraCaptureTool
import es.agentesia.tool.device.BatteryTool
import es.agentesia.tool.device.NetworkTool
import es.agentesia.tool.location.LocationTool
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.TimeUnit

/** Grafo de dependencias de la app (inyección manual). */
class AppContainer(context: Context) {
    /** La app está en primer plano; lo actualiza [AgentApp]. */
    val foreground = MutableStateFlow(false)
    private val isForeground = { foreground.value }

    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    val settings = SettingsRepository(context)
    val secrets = SecretStore(context)
    val audit = AuditLog()
    val broker = InteractionBroker()
    // Voz y grabadora no comparten el micrófono: cada una comprueba si la otra lo está usando.
    val voice = VoiceManager(context) { RecordingHub.shared.isRecording }

    internal val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .build()

    private val webSocketHttp = http.newBuilder()
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .pingInterval(20, TimeUnit.SECONDS)
        .build()

    val appCatalog = PackageAppCatalog(context)

    val connection = AgentConnection(webSocketHttp, scope)
    val sessionApi = SessionApi(http)

    val credentials = CredentialProvider(secrets, DeviceKey(), DeviceAuthApi(http))

    @Volatile
    private var agentName = AppSettings.DEFAULT_AGENT_NAME

    private val screenControl = ScreenControl(
        context,
        controlEnabled = { settings.current().controlOtherAppsEnabled },
        agentName = { activeAgentName() },
    )

    val registry = ToolRegistry(
        listOf(
            LocationTool(context) { settings.current().locationPrecision == LocationPrecision.PRECISE },
            BatteryTool(context),
            NetworkTool(context),
            AppOpenTool(context, isForeground),
            MapsOpenTool(context, isForeground),
            SpotifyPlayTool(context, isForeground),
            SpotifySearchTool(context, isForeground),
            CameraCaptureTool(context, isForeground),
            AudioRecordTool(context, isForeground, isVoiceListening = { voice.input.value is VoiceInputState.Listening }),
            ScreenReadTool(screenControl),
            ScreenActTool(screenControl),
        ),
    )

    val executor = ToolExecutor(
        registry, settings, AndroidPermissionGate(context), broker, audit, appPolicies = settings, policyEditor = settings,
    )

    val conversation = ConversationRepository(scope, connection.incoming, connection.status)

    // Al abrir la app se empieza siempre una conversación nueva (MainActivity → startFresh); la anterior se
    // continúa desde el historial.
    val history = ConversationHistory(File(context.filesDir, "conversaciones"), scope, conversation)

    val files = FileTransfer(context.applicationContext)

    val strings = Strings(context)

    val approvals = AgentApprovals(scope, connection.incoming)

    private val iconCache = AgentIconCache(java.io.File(context.cacheDir, "agent-icons"))

    val coordinator = AgentCoordinator(
        scope, settings, credentials, sessionApi, connection, executor, conversation, strings, approvals, files,
        iconCache = iconCache,
    )

    val voiceChat = VoiceChatController(scope, coordinator, conversation, voice)

    private val replyChime = ReplyChime(context)

    val approvalNotifier = ApprovalNotifier(context.applicationContext, scope, approvals.pending, foreground) { activeAgentName() }

    val interactionNotifier = InteractionNotifier(context.applicationContext, scope, broker, foreground) { activeAgentName() }

    val inbox = NotificationInbox(File(context.filesDir, "avisos.json"), scope)

    val push = PushManager(context.applicationContext, scope, settings, secrets, credentials, sessionApi, strings)

    val replyNotifier = ReplyNotifier(
        context.applicationContext, scope, conversation.finalReplies, foreground,
        voiceChatActive = { voiceChat.state.value.active },
        inbox = inbox,
        agentIcon = { id -> coordinator.agentIcons.value[id] ?: iconCache.latest(id) },
    ) { activeAgentName() }

    /** Nombre del agente activo (el del servidor si hay varios); si no, el de ajustes. */
    private fun activeAgentName(): String {
        val agents = coordinator.agents.value
        return agents.takeIf { it.size > 1 }?.firstOrNull { it.id == coordinator.activeAgent.value }?.name ?: agentName
    }

    init {
        scope.launch { settings.settings.collect { agentName = it.agentName } }
        // Al emparejar (o cambiar de credencial) el gateway ve otro dispositivo: se vuelven a registrar los avisos.
        scope.launch {
            credentials.changes.map { it.first }.distinctUntilChanged().drop(1).collect { device ->
                if (device != null && push.wanted) push.enable()
            }
        }
        // «Parar» en la notificación de control apaga el interruptor maestro.
        ControlNotifier.onStop = { scope.launch { settings.setControlOtherApps(false) } }
        scope.launch {
            conversation.finalReplies.collect { if (settings.current().replyChime) replyChime.play() }
        }
        // Mientras dure la charla de voz, un servicio en primer plano conserva el micrófono fuera de la app.
        scope.launch {
            voiceChat.state.map { it.active }.distinctUntilChanged().collect { active ->
                if (active) VoiceChatService.start(context) else VoiceChatService.stop(context)
            }
        }
    }
}
