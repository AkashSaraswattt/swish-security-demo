package com.swishapp.anticlone.gateway

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONObject
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Registration record persisted as AES-GCM ciphertext under a non-exportable Android Keystore key.
 * Tampered, copied-from-another-install or unreadable data decrypts to null (= "not registered").
 * It is a cache only: the server remains the authority and is asked on every launch.
 */
class SecureState(ctx: Context) {
    data class Record(val installId: String, val registeredAt: Long, val lastStatus: String)

    private val prefs = ctx.getSharedPreferences("anticlone_gateway", Context.MODE_PRIVATE)

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build())
        }.generateKey()
    }

    fun save(r: Record) {
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        c.updateAAD(AAD)
        val ct = c.doFinal(JSONObject().put("id", r.installId).put("at", r.registeredAt).put("st", r.lastStatus).toString().toByteArray())
        prefs.edit().putString("state", Base64.encodeToString(c.iv + ct, Base64.NO_WRAP)).apply()
    }

    fun load(): Record? = try {
        val raw = Base64.decode(prefs.getString("state", null) ?: return null, Base64.NO_WRAP)
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, raw, 0, 12)) }
        c.updateAAD(AAD)
        val j = JSONObject(String(c.doFinal(raw, 12, raw.size - 12)))
        Record(j.getString("id"), j.getLong("at"), j.getString("st"))
    } catch (_: Exception) { null }

    fun clear() { prefs.edit().remove("state").apply() }

    private companion object { const val ALIAS = "anticlone_gateway_state_v1"; val AAD = "anticlone-gateway-v1".toByteArray() }
}
