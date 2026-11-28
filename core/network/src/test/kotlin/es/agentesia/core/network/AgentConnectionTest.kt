package es.agentesia.core.network

import es.agentesia.core.model.AgentMessage
import es.agentesia.core.model.MessageContent
import es.agentesia.core.model.ProtocolError
import es.agentesia.core.model.ProtocolCodec
import es.agentesia.core.model.ToolCall
import es.agentesia.core.model.UserMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

class AgentConnectionTest {

    private val server = MockWebServer()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val client = OkHttpClient()
    private lateinit var connection: AgentConnection

    /** Lado servidor de cada conexión aceptada. */
    private val serverSockets = mutableListOf<WebSocket>()

    private inner class FakeGateway : WebSocketListener() {
        val received = LinkedBlockingQueue<String>()
        val opened = LinkedBlockingQueue<WebSocket>()
        override fun onOpen(webSocket: WebSocket, response: Response) {
            synchronized(serverSockets) { serverSockets.add(webSocket) }
            opened.add(webSocket)
        }
        override fun onMessage(webSocket: WebSocket, text: String) {
            received.add(text)
        }
    }

    @Before
    fun setUp() {
        server.start()
        connection = AgentConnection(client, scope, Backoff(baseMillis = 20, maxMillis = 50, jitter = 0.0))
    }

    @After
    fun tearDown() {
        connection.disconnect()
        scope.cancel()
        synchronized(serverSockets) { serverSockets.forEach { it.close(1000, null) } }
        server.shutdown()
    }

    private fun config() = ServerConfig(server.url("/").toString(), "token-123")

    private fun awaitState(state: ConnectionState) = runBlocking {
        withTimeout(5_000) { connection.status.first { it.state == state } }
    }

    @Test
    fun `authenticates, sends messages and receives tool calls`() {
        val gateway = FakeGateway()
        server.enqueue(MockResponse().withWebSocketUpgrade(gateway))
        connection.connect(config(), "s1")

        val ws = gateway.opened.poll(5, TimeUnit.SECONDS)!!
        val request = server.takeRequest()
        assertEquals("/api/v1/sessions/s1/stream", request.path)
        assertEquals("Bearer token-123", request.getHeader("Authorization"))
        assertEquals("1", request.getHeader("X-Protocol-Version"))

        ws.send("""{"type":"session.state","state":"ready","session_id":"s1"}""")
        awaitState(ConnectionState.AUTHENTICATED)

        connection.send(UserMessage("m1", "s1", MessageContent(text = "hola")))
        val sent = ProtocolCodec.decode(gateway.received.poll(5, TimeUnit.SECONDS)!!) as UserMessage
        assertEquals("m1", sent.id)

        val call = runBlocking {
            val next = async { connection.incoming.first { it is ToolCall } }
            // Deja que el colector se suscriba antes de emitir.
            Thread.sleep(300)
            ws.send("""{"type":"tool.call","id":"t1","tool":"device.battery","arguments":{}}""")
            withTimeout(5_000) { next.await() }
        } as ToolCall
        assertEquals("t1", call.id)
    }

    @Test
    fun `unacknowledged messages are resent after reconnect`() {
        val first = FakeGateway()
        val second = FakeGateway()
        server.enqueue(MockResponse().withWebSocketUpgrade(first))
        server.enqueue(MockResponse().withWebSocketUpgrade(second))
        connection.connect(config(), "s1")

        val ws1 = first.opened.poll(5, TimeUnit.SECONDS)!!
        ws1.send("""{"type":"session.state","state":"ready"}""")
        awaitState(ConnectionState.AUTHENTICATED)
        connection.send(UserMessage("acked", "s1", MessageContent(text = "a")))
        connection.send(UserMessage("lost", "s1", MessageContent(text = "b")))
        assertTrue(first.received.poll(5, TimeUnit.SECONDS)!!.contains("acked"))
        assertTrue(first.received.poll(5, TimeUnit.SECONDS)!!.contains("lost"))
        ws1.send("""{"type":"ack","id":"acked"}""")
        Thread.sleep(100)
        ws1.close(1001, "restart")

        val ws2 = second.opened.poll(5, TimeUnit.SECONDS)!!
        ws2.send("""{"type":"session.state","state":"ready"}""")
        val resent = second.received.poll(5, TimeUnit.SECONDS)!!
        assertTrue(resent.contains("\"lost\""))
        assertEquals(null, second.received.poll(300, TimeUnit.MILLISECONDS))
    }

    @Test
    fun `rejected credential stops retrying`() {
        server.enqueue(MockResponse().setResponseCode(401))
        connection.connect(config(), "s1")
        val status = runBlocking {
            withTimeout(5_000) { connection.status.first { it.error == ConnectionError.AUTH } }
        }
        assertEquals(ConnectionState.DISCONNECTED, status.state)
        Thread.sleep(200)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `unknown types and fields are ignored and an error with ref_id does not break the stream`() {
        val gateway = FakeGateway()
        server.enqueue(MockResponse().withWebSocketUpgrade(gateway))
        val received = java.util.concurrent.CopyOnWriteArrayList<es.agentesia.core.model.ProtocolMessage>()
        scope.launch { connection.incoming.collect { received += it } }
        connection.connect(config(), "s1")
        val ws = gateway.opened.poll(5, TimeUnit.SECONDS)!!
        ws.send("""{"type":"session.state","state":"ready","campo_futuro":{"a":1}}""")
        awaitState(ConnectionState.AUTHENTICATED)

        ws.send("""{"type":"tipo.desconocido","id":"z1"}""")
        ws.send("not json")
        ws.send("""{"type":"error","code":"agent_error","message":"fallo","ref_id":"m1","diagnostic_id":"d-1","extra":true}""")
        ws.send("""{"type":"message.agent","id":"a1","content":{"format":"text","text":"hola","futuro":1},"partial":false,"otro":2}""")

        val deadline = System.currentTimeMillis() + 5_000
        while (received.none { it is AgentMessage } && System.currentTimeMillis() < deadline) Thread.sleep(20)
        val error = received.filterIsInstance<ProtocolError>().single()
        assertEquals("m1", error.refId)
        assertEquals("d-1", error.diagnosticId)
        assertEquals("hola", received.filterIsInstance<AgentMessage>().single().content.text)
        assertEquals(ConnectionState.AUTHENTICATED, connection.status.value.state)
    }

    @Test
    fun `close codes 4400 and 4404 stop retrying with their own error`() {
        val expected = mapOf(
            4400 to ConnectionError.UNSUPPORTED_PROTOCOL,
            4404 to ConnectionError.SESSION_NOT_FOUND,
        )
        for ((code, error) in expected) {
            val local = MockWebServer().apply { start() }
            val conn = AgentConnection(client, scope, Backoff(baseMillis = 20, maxMillis = 50, jitter = 0.0))
            try {
                repeat(3) {
                    local.enqueue(
                        MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
                            override fun onOpen(webSocket: WebSocket, response: Response) {
                                webSocket.close(code, "cierre de prueba")
                            }
                        }),
                    )
                }
                conn.connect(ServerConfig(local.url("/").toString(), "t"), "s1")
                val status = runBlocking { withTimeout(5_000) { conn.status.first { it.error == error } } }
                assertEquals(ConnectionState.DISCONNECTED, status.state)
                Thread.sleep(300)
                assertEquals("code $code: no debe reintentar", 1, local.requestCount)
                assertEquals(error, conn.status.value.error)
            } finally {
                conn.disconnect()
                local.shutdown()
            }
        }
    }
}
