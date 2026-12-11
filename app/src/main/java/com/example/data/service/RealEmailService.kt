package com.example.data.service

import com.example.data.model.MailFolder
import com.example.data.model.MailMessage
import com.example.domain.LumenDefaults
import com.example.domain.LumenPackage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI
import java.net.URL
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

sealed interface RealEmailSendResult {
    data class Sent(
        val messageId: String,
        val fromEmail: String,
        val toEmail: String,
        val providerLabel: String,
        val replyToEmail: String?
    ) : RealEmailSendResult

    data class Failed(
        val errorMessage: String,
        val providerLabel: String
    ) : RealEmailSendResult
}

sealed interface MailConnectionTestResult {
    data class Success(val detail: String) : MailConnectionTestResult
    data class Failure(val errorMessage: String) : MailConnectionTestResult
}

sealed interface MailInboxSyncResult {
    data class Success(val messages: List<MailMessage>, val sourceLabel: String) : MailInboxSyncResult
    data class Failure(val errorMessage: String) : MailInboxSyncResult
}

interface RealEmailService {
    suspend fun sendEmail(
        config: MailTransportConfig,
        toEmail: String,
        subject: String,
        body: String,
        lumenIdentityEmail: String
    ): RealEmailSendResult

    suspend fun testConnection(config: MailTransportConfig): MailConnectionTestResult

    suspend fun fetchRecentInbox(
        config: MailTransportConfig,
        ownerUid: String,
        maxMessages: Int = 15
    ): MailInboxSyncResult
}

class RealSmtpAndRelayEmailService(
    private val sslSocketFactoryProvider: () -> SSLSocketFactory = { SSLSocketFactory.getDefault() as SSLSocketFactory },
    private val plainSocketFactoryProvider: () -> Socket = { Socket() },
    private val connectTimeoutMs: Int = 15_000,
    private val readTimeoutMs: Int = 20_000,
    private val tlsSessionVerifier: (String, javax.net.ssl.SSLSession) -> Boolean = { host, session ->
        HttpsURLConnection.getDefaultHostnameVerifier().verify(host, session)
    }
) : RealEmailService {

    override suspend fun sendEmail(
        config: MailTransportConfig,
        toEmail: String,
        subject: String,
        body: String,
        lumenIdentityEmail: String
    ): RealEmailSendResult = withContext(Dispatchers.IO) {
        val cleanTo = sanitizeHeaderToken(toEmail)
        val cleanFrom = sanitizeHeaderToken(config.fromEmail)
        val cleanFromName = sanitizeHeaderText(config.fromName).take(80)
        val cleanSubject = sanitizeHeaderText(subject).ifEmpty { "(no subject)" }.take(300)
        val replyTo = computeReplyTo(config, lumenIdentityEmail, cleanFrom)
        val providerLabel = config.redactedSummary().providerDisplayName

        if (!LumenDefaults.isValidExternalEmail(cleanTo)) {
            return@withContext RealEmailSendResult.Failed("Invalid recipient email address.", providerLabel)
        }
        if (!config.isConfigured || !LumenDefaults.isValidExternalEmail(cleanFrom)) {
            return@withContext RealEmailSendResult.Failed(
                "Outgoing mail server is not configured yet.",
                providerLabel
            )
        }

        if (config.preset.usesHttpsRelay) {
            sendViaHttpsRelay(
                config = config,
                fromEmail = cleanFrom,
                fromName = cleanFromName,
                replyTo = replyTo,
                toEmail = cleanTo,
                subject = cleanSubject,
                body = body,
                providerLabel = providerLabel
            )
        } else {
            sendViaSmtp(
                config = config,
                fromEmail = cleanFrom,
                fromName = cleanFromName,
                replyTo = replyTo,
                toEmail = cleanTo,
                subject = cleanSubject,
                body = body,
                providerLabel = providerLabel
            )
        }
    }

    override suspend fun testConnection(config: MailTransportConfig): MailConnectionTestResult =
        withContext(Dispatchers.IO) {
            if (!config.isValidSenderEmail) {
                return@withContext MailConnectionTestResult.Failure("Enter a valid sender email address first.")
            }
            if (config.secret.isBlank()) {
                return@withContext MailConnectionTestResult.Failure("Enter your SMTP password, App Password, or API key.")
            }
            if (config.preset.usesHttpsRelay) {
                val urlValidation = validateHttpsRelayUrl(config.relayUrl)
                return@withContext if (urlValidation == null) {
                    MailConnectionTestResult.Success("Relay endpoint URL & credentials validated locally. Ready to send via ${config.preset.label}.")
                } else {
                    MailConnectionTestResult.Failure(urlValidation)
                }
            }

            val host = sanitizeHost(config.smtpHost)
            if (host.isEmpty() || config.smtpPort !in 1..65535) {
                return@withContext MailConnectionTestResult.Failure("Enter a valid SMTP host and port.")
            }
            val hostErr = validatePublicMailHost(host)
            if (hostErr != null) {
                return@withContext MailConnectionTestResult.Failure(hostErr)
            }
            var socket: Socket? = null
            try {
                val conn = openSmtpSession(host, config.smtpPort, config.securityMode, config.username, config.secret)
                socket = conn.socket
                conn.writer.sendCommand("QUIT")
                readSmtpReply(conn.reader)
                MailConnectionTestResult.Success("Authenticated cleanly with $host:${config.smtpPort} (${config.securityMode.label}).")
            } catch (e: Exception) {
                MailConnectionTestResult.Failure(friendlySmtpError(e, config.fromEmail, host))
            } finally {
                runCatching { socket?.close() }
            }
        }

    override suspend fun fetchRecentInbox(
        config: MailTransportConfig,
        ownerUid: String,
        maxMessages: Int
    ): MailInboxSyncResult = withContext(Dispatchers.IO) {
        if (!config.canSyncInbox) {
            return@withContext MailInboxSyncResult.Failure("Enable IMAP Inbox sync and set IMAP host & credentials first.")
        }
        val host = sanitizeHost(config.imapHost)
        val hostErr = validatePublicMailHost(host)
        if (hostErr != null) {
            return@withContext MailInboxSyncResult.Failure(hostErr)
        }
        val limit = maxMessages.coerceIn(1, 30)
        var sslSocket: SSLSocket? = null
        try {
            sslSocket = openVerifiedTlsSocket(host, config.imapPort)
            val input = BufferedInputStream(sslSocket.inputStream)
            val output = BufferedOutputStream(sslSocket.outputStream)
            val imap = ImapTransport(input, output)

            val greeting = imap.readGreeting()
            if (!greeting.contains("OK", ignoreCase = true) && !greeting.contains("PREAUTH", ignoreCase = true)) {
                return@withContext MailInboxSyncResult.Failure("IMAP server did not greet cleanly: ${greeting.take(120)}")
            }

            val loginResp = imap.command(
                "A001",
                "LOGIN ${quoteImapString(config.username.trim())} ${quoteImapString(config.secret)}"
            )
            if (!loginResp.ok) {
                return@withContext MailInboxSyncResult.Failure(
                    "IMAP authentication failed: ${loginResp.statusLine.take(140)}"
                )
            }

            val examineResp = imap.command("A002", "EXAMINE INBOX")
            if (!examineResp.ok) {
                return@withContext MailInboxSyncResult.Failure("Could not open INBOX: ${examineResp.statusLine}")
            }

            val searchResp = imap.command("A003", "SEARCH ALL")
            if (!searchResp.ok) {
                return@withContext MailInboxSyncResult.Failure("IMAP SEARCH failed: ${searchResp.statusLine}")
            }
            val seqNums = extractImapSearchNumbers(searchResp.untaggedLines).takeLast(limit).reversed()
            val out = ArrayList<MailMessage>(seqNums.size)
            seqNums.forEachIndexed { idx, seq ->
                val tag = "F${100 + idx}"
                val fetchResp = imap.command(
                    tag,
                    "FETCH $seq (BODY.PEEK[HEADER.FIELDS (FROM TO SUBJECT DATE MESSAGE-ID)] BODY.PEEK[TEXT])"
                )
                if (fetchResp.ok && fetchResp.literals.isNotEmpty()) {
                    parseImapFetchedMessage(
                        sequenceNum = seq,
                        literals = fetchResp.literals,
                        fallbackToEmail = config.fromEmail.trim(),
                        ownerUid = ownerUid
                    )?.let(out::add)
                }
            }
            runCatching { imap.command("A999", "LOGOUT") }
            MailInboxSyncResult.Success(messages = out, sourceLabel = host)
        } catch (e: Exception) {
            MailInboxSyncResult.Failure(friendlyImapError(e, host))
        } finally {
            runCatching { sslSocket?.close() }
        }
    }

    private fun sendViaHttpsRelay(
        config: MailTransportConfig,
        fromEmail: String,
        fromName: String,
        replyTo: String?,
        toEmail: String,
        subject: String,
        body: String,
        providerLabel: String
    ): RealEmailSendResult {
        val urlErr = validateHttpsRelayUrl(config.relayUrl)
        if (urlErr != null) {
            return RealEmailSendResult.Failed(urlErr, providerLabel)
        }
        val cleanRelayUrl = config.relayUrl.trim()
        var conn: HttpURLConnection? = null
        return try {
            val url = URL(cleanRelayUrl)
            conn = (url.openConnection() as HttpsURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = connectTimeoutMs
                readTimeout = readTimeoutMs
                doOutput = true
                instanceFollowRedirects = false
                setRequestProperty("Authorization", "Bearer ${config.secret.trim()}")
                setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                setRequestProperty("Accept", "application/json")
            }

            val formattedFrom = if (fromName.isNotBlank()) "$fromName <$fromEmail>" else fromEmail
            val payload = JSONObject().apply {
                put("from", formattedFrom)
                put("to", JSONArray().put(toEmail))
                if (replyTo != null) {
                    put("reply_to", replyTo)
                }
                put("subject", subject)
                put("text", body)
                if (config.preset == MailProviderPreset.CUSTOM_HTTPS_RELAY) {
                    put("fromEmail", fromEmail)
                    if (fromName.isNotBlank()) put("fromName", fromName)
                    put("toEmail", toEmail)
                }
            }.toString()

            conn.outputStream.use { os ->
                os.write(payload.toByteArray(StandardCharsets.UTF_8))
                os.flush()
            }

            val status = conn.responseCode
            val stream = if (status in 200..299) conn.inputStream else conn.errorStream
            val respText = stream?.bufferedReader(StandardCharsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (status in 200..299) {
                val msgId = runCatching { JSONObject(respText).optString("id") }.getOrDefault("")
                    .ifBlank { UUID.randomUUID().toString() }
                RealEmailSendResult.Sent(
                    messageId = msgId,
                    fromEmail = fromEmail,
                    toEmail = toEmail,
                    providerLabel = providerLabel,
                    replyToEmail = replyTo
                )
            } else {
                val parsedErr = runCatching {
                    val obj = JSONObject(respText)
                    obj.optString("message").ifBlank { obj.optString("error") }
                }.getOrDefault("").ifBlank { respText.take(180) }
                RealEmailSendResult.Failed(
                    "Mail relay returned HTTP $status${if (parsedErr.isNotBlank()) ": $parsedErr" else ""}",
                    providerLabel
                )
            }
        } catch (e: Exception) {
            RealEmailSendResult.Failed(
                e.localizedMessage ?: "HTTPS mail relay request failed.",
                providerLabel
            )
        } finally {
            runCatching { conn?.disconnect() }
        }
    }

    private fun sendViaSmtp(
        config: MailTransportConfig,
        fromEmail: String,
        fromName: String,
        replyTo: String?,
        toEmail: String,
        subject: String,
        body: String,
        providerLabel: String
    ): RealEmailSendResult {
        val host = sanitizeHost(config.smtpHost)
        val hostErr = validatePublicMailHost(host)
        if (hostErr != null) {
            return RealEmailSendResult.Failed(hostErr, providerLabel)
        }
        var socket: Socket? = null
        return try {
            val conn = openSmtpSession(host, config.smtpPort, config.securityMode, config.username, config.secret)
            socket = conn.socket

            conn.writer.sendCommand("MAIL FROM:<$fromEmail>")
            val mailFromReply = readSmtpReply(conn.reader)
            if (mailFromReply.code !in 200..299) {
                return RealEmailSendResult.Failed(
                    "SMTP rejected sender $fromEmail (${mailFromReply.code} ${mailFromReply.message}). " +
                        "Make sure your SMTP server allows sending from $fromEmail.",
                    providerLabel
                )
            }

            conn.writer.sendCommand("RCPT TO:<$toEmail>")
            val rcptReply = readSmtpReply(conn.reader)
            if (rcptReply.code !in 200..299) {
                return RealEmailSendResult.Failed(
                    "SMTP rejected recipient $toEmail (${rcptReply.code} ${rcptReply.message}).",
                    providerLabel
                )
            }

            conn.writer.sendCommand("DATA")
            val dataReply = readSmtpReply(conn.reader)
            if (dataReply.code != 354) {
                return RealEmailSendResult.Failed(
                    "SMTP did not accept message payload (${dataReply.code} ${dataReply.message}).",
                    providerLabel
                )
            }

            val messageId = "<${UUID.randomUUID()}@${fromEmail.substringAfter('@', "lumen.app")}>"
            val rfc2822 = buildRfc2822Message(
                fromEmail = fromEmail,
                fromName = fromName,
                replyToEmail = replyTo,
                toEmail = toEmail,
                subject = subject,
                body = body,
                messageIdHeader = messageId
            )
            conn.writer.writeRawMessageData(rfc2822)
            val sendReply = readSmtpReply(conn.reader)
            if (sendReply.code !in 200..299) {
                return RealEmailSendResult.Failed(
                    "SMTP failed to accept email (${sendReply.code} ${sendReply.message}).",
                    providerLabel
                )
            }

            runCatching {
                conn.writer.sendCommand("QUIT")
                readSmtpReply(conn.reader)
            }

            RealEmailSendResult.Sent(
                messageId = messageId,
                fromEmail = fromEmail,
                toEmail = toEmail,
                providerLabel = providerLabel,
                replyToEmail = replyTo
            )
        } catch (e: Exception) {
            RealEmailSendResult.Failed(
                friendlySmtpError(e, fromEmail, host),
                providerLabel
            )
        } finally {
            runCatching { socket?.close() }
        }
    }

    private data class SmtpSession(
        val socket: Socket,
        val reader: CrlfLineReader,
        val writer: SmtpLineWriter
    )

    private fun openSmtpSession(
        host: String,
        port: Int,
        securityMode: SmtpSecurityMode,
        rawUsername: String,
        secret: String
    ): SmtpSession {
        val username = sanitizeHeaderToken(rawUsername)
        val socket: Socket = if (securityMode == SmtpSecurityMode.IMPLICIT_TLS) {
            openVerifiedTlsSocket(host, port)
        } else {
            plainSocketFactoryProvider().apply {
                soTimeout = readTimeoutMs
                connect(InetSocketAddress(host, port), connectTimeoutMs)
            }
        }

        var activeSocket = socket
        var reader = CrlfLineReader(BufferedInputStream(activeSocket.getInputStream()))
        var writer = SmtpLineWriter(BufferedOutputStream(activeSocket.getOutputStream()))

        val greeting = readSmtpReply(reader)
        if (greeting.code !in 200..299) {
            throw IllegalStateException("SMTP greeting error ${greeting.code}: ${greeting.message}")
        }

        writer.sendCommand("EHLO lumen.app")
        var ehloReply = readSmtpReply(reader)
        if (ehloReply.code !in 200..299) {
            throw IllegalStateException("SMTP EHLO error ${ehloReply.code}: ${ehloReply.message}")
        }

        if (securityMode == SmtpSecurityMode.STARTTLS) {
            val hasStartTls = ehloReply.lines.any { it.contains("STARTTLS", ignoreCase = true) }
            if (!hasStartTls) {
                throw IllegalStateException("Server $host:$port does not advertise STARTTLS.")
            }
            writer.sendCommand("STARTTLS")
            val startTlsReply = readSmtpReply(reader)
            if (startTlsReply.code != 220) {
                throw IllegalStateException("STARTTLS rejected (${startTlsReply.code}): ${startTlsReply.message}")
            }
            val upgraded = sslSocketFactoryProvider().createSocket(activeSocket, host, port, true) as SSLSocket
            verifyTlsSocket(upgraded, host)
            activeSocket = upgraded
            reader = CrlfLineReader(BufferedInputStream(activeSocket.getInputStream()))
            writer = SmtpLineWriter(BufferedOutputStream(activeSocket.getOutputStream()))

            writer.sendCommand("EHLO lumen.app")
            ehloReply = readSmtpReply(reader)
            if (ehloReply.code !in 200..299) {
                throw IllegalStateException("Post-TLS EHLO failed (${ehloReply.code}): ${ehloReply.message}")
            }
        }

        val authCaps = ehloReply.lines
            .firstOrNull { it.uppercase(Locale.US).startsWith("AUTH") }
            ?.uppercase(Locale.US)
            .orEmpty()

        if (authCaps.contains("PLAIN")) {
            val plainPayload = "\u0000$username\u0000$secret".toByteArray(StandardCharsets.UTF_8)
            writer.sendCommand("AUTH PLAIN ${Base64Compat.encode(plainPayload)}")
            val authReply = readSmtpReply(reader)
            if (authReply.code != 235) {
                throw SmtpAuthException(authReply.code, authReply.message)
            }
        } else {
            writer.sendCommand("AUTH LOGIN")
            val userPrompt = readSmtpReply(reader)
            if (userPrompt.code != 334) {
                throw SmtpAuthException(userPrompt.code, userPrompt.message)
            }
            writer.sendCommand(Base64Compat.encode(username.toByteArray(StandardCharsets.UTF_8)))
            val passPrompt = readSmtpReply(reader)
            if (passPrompt.code != 334) {
                throw SmtpAuthException(passPrompt.code, passPrompt.message)
            }
            writer.sendCommand(Base64Compat.encode(secret.toByteArray(StandardCharsets.UTF_8)))
            val authReply = readSmtpReply(reader)
            if (authReply.code != 235) {
                throw SmtpAuthException(authReply.code, authReply.message)
            }
        }

        return SmtpSession(activeSocket, reader, writer)
    }

    private fun openVerifiedTlsSocket(host: String, port: Int): SSLSocket {
        val raw = sslSocketFactoryProvider().createSocket() as SSLSocket
        raw.soTimeout = readTimeoutMs
        raw.connect(InetSocketAddress(host, port), connectTimeoutMs)
        verifyTlsSocket(raw, host)
        return raw
    }

    private fun verifyTlsSocket(sslSocket: SSLSocket, host: String) {
        val params = sslSocket.sslParameters
        params.endpointIdentificationAlgorithm = "HTTPS"
        sslSocket.sslParameters = params
        sslSocket.startHandshake()
        val verified = tlsSessionVerifier(host, sslSocket.session)
        if (!verified) {
            runCatching { sslSocket.close() }
            throw SSLHandshakeException("TLS certificate hostname mismatch for $host")
        }
    }

    internal data class SmtpReply(val code: Int, val lines: List<String>) {
        val message: String get() = lines.lastOrNull().orEmpty()
    }

    private fun readSmtpReply(reader: CrlfLineReader): SmtpReply {
        val lines = mutableListOf<String>()
        var code = -1
        while (true) {
            val line = reader.readLine() ?: throw EOFException("SMTP connection closed unexpectedly.")
            if (line.length >= 3 && line.substring(0, 3).all { it.isDigit() }) {
                code = line.substring(0, 3).toInt()
                val text = if (line.length > 4) line.substring(4) else ""
                lines += text
                val sep = if (line.length > 3) line[3] else ' '
                if (sep != '-') break
            } else {
                lines += line
                break
            }
        }
        return SmtpReply(code, lines)
    }

    private class SmtpLineWriter(private val out: OutputStream) {
        fun sendCommand(line: String) {
            val clean = line.replace("\r", "").replace("\n", "")
            out.write((clean + "\r\n").toByteArray(StandardCharsets.UTF_8))
            out.flush()
        }

        fun writeRawMessageData(message: String) {
            val normalized = message.replace("\r\n", "\n").replace("\r", "\n")
            val sb = StringBuilder(normalized.length + 32)
            val splitLines = normalized.split('\n')
            splitLines.forEachIndexed { idx, line ->
                if (line.startsWith(".")) sb.append('.')
                sb.append(line)
                if (idx < splitLines.lastIndex) sb.append("\r\n")
            }
            if (!sb.endsWith("\r\n")) sb.append("\r\n")
            sb.append(".\r\n")
            out.write(sb.toString().toByteArray(StandardCharsets.UTF_8))
            out.flush()
        }
    }

    private class CrlfLineReader(private val input: BufferedInputStream) {
        fun readLine(): String? {
            val buffer = ByteArrayOutputStream()
            var sawAny = false
            while (true) {
                val b = input.read()
                if (b == -1) {
                    return if (sawAny) buffer.toString(StandardCharsets.UTF_8.name()) else null
                }
                sawAny = true
                if (b == '\n'.code) {
                    val bytes = buffer.toByteArray()
                    val len = if (bytes.isNotEmpty() && bytes.last() == '\r'.code.toByte()) bytes.size - 1 else bytes.size
                    return String(bytes, 0, len, StandardCharsets.UTF_8)
                }
                buffer.write(b)
            }
        }

        fun readExactBytes(count: Int): ByteArray {
            val out = ByteArray(count)
            var offset = 0
            while (offset < count) {
                val read = input.read(out, offset, count - offset)
                if (read == -1) break
                offset += read
            }
            return if (offset == count) out else out.copyOf(offset)
        }
    }

    private data class ImapCommandResult(
        val ok: Boolean,
        val statusLine: String,
        val untaggedLines: List<String>,
        val literals: List<String>
    )

    private class ImapTransport(
        rawIn: BufferedInputStream,
        private val out: BufferedOutputStream
    ) {
        private val reader = CrlfLineReader(rawIn)

        fun readGreeting(): String = reader.readLine().orEmpty()

        fun command(tag: String, cmd: String): ImapCommandResult {
            val safeCmd = cmd.replace("\r", "").replace("\n", "")
            out.write("$tag $safeCmd\r\n".toByteArray(StandardCharsets.UTF_8))
            out.flush()

            val untagged = mutableListOf<String>()
            val literals = mutableListOf<String>()
            val literalRegex = Regex("""\{(\d+)\}$""")

            while (true) {
                val line = reader.readLine()
                    ?: return ImapCommandResult(false, "Connection closed", untagged, literals)
                val litMatch = literalRegex.find(line)
                if (litMatch != null) {
                    val byteLen = litMatch.groupValues[1].toIntOrNull()?.coerceIn(0, 512_000) ?: 0
                    val bytes = reader.readExactBytes(byteLen)
                    literals += String(bytes, StandardCharsets.UTF_8)
                }
                if (line.startsWith("$tag ", ignoreCase = true)) {
                    val rest = line.substring(tag.length + 1)
                    val ok = rest.startsWith("OK", ignoreCase = true)
                    return ImapCommandResult(ok, rest, untagged, literals)
                } else {
                    untagged += line
                }
            }
        }
    }

    private class SmtpAuthException(val code: Int, message: String) :
        Exception("($code) $message")

    companion object {
        internal fun sanitizeHeaderToken(value: String): String =
            value.replace(Regex("""[\r\n\u0000]"""), "").trim()

        internal fun sanitizeHeaderText(value: String): String =
            value.replace(Regex("""[\r\n\u0000]+"""), " ").trim()

        internal fun sanitizeHost(value: String): String =
            value.replace(Regex("""[\r\n\u0000\s]"""), "").trim().lowercase(Locale.US)

        internal fun encodeMimeHeaderIfNeeded(value: String): String {
            val clean = sanitizeHeaderText(value)
            if (clean.all { it.code in 32..126 }) return clean
            val encoded = Base64Compat.encode(clean.toByteArray(StandardCharsets.UTF_8))
            return "=?UTF-8?B?$encoded?="
        }

        internal fun computeReplyTo(
            config: MailTransportConfig,
            lumenIdentityEmail: String,
            cleanFromEmail: String
        ): String? {
            if (!config.includeLumenReplyTo) return null
            val candidate = sanitizeHeaderToken(lumenIdentityEmail)
            if (!LumenDefaults.isValidExternalEmail(candidate)) return null
            return if (candidate.equals(cleanFromEmail, ignoreCase = true)) null else candidate
        }

        internal fun buildRfc2822Message(
            fromEmail: String,
            fromName: String,
            replyToEmail: String?,
            toEmail: String,
            subject: String,
            body: String,
            messageIdHeader: String,
            dateMillis: Long = System.currentTimeMillis()
        ): String {
            val cleanFrom = sanitizeHeaderToken(fromEmail)
            val cleanTo = sanitizeHeaderToken(toEmail)
            val cleanName = sanitizeHeaderText(fromName)
            val cleanReplyTo = replyToEmail?.let(::sanitizeHeaderToken)?.takeIf {
                it.isNotBlank() && !it.equals(cleanFrom, ignoreCase = true)
            }
            val dateFmt = SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss Z", Locale.US)
            val fromHeader = if (cleanName.isNotBlank()) {
                "${encodeMimeHeaderIfNeeded(cleanName)} <$cleanFrom>"
            } else {
                cleanFrom
            }
            val bodyBase64 = Base64Compat.encodeWrapped(body.toByteArray(StandardCharsets.UTF_8))
            return buildString {
                append("Date: ").append(dateFmt.format(Date(dateMillis))).append("\r\n")
                append("From: ").append(fromHeader).append("\r\n")
                if (cleanReplyTo != null) {
                    append("Reply-To: ").append(cleanReplyTo).append("\r\n")
                }
                append("To: ").append(cleanTo).append("\r\n")
                append("Subject: ").append(encodeMimeHeaderIfNeeded(subject)).append("\r\n")
                append("Message-ID: ").append(sanitizeHeaderToken(messageIdHeader)).append("\r\n")
                append("MIME-Version: 1.0\r\n")
                append("Content-Type: text/plain; charset=UTF-8\r\n")
                append("Content-Transfer-Encoding: base64\r\n")
                append("\r\n")
                append(bodyBase64)
            }
        }

        internal fun validateHttpsRelayUrl(rawUrl: String): String? {
            val trimmed = rawUrl.trim()
            val uri = try {
                URI(trimmed)
            } catch (_: Exception) {
                return "Relay URL is malformed."
            }
            if (!uri.scheme.equals("https", ignoreCase = true)) {
                return "Relay URL must use https:// for encrypted transport."
            }
            val host = uri.host?.trim().orEmpty()
            if (host.isEmpty()) return "Relay URL must include a valid domain host."
            return validatePublicMailHost(host)
        }

        internal fun validatePublicMailHost(host: String): String? {
            val clean = sanitizeHost(host)
            if (clean.isEmpty()) return "Mail server host cannot be empty."
            if (clean == "localhost" || clean.endsWith(".local") || clean.endsWith(".internal")) {
                return "Local or internal hosts ($clean) are blocked for external mail security."
            }
            val parsedIpLiteral = runCatching {
                if (clean.all { it.isDigit() || it == '.' } || clean.contains(':')) {
                    InetAddress.getByName(clean)
                } else {
                    null
                }
            }.getOrNull()
            if (parsedIpLiteral != null && isRestrictedIpAddress(parsedIpLiteral)) {
                return "Private, loopback, or link-local IP addresses are not permitted."
            }
            return null
        }

        private fun isRestrictedIpAddress(addr: InetAddress): Boolean {
            if (addr.isAnyLocalAddress || addr.isLoopbackAddress || addr.isLinkLocalAddress ||
                addr.isSiteLocalAddress || addr.isMulticastAddress
            ) {
                return true
            }
            val bytes = addr.address
            return when (addr) {
                is Inet4Address -> {
                    val b0 = bytes[0].toInt() and 0xFF
                    val b1 = bytes[1].toInt() and 0xFF
                    b0 == 0 ||
                        b0 == 10 ||
                        b0 == 127 ||
                        (b0 == 169 && b1 == 254) ||
                        (b0 == 172 && b1 in 16..31) ||
                        (b0 == 192 && b1 == 168) ||
                        (b0 == 100 && b1 in 64..127)
                }
                is Inet6Address -> {
                    val b0 = bytes[0].toInt() and 0xFF
                    (b0 and 0xFE) == 0xFC // fc00::/7 unique local
                }
                else -> true
            }
        }

        private fun quoteImapString(value: String): String {
            val clean = value.replace("\\", "\\\\").replace("\"", "\\\"").replace("\r", "").replace("\n", "")
            return "\"$clean\""
        }

        private fun extractImapSearchNumbers(lines: List<String>): List<Int> {
            val out = mutableListOf<Int>()
            lines.forEach { line ->
                if (line.startsWith("* SEARCH", ignoreCase = true)) {
                    line.removePrefix("* SEARCH").removePrefix("* search")
                        .trim()
                        .split(Regex("""\s+"""))
                        .mapNotNull { it.toIntOrNull() }
                        .forEach(out::add)
                }
            }
            return out
        }

        internal fun parseImapFetchedMessage(
            sequenceNum: Int,
            literals: List<String>,
            fallbackToEmail: String,
            ownerUid: String
        ): MailMessage? {
            val headerBlock = literals.getOrNull(0).orEmpty()
            val rawBody = literals.getOrNull(1).orEmpty()
            val headers = parseHeaderBlock(headerBlock)
            val subject = decodeMimeHeaderWords(headers["subject"].orEmpty()).ifBlank { "(no subject)" }.take(300)
            val from = decodeMimeHeaderWords(headers["from"].orEmpty()).ifBlank { "External Sender" }.take(200)
            val to = decodeMimeHeaderWords(headers["to"].orEmpty()).ifBlank { fallbackToEmail }.take(300)
            val msgId = headers["message-id"].orEmpty().trim()
            val stableSuffix = (msgId.ifBlank { "$from|$subject|${headers["date"].orEmpty()}|$sequenceNum" })
                .hashCode()
                .toUInt()
                .toString(16)
            val bodyPlain = cleanFetchedBodyText(rawBody).take(18_000)
            val parsedTime = parseRfc2822DateMs(headers["date"]) ?: System.currentTimeMillis()
            return MailMessage(
                id = "imap_$stableSuffix",
                folder = MailFolder.INBOX.wire,
                from = from,
                to = to,
                subject = subject,
                body = bodyPlain,
                unread = true,
                sample = false,
                starred = false,
                senderUid = ownerUid,
                recipientHandle = null,
                sentAtMs = parsedTime
            )
        }

        private fun parseHeaderBlock(block: String): Map<String, String> {
            val map = linkedMapOf<String, String>()
            var lastKey: String? = null
            block.replace("\r\n", "\n").split('\n').forEach { line ->
                if (line.startsWith(" ") || line.startsWith("\t")) {
                    if (lastKey != null) {
                        map[lastKey!!] = (map[lastKey] ?: "") + " " + line.trim()
                    }
                } else {
                    val colon = line.indexOf(':')
                    if (colon > 0) {
                        val key = line.substring(0, colon).trim().lowercase(Locale.US)
                        val value = line.substring(colon + 1).trim()
                        map[key] = value
                        lastKey = key
                    }
                }
            }
            return map
        }

        internal fun decodeMimeHeaderWords(raw: String): String {
            val encodedRegex = Regex("""=\?([^?]+)\?([BQ])\?([^?]*)\?=""", RegexOption.IGNORE_CASE)
            return encodedRegex.replace(raw) { match ->
                val charsetName = match.groupValues[1]
                val encoding = match.groupValues[2].uppercase(Locale.US)
                val data = match.groupValues[3]
                val charset = runCatching { java.nio.charset.Charset.forName(charsetName) }.getOrDefault(StandardCharsets.UTF_8)
                runCatching {
                    when (encoding) {
                        "B" -> String(Base64Compat.decode(data), charset)
                        "Q" -> String(decodeQuotedPrintableBytes(data.replace('_', ' ')), charset)
                        else -> match.value
                    }
                }.getOrDefault(match.value)
            }.trim()
        }

        private fun decodeQuotedPrintableBytes(input: String): ByteArray {
            val normalized = input.replace("=\r\n", "").replace("=\n", "")
            val out = ByteArrayOutputStream(normalized.length)
            var i = 0
            while (i < normalized.length) {
                val ch = normalized[i]
                if (ch == '=' && i + 2 < normalized.length) {
                    val hex = normalized.substring(i + 1, i + 3)
                    val byteVal = hex.toIntOrNull(16)
                    if (byteVal != null) {
                        out.write(byteVal)
                        i += 3
                        continue
                    }
                }
                out.write(ch.code and 0xFF)
                i++
            }
            return out.toByteArray()
        }

        private fun cleanFetchedBodyText(raw: String): String {
            var text = raw.replace("\r\n", "\n").trim()
            if (text.contains("=3D", ignoreCase = true) || text.contains("=\n")) {
                text = String(decodeQuotedPrintableBytes(text), StandardCharsets.UTF_8)
            }
            if (text.contains("<html", ignoreCase = true) || text.contains("<div", ignoreCase = true) ||
                text.contains("<p>", ignoreCase = true)
            ) {
                text = LumenPackage.htmlStripToPlain(text)
            }
            return text.trim()
        }

        private fun parseRfc2822DateMs(raw: String?): Long? {
            val trimmed = raw?.trim().orEmpty()
            if (trimmed.isEmpty()) return null
            val patterns = listOf(
                "EEE, dd MMM yyyy HH:mm:ss Z",
                "dd MMM yyyy HH:mm:ss Z",
                "EEE, dd MMM yyyy HH:mm Z"
            )
            patterns.forEach { p ->
                val parsed = runCatching {
                    SimpleDateFormat(p, Locale.US).parse(trimmed)?.time
                }.getOrNull()
                if (parsed != null) return parsed
            }
            return null
        }

        private fun friendlySmtpError(e: Exception, fromEmail: String, host: String): String {
            return when (e) {
                is SmtpAuthException -> {
                    if (e.code == 535 || e.code == 534) {
                        "Authentication rejected by $host (${e.code}). For Gmail or Yahoo, generate an App Password in account security settings."
                    } else {
                        "SMTP auth failed with $host: ${e.message}"
                    }
                }
                is SSLHandshakeException -> "TLS verification failed for $host (${e.localizedMessage ?: "certificate mismatch"})."
                else -> e.localizedMessage?.takeIf { it.isNotBlank() }
                    ?: "Could not send from $fromEmail via $host."
            }
        }

        private fun friendlyImapError(e: Exception, host: String): String {
            return when (e) {
                is SSLHandshakeException -> "IMAP TLS verification failed for $host."
                else -> e.localizedMessage?.takeIf { it.isNotBlank() } ?: "IMAP sync failed for $host."
            }
        }
    }
}
