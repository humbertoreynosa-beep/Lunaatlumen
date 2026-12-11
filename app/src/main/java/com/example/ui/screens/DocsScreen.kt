package com.example.ui.screens

import android.net.Uri
import android.webkit.WebView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Redo
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.CloudSync
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.FindInPage
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.data.model.ClipboardTrayItem
import com.example.data.model.LumenNode
import com.example.domain.BitmapUtils
import com.example.domain.DocBlock
import com.example.domain.HtmlSanitizer
import com.example.domain.LumenDefaults
import com.example.domain.LumenPackage
import com.example.domain.RichEditorSnapshot
import com.example.domain.RichTextEditorController
import com.example.ui.WorkspaceSaveState
import com.example.ui.components.DocEditorMode
import com.example.ui.components.DocumentOutlineDialog
import com.example.ui.components.FindReplaceBar
import com.example.ui.components.GlassCard
import com.example.ui.components.LumenGlassDropdownMenu
import com.example.ui.components.RichLinkDialog
import com.example.ui.components.RichTextPaperCanvas
import com.example.ui.components.RichTextToolbarRow
import com.example.ui.components.TableSizeDialog
import com.example.ui.theme.GlassTier
import com.example.ui.theme.LocalLumenColors
import com.example.ui.theme.MonoFontFamily
import kotlinx.coroutines.launch

@Composable
fun DocsScreen(
    node: LumenNode?,
    activeContent: Map<String, Any?> = node?.content ?: emptyMap(),
    saveState: WorkspaceSaveState = WorkspaceSaveState.Idle,
    isLocalMode: Boolean = false,
    onCreateDoc: () -> Unit,
    onRenameNode: (LumenNode, String) -> Unit,
    onSaveContent: (LumenNode, Map<String, Any?>, Boolean) -> Unit,
    onSaveNow: (LumenNode, Map<String, Any?>) -> Unit = { _, _ -> },
    onCopyToTray: (ClipboardTrayItem) -> Unit,
    onExportLumen: (LumenNode) -> Unit,
    onExportHtml: (LumenNode) -> Unit,
    onExportTxt: (LumenNode) -> Unit,
    onOpenHistory: (LumenNode) -> Unit,
    onShowToast: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    if (node == null) {
        Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Button(onClick = onCreateDoc, modifier = Modifier.testTag("docs_create_empty")) {
                Icon(Icons.Rounded.Add, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text("New Document")
            }
        }
        return
    }

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val remoteHtml = activeContent["html"] as? String ?: ""

    var titleText by remember(node.id, node.name) { mutableStateOf(node.name) }
    val controller = remember(node.id) { RichTextEditorController(remoteHtml) }
    var snapshot by remember(node.id) { mutableStateOf(controller.snapshot()) }
    var mode by remember(node.id) { mutableStateOf(DocEditorMode.EDIT) }
    var htmlDraft by remember(node.id) { mutableStateOf(snapshot.html) }

    // Recent HTML hashes/strings dispatched locally so delayed Firestore echoes do not clobber active typing
    val dispatchedQueue = remember(node.id) { ArrayDeque<String>() }

    var findOpen by remember(node.id) { mutableStateOf(false) }
    var findQuery by remember(node.id) { mutableStateOf("") }
    var replaceQuery by remember(node.id) { mutableStateOf("") }
    var caseSensitive by remember(node.id) { mutableStateOf(false) }
    var activeMatchIdx by remember(node.id) { mutableIntStateOf(0) }

    var linkDialogOpen by remember { mutableStateOf(false) }
    var tableDialogOpen by remember { mutableStateOf(false) }
    var outlineDialogOpen by remember { mutableStateOf(false) }
    var moreMenuOpen by remember { mutableStateOf(false) }

    fun publishUpdate(nextSnap: RichEditorSnapshot, persist: Boolean, immediate: Boolean = false) {
        snapshot = nextSnap
        if (persist) {
            val cleanHtml = nextSnap.html
            htmlDraft = cleanHtml
            dispatchedQueue.addLast(cleanHtml)
            while (dispatchedQueue.size > 24) dispatchedQueue.removeFirst()
            onSaveContent(node, mapOf("html" to cleanHtml), immediate)
        }
    }

    LaunchedEffect(node.id, remoteHtml) {
        val normalizedRemote = HtmlSanitizer.sanitize(remoteHtml)
        if (normalizedRemote == snapshot.html) {
            while (dispatchedQueue.isNotEmpty() && dispatchedQueue.first() != normalizedRemote) {
                dispatchedQueue.removeFirst()
            }
            if (dispatchedQueue.firstOrNull() == normalizedRemote) dispatchedQueue.removeFirst()
            return@LaunchedEffect
        }
        if (dispatchedQueue.contains(normalizedRemote)) {
            while (dispatchedQueue.isNotEmpty() && dispatchedQueue.first() != normalizedRemote) {
                dispatchedQueue.removeFirst()
            }
            dispatchedQueue.removeFirstOrNull()
            return@LaunchedEffect
        }
        // Remote change, Version History restore, AI output, or Tray insertion
        dispatchedQueue.clear()
        controller.resetFromHtml(normalizedRemote, recordUndo = true)
        val refreshed = controller.snapshot()
        snapshot = refreshed
        htmlDraft = refreshed.html
    }

    val matches = remember(snapshot.document, findQuery, caseSensitive, findOpen) {
        if (!findOpen || findQuery.isEmpty()) emptyList()
        else controller.findMatches(findQuery, caseSensitive)
    }
    LaunchedEffect(matches.size) {
        activeMatchIdx = if (matches.isEmpty()) 0 else activeMatchIdx.coerceIn(0, matches.lastIndex)
    }

    val photoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                val dataUrl = BitmapUtils.uriToDataUrl(context, uri, maxDim = 760)
                if (dataUrl != null) {
                    val next = controller.insertBlockAfterCursor(
                        DocBlock.ImageBlock(src = dataUrl, alt = "Embedded image")
                    )
                    publishUpdate(next, persist = true, immediate = true)
                    onShowToast("Image inserted")
                } else {
                    onShowToast("Could not decode image")
                }
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 14.dp)
            .padding(bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // Header + Formatting Ribbon
        GlassCard(shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    OutlinedTextField(
                        value = titleText,
                        onValueChange = { titleText = it },
                        singleLine = true,
                        label = { Text("Document title") },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("doc_title_input")
                    )
                    if (titleText.trim() != node.name && titleText.trim().isNotEmpty()) {
                        Button(
                            onClick = { onRenameNode(node, titleText) },
                            modifier = Modifier.testTag("doc_rename_btn")
                        ) {
                            Text("Rename")
                        }
                    }
                    if (mode == DocEditorMode.EDIT) {
                        IconButton(
                            onClick = {
                                val next = controller.undo()
                                publishUpdate(next, persist = true, immediate = false)
                            },
                            enabled = snapshot.canUndo,
                            modifier = Modifier.testTag("doc_undo_btn")
                        ) {
                            Icon(Icons.AutoMirrored.Rounded.Undo, contentDescription = "Undo")
                        }
                        IconButton(
                            onClick = {
                                val next = controller.redo()
                                publishUpdate(next, persist = true, immediate = false)
                            },
                            enabled = snapshot.canRedo,
                            modifier = Modifier.testTag("doc_redo_btn")
                        ) {
                            Icon(Icons.AutoMirrored.Rounded.Redo, contentDescription = "Redo")
                        }
                        IconButton(
                            onClick = { findOpen = !findOpen },
                            modifier = Modifier.testTag("doc_find_btn")
                        ) {
                            Icon(Icons.Rounded.FindInPage, contentDescription = "Find and replace")
                        }
                    }
                    IconButton(
                        onClick = {
                            val clean = if (mode == DocEditorMode.HTML) {
                                val s = HtmlSanitizer.sanitize(htmlDraft)
                                controller.resetFromHtml(s, recordUndo = true)
                                snapshot = controller.snapshot()
                                htmlDraft = snapshot.html
                                snapshot.html
                            } else {
                                snapshot.html
                            }
                            dispatchedQueue.addLast(clean)
                            onSaveNow(node, mapOf("html" to clean))
                        },
                        modifier = Modifier.testTag("doc_save_content_btn")
                    ) {
                        Icon(Icons.Rounded.Save, contentDescription = "Save version snapshot")
                    }
                    Box {
                        IconButton(
                            onClick = { moreMenuOpen = true },
                            modifier = Modifier.testTag("doc_more_btn")
                        ) {
                            Icon(Icons.Rounded.MoreVert, contentDescription = "More document actions")
                        }
                        LumenGlassDropdownMenu(expanded = moreMenuOpen, onDismissRequest = { moreMenuOpen = false }) {
                            DropdownMenuItem(
                                text = { Text("Version History") },
                                leadingIcon = { Icon(Icons.Rounded.History, contentDescription = null) },
                                onClick = {
                                    moreMenuOpen = false
                                    onOpenHistory(node)
                                },
                                modifier = Modifier.testTag("doc_history_btn")
                            )
                            DropdownMenuItem(
                                text = { Text("Export .lumen") },
                                leadingIcon = { Icon(Icons.Rounded.Download, contentDescription = null) },
                                onClick = {
                                    moreMenuOpen = false
                                    onExportLumen(node)
                                },
                                modifier = Modifier.testTag("doc_export_lumen_btn")
                            )
                            DropdownMenuItem(
                                text = { Text("Export .html") },
                                onClick = {
                                    moreMenuOpen = false
                                    onExportHtml(node)
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Export .txt") },
                                onClick = {
                                    moreMenuOpen = false
                                    onExportTxt(node)
                                }
                            )
                        }
                    }
                }

                RichTextToolbarRow(
                    mode = mode,
                    snapshot = snapshot,
                    outlineCount = snapshot.headings.size,
                    onSelectMode = { targetMode ->
                        if (mode == DocEditorMode.HTML && targetMode != DocEditorMode.HTML) {
                            val clean = HtmlSanitizer.sanitize(htmlDraft)
                            controller.resetFromHtml(clean, recordUndo = true)
                            publishUpdate(controller.snapshot(), persist = true, immediate = false)
                        } else if (targetMode == DocEditorMode.HTML) {
                            htmlDraft = snapshot.html
                        }
                        mode = targetMode
                    },
                    onToggleInlineMark = { mark ->
                        val (next, mutated) = controller.toggleInlineMark(mark)
                        publishUpdate(next, persist = mutated)
                    },
                    onToggleBlockStyle = { style ->
                        val (next, mutated) = controller.toggleBlockStyle(style)
                        publishUpdate(next, persist = mutated)
                    },
                    onSetAlign = { align ->
                        val (next, mutated) = controller.setAlignment(align)
                        publishUpdate(next, persist = mutated)
                    },
                    onToggleActiveChecklist = {
                        val (next, mutated) = controller.toggleActiveChecklistItem()
                        publishUpdate(next, persist = mutated)
                    },
                    onClearFormatting = {
                        val (next, mutated) = controller.clearInlineFormatting()
                        publishUpdate(next, persist = mutated)
                    },
                    onOpenLinkDialog = { linkDialogOpen = true },
                    onRemoveLink = {
                        val (next, mutated) = controller.removeLink()
                        publishUpdate(next, persist = mutated)
                    },
                    onInsertDivider = {
                        val next = controller.insertBlockAfterCursor(DocBlock.DividerBlock())
                        publishUpdate(next, persist = true, immediate = true)
                    },
                    onOpenTableDialog = { tableDialogOpen = true },
                    onInsertImage = {
                        photoPicker.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                        )
                    },
                    onCopyToTray = {
                        val plain = LumenPackage.htmlStripToPlain(snapshot.html)
                        onCopyToTray(
                            ClipboardTrayItem.TextItem(
                                LumenDefaults.newUid(),
                                "Docs",
                                System.currentTimeMillis(),
                                plain
                            )
                        )
                        onShowToast("Copied doc to Tray")
                    },
                    onOpenOutline = { outlineDialogOpen = true }
                )
            }
        }

        // Collapsible Find & Replace Bar
        AnimatedVisibility(visible = findOpen && mode == DocEditorMode.EDIT) {
            FindReplaceBar(
                query = findQuery,
                replacement = replaceQuery,
                caseSensitive = caseSensitive,
                matchCount = matches.size,
                activeMatchIndex = activeMatchIdx,
                onQueryChange = {
                    findQuery = it
                    activeMatchIdx = 0
                },
                onReplacementChange = { replaceQuery = it },
                onToggleCaseSensitive = { caseSensitive = !caseSensitive },
                onPrevious = {
                    if (matches.isNotEmpty()) {
                        activeMatchIdx = (activeMatchIdx - 1 + matches.size) % matches.size
                        snapshot = controller.selectMatch(matches[activeMatchIdx])
                    }
                },
                onNext = {
                    if (matches.isNotEmpty()) {
                        activeMatchIdx = (activeMatchIdx + 1) % matches.size
                        snapshot = controller.selectMatch(matches[activeMatchIdx])
                    }
                },
                onReplaceCurrent = {
                    val m = matches.getOrNull(activeMatchIdx) ?: return@FindReplaceBar
                    val (next, mutated) = controller.replaceMatch(m, replaceQuery)
                    publishUpdate(next, persist = mutated)
                },
                onReplaceAll = {
                    val (next, count) = controller.replaceAll(findQuery, replaceQuery, caseSensitive)
                    publishUpdate(next, persist = count > 0, immediate = count > 0)
                    onShowToast(if (count > 0) "Replaced $count occurrence(s)" else "No matches found")
                },
                onClose = { findOpen = false }
            )
        }

        // Document Paper Canvas
        GlassCard(
            tier = GlassTier.CANVAS,
            shape = RoundedCornerShape(22.dp),
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        ) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.TopCenter
            ) {
                when (mode) {
                    DocEditorMode.EDIT -> {
                        RichTextPaperCanvas(
                            snapshot = snapshot,
                            searchMatches = matches,
                            activeSearchMatchIndex = activeMatchIdx,
                            onSectionValueChange = { firstIdx, text, range ->
                                val (next, mutated) = controller.onSectionTextChange(firstIdx, text, range)
                                publishUpdate(next, persist = mutated)
                            },
                            onSectionFocus = { firstIdx ->
                                if (snapshot.selection.sectionFirstBlockIndex != firstIdx) {
                                    snapshot = controller.setSectionSelection(firstIdx, snapshot.selection.let {
                                        androidx.compose.ui.text.TextRange(0)
                                    })
                                }
                            },
                            onToggleChecklist = { blockIndex ->
                                val (next, mutated) = controller.toggleChecklistBlock(blockIndex)
                                publishUpdate(next, persist = mutated)
                            },
                            onUpdateTableCell = { blockIndex, row, col, value ->
                                val next = controller.updateTableCell(blockIndex, row, col, value)
                                publishUpdate(next, persist = true)
                            },
                            onMutateTable = { blockIndex, transform ->
                                val next = controller.mutateTable(blockIndex, transform)
                                publishUpdate(next, persist = true, immediate = true)
                            },
                            onUpdateImageCaption = { blockIndex, caption ->
                                val next = controller.updateImageCaption(blockIndex, caption)
                                publishUpdate(next, persist = true)
                            },
                            onCopyImageToTray = { src ->
                                onCopyToTray(
                                    ClipboardTrayItem.ImageItem(
                                        LumenDefaults.newUid(),
                                        "Docs",
                                        System.currentTimeMillis(),
                                        src
                                    )
                                )
                                onShowToast("Image copied to Tray")
                            },
                            onRemoveBlock = { blockIndex ->
                                val next = controller.removeBlock(blockIndex)
                                publishUpdate(next, persist = true, immediate = true)
                            },
                            modifier = Modifier.testTag("doc_rich_editor")
                        )
                    }

                    DocEditorMode.PREVIEW -> {
                        val fgHex = String.format("#%06X", 0xFFFFFF and MaterialTheme.colorScheme.onSurface.toArgb())
                        val mutedHex = String.format("#%06X", 0xFFFFFF and MaterialTheme.colorScheme.onSurfaceVariant.toArgb())
                        val linkHex = String.format("#%06X", 0xFFFFFF and MaterialTheme.colorScheme.secondary.toArgb())
                        val codeBgHex = String.format("#%06X26", 0xFFFFFF and MaterialTheme.colorScheme.surfaceVariant.toArgb())
                        val styledHtml = remember(snapshot.html, fgHex, linkHex, mutedHex, codeBgHex) {
                            val safeBody = HtmlSanitizer.sanitize(snapshot.html)
                            """
                            <!doctype html><html><head><meta name="viewport" content="width=device-width,initial-scale=1"/>
                            <style>
                              body{background:transparent;color:$fgHex;font-family:sans-serif;line-height:1.65;margin:18px;font-size:15px;}
                              h1{font-size:1.6em;margin:.3em 0;}h2{font-size:1.3em;margin:.4em 0;}h3{font-size:1.12em;margin:.4em 0;}
                              blockquote{border-left:3px solid $linkHex;padding-left:12px;color:$mutedHex;margin:10px 0;}
                              code{background:$codeBgHex;padding:2px 5px;border-radius:4px;font-family:monospace;font-size:.92em;}
                              pre{background:$codeBgHex;padding:12px;border-radius:10px;overflow-x:auto;}pre code{background:none;padding:0;}
                              mark{background:rgba(250,204,21,0.38);color:$fgHex;padding:1px 3px;border-radius:3px;}
                              img{max-width:100%;border-radius:10px;margin:8px 0;}
                              figure{margin:12px 0;}figcaption{font-size:12px;color:$mutedHex;text-align:center;margin-top:4px;}
                              hr{border:none;border-top:1px solid ${mutedHex}55;margin:14px 0;}
                              table{border-collapse:collapse;width:100%;margin:10px 0;}
                              th,td{border:1px solid ${mutedHex}55;padding:7px 10px;text-align:left;}
                              th{background:$codeBgHex;font-weight:600;}
                              [data-align='center']{text-align:center;}[data-align='right']{text-align:right;}
                              li[data-checked]{list-style:none;margin-left:-18px;}
                              li[data-checked='true']::before{content:'☑ ';color:$linkHex;}
                              li[data-checked='false']::before{content:'☐ ';color:$mutedHex;}
                              a{color:$linkHex;}
                            </style></head><body>${safeBody.ifBlank { "<p style='color:$mutedHex'>Empty document</p>" }}</body></html>
                            """.trimIndent()
                        }
                        AndroidView(
                            factory = { ctx ->
                                WebView(ctx).apply {
                                    setBackgroundColor(android.graphics.Color.TRANSPARENT)
                                    settings.javaScriptEnabled = false
                                    settings.allowFileAccess = false
                                }
                            },
                            update = { wv ->
                                wv.loadDataWithBaseURL(null, styledHtml, "text/html", "utf-8", null)
                            },
                            modifier = Modifier
                                .widthIn(max = 760.dp)
                                .fillMaxSize()
                                .testTag("doc_rich_preview")
                        )
                    }

                    DocEditorMode.HTML -> {
                        BasicTextField(
                            value = htmlDraft,
                            onValueChange = { nextRaw ->
                                htmlDraft = nextRaw
                                val sanitized = HtmlSanitizer.sanitize(nextRaw)
                                controller.resetFromHtml(sanitized, recordUndo = false)
                                val nextSnap = controller.snapshot()
                                snapshot = nextSnap
                                dispatchedQueue.addLast(sanitized)
                                while (dispatchedQueue.size > 24) dispatchedQueue.removeFirst()
                                onSaveContent(node, mapOf("html" to sanitized), false)
                            },
                            textStyle = TextStyle(
                                fontFamily = MonoFontFamily,
                                fontSize = 13.sp,
                                lineHeight = 20.sp,
                                color = MaterialTheme.colorScheme.onSurface
                            ),
                            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                            modifier = Modifier
                                .widthIn(max = 760.dp)
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState())
                                .padding(18.dp)
                                .testTag("doc_html_editor")
                        )
                    }
                }
            }
        }

        // Footer Stats + Cloud Sync Badge + Export
        val stats = snapshot.stats
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            SyncStatusChip(
                saveState = saveState,
                isLocalMode = isLocalMode,
                modifier = Modifier.testTag("doc_sync_status")
            )
            val taskText = if (stats.checklistTotal > 0) " · ${stats.checklistDone}/${stats.checklistTotal} tasks" else ""
            Text(
                text = "${stats.wordCount}w · ${stats.charCount}c · ~${stats.readingMinutes}m$taskText",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            OutlinedButton(onClick = { onExportHtml(node) }, modifier = Modifier.testTag("doc_export_html_btn")) {
                Text(".html")
            }
            OutlinedButton(onClick = { onExportTxt(node) }, modifier = Modifier.testTag("doc_export_txt_btn")) {
                Text(".txt")
            }
        }
    }

    if (linkDialogOpen) {
        RichLinkDialog(
            initialUrl = snapshot.activeLinkUrl,
            hasSelection = !snapshot.selection.collapsed,
            onDismiss = { linkDialogOpen = false },
            onApply = { url, label ->
                val clean = url.trim()
                val safe = HtmlSanitizer.sanitizeLinkHref(clean)
                if (safe == null) {
                    onShowToast("Only https://, http://, mailto:, or # anchor links are allowed")
                } else {
                    val (next, mutated) = controller.applyLink(safe, label)
                    publishUpdate(next, persist = mutated)
                }
            },
            onRemove = {
                val (next, mutated) = controller.removeLink()
                publishUpdate(next, persist = mutated)
            }
        )
    }

    if (tableDialogOpen) {
        TableSizeDialog(
            onDismiss = { tableDialogOpen = false },
            onConfirm = { rows, cols ->
                val initialRows = List(rows) { rIdx ->
                    List(cols) { cIdx ->
                        if (rIdx == 0) "Header ${cIdx + 1}" else ""
                    }
                }
                val next = controller.insertBlockAfterCursor(
                    DocBlock.TableBlock(rows = initialRows, hasHeader = true)
                )
                publishUpdate(next, persist = true, immediate = true)
            }
        )
    }

    if (outlineDialogOpen) {
        DocumentOutlineDialog(
            headings = snapshot.headings,
            onJump = { blockIdx ->
                mode = DocEditorMode.EDIT
                snapshot = controller.jumpToBlock(blockIdx)
            },
            onDismiss = { outlineDialogOpen = false }
        )
    }
}

@Composable
private fun SyncStatusChip(
    saveState: WorkspaceSaveState,
    isLocalMode: Boolean,
    modifier: Modifier = Modifier
) {
    val ext = LocalLumenColors.current
    val (label, icon, bgColor, fgColor) = when (saveState) {
        is WorkspaceSaveState.Saving -> Quadruple(
            "Saving…",
            Icons.Rounded.CloudSync,
            MaterialTheme.colorScheme.secondaryContainer.copy(alpha = if (ext.isDark) 0.36f else 0.72f),
            MaterialTheme.colorScheme.onSecondaryContainer
        )
        is WorkspaceSaveState.Saved -> Quadruple(
            if (isLocalMode) "Saved locally" else "Synced",
            Icons.Rounded.CloudDone,
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = if (ext.isDark) 0.36f else 0.72f),
            MaterialTheme.colorScheme.onPrimaryContainer
        )
        is WorkspaceSaveState.Error -> Quadruple(
            "Sync error",
            Icons.Rounded.ErrorOutline,
            MaterialTheme.colorScheme.errorContainer.copy(alpha = if (ext.isDark) 0.45f else 0.80f),
            MaterialTheme.colorScheme.onErrorContainer
        )
        WorkspaceSaveState.Idle -> Quadruple(
            if (isLocalMode) "Local" else "Cloud ready",
            Icons.Rounded.CloudDone,
            ext.glassSurface,
            MaterialTheme.colorScheme.onSurfaceVariant
        )
    }

    Surface(
        shape = RoundedCornerShape(99.dp),
        color = bgColor,
        border = BorderStroke(1.dp, ext.glassRimBrush),
        modifier = modifier
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(icon, contentDescription = label, tint = fgColor, modifier = Modifier.size(14.dp))
            Text(label, style = MaterialTheme.typography.labelSmall, color = fgColor, maxLines = 1)
        }
    }
}

private data class Quadruple<A, B, C, D>(val a: A, val b: B, val c: C, val d: D)
