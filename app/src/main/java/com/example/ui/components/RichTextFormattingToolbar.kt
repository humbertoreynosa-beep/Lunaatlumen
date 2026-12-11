package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.FormatAlignLeft
import androidx.compose.material.icons.automirrored.rounded.FormatAlignRight
import androidx.compose.material.icons.automirrored.rounded.FormatListBulleted
import androidx.compose.material.icons.automirrored.rounded.Toc
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CheckBox
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DataObject
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.FormatAlignCenter
import androidx.compose.material.icons.rounded.FormatBold
import androidx.compose.material.icons.rounded.FormatClear
import androidx.compose.material.icons.rounded.FormatColorFill
import androidx.compose.material.icons.rounded.FormatItalic
import androidx.compose.material.icons.rounded.FormatListNumbered
import androidx.compose.material.icons.rounded.FormatQuote
import androidx.compose.material.icons.rounded.FormatStrikethrough
import androidx.compose.material.icons.rounded.FormatUnderlined
import androidx.compose.material.icons.rounded.HorizontalRule
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.LinkOff
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.TableChart
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.domain.DocumentHeading
import com.example.domain.InlineMark
import com.example.domain.RichEditorSnapshot
import com.example.domain.TextAlignMode
import com.example.domain.TextBlockStyle
import com.example.ui.theme.GlassTier
import com.example.ui.theme.LocalLumenColors

enum class DocEditorMode {
    EDIT,
    PREVIEW,
    HTML
}

@Composable
fun RichTextToolbarRow(
    mode: DocEditorMode,
    snapshot: RichEditorSnapshot,
    outlineCount: Int,
    onSelectMode: (DocEditorMode) -> Unit,
    onToggleInlineMark: (InlineMark) -> Unit,
    onToggleBlockStyle: (TextBlockStyle) -> Unit,
    onSetAlign: (TextAlignMode) -> Unit,
    onToggleActiveChecklist: () -> Unit,
    onClearFormatting: () -> Unit,
    onOpenLinkDialog: () -> Unit,
    onRemoveLink: () -> Unit,
    onInsertDivider: () -> Unit,
    onOpenTableDialog: () -> Unit,
    onInsertImage: () -> Unit,
    onCopyToTray: () -> Unit,
    onOpenOutline: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        // Mode Selector + Quick Tools
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            FilterChip(
                selected = mode == DocEditorMode.EDIT,
                onClick = { onSelectMode(DocEditorMode.EDIT) },
                leadingIcon = { Icon(Icons.Rounded.Edit, contentDescription = null, modifier = Modifier.size(16.dp)) },
                label = { Text("Edit") },
                modifier = Modifier.testTag("doc_mode_write")
            )
            FilterChip(
                selected = mode == DocEditorMode.PREVIEW,
                onClick = { onSelectMode(DocEditorMode.PREVIEW) },
                leadingIcon = { Icon(Icons.Rounded.Visibility, contentDescription = null, modifier = Modifier.size(16.dp)) },
                label = { Text("Preview") },
                modifier = Modifier.testTag("doc_mode_rich")
            )
            FilterChip(
                selected = mode == DocEditorMode.HTML,
                onClick = { onSelectMode(DocEditorMode.HTML) },
                leadingIcon = { Icon(Icons.Rounded.Code, contentDescription = null, modifier = Modifier.size(16.dp)) },
                label = { Text("HTML") },
                modifier = Modifier.testTag("doc_mode_html")
            )
            if (outlineCount > 0) {
                FilterChip(
                    selected = false,
                    onClick = onOpenOutline,
                    leadingIcon = { Icon(Icons.AutoMirrored.Rounded.Toc, contentDescription = null, modifier = Modifier.size(16.dp)) },
                    label = { Text("Outline ($outlineCount)") },
                    modifier = Modifier.testTag("doc_outline_btn")
                )
            }
            if (mode == DocEditorMode.EDIT && snapshot.activeLinkUrl != null) {
                FilterChip(
                    selected = true,
                    onClick = onOpenLinkDialog,
                    leadingIcon = { Icon(Icons.Rounded.Link, contentDescription = null, modifier = Modifier.size(16.dp)) },
                    label = {
                        Text(
                            text = snapshot.activeLinkUrl.take(26),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    modifier = Modifier.testTag("doc_active_link_chip")
                )
                IconButton(
                    onClick = onRemoveLink,
                    modifier = Modifier.testTag("doc_unlink_btn")
                ) {
                    Icon(Icons.Rounded.LinkOff, contentDescription = "Remove link")
                }
            }
            if (mode == DocEditorMode.EDIT && snapshot.activeBlockStyle.isChecklist) {
                FilterChip(
                    selected = snapshot.activeBlockStyle == TextBlockStyle.CHECKLIST_DONE,
                    onClick = onToggleActiveChecklist,
                    leadingIcon = { Icon(Icons.Rounded.CheckBox, contentDescription = null, modifier = Modifier.size(16.dp)) },
                    label = {
                        Text(if (snapshot.activeBlockStyle == TextBlockStyle.CHECKLIST_DONE) "Checked" else "Check item")
                    },
                    modifier = Modifier.testTag("doc_toggle_check_chip")
                )
            }
        }

        // Rich Text Formatting Ribbon
        AnimatedVisibility(visible = mode == DocEditorMode.EDIT) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(3.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Inline Marks
                FormatIconToggle(
                    selected = InlineMark.BOLD in snapshot.activeMarks,
                    icon = Icons.Rounded.FormatBold,
                    contentDescription = "Bold",
                    tag = "doc_fmt_bold",
                    onClick = { onToggleInlineMark(InlineMark.BOLD) }
                )
                FormatIconToggle(
                    selected = InlineMark.ITALIC in snapshot.activeMarks,
                    icon = Icons.Rounded.FormatItalic,
                    contentDescription = "Italic",
                    tag = "doc_fmt_italic",
                    onClick = { onToggleInlineMark(InlineMark.ITALIC) }
                )
                FormatIconToggle(
                    selected = InlineMark.UNDERLINE in snapshot.activeMarks,
                    icon = Icons.Rounded.FormatUnderlined,
                    contentDescription = "Underline",
                    tag = "doc_fmt_underline",
                    onClick = { onToggleInlineMark(InlineMark.UNDERLINE) }
                )
                FormatIconToggle(
                    selected = InlineMark.STRIKETHROUGH in snapshot.activeMarks,
                    icon = Icons.Rounded.FormatStrikethrough,
                    contentDescription = "Strikethrough",
                    tag = "doc_fmt_strike",
                    onClick = { onToggleInlineMark(InlineMark.STRIKETHROUGH) }
                )
                FormatIconToggle(
                    selected = InlineMark.CODE in snapshot.activeMarks,
                    icon = Icons.Rounded.Code,
                    contentDescription = "Inline code",
                    tag = "doc_fmt_inline_code",
                    onClick = { onToggleInlineMark(InlineMark.CODE) }
                )
                FormatIconToggle(
                    selected = InlineMark.HIGHLIGHT in snapshot.activeMarks,
                    icon = Icons.Rounded.FormatColorFill,
                    contentDescription = "Highlight",
                    tag = "doc_fmt_highlight",
                    onClick = { onToggleInlineMark(InlineMark.HIGHLIGHT) }
                )
                FormatIconToggle(
                    selected = snapshot.activeLinkUrl != null,
                    icon = Icons.Rounded.Link,
                    contentDescription = "Insert or edit link",
                    tag = "doc_fmt_link",
                    onClick = onOpenLinkDialog
                )
                FormatIconToggle(
                    selected = false,
                    icon = Icons.Rounded.FormatClear,
                    contentDescription = "Clear formatting",
                    tag = "doc_fmt_clear",
                    onClick = onClearFormatting
                )

                ToolbarSeparator()

                // Block Styles
                FormatTextToggle(
                    selected = snapshot.activeBlockStyle == TextBlockStyle.HEADING_1,
                    label = "H1",
                    tag = "doc_blk_h1",
                    onClick = { onToggleBlockStyle(TextBlockStyle.HEADING_1) }
                )
                FormatTextToggle(
                    selected = snapshot.activeBlockStyle == TextBlockStyle.HEADING_2,
                    label = "H2",
                    tag = "doc_blk_h2",
                    onClick = { onToggleBlockStyle(TextBlockStyle.HEADING_2) }
                )
                FormatTextToggle(
                    selected = snapshot.activeBlockStyle == TextBlockStyle.HEADING_3,
                    label = "H3",
                    tag = "doc_blk_h3",
                    onClick = { onToggleBlockStyle(TextBlockStyle.HEADING_3) }
                )
                FormatIconToggle(
                    selected = snapshot.activeBlockStyle == TextBlockStyle.BULLET_LIST,
                    icon = Icons.AutoMirrored.Rounded.FormatListBulleted,
                    contentDescription = "Bullet list",
                    tag = "doc_blk_bullet",
                    onClick = { onToggleBlockStyle(TextBlockStyle.BULLET_LIST) }
                )
                FormatIconToggle(
                    selected = snapshot.activeBlockStyle == TextBlockStyle.NUMBERED_LIST,
                    icon = Icons.Rounded.FormatListNumbered,
                    contentDescription = "Numbered list",
                    tag = "doc_blk_numbered",
                    onClick = { onToggleBlockStyle(TextBlockStyle.NUMBERED_LIST) }
                )
                FormatIconToggle(
                    selected = snapshot.activeBlockStyle.isChecklist,
                    icon = Icons.Rounded.CheckBox,
                    contentDescription = "Checklist",
                    tag = "doc_blk_checklist",
                    onClick = { onToggleBlockStyle(TextBlockStyle.CHECKLIST_TODO) }
                )
                FormatIconToggle(
                    selected = snapshot.activeBlockStyle == TextBlockStyle.BLOCKQUOTE,
                    icon = Icons.Rounded.FormatQuote,
                    contentDescription = "Quote block",
                    tag = "doc_blk_quote",
                    onClick = { onToggleBlockStyle(TextBlockStyle.BLOCKQUOTE) }
                )
                FormatIconToggle(
                    selected = snapshot.activeBlockStyle == TextBlockStyle.CODE_BLOCK,
                    icon = Icons.Rounded.DataObject,
                    contentDescription = "Code block",
                    tag = "doc_blk_code",
                    onClick = { onToggleBlockStyle(TextBlockStyle.CODE_BLOCK) }
                )

                ToolbarSeparator()

                // Alignment
                FormatIconToggle(
                    selected = snapshot.activeAlign == TextAlignMode.START,
                    icon = Icons.AutoMirrored.Rounded.FormatAlignLeft,
                    contentDescription = "Align left",
                    tag = "doc_align_left",
                    onClick = { onSetAlign(TextAlignMode.START) }
                )
                FormatIconToggle(
                    selected = snapshot.activeAlign == TextAlignMode.CENTER,
                    icon = Icons.Rounded.FormatAlignCenter,
                    contentDescription = "Align center",
                    tag = "doc_align_center",
                    onClick = { onSetAlign(TextAlignMode.CENTER) }
                )
                FormatIconToggle(
                    selected = snapshot.activeAlign == TextAlignMode.END,
                    icon = Icons.AutoMirrored.Rounded.FormatAlignRight,
                    contentDescription = "Align right",
                    tag = "doc_align_right",
                    onClick = { onSetAlign(TextAlignMode.END) }
                )

                ToolbarSeparator()

                // Structural Inserts & Tray
                FormatIconToggle(
                    selected = false,
                    icon = Icons.Rounded.HorizontalRule,
                    contentDescription = "Insert divider",
                    tag = "doc_insert_divider_btn",
                    onClick = onInsertDivider
                )
                FormatIconToggle(
                    selected = false,
                    icon = Icons.Rounded.TableChart,
                    contentDescription = "Insert table",
                    tag = "doc_insert_table_btn",
                    onClick = onOpenTableDialog
                )
                FormatIconToggle(
                    selected = false,
                    icon = Icons.Rounded.Image,
                    contentDescription = "Insert image",
                    tag = "doc_insert_image_btn",
                    onClick = onInsertImage
                )
                FormatIconToggle(
                    selected = false,
                    icon = Icons.Rounded.ContentCopy,
                    contentDescription = "Copy to tray",
                    tag = "doc_copy_tray_btn",
                    onClick = onCopyToTray
                )
            }
        }
    }
}

@Composable
private fun ToolbarSeparator() {
    VerticalDivider(
        modifier = Modifier
            .height(24.dp)
            .padding(horizontal = 4.dp),
        color = MaterialTheme.colorScheme.outlineVariant
    )
}

@Composable
private fun FormatIconToggle(
    selected: Boolean,
    icon: ImageVector,
    contentDescription: String,
    tag: String,
    onClick: () -> Unit
) {
    val ext = LocalLumenColors.current
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(10.dp),
        color = if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.22f) else ext.glassSurface,
        border = BorderStroke(
            width = if (selected) 1.dp else 0.75.dp,
            color = if (selected) MaterialTheme.colorScheme.primary else Color.Transparent
        ).let { base ->
            if (selected) BorderStroke(1.dp, ext.rimFor(GlassTier.STANDARD, MaterialTheme.colorScheme.primary))
            else BorderStroke(0.75.dp, ext.glassBorder.copy(alpha = 0.45f))
        },
        modifier = Modifier
            .minimumInteractiveComponentSize()
            .size(44.dp)
            .testTag(tag)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.size(19.dp)
            )
        }
    }
}

@Composable
private fun FormatTextToggle(
    selected: Boolean,
    label: String,
    tag: String,
    onClick: () -> Unit
) {
    val ext = LocalLumenColors.current
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(10.dp),
        color = if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.22f) else ext.glassSurface,
        border = if (selected) BorderStroke(1.dp, ext.rimFor(GlassTier.STANDARD, MaterialTheme.colorScheme.primary))
        else BorderStroke(0.75.dp, ext.glassBorder.copy(alpha = 0.45f)),
        modifier = Modifier
            .minimumInteractiveComponentSize()
            .testTag(tag)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Bold,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp)
        )
    }
}

@Composable
fun FindReplaceBar(
    query: String,
    replacement: String,
    caseSensitive: Boolean,
    matchCount: Int,
    activeMatchIndex: Int,
    onQueryChange: (String) -> Unit,
    onReplacementChange: (String) -> Unit,
    onToggleCaseSensitive: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onReplaceCurrent: () -> Unit,
    onReplaceAll: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    GlassCard(
        shape = RoundedCornerShape(16.dp),
        modifier = modifier
            .fillMaxWidth()
            .testTag("doc_find_bar")
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                OutlinedTextField(
                    value = query,
                    onValueChange = onQueryChange,
                    placeholder = { Text("Find in document") },
                    singleLine = true,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("doc_find_input")
                )
                FilterChip(
                    selected = caseSensitive,
                    onClick = onToggleCaseSensitive,
                    label = { Text("Aa", fontWeight = FontWeight.SemiBold) },
                    colors = FilterChipDefaults.filterChipColors(),
                    modifier = Modifier.testTag("doc_find_case_btn")
                )
                Text(
                    text = if (query.isEmpty()) "" else if (matchCount == 0) "0/0" else "${activeMatchIndex + 1}/$matchCount",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("doc_find_counter")
                )
                IconButton(
                    onClick = onPrevious,
                    enabled = matchCount > 0,
                    modifier = Modifier.testTag("doc_find_prev_btn")
                ) {
                    Icon(Icons.Rounded.KeyboardArrowUp, contentDescription = "Previous match")
                }
                IconButton(
                    onClick = onNext,
                    enabled = matchCount > 0,
                    modifier = Modifier.testTag("doc_find_next_btn")
                ) {
                    Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = "Next match")
                }
                IconButton(
                    onClick = onClose,
                    modifier = Modifier.testTag("doc_find_close_btn")
                ) {
                    Icon(Icons.Rounded.Close, contentDescription = "Close find and replace")
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                OutlinedTextField(
                    value = replacement,
                    onValueChange = onReplacementChange,
                    placeholder = { Text("Replace with…") },
                    singleLine = true,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("doc_replace_input")
                )
                OutlinedButton(
                    onClick = onReplaceCurrent,
                    enabled = matchCount > 0,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                    modifier = Modifier.testTag("doc_replace_one_btn")
                ) {
                    Text("Replace")
                }
                Button(
                    onClick = onReplaceAll,
                    enabled = matchCount > 0,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                    modifier = Modifier.testTag("doc_replace_all_btn")
                ) {
                    Text("All")
                }
            }
        }
    }
}

@Composable
fun RichLinkDialog(
    initialUrl: String?,
    hasSelection: Boolean,
    onDismiss: () -> Unit,
    onApply: (url: String, label: String?) -> Unit,
    onRemove: () -> Unit
) {
    var url by remember(initialUrl) { mutableStateOf(initialUrl ?: "https://") }
    var label by remember { mutableStateOf("") }

    LumenGlassDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initialUrl != null) "Edit hyperlink" else "Insert hyperlink") },
        confirmButton = {
            Button(
                onClick = {
                    onApply(url, label.takeIf { !hasSelection && it.isNotBlank() })
                    onDismiss()
                },
                modifier = Modifier.testTag("doc_link_confirm_btn")
            ) {
                Text("Apply")
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (initialUrl != null) {
                    TextButton(
                        onClick = {
                            onRemove()
                            onDismiss()
                        },
                        modifier = Modifier.testTag("doc_link_remove_btn")
                    ) {
                        Text("Unlink")
                    }
                }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        }
    ) {
        OutlinedTextField(
            value = url,
            onValueChange = { url = it },
            label = { Text("URL (https://, http://, mailto:)") },
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("doc_link_url_input")
        )
        if (!hasSelection) {
            OutlinedTextField(
                value = label,
                onValueChange = { label = it },
                label = { Text("Display text (optional)") },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("doc_link_label_input")
            )
        }
    }
}

@Composable
fun TableSizeDialog(
    onDismiss: () -> Unit,
    onConfirm: (rows: Int, cols: Int) -> Unit
) {
    var rows by remember { mutableIntStateOf(3) }
    var cols by remember { mutableIntStateOf(3) }

    LumenGlassDialog(
        onDismissRequest = onDismiss,
        title = { Text("Insert Table") },
        confirmButton = {
            Button(
                onClick = {
                    onConfirm(rows, cols)
                    onDismiss()
                },
                modifier = Modifier.testTag("doc_table_confirm_btn")
            ) {
                Text("Insert ${rows}×${cols}")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    ) {
        StepperRow(
            label = "Rows (incl. header)",
            value = rows,
            min = 2,
            max = 8,
            tagPrefix = "table_rows",
            onChange = { rows = it }
        )
        StepperRow(
            label = "Columns",
            value = cols,
            min = 2,
            max = 6,
            tagPrefix = "table_cols",
            onChange = { cols = it }
        )
    }
}

@Composable
private fun StepperRow(
    label: String,
    value: Int,
    min: Int,
    max: Int,
    tagPrefix: String,
    onChange: (Int) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        IconButton(
            onClick = { if (value > min) onChange(value - 1) },
            enabled = value > min,
            modifier = Modifier.testTag("${tagPrefix}_dec")
        ) {
            Icon(Icons.Rounded.Remove, contentDescription = "Decrease $label")
        }
        Text(
            text = value.toString(),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.width(28.dp)
        )
        IconButton(
            onClick = { if (value < max) onChange(value + 1) },
            enabled = value < max,
            modifier = Modifier.testTag("${tagPrefix}_inc")
        ) {
            Icon(Icons.Rounded.Add, contentDescription = "Increase $label")
        }
    }
}

@Composable
fun DocumentOutlineDialog(
    headings: List<DocumentHeading>,
    onJump: (Int) -> Unit,
    onDismiss: () -> Unit
) {
    LumenGlassDialog(
        onDismissRequest = onDismiss,
        title = { Text("Document Outline") },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        }
    ) {
        if (headings.isEmpty()) {
            Text(
                "No headings yet. Use H1, H2, or H3 to structure your document.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else {
            val ext = LocalLumenColors.current
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 320.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                headings.forEachIndexed { idx, heading ->
                    if (idx > 0) HorizontalDivider(color = ext.glassBorder.copy(alpha = 0.6f))
                    Surface(
                        onClick = {
                            onJump(heading.blockIndex)
                            onDismiss()
                        },
                        color = Color.Transparent,
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("doc_outline_item_${heading.blockIndex}")
                    ) {
                        Row(
                            modifier = Modifier
                                .padding(vertical = 10.dp, horizontal = 8.dp)
                                .padding(start = ((heading.level - 1) * 14).dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "H${heading.level}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.Bold
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = heading.title,
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }
}
