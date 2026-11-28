package es.agentesia.core.security

import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.security.keystore.StrongBoxUnavailableException
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.Signature
import java.security.spec.ECGenParameterSpec

/**
 * Clave P-256 del móvil para el emparejamiento con el gateway (doc 39 §1). Vive en el Android Keystore
 * (en StrongBox si el móvil lo tiene) y la privada no se puede extraer: solo sirve para firmar retos.
 */
class DeviceKey {
    private fun keyStore(): KeyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }

    fun exists(): Boolean = keyStore().containsAlias(ALIAS)

    /** Crea una clave nueva (borra la anterior). Devuelve la pública en SPKI DER. */
    fun regenerate(): ByteArray {
        delete()
        val strongBox = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
        try {
            generate(strongBox)
        } catch (e: StrongBoxUnavailableException) {
            generate(false)
        } catch (e: java.security.ProviderException) {
            if (!strongBox) throw e
            generate(false)
        }
        return publicKey()
    }

    fun publicKey(): ByteArray = keyStore().getCertificate(ALIAS).publicKey.encoded

    /** Firma ECDSA-SHA256 (DER). */
    fun sign(data: ByteArray): ByteArray {
        val key = keyStore().getKey(ALIAS, null) as? PrivateKey ?: error("Sin clave del dispositivo")
        return Signature.getInstance("SHA256withECDSA").run {
            initSign(key)
            update(data)
            sign()
        }
    }

    fun delete() {
        val ks = keyStore()
        if (ks.containsAlias(ALIAS)) ks.deleteEntry(ALIAS)
    }

    private fun generate(strongBox: Boolean) {
        val spec = KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_SIGN)
            .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
            .setDigests(KeyProperties.DIGEST_SHA256)
            .apply { if (strongBox && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) setIsStrongBoxBacked(true) }
            .build()
        KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, ANDROID_KEYSTORE).run {
            initialize(spec)
            generateKeyPair()
        }
    }

    private companion object {
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val ALIAS = "agentia_device_key"
    }
}
