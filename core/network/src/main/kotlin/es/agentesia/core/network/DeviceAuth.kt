package es.agentesia.core.network

import es.agentesia.core.model.ProtocolCodec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.Base64

/** Clave del móvil (en el Keystore de Android; la privada no sale nunca). */
interface DeviceSigner {
    /** Clave pública P-256 en SPKI DER. */
    fun publicKey(): ByteArray

    /** Firma ECDSA-SHA256 en DER. */
    fun sign(data: ByteArray): ByteArray
}

/** Contenido del QR de emparejamiento de /admin: `agentia://pair?url=…&code=…`. */
data class PairingInvite(val url: String, val code: String) {
    companion object {
        fun parse(text: String): PairingInvite? {
            val raw = text.trim()
            if (!raw.startsWith("agentia://pair?")) return null
            // Se reescribe como https para usar el analizador de OkHttp con la consulta.
            val parsed = ("https://pair.invalid/?" + raw.removePrefix("agentia://pair?")).toHttpUrlOrNull() ?: return null
            val url = parsed.queryParameter("url")?.trim()?.trimEnd('/') ?: return null
            val code = parsed.queryParameter("code")?.trim() ?: return null
            if (code.isEmpty() || !(url.startsWith("https://") || url.startsWith("http://"))) return null
            return PairingInvite(url, code)
        }
    }
}

/** Emparejamiento y tokens de acceso firmados (doc 39 §1). */
class DeviceAuthApi(private val client: OkHttpClient) {
    @Serializable
    private data class PairRequest(val code: String, @SerialName("public_key") val publicKey: String, val name: String)

    @Serializable
    private data class PairResponse(@SerialName("device_id") val deviceId: String)

    @Serializable
    private data class ChallengeRequest(@SerialName("device_id") val deviceId: String)

    @Serializable
    private data class ChallengeResponse(val nonce: String)

    @Serializable
    private data class TokenRequest(@SerialName("device_id") val deviceId: String, val nonce: String, val signature: String)

    @Serializable
    data class AccessToken(@SerialName("access_token") val token: String, @SerialName("expires_in") val expiresIn: Long)

    /** `POST /api/v1/devices/pair`: registra la clave pública con el código del QR. Devuelve el id del dispositivo. */
    suspend fun pair(baseUrl: String, code: String, signer: DeviceSigner, name: String): String {
        val body = PairRequest(code, b64(signer.publicKey()), name.take(60))
        val text = post(baseUrl, "/api/v1/devices/pair", ProtocolCodec.json.encodeToString(PairRequest.serializer(), body))
        return ProtocolCodec.json.decodeFromString(PairResponse.serializer(), text).deviceId
    }

    /** Reto del servidor firmado con la clave del móvil → token de acceso corto. */
    suspend fun accessToken(baseUrl: String, deviceId: String, signer: DeviceSigner): AccessToken {
        val challenge = post(
            baseUrl, "/api/v1/auth/challenge",
            ProtocolCodec.json.encodeToString(ChallengeRequest.serializer(), ChallengeRequest(deviceId)),
        )
        val nonce = ProtocolCodec.json.decodeFromString(ChallengeResponse.serializer(), challenge).nonce
        val signature = signer.sign(signedMessage(deviceId, nonce))
        val text = post(
            baseUrl, "/api/v1/auth/token",
            ProtocolCodec.json.encodeToString(TokenRequest.serializer(), TokenRequest(deviceId, nonce, b64(signature))),
        )
        return ProtocolCodec.json.decodeFromString(AccessToken.serializer(), text)
    }

    private suspend fun post(baseUrl: String, path: String, body: String): String = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(baseUrl.trim().trimEnd('/') + path)
            .post(body.toRequestBody(JSON))
            .build()
        client.newCall(request).execute().use { response ->
            val text = response.body?.string().orEmpty()
            if (!response.isSuccessful) throw apiError(response.code, text)
            text
        }
    }

    companion object {
        private val JSON = "application/json".toMediaType()

        /** Lo que firma el móvil; debe coincidir con `auth.signed_message` del gateway. */
        fun signedMessage(deviceId: String, nonce: String): ByteArray = "agentia-auth-v1\n$deviceId\n$nonce".toByteArray()

        private fun b64(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)
    }
}

/**
 * Credencial de un móvil emparejado: pide un token de acceso firmando un reto y lo reutiliza hasta un
 * minuto antes de que caduque.
 */
class PairedCredentials(
    private val baseUrl: String,
    val deviceId: String,
    private val signer: DeviceSigner,
    private val api: DeviceAuthApi,
    private val clock: () -> Long = System::currentTimeMillis,
) : DeviceCredentials {
    private val mutex = Mutex()
    private var token: String? = null
    private var expiresAt = 0L

    override val renewable: Boolean get() = true

    override suspend fun bearer(): String = mutex.withLock {
        val current = token
        if (current != null && clock() < expiresAt - MARGIN_MS) return current
        val fresh = api.accessToken(baseUrl, deviceId, signer)
        token = fresh.token
        expiresAt = clock() + fresh.expiresIn * 1000
        fresh.token
    }

    override fun invalidate() {
        token = null
        expiresAt = 0
    }

    override fun toString() = "PairedCredentials($deviceId)"

    private companion object {
        const val MARGIN_MS = 60_000L
    }
}
