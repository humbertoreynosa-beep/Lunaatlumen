package com.example.data.ai.provider

import android.content.Context
import android.util.Base64
import org.json.JSONObject
import java.io.File
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Encrypts the endpoint API key at rest. Swappable so JVM tests can run without the Android keystore. */
interface ByoSecretCodec {
    /** Returns an opaque string safe to persist, or "" when the secret could not be protected (never plaintext). */
    fun encrypt(plain: String): String
    fun decrypt(stored: String?): String
}

/** AES-256-GCM with a non-exportable AndroidKeyStore key. Falls back to process memory only, never to disk. */
object AndroidKeystoreSecretCodec : ByoSecretCodec {
    private const val PROVIDER = "AndroidKeyStore"
    private const val ALIAS = "luna_byo_model_key_v1"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val PREFIX = "bmv1:"

    @Volatile private var memoryOnly: String = ""

    override fun encrypt(plain: String): String {
        val clean = plain.trim()
        memoryOnly = clean
        if (clean.isEmpty()) return ""
        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, key(create = true)!!)
            val enc = cipher.doFinal(clean.toByteArray(StandardCharsets.UTF_8))
            PREFIX + Base64.encodeToString(cipher.iv, Base64.NO_WRAP) + ":" + Base64.encodeToString(enc, Base64.NO_WRAP)
        } catch (_: Exception) {
            ""
        }
    }

    override fun decrypt(stored: String?): String {
        if (stored.isNullOrBlank() || !stored.startsWith(PREFIX)) return memoryOnly
        val parts = stored.removePrefix(PREFIX).split(':', limit = 2)
        if (parts.size != 2) return memoryOnly
        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(
                Cipher.DECRYPT_MODE,
                key(create = false) ?: return memoryOnly,
                GCMParameterSpec(128, Base64.decode(parts[0], Base64.NO_WRAP))
            )
            String(cipher.doFinal(Base64.decode(parts[1], Base64.NO_WRAP)), StandardCharsets.UTF_8)
        } catch (_: Exception) {
            memoryOnly
        }
    }

    private fun key(create: Boolean): SecretKey? {
        val ks = KeyStore.getInstance(PROVIDER).apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        if (!create) return null
        val gen = KeyGenerator.getInstance(android.security.keystore.KeyProperties.KEY_ALGORITHM_AES, PROVIDER)
        gen.init(
            android.security.keystore.KeyGenParameterSpec.Builder(
                ALIAS,
                android.security.keystore.KeyProperties.PURPOSE_ENCRYPT or android.security.keystore.KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(android.security.keystore.KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(android.security.keystore.KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return gen.generateKey()
    }
}

/**
 * Persists the user's custom model endpoint at `filesDir/luna_models/provider.json`.
 * The API key is stored encrypted (`api_key_enc`); everything else is plain JSON so the file can be
 * inspected or provisioned by hand (a plain `api_key` field is also accepted on read, for provisioning).
 */
class ByoModelConfigStore(
    private val file: File,
    private val codec: ByoSecretCodec = AndroidKeystoreSecretCodec
) {
    @Volatile private var cachedStamp: Long = Long.MIN_VALUE
    @Volatile private var cached: ByoModelConfig? = null

    fun load(): ByoModelConfig? {
        if (!file.isFile) {
            cachedStamp = Long.MIN_VALUE
            cached = null
            return null
        }
        val stamp = file.lastModified() xor (file.length() shl 20)
        if (stamp == cachedStamp) return cached
        val parsed = runCatching {
            val text = file.readText(StandardCharsets.UTF_8)
            val root = JSONObject(text)
            val key = root.optString("api_key", "").ifBlank { codec.decrypt(root.optString("api_key_enc", "")) }
            ByoModelConfig.fromJson(root.put("api_key", key).toString())
        }.getOrNull()
        cachedStamp = stamp
        cached = parsed
        return parsed
    }

    fun save(config: ByoModelConfig) {
        require(config.isUsable) { "Endpoint URL and model name are required." }
        file.parentFile?.mkdirs()
        val root = JSONObject(config.toJson(includeKey = false))
        val enc = codec.encrypt(config.apiKey)
        if (enc.isNotBlank()) root.put("api_key_enc", enc)
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(root.toString(2), StandardCharsets.UTF_8)
        if (!tmp.renameTo(file)) {
            file.delete()
            check(tmp.renameTo(file)) { "Could not write model endpoint settings." }
        }
        cachedStamp = Long.MIN_VALUE
    }

    fun clear() {
        file.delete()
        codec.encrypt("")
        cachedStamp = Long.MIN_VALUE
        cached = null
    }

    companion object {
        fun forContext(context: Context): ByoModelConfigStore =
            ByoModelConfigStore(File(context.applicationContext.filesDir, "luna_models/provider.json"))
    }
}
