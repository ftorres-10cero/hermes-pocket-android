package es.agentesia.core.network

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

class SessionApiTest {
    private val server = MockWebServer()
    private val api = SessionApi(OkHttpClient())

    @Before fun setUp() = server.start()
    @After fun tearDown() = server.shutdown()

    private fun config() = ServerConfig(server.url("/").toString(), "t")

    @Test
    fun `lists models ignoring unknown fields`() = runBlocking {
        server.enqueue(MockResponse().setBody(
            """{"models":[{"id":"a","name":"A","provider":"p","description":"d","capabilities":["tools","nuevo"],"extra":1},{"id":"b"}],"default":"a"}""",
        ))
        val list = api.listModels(config())
        assertEquals(listOf("a", "b"), list.models.map { it.id })
        assertEquals("b", list.models[1].name) // sin nombre: se muestra el id
        assertEquals("a", list.default)
        val request = server.takeRequest()
        assertEquals("GET", request.method)
        assertEquals("/api/v1/models", request.path)
        assertEquals("Bearer t", request.getHeader("Authorization"))
    }

    @Test
    fun `lists providers with credit and free models`() = runBlocking {
        server.enqueue(MockResponse().setBody(
            """{"models":[{"id":"a","provider":"deepseek","provider_name":"DeepSeek","free":false},
               {"id":"b-free","provider":"opencode-free","provider_name":"OpenCode Free","free":true}],
               "default":"a",
               "providers":[{"id":"deepseek","name":"DeepSeek","free":false,"credit":{"status":"low","balance":"0.35","currency":"USD"}},
               {"id":"opencode-free","name":"OpenCode Free","free":true}]}""",
        ))
        val list = api.listModels(config())
        assertEquals("DeepSeek", list.models[0].providerName)
        assertEquals(true, list.models[1].free)
        assertEquals(CreditInfo(CreditInfo.LOW, "0.35", "USD"), list.providers[0].credit)
        assertNull(list.providers[1].credit)
    }

    @Test
    fun `opens a session with or without model, old gateways omit it`() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"id":"s1","model":"b"}"""))
        server.enqueue(MockResponse().setBody("""{"id":"s2"}"""))
        assertEquals(CreatedSession("s1", "b"), api.openSession(config(), "b"))
        assertEquals("""{"model":"b"}""", server.takeRequest().body.readUtf8())
        val old = api.openSession(config(), null)
        assertNull(old.model)
        assertEquals("{}", server.takeRequest().body.readUtf8())
    }

    @Test
    fun `changes the session model and reports unknown_model`() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"model":"b"}"""))
        server.enqueue(MockResponse().setResponseCode(400).setBody("""{"code":"unknown_model","message":"Modelo desconocido","diagnostic_id":"d-1"}"""))
        assertEquals("b", api.setSessionModel(config(), "s1", "b"))
        val put = server.takeRequest()
        assertEquals("PUT", put.method)
        assertEquals("/api/v1/sessions/s1/model", put.path)
        try {
            api.setSessionModel(config(), "s1", "zzz")
            fail("debía fallar")
        } catch (e: ApiException) {
            assertEquals("unknown_model", e.code)
            assertEquals("d-1", e.diagnosticId)
        }
    }

    @Test
    fun `opens a session with agent and context and lists agents`() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"id":"s1","model":"m","agent":"vigia"}"""))
        assertEquals(CreatedSession("s1", "m", "vigia"), api.openSession(config(), null, "vigia", "Usuario: hola"))
        assertEquals("""{"agent":"vigia","context":"Usuario: hola"}""", server.takeRequest().body.readUtf8())

        server.enqueue(MockResponse().setBody("""{"agents":[{"id":"default","name":"Hermes"},{"id":"vigia","name":"Vigía","description":"Supervisa"}],"default":"default"}"""))
        assertEquals(listOf("default", "vigia"), api.listAgents(config()).agents.map { it.id })
        assertEquals("/api/v1/agents", server.takeRequest().path)

        server.enqueue(MockResponse().setResponseCode(404).setBody("""{"code":"not_found"}"""))
        assertEquals(listOf(AgentList.DEFAULT_AGENT), api.listAgents(config()).agents.map { it.id }) // gateway antiguo
    }

    @Test
    fun `uploads a file with its name and downloads it back`() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"id":"f_1","name":"informe final.pdf","mime":"application/pdf","size":5}"""))
        val sent = mutableListOf<Long>()
        val uploaded = api.uploadFile(config(), "s1", "informe final.pdf", "application/pdf", 5, { "hola!".byteInputStream() }) { sent += it }
        assertEquals(UploadedFile("f_1", "informe final.pdf", "application/pdf", 5), uploaded)
        val request = server.takeRequest()
        assertEquals("/api/v1/sessions/s1/files", request.path)
        assertEquals("informe%20final.pdf", request.getHeader("X-File-Name"))
        assertEquals("application/pdf", request.getHeader("Content-Type"))
        assertEquals("hola!", request.body.readUtf8())
        assertEquals(5L, sent.last())

        server.enqueue(MockResponse().setBody("contenido"))
        val text = api.downloadFile(config(), "f_1") { input, _ -> input.readBytes().decodeToString() }
        assertEquals("contenido", text)
        assertEquals("/api/v1/files/f_1", server.takeRequest().path)

        server.enqueue(MockResponse().setResponseCode(404).setBody("""{"code":"file_not_found","message":"no"}"""))
        try {
            api.downloadFile(config(), "f_x") { _, _ -> Unit }
            fail("debía fallar")
        } catch (e: ApiException) {
            assertEquals("file_not_found", e.code)
        }
    }
}
