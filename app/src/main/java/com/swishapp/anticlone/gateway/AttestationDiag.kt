package com.swishapp.anticlone.gateway

import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.SecureRandom
import java.security.spec.ECGenParameterSpec

/**
 * Diagnostic: generates a FRESH throwaway EC key attested to a server challenge, returns its public key and
 * certificate chain (public data only), then deletes it. The installation identity key is never touched,
 * and no private key or device identifier (serial/IMEI/etc.) is read or sent.
 */
object AttestationDiag {
    class Evidence(val publicKeyB64: String, val chain: List<String>, val error: String?)

    fun collect(challenge: ByteArray): Evidence {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val alias = "anticlone_attest_diag_" + SecureRandom().nextLong().toULong().toString(16)
        try {
            val tries = if (Build.VERSION.SDK_INT >= 28) listOf(true, false) else listOf(false)
            var last: Exception? = null
            for (strongBox in tries) {
                try {
                    val b = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN)
                        .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
                        .setDigests(KeyProperties.DIGEST_SHA256)
                        .setAttestationChallenge(challenge)
                    if (strongBox) b.setIsStrongBoxBacked(true)
                    KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore").apply { initialize(b.build()); generateKeyPair() }
                    val chain = ks.getCertificateChain(alias)?.map { Base64.encodeToString(it.encoded, Base64.NO_WRAP) }.orEmpty()
                    val pub = Base64.encodeToString(ks.getCertificate(alias).publicKey.encoded, Base64.NO_WRAP)
                    return Evidence(pub, chain, null)
                } catch (e: Exception) { last = e; if (ks.containsAlias(alias)) ks.deleteEntry(alias) }
            }
            return Evidence("", emptyList(), last?.javaClass?.simpleName ?: "unknown")
        } finally { if (ks.containsAlias(alias)) ks.deleteEntry(alias) }
    }
}
