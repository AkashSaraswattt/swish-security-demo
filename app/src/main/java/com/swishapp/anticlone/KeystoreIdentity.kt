package com.swishapp.anticlone

import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.Signature
import java.security.spec.ECGenParameterSpec

/**
 * Installation-specific identity: an EC P-256 key generated inside Android Keystore
 * (non-exportable, hardware-backed when available). The private key never leaves
 * the device, so copying the app's data directory to a clone does not copy the identity.
 */
object KeystoreIdentity {
    private const val ALIAS = "swish_install_identity_v1"
    private const val PROVIDER = "AndroidKeyStore"

    private fun ks(): KeyStore = KeyStore.getInstance(PROVIDER).apply { load(null) }

    fun exists(): Boolean = ks().containsAlias(ALIAS)

    /** Creates the key if absent. [attestationChallenge] = server nonce, so the chain is bound to this enrolment. */
    @Synchronized
    fun ensureKey(attestationChallenge: ByteArray?) {
        if (exists()) return
        try {
            generate(attestationChallenge, strongBox = Build.VERSION.SDK_INT >= 28)
        } catch (e: Exception) {
            // StrongBox unavailable on most devices -> fall back to TEE-backed key
            generate(attestationChallenge, strongBox = false)
        }
    }

    private fun generate(challenge: ByteArray?, strongBox: Boolean) {
        val b = KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_SIGN)
            .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
            .setDigests(KeyProperties.DIGEST_SHA256)
        if (challenge != null) b.setAttestationChallenge(challenge)
        if (strongBox && Build.VERSION.SDK_INT >= 28) b.setIsStrongBoxBacked(true)
        KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, PROVIDER).apply {
            initialize(b.build())
            generateKeyPair()
        }
    }

    /** Install ID = first 16 bytes of SHA-256(SPKI DER), hex: identical to what the server derives, so it needs no network. */
    fun installId(): String? = if (!exists()) null else
        java.security.MessageDigest.getInstance("SHA-256").digest(ks().getCertificate(ALIAS).publicKey.encoded).take(16).joinToString("") { "%02x".format(it) }

    /** Base64 X.509 SubjectPublicKeyInfo, as the backend expects. */
    fun publicKeyB64(): String =
        Base64.encodeToString(ks().getCertificate(ALIAS).publicKey.encoded, Base64.NO_WRAP)

    /** Attestation certificate chain (leaf first), base64 DER. Verified server-side in production. */
    fun attestationChain(): List<String> =
        ks().getCertificateChain(ALIAS)?.map { Base64.encodeToString(it.encoded, Base64.NO_WRAP) } ?: emptyList()

    /** SHA256withECDSA, ASN.1 DER output (matches Go ecdsa.VerifyASN1). */
    fun sign(message: ByteArray): String {
        val key = ks().getKey(ALIAS, null) as PrivateKey
        val sig = Signature.getInstance("SHA256withECDSA").run {
            initSign(key); update(message); sign()
        }
        return Base64.encodeToString(sig, Base64.NO_WRAP)
    }

    /** Deletes the identity (e.g. after an account-recovery migration away from this device). */
    fun reset() { if (exists()) ks().deleteEntry(ALIAS) }
}
