package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.background
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.PersonAdd
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.data.ai.AiAction
import com.example.data.ai.AiUiState
import com.example.data.model.ClipboardTrayItem
import com.example.data.model.LumenContact
import com.example.data.model.LumenNode
import com.example.data.model.LumenNodeType
import com.example.data.model.LumenSpace
import com.example.data.model.ShareContentResult
import com.example.data.model.VersionSnapshot
import com.example.data.prefs.LumenUserPrefs
import com.example.domain.BitmapUtils
import com.example.domain.LumenPackage
import com.example.background.BackgroundRuntimeSnapshot
import com.example.ui.theme.GlassTier
import com.example.ui.theme.LocalLumenColors
import com.example.ui.theme.LumenCyan
import com.example.ui.theme.LumenMint
import java.text.DateFormat
import java.util.Date

private data class PaletteItem(
    val group: String,
    val label: String,
    val hint: String,
    val tag: String,
    val onRun: () -> Unit
)

@Composable
fun CommandPaletteDialog(
    nodes: List<LumenNode>,
    focusMode: Boolean,
    liteMode: Boolean,
    onDismiss: () -> Unit,
    onOpenNode: (LumenNode) -> Unit,
    onNavigate: (LumenSpace) -> Unit,
    onCreateFile: (LumenNodeType) -> Unit,
    onOpenAssistant: () -> Unit,
    onToggleTheme: () -> Unit,
    onToggleLite: () -> Unit,
    onToggleFocus: () -> Unit,
    onImportDevice: () -> Unit,
    onOpenTray: () -> Unit,
    onComposeMail: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenCapabilitiesInspector: () -> Unit = {},
    desktopPreviewEnabled: Boolean = false,
    onToggleDesktopPreview: () -> Unit = {},
    onOpenModelEndpoint: () -> Unit = {}
) {
    var query by remember { mutableStateOf("") }
    val q = query.trim().lowercase()

    val fileItems = remember(nodes, q) {
        nodes.filter { !it.isFolder && !it.trashed }
            .sortedByDescending { maxOf(it.opened, it.updatedMillis) }
            .filter {
                val previewSnippet = (it.preview["snippet"] as? String).orEmpty().lowercase()
                val previewTitle = (it.preview["title"] as? String).orEmpty().lowercase()
                q.isEmpty() ||
                    it.name.lowercase().contains(q) ||
                    it.tags.any { t -> t.lowercase().contains(q) } ||
                    previewSnippet.contains(q) ||
                    previewTitle.contains(q) ||
                    (it.type == "doc" && LumenPackage.htmlStripToPlain(it.content["html"] as? String ?: "").lowercase().contains(q)) ||
                    (it.type == "code" && (it.content["text"] as? String ?: "").lowercase().contains(q))
            }
            .take(if (q.isEmpty()) 4 else 10)
            .map { node ->
                PaletteItem(
                    group = if (q.isEmpty()) "Recent files" else "Files",
                    label = node.name,
                    hint = node.nodeType.label,
                    tag = "pal_file_${node.id}",
                    onRun = {
                        onDismiss()
                        onOpenNode(node)
                    }
                )
            }
    }

    val staticActions = remember(focusMode, liteMode, desktopPreviewEnabled) {
        buildList<PaletteItem> {
            add(PaletteItem("Create", "New code file", "Code", "pal_new_code") { onDismiss(); onCreateFile(LumenNodeType.CODE) })
            if (!com.example.BuildConfig.DEV_FIRST) {
                add(PaletteItem("Create", "New document", "Docs", "pal_new_doc") { onDismiss(); onCreateFile(LumenNodeType.DOC) })
                add(PaletteItem("Create", "New sheet", "Sheets", "pal_new_sheet") { onDismiss(); onCreateFile(LumenNodeType.SHEET) })
                add(PaletteItem("Create", "New deck", "Slides", "pal_new_slides") { onDismiss(); onCreateFile(LumenNodeType.SLIDES) })
                add(PaletteItem("Create", "Compose email", "Mail", "pal_compose_mail") { onDismiss(); onComposeMail() })
            }
        } + LumenSpace.navigable.map { sp ->
            PaletteItem("Go to", sp.label, "Space", "pal_go_${sp.key}") { onDismiss(); onNavigate(sp) }
        } + listOf(
            PaletteItem("Actions", "Open Luna Core", "AI", "pal_ai") { onDismiss(); onOpenAssistant() },
            PaletteItem("Actions", "Import from device", ".lumen / csv", "pal_import") { onDismiss(); onImportDevice() },
            PaletteItem("Actions", "Show clipboard tray", "Tray", "pal_tray") { onDismiss(); onOpenTray() },
            PaletteItem("Actions", "Toggle theme (dark / light)", "Theme", "pal_theme") { onDismiss(); onToggleTheme() },
            PaletteItem("Actions", "AI model: use your own endpoint", "Ollama / OpenAI / LAN", "pal_model_endpoint") { onDismiss(); onOpenModelEndpoint() },
            PaletteItem("Actions", "Desktop mode preview: ${if (desktopPreviewEnabled) "exit" else "launch"}", "Desktop", "pal_desktop_preview") { onDismiss(); onToggleDesktopPreview() },
            PaletteItem("Actions", "Lite mode: ${if (liteMode) "turn off" else "turn on"}", "Perf", "pal_lite") { onDismiss(); onToggleLite() },
            PaletteItem("Actions", "Focus mode: ${if (focusMode) "exit" else "enter"}", "Focus", "pal_focus") { onDismiss(); onToggleFocus() },
            PaletteItem("Actions", "Capabilities & MCP inspector", "CLI / MCP", "pal_capabilities") { onDismiss(); onOpenCapabilitiesInspector() },
            PaletteItem("Actions", "Settings", "Account", "pal_settings") { onDismiss(); onOpenSettings() }
        )
    }

    val filteredActions = remember(staticActions, q) {
        if (q.isEmpty()) staticActions
        else staticActions.filter { (it.group + " " + it.label).lowercase().contains(q) }
    }

    val combined = remember(fileItems, filteredActions, q) {
        if (q.isEmpty()) filteredActions.take(4) + fileItems + filteredActions.drop(4)
        else fileItems + filteredActions
    }

    val ext = LocalLumenColors.current
    val backdropInteraction = remember { MutableInteractionSource() }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(ext.glassModalScrim),
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clickable(
                        interactionSource = backdropInteraction,
                        indication = null,
                        onClick = onDismiss
                    )
            )
            GlassCard(
                tier = GlassTier.ELEVATED,
                shape = RoundedCornerShape(26.dp),
                accentColor = LumenCyan,
                modifier = Modifier
                    .padding(horizontal = 18.dp, vertical = 24.dp)
                    .widthIn(max = 520.dp)
                    .fillMaxWidth()
                    .pointerInput(Unit) { detectTapGestures {} }
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        placeholder = { Text("Search files or type a command…") },
                        leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                        singleLine = true,
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("palette_search_input")
                    )
                    Spacer(Modifier.height(10.dp))
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 380.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        if (combined.isEmpty()) {
                            item {
                                Text(
                                    "No matches found.",
                                    modifier = Modifier.padding(16.dp),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        } else {
                            var lastGroup = ""
                            combined.forEach { entry ->
                                if (entry.group != lastGroup) {
                                    lastGroup = entry.group
                                    item(key = "grp_$lastGroup") {
                                        Text(
                                            text = lastGroup.uppercase(),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.padding(top = 8.dp, bottom = 2.dp, start = 4.dp)
                                        )
                                    }
                                }
                                item(key = "${entry.tag}_${entry.label}") {
                                    Surface(
                                        onClick = entry.onRun,
                                        shape = RoundedCornerShape(12.dp),
                                        color = ext.glassSurface,
                                        border = BorderStroke(0.75.dp, ext.glassBorder),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag(entry.tag)
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 11.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = entry.label,
                                                style = MaterialTheme.typography.bodyMedium,
                                                modifier = Modifier.weight(1f),
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                text = entry.hint,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.secondary
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun AssistantBottomSheet(
    currentSpace: LumenSpace,
    activeFileName: String? = null,
    activeCellRef: String,
    aiState: AiUiState,
    lastAction: AiAction?,
    actionsTaken: List<String> = emptyList(),
    canUndoAi: Boolean = false,
    shareResult: ShareContentResult? = null,
    contacts: List<LumenContact> = emptyList(),
    onDismiss: () -> Unit,
    onRunAction: (AiAction, String) -> Unit,
    onStop: () -> Unit,
    onApplyResult: () -> Unit,
    onUndoAi: () -> Unit = {},
    onPickShareContact: (LumenContact, String) -> Unit = { _, _ -> },
    onQuickAddAndShare: (name: String, email: String, note: String) -> Unit = { _, _, _ -> },
    onShareViaDeviceApps: (subject: String, body: String) -> Unit = { _, _ -> },
    onUpdateContactEmailAndRetry: (contact: LumenContact, newEmail: String, note: String) -> Unit = { _, _, _ -> },
    onClearShareResult: () -> Unit = {},
    onAddTray: (String) -> Unit,
    chatHistory: List<com.example.ui.LunaChatMessage> = emptyList(),
    onClearChatHistory: () -> Unit = {}
) {
    val clipboard = LocalClipboardManager.current
    var promptText by remember { mutableStateOf("") }
    var shareBarOpen by remember { mutableStateOf(false) }

    val actions = remember(currentSpace) {
        when (currentSpace) {
            LumenSpace.DOCS -> listOf(
                AiAction.SUMMARIZE, AiAction.REWRITE, AiAction.GRAMMAR,
                AiAction.OFFLINE_SUMMARY, AiAction.OFFLINE_COUNT
            )
            LumenSpace.SHEETS -> listOf(AiAction.FORMULA, AiAction.OFFLINE_FORMULA)
            LumenSpace.MAIL -> listOf(AiAction.EMAIL, AiAction.OFFLINE_EMAIL)
            LumenSpace.SLIDES -> listOf(AiAction.OUTLINE, AiAction.OFFLINE_OUTLINE)
            LumenSpace.CODE -> listOf(AiAction.EXPLAIN, AiAction.OFFLINE_EXPLAIN)
            else -> listOf(AiAction.ASK, AiAction.OFFLINE_COUNT)
        }
    }

    val placeholder = when (currentSpace) {
        LumenSpace.DOCS -> "e.g. \"Add a launch checklist\", \"Make this concise\", or \"Share with John\""
        LumenSpace.SHEETS -> "e.g. \"Put total of B2:B6 in B7\", or \"Share this sheet with Ava\""
        LumenSpace.SLIDES -> "e.g. \"Add a slide on Q4 goals\", \"Use sunset theme\", or \"Share with John\""
        LumenSpace.MAIL -> "e.g. \"Email Ava about tomorrow's demo\" or ask Luna"
        LumenSpace.CODE -> "e.g. \"Refactor for clarity\", \"Explain\", or \"Share with Marco\""
        else -> "Tell me what to do on screen or say \"Share with John\""
    }

    LumenGlassBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.AutoAwesome, contentDescription = null, tint = MaterialTheme.colorScheme.secondary)
                Spacer(Modifier.width(8.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text("Luna", style = MaterialTheme.typography.titleLarge)
                    Text(
                        text = buildString {
                            append("Live: ${currentSpace.label}")
                            if (!activeFileName.isNullOrBlank()) append(" · $activeFileName")
                            if (currentSpace == LumenSpace.SHEETS) append(" ($activeCellRef)")
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.secondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (canUndoAi) {
                    TextButton(
                        onClick = onUndoAi,
                        modifier = Modifier.testTag("ai_undo_button")
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.Undo, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Undo AI")
                    }
                }
            }

            // Organized clear options with descriptions
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Surface(
                    onClick = { shareBarOpen = !shareBarOpen },
                    shape = RoundedCornerShape(14.dp),
                    color = if (shareBarOpen) MaterialTheme.colorScheme.secondary.copy(alpha = 0.14f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                    border = BorderStroke(0.8.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("ai_chip_share_contacts")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(Icons.Rounded.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Share with Contact", style = MaterialTheme.typography.labelLarge)
                            Text(
                                "Send this ${activeFileName ?: currentSpace.label} to a saved contact or another app.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
                actions.forEach { act ->
                    val selected = lastAction == act
                    Surface(
                        onClick = { onRunAction(act, promptText) },
                        shape = RoundedCornerShape(14.dp),
                        color = when {
                            selected -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f)
                            act.isOffline -> LumenMint.copy(alpha = 0.12f)
                            else -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
                        },
                        border = BorderStroke(0.8.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("ai_chip_${act.wire}")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(act.label, style = MaterialTheme.typography.labelLarge)
                                Text(
                                    act.description,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Text(
                                text = if (act.isOffline) "Offline" else "Gemini",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (act.isOffline) LumenMint else MaterialTheme.colorScheme.secondary
                            )
                        }
                    }
                }
            }

            AnimatedVisibility(visible = shareBarOpen && contacts.isNotEmpty()) {
                GlassCard(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp)) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            "Tap a contact to send the active ${activeFileName ?: currentSpace.label}:",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            contacts.forEach { contact ->
                                AssistChip(
                                    onClick = {
                                        shareBarOpen = false
                                        onPickShareContact(contact, "")
                                    },
                                    label = { Text(contact.name) },
                                    modifier = Modifier.testTag("ai_quick_share_${contact.id}")
                                )
                            }
                        }
                    }
                }
            }

            if (chatHistory.isNotEmpty()) {
                GlassCard(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp)) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = "Conversation (${chatHistory.size})",
                                style = MaterialTheme.typography.labelMedium,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(
                                onClick = onClearChatHistory,
                                modifier = Modifier.heightIn(min = 48.dp)
                            ) { Text("Clear") }
                        }
                        chatHistory.takeLast(8).forEach { msg ->
                            Text(
                                text = "${if (msg.isUser) "You" else "Luna"}: ${msg.text}",
                                style = MaterialTheme.typography.bodySmall,
                                color = if (msg.isUser) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            }

            OutlinedTextField(
                value = promptText,
                onValueChange = { promptText = it },
                placeholder = { Text(placeholder) },
                minLines = 2,
                maxLines = 4,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("ai_prompt_input")
            )

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = {
                        val outgoing = promptText
                        promptText = ""
                        onRunAction(AiAction.AGENT, outgoing)
                    },
                    enabled = aiState !is AiUiState.Loading && aiState !is AiUiState.Streaming,
                    modifier = Modifier.testTag("ai_run_button")
                ) {
                    Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Do on screen")
                }
                if (aiState is AiUiState.Loading || aiState is AiUiState.Streaming) {
                    OutlinedButton(onClick = onStop, modifier = Modifier.testTag("ai_stop_button")) {
                        Icon(Icons.Rounded.Stop, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Stop")
                    }
                }
            }

            // Interactive Share Outcome Card (disambiguation, quick-add missing contact, device share)
            if (shareResult != null) {
                ShareResultCard(
                    result = shareResult,
                    onPickContact = { c, note -> onPickShareContact(c, note) },
                    onQuickAddAndShare = onQuickAddAndShare,
                    onShareDeviceApps = onShareViaDeviceApps,
                    onUpdateEmailRetry = onUpdateContactEmailAndRetry,
                    onDismiss = onClearShareResult
                )
            }

            // Live Executed Operations Summary Card
            if (actionsTaken.isNotEmpty()) {
                GlassCard(
                    strong = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("ai_actions_taken_card")
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                Icons.Rounded.CheckCircle,
                                contentDescription = null,
                                tint = LumenMint,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                "Applied directly to screen",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.weight(1f)
                            )
                            if (canUndoAi) {
                                TextButton(onClick = onUndoAi) { Text("Undo") }
                            }
                        }
                        actionsTaken.forEach { step ->
                            Text(
                                text = "• $step",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            when (aiState) {
                AiUiState.Idle -> Unit
                AiUiState.Loading -> {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.padding(vertical = 8.dp)
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                        Text("Working on ${currentSpace.label}…", style = MaterialTheme.typography.bodyMedium)
                    }
                }
                is AiUiState.Streaming -> {
                    GlassCard(modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = aiState.text + " ▍",
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(14.dp)
                        )
                    }
                }
                is AiUiState.Success -> {
                    GlassCard(modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = aiState.text,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(14.dp)
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (lastAction != null &&
                            lastAction != AiAction.AGENT &&
                            lastAction != AiAction.OFFLINE_COUNT &&
                            lastAction != AiAction.OFFLINE_EXPLAIN
                        ) {
                            val insertLbl = when (lastAction) {
                                AiAction.FORMULA, AiAction.OFFLINE_FORMULA -> "Put in cell"
                                AiAction.EMAIL, AiAction.OFFLINE_EMAIL -> "Open compose"
                                AiAction.OUTLINE, AiAction.OFFLINE_OUTLINE -> "Create slides"
                                AiAction.REWRITE, AiAction.GRAMMAR -> "Apply"
                                else -> "Insert"
                            }
                            Button(
                                onClick = onApplyResult,
                                modifier = Modifier.testTag("ai_apply_button")
                            ) {
                                Text(insertLbl)
                            }
                        }
                        OutlinedButton(
                            onClick = {
                                clipboard.setText(AnnotatedString(aiState.text))
                                onAddTray(aiState.text)
                            },
                            modifier = Modifier.testTag("ai_copy_button")
                        ) {
                            Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Copy")
                        }
                    }
                }
                is AiUiState.Error -> {
                    val ext = LocalLumenColors.current
                    Surface(
                        color = com.example.ui.theme.LumenCoral.copy(alpha = if (ext.isDark) 0.16f else 0.12f),
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, com.example.ui.theme.LumenCoral.copy(alpha = 0.45f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = aiState.message,
                            color = if (ext.isDark) Color(0xFFFFD8E0) else MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun ShareResultCard(
    result: ShareContentResult,
    onPickContact: (LumenContact, String) -> Unit,
    onQuickAddAndShare: (name: String, email: String, note: String) -> Unit,
    onShareDeviceApps: (subject: String, body: String) -> Unit,
    onUpdateEmailRetry: (LumenContact, String, String) -> Unit,
    onDismiss: () -> Unit
) {
    GlassCard(
        tier = GlassTier.STANDARD,
        shape = RoundedCornerShape(16.dp),
        accentColor = LumenCyan,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("ai_share_card")
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            when (result) {
                is ShareContentResult.Sent -> {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.testTag("share_sent_card")
                    ) {
                        Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = LumenMint, modifier = Modifier.size(18.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(result.contact.name, style = MaterialTheme.typography.titleSmall)
                            Text(
                                result.summary,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        IconButton(onClick = onDismiss) {
                            Icon(Icons.Rounded.Close, contentDescription = "Dismiss")
                        }
                    }
                }
                is ShareContentResult.Ambiguous -> {
                    Text(
                        "Multiple contacts match \"${result.query}\":",
                        style = MaterialTheme.typography.titleSmall
                    )
                    result.candidates.forEach { cand ->
                        Surface(
                            onClick = { onPickContact(cand, result.note) },
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("share_pick_contact_${cand.id}")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(cand.name, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                                    Text(cand.email, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                Icon(Icons.AutoMirrored.Rounded.Send, contentDescription = "Share", modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                }
                is ShareContentResult.ContactMissing -> {
                    var nameDraft by remember(result.query) { mutableStateOf(result.query.replaceFirstChar { it.uppercase() }) }
                    var emailDraft by remember(result.query) {
                        mutableStateOf(
                            "${result.query.trim().lowercase().replace(Regex("[^a-z0-9._-]"), "")}@lumen.com"
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(Icons.Rounded.PersonAdd, contentDescription = null, modifier = Modifier.size(18.dp))
                        Text("Add \"${result.query}\" & share", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                    }
                    OutlinedTextField(
                        value = nameDraft,
                        onValueChange = { nameDraft = it },
                        label = { Text("Name") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("share_missing_name_input")
                    )
                    OutlinedTextField(
                        value = emailDraft,
                        onValueChange = { emailDraft = it },
                        label = { Text("Email (@lumen.com or external)") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("share_missing_email_input")
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { onQuickAddAndShare(nameDraft, emailDraft, result.note) },
                            modifier = Modifier.testTag("share_missing_send_btn")
                        ) {
                            Text("Save & Share")
                        }
                        TextButton(onClick = onDismiss) { Text("Cancel") }
                    }
                }
                is ShareContentResult.RecipientUnregistered -> {
                    var editingEmail by remember { mutableStateOf(false) }
                    var newEmail by remember(result.contact.email) { mutableStateOf(result.contact.email) }
                    Text(
                        "${result.contact.name} (${result.contact.email}) isn't claimed in Lumen Mail yet.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (editingEmail) {
                        OutlinedTextField(
                            value = newEmail,
                            onValueChange = { newEmail = it },
                            label = { Text("Updated email address") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { onShareDeviceApps(result.subject, result.body) },
                            modifier = Modifier.testTag("share_device_apps_btn")
                        ) {
                            Icon(Icons.Rounded.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Share via apps")
                        }
                        OutlinedButton(onClick = {
                            if (editingEmail) {
                                onUpdateEmailRetry(result.contact, newEmail, "")
                                editingEmail = false
                            } else {
                                editingEmail = true
                            }
                        }) {
                            Text(if (editingEmail) "Retry send" else "Edit email")
                        }
                    }
                }
                is ShareContentResult.Error -> {
                    Text(result.message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ClipboardTrayBottomSheet(
    items: List<ClipboardTrayItem>,
    currentSpace: LumenSpace,
    onDismiss: () -> Unit,
    onInsert: (ClipboardTrayItem) -> Unit,
    onRemove: (String) -> Unit,
    onClear: () -> Unit
) {
    LumenGlassBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.ContentPaste, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("Clipboard Tray", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                if (items.isNotEmpty()) {
                    TextButton(onClick = onClear, modifier = Modifier.testTag("tray_clear_button")) {
                        Text("Clear")
                    }
                }
            }
            Text(
                "Insert goes directly into ${currentSpace.label}.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            if (items.isEmpty()) {
                Text(
                    "Tray is empty — copy cells, text, slides, or images from any space.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 20.dp)
                )
            } else {
                LazyColumn(
                    modifier = Modifier.heightIn(max = 360.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(items, key = { it.id }) { item ->
                        GlassCard(modifier = Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                when (item) {
                                    is ClipboardTrayItem.ImageItem -> {
                                        val bmp by produceState<ImageBitmap?>(initialValue = null, item.dataUrl) {
                                            value = BitmapUtils.decodeImageBitmap(item.dataUrl)
                                        }
                                        if (bmp != null) {
                                            Image(
                                                bitmap = bmp!!,
                                                contentDescription = "Copied image",
                                                contentScale = ContentScale.Crop,
                                                modifier = Modifier
                                                    .size(48.dp)
                                                    .clip(RoundedCornerShape(8.dp))
                                            )
                                        }
                                    }
                                    else -> Unit
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    val kindLbl = when (item) {
                                        is ClipboardTrayItem.ImageItem -> "Image"
                                        is ClipboardTrayItem.TableItem -> "Cells ${item.rows.size}×${item.rows.firstOrNull()?.size ?: 0}"
                                        is ClipboardTrayItem.TextItem -> "Text"
                                    }
                                    val preview = when (item) {
                                        is ClipboardTrayItem.TextItem -> item.text.take(110)
                                        is ClipboardTrayItem.TableItem -> item.rows.take(2).joinToString(" / ") { it.joinToString(" | ") }
                                        is ClipboardTrayItem.ImageItem -> "Image snapshot"
                                    }
                                    Text(
                                        "$kindLbl · from ${item.fromSpace}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Text(
                                        preview,
                                        style = MaterialTheme.typography.bodyMedium,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Button(
                                    onClick = { onInsert(item) },
                                    modifier = Modifier.testTag("tray_insert_${item.id}")
                                ) {
                                    Text("Insert")
                                }
                                IconButton(onClick = { onRemove(item.id) }) {
                                    Icon(Icons.Rounded.Close, contentDescription = "Remove")
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun SettingsDialog(
    prefs: LumenUserPrefs,
    userEmail: String?,
    userName: String?,
    userLumenEmail: String,
    fileCount: Int,
    isLocalMode: Boolean = false,
    isSigningIn: Boolean = false,
    authErrorMessage: String? = null,
    onDismiss: () -> Unit,
    onUpdateDisplayName: (String) -> Unit = {},
    onToggleTheme: () -> Unit,
    onToggleLite: () -> Unit,
    onResetLiteAuto: () -> Unit = {},
    onToggleDesktopPreview: () -> Unit = {},
    backgroundState: BackgroundRuntimeSnapshot = BackgroundRuntimeSnapshot(),
    onToggleBackgroundPersistence: (Boolean) -> Unit = {},
    onOpenBackgroundInspector: () -> Unit = {},
    onOpenCapabilitiesInspector: () -> Unit = {},
    onImportDevice: () -> Unit,
    onGoogleSignIn: (() -> Unit)? = null,
    onSignOut: () -> Unit
) {
    val ext = LocalLumenColors.current
    var editingName by remember { mutableStateOf(false) }
    var nameDraft by remember(userName) { mutableStateOf(userName.orEmpty()) }
    val avatarInitial = remember(userName, userEmail) {
        (userName?.firstOrNull() ?: userEmail?.firstOrNull() ?: 'L').uppercaseChar().toString()
    }

    LumenGlassDialog(
        onDismissRequest = onDismiss,
        title = { Text("Settings") },
        confirmButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.testTag("settings_close_btn")) {
                Text("Done")
            }
        }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 460.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            GlassCard(
                tier = GlassTier.STANDARD,
                accentColor = if (isLocalMode) null else LumenMint,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (editingName) {
                        OutlinedTextField(
                            value = nameDraft,
                            onValueChange = { nameDraft = it },
                            label = { Text("Display name") },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("settings_name_input")
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick = { editingName = false }) {
                                Text("Cancel")
                            }
                            Button(
                                onClick = {
                                    onUpdateDisplayName(nameDraft)
                                    editingName = false
                                },
                                modifier = Modifier.testTag("settings_save_name_btn")
                            ) {
                                Text("Save name")
                            }
                        }
                    } else {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Surface(
                                shape = CircleShape,
                                color = (if (isLocalMode) LumenCyan else LumenMint).copy(alpha = 0.22f),
                                border = BorderStroke(
                                    1.dp,
                                    (if (isLocalMode) LumenCyan else LumenMint).copy(alpha = 0.55f)
                                ),
                                modifier = Modifier.size(36.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Text(
                                        text = avatarInitial,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = userName ?: "Signed-in User",
                                    style = MaterialTheme.typography.titleMedium
                                )
                                Surface(
                                    shape = CircleShape,
                                    color = (if (isLocalMode) LumenCyan else LumenMint).copy(alpha = 0.14f),
                                    border = BorderStroke(
                                        0.75.dp,
                                        (if (isLocalMode) LumenCyan else LumenMint).copy(alpha = 0.42f)
                                    ),
                                    modifier = Modifier.testTag("settings_auth_status_badge")
                                ) {
                                    Text(
                                        text = if (isLocalMode) "Local Session" else "Signed in with Google",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (isLocalMode) LumenCyan else LumenMint,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                    )
                                }
                            }
                            TextButton(
                                onClick = { editingName = true },
                                modifier = Modifier.testTag("settings_edit_name_btn")
                            ) {
                                Text("Edit")
                            }
                        }
                    }
                    Text(
                        text = userLumenEmail,
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.testTag("settings_lumen_email")
                    )
                    if (!userEmail.isNullOrBlank()) {
                        Text(
                            userEmail,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = if (isLocalMode) "$fileCount files in local preview (not synced)" else "$fileCount files & folders synced to Firestore",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.secondary
                    )
                }
            }

            if (isLocalMode && onGoogleSignIn != null) {
                if (!authErrorMessage.isNullOrBlank()) {
                    Surface(
                        color = com.example.ui.theme.LumenCoral.copy(alpha = if (ext.isDark) 0.16f else 0.12f),
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, com.example.ui.theme.LumenCoral.copy(alpha = 0.45f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("settings_auth_error")
                    ) {
                        Text(
                            text = authErrorMessage,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (ext.isDark) Color(0xFFFFD8E0) else MaterialTheme.colorScheme.error,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }
                Button(
                    onClick = onGoogleSignIn,
                    enabled = !isSigningIn,
                    shape = CircleShape,
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.30f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("settings_google_signin_btn")
                ) {
                    if (isSigningIn) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = Color.White
                        )
                        Spacer(Modifier.width(8.dp))
                        Text("Signing in with Google…")
                    } else {
                        Icon(Icons.Rounded.CheckCircle, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Sign in with Google")
                    }
                }
            }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Dark glass theme", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            "Switch between deep space and crisp light aurora",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = prefs.darkTheme,
                        onCheckedChange = { onToggleTheme() },
                        modifier = Modifier.testTag("settings_dark_switch")
                    )
                }

                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Lite mode", style = MaterialTheme.typography.bodyMedium)
                            val liteSub = when {
                                prefs.liteModeOverride == null && prefs.liteMode ->
                                    "Auto-enabled for battery saver / low-RAM device"
                                prefs.liteModeOverride == null ->
                                    "Automatic (adapts to power saver & hardware)"
                                else ->
                                    "Manual override active"
                            }
                            Text(
                                liteSub,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = prefs.liteMode,
                            onCheckedChange = { onToggleLite() },
                            modifier = Modifier.testTag("settings_lite_switch")
                        )
                    }
                    if (prefs.liteModeOverride != null) {
                        TextButton(
                            onClick = onResetLiteAuto,
                            modifier = Modifier.testTag("settings_lite_auto_btn")
                        ) {
                            Text("Reset Lite mode to Automatic")
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Desktop Mode Preview", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            "Preview external monitor desktop shell & phone keyboard/touchpad",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = prefs.desktopPreviewEnabled,
                        onCheckedChange = { onToggleDesktopPreview() },
                        modifier = Modifier.testTag("settings_desktop_preview_switch")
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Persistent Background OS", style = MaterialTheme.typography.bodyMedium)
                        val bgSubtitle = if (backgroundState.config.persistentEnabled) {
                            buildString {
                                append("WorkManager every ${backgroundState.config.intervalMinutes}m")
                                if (backgroundState.daemonRunning) append(" · Daemon active")
                                append(" · ${backgroundState.sweepCount} sweep(s)")
                            }
                        } else {
                            "Keep WorkManager sweeps, snapshots & scheduled jobs running"
                        }
                        Text(
                            bgSubtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = backgroundState.config.persistentEnabled,
                        onCheckedChange = onToggleBackgroundPersistence,
                        modifier = Modifier.testTag("settings_background_os_switch")
                    )
                }

                GlassCard(
                    tier = GlassTier.STANDARD,
                    shape = RoundedCornerShape(16.dp),
                    accentColor = LumenCyan,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("settings_luna_moderation_status")
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            "Luna Core Autonomous Engine",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            "Self-contained · Zero external AI · Filters & Moderation: OFF (Unrestricted)",
                            style = MaterialTheme.typography.bodySmall,
                            color = LumenCyan
                        )
                    }
                }

                HorizontalDivider()

                OutlinedButton(
                    onClick = { onDismiss(); onOpenCapabilitiesInspector() },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("settings_capabilities_btn")
                ) {
                    Text("Capabilities & MCP Inspector")
                }

                OutlinedButton(
                    onClick = { onDismiss(); onOpenBackgroundInspector() },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("settings_open_background_btn")
                ) {
                    Text("Manage Background OS & Bus")
                }

                OutlinedButton(
                    onClick = { onDismiss(); onImportDevice() },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("settings_import_btn")
                ) {
                    Text("Import .lumen / CSV / HTML / Image")
                }

                OutlinedButton(
                    onClick = { onDismiss(); onSignOut() },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("settings_signout_btn")
                ) {
                    Icon(Icons.AutoMirrored.Rounded.Logout, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(if (isLocalMode) "Exit local preview & sign in" else "Sign out")
                }
        }
    }
}

@Composable
fun VersionHistoryDialog(
    node: LumenNode,
    onLoadRevisions: suspend (String) -> List<VersionSnapshot> = { emptyList() },
    onDismiss: () -> Unit,
    onRestoreSnapshot: (Map<String, Any?>) -> Unit
) {
    val fmt = remember { DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT) }
    val revisions by produceState<List<VersionSnapshot>?>(initialValue = null, node.id) {
        val loaded = try {
            onLoadRevisions(node.id)
        } catch (_: Exception) {
            emptyList()
        }
        value = if (loaded.isNotEmpty()) {
            loaded.filter { it.kind != "original" }.reversed()
        } else {
            node.history.mapNotNull { entry ->
                val t = (entry["t"] as? Number)?.toLong() ?: return@mapNotNull null
                @Suppress("UNCHECKED_CAST")
                val content = entry["content"] as? Map<String, Any?> ?: return@mapNotNull null
                VersionSnapshot(t = t, content = content)
            }.reversed()
        }
    }

    LumenGlassDialog(
        onDismissRequest = onDismiss,
        title = { Text("Version History") },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        }
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "${node.name} — snapshots are kept automatically every minute.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                val list = revisions
                when {
                    list == null -> {
                        Row(
                            modifier = Modifier.padding(vertical = 16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                            Text("Loading revisions…", style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                    list.isEmpty() -> {
                        Text(
                            "No earlier versions yet. Keep editing and snapshots will appear here.",
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(vertical = 12.dp)
                        )
                    }
                    else -> {
                        LazyColumn(
                            modifier = Modifier.heightIn(max = 280.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            items(list) { snap ->
                                GlassCard(modifier = Modifier.fillMaxWidth()) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = fmt.format(Date(snap.t)),
                                            style = MaterialTheme.typography.bodyMedium,
                                            modifier = Modifier.weight(1f)
                                        )
                                        TextButton(onClick = {
                                            onRestoreSnapshot(snap.content)
                                            onDismiss()
                                        }) {
                                            Text("Restore")
                                        }
                                    }
                                }
                            }
                        }
                    }
            }
        }
    }
}

@Composable
fun TextPromptDialog(
    title: String,
    initialValue: String,
    placeholder: String = "",
    confirmLabel: String = "OK",
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var value by remember(initialValue) { mutableStateOf(initialValue) }
    LumenGlassDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        confirmButton = {
            Button(
                onClick = {
                    onConfirm(value)
                    onDismiss()
                },
                modifier = Modifier.testTag("prompt_dialog_confirm")
            ) {
                Text(confirmLabel)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    ) {
        OutlinedTextField(
            value = value,
            onValueChange = { value = it },
            placeholder = { if (placeholder.isNotEmpty()) Text(placeholder) },
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("prompt_dialog_input")
        )
    }
}

@Composable
fun MoveNodeDialog(
    node: LumenNode,
    allNodes: List<LumenNode>,
    onDismiss: () -> Unit,
    onMoveTo: (String) -> Unit
) {
    val folders = remember(allNodes, node) {
        allNodes.filter { it.isFolder && !it.trashed && it.id != node.id }.sortedBy { it.name.lowercase() }
    }
    LumenGlassDialog(
        onDismissRequest = onDismiss,
        title = { Text("Move “${node.name}”") },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    ) {
        LazyColumn(
            modifier = Modifier.heightIn(max = 300.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { onMoveTo("root"); onDismiss() }
                        .padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Rounded.Home, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(10.dp))
                    Text("My files (root)")
                }
            }
            items(folders, key = { it.id }) { folder ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { onMoveTo(folder.id); onDismiss() }
                        .padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Rounded.Folder, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(10.dp))
                    Text(folder.name)
                }
            }
        }
    }
}
