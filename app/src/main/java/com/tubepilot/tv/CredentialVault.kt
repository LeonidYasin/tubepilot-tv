package com.tubepilot.tv

import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.annotation.RequiresApi
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Hardware-backed Android Keystore (AES-256-GCM) credential vault for optional local
 * Google/YouTube autofill on Android TV devices lacking system Google Password Manager UI.
 * Never logs raw emails or passwords.
 */
class CredentialVault(context: Context) {

    data class SavedCredentials(
        val email: String,
        val password: String
    )

    companion object {
        private const val PREFS_NAME = "tubepilot_auth_vault"
        private const val KEY_PAYLOAD = "enc_cred_payload"
        private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
        private const val KEY_ALIAS = "tubepilot_auth_vault_v1"
        private const val GCM_IV_LEN = 12
        private const val GCM_TAG_BITS = 128

        fun maskEmail(raw: String): String {
            val clean = raw.trim()
            if (clean.isEmpty()) return ""
            val at = clean.indexOf('@')
            if (at <= 1) {
                return clean.take(1) + "***"
            }
            val local = clean.substring(0, at)
            val domain = clean.substring(at)
            val prefix = local.take(2)
            return "$prefix***$domain"
        }

        fun encodeRecord(email: String, password: String): String {
            val cleanEmail = email.trim()
            val cleanPass = password
            // Length-prefixed encoding avoids brittle delimiter/JSON-escaping bugs in pure JVM tests
            return "${cleanEmail.length}:$cleanEmail|${cleanPass.length}:$cleanPass"
        }

        fun decodeRecord(encoded: String): SavedCredentials? {
            if (encoded.isBlank()) return null
            val firstColon = encoded.indexOf(':')
            if (firstColon <= 0) return null
            val emailLen = encoded.substring(0, firstColon).toIntOrNull() ?: return null
            val emailStart = firstColon + 1
            val emailEnd = emailStart + emailLen
            if (emailLen < 0 || emailEnd >= encoded.length || encoded[emailEnd] != '|') return null
            val email = encoded.substring(emailStart, emailEnd)

            val secondColon = encoded.indexOf(':', emailEnd + 1)
            if (secondColon <= emailEnd + 1) return null
            val passLen = encoded.substring(emailEnd + 1, secondColon).toIntOrNull() ?: return null
            val passStart = secondColon + 1
            val passEnd = passStart + passLen
            if (passLen < 0 || passEnd != encoded.length) return null
            val pass = encoded.substring(passStart, passEnd)
            if (email.isBlank() && pass.isBlank()) return null
            return SavedCredentials(email = email, password = pass)
        }
    }

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun isSupported(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.M

    fun hasCredentials(): Boolean {
        if (!isSupported()) return false
        return !prefs.getString(KEY_PAYLOAD, null).isNullOrBlank()
    }

    /** Returns (hasEmail, hasPassword) without exposing any stored values. */
    fun statusFlags(): Pair<Boolean, Boolean> {
        val rec = load() ?: return false to false
        return rec.email.isNotBlank() to rec.password.isNotEmpty()
    }

    fun save(email: String, password: String): Boolean {
        if (!isSupported()) return false
        val cleanEmail = email.trim()
        val existing = load()
        val mergedEmail = cleanEmail.ifBlank { existing?.email.orEmpty() }
        val mergedPass = password.ifEmpty {
            if (existing != null && (cleanEmail.isBlank() || cleanEmail.equals(existing.email, ignoreCase = true))) {
                existing.password
            } else {
                ""
            }
        }
        if (mergedEmail.isBlank() && mergedPass.isBlank()) return false
        return runCatching {
            val plaintext = encodeRecord(mergedEmail, mergedPass).toByteArray(Charsets.UTF_8)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, getOrCreateSecretKey())
            val iv = cipher.iv
            val encrypted = cipher.doFinal(plaintext)
            val combined = ByteArray(iv.size + encrypted.size)
            System.arraycopy(iv, 0, combined, 0, iv.size)
            System.arraycopy(encrypted, 0, combined, iv.size, encrypted.size)
            val encoded = Base64.encodeToString(combined, Base64.NO_WRAP)
            prefs.edit().putString(KEY_PAYLOAD, encoded).apply()
            true
        }.getOrDefault(false)
    }

    fun load(): SavedCredentials? {
        if (!isSupported()) return null
        val b64 = prefs.getString(KEY_PAYLOAD, null)?.takeIf { it.isNotBlank() } ?: return null
        return runCatching {
            val combined = Base64.decode(b64, Base64.DEFAULT)
            if (combined.size <= GCM_IV_LEN) return null
            val iv = combined.copyOfRange(0, GCM_IV_LEN)
            val ciphertext = combined.copyOfRange(GCM_IV_LEN, combined.size)
            val key = getExistingSecretKey() ?: return null
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
            val plaintext = String(cipher.doFinal(ciphertext), Charsets.UTF_8)
            decodeRecord(plaintext)
        }.getOrNull()
    }

    fun clear() {
        prefs.edit().remove(KEY_PAYLOAD).apply()
    }

    @RequiresApi(Build.VERSION_CODES.M)
    private fun getExistingSecretKey(): SecretKey? {
        val ks = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        return ks.getKey(KEY_ALIAS, null) as? SecretKey
    }

    @RequiresApi(Build.VERSION_CODES.M)
    private fun getOrCreateSecretKey(): SecretKey {
        getExistingSecretKey()?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        gen.init(spec)
        return gen.generateKey()
    }
}

/**
 * In-memory handoff for ephemeral credentials received over LAN while switching from Leanback
 * into the temporary WebView Google Sign-In flow (never written to Intent extras or logs).
 */
object PendingAuthTransfer {
    @Volatile
    var credentials: CredentialVault.SavedCredentials? = null
        private set

    @Volatile
    var autoSubmitUntilMs: Long = 0L
        private set

    fun stage(email: String, password: String, autoSubmit: Boolean, ttlMs: Long = 120_000L) {
        credentials = CredentialVault.SavedCredentials(email.trim(), password)
        autoSubmitUntilMs = if (autoSubmit) System.currentTimeMillis() + ttlMs else 0L
    }

    fun consumeShouldAutoSubmit(): Boolean = System.currentTimeMillis() < autoSubmitUntilMs

    fun clear() {
        credentials = null
        autoSubmitUntilMs = 0L
    }
}
