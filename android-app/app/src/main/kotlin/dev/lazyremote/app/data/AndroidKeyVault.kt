package dev.lazyremote.app.data

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import dev.lazyremote.client.KeyVault
import java.net.Socket
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.KeyStoreException
import java.security.MessageDigest
import java.security.Principal
import java.security.PrivateKey
import java.security.Signature
import java.security.cert.X509Certificate
import java.security.spec.ECGenParameterSpec
import javax.net.ssl.KeyManager
import javax.net.ssl.SSLEngine
import javax.net.ssl.X509ExtendedKeyManager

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

    /** What shows the key under [alias] to the computer during the TLS handshake. */
    fun keyManager(alias: String): KeyManager =
        OneKey(alias, privateKey(alias), store.getCertificate(alias) as X509Certificate)

    private fun privateKey(alias: String): PrivateKey =
        store.getKey(alias, null) as? PrivateKey ?: throw KeyStoreException("no key")
}

/** Offers one client key, whatever the computer asks for: it only looks at the public key. */
private class OneKey(
    private val alias: String,
    private val key: PrivateKey,
    private val certificate: X509Certificate,
) : X509ExtendedKeyManager() {
    override fun chooseClientAlias(keyType: Array<out String>?, issuers: Array<out Principal>?, socket: Socket?) =
        alias

    override fun chooseEngineClientAlias(
        keyType: Array<out String>?,
        issuers: Array<out Principal>?,
        engine: SSLEngine?,
    ) = alias

    override fun getClientAliases(keyType: String?, issuers: Array<out Principal>?): Array<String> = arrayOf(alias)

    override fun getCertificateChain(alias: String?): Array<X509Certificate> = arrayOf(certificate)

    override fun getPrivateKey(alias: String?): PrivateKey = key

    override fun getServerAliases(keyType: String?, issuers: Array<out Principal>?): Array<String>? = null

    override fun chooseServerAlias(keyType: String?, issuers: Array<out Principal>?, socket: Socket?): String? = null
}
