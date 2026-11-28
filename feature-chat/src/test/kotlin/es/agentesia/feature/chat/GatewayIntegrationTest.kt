package es.agentesia.feature.chat

import es.agentesia.core.model.AgentMessage
import es.agentesia.core.model.MessageContent
import es.agentesia.core.model.ProtocolCodec
import es.agentesia.core.model.ProtocolError
import es.agentesia.core.model.ProtocolMessage
import es.agentesia.core.model.RiskLevel
import es.agentesia.core.model.SessionState
import es.agentesia.core.model.ToolCall
import es.agentesia.core.model.ToolDescriptor
import es.agentesia.core.model.ToolsCatalog
import es.agentesia.core.model.UserMessage
import es.agentesia.core.network.AgentConnection
import es.agentesia.core.network.Backoff
import es.agentesia.core.network.ConnectionError
import es.agentesia.core.network.ConnectionState
import es.agentesia.core.network.ConnectionStatus
import es.agentesia.core.network.ServerConfig
import es.agentesia.core.network.SessionApi
import es.agentesia.core.tools.AuditLog
import es.agentesia.core.tools.DeviceTool
import es.agentesia.core.tools.InteractionBroker
import es.agentesia.core.tools.PermissionGate
import es.agentesia.core.tools.ToolExecutor
import es.agentesia.core.tools.ToolOutcome
import es.agentesia.core.tools.ToolPolicy
import es.agentesia.core.tools.ToolPolicyProvider
import es.agentesia.core.tools.ToolRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.io.Closeable
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/**
 * Pruebas del cliente contra el Gateway REAL (repo `hermes-pocket-gateway`) con un Hermes simulado.
 * Se omiten si no están las variables de entorno; se lanzan con `scripts/gateway-e2e/run.sh`, que
 * arranca Gateway y Hermes simulado con credenciales de usar y tirar.
 *
 * Los cortes de red se provocan con un proxy TCP propio ([FlakyProxy]), no cerrando el WebSocket
 * limpiamente, para reproducir una caída real a mitad de respuesta.
 */
class GatewayIntegrationTest {

    private val baseUrl = System.getenv("GATEWAY_URL")
    private val token = System.getenv("GATEWAY_TOKEN")
    private val internalKey = System.getenv("GATEWAY_INTERNAL_KEY")
    private val hermesUrl = System.getenv("FAKE_HERMES_URL")

    private val http = OkHttpClient()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val cleanup = CopyOnWriteArrayList<() -> Unit>()

    @Before
    fun requireGateway() {
        assumeTrue(
            "Sin GATEWAY_URL/GATEWAY_TOKEN/GATEWAY_INTERNAL_KEY/FAKE_HERMES_URL: usa scripts/gateway-e2e/run.sh",
            listOf(baseUrl, token, internalKey, hermesUrl).all { it != null },
        )
    }

    @After
    fun tearDown() {
        cleanup.reversed().forEach { runCatching { it() } }
        scope.cancel()
        // El Gateway elige «el móvil conectado más reciente»: deja que detecte las desconexiones.
        Thread.sleep(200)
    }

    // ---------------------------------------------------------------------------------------------
    // Texto
    // ---------------------------------------------------------------------------------------------

    @Test
    fun `turno de texto - ready, busy, parciales, final e idle`() {
        val client = newClient()
        client.connect()
        client.awaitState(ConnectionState.AUTHENTICATED)

        val id = client.say("hola")
        client.await("respuesta final") { client.agentItems().any { !it.streaming } }

        val reply = client.agentItems().single()
        assertEquals("Hola, soy el agente.", reply.text)
        assertFalse(reply.streaming)
        assertFalse("el mensaje del usuario sigue marcado como pendiente", client.userItem(id).queued)

        // «escribiendo…»: busy=true durante el turno y false al final.
        client.await("idle") { !client.conversation.agentBusy.value }
        assertEquals(listOf(false, true, false), client.busyHistory.toList())

        // Secuencia del protocolo tal como la ve el cliente. `idle` puede llegar después de la respuesta final
        // (el gateway manda antes `session.context`, doc 39 §8).
        client.await("session.state=idle") { client.received.any { it is SessionState && it.state == SessionState.IDLE } }
        val states = client.received.filterIsInstance<SessionState>().map { it.state }
        assertEquals(listOf("ready", "busy", "idle"), states)
        val partials = client.received.filterIsInstance<AgentMessage>()
        assertTrue(partials.dropLast(1).all { it.partial })
        assertFalse(partials.last().partial)
        assertEquals("Hola, soy el agente.", partials.last().content.text)
    }

    @Test
    fun `caida a mitad de respuesta - llegan los mensajes pendientes sin duplicar texto`() {
        FlakyProxy(baseUrl!!).use { proxy ->
            val client = newClient(proxy.url)
            client.connect()
            client.awaitState(ConnectionState.AUTHENTICATED)
            val before = hermesChats()

            client.say("lento uno")
            client.await("primer parcial") { client.received.any { it is AgentMessage && it.partial } }
            proxy.dropAll()

            client.await("respuesta final tras reconectar", timeoutMs = 20_000) { client.agentItems().any { !it.streaming } }
            val reply = client.agentItems().single()
            assertEquals("uno dos tres cuatro cinco seis siete ocho", reply.text)
            assertEquals("el turno se pidió a Hermes más de una vez", 1, hermesChats() - before)
            client.await("idle") { !client.conversation.agentBusy.value }
            assertEquals(ConnectionState.AUTHENTICATED, client.connection.status.value.state)
        }
    }

    @Test
    fun `message user sin ack se reenvia tras reconectar y no produce dos turnos`() {
        FlakyProxy(baseUrl!!).use { proxy ->
            val client = newClient(proxy.url)
            client.connect()
            client.awaitState(ConnectionState.AUTHENTICATED)
            val before = hermesChats()

            // El mensaje llega al Gateway pero nada de lo que este responde (ack incluido) llega al cliente.
            proxy.blockDownstream = true
            client.say("hola sin ack")
            client.await("turno iniciado en Hermes") { hermesChats() - before == 1 }
            proxy.dropAll()
            proxy.blockDownstream = false

            // Tras reconectar reenvía el mismo id: el Gateway lo reconoce (ack) y no lo reprocesa.
            client.await("ack del reenvío (buzón vacío)", timeoutMs = 20_000) { client.outboxSize() == 0 }
            client.await("respuesta final", timeoutMs = 20_000) { client.agentItems().any { !it.streaming } }
            Thread.sleep(1_000)
            assertEquals("segundo turno por el reenvío", 1, hermesChats() - before)
            assertEquals(1, client.agentItems().size)
            assertEquals("Hola, soy el agente.", client.agentItems().single().text)
        }
    }

    @Test
    fun `error del agente - error con ref_id, idle y la conexion sigue viva`() {
        val client = newClient()
        client.connect()
        client.awaitState(ConnectionState.AUTHENTICATED)

        val id = client.say("error simulado")
        client.await("error") { client.received.any { it is ProtocolError } }

        val error = client.received.filterIsInstance<ProtocolError>().single()
        assertEquals(id, error.refId)
        assertEquals("agent_unavailable", error.code)
        assertNotNull(error.diagnosticId)
        assertTrue(client.conversation.items.value.any { it is ChatItem.Notice })
        client.await("idle") { !client.conversation.agentBusy.value }
        assertEquals(ConnectionState.AUTHENTICATED, client.connection.status.value.state)

        // Tras el error se puede seguir hablando.
        client.say("hola")
        client.await("respuesta") { client.agentItems().any { !it.streaming } }
    }

    // ---------------------------------------------------------------------------------------------
    // Cierres del WebSocket y tramas raras
    // ---------------------------------------------------------------------------------------------

    @Test
    fun `credencial invalida - cierre 4401 y no reintenta`() {
        val client = newClient(token = "token-que-no-existe")
        client.connect()
        client.await("error de autenticación") { client.connection.status.value.error == ConnectionError.AUTH }
        Thread.sleep(1_000)

        val status = client.connection.status.value
        assertEquals(ConnectionState.DISCONNECTED, status.state)
        assertEquals(ConnectionError.AUTH, status.error)
        assertEquals("reintentó tras un 4401", 1, client.statusHistory.count { it.state == ConnectionState.CONNECTING })
    }

    /** Doc 39 §3: 4404 = sesión desconocida o de otro dispositivo; el cliente no reintenta (recrea la sesión). */
    @Test
    fun `sesion desconocida 4404 - error propio y no reintenta`() {
        val client = newClient(sessionId = "api_0_no_existe")
        client.connect()
        client.await("error de sesión") { client.connection.status.value.error == ConnectionError.SESSION_NOT_FOUND }
        Thread.sleep(1_000)

        assertEquals(ConnectionState.DISCONNECTED, client.connection.status.value.state)
        assertEquals(1, client.statusHistory.count { it.state == ConnectionState.CONNECTING })
        assertTrue(client.received.isEmpty())
    }

    @Test
    fun `protocolo no soportado 4400 - error unsupported_protocol y cierre`() {
        val raw = RawSocket(protocolVersion = "2")
        raw.await("cierre") { raw.closeCode != null }
        assertEquals(4400, raw.closeCode)
        val error = raw.decoded().filterIsInstance<ProtocolError>().single()
        assertEquals("unsupported_protocol", error.code)
    }

    @Test
    fun `tramas del Gateway - todo se decodifica, lo desconocido se ignora y message user mal formado da error con ref_id`() {
        val raw = RawSocket()
        raw.await("ready") { raw.texts.isNotEmpty() }
        raw.send("""{"type":"message.user","id":"x1","session_id":"s"}""") // sin content
        raw.send("""{"type":"algo.nuevo","id":"x2","campo":1}""") // tipo desconocido: se ignora
        raw.send("not json")
        raw.await("error") { raw.texts.any { it.contains("invalid_message") } }
        raw.send("""{"type":"message.user","id":"x3","session_id":"s","content":{"format":"text","text":"hola"}}""")
        raw.await("ack") { raw.texts.any { it.contains("\"ack\"") && it.contains("x3") } }

        val decoded = raw.texts.map { ProtocolCodec.decode(it) }
        assertTrue("el cliente no entiende alguna trama: ${raw.texts}", decoded.none { it == null })
        val error = decoded.filterIsInstance<ProtocolError>().first()
        assertEquals("x1", error.refId)
        assertNotNull(error.diagnosticId)
        // Ninguna respuesta a los mensajes ignorados.
        assertFalse(raw.texts.any { it.contains("x2") })
    }

    // ---------------------------------------------------------------------------------------------
    // Herramientas
    // ---------------------------------------------------------------------------------------------

    @Test
    fun `catalogo tras ready, tool call ejecutada una vez y resultado devuelto al agente`() {
        val battery = FakeTool("device.battery")
        val client = newClient(tools = listOf(battery))
        client.connect()
        client.awaitState(ConnectionState.AUTHENTICATED)

        val response = client.callToolViaGateway("device.battery")
        assertTrue(response.toString(), response["success"]!!.jsonPrimitive.content.toBoolean())
        assertEquals(42, response["result"]!!.jsonObject["level"]!!.jsonPrimitive.int)
        assertEquals(1, battery.executions.get())
        val call = client.received.filterIsInstance<ToolCall>().single()
        assertTrue(call.id.startsWith("tool_"))
        assertEquals("device.battery", call.tool)
        client.await("actividad de herramienta") {
            client.conversation.items.value.any { it is ChatItem.ToolActivity && it.status == ChatItem.ToolActivity.Status.Done }
        }
        // El catálogo enviado solo lleva lo registrado y activo.
        assertEquals(listOf("device.battery"), client.sentCatalog.single().tools.map { it.name })
    }

    @Test
    fun `herramienta fuera del catalogo - el Gateway responde tool_disabled y al movil no le llega nada`() {
        val client = newClient(tools = listOf(FakeTool("device.battery")))
        client.connect()
        client.awaitState(ConnectionState.AUTHENTICATED)
        client.awaitCatalogAccepted()

        val response = client.callToolViaGateway("device.location")
        assertFalse(response["success"]!!.jsonPrimitive.content.toBoolean())
        assertEquals("tool_disabled", response["error"]!!.jsonObject["code"]!!.jsonPrimitive.content)
        Thread.sleep(300)
        assertTrue(client.received.none { it is ToolCall })
    }

    @Test
    fun `tool call reenviada tras una caida con el mismo id - se ejecuta una sola vez`() {
        FlakyProxy(baseUrl!!).use { proxy ->
            val slow = FakeTool("device.battery", delayMs = 2_000)
            val client = newClient(proxy.url, tools = listOf(slow))
            client.connect()
            client.awaitState(ConnectionState.AUTHENTICATED)
            client.awaitCatalogAccepted()

            val response = scope.asyncCall { client.callToolViaGateway("device.battery", timeoutSeconds = 30) }
            client.await("tool.call recibida") { slow.executions.get() == 1 }
            proxy.dropAll() // cae la conexión con la herramienta en ejecución

            // El Gateway reenvía la misma llamada tras `ready`; el ejecutor devuelve el resultado en curso.
            val body = response.get(30, TimeUnit.SECONDS)
            assertTrue(body.toString(), body["success"]!!.jsonPrimitive.content.toBoolean())
            Thread.sleep(500)
            assertEquals("la acción se ejecutó más de una vez", 1, slow.executions.get())
            assertEquals(1, client.received.filterIsInstance<ToolCall>().map { it.id }.toSet().size)
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Infraestructura
    // ---------------------------------------------------------------------------------------------

    private fun newSession(): String = runBlocking { SessionApi(http).createSession(ServerConfig(baseUrl!!, token!!)) }

    private fun newClient(
        url: String = baseUrl!!,
        token: String = this.token!!,
        sessionId: String = newSession(),
        tools: List<DeviceTool> = emptyList(),
    ) = TestClient(url, token, sessionId, tools).also { cleanup += { it.connection.disconnect() } }

    private fun hermesChats(): Int {
        val body = http.newCall(Request.Builder().url("$hermesUrl/_calls").build()).execute().use { it.body!!.string() }
        return ProtocolCodec.json.parseToJsonElement(body).jsonObject["chats"]!!.jsonPrimitive.int
    }

    private fun <T> CoroutineScope.asyncCall(block: () -> T): java.util.concurrent.Future<T> {
        val future = java.util.concurrent.CompletableFuture<T>()
        launch { runCatching(block).fold(future::complete, future::completeExceptionally) }
        return future
    }

    private inner class TestClient(
        url: String,
        token: String,
        val sessionId: String,
        tools: List<DeviceTool>,
    ) {
        val connection = AgentConnection(http, scope, Backoff(baseMillis = 100, maxMillis = 400, jitter = 0.0))
        val conversation = ConversationRepository(scope, connection.incoming, connection.status)
        val received = CopyOnWriteArrayList<ProtocolMessage>()
        val statusHistory = CopyOnWriteArrayList<ConnectionStatus>()
        val busyHistory = CopyOnWriteArrayList<Boolean>()
        val sentCatalog = CopyOnWriteArrayList<ToolsCatalog>()
        private val config = ServerConfig(url, token)
        private val executor = ToolExecutor(
            ToolRegistry(tools),
            object : ToolPolicyProvider {
                override suspend fun policyFor(descriptor: ToolDescriptor) = ToolPolicy.ALLOW
            },
            object : PermissionGate {
                override fun isGranted(anyOf: List<String>) = true
            },
            InteractionBroker(),
            AuditLog(),
        )

        init {
            // Suscripciones antes de conectar para no perder nada.
            scope.launch { connection.incoming.collect { received += it } }
            scope.launch { connection.status.collect { statusHistory += it } }
            scope.launch { conversation.agentBusy.collect { busyHistory += it } }
            // Mismo cableado que AgentCoordinator: catálogo al autenticarse y ejecutar cada tool.call.
            scope.launch {
                var announced = false
                connection.status.collect {
                    val authenticated = it.state == ConnectionState.AUTHENTICATED
                    if (authenticated && !announced) {
                        val catalog = ToolsCatalog(executor.catalog())
                        sentCatalog += catalog
                        connection.send(catalog)
                    }
                    announced = authenticated
                }
            }
            scope.launch {
                connection.incoming.collect { message ->
                    if (message is ToolCall) {
                        scope.launch {
                            conversation.toolStarted(message.id, message.tool)
                            val result = executor.handle(message)
                            conversation.toolFinished(result)
                            connection.send(result)
                        }
                    }
                }
            }
        }

        fun connect() = connection.connect(config, sessionId)

        fun say(text: String): String {
            val id = "msg_" + UUID.randomUUID()
            val sent = connection.send(UserMessage(id, sessionId, MessageContent(text = text)))
            conversation.addUserMessage(id, text, sent)
            return id
        }

        /** Mensajes pendientes de ack en el buzón de [AgentConnection] (campo privado; solo para esta prueba). */
        fun outboxSize(): Int {
            val field = AgentConnection::class.java.getDeclaredField("outbox").apply { isAccessible = true }
            val outbox = field.get(connection) as Map<*, *>
            return synchronized(outbox) { outbox.size }
        }

        fun agentItems() = conversation.items.value.filterIsInstance<ChatItem.Agent>()
        fun userItem(id: String) = conversation.items.value.filterIsInstance<ChatItem.User>().single { it.id == id }

        fun awaitState(state: ConnectionState) = await("estado $state") { connection.status.value.state == state }

        /** El Gateway solo envía tool.call de lo que esté en su último tools.catalog. */
        fun awaitCatalogAccepted() {
            await("catálogo enviado") { sentCatalog.isNotEmpty() }
            Thread.sleep(300)
        }

        fun await(what: String, timeoutMs: Long = 10_000, condition: () -> Boolean) = this@GatewayIntegrationTest.await(what, timeoutMs, condition)

        /** Lo que haría `device-mcp` cuando Hermes usa una herramienta del móvil. */
        fun callToolViaGateway(tool: String, timeoutSeconds: Long = 20): JsonObject {
            val body = """{"tool":"$tool","arguments":{}}""".toRequestBody("application/json".toMediaType())
            val request = Request.Builder()
                .url("$baseUrl/internal/v1/tool-call")
                .header("X-Internal-Key", internalKey!!)
                .post(body)
                .build()
            val call = http.newBuilder().readTimeout(timeoutSeconds, TimeUnit.SECONDS).build().newCall(request)
            return call.execute().use { ProtocolCodec.json.parseToJsonElement(it.body!!.string()).jsonObject }
        }
    }

    private class FakeTool(name: String, private val delayMs: Long = 0) : DeviceTool {
        val executions = AtomicInteger()
        override val descriptor = ToolDescriptor(name, "1", "prueba", RiskLevel.LOW, false, JsonObject(emptyMap()))
        override suspend fun execute(arguments: JsonObject): ToolOutcome {
            executions.incrementAndGet()
            if (delayMs > 0) delay(delayMs)
            return ToolOutcome.Success(buildJsonObject { put("level", 42) })
        }
    }

    /** WebSocket «a pelo» para ver las tramas del Gateway sin pasar por [AgentConnection]. */
    private inner class RawSocket(protocolVersion: String = "1") {
        val texts = CopyOnWriteArrayList<String>()

        @Volatile
        var closeCode: Int? = null
        private val socket: WebSocket

        init {
            val request = Request.Builder()
                .url("$baseUrl/api/v1/sessions/${newSession()}/stream")
                .header("Authorization", "Bearer $token")
                .header("X-Protocol-Version", protocolVersion)
                .build()
            socket = http.newWebSocket(
                request,
                object : WebSocketListener() {
                    override fun onMessage(webSocket: WebSocket, text: String) {
                        texts += text
                    }

                    override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                        closeCode = code
                        webSocket.close(1000, null)
                    }

                    override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                        closeCode = closeCode ?: -1
                    }
                },
            )
            cleanup += { socket.cancel() }
        }

        fun send(text: String) = socket.send(text)
        fun decoded() = texts.mapNotNull { ProtocolCodec.decode(it) }
        fun await(what: String, condition: () -> Boolean) = this@GatewayIntegrationTest.await(what, 10_000, condition)
    }

    /** Proxy TCP que permite cortar las conexiones en seco y silenciar el sentido servidor→cliente. */
    private class FlakyProxy(target: String) : Closeable {
        private val targetUri = URI(target)
        private val server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        private val pairs = CopyOnWriteArrayList<Pair<Socket, Socket>>()
        val url: String get() = "http://127.0.0.1:${server.localPort}"

        @Volatile
        var blockDownstream = false

        init {
            thread(isDaemon = true) {
                while (!server.isClosed) {
                    try {
                        val client = server.accept()
                        val upstream = Socket(targetUri.host, targetUri.port)
                        pairs += client to upstream
                        pipe(client, upstream, downstream = false)
                        pipe(upstream, client, downstream = true)
                    } catch (e: IOException) {
                        // cerrado
                    }
                }
            }
        }

        private fun pipe(from: Socket, to: Socket, downstream: Boolean) = thread(isDaemon = true) {
            try {
                val buffer = ByteArray(8192)
                while (true) {
                    val n = from.getInputStream().read(buffer)
                    if (n < 0) break
                    if (downstream && blockDownstream) continue
                    to.getOutputStream().write(buffer, 0, n)
                    to.getOutputStream().flush()
                }
            } catch (e: IOException) {
                // conexión cortada
            } finally {
                runCatching { from.close() }
                runCatching { to.close() }
            }
        }

        fun dropAll() {
            pairs.forEach { (a, b) ->
                runCatching { a.close() }
                runCatching { b.close() }
            }
            pairs.clear()
        }

        override fun close() {
            dropAll()
            server.close()
        }
    }

    private fun await(what: String, timeoutMs: Long = 10_000, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!condition()) {
            if (System.currentTimeMillis() > deadline) fail("Tiempo agotado esperando: $what")
            Thread.sleep(25)
        }
    }
}
