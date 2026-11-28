package es.agentesia.cliente

import android.os.Build
import es.agentesia.core.network.DeviceAuthApi
import es.agentesia.core.network.DeviceCredentials
import es.agentesia.core.network.DeviceSigner
import es.agentesia.core.network.PairedCredentials
import es.agentesia.core.network.PairingInvite
import es.agentesia.core.network.StaticCredentials
import es.agentesia.core.security.DeviceKey
import es.agentesia.core.security.SecretStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.withContext

/**
 * Credencial con la que la app habla con el gateway (doc 39 §1): la del móvil emparejado por QR (clave en
 * el Keystore y tokens de acceso cortos) o, si no lo está, el token fijo del sistema anterior.
 */
class CredentialProvider(
    private val secrets: SecretStore,
    private val key: DeviceKey,
    private val api: DeviceAuthApi,
) {
    private val signer = object : DeviceSigner {
        override fun publicKey(): ByteArray = key.publicKey()
        override fun sign(data: ByteArray): ByteArray = key.sign(data)
    }

    // Se reutiliza para no pedir un token de acceso en cada petición.
    @Volatile
    private var cached: PairedCredentials? = null
    @Volatile
    private var cachedUrl: String? = null

    /** Cambia cuando cambia la credencial disponible (emparejar, desemparejar, token fijo). */
    val changes: Flow<Pair<String?, String?>> = combine(secrets.pairedDevice, secrets.deviceToken) { device, token -> device to token }

    val isPaired: Boolean get() = secrets.pairedDevice.value != null

    /** Credencial para [baseUrl], o `null` si el móvil no tiene ninguna. */
    fun forUrl(baseUrl: String): DeviceCredentials? {
        val device = secrets.pairedDevice.value
        if (device != null) {
            val url = baseUrl.trim().trimEnd('/')
            cached?.let { if (it.deviceId == device && cachedUrl == url) return it }
            return PairedCredentials(url, device, signer, api).also {
                cached = it
                cachedUrl = url
            }
        }
        return secrets.deviceToken.value?.let(::StaticCredentials)
    }

    /**
     * Empareja el móvil con el código del QR: crea la clave del Keystore y la registra en el gateway. Sustituye
     * al token fijo. Devuelve la URL del gateway, que la app guarda como servidor.
     */
    suspend fun pair(invite: PairingInvite): String {
        val publicKey = withContext(Dispatchers.Default) { key.regenerate() }
        check(publicKey.isNotEmpty())
        val deviceId = api.pair(invite.url, invite.code, signer, Build.MODEL ?: "Android")
        secrets.setPairedDevice(deviceId)
        secrets.setDeviceToken(null)
        cached = null
        return invite.url
    }

    fun unpair() {
        key.delete()
        secrets.setPairedDevice(null)
        cached = null
    }
}
