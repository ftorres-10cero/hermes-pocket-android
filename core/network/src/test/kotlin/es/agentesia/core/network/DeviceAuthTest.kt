package es.agentesia.core.network

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.security.spec.X509EncodedKeySpec
import java.util.Base64

class DeviceAuthTest {
    private val server = MockWebServer()
    private val api = DeviceAuthApi(OkHttpClient())

    /** Como la clave del Keystore, pero en la JVM. */
    private val keys = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
    private val signer = object : DeviceSigner {
        override fun publicKey(): ByteArray = keys.public.encoded
        override fun sign(data: ByteArray): ByteArray =
            Signature.getInstance("SHA256withECDSA").run { initSign(keys.private); update(data); sign() }
    }

    @Before fun setUp() = server.start()
    @After fun tearDown() = server.shutdown()

    private val base get() = server.url("/").toString()

    private fun body(i: Int = 0) = Json.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject.also { assertTrue(i >= 0) }

    @Test
    fun `parses the pairing QR`() {
        val invite = PairingInvite.parse("agentia://pair?url=https%3A%2F%2Fagent.example.org%2F&code=abc-123_x")
        assertEquals(PairingInvite("https://agent.example.org", "abc-123_x"), invite)
        assertNull(PairingInvite.parse("https://agent.example.org"))
        assertNull(PairingInvite.parse("agentia://pair?url=ftp%3A%2F%2Fx&code=a"))
        assertNull(PairingInvite.parse("agentia://pair?url=https%3A%2F%2Fx"))
    }

    @Test
    fun `pairs sending the public key`() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"device_id":"abc123def456"}"""))
        assertEquals("abc123def456", api.pair(base, "codigo", signer, "Pixel"))
        val request = server.takeRequest()
        assertEquals("/api/v1/devices/pair", request.path)
        val sent = Json.parseToJsonElement(request.body.readUtf8()).jsonObject
        assertEquals("codigo", sent["code"]!!.jsonPrimitive.content)
        val spki = Base64.getDecoder().decode(sent["public_key"]!!.jsonPrimitive.content)
        assertEquals(keys.public, KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(spki)))
    }

    @Test
    fun `signs the challenge the way the gateway checks it`() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"nonce":"reto-1","expires_in":60}"""))
        server.enqueue(MockResponse().setBody("""{"access_token":"at-1","token_type":"Bearer","expires_in":900}"""))
        val token = api.accessToken(base, "dev1", signer)
        assertEquals("at-1", token.token)
        assertEquals("dev1", body()["device_id"]!!.jsonPrimitive.content)
        val tokenRequest = body()
        val signature = Base64.getDecoder().decode(tokenRequest["signature"]!!.jsonPrimitive.content)
        val ok = Signature.getInstance("SHA256withECDSA").run {
            initVerify(keys.public)
            update("agentia-auth-v1\ndev1\nreto-1".toByteArray())
            verify(signature)
        }
        assertTrue(ok)
    }

    @Test
    fun `reuses the access token until it is about to expire`() = runBlocking {
        var now = 0L
        val creds = PairedCredentials(base, "dev1", signer, api) { now }
        repeat(2) {
            server.enqueue(MockResponse().setBody("""{"nonce":"n$it"}"""))
            server.enqueue(MockResponse().setBody("""{"access_token":"at-$it","expires_in":900}"""))
        }
        assertEquals("at-0", creds.bearer())
        now = 800_000 // quedan 100 s: aún vale
        assertEquals("at-0", creds.bearer())
        now = 850_000 // menos de un minuto: se pide otro
        assertEquals("at-1", creds.bearer())
        assertEquals(4, server.requestCount)
    }

    @Test
    fun `a 401 renews the access token and retries once`() = runBlocking {
        val creds = PairedCredentials(base, "dev1", signer, api)
        server.enqueue(MockResponse().setBody("""{"nonce":"n0"}"""))
        server.enqueue(MockResponse().setBody("""{"access_token":"viejo","expires_in":900}"""))
        server.enqueue(MockResponse().setResponseCode(401).setBody("""{"code":"invalid_credential","message":"x"}"""))
        server.enqueue(MockResponse().setBody("""{"nonce":"n1"}"""))
        server.enqueue(MockResponse().setBody("""{"access_token":"nuevo","expires_in":900}"""))
        server.enqueue(MockResponse().setBody("""{"models":[{"id":"a"}]}"""))
        val list = SessionApi(OkHttpClient()).listModels(ServerConfig(base, creds))
        assertEquals(listOf("a"), list.models.map { it.id })
        repeat(2) { server.takeRequest() }
        assertEquals("Bearer viejo", server.takeRequest().getHeader("Authorization"))
        repeat(2) { server.takeRequest() }
        assertEquals("Bearer nuevo", server.takeRequest().getHeader("Authorization"))
    }
}
