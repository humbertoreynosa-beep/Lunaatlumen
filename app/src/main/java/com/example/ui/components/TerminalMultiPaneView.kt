package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ClearAll
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.FilterList
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SdStorage
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.Usb
import androidx.compose.material.icons.rounded.VerticalSplit
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.model.LumenNode
import com.example.domain.TerminalLineTone
import com.example.domain.TerminalSessionState
import com.example.domain.WorkspaceTerminalEngine
import com.example.os.ExternalDeviceKind
import com.example.os.MountedExternalDevice
import com.example.ui.theme.GlassTier
import com.example.ui.theme.LocalLumenColors
import com.example.ui.theme.LumenCoral
import com.example.ui.theme.LumenCyan
import com.example.ui.theme.LumenMint
import com.example.ui.theme.LumenViolet
import com.example.ui.theme.MonoFontFamily

private enum class TerminalOutputFilter(val label: String) {
    ALL("All"),
    ERRORS("Errors"),
    DIFFS("Diffs"),
    PROMPTS("Cmds")
}

private val MOUNT_PATH_REGEX = Regex("""(/mnt/[A-Za-z0-9_.\-/]+|ext://[A-Za-z0-9_.\-/]+)""")

@Composable
fun TerminalMultiPaneView(
    sessions: List<TerminalSessionState>,
    activeTabId: String,
    splitTabId: String?,
    allNodes: List<LumenNode>,
    externalDevices: List<MountedExternalDevice>,
    onSelectTab: (String) -> Unit,
    onAddTab: () -> Unit,
    onCloseTab: (String) -> Unit,
    onToggleSplit: () -> Unit,
    onRunCommandInTab: (String, String) -> Unit,
    onClearTab: (String) -> Unit,
    onAutocompleteInTab: (String, String) -> Pair<String, List<String>>,
    onOpenCapabilities: () -> Unit,
    onCopyOutputToTray: (String) -> Unit,
    onMountExternal: (String) -> Unit,
    onRefreshExternal: () -> Unit,
    modifier: Modifier = Modifier
) {
    val activeSession = sessions.firstOrNull { it.sessionId == activeTabId }
        ?: sessions.firstOrNull()
        ?: TerminalSessionState()
    val splitSession = splitTabId?.let { id ->
        sessions.firstOrNull { it.sessionId == id && it.sessionId != activeSession.sessionId }
    }
    var focusedPaneId by remember(activeSession.sessionId, splitSession?.sessionId) {
        mutableStateOf(activeSession.sessionId)
    }
    var reverseSearchOpen by remember { mutableStateOf(false) }
    var reverseSearchQuery by remember { mutableStateOf("") }
    var filterBarOpen by remember { mutableStateOf(false) }
    var outputFilterQuery by remember { mutableStateOf("") }
    var outputToneFilter by remember { mutableStateOf(TerminalOutputFilter.ALL) }

    val ext = LocalLumenColors.current

    Surface(
        shape = RoundedCornerShape(20.dp),
        color = ext.glassConsoleSurface,
        contentColor = Color.White,
        border = BorderStroke(1.dp, ext.rimFor(GlassTier.ELEVATED, LumenCyan)),
        modifier = modifier.testTag("code_terminal_panel")
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .specularTopSheen(accent = LumenCyan, tier = GlassTier.ELEVATED)
        ) {
            // 1. Multi-session Tabs & Global Terminal Actions
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color.White.copy(alpha = 0.08f))
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Icon(Icons.Rounded.Terminal, contentDescription = null, tint = LumenCyan, modifier = Modifier.size(16.dp))
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    sessions.forEach { sess ->
                        val selected = sess.sessionId == activeSession.sessionId
                        val isSplit = sess.sessionId == splitSession?.sessionId
                        Surface(
                            onClick = {
                                onSelectTab(sess.sessionId)
                                focusedPaneId = sess.sessionId
                            },
                            shape = RoundedCornerShape(10.dp),
                            color = when {
                                selected -> LumenCyan.copy(alpha = 0.24f)
                                isSplit -> LumenViolet.copy(alpha = 0.20f)
                                else -> Color.White.copy(alpha = 0.07f)
                            },
                            border = BorderStroke(
                                0.75.dp,
                                when {
                                    selected -> LumenCyan
                                    isSplit -> LumenViolet.copy(alpha = 0.7f)
                                    else -> Color.White.copy(alpha = 0.16f)
                                }
                            ),
                            modifier = Modifier.testTag("code_terminal_tab_${sess.sessionId}")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    text = if (sess.replActive) "${sess.title}·JS" else sess.title,
                                    fontFamily = MonoFontFamily,
                                    fontSize = 11.sp,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                    color = Color.White,
                                    maxLines = 1
                                )
                                if (sessions.size > 1) {
                                    Icon(
                                        Icons.Rounded.Close,
                                        contentDescription = "Close ${sess.title}",
                                        tint = Color.White.copy(alpha = 0.72f),
                                        modifier = Modifier
                                            .size(14.dp)
                                            .clickable { onCloseTab(sess.sessionId) }
                                            .testTag("code_terminal_close_${sess.sessionId}")
                                    )
                                }
                            }
                        }
                    }
                    IconButton(
                        onClick = onAddTab,
                        modifier = Modifier
                            .size(34.dp)
                            .testTag("code_terminal_new_tab_btn")
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = "New terminal tab", tint = LumenMint, modifier = Modifier.size(16.dp))
                    }
                }

                IconButton(
                    onClick = onToggleSplit,
                    modifier = Modifier
                        .size(34.dp)
                        .testTag("code_terminal_split_btn")
                ) {
                    Icon(
                        Icons.Rounded.VerticalSplit,
                        contentDescription = if (splitSession != null) "Close split terminal" else "Split terminal",
                        tint = if (splitSession != null) LumenMint else Color.White,
                        modifier = Modifier.size(16.dp)
                    )
                }
                IconButton(
                    onClick = { reverseSearchOpen = !reverseSearchOpen },
                    modifier = Modifier
                        .size(34.dp)
                        .testTag("code_terminal_reverse_search_btn")
                ) {
                    Icon(
                        Icons.Rounded.History,
                        contentDescription = "Ctrl+R reverse history search",
                        tint = if (reverseSearchOpen) LumenCyan else Color.White,
                        modifier = Modifier.size(16.dp)
                    )
                }
                IconButton(
                    onClick = { filterBarOpen = !filterBarOpen },
                    modifier = Modifier
                        .size(34.dp)
                        .testTag("code_terminal_filter_btn")
                ) {
                    Icon(
                        Icons.Rounded.FilterList,
                        contentDescription = "Filter terminal output",
                        tint = if (filterBarOpen || outputFilterQuery.isNotEmpty() || outputToneFilter != TerminalOutputFilter.ALL) LumenCyan else Color.White,
                        modifier = Modifier.size(16.dp)
                    )
                }
                IconButton(
                    onClick = onOpenCapabilities,
                    modifier = Modifier
                        .size(34.dp)
                        .testTag("code_terminal_caps_btn")
                ) {
                    Icon(Icons.Rounded.Hub, contentDescription = "Inspect capabilities & MCP", tint = LumenCyan, modifier = Modifier.size(16.dp))
                }
                IconButton(
                    onClick = {
                        val txt = activeSession.lines.joinToString("\n") { it.text }
                        onCopyOutputToTray(txt)
                    },
                    modifier = Modifier
                        .size(34.dp)
                        .testTag("code_terminal_copy")
                ) {
                    Icon(Icons.Rounded.ContentCopy, contentDescription = "Copy terminal output", tint = Color.White, modifier = Modifier.size(15.dp))
                }
                IconButton(
                    onClick = { onClearTab(activeSession.sessionId) },
                    modifier = Modifier
                        .size(34.dp)
                        .testTag("code_terminal_clear")
                ) {
                    Icon(Icons.Rounded.ClearAll, contentDescription = "Clear terminal", tint = Color.White, modifier = Modifier.size(16.dp))
                }
            }

            // 2. External Storage & USB-C Mount Strip
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color.White.copy(alpha = 0.045f))
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 8.dp, vertical = 4.dp)
                    .testTag("code_terminal_ext_strip"),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    onClick = onRefreshExternal,
                    shape = RoundedCornerShape(8.dp),
                    color = LumenCyan.copy(alpha = 0.16f),
                    border = BorderStroke(0.75.dp, LumenCyan.copy(alpha = 0.45f)),
                    modifier = Modifier.testTag("code_terminal_scan_usb_btn")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(Icons.Rounded.Refresh, contentDescription = null, tint = LumenCyan, modifier = Modifier.size(13.dp))
                        Text("Scan USB", fontFamily = MonoFontFamily, fontSize = 10.sp, color = Color.White)
                    }
                }
                Surface(
                    onClick = { onMountExternal("local") },
                    shape = RoundedCornerShape(8.dp),
                    color = LumenMint.copy(alpha = 0.15f),
                    border = BorderStroke(0.75.dp, LumenMint.copy(alpha = 0.45f)),
                    modifier = Modifier.testTag("code_terminal_mount_local_btn")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(Icons.Rounded.PhoneAndroid, contentDescription = null, tint = LumenMint, modifier = Modifier.size(13.dp))
                        Text("Mount Local", fontFamily = MonoFontFamily, fontSize = 10.sp, color = Color.White)
                    }
                }
                Surface(
                    onClick = { onMountExternal("saf") },
                    shape = RoundedCornerShape(8.dp),
                    color = LumenViolet.copy(alpha = 0.18f),
                    border = BorderStroke(0.75.dp, LumenViolet.copy(alpha = 0.5f)),
                    modifier = Modifier.testTag("code_terminal_mount_saf_btn")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(Icons.Rounded.SdStorage, contentDescription = null, tint = LumenViolet, modifier = Modifier.size(13.dp))
                        Text("Mount USB/SAF", fontFamily = MonoFontFamily, fontSize = 10.sp, color = Color.White)
                    }
                }
                externalDevices.forEach { dev ->
                    val statusTint = if (dev.readable) LumenMint else Color(0xFFFFC857)
                    val icon = when (dev.kind) {
                        ExternalDeviceKind.USB_MTP_ANDROID -> Icons.Rounded.PhoneAndroid
                        ExternalDeviceKind.USB_FLASH_DRIVE -> Icons.Rounded.Usb
                        ExternalDeviceKind.LOCAL_STORAGE, ExternalDeviceKind.SAF_TREE -> Icons.Rounded.SdStorage
                    }
                    Surface(
                        onClick = {
                            val targetSession = focusedPaneId.takeIf { id -> sessions.any { it.sessionId == id } }
                                ?: activeSession.sessionId
                            if (dev.requiresGrant && !dev.readable) {
                                onMountExternal(dev.deviceId)
                            } else {
                                onRunCommandInTab(targetSession, "ls ${dev.mountPath}")
                            }
                        },
                        shape = RoundedCornerShape(8.dp),
                        color = statusTint.copy(alpha = 0.13f),
                        border = BorderStroke(0.75.dp, statusTint.copy(alpha = 0.5f)),
                        modifier = Modifier.testTag("ext_dev_chip_${dev.deviceId}")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(icon, contentDescription = dev.label, tint = statusTint, modifier = Modifier.size(13.dp))
                            Text(
                                text = if (dev.readable) {
                                    "${dev.deviceId} · ${if (dev.writable) "RW" else "RO"} ✓"
                                } else {
                                    "${dev.deviceId} ⚠"
                                },
                                fontFamily = MonoFontFamily,
                                fontSize = 10.sp,
                                color = Color.White,
                                maxLines = 1
                            )
                        }
                    }
                }
            }

            // 3. Ctrl+R Reverse-i-Search Overlay Strip
            if (reverseSearchOpen) {
                val targetSess = sessions.firstOrNull { it.sessionId == focusedPaneId } ?: activeSession
                val histMatches = remember(targetSess.commandHistory, reverseSearchQuery) {
                    targetSess.commandHistory.asReversed().distinct().filter {
                        reverseSearchQuery.isBlank() || it.contains(reverseSearchQuery, ignoreCase = true)
                    }.take(6)
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(LumenViolet.copy(alpha = 0.14f))
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("(reverse-i-search):", fontFamily = MonoFontFamily, fontSize = 11.sp, color = LumenCyan)
                        Box(modifier = Modifier.weight(1f)) {
                            if (reverseSearchQuery.isEmpty()) {
                                Text("type to match command history…", fontFamily = MonoFontFamily, fontSize = 11.sp, color = Color.White.copy(alpha = 0.45f))
                            }
                            BasicTextField(
                                value = reverseSearchQuery,
                                onValueChange = { reverseSearchQuery = it },
                                singleLine = true,
                                textStyle = TextStyle(fontFamily = MonoFontFamily, fontSize = 11.sp, color = Color.White),
                                cursorBrush = SolidColor(LumenCyan),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("code_terminal_reverse_search_input")
                            )
                        }
                    }
                    if (histMatches.isNotEmpty()) {
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            histMatches.forEach { cmd ->
                                TerminalPaneQuickChip(cmd) {
                                    onRunCommandInTab(targetSess.sessionId, cmd)
                                    reverseSearchOpen = false
                                }
                            }
                        }
                    }
                }
            }

            // 4. Live Output Filter & Tone Strip
            if (filterBarOpen) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color.White.copy(alpha = 0.05f))
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Box(modifier = Modifier.weight(1f)) {
                        if (outputFilterQuery.isEmpty()) {
                            Text("Filter terminal output…", fontFamily = MonoFontFamily, fontSize = 11.sp, color = Color.White.copy(alpha = 0.45f))
                        }
                        BasicTextField(
                            value = outputFilterQuery,
                            onValueChange = { outputFilterQuery = it },
                            singleLine = true,
                            textStyle = TextStyle(fontFamily = MonoFontFamily, fontSize = 11.sp, color = Color.White),
                            cursorBrush = SolidColor(LumenCyan),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("code_terminal_filter_input")
                        )
                    }
                    TerminalOutputFilter.entries.forEach { mode ->
                        val active = outputToneFilter == mode
                        Surface(
                            onClick = { outputToneFilter = mode },
                            shape = CircleShape,
                            color = if (active) LumenCyan.copy(alpha = 0.25f) else Color.White.copy(alpha = 0.08f),
                            border = BorderStroke(0.75.dp, if (active) LumenCyan else Color.White.copy(alpha = 0.18f))
                        ) {
                            Text(
                                text = mode.label,
                                fontFamily = MonoFontFamily,
                                fontSize = 10.sp,
                                color = Color.White,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                            )
                        }
                    }
                }
            }

            // 5. Single OR Dual-Split Terminal Panes
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            ) {
                val sideBySide = maxWidth >= 680.dp
                if (splitSession == null) {
                    SingleTerminalSessionPane(
                        session = activeSession,
                        isPrimaryInputTag = true,
                        allNodes = allNodes,
                        outputFilterQuery = outputFilterQuery,
                        outputToneFilter = outputToneFilter,
                        onFocusPane = { focusedPaneId = activeSession.sessionId },
                        onToggleReverseSearch = { reverseSearchOpen = !reverseSearchOpen },
                        onRunCommand = { cmd -> onRunCommandInTab(activeSession.sessionId, cmd) },
                        onAutocomplete = { raw -> onAutocompleteInTab(activeSession.sessionId, raw) },
                        modifier = Modifier.fillMaxSize()
                    )
                } else if (sideBySide) {
                    Row(modifier = Modifier.fillMaxSize()) {
                        SingleTerminalSessionPane(
                            session = activeSession,
                            isPrimaryInputTag = true,
                            allNodes = allNodes,
                            outputFilterQuery = outputFilterQuery,
                            outputToneFilter = outputToneFilter,
                            onFocusPane = { focusedPaneId = activeSession.sessionId },
                            onToggleReverseSearch = { reverseSearchOpen = !reverseSearchOpen },
                            onRunCommand = { cmd -> onRunCommandInTab(activeSession.sessionId, cmd) },
                            onAutocomplete = { raw -> onAutocompleteInTab(activeSession.sessionId, raw) },
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                        )
                        Box(
                            modifier = Modifier
                                .width(1.dp)
                                .fillMaxHeight()
                                .background(LumenCyan.copy(alpha = 0.3f))
                        )
                        SingleTerminalSessionPane(
                            session = splitSession,
                            isPrimaryInputTag = false,
                            allNodes = allNodes,
                            outputFilterQuery = outputFilterQuery,
                            outputToneFilter = outputToneFilter,
                            onFocusPane = { focusedPaneId = splitSession.sessionId },
                            onToggleReverseSearch = { reverseSearchOpen = !reverseSearchOpen },
                            onRunCommand = { cmd -> onRunCommandInTab(splitSession.sessionId, cmd) },
                            onAutocomplete = { raw -> onAutocompleteInTab(splitSession.sessionId, raw) },
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                        )
                    }
                } else {
                    Column(modifier = Modifier.fillMaxSize()) {
                        SingleTerminalSessionPane(
                            session = activeSession,
                            isPrimaryInputTag = true,
                            allNodes = allNodes,
                            outputFilterQuery = outputFilterQuery,
                            outputToneFilter = outputToneFilter,
                            onFocusPane = { focusedPaneId = activeSession.sessionId },
                            onToggleReverseSearch = { reverseSearchOpen = !reverseSearchOpen },
                            onRunCommand = { cmd -> onRunCommandInTab(activeSession.sessionId, cmd) },
                            onAutocomplete = { raw -> onAutocompleteInTab(activeSession.sessionId, raw) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f)
                        )
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 1.dp, max = 1.dp)
                                .background(LumenCyan.copy(alpha = 0.3f))
                        )
                        SingleTerminalSessionPane(
                            session = splitSession,
                            isPrimaryInputTag = false,
                            allNodes = allNodes,
                            outputFilterQuery = outputFilterQuery,
                            outputToneFilter = outputToneFilter,
                            onFocusPane = { focusedPaneId = splitSession.sessionId },
                            onToggleReverseSearch = { reverseSearchOpen = !reverseSearchOpen },
                            onRunCommand = { cmd -> onRunCommandInTab(splitSession.sessionId, cmd) },
                            onAutocomplete = { raw -> onAutocompleteInTab(splitSession.sessionId, raw) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SingleTerminalSessionPane(
    session: TerminalSessionState,
    isPrimaryInputTag: Boolean,
    allNodes: List<LumenNode>,
    outputFilterQuery: String,
    outputToneFilter: TerminalOutputFilter,
    onFocusPane: () -> Unit,
    onToggleReverseSearch: () -> Unit,
    onRunCommand: (String) -> Unit,
    onAutocomplete: (String) -> Pair<String, List<String>>,
    modifier: Modifier = Modifier
) {
    var cmdField by remember(session.sessionId) { mutableStateOf(TextFieldValue("")) }
    var historyCursor by remember(session.sessionId, session.commandHistory.size) { mutableIntStateOf(-1) }
    var completions by remember(session.sessionId) { mutableStateOf<List<String>>(emptyList()) }
    val listState = rememberLazyListState()

    val filteredLines = remember(session.lines, outputFilterQuery, outputToneFilter) {
        session.lines.filter { line ->
            val toneOk = when (outputToneFilter) {
                TerminalOutputFilter.ALL -> true
                TerminalOutputFilter.ERRORS -> line.tone == TerminalLineTone.ERROR || line.tone == TerminalLineTone.WARN
                TerminalOutputFilter.DIFFS -> line.tone == TerminalLineTone.DIFF_ADD || line.tone == TerminalLineTone.DIFF_DEL || line.tone == TerminalLineTone.DIFF_HUNK
                TerminalOutputFilter.PROMPTS -> line.tone == TerminalLineTone.PROMPT
            }
            val queryOk = outputFilterQuery.isBlank() || line.text.contains(outputFilterQuery, ignoreCase = true)
            toneOk && queryOk
        }
    }

    LaunchedEffect(filteredLines.size) {
        if (filteredLines.isNotEmpty()) {
            listState.animateScrollToItem(filteredLines.lastIndex)
        }
    }

    fun submitCurrent() {
        val raw = cmdField.text.trim()
        if (raw.isEmpty()) return
        onFocusPane()
        onRunCommand(raw)
        cmdField = TextFieldValue("")
        completions = emptyList()
        historyCursor = -1
    }

    val cwdLabel = remember(session.cwdFolderId, allNodes) {
        WorkspaceTerminalEngine.cwdDisplayPath(session.cwdFolderId, allNodes)
    }

    Column(modifier = modifier) {
        // Sub-header with cwd, git branch, exit code, bookmark count
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color.White.copy(alpha = 0.03f))
                .padding(horizontal = 10.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = if (session.replActive) "${session.title} · JS/REPL" else "${session.title} · $cwdLabel",
                fontFamily = MonoFontFamily,
                fontSize = 11.sp,
                color = Color.White.copy(alpha = 0.85f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = "git:${session.gitState.headBranch} · exit:${session.lastExitCode}",
                fontFamily = MonoFontFamily,
                fontSize = 10.sp,
                color = if (session.lastExitCode == 0) LumenMint else LumenCoral
            )
        }

        // Scrollable Output
        LazyColumn(
            state = listState,
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .let { if (isPrimaryInputTag) it.testTag("code_terminal_output") else it.testTag("code_terminal_output_${session.sessionId}") }
        ) {
            items(filteredLines, key = { it.id }) { line ->
                val lineColor = when (line.tone) {
                    TerminalLineTone.PROMPT -> Color.White
                    TerminalLineTone.INFO -> LumenCyan
                    TerminalLineTone.SUCCESS -> LumenMint
                    TerminalLineTone.WARN -> Color(0xFFFFC857)
                    TerminalLineTone.ERROR -> LumenCoral
                    TerminalLineTone.DIFF_ADD -> LumenMint
                    TerminalLineTone.DIFF_DEL -> LumenCoral
                    TerminalLineTone.DIFF_HUNK -> LumenViolet
                    TerminalLineTone.REPL -> Color(0xFF8BFFCA)
                    TerminalLineTone.NORMAL -> Color(0xFFDCE4FF)
                }
                val mountMatch = remember(line.text) { MOUNT_PATH_REGEX.find(line.text)?.value }
                Text(
                    text = line.text,
                    fontFamily = MonoFontFamily,
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    fontWeight = if (line.tone == TerminalLineTone.PROMPT) FontWeight.SemiBold else FontWeight.Normal,
                    color = lineColor,
                    modifier = if (mountMatch != null) {
                        Modifier
                            .fillMaxWidth()
                            .clickable {
                                val next = if (cmdField.text.isBlank()) "cat $mountMatch" else "${cmdField.text.trimEnd()} $mountMatch"
                                cmdField = TextFieldValue(next, TextRange(next.length))
                            }
                    } else {
                        Modifier.fillMaxWidth()
                    }
                )
            }
        }

        // Autocomplete Strip
        if (completions.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                completions.forEach { candidate ->
                    Surface(
                        onClick = {
                            val tokens = cmdField.text.split(' ')
                            val nextText = if (tokens.size <= 1 && !cmdField.text.endsWith(" ")) {
                                "$candidate "
                            } else {
                                val prefix = cmdField.text.substringBeforeLast(' ', "")
                                if (prefix.isBlank()) candidate else "$prefix $candidate"
                            }
                            cmdField = TextFieldValue(nextText, TextRange(nextText.length))
                            completions = emptyList()
                        },
                        shape = RoundedCornerShape(8.dp),
                        color = LumenCyan.copy(alpha = 0.18f),
                        border = BorderStroke(0.75.dp, LumenCyan.copy(alpha = 0.5f))
                    ) {
                        Text(
                            text = candidate,
                            fontFamily = MonoFontFamily,
                            fontSize = 11.sp,
                            color = Color.White,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }
            }
        }

        // Saved User Macros Row (when defined)
        if (session.macros.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 8.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                session.macros.keys.forEach { macroName ->
                    TerminalPaneQuickChip("▶ $macroName") {
                        onFocusPane()
                        onRunCommand("macro run $macroName")
                    }
                }
            }
        }

        // Programmer Accessory Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color.White.copy(alpha = 0.04f))
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 8.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            TerminalPaneQuickArrow(up = true, description = "Previous command") {
                val hist = session.commandHistory
                if (hist.isNotEmpty()) {
                    val nextIdx = if (historyCursor < 0) hist.lastIndex else (historyCursor - 1).coerceAtLeast(0)
                    historyCursor = nextIdx
                    val txt = hist[nextIdx]
                    cmdField = TextFieldValue(txt, TextRange(txt.length))
                }
            }
            TerminalPaneQuickArrow(up = false, description = "Next command") {
                val hist = session.commandHistory
                if (historyCursor >= 0) {
                    val nextIdx = historyCursor + 1
                    if (nextIdx >= hist.size) {
                        historyCursor = -1
                        cmdField = TextFieldValue("")
                    } else {
                        historyCursor = nextIdx
                        val txt = hist[nextIdx]
                        cmdField = TextFieldValue(txt, TextRange(txt.length))
                    }
                }
            }
            TerminalPaneQuickChip("Tab", tag = if (isPrimaryInputTag) "code_terminal_tab_btn" else null) {
                val (updated, cand) = onAutocomplete(cmdField.text)
                cmdField = TextFieldValue(updated, TextRange(updated.length))
                completions = cand
            }
            TerminalPaneQuickChip("Ctrl+R") {
                onFocusPane()
                onToggleReverseSearch()
            }
            listOf("|", ">", "$()", "&&").forEach { sym ->
                TerminalPaneQuickChip(sym) {
                    val insertion = if (cmdField.text.isEmpty() || cmdField.text.endsWith(" ")) sym else " $sym "
                    val next = "${cmdField.text}$insertion"
                    cmdField = TextFieldValue(next, TextRange(next.length))
                }
            }
            val shortcuts = if (session.replActive) {
                listOf(".vars", ".help", ".clear", ".exit")
            } else {
                listOf(
                    "ext devices",
                    "ls /mnt/local_primary",
                    "lsusb",
                    "df",
                    "ls -l",
                    "git status",
                    "app cap fs.read_tree --json",
                    "app cap --list",
                    "app mcp tools/list",
                    "sandbox ls -l",
                    "ps",
                    "repl",
                    "help"
                )
            }
            shortcuts.forEach { snippet ->
                TerminalPaneQuickChip(snippet) {
                    onFocusPane()
                    onRunCommand(snippet)
                }
            }
        }

        // Command Input Row
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color.White.copy(alpha = 0.07f))
                .padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = if (session.replActive) "repl>" else "$",
                fontFamily = MonoFontFamily,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                color = LumenMint
            )
            Box(modifier = Modifier.weight(1f)) {
                if (cmdField.text.isEmpty()) {
                    Text(
                        text = if (session.replActive) "JS/math expression or .exit…" else "ext devices, ls /mnt/local_primary, jq, sed, diff…",
                        fontFamily = MonoFontFamily,
                        fontSize = 12.sp,
                        color = Color.White.copy(alpha = 0.45f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                BasicTextField(
                    value = cmdField,
                    onValueChange = {
                        onFocusPane()
                        cmdField = it
                        completions = emptyList()
                    },
                    singleLine = true,
                    textStyle = TextStyle(fontFamily = MonoFontFamily, fontSize = 13.sp, color = Color.White),
                    cursorBrush = SolidColor(LumenCyan),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { submitCurrent() }),
                    modifier = Modifier
                        .fillMaxWidth()
                        .let {
                            if (isPrimaryInputTag) it.testTag("code_terminal_input")
                            else it.testTag("code_terminal_input_${session.sessionId}")
                        }
                )
            }
            IconButton(
                onClick = { submitCurrent() },
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .let {
                        if (isPrimaryInputTag) it.testTag("code_terminal_send")
                        else it.testTag("code_terminal_send_${session.sessionId}")
                    }
            ) {
                Icon(
                    Icons.AutoMirrored.Rounded.Send,
                    contentDescription = "Run command",
                    tint = LumenCyan,
                    modifier = Modifier.size(19.dp)
                )
            }
        }
    }
}

@Composable
private fun TerminalPaneQuickArrow(
    up: Boolean,
    description: String,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(8.dp),
        color = Color.White.copy(alpha = 0.10f),
        border = BorderStroke(0.75.dp, Color.White.copy(alpha = 0.20f))
    ) {
        Box(
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = if (up) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown,
                contentDescription = description,
                tint = Color.White,
                modifier = Modifier.size(15.dp)
            )
        }
    }
}

@Composable
private fun TerminalPaneQuickChip(
    label: String,
    tag: String? = null,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(8.dp),
        color = Color.White.copy(alpha = 0.10f),
        border = BorderStroke(0.75.dp, Color.White.copy(alpha = 0.20f)),
        modifier = if (tag != null) Modifier.testTag(tag) else Modifier
    ) {
        Text(
            text = label,
            fontFamily = MonoFontFamily,
            fontSize = 11.sp,
            color = Color.White,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp)
        )
    }
}
