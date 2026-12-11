package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.example.data.service.MailAccountSummary
import com.example.data.service.MailProviderPreset
import com.example.data.service.MailTransportConfig
import com.example.data.service.SmtpSecurityMode
import com.example.ui.MailConnectionTestUiState
import com.example.ui.components.LumenGlassDialog
import com.example.ui.theme.LocalLumenColors
import com.example.ui.theme.LumenCoral
import com.example.ui.theme.LumenMint

@Composable
fun MailTransportSetupDialog(
    summary: MailAccountSummary,
    userLumenEmail: String,
    connectionTestState: MailConnectionTestUiState,
    onDismiss: () -> Unit,
    onTestConnection: (MailTransportConfig) -> Unit,
    onSave: (MailTransportConfig) -> Unit,
    onDisconnect: () -> Unit
) {
    val ext = LocalLumenColors.current
    var preset by remember(summary) { mutableStateOf(summary.preset) }
    var fromEmail by remember(summary, userLumenEmail) {
        mutableStateOf(
            summary.fromEmail.ifBlank {
                if (summary.preset.supportsCustomFromDomain) userLumenEmail else ""
            }
        )
    }
    var fromName by remember(summary) { mutableStateOf(summary.fromName) }
    var includeLumenReplyTo by remember(summary) { mutableStateOf(summary.includeLumenReplyTo) }
    var smtpHost by remember(summary) {
        mutableStateOf(summary.smtpHost.ifBlank { summary.preset.defaultSmtpHost })
    }
    var smtpPortText by remember(summary) {
        mutableStateOf((if (summary.smtpPort > 0) summary.smtpPort else summary.preset.defaultSmtpPort).toString())
    }
    var securityMode by remember(summary) { mutableStateOf(summary.securityMode) }
    var username by remember(summary) { mutableStateOf(summary.username) }
    var secretInput by remember { mutableStateOf("") }
    var secretVisible by remember { mutableStateOf(false) }
    var relayUrl by remember(summary) {
        mutableStateOf(summary.relayUrl.ifBlank { summary.preset.defaultRelayUrl })
    }
    var imapEnabled by remember(summary) { mutableStateOf(summary.imapEnabled) }
    var imapHost by remember(summary) {
        mutableStateOf(summary.imapHost.ifBlank { summary.preset.defaultImapHost })
    }
    var imapPortText by remember(summary) {
        mutableStateOf((if (summary.imapPort > 0) summary.imapPort else 993).toString())
    }

    val buildDraftConfig: () -> MailTransportConfig = {
        MailTransportConfig(
            enabled = true,
            preset = preset,
            fromEmail = fromEmail.trim(),
            fromName = fromName.trim(),
            includeLumenReplyTo = includeLumenReplyTo,
            smtpHost = smtpHost.trim(),
            smtpPort = smtpPortText.toIntOrNull()?.coerceIn(1, 65535) ?: preset.defaultSmtpPort,
            securityMode = securityMode,
            username = username.trim(),
            secret = secretInput,
            relayUrl = relayUrl.trim(),
            imapEnabled = imapEnabled,
            imapHost = imapHost.trim(),
            imapPort = imapPortText.toIntOrNull()?.coerceIn(1, 65535) ?: 993
        )
    }

    val isTesting = connectionTestState is MailConnectionTestUiState.Testing
    val hasCredential = secretInput.isNotBlank() || summary.hasSavedSecret
    val canSave = fromEmail.isNotBlank() && hasCredential &&
        if (preset.usesHttpsRelay) {
            relayUrl.trim().startsWith("https://", ignoreCase = true)
        } else {
            smtpHost.isNotBlank() && (smtpPortText.toIntOrNull() in 1..65535) && username.isNotBlank()
        }

    LumenGlassDialog(
        onDismissRequest = { if (!isTesting) onDismiss() },
        title = { Text("Real Email Server Setup") },
        confirmButton = {
            Button(
                enabled = canSave && !isTesting,
                onClick = { onSave(buildDraftConfig()) },
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("mail_setup_save_btn")
            ) {
                Text("Save & Connect")
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (summary.isConfigured) {
                    TextButton(
                        enabled = !isTesting,
                        onClick = onDisconnect,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("mail_setup_disconnect_btn")
                    ) {
                        Text("Disconnect", color = MaterialTheme.colorScheme.error)
                    }
                }
                TextButton(
                    enabled = !isTesting,
                    onClick = onDismiss,
                    modifier = Modifier.minimumInteractiveComponentSize()
                ) {
                    Text("Cancel")
                }
            }
        }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 480.dp)
                .verticalScroll(rememberScrollState())
                .testTag("mail_transport_dialog"),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    Icon(
                        Icons.Rounded.Info,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = if (preset.supportsCustomFromDomain) {
                            "To deliver directly From $userLumenEmail to @gmail.com or @yahoo.com, connect an SMTP or HTTPS relay (Resend, Brevo, or your mail server) with verified DNS/SPF/DKIM for your domain."
                        } else {
                            "Gmail/Yahoo/Outlook SMTP sends real emails directly to any @gmail.com or @yahoo.com inbox using an App Password, with Reply-To: $userLumenEmail."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Text(
                text = "Mail Provider",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                MailProviderPreset.entries.forEach { option ->
                    FilterChip(
                        selected = preset == option,
                        onClick = {
                            preset = option
                            if (!option.usesHttpsRelay) {
                                if (option.defaultSmtpHost.isNotBlank()) {
                                    smtpHost = option.defaultSmtpHost
                                }
                                smtpPortText = option.defaultSmtpPort.toString()
                                securityMode = option.defaultSecurity
                            } else if (option.defaultRelayUrl.isNotBlank()) {
                                relayUrl = option.defaultRelayUrl
                            }
                            if (option.defaultImapHost.isNotBlank()) {
                                imapHost = option.defaultImapHost
                                imapPortText = option.defaultImapPort.toString()
                            }
                            if (option.supportsCustomFromDomain && fromEmail.isBlank()) {
                                fromEmail = userLumenEmail
                            } else if (!option.supportsCustomFromDomain && fromEmail == userLumenEmail) {
                                fromEmail = ""
                            }
                        },
                        label = { Text(option.label, style = MaterialTheme.typography.labelSmall) },
                        modifier = Modifier.testTag("mail_preset_${option.name}")
                    )
                }
            }

            OutlinedTextField(
                value = fromEmail,
                onValueChange = { fromEmail = it },
                label = { Text("From Email Address") },
                placeholder = {
                    Text(if (preset.supportsCustomFromDomain) userLumenEmail else "you@gmail.com")
                },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("mail_setup_from_email")
            )

            OutlinedTextField(
                value = fromName,
                onValueChange = { fromName = it },
                label = { Text("Display Name (optional)") },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("mail_setup_from_name")
            )

            if (preset.usesHttpsRelay) {
                OutlinedTextField(
                    value = relayUrl,
                    onValueChange = { relayUrl = it },
                    label = { Text("HTTPS Mail Relay Endpoint") },
                    placeholder = { Text("https://api.resend.com/emails") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("mail_setup_relay_url")
                )
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = smtpHost,
                        onValueChange = { smtpHost = it },
                        label = { Text("SMTP Host") },
                        placeholder = { Text("smtp.gmail.com") },
                        singleLine = true,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("mail_setup_smtp_host")
                    )
                    OutlinedTextField(
                        value = smtpPortText,
                        onValueChange = { txt -> smtpPortText = txt.filter { it.isDigit() }.take(5) },
                        label = { Text("Port") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier
                            .width(92.dp)
                            .testTag("mail_setup_smtp_port")
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    SmtpSecurityMode.entries.forEach { mode ->
                        FilterChip(
                            selected = securityMode == mode,
                            onClick = {
                                securityMode = mode
                                if (smtpPortText == "465" && mode == SmtpSecurityMode.STARTTLS) {
                                    smtpPortText = "587"
                                } else if (smtpPortText == "587" && mode == SmtpSecurityMode.IMPLICIT_TLS) {
                                    smtpPortText = "465"
                                }
                            },
                            label = { Text(mode.label, style = MaterialTheme.typography.labelSmall) },
                            modifier = Modifier.testTag("mail_security_${mode.name}")
                        )
                    }
                }

                OutlinedTextField(
                    value = username,
                    onValueChange = { username = it },
                    label = { Text("SMTP Username") },
                    placeholder = { Text("Account email or relay login") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("mail_setup_username")
                )
            }

            OutlinedTextField(
                value = secretInput,
                onValueChange = { secretInput = it },
                label = {
                    Text(
                        when {
                            preset.usesHttpsRelay -> "Relay API Key / Bearer Token"
                            summary.hasSavedSecret -> "SMTP Password / App Password (leave blank to keep saved)"
                            else -> "SMTP Password / App Password"
                        }
                    )
                },
                singleLine = true,
                visualTransformation = if (secretVisible) VisualTransformation.None else PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                trailingIcon = {
                    IconButton(
                        onClick = { secretVisible = !secretVisible },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("mail_setup_secret_visibility_btn")
                    ) {
                        Icon(
                            imageVector = if (secretVisible) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                            contentDescription = if (secretVisible) "Hide credential" else "Show credential"
                        )
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("mail_setup_secret")
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Reply-To $userLumenEmail",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium
                    )
                    Text(
                        text = "Attach your Lumen handle as Reply-To when sending from another address",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = includeLumenReplyTo,
                    onCheckedChange = { includeLumenReplyTo = it },
                    modifier = Modifier.testTag("mail_setup_reply_to_switch")
                )
            }

            if (!preset.usesHttpsRelay) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Enable IMAP Inbox Sync",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            text = "Pull incoming external replies over TLS (port 993)",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = imapEnabled,
                        onCheckedChange = { imapEnabled = it },
                        modifier = Modifier.testTag("mail_setup_imap_switch")
                    )
                }
                if (imapEnabled) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = imapHost,
                            onValueChange = { imapHost = it },
                            label = { Text("IMAP Host") },
                            placeholder = { Text("imap.gmail.com") },
                            singleLine = true,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("mail_setup_imap_host")
                        )
                        OutlinedTextField(
                            value = imapPortText,
                            onValueChange = { txt -> imapPortText = txt.filter { it.isDigit() }.take(5) },
                            label = { Text("Port") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier
                                .width(88.dp)
                                .testTag("mail_setup_imap_port")
                        )
                    }
                }
            }

            OutlinedButton(
                onClick = { onTestConnection(buildDraftConfig()) },
                enabled = canSave && !isTesting,
                modifier = Modifier
                    .fillMaxWidth()
                    .minimumInteractiveComponentSize()
                    .testTag("mail_setup_test_btn")
            ) {
                if (isTesting) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(8.dp))
                    Text("Testing connection…")
                } else {
                    Text("Test Connection")
                }
            }

            when (connectionTestState) {
                is MailConnectionTestUiState.Success -> {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = LumenMint.copy(alpha = if (ext.isDark) 0.16f else 0.12f),
                        border = BorderStroke(1.dp, LumenMint.copy(alpha = 0.45f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(10.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = LumenMint, modifier = Modifier.size(16.dp))
                            Text(
                                text = connectionTestState.message,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.testTag("mail_setup_test_status")
                            )
                        }
                    }
                }
                is MailConnectionTestUiState.Failed -> {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = LumenCoral.copy(alpha = if (ext.isDark) 0.16f else 0.12f),
                        border = BorderStroke(1.dp, LumenCoral.copy(alpha = 0.45f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(10.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Rounded.ErrorOutline, contentDescription = null, tint = LumenCoral, modifier = Modifier.size(16.dp))
                            Text(
                                text = connectionTestState.message,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.testTag("mail_setup_test_status")
                            )
                        }
                    }
                }
                else -> Unit
            }
        }
    }
}
