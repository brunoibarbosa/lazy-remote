package dev.lazyremote.app.data

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import dev.lazyremote.client.KeyVault
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.KeyStoreException
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.Signature
import java.security.spec.ECGenParameterSpec

private const val PROVIDER = "AndroidKeyStore"

/** Keys in the Android Keystore: they never leave it, and only this app can use them. */
class AndroidKeyVault : KeyVault {
    private val store: KeyStore by lazy { KeyStore.getInstance(PROVIDER).apply { load(null) } }

    override fun create(alias: String) {
        val generator = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, PROVIDER)
        generator.initialize(
            KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN)
                .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
                // TLS hashes the handshake itself and asks the key to sign that hash as it is.
                .setDigests(KeyProperties.DIGEST_NONE, KeyProperties.DIGEST_SHA256)
                .build(),
        )
        generator.generateKeyPair()
    }

    /** Signs a hashed text the way TLS does. */
    override fun testSignature(alias: String) {
        val signature = Signature.getInstance("NONEwithECDSA")
        signature.initSign(privateKey(alias))
        signature.update(MessageDigest.getInstance("SHA-256").digest("test".toByteArray()))
        signature.sign()
    }

    override fun delete(alias: String) = store.deleteEntry(alias)

    /** The key under [alias] and its certificate, to show to a computer in TLS; throws when it can't be read. */
    fun clientKey(alias: String): KeyStore.PrivateKeyEntry =
        KeyStore.PrivateKeyEntry(privateKey(alias), arrayOf(store.getCertificate(alias)))

    private fun privateKey(alias: String): PrivateKey =
        store.getKey(alias, null) as? PrivateKey ?: throw KeyStoreException("no key")
}
