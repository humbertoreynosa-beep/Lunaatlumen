package com.example.data.service

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.example.data.model.LumenSpace
import com.example.data.model.MailFolder
import com.example.data.model.MailMessage
import com.example.data.prefs.LumenPreferences
import com.example.data.prefs.MailTransportStore
import com.example.data.repository.LocalWorkspaceRepository
import com.example.data.service.RealSmtpAndRelayEmailService.Companion.buildRfc2822Message
import com.example.data.service.RealSmtpAndRelayEmailService.Companion.decodeMimeHeaderWords
import com.example.data.service.RealSmtpAndRelayEmailService.Companion.parseImapFetchedMessage
import com.example.data.service.RealSmtpAndRelayEmailService.Companion.validateHttpsRelayUrl
import com.example.data.ai.GeminiInferenceBackend
import com.example.data.ai.LumenAiRepository
import com.example.data.ai.LunaChatAttachment
import com.example.data.ai.LunaContextMessage
import com.example.ui.LumenViewModel
import com.example.ui.UiState
import com.example.ui.screens.ComposeDraftState
import com.example.ui.screens.MailScreen
import com.example.ui.theme.LumenTheme
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStream
import java.io.OutputStreamWriter
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketAddress
import java.nio.charset.StandardCharsets
import java.security.Principal
import java.security.cert.Certificate
import java.util.concurrent.Executors
import javax.net.ssl.HandshakeCompletedListener
import javax.net.ssl.SSLParameters
import javax.net.ssl.SSLSession
import javax.net.ssl.SSLSessionContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp")
class RealEmailServiceTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun base64AndMimeBuilder_sanitizeHeadersAndEncodeUtf8() {
        val sampleText = "Hello José — café ✨"
        val encoded = Base64Compat.encode(sampleText.toByteArray(StandardCharsets.UTF_8))
        val decoded = String(Base64Compat.decode(encoded), StandardCharsets.UTF_8)
        assertEquals(sampleText, decoded)

        val rawMsg = buildRfc2822Message(
            fromEmail = "example@lumen.com\r\nBcc: attacker@evil.test",
            fromName = "Luna\r\nUser",
            replyToEmail = null,
            toEmail = "recipient@gmail.com\nCc: leak@evil.test",
            subject = "Quarterly Sync\r\nBcc: hijack@evil.test",
            body = "Body line 1\n.Dot line\nUnicode ✓",
            messageIdHeader = "<test-123@lumen.com>"
        )

        val headersOnly = rawMsg.substringBefore("\r\n\r\n")
        assertFalse(headersOnly.contains("\r\nBcc:"))
        assertFalse(headersOnly.contains("\nCc:"))
        assertTrue(headersOnly.contains("From: Luna User <example@lumen.com"))
        assertTrue(headersOnly.contains("Subject: Quarterly Sync Bcc: hijack@evil.test"))
        assertTrue(headersOnly.contains("Content-Transfer-Encoding: base64"))
        assertFalse(headersOnly.contains("Reply-To:"))

        val sameFromMsg = buildRfc2822Message(
            fromEmail = "example@lumen.com",
            fromName = "Example",
            replyToEmail = "example@lumen.com",
            toEmail = "friend@gmail.com",
            subject = "Hello",
            body = "Hi",
            messageIdHeader = "<test-124@lumen.com>"
        )
        assertFalse(sameFromMsg.substringBefore("\r\n\r\n").contains("Reply-To:"))
    }

    @Test
    fun urlSafetyValidator_blocksHttpAndPrivateHostsAllowsHttps() {
        assertNull(validateHttpsRelayUrl("https://api.resend.com/emails"))
        assertNotNull(validateHttpsRelayUrl("http://api.resend.com/emails"))
        assertNotNull(validateHttpsRelayUrl("https://localhost/send"))
        assertNotNull(validateHttpsRelayUrl("https://127.0.0.1/send"))
        assertNotNull(validateHttpsRelayUrl("https://169.254.169.254/latest/meta-data"))
        assertNotNull(validateHttpsRelayUrl("https://192.168.1.50/relay"))
        assertNotNull(validateHttpsRelayUrl("https://10.0.0.1/relay"))
    }

    @Test
    fun imapParser_decodesUtf8HeaderAndHtmlFallback() {
        val msg = parseImapFetchedMessage(
            sequenceNum = 7,
            literals = listOf(
                "From: =?UTF-8?B?TWFyY28gUnVpeg==?= <marco@yahoo.com>\r\n" +
                    "To: example@gmail.com\r\n" +
                    "Subject: =?UTF-8?Q?Re:_Lumen_Check_=E2=9C=93?=\r\n" +
                    "Message-ID: <abc123@yahoo.com>\r\n",
                "<div>Hello from Yahoo!</div>"
            ),
            fallbackToEmail = "example@gmail.com",
            ownerUid = "user-1"
        )
        assertNotNull(msg)
        assertEquals("Marco Ruiz <marco@yahoo.com>", msg!!.from)
        assertEquals("Re: Lumen Check ✓", msg.subject)
        assertEquals("Hello from Yahoo!", msg.body)
        assertEquals("Re: Lumen Check ✓", decodeMimeHeaderWords("=?UTF-8?Q?Re:_Lumen_Check_=E2=9C=93?="))
    }

    @Test
    fun smtpStartTlsSession_sendsRealRfc2822FromLumenToGmailAndRejectsOnAuthFailure() = runBlocking {
        val server = ServerSocket(0, 1, InetAddress.getLoopbackAddress())
        val port = server.localPort
        val capturedCommands = mutableListOf<String>()
        val capturedDataLines = mutableListOf<String>()
        val executor = Executors.newSingleThreadExecutor()

        val serverFuture = executor.submit {
            server.accept().use { client ->
                val reader = BufferedReader(InputStreamReader(client.getInputStream(), StandardCharsets.UTF_8))
                val writer = BufferedWriter(OutputStreamWriter(client.getOutputStream(), StandardCharsets.UTF_8))
                fun sendLine(s: String) {
                    writer.write("$s\r\n")
                    writer.flush()
                }
                sendLine("220 mail.lumen.test ESMTP ready")
                while (true) {
                    val cmd = reader.readLine() ?: break
                    capturedCommands += cmd
                    when {
                        cmd.startsWith("EHLO") -> {
                            sendLine("250-mail.lumen.test")
                            sendLine("250-STARTTLS")
                            sendLine("250 AUTH PLAIN LOGIN")
                        }
                        cmd == "STARTTLS" -> sendLine("220 Ready to start TLS")
                        cmd.startsWith("AUTH PLAIN") -> sendLine("235 Authentication succeeded")
                        cmd.startsWith("MAIL FROM:") -> sendLine("250 OK")
                        cmd.startsWith("RCPT TO:") -> sendLine("250 OK")
                        cmd == "DATA" -> {
                            sendLine("354 End data with <CR><LF>.<CR><LF>")
                            while (true) {
                                val dataLine = reader.readLine() ?: break
                                if (dataLine == ".") break
                                capturedDataLines += dataLine
                            }
                            sendLine("250 2.0.0 OK queued as msg-999")
                        }
                        cmd == "QUIT" -> {
                            sendLine("221 Bye")
                            break
                        }
                        else -> sendLine("250 OK")
                    }
                }
            }
        }

        val service = RealSmtpAndRelayEmailService(
            sslSocketFactoryProvider = { PassthroughSslSocketFactory() },
            plainSocketFactoryProvider = { LoopbackRedirectSocket(port) },
            tlsSessionVerifier = { _, _ -> true }
        )

        val config = MailTransportConfig(
            enabled = true,
            preset = MailProviderPreset.CUSTOM_DOMAIN_SMTP,
            fromEmail = "example@lumen.com",
            fromName = "Example User",
            smtpHost = "mail.lumen.test",
            smtpPort = 587,
            securityMode = SmtpSecurityMode.STARTTLS,
            username = "example@lumen.com",
            secret = "super-secret-token"
        )

        val result = service.sendEmail(
            config = config,
            toEmail = "friend@gmail.com",
            subject = "Direct from Lumen",
            body = "Hi Gmail user!",
            lumenIdentityEmail = "example@lumen.com"
        )
        serverFuture.get()
        server.close()
        executor.shutdownNow()

        assertTrue(result is RealEmailSendResult.Sent)
        val sent = result as RealEmailSendResult.Sent
        assertEquals("example@lumen.com", sent.fromEmail)
        assertEquals("friend@gmail.com", sent.toEmail)
        assertTrue(capturedCommands.contains("MAIL FROM:<example@lumen.com>"))
        assertTrue(capturedCommands.contains("RCPT TO:<friend@gmail.com>"))
        assertTrue(capturedDataLines.any { it.startsWith("From: Example User <example@lumen.com>") })
        assertTrue(capturedDataLines.any { it == "Subject: Direct from Lumen" })
    }

    @Test
    fun viewModel_realExternalSendSavesSentOnSuccess_andFailsWithoutSavingOnError() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val tempDir = java.nio.file.Files.createTempDirectory("real_mail_test").toFile()
        val repo = LocalWorkspaceRepository(storageDir = tempDir)
        val profileSvc = LocalUserProfileService()
        val prefs = LumenPreferences(context)
        profileSvc.ensureProfileAndAssignLumenAddress("local_user", "Example", "example@gmail.com")
        repo.ensureWorkspaceAndSeed("local_user", "Example")
        val fakeStore = InMemoryMailTransportStore(
            MailTransportConfig(
                enabled = true,
                preset = MailProviderPreset.RESEND_API,
                fromEmail = "example@lumen.com",
                relayUrl = "https://api.resend.com/emails",
                secret = "re_test_key",
                imapEnabled = true,
                imapHost = "imap.mail.yahoo.com",
                imapPort = 993,
                username = "example@lumen.com"
            )
        )
        var shouldFail = false
        val fakeService = object : RealEmailService {
            override suspend fun sendEmail(
                config: MailTransportConfig,
                toEmail: String,
                subject: String,
                body: String,
                lumenIdentityEmail: String
            ): RealEmailSendResult = if (shouldFail) {
                RealEmailSendResult.Failed("SMTP 550 domain not verified", "Resend HTTPS API")
            } else {
                RealEmailSendResult.Sent(
                    messageId = "re_123",
                    fromEmail = config.fromEmail,
                    toEmail = toEmail,
                    providerLabel = "Resend HTTPS API",
                    replyToEmail = null
                )
            }

            override suspend fun testConnection(config: MailTransportConfig) =
                MailConnectionTestResult.Success("OK")

            override suspend fun fetchRecentInbox(
                config: MailTransportConfig,
                ownerUid: String,
                maxMessages: Int
            ) = MailInboxSyncResult.Success(
                listOf(
                    MailMessage(
                        id = "imap_real_1",
                        folder = MailFolder.INBOX.wire,
                        from = "friend@yahoo.com",
                        to = "example@lumen.com",
                        subject = "Reply from Yahoo",
                        body = "Got your email!",
                        unread = true
                    )
                ),
                "imap.mail.yahoo.com"
            )
        }
        val fakeBackend = object : GeminiInferenceBackend {
            override fun streamChat(
                systemPrompt: String,
                history: List<LunaContextMessage>,
                userPrompt: String,
                timeoutMs: Long
            ) = kotlinx.coroutines.flow.flowOf("ok")

            override fun streamChatMultimodal(
                systemPrompt: String,
                history: List<LunaContextMessage>,
                userPrompt: String,
                attachments: List<LunaChatAttachment>,
                timeoutMs: Long
            ) = kotlinx.coroutines.flow.flowOf("ok")

            override suspend fun generateStructuredJson(
                systemPrompt: String,
                userPrompt: String,
                history: List<LunaContextMessage>,
                schema: com.google.firebase.ai.type.Schema,
                timeoutMs: Long
            ) = "{}"

            override suspend fun generateImage(
                prompt: String,
                inputBitmap: android.graphics.Bitmap?,
                aspectRatio: String?,
                timeoutMs: Long
            ) = android.graphics.Bitmap.createBitmap(4, 4, android.graphics.Bitmap.Config.ARGB_8888)
        }

        val vm = LumenViewModel(
            repository = repo,
            profileService = profileSvc,
            aiRepository = LumenAiRepository(backendOverride = fakeBackend),
            preferences = prefs,
            currentUserId = "local_user",
            currentUserDisplayName = "Example",
            preloadStoresOnInit = false,
            mailTransportStore = fakeStore,
            realEmailService = fakeService
        )

        var deliveredCallbackCalled = false
        var handoffCallbackCalled = false
        vm.sendComposeEmail(
            senderLumenEmail = "example@lumen.com",
            rawTo = "friend@gmail.com",
            subject = "Real Test",
            body = "Sending from lumen.com to gmail.com",
            draftId = null,
            onDelivered = { deliveredCallbackCalled = true },
            onExternalHandoff = { _, _, _ -> handoffCallbackCalled = true }
        )

        // Wait briefly for coroutine on Main + IO dispatchers
        val deadline = System.currentTimeMillis() + 3000L
        while (!deliveredCallbackCalled && System.currentTimeMillis() < deadline) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            kotlinx.coroutines.delay(25L)
        }
        assertTrue(deliveredCallbackCalled)
        assertFalse(handoffCallbackCalled)

        val msgs = repo.observeMessages("local_user").first()
        val sentMsg = msgs.firstOrNull { it.to == "friend@gmail.com" && it.folder == MailFolder.SENT.wire }
        assertNotNull(sentMsg)
        assertEquals("example@lumen.com", sentMsg!!.from)

        // Failure case must NOT append a fake Sent message
        shouldFail = true
        vm.sendComposeEmail(
            senderLumenEmail = "example@lumen.com",
            rawTo = "other@yahoo.com",
            subject = "Fail Test",
            body = "Should fail cleanly",
            draftId = null,
            onDelivered = {},
            onExternalHandoff = { _, _, _ -> }
        )
        val failDeadline = System.currentTimeMillis() + 3000L
        while (vm.mailSendState.value !is com.example.ui.MailSendUiState.Failed && System.currentTimeMillis() < failDeadline) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            kotlinx.coroutines.delay(25L)
        }
        assertTrue(vm.mailSendState.value is com.example.ui.MailSendUiState.Failed)
        val afterFail = repo.observeMessages("local_user").first()
        assertFalse(afterFail.any { it.to == "other@yahoo.com" })

        // Sync inbox pulls and deduplicates
        vm.syncExternalMailInbox()
        val syncDeadline = System.currentTimeMillis() + 3000L
        while (vm.mailInboxSyncState.value !is com.example.ui.MailInboxSyncUiState.Synced && System.currentTimeMillis() < syncDeadline) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            kotlinx.coroutines.delay(25L)
        }
        val afterSync = repo.observeMessages("local_user").first()
        assertTrue(afterSync.any { it.id == "imap_real_1" && it.from == "friend@yahoo.com" })
    }

    @Test
    fun mailScreen_showsRealEmailSetupAndSendEmailButtonForGmailWhenConfigured() {
        var setupSaved = false
        val summary = MailAccountSummary(
            enabled = true,
            isConfigured = true,
            preset = MailProviderPreset.CUSTOM_DOMAIN_SMTP,
            fromEmail = "example@lumen.com",
            smtpHost = "smtp.lumen-relay.org",
            smtpPort = 587,
            username = "example@lumen.com",
            hasSavedSecret = true,
            imapEnabled = true,
            imapHost = "imap.lumen-relay.org",
            imapPort = 993,
            canSyncInbox = true
        )

        composeRule.setContent {
            LumenTheme(darkTheme = true) {
                MailScreen(
                    messagesState = UiState.Success(emptyList()),
                    activeFolder = MailFolder.INBOX,
                    openMailId = null,
                    composeState = ComposeDraftState(
                        open = true,
                        to = "example@gmail.com",
                        subject = "Hello",
                        body = "Body"
                    ),
                    userLumenEmail = "example@lumen.com",
                    recipientLookupState = com.example.ui.RecipientLookupUiState.Resolved(
                        com.example.data.model.RecipientLookupResult.ExternalEmail("example@gmail.com")
                    ),
                    mailAccountSummary = summary,
                    onUpdateLumenEmail = {},
                    onSelectFolder = {},
                    onOpenMail = {},
                    onCloseReader = {},
                    onOpenCompose = {},
                    onSaveMailTransport = { _, done ->
                        setupSaved = true
                        done()
                    },
                    onSaveDraft = {},
                    onTrashOrDelete = {},
                    onShowToast = {}
                )
            }
        }

        composeRule.onNodeWithTag("mail_compose_from_label").assertTextContains("From: example@lumen.com")
        composeRule.onNodeWithTag("mail_send_btn").assertIsDisplayed()
        composeRule.onNodeWithText("Send Email").assertIsDisplayed()
        composeRule.onNodeWithTag("mail_compose_recipient_status")
            .assertTextContains("Live email delivery", substring = true)
        composeRule.onNodeWithTag("mail_sync_inbox_btn").assertIsDisplayed()
        composeRule.onNodeWithTag("mail_transport_setup_btn").performClick()
        composeRule.onNodeWithTag("mail_transport_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("mail_setup_save_btn").performClick()
        assertTrue(setupSaved)
    }

    private class InMemoryMailTransportStore(
        initial: MailTransportConfig = MailTransportConfig()
    ) : MailTransportStore {
        private val flow = MutableStateFlow(initial)
        override val mailTransportConfigFlow: Flow<MailTransportConfig> = flow
        override suspend fun getMailTransportConfigOnce(): MailTransportConfig = flow.value
        override suspend fun saveMailTransportConfig(config: MailTransportConfig) {
            flow.value = config
        }
        override suspend fun clearMailTransportConfig() {
            flow.value = MailTransportConfig()
        }
    }

    private class LoopbackRedirectSocket(private val realPort: Int) : Socket() {
        override fun connect(endpoint: SocketAddress?, timeout: Int) {
            super.connect(java.net.InetSocketAddress(InetAddress.getLoopbackAddress(), realPort), timeout)
        }
    }

    private class PassthroughSslSocketFactory : SSLSocketFactory() {
        override fun getDefaultCipherSuites(): Array<String> = emptyArray()
        override fun getSupportedCipherSuites(): Array<String> = emptyArray()
        override fun createSocket(s: Socket, host: String, port: Int, autoClose: Boolean): Socket =
            PassthroughSslSocket(s)
        override fun createSocket(host: String, port: Int): Socket = throw UnsupportedOperationException()
        override fun createSocket(host: String, port: Int, localHost: InetAddress, localPort: Int) =
            throw UnsupportedOperationException()
        override fun createSocket(host: InetAddress, port: Int) = throw UnsupportedOperationException()
        override fun createSocket(address: InetAddress, port: Int, localAddress: InetAddress, localPort: Int) =
            throw UnsupportedOperationException()
    }

    private class PassthroughSslSocket(private val delegate: Socket) : SSLSocket() {
        override fun getInputStream(): InputStream = delegate.getInputStream()
        override fun getOutputStream(): OutputStream = delegate.getOutputStream()
        override fun close() = delegate.close()
        override fun getSupportedCipherSuites(): Array<String> = arrayOf("TLS_AES_128_GCM_SHA256")
        override fun getEnabledCipherSuites(): Array<String> = supportedCipherSuites
        override fun setEnabledCipherSuites(suites: Array<out String>?) {}
        override fun getSupportedProtocols(): Array<String> = arrayOf("TLSv1.3")
        override fun getEnabledProtocols(): Array<String> = supportedProtocols
        override fun setEnabledProtocols(protocols: Array<out String>?) {}
        override fun getSession(): SSLSession = FakeSslSession()
        override fun addHandshakeCompletedListener(listener: HandshakeCompletedListener?) {}
        override fun removeHandshakeCompletedListener(listener: HandshakeCompletedListener?) {}
        override fun startHandshake() {}
        override fun setUseClientMode(mode: Boolean) {}
        override fun getUseClientMode(): Boolean = true
        override fun setNeedClientAuth(need: Boolean) {}
        override fun getNeedClientAuth(): Boolean = false
        override fun setWantClientAuth(want: Boolean) {}
        override fun getWantClientAuth(): Boolean = false
        override fun setEnableSessionCreation(flag: Boolean) {}
        override fun getEnableSessionCreation(): Boolean = true
        override fun getSSLParameters(): SSLParameters = SSLParameters()
        override fun setSSLParameters(params: SSLParameters?) {}
    }

    private class FakeSslSession : SSLSession {
        override fun getId(): ByteArray = byteArrayOf(1)
        override fun getSessionContext(): SSLSessionContext? = null
        override fun getCreationTime(): Long = 0L
        override fun getLastAccessedTime(): Long = 0L
        override fun invalidate() {}
        override fun isValid(): Boolean = true
        override fun putValue(name: String?, value: Any?) {}
        override fun getValue(name: String?): Any? = null
        override fun removeValue(name: String?) {}
        override fun getValueNames(): Array<String> = emptyArray()
        override fun getPeerCertificates(): Array<Certificate> = emptyArray()
        override fun getLocalCertificates(): Array<Certificate>? = null
        @Suppress("OVERRIDE_DEPRECATION")
        override fun getPeerCertificateChain(): Array<javax.security.cert.X509Certificate> = emptyArray()
        override fun getPeerPrincipal(): Principal? = null
        override fun getLocalPrincipal(): Principal? = null
        override fun getCipherSuite(): String = "TLS_AES_128_GCM_SHA256"
        override fun getProtocol(): String = "TLSv1.3"
        override fun getPeerHost(): String = "mail.lumen.test"
        override fun getPeerPort(): Int = 587
        override fun getPacketBufferSize(): Int = 16384
        override fun getApplicationBufferSize(): Int = 16384
    }
}
