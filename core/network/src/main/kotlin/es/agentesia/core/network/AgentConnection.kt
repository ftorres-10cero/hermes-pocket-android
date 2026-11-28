package es.agentesia.core.network

import es.agentesia.core.model.Ack
import es.agentesia.core.model.ApprovalResponse
import es.agentesia.core.model.PROTOCOL_VERSION
import es.agentesia.core.model.ProtocolCodec
import es.agentesia.core.model.ProtocolMessage
import es.agentesia.core.model.SessionCompact
import es.agentesia.core.model.SessionState
import es.agentesia.core.model.ToolResult
import es.agentesia.core.model.UserMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import kotlin.coroutines.coroutineContext

/**
 * Canal WebSocket con el gateway (`GET /api/v1/sessions/{id}/stream`).
 *
 * - Reintenta con [Backoff] mientras no se llame a [disconnect], salvo que el error no se arregle
 *   reintentando: credencial rechazada, sesión desconocida (4404) o protocolo no soportado (4400).
 * - Los `message.user` y `tool.result` quedan en un buzón hasta recibir su `ack`; tras una
 *   reconexión se reenvían con el mismo `id` para que el gateway descarte duplicados.
 */
class AgentConnection(
    private val client: OkHttpClient,
    private val scope: CoroutineScope,
    private val backoff: Backoff = Backoff(),
    private val clock: () -> Long = System::currentTimeMillis,
    private val outboxCapacity: Int = 100,
) {
    private val _status = MutableStateFlow(ConnectionStatus())
    val status: StateFlow<ConnectionStatus> = _status.asStateFlow()

    private val _incoming = MutableSharedFlow<ProtocolMessage>(extraBufferCapacity = 64)

    /** Mensajes del servidor, excepto `ack`. */
    val incoming: SharedFlow<ProtocolMessage> = _incoming.asSharedFlow()

    private val outbox = LinkedHashMap<String, ProtocolMessage>()

    @Volatile
    private var socket: WebSocket? = null
    private var job: Job? = null

    fun connect(config: ServerConfig, sessionId: String) {
        disconnect()
        job = scope.launch { runLoop(config, sessionId) }
    }

    fun disconnect() {
        job?.cancel()
        job = null
        socket?.close(NORMAL_CLOSURE, null)
        socket = null
        _status.value = ConnectionStatus()
    }

    /** Descarta los mensajes pendientes de confirmar, p. ej. al empezar una sesión nueva. */
    fun clearOutbox() = synchronized(outbox) { outbox.clear() }

    /**
     * Envía un mensaje. Los mensajes con seguimiento se entregarán cuando haya conexión;
     * el resto solo se envía si la sesión está autenticada. Devuelve si se envió ya.
     */
    fun send(message: ProtocolMessage): Boolean = synchronized(outbox) {
        trackingId(message)?.let { id ->
            outbox[id] = message
            while (outbox.size > outboxCapacity) outbox.remove(outbox.keys.first())
        }
        val ws = socket
        if (_status.value.state != ConnectionState.AUTHENTICATED || ws == null) return false
        ws.send(ProtocolCodec.encode(message))
    }

    private suspend fun runLoop(config: ServerConfig, sessionId: String) {
        var attempt = 0
        var lastError: ConnectionError? = null
        var renewedAfterAuthError = false
        while (coroutineContext.isActive) {
            _status.value = ConnectionStatus(ConnectionState.CONNECTING, attempt, lastError)
            val end = openAndAwait(config, sessionId)
            if (end.authenticated) {
                attempt = 0
                renewedAfterAuthError = false
            }
            lastError = end.error
            // Móvil emparejado: un rechazo puede ser un token de acceso caducado; se pide otro una vez.
            if (end.error == ConnectionError.AUTH && config.credentials.renewable && !renewedAfterAuthError) {
                renewedAfterAuthError = true
                config.credentials.invalidate()
                continue
            }
            if (end.error in FATAL_ERRORS) {
                _status.value = ConnectionStatus(ConnectionState.DISCONNECTED, attempt, end.error)
                return
            }
            attempt++
            val wait = backoff.delayFor(attempt)
            _status.value = ConnectionStatus(ConnectionState.DISCONNECTED, attempt, lastError, clock() + wait)
            delay(wait)
        }
    }

    private suspend fun openAndAwait(config: ServerConfig, sessionId: String): SessionEnd {
        val bearer = try {
            config.credentials.bearer()
        } catch (e: ApiException) {
            return SessionEnd(false, if (e.isAuthError) ConnectionError.AUTH else ConnectionError.UNREACHABLE)
        } catch (e: java.io.IOException) {
            return SessionEnd(false, ConnectionError.UNREACHABLE)
        } catch (e: IllegalArgumentException) {
            return SessionEnd(false, ConnectionError.NOT_CONFIGURED)
        }
        val request = Request.Builder()
            .url("${config.normalizedBaseUrl}/api/v1/sessions/$sessionId/stream")
            .header("Authorization", "Bearer $bearer")
            .header("X-Protocol-Version", PROTOCOL_VERSION)
            .build()
        val events = Channel<SocketEvent>(Channel.UNLIMITED)
        val ws = try {
            client.newWebSocket(request, Listener(events))
        } catch (e: IllegalArgumentException) {
            return SessionEnd(false, ConnectionError.NOT_CONFIGURED)
        }
        socket = ws
        var authenticated = false
        try {
            for (event in events) {
                when (event) {
                    SocketEvent.Opened -> _status.value = ConnectionStatus(ConnectionState.CONNECTED)
                    is SocketEvent.Text -> {
                        val message = ProtocolCodec.decode(event.text) ?: continue
                        if (message is Ack) {
                            synchronized(outbox) { outbox.remove(message.id) }
                            continue
                        }
                        if (message is SessionState && message.state == SessionState.READY && !authenticated) {
                            authenticated = true
                            // Bajo el mismo lock que send(): ningún mensaje se pierde ni se duplica.
                            synchronized(outbox) {
                                _status.value = ConnectionStatus(ConnectionState.AUTHENTICATED)
                                outbox.values.forEach { ws.send(ProtocolCodec.encode(it)) }
                            }
                        }
                        _incoming.emit(message)
                    }
                    is SocketEvent.Closed -> return SessionEnd(authenticated, errorForClose(event.code))
                    is SocketEvent.Failed -> return SessionEnd(
                        authenticated,
                        if (event.httpCode == 401 || event.httpCode == 403) ConnectionError.AUTH else ConnectionError.UNREACHABLE,
                    )
                }
            }
            return SessionEnd(authenticated, ConnectionError.UNREACHABLE)
        } finally {
            if (socket === ws) socket = null
            ws.cancel()
        }
    }

    private fun errorForClose(code: Int): ConnectionError = when (code) {
        in AUTH_CLOSE_CODES -> ConnectionError.AUTH
        CLOSE_SESSION_NOT_FOUND -> ConnectionError.SESSION_NOT_FOUND
        CLOSE_UNSUPPORTED_PROTOCOL -> ConnectionError.UNSUPPORTED_PROTOCOL
        else -> ConnectionError.UNREACHABLE
    }

    private fun trackingId(message: ProtocolMessage): String? = when (message) {
        is UserMessage -> message.id
        is ToolResult -> message.id
        is SessionCompact -> message.id
        is ApprovalResponse -> message.id
        else -> null
    }

    private class Listener(private val events: Channel<SocketEvent>) : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            events.trySend(SocketEvent.Opened)
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            events.trySend(SocketEvent.Text(text))
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(NORMAL_CLOSURE, null)
            events.trySend(SocketEvent.Closed(code))
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            events.trySend(SocketEvent.Closed(code))
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            events.trySend(SocketEvent.Failed(response?.code))
        }
    }

    private sealed interface SocketEvent {
        data object Opened : SocketEvent
        data class Text(val text: String) : SocketEvent
        data class Closed(val code: Int) : SocketEvent
        data class Failed(val httpCode: Int?) : SocketEvent
    }

    private data class SessionEnd(val authenticated: Boolean, val error: ConnectionError?)

    companion object {
        const val NORMAL_CLOSURE = 1000

        /** Códigos de cierre de aplicación: credencial inválida / dispositivo revocado. */
        val AUTH_CLOSE_CODES = setOf(4401, 4403)

        /** Cierres propios del gateway (doc 39 §3). */
        const val CLOSE_UNSUPPORTED_PROTOCOL = 4400
        const val CLOSE_SESSION_NOT_FOUND = 4404

        private val FATAL_ERRORS = setOf(
            ConnectionError.AUTH,
            ConnectionError.SESSION_NOT_FOUND,
            ConnectionError.UNSUPPORTED_PROTOCOL,
        )
    }
}
