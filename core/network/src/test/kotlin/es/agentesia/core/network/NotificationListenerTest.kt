package es.agentesia.core.network

import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class NotificationListenerTest {
    @Test
    fun `parses notifications and ignores pings`() {
        val n = NotificationListener.parse(
            """{"type":"notification","id":7,"kind":"reply","v":1,"text":"Hecho","session_id":"s1","ts":1}""",
        )
        assertEquals(GatewayNotification(7, "reply", "Hecho", null, "s1"), n)
        assertNull(NotificationListener.parse("""{"type":"ping"}"""))
        assertNull(NotificationListener.parse("""{"type":"notification","id":8,"text":""}"""))
        assertNull(NotificationListener.parse("no es json"))
    }

    @Test
    fun `connects with bearer and since and receives notifications`() {
        val server = MockWebServer()
        server.enqueue(MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: okhttp3.Response) {
                webSocket.send("""{"type":"ping"}""")
                webSocket.send("""{"type":"notification","id":12,"kind":"notify","title":"T","text":"hola"}""")
            }

            // Sin responder al cierre, el servidor de pruebas a veces no llega a apagarse.
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(1000, null)
            }
        }))
        server.start()
        val got = CountDownLatch(1)
        var received: GatewayNotification? = null
        val listener = NotificationListener(OkHttpClient())
        listener.connect(server.url("/").toString(), "at-1", 11, object : NotificationListener.Callbacks {
            override fun onOpen() {}
            override fun onAlive() {}
            override fun onNotification(notification: GatewayNotification) {
                received = notification
                got.countDown()
            }
            override fun onClosed(authRejected: Boolean, httpCode: Int?) {}
        })
        assertTrue(got.await(5, TimeUnit.SECONDS))
        assertEquals("hola", received?.text)
        val request = server.takeRequest()
        assertEquals("/api/v1/notifications/stream?since=11", request.path)
        assertEquals("Bearer at-1", request.getHeader("Authorization"))
        listener.close()
        server.shutdown()
    }
}

class NotificationListenerApprovalTest {
    @Test
    fun `parses the agent that generated the notification`() {
        val n = NotificationListener.parse(
            """{"type":"notification","id":4,"kind":"notify","title":"Tienda · Clasificar","text":"3","agent":"tienda","agent_name":"Tienda"}""",
        )!!
        assertEquals("tienda", n.agent)
        assertEquals("Tienda", n.agentName)
    }

    @Test
    fun `parses approval notifications with their choices`() {
        val n = NotificationListener.parse(
            """{"type":"notification","id":3,"kind":"approval","text":"borrado\nrm -rf x","approval_id":"apr_9","choices":["once","deny"]}""",
        )!!
        assertEquals("apr_9", n.approvalId)
        assertEquals(listOf("once", "deny"), n.choices)
    }
}
