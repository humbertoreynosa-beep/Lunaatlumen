package com.example.data.service

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import org.json.JSONObject
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

enum class SmtpSecurityMode(val label: String) {
    IMPLICIT_TLS("SSL / TLS (465)"),
    STARTTLS("STARTTLS (587)")
}

enum class MailProviderPreset(
    val label: String,
    val defaultSmtpHost: String,
    val defaultSmtpPort: Int,
    val defaultSecurity: SmtpSecurityMode,
    val defaultImapHost: String,
    val defaultImapPort: Int,
    val usesHttpsRelay: Boolean,
    val defaultRelayUrl: String,
    val supportsCustomFromDomain: Boolean
) {
    CUSTOM_DOMAIN_SMTP(
        label = "Custom / @lumen.com SMTP",
        defaultSmtpHost = "",
        defaultSmtpPort = 587,
        defaultSecurity = SmtpSecurityMode.STARTTLS,
        defaultImapHost = "",
        defaultImapPort = 993,
        usesHttpsRelay = false,
        defaultRelayUrl = "",
        supportsCustomFromDomain = true
    ),
    RESEND_API(
        label = "Resend HTTPS API",
        defaultSmtpHost = "",
        defaultSmtpPort = 443,
        defaultSecurity = SmtpSecurityMode.IMPLICIT_TLS,
        defaultImapHost = "",
        defaultImapPort = 993,
        usesHttpsRelay = true,
        defaultRelayUrl = "https://api.resend.com/emails",
        supportsCustomFromDomain = true
    ),
    BREVO_SMTP(
        label = "Brevo SMTP Relay",
        defaultSmtpHost = "smtp-relay.brevo.com",
        defaultSmtpPort = 587,
        defaultSecurity = SmtpSecurityMode.STARTTLS,
        defaultImapHost = "",
        defaultImapPort = 993,
        usesHttpsRelay = false,
        defaultRelayUrl = "",
        supportsCustomFromDomain = true
    ),
    GMAIL_SMTP(
        label = "Gmail SMTP",
        defaultSmtpHost = "smtp.gmail.com",
        defaultSmtpPort = 465,
        defaultSecurity = SmtpSecurityMode.IMPLICIT_TLS,
        defaultImapHost = "imap.gmail.com",
        defaultImapPort = 993,
        usesHttpsRelay = false,
        defaultRelayUrl = "",
        supportsCustomFromDomain = false
    ),
    YAHOO_SMTP(
        label = "Yahoo Mail SMTP",
        defaultSmtpHost = "smtp.mail.yahoo.com",
        defaultSmtpPort = 465,
        defaultSecurity = SmtpSecurityMode.IMPLICIT_TLS,
        defaultImapHost = "imap.mail.yahoo.com",
        defaultImapPort = 993,
        usesHttpsRelay = false,
        defaultRelayUrl = "",
        supportsCustomFromDomain = false
    ),
    OUTLOOK_SMTP(
        label = "Outlook / 365 SMTP",
        defaultSmtpHost = "smtp-mail.outlook.com",
        defaultSmtpPort = 587,
        defaultSecurity = SmtpSecurityMode.STARTTLS,
        defaultImapHost = "outlook.office365.com",
        defaultImapPort = 993,
        usesHttpsRelay = false,
        defaultRelayUrl = "",
        supportsCustomFromDomain = false
    ),
    CUSTOM_HTTPS_RELAY(
        label = "Custom HTTPS Relay",
        defaultSmtpHost = "",
        defaultSmtpPort = 443,
        defaultSecurity = SmtpSecurityMode.IMPLICIT_TLS,
        defaultImapHost = "",
        defaultImapPort = 993,
        usesHttpsRelay = true,
        defaultRelayUrl = "",
        supportsCustomFromDomain = true
    )
}

data class MailTransportConfig(
    val enabled: Boolean = false,
    val preset: MailProviderPreset = MailProviderPreset.CUSTOM_DOMAIN_SMTP,
    val fromEmail: String = "",
    val fromName: String = "",
    val includeLumenReplyTo: Boolean = true,
    val smtpHost: String = "",
    val smtpPort: Int = 587,
    val securityMode: SmtpSecurityMode = SmtpSecurityMode.STARTTLS,
    val username: String = "",
    val secret: String = "",
    val relayUrl: String = "",
    val imapEnabled: Boolean = false,
    val imapHost: String = "",
    val imapPort: Int = 993
) {
    val isValidSenderEmail: Boolean
        get() = fromEmail.trim().let {
            it.isNotEmpty() && it.length <= 254 && EMAIL_PATTERN.matches(it)
        }

    val isConfigured: Boolean
        get() {
            if (!enabled || !isValidSenderEmail || secret.isBlank()) return false
            return if (preset.usesHttpsRelay) {
                relayUrl.trim().startsWith("https://", ignoreCase = true)
            } else {
                smtpHost.trim().isNotEmpty() && smtpPort in 1..65535 && username.trim().isNotEmpty()
            }
        }

    val canSyncInbox: Boolean
        get() = enabled &&
            imapEnabled &&
            imapHost.trim().isNotEmpty() &&
            imapPort in 1..65535 &&
            username.trim().isNotEmpty() &&
            secret.isNotBlank()

    fun redactedSummary(): MailAccountSummary = MailAccountSummary(
        enabled = enabled,
        isConfigured = isConfigured,
        preset = preset,
        fromEmail = fromEmail.trim(),
        fromName = fromName.trim(),
        includeLumenReplyTo = includeLumenReplyTo,
        smtpHost = smtpHost.trim(),
        smtpPort = smtpPort,
        securityMode = securityMode,
        username = username.trim(),
        hasSavedSecret = secret.isNotBlank(),
        relayUrl = relayUrl.trim(),
        imapEnabled = imapEnabled,
        imapHost = imapHost.trim(),
        imapPort = imapPort,
        canSyncInbox = canSyncInbox
    )

    companion object {
        private val EMAIL_PATTERN = Regex("""^[A-Za-z0-9._%+\-]+@[A-Za-z0-9.\-]+\.[A-Za-z]{2,}$""")

        fun toMetadataJson(config: MailTransportConfig): String = JSONObject().apply {
            put("enabled", config.enabled)
            put("preset", config.preset.name)
            put("fromEmail", config.fromEmail.trim())
            put("fromName", config.fromName.trim())
            put("includeLumenReplyTo", config.includeLumenReplyTo)
            put("smtpHost", config.smtpHost.trim())
            put("smtpPort", config.smtpPort)
            put("securityMode", config.securityMode.name)
            put("username", config.username.trim())
            put("relayUrl", config.relayUrl.trim())
            put("imapEnabled", config.imapEnabled)
            put("imapHost", config.imapHost.trim())
            put("imapPort", config.imapPort)
        }.toString()

        fun fromMetadataJson(raw: String?, decryptedSecret: String): MailTransportConfig {
            if (raw.isNullOrBlank()) return MailTransportConfig()
            return try {
                val obj = JSONObject(raw)
                val presetName = obj.optString("preset", MailProviderPreset.CUSTOM_DOMAIN_SMTP.name)
                val preset = MailProviderPreset.entries.firstOrNull { it.name == presetName }
                    ?: MailProviderPreset.CUSTOM_DOMAIN_SMTP
                val secName = obj.optString("securityMode", preset.defaultSecurity.name)
                val sec = SmtpSecurityMode.entries.firstOrNull { it.name == secName } ?: preset.defaultSecurity
                MailTransportConfig(
                    enabled = obj.optBoolean("enabled", false),
                    preset = preset,
                    fromEmail = obj.optString("fromEmail", ""),
                    fromName = obj.optString("fromName", ""),
                    includeLumenReplyTo = obj.optBoolean("includeLumenReplyTo", true),
                    smtpHost = obj.optString("smtpHost", preset.defaultSmtpHost),
                    smtpPort = obj.optInt("smtpPort", preset.defaultSmtpPort),
                    securityMode = sec,
                    username = obj.optString("username", ""),
                    secret = decryptedSecret,
                    relayUrl = obj.optString("relayUrl", preset.defaultRelayUrl),
                    imapEnabled = obj.optBoolean("imapEnabled", false),
                    imapHost = obj.optString("imapHost", preset.defaultImapHost),
                    imapPort = obj.optInt("imapPort", preset.defaultImapPort)
                )
            } catch (_: Exception) {
                MailTransportConfig()
            }
        }
    }
}

data class MailAccountSummary(
    val enabled: Boolean = false,
    val isConfigured: Boolean = false,
    val preset: MailProviderPreset = MailProviderPreset.CUSTOM_DOMAIN_SMTP,
    val fromEmail: String = "",
    val fromName: String = "",
    val includeLumenReplyTo: Boolean = true,
    val smtpHost: String = "",
    val smtpPort: Int = 587,
    val securityMode: SmtpSecurityMode = SmtpSecurityMode.STARTTLS,
    val username: String = "",
    val hasSavedSecret: Boolean = false,
    val relayUrl: String = "",
    val imapEnabled: Boolean = false,
    val imapHost: String = "",
    val imapPort: Int = 993,
    val canSyncInbox: Boolean = false
) {
    val providerDisplayName: String
        get() = when {
            preset.usesHttpsRelay -> preset.label
            smtpHost.isNotBlank() -> smtpHost
            else -> preset.label
        }
}

object Base64Compat {
    private const val ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
    private val DECODE_TABLE = IntArray(256) { -1 }.apply {
        ALPHABET.forEachIndexed { idx, ch -> this[ch.code] = idx }
        this['-'.code] = 62
        this['_'.code] = 63
    }

    fun encode(bytes: ByteArray): String {
        if (bytes.isEmpty()) return ""
        val out = StringBuilder(((bytes.size + 2) / 3) * 4)
        var i = 0
        while (i < bytes.size) {
            val b0 = bytes[i].toInt() and 0xFF
            val hasB1 = i + 1 < bytes.size
            val hasB2 = i + 2 < bytes.size
            val b1 = if (hasB1) bytes[i + 1].toInt() and 0xFF else 0
            val b2 = if (hasB2) bytes[i + 2].toInt() and 0xFF else 0
            out.append(ALPHABET[(b0 ushr 2) and 0x3F])
            out.append(ALPHABET[((b0 and 0x03) shl 4) or ((b1 ushr 4) and 0x0F)])
            out.append(if (hasB1) ALPHABET[((b1 and 0x0F) shl 2) or ((b2 ushr 6) and 0x03)] else '=')
            out.append(if (hasB2) ALPHABET[b2 and 0x3F] else '=')
            i += 3
        }
        return out.toString()
    }

    fun encodeWrapped(bytes: ByteArray, lineLength: Int = 76): String {
        val raw = encode(bytes)
        if (raw.length <= lineLength) return raw
        val out = StringBuilder(raw.length + (raw.length / lineLength) * 2)
        var idx = 0
        while (idx < raw.length) {
            val end = (idx + lineLength).coerceAtMost(raw.length)
            if (idx > 0) out.append("\r\n")
            out.append(raw, idx, end)
            idx = end
        }
        return out.toString()
    }

    fun decode(input: String): ByteArray {
        val clean = input.trim().filter { !it.isWhitespace() && it != '=' }
        if (clean.isEmpty()) return ByteArray(0)
        val out = ArrayList<Byte>((clean.length * 3) / 4)
        var buffer = 0
        var bits = 0
        for (ch in clean) {
            val code = ch.code
            val v = if (code < 256) DECODE_TABLE[code] else -1
            if (v < 0) continue
            buffer = (buffer shl 6) or v
            bits += 6
            if (bits >= 8) {
                bits -= 8
                out.add(((buffer ushr bits) and 0xFF).toByte())
            }
        }
        return out.toByteArray()
    }
}

/**
 * Encrypts user-provided SMTP passwords and relay tokens using Android Keystore AES/GCM
 * so credentials are never persisted in plaintext on disk.
 */
object MailCredentialCipher {
    private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
    private const val KEY_ALIAS = "lumen_mail_transport_key_v1"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val PREFIX = "v1:"
    private const val TAG_LENGTH_BITS = 128

    @Volatile
    private var inMemoryFallbackSecret: String = ""

    fun encryptForStorage(plaintext: String): String {
        if (plaintext.isBlank()) {
            inMemoryFallbackSecret = ""
            return ""
        }
        return try {
            val key = getOrCreateKey()
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, key)
            val iv = cipher.iv
            val encrypted = cipher.doFinal(plaintext.toByteArray(StandardCharsets.UTF_8))
            "$PREFIX${Base64Compat.encode(iv)}:${Base64Compat.encode(encrypted)}"
        } catch (_: Exception) {
            // In non-device JVM test environments without AndroidKeyStore, avoid writing plaintext to disk.
            inMemoryFallbackSecret = plaintext
            ""
        }
    }

    fun decryptFromStorage(stored: String?): String {
        if (stored.isNullOrBlank()) return inMemoryFallbackSecret
        if (!stored.startsWith(PREFIX)) return ""
        val parts = stored.removePrefix(PREFIX).split(':', limit = 2)
        if (parts.size != 2) return ""
        return try {
            val iv = Base64Compat.decode(parts[0])
            val payload = Base64Compat.decode(parts[1])
            val key = getExistingKey() ?: return ""
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_LENGTH_BITS, iv))
            String(cipher.doFinal(payload), StandardCharsets.UTF_8)
        } catch (_: Exception) {
            ""
        }
    }

    private fun getExistingKey(): SecretKey? {
        val ks = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        return ks.getKey(KEY_ALIAS, null) as? SecretKey
    }

    private fun getOrCreateKey(): SecretKey {
        val existing = getExistingKey()
        if (existing != null) return existing
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setRandomizedEncryptionRequired(true)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }
}
