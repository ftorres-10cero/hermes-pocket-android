package es.agentesia.core.security

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.security.GeneralSecurityException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Guarda la credencial del dispositivo cifrada con AES-GCM y una clave del Android Keystore
 * que no sale del hardware. Si la clave se pierde (p. ej. restauración de copia), el token
 * se descarta y hay que volver a introducirlo.
 */
class SecretStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("secrets", Context.MODE_PRIVATE)
    private val _deviceToken = MutableStateFlow(load())
    val deviceToken: StateFlow<String?> = _deviceToken.asStateFlow()

    /** Id del dispositivo si el móvil está emparejado con el gateway (clave en [DeviceKey]). */
    private val _pairedDevice = MutableStateFlow(secret(PAIRED_DEVICE))
    val pairedDevice: StateFlow<String?> = _pairedDevice.asStateFlow()

    fun setPairedDevice(deviceId: String?) {
        setSecret(PAIRED_DEVICE, deviceId)
        _pairedDevice.value = deviceId
    }

    fun setDeviceToken(token: String?) {
        val value = token?.trim()?.ifEmpty { null }
        if (value == null) {
            prefs.edit().remove(KEY_TOKEN).apply()
        } else {
            prefs.edit().putString(KEY_TOKEN, encrypt(value)).apply()
        }
        _deviceToken.value = value
    }

    /** Otro secreto con nombre (p. ej. las claves de los avisos push), cifrado con la misma clave del Keystore. */
    fun secret(name: String): String? {
        val stored = prefs.getString(PREFIX + name, null) ?: return null
        return try {
            decrypt(stored)
        } catch (e: GeneralSecurityException) {
            null
        } catch (e: IllegalArgumentException) {
            null
        }
    }

    fun setSecret(name: String, value: String?) {
        if (value == null) prefs.edit().remove(PREFIX + name).apply() else prefs.edit().putString(PREFIX + name, encrypt(value)).apply()
    }

    private fun load(): String? {
        val stored = prefs.getString(KEY_TOKEN, null) ?: return null
        return try {
            decrypt(stored)
        } catch (e: GeneralSecurityException) {
            prefs.edit().remove(KEY_TOKEN).apply()
            null
        } catch (e: IllegalArgumentException) {
            prefs.edit().remove(KEY_TOKEN).apply()
            null
        }
    }

    private fun encrypt(plain: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val payload = cipher.iv + cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(payload, Base64.NO_WRAP)
    }

    private fun decrypt(encoded: String): String {
        val payload = Base64.decode(encoded, Base64.NO_WRAP)
        require(payload.size > IV_SIZE)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(TAG_BITS, payload, 0, IV_SIZE))
        return String(cipher.doFinal(payload, IV_SIZE, payload.size - IV_SIZE), Charsets.UTF_8)
    }

    private fun key(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return generator.generateKey()
    }

    private companion object {
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val KEY_ALIAS = "device_credential"
        const val KEY_TOKEN = "device_token"
        const val PREFIX = "secret_"
        const val PAIRED_DEVICE = "paired_device_id"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_SIZE = 12
        const val TAG_BITS = 128
    }
}
