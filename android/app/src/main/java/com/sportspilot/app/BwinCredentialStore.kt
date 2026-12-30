package com.sportspilot.app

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

data class BwinCredentials(
    val accessId: String,
    val accessIdToken: String
)

object BwinCredentialStore {
    private const val PREFS = "sportspilot_bwin_secure"
    private const val KEY_ALIAS = "sportspilot_bwin_credentials_v1"
    private const val IV_KEY = "credentials_iv"
    private const val DATA_KEY = "credentials_ciphertext"
    private const val APPROVED_KEY = "entain_approval_confirmed"

    private fun preferences(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun key(): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val existing = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing

        val generator = KeyGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_AES,
            "AndroidKeyStore"
        )
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build()
        )
        return generator.generateKey()
    }

    fun save(context: Context, credentials: BwinCredentials) {
        require(credentials.accessId.isNotBlank() && credentials.accessIdToken.isNotBlank()) {
            "Bwin credentials cannot be empty"
        }
        try {
            val payload = JSONObject()
                .put("accessId", credentials.accessId)
                .put("accessIdToken", credentials.accessIdToken)
                .toString()
                .toByteArray(Charsets.UTF_8)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key())
            val encrypted = cipher.doFinal(payload)
            preferences(context).edit()
                .putString(IV_KEY, Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
                .putString(DATA_KEY, Base64.encodeToString(encrypted, Base64.NO_WRAP))
                .apply()
        } catch (error: Exception) {
            throw IllegalStateException("Unable to securely store Bwin credentials", error)
        }
    }

    fun load(context: Context): BwinCredentials? {
        val prefs = preferences(context)
        val ivValue = prefs.getString(IV_KEY, null) ?: return null
        val dataValue = prefs.getString(DATA_KEY, null) ?: return null
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(
                Cipher.DECRYPT_MODE,
                key(),
                GCMParameterSpec(128, Base64.decode(ivValue, Base64.NO_WRAP))
            )
            val cleartext = cipher.doFinal(Base64.decode(dataValue, Base64.NO_WRAP))
            val payload = JSONObject(String(cleartext, Charsets.UTF_8))
            BwinCredentials(
                accessId = payload.getString("accessId"),
                accessIdToken = payload.getString("accessIdToken")
            )
        } catch (error: Exception) {
            throw IllegalStateException("Unable to decrypt stored Bwin credentials", error)
        }
    }

    fun setEntainApprovalConfirmed(context: Context, confirmed: Boolean) {
        preferences(context).edit().putBoolean(APPROVED_KEY, confirmed).apply()
    }

    fun isEntainApprovalConfirmed(context: Context): Boolean =
        preferences(context).getBoolean(APPROVED_KEY, false)

    fun clear(context: Context) {
        preferences(context).edit()
            .remove(IV_KEY)
            .remove(DATA_KEY)
            .remove(APPROVED_KEY)
            .apply()
    }
}
