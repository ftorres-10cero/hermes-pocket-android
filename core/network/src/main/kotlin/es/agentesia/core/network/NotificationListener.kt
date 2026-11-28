package es.agentesia.core.network

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener

/** Aviso del Gateway (documentacion/39 §9). [kind]: `reply`, `notify`, `security`… */
data class GatewayNotification(
    val id: Long,
    val kind: String,
    val text: String,
    val title: String? = null,
    val sessionId: String? = null,
    /** Petición de permiso (`kind == "approval"`, documentacion/39 §10): id y opciones para los botones. */
    val approvalId: String? = null,
    val choices: List<String> = emptyList(),
    /** Agente que lo genera (profile de Hermes) y su nombre visible; `null` en avisos del propio Gateway. */
    val agent: String? = null,
    val agentName: String? = null,
)

/**
 * Escucha el canal de avisos del propio Gateway (`/api/v1/notifications/stream`, WebSocket) con la
 * credencial del móvil. [since] = id del último aviso recibido: al conectar llegan los pendientes (el
 * Gateway los guarda 24 h) y después los nuevos. El Gateway manda un `ping` cada 25 s.
 */
class NotificationListener(private val client: OkHttpClient) {

    interface Callbacks {
        fun onOpen()

        /** Llegó algo (aviso o `ping`): la conexión sigue viva. */
        fun onAlive()
        fun onNotification(notification: GatewayNotification)

        /**
         * Conexión cerrada o fallida. [authRejected]: el Gateway rechazó la credencial (401/403 al conectar
         * o cierre 4401/4403); hay que renovarla antes de reintentar.
         */
        fun onClosed(authRejected: Boolean, httpCode: Int?)
    }

    @Volatile
    private var socket: WebSocket? = null

    /** Si el socket actual ya abrió: uno que aún está conectando no se puede cerrar «limpio» (OkHttp espera a que
     * abra), así que se cancela, para no quedar con dos escuchas abiertas a la vez. */
    @Volatile
    private var opened = false

    fun connect(baseUrl: String, bearer: String, since: Long, callbacks: Callbacks) {
        close()
        val base = baseUrl.trim().trimEnd('/').replaceFirst("https://", "wss://").replaceFirst("http://", "ws://")
        val request = Request.Builder()
            .url("$base/api/v1/notifications/stream?since=$since")
            .header("Authorization", "Bearer $bearer")
            .build()
        // Solo cuenta lo que llega del socket actual: el cierre de uno viejo no debe tomarse como caída del nuevo.
        opened = false
        socket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                if (webSocket === socket) {
                    opened = true
                    callbacks.onOpen()
                }
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                if (webSocket !== socket) return
                callbacks.onAlive()
                parse(text)?.let(callbacks::onNotification)
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(1000, null)
                if (webSocket === socket) callbacks.onClosed(code == 4401 || code == 4403, null)
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (webSocket === socket) callbacks.onClosed(response?.code == 401 || response?.code == 403, response?.code)
            }
        })
    }

    fun close() {
        val old = socket ?: return
        val wasOpen = opened
        socket = null
        opened = false
        if (wasOpen) old.close(1000, null) else old.cancel()
    }

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        /** Aviso de un mensaje del canal; `null` para `ping` u otros. */
        fun parse(text: String): GatewayNotification? {
            val obj: JsonObject = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull() ?: return null
            if (obj["type"]?.jsonPrimitive?.contentOrNull != "notification") return null
            val id = obj["id"]?.jsonPrimitive?.longOrNull ?: return null
            val body = obj["text"]?.jsonPrimitive?.contentOrNull?.ifBlank { null } ?: return null
            return GatewayNotification(
                id = id,
                kind = obj["kind"]?.jsonPrimitive?.contentOrNull ?: "notify",
                text = body,
                title = obj["title"]?.jsonPrimitive?.contentOrNull,
                sessionId = obj["session_id"]?.jsonPrimitive?.contentOrNull,
                approvalId = obj["approval_id"]?.jsonPrimitive?.contentOrNull,
                choices = (obj["choices"] as? kotlinx.serialization.json.JsonArray)
                    ?.mapNotNull { it.jsonPrimitive.contentOrNull }.orEmpty(),
                agent = obj["agent"]?.jsonPrimitive?.contentOrNull,
                agentName = obj["agent_name"]?.jsonPrimitive?.contentOrNull,
            )
        }
    }
}
