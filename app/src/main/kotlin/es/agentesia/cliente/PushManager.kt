package es.agentesia.cliente

import android.content.Context
import es.agentesia.core.common.SettingsRepository
import es.agentesia.core.common.Strings
import es.agentesia.core.network.ApiException
import es.agentesia.core.network.ServerConfig
import es.agentesia.core.network.SessionApi
import es.agentesia.core.network.GatewayNotification
import es.agentesia.core.security.SecretStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.IOException

/** Estado de los avisos con la app cerrada, para Ajustes. */
sealed interface PushState {
    data object Off : PushState
    data object Connecting : PushState
    data object On : PushState
    data class Failed(val message: String) : PushState
}

/**
 * Avisos con la app cerrada (documentacion/39 §9), entregados por el propio Gateway: la app escucha su
 * canal de avisos (`/api/v1/notifications/stream`) con [PushListenerService] (servicio en primer plano)
 * y la misma credencial que el chat. Sin apps ni servidores intermedios (antes, un ntfy propio).
 */
class PushManager(
    private val context: Context,
    private val scope: CoroutineScope,
    private val settings: SettingsRepository,
    private val secrets: SecretStore,
    private val credentials: CredentialProvider,
    private val sessionApi: SessionApi,
    private val strings: Strings,
) {
    private val prefs = context.getSharedPreferences("push", Context.MODE_PRIVATE)
    private val _state = MutableStateFlow<PushState>(if (wanted) PushState.Connecting else PushState.Off)
    val state: StateFlow<PushState> = _state.asStateFlow()

    /** El usuario activó los avisos (se recuerda entre arranques y reinicios del móvil). */
    val wanted: Boolean get() = prefs.getBoolean(KEY_WANTED, false)

    /** Id del último aviso recibido: al reconectar, el Gateway entrega los posteriores (los guarda 24 h). */
    var lastId: Long
        get() = prefs.getLong(KEY_LAST_SEEN, 0L)
        set(value) = prefs.edit().putLong(KEY_LAST_SEEN, value).apply()

    /** Servidor y credencial para escuchar, o `null` si los avisos no están activados o falta configuración. */
    suspend fun listenConfig(): ServerConfig? = if (wanted) serverConfig() else null

    /** Al arrancar la app (también tras reiniciar el móvil): vuelve a escuchar si estaban activados. */
    fun onAppStart() {
        if (!wanted) return
        // Los avisos se activaron con el canal antiguo (ntfy): se registran de nuevo en el Gateway.
        if (prefs.getString(KEY_CHANNEL, null) != CHANNEL_GATEWAY) enable() else PushListenerService.start(context)
    }

    fun enable() {
        _state.value = PushState.Connecting
        scope.launch {
            val config = serverConfig() ?: run {
                _state.value = PushState.Failed(strings.get(R.string.push_failed_server))
                return@launch
            }
            try {
                sessionApi.registerPush(config)
                prefs.edit().putBoolean(KEY_WANTED, true).putString(KEY_CHANNEL, CHANNEL_GATEWAY)
                    .remove("server").remove("topic").remove("last_id").apply()
                // Restos del canal antiguo por ntfy (token y claves WebPush).
                listOf("ntfy_token", "push_private", "push_public", "push_auth").forEach { secrets.setSecret(it, null) }
                PushListenerService.start(context)
            } catch (e: ApiException) {
                _state.value = PushState.Failed(e.message ?: e.code)
            } catch (e: IOException) {
                _state.value = PushState.Failed(strings.get(R.string.push_failed_server))
            }
        }
    }

    fun disable() {
        prefs.edit().putBoolean(KEY_WANTED, false).apply()
        _state.value = PushState.Off
        PushListenerService.stop(context)
        scope.launch { runCatching { serverConfig()?.let { sessionApi.unregisterPush(it) } } }
    }

    fun onListening(connected: Boolean) {
        if (wanted) _state.value = if (connected) PushState.On else PushState.Connecting
    }

    fun onAuthError() {
        _state.value = PushState.Failed(strings.get(R.string.push_failed_auth))
    }

    /** Aviso recibido del Gateway: se muestra (y queda en la bandeja). */
    fun handle(notification: GatewayNotification, notifier: ReplyNotifier, foreground: Boolean,
               approvals: ApprovalNotifier? = null) {
        when (notification.kind) {
            // Petición de permiso con la app cerrada: notificación con botones (con la app delante ya está en el chat).
            "approval" -> if (!foreground && approvals != null && notification.approvalId != null) {
                approvals.showFromPush(notification)
            }
            // Con la app delante, la respuesta ya está en el chat.
            "reply" -> if (!foreground) notifier.showReply(notification.text, notification.agentName, notification.agent)
            else -> notifier.showAlert(notification.title, notification.text, notification.agent)
        }
    }

    private suspend fun serverConfig(): ServerConfig? {
        val url = settings.current().serverUrl
        if (url.isBlank()) return null
        return credentials.forUrl(url)?.let { ServerConfig(url, it) }
    }

    private companion object {
        const val KEY_WANTED = "wanted"
        const val KEY_CHANNEL = "channel"
        const val KEY_LAST_SEEN = "last_seen_id"
        const val CHANNEL_GATEWAY = "gateway"
    }
}
