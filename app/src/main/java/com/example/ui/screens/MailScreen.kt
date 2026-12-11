package com.example.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Forward
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.automirrored.rounded.Reply
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.AlternateEmail
import androidx.compose.material.icons.rounded.Casino
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Contacts
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Create
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.MarkEmailRead
import androidx.compose.material.icons.rounded.MarkEmailUnread
import androidx.compose.material.icons.rounded.PersonAdd
import androidx.compose.material.icons.rounded.RestoreFromTrash
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.model.LumenContact
import com.example.data.model.MailFolder
import com.example.data.model.MailMessage
import com.example.data.model.RecipientLookupResult
import com.example.data.service.MailAccountSummary
import com.example.data.service.MailTransportConfig
import com.example.domain.LumenDefaults
import com.example.ui.AddressClaimUiState
import com.example.ui.MailConnectionTestUiState
import com.example.ui.MailInboxSyncUiState
import com.example.ui.MailSendUiState
import com.example.ui.RecipientLookupUiState
import com.example.ui.UiState
import com.example.ui.components.GlassCard
import com.example.ui.components.LumenGlassDialog
import com.example.ui.theme.GlassTier
import com.example.ui.theme.LocalLumenColors
import com.example.ui.theme.LumenCoral
import com.example.ui.theme.LumenCyan
import com.example.ui.theme.LumenMint
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class ComposeDraftState(
    val open: Boolean = false,
    val draftId: String = "",
    val to: String = "",
    val subject: String = "",
    val body: String = ""
)

@Composable
fun MailScreen(
    messagesState: UiState<List<MailMessage>>,
    contactsState: UiState<List<LumenContact>> = UiState.Success(emptyList()),
    activeFolder: MailFolder,
    openMailId: String?,
    composeState: ComposeDraftState,
    userLumenEmail: String,
    isLocalMode: Boolean = false,
    addressClaimState: AddressClaimUiState = AddressClaimUiState.Idle,
    recipientLookupState: RecipientLookupUiState = RecipientLookupUiState.Idle,
    mailSendState: MailSendUiState = MailSendUiState.Idle,
    mailAccountSummary: MailAccountSummary = MailAccountSummary(),
    mailConnectionTestState: MailConnectionTestUiState = MailConnectionTestUiState.Idle,
    mailInboxSyncState: MailInboxSyncUiState = MailInboxSyncUiState.Idle,
    onCheckHandleAvailability: (String) -> Unit = {},
    onResetAddressClaimState: () -> Unit = {},
    onUpdateLumenEmail: (String) -> Unit,
    onSelectFolder: (MailFolder) -> Unit,
    onOpenMail: (MailMessage) -> Unit,
    onCloseReader: () -> Unit,
    onOpenCompose: (ComposeDraftState) -> Unit,
    onCheckRecipient: (String) -> Unit = {},
    onClearMailSendError: () -> Unit = {},
    onTestMailConnection: (MailTransportConfig) -> Unit = {},
    onResetMailConnectionTest: () -> Unit = {},
    onSaveMailTransport: (MailTransportConfig, () -> Unit) -> Unit = { _, onDone -> onDone() },
    onDisconnectMailTransport: (() -> Unit) -> Unit = { onDone -> onDone() },
    onSyncExternalInbox: () -> Unit = {},
    onSendEmail: (
        to: String,
        subject: String,
        body: String,
        draftId: String?,
        onDelivered: () -> Unit,
        onExternalHandoff: (externalEmail: String, cleanSubject: String, body: String) -> Unit
    ) -> Unit = { _, _, _, _, _, _ -> },
    onSaveDraft: (MailMessage) -> Unit,
    onToggleUnread: (MailMessage) -> Unit = {},
    onToggleStarred: (MailMessage) -> Unit = {},
    onRestoreFromTrash: (MailMessage) -> Unit = {},
    onTrashOrDelete: (MailMessage) -> Unit,
    onSaveContact: (name: String, email: String, role: String, favorite: Boolean, existingId: String) -> Unit = { _, _, _, _, _ -> },
    onDeleteContact: (String) -> Unit = {},
    onShowToast: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val allMessages = (messagesState as? UiState.Success)?.data ?: emptyList()
    val allContacts = (contactsState as? UiState.Success)?.data ?: emptyList()
    var search by remember { mutableStateOf("") }
    var addressMakerOpen by remember { mutableStateOf(false) }
    var contactsDialogOpen by remember { mutableStateOf(false) }
    var transportSetupOpen by remember { mutableStateOf(false) }

    val unreadCount = remember(allMessages) {
        allMessages.count { it.folder == MailFolder.INBOX.wire && it.unread }
    }
    val draftsCount = remember(allMessages) {
        allMessages.count { it.folder == MailFolder.DRAFTS.wire }
    }

    val folderMessages = remember(allMessages, activeFolder, search) {
        val q = search.trim().lowercase()
        allMessages.filter { it.folder == activeFolder.wire }
            .filter {
                q.isEmpty() ||
                    it.subject.lowercase().contains(q) ||
                    it.from.lowercase().contains(q) ||
                    it.to.lowercase().contains(q) ||
                    it.body.lowercase().contains(q)
            }
            .sortedByDescending { it.sentAtMs }
    }

    val openMessage = remember(allMessages, openMailId) {
        allMessages.firstOrNull { it.id == openMailId }
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 14.dp)
            .padding(bottom = 12.dp)
    ) {
        val isWide = maxWidth >= 720.dp

        if (!isWide && openMessage != null) {
            BackHandler { onCloseReader() }
            MailReaderPane(
                msg = openMessage,
                onBack = onCloseReader,
                onReply = {
                    val cleanFrom = openMessage.from.replace(Regex(""".*<([^>]+)>"""), "$1").trim()
                    val sub = if (openMessage.subject.startsWith("Re:", ignoreCase = true)) openMessage.subject else "Re: ${openMessage.subject}"
                    onOpenCompose(
                        ComposeDraftState(
                            open = true,
                            to = cleanFrom,
                            subject = sub,
                            body = "\n\n> ${openMessage.body.replace("\n", "\n> ")}"
                        )
                    )
                },
                onForward = {
                    val sub = if (openMessage.subject.startsWith("Fwd:", ignoreCase = true)) openMessage.subject else "Fwd: ${openMessage.subject}"
                    onOpenCompose(
                        ComposeDraftState(
                            open = true,
                            to = "",
                            subject = sub,
                            body = "\n\n---------- Forwarded ----------\n${openMessage.body}"
                        )
                    )
                },
                onContinueDraft = {
                    onOpenCompose(
                        ComposeDraftState(
                            open = true,
                            draftId = openMessage.id,
                            to = openMessage.to,
                            subject = openMessage.subject,
                            body = openMessage.body
                        )
                    )
                },
                onToggleUnread = { onToggleUnread(openMessage) },
                onToggleStarred = { onToggleStarred(openMessage) },
                onRestore = { onRestoreFromTrash(openMessage) },
                onDelete = { onTrashOrDelete(openMessage) }
            )
        } else {
            Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                // @lumen.com address card + mail service notice
                GlassCard(shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                Icons.Rounded.AlternateEmail,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.secondary,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = userLumenEmail,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(start = 4.dp)
                                    .testTag("mail_user_lumen_address")
                            )
                            IconButton(
                                onClick = {
                                    clipboard.setText(AnnotatedString(userLumenEmail))
                                    onShowToast("Copied $userLumenEmail")
                                },
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("mail_copy_address_btn")
                            ) {
                                Icon(
                                    Icons.Rounded.ContentCopy,
                                    contentDescription = "Copy @lumen.com address",
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            TextButton(
                                onClick = {
                                    onResetAddressClaimState()
                                    addressMakerOpen = true
                                },
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("mail_make_address_btn")
                            ) {
                                Text("Change @lumen.com")
                            }
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = if (mailAccountSummary.isConfigured) Icons.Rounded.CheckCircle else Icons.Rounded.Info,
                                contentDescription = null,
                                tint = if (mailAccountSummary.isConfigured) LumenMint else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                text = when {
                                    mailAccountSummary.isConfigured ->
                                        "Real email active · sending via ${mailAccountSummary.fromEmail} (${mailAccountSummary.providerDisplayName})"
                                    isLocalMode ->
                                        "Local preview · connect SMTP/Relay below to send directly to @gmail.com / @yahoo.com."
                                    else ->
                                        stringResource(R.string.mail_service_notice)
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("mail_transport_status_text")
                            )
                            if (mailAccountSummary.canSyncInbox) {
                                val isSyncing = mailInboxSyncState is MailInboxSyncUiState.Syncing
                                IconButton(
                                    onClick = { if (!isSyncing) onSyncExternalInbox() },
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .testTag("mail_sync_inbox_btn")
                                ) {
                                    if (isSyncing) {
                                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                    } else {
                                        Icon(
                                            Icons.Rounded.Sync,
                                            contentDescription = "Sync external inbox",
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            }
                            TextButton(
                                onClick = {
                                    onResetMailConnectionTest()
                                    transportSetupOpen = true
                                },
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("mail_transport_setup_btn")
                            ) {
                                Icon(
                                    Icons.Rounded.Settings,
                                    contentDescription = null,
                                    modifier = Modifier.size(15.dp)
                                )
                                Spacer(Modifier.width(4.dp))
                                Text(if (mailAccountSummary.isConfigured) "Server" else "Set up Email")
                            }
                        }
                    }
                }

                // Folder tabs + Compose
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        MailFolder.entries.forEach { folder ->
                            val lbl = when {
                                folder == MailFolder.INBOX && unreadCount > 0 -> "${folder.label} ($unreadCount)"
                                folder == MailFolder.DRAFTS && draftsCount > 0 -> "${folder.label} ($draftsCount)"
                                else -> folder.label
                            }
                            FilterChip(
                                selected = activeFolder == folder,
                                onClick = { onSelectFolder(folder) },
                                label = { Text(lbl) },
                                modifier = Modifier.testTag("mail_folder_${folder.wire}")
                            )
                        }
                    }
                    IconButton(
                        onClick = { contactsDialogOpen = true },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("mail_contacts_btn")
                    ) {
                        Icon(Icons.Rounded.Contacts, contentDescription = "Workspace contacts")
                    }
                    Button(
                        onClick = { onOpenCompose(ComposeDraftState(open = true)) },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("mail_compose_btn")
                    ) {
                        Icon(Icons.Rounded.Create, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Compose")
                    }
                }

                OutlinedTextField(
                    value = search,
                    onValueChange = { search = it },
                    placeholder = { Text("Search messages…") },
                    leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                    singleLine = true,
                    shape = CircleShape,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("mail_search_input")
                )

                if (isWide) {
                    Row(
                        modifier = Modifier.fillMaxSize(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        MailListPane(
                            messages = folderMessages,
                            activeId = openMailId,
                            onOpen = onOpenMail,
                            onToggleStar = onToggleStarred,
                            modifier = Modifier
                                .weight(0.45f)
                                .fillMaxHeight()
                        )
                        Box(
                            modifier = Modifier
                                .weight(0.55f)
                                .fillMaxHeight()
                        ) {
                            if (openMessage != null) {
                                MailReaderPane(
                                    msg = openMessage,
                                    onBack = null,
                                    onReply = {
                                        val cleanFrom = openMessage.from.replace(Regex(""".*<([^>]+)>"""), "$1").trim()
                                        val sub = if (openMessage.subject.startsWith("Re:", ignoreCase = true)) openMessage.subject else "Re: ${openMessage.subject}"
                                        onOpenCompose(
                                            ComposeDraftState(
                                                open = true,
                                                to = cleanFrom,
                                                subject = sub,
                                                body = "\n\n> ${openMessage.body.replace("\n", "\n> ")}"
                                            )
                                        )
                                    },
                                    onForward = {
                                        val sub = if (openMessage.subject.startsWith("Fwd:", ignoreCase = true)) openMessage.subject else "Fwd: ${openMessage.subject}"
                                        onOpenCompose(
                                            ComposeDraftState(
                                                open = true,
                                                subject = sub,
                                                body = "\n\n---------- Forwarded ----------\n${openMessage.body}"
                                            )
                                        )
                                    },
                                    onContinueDraft = {
                                        onOpenCompose(
                                            ComposeDraftState(
                                                open = true,
                                                draftId = openMessage.id,
                                                to = openMessage.to,
                                                subject = openMessage.subject,
                                                body = openMessage.body
                                            )
                                        )
                                    },
                                    onToggleUnread = { onToggleUnread(openMessage) },
                                    onToggleStarred = { onToggleStarred(openMessage) },
                                    onRestore = { onRestoreFromTrash(openMessage) },
                                    onDelete = { onTrashOrDelete(openMessage) }
                                )
                            } else {
                                GlassCard(tier = GlassTier.CANVAS, modifier = Modifier.fillMaxSize()) {
                                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                        Text("Select a message to read", color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                            }
                        }
                    }
                } else {
                    MailListPane(
                        messages = folderMessages,
                        activeId = openMailId,
                        onOpen = onOpenMail,
                        onToggleStar = onToggleStarred,
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }
        }
    }

    if (addressMakerOpen) {
        var handleInput by remember(userLumenEmail) {
            mutableStateOf(userLumenEmail.substringBefore('@'))
        }
        val preview = remember(handleInput) { LumenDefaults.makeLumenAddress(handleInput) }

        LaunchedEffect(addressMakerOpen, handleInput) {
            if (addressMakerOpen) {
                onCheckHandleAvailability(handleInput)
            }
        }

        LaunchedEffect(addressClaimState) {
            if (addressClaimState is AddressClaimUiState.Claimed) {
                addressMakerOpen = false
                onResetAddressClaimState()
            }
        }

        val isSaving = addressClaimState is AddressClaimUiState.Saving
        val canSubmit = !isSaving &&
            addressClaimState !is AddressClaimUiState.Invalid &&
            addressClaimState !is AddressClaimUiState.Taken

        LumenGlassDialog(
            onDismissRequest = {
                if (!isSaving) {
                    addressMakerOpen = false
                    onResetAddressClaimState()
                }
            },
            title = { Text("Claim unique @lumen.com address") },
            confirmButton = {
                Button(
                    onClick = { onUpdateLumenEmail(handleInput) },
                    enabled = canSubmit,
                    modifier = Modifier.testTag("mail_save_address_btn")
                ) {
                    Text(if (isSaving) "Claiming…" else "Claim address")
                }
            },
            dismissButton = {
                TextButton(
                    enabled = !isSaving,
                    onClick = {
                        addressMakerOpen = false
                        onResetAddressClaimState()
                    }
                ) { Text("Cancel") }
            }
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                    Text(
                        text = "Each @lumen.com address is uniquely reserved to one workspace profile.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = handleInput,
                        onValueChange = { handleInput = it },
                        label = { Text("Handle or name") },
                        singleLine = true,
                        enabled = !isSaving,
                        trailingIcon = {
                            IconButton(
                                onClick = {
                                    handleInput = LumenDefaults.randomLumenAddress().substringBefore('@')
                                },
                                enabled = !isSaving,
                                modifier = Modifier.testTag("mail_random_address_btn")
                            ) {
                                Icon(Icons.Rounded.Casino, contentDescription = "Randomize handle")
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("mail_address_handle_input")
                    )
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = preview,
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("mail_address_preview")
                            )
                            when (addressClaimState) {
                                AddressClaimUiState.Checking,
                                AddressClaimUiState.Saving -> CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp
                                )
                                is AddressClaimUiState.Available -> Icon(
                                    Icons.Rounded.CheckCircle,
                                    contentDescription = "Available",
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp)
                                )
                                is AddressClaimUiState.Taken,
                                is AddressClaimUiState.Invalid,
                                is AddressClaimUiState.Error -> Icon(
                                    Icons.Rounded.ErrorOutline,
                                    contentDescription = "Unavailable",
                                    tint = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(18.dp)
                                )
                                else -> Unit
                            }
                        }
                    }

                    when (addressClaimState) {
                        AddressClaimUiState.Checking -> Text(
                            text = "Checking availability…",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.testTag("mail_address_status")
                        )
                        is AddressClaimUiState.Available -> Text(
                            text = "${addressClaimState.previewEmail} is available",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.testTag("mail_address_status")
                        )
                        is AddressClaimUiState.Taken -> {
                            Text(
                                text = "${addressClaimState.requestedEmail} is already claimed. Try one of these:",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.error,
                                modifier = Modifier.testTag("mail_address_status")
                            )
                            if (addressClaimState.suggestions.isNotEmpty()) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    addressClaimState.suggestions.forEach { suggested ->
                                        AssistChip(
                                            onClick = { handleInput = suggested.substringBefore('@') },
                                            label = { Text(suggested, style = MaterialTheme.typography.labelSmall) },
                                            modifier = Modifier.testTag("mail_suggestion_${suggested.substringBefore('@')}")
                                        )
                                    }
                                }
                            }
                        }
                        is AddressClaimUiState.Invalid -> Text(
                            text = addressClaimState.reason,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.testTag("mail_address_status")
                        )
                        is AddressClaimUiState.Error -> Text(
                            text = addressClaimState.message,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.testTag("mail_address_status")
                        )
                        else -> Unit
                    }
            }
        }
    }

    if (composeState.open) {
        var to by remember(composeState) { mutableStateOf(composeState.to) }
        var subject by remember(composeState) { mutableStateOf(composeState.subject) }
        var body by remember(composeState) { mutableStateOf(composeState.body) }

        LaunchedEffect(composeState.open, to) {
            onClearMailSendError()
            onCheckRecipient(to)
        }

        val isSending = mailSendState is MailSendUiState.Sending
        val resolvedResult = (recipientLookupState as? RecipientLookupUiState.Resolved)?.result
        val isExternalRecipient = resolvedResult is RecipientLookupResult.ExternalEmail
        val canSend = !isSending &&
            to.isNotBlank() &&
            resolvedResult !is RecipientLookupResult.Invalid &&
            (isLocalMode || resolvedResult !is RecipientLookupResult.LumenNotFound)

        LumenGlassDialog(
            onDismissRequest = {
                if (!isSending) {
                    onOpenCompose(ComposeDraftState())
                }
            },
            title = { Text("Compose Email") },
            confirmButton = {
                Button(
                    enabled = canSend,
                    onClick = {
                        onSendEmail(
                            to,
                            subject,
                            body,
                            composeState.draftId.takeIf { it.isNotBlank() },
                            { onOpenCompose(ComposeDraftState()) },
                            { externalEmail, cleanSubject, cleanBody ->
                                onOpenCompose(ComposeDraftState())
                                val mailtoUri = Uri.parse(
                                    "mailto:${Uri.encode(externalEmail)}?subject=${Uri.encode(cleanSubject)}&body=${Uri.encode(cleanBody)}"
                                )
                                val intent = Intent(Intent.ACTION_SENDTO, mailtoUri)
                                try {
                                    context.startActivity(intent)
                                } catch (_: Exception) {
                                    onShowToast("Saved to Sent; no external email app installed")
                                }
                            }
                        )
                    },
                    modifier = Modifier.testTag("mail_send_btn")
                ) {
                    if (isSending) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(Icons.AutoMirrored.Rounded.Send, contentDescription = null, modifier = Modifier.size(16.dp))
                    }
                    Spacer(Modifier.width(4.dp))
                    Text(
                        when {
                            isSending -> "Sending…"
                            isExternalRecipient && mailAccountSummary.isConfigured -> "Send Email"
                            isExternalRecipient -> "Send via mail app"
                            else -> "Send"
                        }
                    )
                }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(
                        enabled = !isSending,
                        onClick = { onOpenCompose(ComposeDraftState()) }
                    ) { Text("Cancel") }
                    OutlinedButton(
                        enabled = !isSending,
                        onClick = {
                            val resolvedTo = LumenDefaults.normalizeRecipientAddress(to)
                            val draft = MailMessage(
                                id = composeState.draftId.ifBlank { LumenDefaults.newUid() },
                                folder = MailFolder.DRAFTS.wire,
                                from = userLumenEmail,
                                to = resolvedTo,
                                subject = subject.trim().ifEmpty { "(no subject)" },
                                body = body,
                                unread = false,
                                sample = false,
                                sentAtMs = System.currentTimeMillis()
                            )
                            onSaveDraft(draft)
                            onOpenCompose(ComposeDraftState())
                        },
                        modifier = Modifier.testTag("mail_save_draft_btn")
                    ) {
                        Text("Draft")
                    }
                }
            }
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 460.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                    val displayedFrom = if (isExternalRecipient && mailAccountSummary.isConfigured) {
                        mailAccountSummary.fromEmail
                    } else {
                        userLumenEmail
                    }
                    Text(
                        text = "From: $displayedFrom",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.testTag("mail_compose_from_label")
                    )
                    if (isExternalRecipient &&
                        mailAccountSummary.isConfigured &&
                        mailAccountSummary.includeLumenReplyTo &&
                        !mailAccountSummary.fromEmail.equals(userLumenEmail, ignoreCase = true)
                    ) {
                        Text(
                            text = "Reply-To: $userLumenEmail",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    OutlinedTextField(
                        value = to,
                        onValueChange = { to = it },
                        label = { Text("To (Lumen handle or email)") },
                        singleLine = true,
                        enabled = !isSending,
                        trailingIcon = {
                            TextButton(
                                onClick = {
                                    to = if (to.isBlank()) {
                                        userLumenEmail
                                    } else {
                                        LumenDefaults.makeLumenAddress(to)
                                    }
                                },
                                enabled = !isSending,
                                modifier = Modifier.testTag("mail_compose_make_lumen_btn")
                            ) {
                                Text("@lumen.com", style = MaterialTheme.typography.labelSmall)
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("mail_compose_to")
                    )

                    // Live recipient verification indicator
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        when (recipientLookupState) {
                            RecipientLookupUiState.Checking -> {
                                CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                                Text(
                                    text = "Checking recipient…",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.testTag("mail_compose_recipient_status")
                                )
                            }
                            is RecipientLookupUiState.Resolved -> {
                                when (val res = recipientLookupState.result) {
                                    RecipientLookupResult.Empty -> Unit
                                    is RecipientLookupResult.LumenRegistered -> {
                                        Icon(
                                            Icons.Rounded.CheckCircle,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(15.dp)
                                        )
                                        Text(
                                            text = if (res.isSelf) {
                                                "Will deliver directly to your Lumen inbox (${res.email})"
                                            } else {
                                                "Verified Lumen user — in-app delivery to ${res.email}"
                                            },
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.testTag("mail_compose_recipient_status")
                                        )
                                    }
                                    is RecipientLookupResult.LumenNotFound -> {
                                        Icon(
                                            if (isLocalMode) Icons.Rounded.Info else Icons.Rounded.ErrorOutline,
                                            contentDescription = null,
                                            tint = if (isLocalMode) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
                                            modifier = Modifier.size(15.dp)
                                        )
                                        Text(
                                            text = if (isLocalMode) {
                                                "Local preview: ${res.email} will save to Sent (sign in for cloud delivery)"
                                            } else {
                                                "${res.email} is not registered in Lumen"
                                            },
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (isLocalMode) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
                                            modifier = Modifier.testTag("mail_compose_recipient_status")
                                        )
                                    }
                                    is RecipientLookupResult.ExternalEmail -> {
                                        if (mailAccountSummary.isConfigured) {
                                            Icon(
                                                Icons.Rounded.CheckCircle,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.primary,
                                                modifier = Modifier.size(15.dp)
                                            )
                                            Text(
                                                text = "Live email delivery via ${mailAccountSummary.providerDisplayName} → ${res.email}",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.primary,
                                                modifier = Modifier.testTag("mail_compose_recipient_status")
                                            )
                                        } else {
                                            Icon(
                                                Icons.AutoMirrored.Rounded.OpenInNew,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.secondary,
                                                modifier = Modifier.size(15.dp)
                                            )
                                            Text(
                                                text = "External address (${res.email}) — connect SMTP/Relay for direct delivery, or use your device mail app",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.secondary,
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .testTag("mail_compose_recipient_status")
                                            )
                                            TextButton(
                                                onClick = {
                                                    onResetMailConnectionTest()
                                                    transportSetupOpen = true
                                                },
                                                modifier = Modifier.testTag("mail_compose_setup_transport_btn")
                                            ) {
                                                Text("Set up", style = MaterialTheme.typography.labelSmall)
                                            }
                                        }
                                    }
                                    is RecipientLookupResult.Invalid -> {
                                        Icon(
                                            Icons.Rounded.ErrorOutline,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.error,
                                            modifier = Modifier.size(15.dp)
                                        )
                                        Text(
                                            text = res.reason,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.error,
                                            modifier = Modifier.testTag("mail_compose_recipient_status")
                                        )
                                    }
                                }
                            }
                            is RecipientLookupUiState.Error -> {
                                Icon(
                                    Icons.Rounded.ErrorOutline,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(15.dp)
                                )
                                Text(
                                    text = recipientLookupState.message,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.testTag("mail_compose_recipient_status")
                                )
                            }
                            RecipientLookupUiState.Idle -> Unit
                        }
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        AssistChip(
                            onClick = { if (!isSending) to = userLumenEmail },
                            label = { Text("My address ($userLumenEmail)", style = MaterialTheme.typography.labelSmall) },
                            modifier = Modifier.testTag("mail_chip_self")
                        )
                        allContacts.take(8).forEach { c ->
                            AssistChip(
                                onClick = { if (!isSending) to = c.email },
                                label = { Text(c.name, style = MaterialTheme.typography.labelSmall) },
                                modifier = Modifier.testTag("mail_compose_contact_chip_${c.id}")
                            )
                        }
                    }

                    OutlinedTextField(
                        value = subject,
                        onValueChange = { subject = it },
                        label = { Text("Subject") },
                        singleLine = true,
                        enabled = !isSending,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("mail_compose_subject")
                    )
                    OutlinedTextField(
                        value = body,
                        onValueChange = { body = it },
                        label = { Text("Message") },
                        minLines = 4,
                        maxLines = 8,
                        enabled = !isSending,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("mail_compose_body")
                    )

                    if (mailSendState is MailSendUiState.Failed) {
                        val ext = LocalLumenColors.current
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = LumenCoral.copy(alpha = if (ext.isDark) 0.16f else 0.12f),
                            border = BorderStroke(1.dp, LumenCoral.copy(alpha = 0.45f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = mailSendState.message,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (ext.isDark) Color(0xFFFFD8E0) else MaterialTheme.colorScheme.error,
                                modifier = Modifier
                                    .padding(horizontal = 10.dp, vertical = 8.dp)
                                    .testTag("mail_compose_error")
                            )
                        }
                    }
            }
        }
    }

    if (contactsDialogOpen) {
        ContactsDialog(
            contacts = allContacts,
            onDismiss = { contactsDialogOpen = false },
            onSaveContact = onSaveContact,
            onDeleteContact = onDeleteContact,
            onComposeToContact = { contact ->
                contactsDialogOpen = false
                onOpenCompose(ComposeDraftState(open = true, to = contact.email))
            }
        )
    }

    if (transportSetupOpen) {
        MailTransportSetupDialog(
            summary = mailAccountSummary,
            userLumenEmail = userLumenEmail,
            connectionTestState = mailConnectionTestState,
            onDismiss = {
                onResetMailConnectionTest()
                transportSetupOpen = false
            },
            onTestConnection = onTestMailConnection,
            onSave = { config ->
                onSaveMailTransport(config) {
                    transportSetupOpen = false
                }
            },
            onDisconnect = {
                onDisconnectMailTransport {
                    transportSetupOpen = false
                }
            }
        )
    }
}

@Composable
private fun MailListPane(
    messages: List<MailMessage>,
    activeId: String?,
    onOpen: (MailMessage) -> Unit,
    onToggleStar: (MailMessage) -> Unit,
    modifier: Modifier = Modifier
) {
    val fmt = remember { SimpleDateFormat("MMM d", Locale.getDefault()) }
    if (messages.isEmpty()) {
        GlassCard(modifier = modifier) {
            Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                Text("No messages in this folder.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        return
    }
    LazyColumn(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        items(messages, key = { it.id }) { m ->
            val isSelected = m.id == activeId
            GlassCard(
                tier = if (isSelected) GlassTier.ELEVATED else GlassTier.STANDARD,
                accentColor = if (isSelected) LumenCyan else null,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onOpen(m) }
                    .testTag("mail_item_${m.id}")
            ) {
                Row(
                    modifier = Modifier.padding(start = 14.dp, top = 12.dp, bottom = 12.dp, end = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            if (m.unread) {
                                Box(
                                    modifier = Modifier
                                        .size(8.dp)
                                        .clip(CircleShape)
                                        .background(MaterialTheme.colorScheme.primary)
                                )
                            }
                            val peer = if (m.folder == MailFolder.SENT.wire || m.folder == MailFolder.DRAFTS.wire) {
                                "To: ${m.to.ifBlank { "(draft)" }}"
                            } else m.from
                            Text(
                                text = peer,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = if (m.unread) FontWeight.Bold else FontWeight.Medium,
                                color = if (m.unread) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = fmt.format(Date(m.sentAtMs)),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Text(
                            text = m.subject.ifBlank { "(no subject)" },
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = if (m.unread) FontWeight.Bold else FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = m.body,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    IconButton(
                        onClick = { onToggleStar(m) },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("mail_star_btn_${m.id}")
                    ) {
                        Icon(
                            imageVector = if (m.starred) Icons.Rounded.Star else Icons.Rounded.StarBorder,
                            contentDescription = if (m.starred) "Unstar message" else "Star message",
                            tint = if (m.starred) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MailReaderPane(
    msg: MailMessage,
    onBack: (() -> Unit)?,
    onReply: () -> Unit,
    onForward: () -> Unit,
    onContinueDraft: () -> Unit,
    onToggleUnread: () -> Unit,
    onToggleStarred: () -> Unit,
    onRestore: () -> Unit,
    onDelete: () -> Unit
) {
    val fmt = remember { SimpleDateFormat("MMM d, yyyy · HH:mm", Locale.getDefault()) }
    GlassCard(tier = GlassTier.CANVAS, shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(16.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (onBack != null) {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("mail_back_btn")
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back to list")
                    }
                }
                Text(
                    text = msg.subject.ifBlank { "(no subject)" },
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.weight(1f)
                )
                IconButton(
                    onClick = onToggleUnread,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("mail_toggle_unread_btn")
                ) {
                    Icon(
                        imageVector = if (msg.unread) Icons.Rounded.MarkEmailRead else Icons.Rounded.MarkEmailUnread,
                        contentDescription = if (msg.unread) "Mark as read" else "Mark as unread"
                    )
                }
                IconButton(
                    onClick = onToggleStarred,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("mail_reader_star_btn")
                ) {
                    Icon(
                        imageVector = if (msg.starred) Icons.Rounded.Star else Icons.Rounded.StarBorder,
                        contentDescription = if (msg.starred) "Unstar message" else "Star message",
                        tint = if (msg.starred) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(
                    onClick = onDelete,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("mail_delete_btn")
                ) {
                    Icon(Icons.Rounded.Delete, contentDescription = "Delete message")
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("From: ${msg.from}", style = MaterialTheme.typography.bodySmall)
                    Text("To: ${msg.to}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (msg.sample) {
                    Surface(shape = CircleShape, color = MaterialTheme.colorScheme.secondaryContainer) {
                        Text(
                            "Sample",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                } else if (!msg.senderUid.isNullOrBlank() && !msg.recipientHandle.isNullOrBlank()) {
                    Surface(shape = CircleShape, color = MaterialTheme.colorScheme.primaryContainer) {
                        Text(
                            "Lumen Mail",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                }
            }
            Text(
                text = fmt.format(Date(msg.sentAtMs)),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            HorizontalDivider()

            Text(
                text = msg.body,
                style = MaterialTheme.typography.bodyLarge
            )

            Spacer(Modifier.height(12.dp))

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                when (msg.folder) {
                    MailFolder.DRAFTS.wire -> {
                        Button(onClick = onContinueDraft, modifier = Modifier.testTag("mail_continue_draft_btn")) {
                            Icon(Icons.Rounded.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Edit draft")
                        }
                    }
                    MailFolder.TRASH.wire -> {
                        Button(onClick = onRestore, modifier = Modifier.testTag("mail_restore_btn")) {
                            Icon(Icons.Rounded.RestoreFromTrash, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Restore")
                        }
                        OutlinedButton(onClick = onDelete, modifier = Modifier.testTag("mail_purge_btn")) {
                            Icon(Icons.Rounded.Delete, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Delete forever")
                        }
                    }
                    else -> {
                        Button(onClick = onReply, modifier = Modifier.testTag("mail_reply_btn")) {
                            Icon(Icons.AutoMirrored.Rounded.Reply, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Reply")
                        }
                        OutlinedButton(onClick = onForward, modifier = Modifier.testTag("mail_forward_btn")) {
                            Icon(Icons.AutoMirrored.Rounded.Forward, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Forward")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ContactsDialog(
    contacts: List<LumenContact>,
    onDismiss: () -> Unit,
    onSaveContact: (name: String, email: String, role: String, favorite: Boolean, existingId: String) -> Unit,
    onDeleteContact: (String) -> Unit,
    onComposeToContact: (LumenContact) -> Unit
) {
    var addingOrEditing by remember { mutableStateOf(false) }
    var editingId by remember { mutableStateOf("") }
    var nameDraft by remember { mutableStateOf("") }
    var emailDraft by remember { mutableStateOf("") }
    var roleDraft by remember { mutableStateOf("") }
    var favDraft by remember { mutableStateOf(false) }

    LumenGlassDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Contacts", modifier = Modifier.weight(1f))
                TextButton(
                    onClick = {
                        editingId = ""
                        nameDraft = ""
                        emailDraft = ""
                        roleDraft = ""
                        favDraft = false
                        addingOrEditing = !addingOrEditing
                    },
                    modifier = Modifier.testTag("contacts_add_toggle_btn")
                ) {
                    Icon(Icons.Rounded.PersonAdd, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(if (addingOrEditing) "List" else "Add")
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Done") }
        }
    ) {
            if (addingOrEditing) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = nameDraft,
                        onValueChange = { nameDraft = it },
                        label = { Text("Name") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("contacts_name_input")
                    )
                    OutlinedTextField(
                        value = emailDraft,
                        onValueChange = { emailDraft = it },
                        label = { Text("Email (@lumen.com or external)") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("contacts_email_input")
                    )
                    OutlinedTextField(
                        value = roleDraft,
                        onValueChange = { roleDraft = it },
                        label = { Text("Role / team (optional)") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("contacts_role_input")
                    )
                    Button(
                        onClick = {
                            onSaveContact(nameDraft, emailDraft, roleDraft, favDraft, editingId)
                            addingOrEditing = false
                        },
                        enabled = nameDraft.isNotBlank() && emailDraft.isNotBlank(),
                        modifier = Modifier.testTag("contacts_save_btn")
                    ) {
                        Text(if (editingId.isEmpty()) "Save contact" else "Update contact")
                    }
                }
            } else if (contacts.isEmpty()) {
                Text(
                    "No contacts yet. Add contacts so AI can handle \"share this with John\".",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                LazyColumn(
                    modifier = Modifier.height(300.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(contacts, key = { it.id }) { contact ->
                        GlassCard(shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = contact.name,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = contact.email,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.secondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    if (contact.role.isNotBlank()) {
                                        Text(
                                            text = contact.role,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                                IconButton(
                                    onClick = { onComposeToContact(contact) },
                                    modifier = Modifier.testTag("mail_contact_compose_${contact.id}")
                                ) {
                                    Icon(Icons.AutoMirrored.Rounded.Send, contentDescription = "Mail ${contact.name}", modifier = Modifier.size(18.dp))
                                }
                                IconButton(
                                    onClick = {
                                        editingId = contact.id
                                        nameDraft = contact.name
                                        emailDraft = contact.email
                                        roleDraft = contact.role
                                        favDraft = contact.favorite
                                        addingOrEditing = true
                                    }
                                ) {
                                    Icon(Icons.Rounded.Edit, contentDescription = "Edit ${contact.name}", modifier = Modifier.size(18.dp))
                                }
                                IconButton(
                                    onClick = { onDeleteContact(contact.id) },
                                    modifier = Modifier.testTag("mail_contact_delete_${contact.id}")
                                ) {
                                    Icon(Icons.Rounded.Delete, contentDescription = "Delete ${contact.name}", modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                    }
                }
            }
    }
}
