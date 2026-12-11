package com.example.ui.screens

import android.os.Build
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.FindReplace
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.VerticalSplit
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.data.model.ClipboardTrayItem
import com.example.data.model.LumenNode
import com.example.domain.LumenDefaults
import com.example.domain.TerminalSessionState
import com.example.os.MountedExternalDevice
import com.example.ui.components.GlassCard
import com.example.ui.components.LumenGlassDropdownMenu
import com.example.ui.components.TerminalMultiPaneView
import com.example.ui.components.syntaxHighlightTransformation
import com.example.ui.theme.GlassTier
import com.example.ui.theme.LocalLumenColors
import com.example.ui.theme.MonoFontFamily
import java.io.ByteArrayInputStream
import java.util.Locale

private val CODE_LANGS = listOf("html", "js", "css", "json", "py", "kt", "md", "txt")

enum class CodeViewMode {
    EDITOR,
    TERMINAL,
    SPLIT
}

@Composable
fun CodeScreen(
    node: LumenNode?,
    activeContent: Map<String, Any?> = node?.content ?: emptyMap(),
    previewOpen: Boolean,
    terminalState: TerminalSessionState = TerminalSessionState(),
    terminalPrompt: String = "luna@luna-osx:~ (main)$",
    allNodes: List<LumenNode> = emptyList(),
    onRunTerminalCommand: (String) -> Unit = {},
    onClearTerminal: () -> Unit = {},
    onAutocompleteTerminal: (String) -> Pair<String, List<String>> = { it to emptyList() },
    terminalSessions: List<TerminalSessionState> = emptyList(),
    activeTerminalTabId: String = terminalState.sessionId,
    splitTerminalTabId: String? = null,
    externalDevices: List<MountedExternalDevice> = emptyList(),
    onSelectTerminalTab: (String) -> Unit = {},
    onAddTerminalTab: () -> Unit = {},
    onCloseTerminalTab: (String) -> Unit = {},
    onToggleTerminalSplit: () -> Unit = {},
    onRunTerminalCommandInTab: (String, String) -> Unit = { _, cmd -> onRunTerminalCommand(cmd) },
    onClearTerminalInTab: (String) -> Unit = { onClearTerminal() },
    onAutocompleteTerminalInTab: (String, String) -> Pair<String, List<String>> = { _, raw -> onAutocompleteTerminal(raw) },
    onMountExternal: (String) -> Unit = {},
    onRefreshExternal: () -> Unit = {},
    onCreateCode: () -> Unit,
    onRenameNode: (LumenNode, String) -> Unit,
    onTogglePreview: () -> Unit,
    onSaveContent: (LumenNode, Map<String, Any?>, Boolean) -> Unit,
    onSaveNow: (LumenNode, Map<String, Any?>) -> Unit = { _, _ -> },
    onCopyToTray: (ClipboardTrayItem) -> Unit,
    onExportSource: (LumenNode, String) -> Unit,
    onExportLumen: (LumenNode) -> Unit,
    onOpenHistory: (LumenNode) -> Unit,
    onOpenCapabilitiesInspector: () -> Unit = {},
    onAnalyzeCode: (LumenNode) -> Unit = {},
    onRunCodeTests: (LumenNode) -> Unit = {},
    onAskLunaAboutCode: (LumenNode?) -> Unit = {},
    onSelfRepairWorkspace: () -> Unit = {},
    onShowToast: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    var viewMode by remember { mutableStateOf(CodeViewMode.SPLIT) }

    if (node == null && viewMode == CodeViewMode.EDITOR) {
        Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(onClick = onCreateCode, modifier = Modifier.testTag("code_create_empty")) {
                    Icon(Icons.Rounded.Add, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("New Code File")
                }
                OutlinedButton(
                    onClick = { viewMode = CodeViewMode.TERMINAL },
                    modifier = Modifier.testTag("code_open_terminal_empty")
                ) {
                    Icon(Icons.Rounded.Terminal, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("Terminal")
                }
            }
        }
        return
    }

    val remoteText = activeContent["text"] as? String ?: ""
    val remoteLang = activeContent["lang"] as? String ?: "html"

    var titleText by remember(node?.id, node?.name) { mutableStateOf(node?.name ?: "") }
    var codeText by remember(node?.id) { mutableStateOf(remoteText) }
    var lang by remember(node?.id) { mutableStateOf(remoteLang) }
    var langMenuOpen by remember { mutableStateOf(false) }
    var moreMenuOpen by remember { mutableStateOf(false) }

    LaunchedEffect(node?.id, remoteText, remoteLang) {
        if (remoteText != codeText) codeText = remoteText
        if (remoteLang != lang) lang = remoteLang
    }

    val lines = remember(codeText) { maxOf(1, codeText.lines().size) }
    val ext = LocalLumenColors.current

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 14.dp)
            .padding(bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // Unified Code + Terminal Header Card
        GlassCard(shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (node != null && viewMode != CodeViewMode.TERMINAL) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        OutlinedTextField(
                            value = titleText,
                            onValueChange = { titleText = it },
                            singleLine = true,
                            label = { Text("Filename") },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("code_title_input")
                        )
                        if (titleText.trim() != node.name && titleText.trim().isNotEmpty()) {
                            Button(onClick = { onRenameNode(node, titleText) }) { Text("Save") }
                        }
                        Box {
                            OutlinedButton(
                                onClick = { langMenuOpen = true },
                                modifier = Modifier.testTag("code_lang_btn")
                            ) {
                                Text(lang.uppercase())
                            }
                            LumenGlassDropdownMenu(expanded = langMenuOpen, onDismissRequest = { langMenuOpen = false }) {
                                CODE_LANGS.forEach { l ->
                                    DropdownMenuItem(
                                        text = { Text(l.uppercase()) },
                                        onClick = {
                                            lang = l
                                            langMenuOpen = false
                                            onSaveContent(node, mapOf("text" to codeText, "lang" to l), true)
                                        }
                                    )
                                }
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    FilterChip(
                        selected = viewMode == CodeViewMode.EDITOR,
                        onClick = { viewMode = CodeViewMode.EDITOR },
                        leadingIcon = { Icon(Icons.Rounded.Code, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        label = { Text("Editor") },
                        modifier = Modifier.testTag("code_tab_editor")
                    )
                    FilterChip(
                        selected = viewMode == CodeViewMode.TERMINAL,
                        onClick = { viewMode = CodeViewMode.TERMINAL },
                        leadingIcon = { Icon(Icons.Rounded.Terminal, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        label = { Text("Terminal") },
                        modifier = Modifier.testTag("code_tab_terminal")
                    )
                    FilterChip(
                        selected = viewMode == CodeViewMode.SPLIT,
                        onClick = { viewMode = CodeViewMode.SPLIT },
                        leadingIcon = { Icon(Icons.Rounded.VerticalSplit, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        label = { Text("Split") },
                        modifier = Modifier.testTag("code_tab_split")
                    )
                    FilterChip(
                        selected = false,
                        onClick = { onAskLunaAboutCode(node) },
                        leadingIcon = { Icon(Icons.Rounded.Terminal, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        label = { Text("Ask Luna") },
                        modifier = Modifier.testTag("code_ask_luna_btn")
                    )
                    FilterChip(
                        selected = false,
                        onClick = onSelfRepairWorkspace,
                        leadingIcon = { Icon(Icons.Rounded.FindReplace, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        label = { Text("Self-Repair") },
                        modifier = Modifier.testTag("code_self_repair_btn")
                    )

                    if (node != null && viewMode != CodeViewMode.TERMINAL) {
                        FilterChip(
                            selected = previewOpen,
                            onClick = onTogglePreview,
                            leadingIcon = { Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp)) },
                            label = { Text(if (previewOpen) "Code View" else "Preview") },
                            modifier = Modifier.testTag("code_preview_toggle")
                        )
                        IconButton(
                            onClick = { onSaveNow(node, mapOf("text" to codeText, "lang" to lang)) },
                            modifier = Modifier.testTag("code_save_content_btn")
                        ) {
                            Icon(Icons.Rounded.Save, contentDescription = "Save code")
                        }
                        Box {
                            IconButton(
                                onClick = { moreMenuOpen = true },
                                modifier = Modifier.testTag("code_more_btn")
                            ) {
                                Icon(Icons.Rounded.MoreVert, contentDescription = "More code actions")
                            }
                            LumenGlassDropdownMenu(expanded = moreMenuOpen, onDismissRequest = { moreMenuOpen = false }) {
                                DropdownMenuItem(
                                    text = { Text("Copy to Tray") },
                                    leadingIcon = { Icon(Icons.Rounded.ContentCopy, contentDescription = null) },
                                    onClick = {
                                        moreMenuOpen = false
                                        onCopyToTray(
                                            ClipboardTrayItem.TextItem(LumenDefaults.newUid(), "Code", System.currentTimeMillis(), codeText)
                                        )
                                        onShowToast("Copied code to Tray")
                                    },
                                    modifier = Modifier.testTag("code_copy_btn")
                                )
                                DropdownMenuItem(
                                    text = { Text("Export .$lang") },
                                    leadingIcon = { Icon(Icons.Rounded.Download, contentDescription = null) },
                                    onClick = {
                                        moreMenuOpen = false
                                        onExportSource(node, codeText)
                                    },
                                    modifier = Modifier.testTag("code_export_src_btn")
                                )
                                DropdownMenuItem(
                                    text = { Text("Version History") },
                                    leadingIcon = { Icon(Icons.Rounded.History, contentDescription = null) },
                                    onClick = {
                                        moreMenuOpen = false
                                        onOpenHistory(node)
                                    },
                                    modifier = Modifier.testTag("code_history_btn")
                                )
                                DropdownMenuItem(
                                    text = { Text("Analyze Code") },
                                    leadingIcon = { Icon(Icons.Rounded.FindReplace, contentDescription = null) },
                                    onClick = {
                                        moreMenuOpen = false
                                        onAnalyzeCode(node)
                                    },
                                    modifier = Modifier.testTag("code_analyze_btn")
                                )
                                DropdownMenuItem(
                                    text = { Text("Run Self-Tests") },
                                    leadingIcon = { Icon(Icons.Rounded.PlayArrow, contentDescription = null) },
                                    onClick = {
                                        moreMenuOpen = false
                                        onRunCodeTests(node)
                                    },
                                    modifier = Modifier.testTag("code_run_tests_btn")
                                )
                                DropdownMenuItem(
                                    text = { Text("Export .lumen") },
                                    leadingIcon = { Icon(Icons.Rounded.Download, contentDescription = null) },
                                    onClick = {
                                        moreMenuOpen = false
                                        onExportLumen(node)
                                    },
                                    modifier = Modifier.testTag("code_export_lumen_btn")
                                )
                            }
                        }
                    } else if (node == null) {
                        OutlinedButton(onClick = onCreateCode, modifier = Modifier.testTag("code_create_empty")) {
                            Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("New File")
                        }
                    }
                }
            }
        }

        // Main Body: Editor / Terminal / Adaptive Split
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        ) {
            val effectiveSessions = remember(terminalSessions, terminalState) {
                if (terminalSessions.isNotEmpty()) terminalSessions else listOf(terminalState)
            }
            val copyTerminalToTray: (String) -> Unit = { txt ->
                onCopyToTray(
                    ClipboardTrayItem.TextItem(LumenDefaults.newUid(), "Terminal", System.currentTimeMillis(), txt)
                )
                onShowToast("Copied terminal log to Tray")
            }

            val wideSplit = maxWidth >= 720.dp
            when (viewMode) {
                CodeViewMode.EDITOR -> {
                    if (node != null) {
                        CodeEditorCanvas(
                            node = node,
                            codeText = codeText,
                            lang = lang,
                            lines = lines,
                            previewOpen = previewOpen,
                            onCodeChange = { next ->
                                codeText = next
                                onSaveContent(node, mapOf("text" to next, "lang" to lang), false)
                            },
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }
                CodeViewMode.TERMINAL -> {
                    TerminalMultiPaneView(
                        sessions = effectiveSessions,
                        activeTabId = activeTerminalTabId,
                        splitTabId = splitTerminalTabId,
                        allNodes = allNodes,
                        externalDevices = externalDevices,
                        onSelectTab = onSelectTerminalTab,
                        onAddTab = onAddTerminalTab,
                        onCloseTab = onCloseTerminalTab,
                        onToggleSplit = onToggleTerminalSplit,
                        onRunCommandInTab = onRunTerminalCommandInTab,
                        onClearTab = onClearTerminalInTab,
                        onAutocompleteInTab = onAutocompleteTerminalInTab,
                        onOpenCapabilities = onOpenCapabilitiesInspector,
                        onCopyOutputToTray = copyTerminalToTray,
                        onMountExternal = onMountExternal,
                        onRefreshExternal = onRefreshExternal,
                        modifier = Modifier.fillMaxSize()
                    )
                }
                CodeViewMode.SPLIT -> {
                    if (node == null) {
                        TerminalMultiPaneView(
                            sessions = effectiveSessions,
                            activeTabId = activeTerminalTabId,
                            splitTabId = splitTerminalTabId,
                            allNodes = allNodes,
                            externalDevices = externalDevices,
                            onSelectTab = onSelectTerminalTab,
                            onAddTab = onAddTerminalTab,
                            onCloseTab = onCloseTerminalTab,
                            onToggleSplit = onToggleTerminalSplit,
                            onRunCommandInTab = onRunTerminalCommandInTab,
                            onClearTab = onClearTerminalInTab,
                            onAutocompleteInTab = onAutocompleteTerminalInTab,
                            onOpenCapabilities = onOpenCapabilitiesInspector,
                            onCopyOutputToTray = copyTerminalToTray,
                            onMountExternal = onMountExternal,
                            onRefreshExternal = onRefreshExternal,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else if (wideSplit) {
                        Row(
                            modifier = Modifier.fillMaxSize(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            CodeEditorCanvas(
                                node = node,
                                codeText = codeText,
                                lang = lang,
                                lines = lines,
                                previewOpen = previewOpen,
                                onCodeChange = { next ->
                                    codeText = next
                                    onSaveContent(node, mapOf("text" to next, "lang" to lang), false)
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight()
                            )
                            TerminalMultiPaneView(
                                sessions = effectiveSessions,
                                activeTabId = activeTerminalTabId,
                                splitTabId = splitTerminalTabId,
                                allNodes = allNodes,
                                externalDevices = externalDevices,
                                onSelectTab = onSelectTerminalTab,
                                onAddTab = onAddTerminalTab,
                                onCloseTab = onCloseTerminalTab,
                                onToggleSplit = onToggleTerminalSplit,
                                onRunCommandInTab = onRunTerminalCommandInTab,
                                onClearTab = onClearTerminalInTab,
                                onAutocompleteInTab = onAutocompleteTerminalInTab,
                                onOpenCapabilities = onOpenCapabilitiesInspector,
                                onCopyOutputToTray = copyTerminalToTray,
                                onMountExternal = onMountExternal,
                                onRefreshExternal = onRefreshExternal,
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight()
                            )
                        }
                    } else {
                        Column(
                            modifier = Modifier.fillMaxSize(),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            CodeEditorCanvas(
                                node = node,
                                codeText = codeText,
                                lang = lang,
                                lines = lines,
                                previewOpen = previewOpen,
                                onCodeChange = { next ->
                                    codeText = next
                                    onSaveContent(node, mapOf("text" to next, "lang" to lang), false)
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(0.85f)
                            )
                            TerminalMultiPaneView(
                                sessions = effectiveSessions,
                                activeTabId = activeTerminalTabId,
                                splitTabId = splitTerminalTabId,
                                allNodes = allNodes,
                                externalDevices = externalDevices,
                                onSelectTab = onSelectTerminalTab,
                                onAddTab = onAddTerminalTab,
                                onCloseTab = onCloseTerminalTab,
                                onToggleSplit = onToggleTerminalSplit,
                                onRunCommandInTab = onRunTerminalCommandInTab,
                                onClearTab = onClearTerminalInTab,
                                onAutocompleteInTab = onAutocompleteTerminalInTab,
                                onOpenCapabilities = onOpenCapabilitiesInspector,
                                onCopyOutputToTray = copyTerminalToTray,
                                onMountExternal = onMountExternal,
                                onRefreshExternal = onRefreshExternal,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1.15f)
                            )
                        }
                    }
                }
            }
        }

        if (node != null) {
            Text(
                text = "$lines lines · ${codeText.length} chars · $lang · branch: ${terminalState.gitState.headBranch}",
                style = MaterialTheme.typography.labelSmall,
                color = if (ext.isDark) Color.White.copy(alpha = 0.72f) else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 4.dp)
            )
        }
    }
}

@Composable
private fun CodeEditorCanvas(
    node: LumenNode,
    codeText: String,
    lang: String,
    lines: Int,
    previewOpen: Boolean,
    onCodeChange: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val ext = LocalLumenColors.current
    var findReplaceOpen by remember(node.id) { mutableStateOf(false) }
    var findQuery by remember(node.id) { mutableStateOf("") }
    var replaceQuery by remember(node.id) { mutableStateOf("") }
    val visualHighlighter = remember(lang, ext.isDark) {
        syntaxHighlightTransformation(lang, ext.isDark)
    }

    GlassCard(
        tier = GlassTier.CANVAS,
        shape = RoundedCornerShape(20.dp),
        modifier = modifier
    ) {
        if (previewOpen) {
            val fgHex = String.format(Locale.US, "#%06X", 0xFFFFFF and MaterialTheme.colorScheme.onSurface.toArgb())
            val htmlPayload = remember(codeText, lang, fgHex) {
                if (lang == "html" || lang == "htm") codeText
                else {
                    val esc = codeText.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                    "<html><body style='background:transparent;color:$fgHex;font-family:monospace;padding:16px;margin:0'><pre>$esc</pre></body></html>"
                }
            }
            AndroidView(
                factory = { ctx ->
                    WebView(ctx).apply {
                        setBackgroundColor(android.graphics.Color.TRANSPARENT)
                        settings.javaScriptEnabled = (lang == "html" || lang == "htm")
                        settings.allowFileAccess = false
                        settings.allowContentAccess = false
                        settings.domStorageEnabled = false
                        @Suppress("DEPRECATION")
                        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
                            settings.allowFileAccessFromFileURLs = false
                            settings.allowUniversalAccessFromFileURLs = false
                        }
                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                                val url = request?.url?.toString().orEmpty()
                                return !(url.startsWith("about:") || url.startsWith("data:"))
                            }

                            override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
                                val scheme = request?.url?.scheme?.lowercase().orEmpty()
                                return if (scheme == "about" || scheme == "data" || scheme.isEmpty()) {
                                    null
                                } else {
                                    WebResourceResponse(
                                        "text/plain",
                                        "utf-8",
                                        403,
                                        "Blocked offline preview request",
                                        emptyMap(),
                                        ByteArrayInputStream(ByteArray(0))
                                    )
                                }
                            }
                        }
                    }
                },
                update = { wv ->
                    wv.settings.javaScriptEnabled = (lang == "html" || lang == "htm")
                    wv.loadDataWithBaseURL(null, htmlPayload, "text/html", "utf-8", null)
                },
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("code_webview_preview")
            )
        } else {
            Column(modifier = Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(ext.glassSurface.copy(alpha = 0.45f))
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = "${node.name} · $lang",
                        fontFamily = MonoFontFamily,
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedButton(
                        onClick = { findReplaceOpen = !findReplaceOpen },
                        modifier = Modifier.testTag("code_find_replace_toggle")
                    ) {
                        Icon(Icons.Rounded.FindReplace, contentDescription = "Toggle find and replace", modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Find/Replace", fontSize = 10.sp)
                    }
                }

                if (findReplaceOpen) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        OutlinedTextField(
                            value = findQuery,
                            onValueChange = { findQuery = it },
                            singleLine = true,
                            label = { Text("Find", fontSize = 10.sp) },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("code_find_input")
                        )
                        OutlinedTextField(
                            value = replaceQuery,
                            onValueChange = { replaceQuery = it },
                            singleLine = true,
                            label = { Text("Replace", fontSize = 10.sp) },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("code_replace_input")
                        )
                        Button(
                            onClick = {
                                if (findQuery.isNotEmpty() && codeText.contains(findQuery)) {
                                    onCodeChange(codeText.replace(findQuery, replaceQuery))
                                }
                            },
                            modifier = Modifier.testTag("code_replace_all_btn")
                        ) {
                            Text("All", fontSize = 11.sp)
                        }
                    }
                }

                val vScroll = rememberScrollState()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .verticalScroll(vScroll)
                        .padding(12.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .background(ext.glassSurface, RoundedCornerShape(8.dp))
                            .border(0.75.dp, ext.glassRimBrush, RoundedCornerShape(8.dp))
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        horizontalAlignment = Alignment.End
                    ) {
                        for (i in 1..lines) {
                            Text(
                                text = i.toString(),
                                fontFamily = MonoFontFamily,
                                fontSize = 13.sp,
                                lineHeight = 20.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Spacer(Modifier.width(10.dp))
                    BasicTextField(
                        value = codeText,
                        onValueChange = onCodeChange,
                        visualTransformation = visualHighlighter,
                        textStyle = TextStyle(
                            fontFamily = MonoFontFamily,
                            fontSize = 13.sp,
                            lineHeight = 20.sp,
                            color = MaterialTheme.colorScheme.onSurface
                        ),
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.secondary),
                        modifier = Modifier
                            .weight(1f)
                            .horizontalScroll(rememberScrollState())
                            .padding(vertical = 6.dp)
                            .testTag("code_editor_input")
                    )
                }
            }
        }
    }
}
