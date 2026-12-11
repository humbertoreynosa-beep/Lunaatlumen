package com.example.ui.screens

import android.graphics.Paint
import android.graphics.Typeface
import android.text.TextPaint
import android.text.TextUtils
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.exponentialDecay
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Backspace
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ContentCut
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.FormatBold
import androidx.compose.material.icons.rounded.Functions
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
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
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.model.LumenNode
import com.example.domain.FormulaEngine
import com.example.domain.LumenDefaults
import com.example.ui.SheetSelectionState
import com.example.ui.components.GlassCard
import com.example.ui.components.LumenGlassDropdownMenu
import com.example.ui.theme.GlassTier
import com.example.ui.theme.LocalLumenColors
import com.example.ui.theme.MonoFontFamily
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

@Composable
fun SheetsScreen(
    node: LumenNode?,
    activeContent: Map<String, Any?> = node?.content ?: emptyMap(),
    evaluated: Map<String, Any>? = null,
    sel: SheetSelectionState,
    onCreateSheet: () -> Unit,
    onRenameNode: (LumenNode, String) -> Unit,
    onSelectCell: (Int, Int, Boolean) -> Unit,
    onToggleRangeMode: () -> Unit,
    onSetCellValue: (LumenNode, Int, Int, String) -> Unit,
    onToggleBold: (LumenNode) -> Unit,
    onClearSelection: (LumenNode) -> Unit,
    onAutoSum: (LumenNode) -> Unit,
    onCopySelection: (LumenNode, Boolean) -> Unit,
    onImportCsv: () -> Unit,
    onExportCsv: (LumenNode) -> Unit,
    onExportLumen: (LumenNode) -> Unit,
    onOpenHistory: (LumenNode) -> Unit,
    modifier: Modifier = Modifier
) {
    if (node == null) {
        Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Button(onClick = onCreateSheet, modifier = Modifier.testTag("sheets_create_empty")) {
                Icon(Icons.Rounded.Add, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text("New Spreadsheet")
            }
        }
        return
    }

    val ext = LocalLumenColors.current
    val cells = remember(activeContent) { LumenDefaults.mapToCells(activeContent) }
    val resolvedEvaluated = evaluated ?: remember(cells) { FormulaEngine.evaluateAll(cells) }

    val activeId = FormulaEngine.refName(sel.selCol, sel.selRow)
    val activeRaw = cells[activeId]?.v.orEmpty()

    var titleText by remember(node.id, node.name) { mutableStateOf(node.name) }
    var formulaDraft by remember(node.id, activeId, activeRaw) { mutableStateOf(activeRaw) }
    var moreMenuOpen by remember { mutableStateOf(false) }

    LaunchedEffect(node.id, activeId, activeRaw) {
        formulaDraft = activeRaw
    }

    // Selection summary (Sum, Avg, Count)
    val selSummary = remember(sel, resolvedEvaluated) {
        val nums = mutableListOf<Double>()
        for (r in sel.r0..sel.r1) {
            for (c in sel.c0..sel.c1) {
                val v = resolvedEvaluated[FormulaEngine.refName(c, r)]
                if (v is Number) nums.add(v.toDouble())
            }
        }
        if (nums.isEmpty()) null
        else {
            val s = nums.sum()
            val a = s / nums.size
            "Sum: ${FormulaEngine.formatValue(s)} · Avg: ${FormulaEngine.formatValue(a)} · Count: ${nums.size}"
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 12.dp)
            .padding(bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // Title & Toolbar
        GlassCard(shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    OutlinedTextField(
                        value = titleText,
                        onValueChange = { titleText = it },
                        singleLine = true,
                        label = { Text("Sheet title") },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("sheet_title_input")
                    )
                    if (titleText.trim() != node.name && titleText.trim().isNotEmpty()) {
                        Button(onClick = { onRenameNode(node, titleText) }) { Text("Save") }
                    }
                    Box {
                        IconButton(
                            onClick = { moreMenuOpen = true },
                            modifier = Modifier.testTag("sheet_more_btn")
                        ) {
                            Icon(Icons.Rounded.MoreVert, contentDescription = "More spreadsheet actions")
                        }
                        LumenGlassDropdownMenu(expanded = moreMenuOpen, onDismissRequest = { moreMenuOpen = false }) {
                            DropdownMenuItem(
                                text = { Text("Import CSV") },
                                leadingIcon = { Icon(Icons.Rounded.FileUpload, contentDescription = null) },
                                onClick = {
                                    moreMenuOpen = false
                                    onImportCsv()
                                },
                                modifier = Modifier.testTag("sheet_import_csv_btn")
                            )
                            DropdownMenuItem(
                                text = { Text("Export .csv") },
                                leadingIcon = { Icon(Icons.Rounded.Download, contentDescription = null) },
                                onClick = {
                                    moreMenuOpen = false
                                    onExportCsv(node)
                                },
                                modifier = Modifier.testTag("sheet_export_csv_btn")
                            )
                            DropdownMenuItem(
                                text = { Text("Version History") },
                                leadingIcon = { Icon(Icons.Rounded.History, contentDescription = null) },
                                onClick = {
                                    moreMenuOpen = false
                                    onOpenHistory(node)
                                },
                                modifier = Modifier.testTag("sheet_history_btn")
                            )
                            DropdownMenuItem(
                                text = { Text("Export .lumen") },
                                leadingIcon = { Icon(Icons.Rounded.Download, contentDescription = null) },
                                onClick = {
                                    moreMenuOpen = false
                                    onExportLumen(node)
                                },
                                modifier = Modifier.testTag("sheet_export_lumen_btn")
                            )
                        }
                    }
                }

                // Actions Strip
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = { onToggleBold(node) }, modifier = Modifier.testTag("sheet_bold_btn")) {
                        Icon(
                            Icons.Rounded.FormatBold,
                            contentDescription = "Bold cell",
                            tint = if (cells[activeId]?.b == true) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                        )
                    }
                    FilterChip(
                        selected = sel.rangeMode,
                        onClick = onToggleRangeMode,
                        label = { Text("Range") },
                        modifier = Modifier.testTag("sheet_range_chip")
                    )
                    OutlinedButton(
                        onClick = { onAutoSum(node) },
                        modifier = Modifier.testTag("sheet_autosum_btn")
                    ) {
                        Icon(Icons.Rounded.Functions, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Sum")
                    }
                    IconButton(onClick = { onCopySelection(node, false) }, modifier = Modifier.testTag("sheet_copy_btn")) {
                        Icon(Icons.Rounded.ContentCopy, contentDescription = "Copy to tray")
                    }
                    IconButton(onClick = { onCopySelection(node, true) }, modifier = Modifier.testTag("sheet_cut_btn")) {
                        Icon(Icons.Rounded.ContentCut, contentDescription = "Cut to tray")
                    }
                    IconButton(onClick = { onClearSelection(node) }, modifier = Modifier.testTag("sheet_clear_btn")) {
                        Icon(Icons.AutoMirrored.Rounded.Backspace, contentDescription = "Clear cells")
                    }
                }

                // Formula Input Bar
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.primary.copy(alpha = if (ext.isDark) 0.24f else 0.14f),
                        border = BorderStroke(1.dp, ext.rimFor(GlassTier.STANDARD, MaterialTheme.colorScheme.primary)),
                        modifier = Modifier.testTag("sheet_cell_ref")
                    ) {
                        Text(
                            text = sel.label,
                            fontFamily = MonoFontFamily,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp)
                        )
                    }
                    OutlinedTextField(
                        value = formulaDraft,
                        onValueChange = { formulaDraft = it },
                        placeholder = { Text("Value or =SUM(A1:A5)") },
                        singleLine = true,
                        textStyle = TextStyle(fontFamily = MonoFontFamily, fontSize = 14.sp),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(
                            onDone = {
                                onSetCellValue(node, sel.selCol, sel.selRow, formulaDraft)
                            }
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("sheet_formula_input")
                    )
                    IconButton(
                        onClick = { onSetCellValue(node, sel.selCol, sel.selRow, formulaDraft) },
                        modifier = Modifier.testTag("sheet_commit_cell_btn")
                    ) {
                        Icon(Icons.Rounded.Check, contentDescription = "Apply cell value")
                    }
                }
            }
        }

        // Single-Canvas Hardware-Accelerated Virtualized 26x100 Spreadsheet Grid
        GlassCard(
            tier = GlassTier.CANVAS,
            shape = RoundedCornerShape(18.dp),
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        ) {
            SheetCanvasGrid(
                nodeId = node.id,
                cells = cells,
                evaluated = resolvedEvaluated,
                sel = sel,
                cellBackground = ext.cellBackground,
                onTapCell = { c, r ->
                    val tappedId = FormulaEngine.refName(c, r)
                    if (formulaDraft != activeRaw && activeId != tappedId) {
                        onSetCellValue(node, sel.selCol, sel.selRow, formulaDraft)
                    }
                    onSelectCell(c, r, sel.rangeMode)
                },
                modifier = Modifier.fillMaxSize()
            )
        }

        // Bottom Formula Status Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = selSummary ?: "Tap a cell to edit formula or toggle Range to select multiple cells",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun SheetCanvasGrid(
    nodeId: String,
    cells: Map<String, com.example.data.model.SheetCell>,
    evaluated: Map<String, Any>,
    sel: SheetSelectionState,
    cellBackground: Color,
    onTapCell: (col: Int, row: Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val density = LocalDensity.current
    val touchSlop = LocalViewConfiguration.current.touchSlop
    val scope = rememberCoroutineScope()

    val cellW = with(density) { 92.dp.toPx() }
    val rowNumW = with(density) { 42.dp.toPx() }
    val cellH = with(density) { 36.dp.toPx() }
    val headerH = cellH
    val hPad = with(density) { 6.dp.toPx() }

    val ext = LocalLumenColors.current
    val primaryColor = MaterialTheme.colorScheme.primary
    val onSurfaceColor = MaterialTheme.colorScheme.onSurface
    val onSurfaceVariantColor = MaterialTheme.colorScheme.onSurfaceVariant
    val surfaceVariantColor = MaterialTheme.colorScheme.surfaceVariant
    val outlineVariantColor = MaterialTheme.colorScheme.outlineVariant
    val errorColor = MaterialTheme.colorScheme.error

    val primaryBg = remember(primaryColor) { primaryColor.copy(alpha = 0.24f) }
    val rangeBg = remember(primaryColor) { primaryColor.copy(alpha = 0.11f) }
    val headerBg = remember(surfaceVariantColor, ext.isDark) {
        surfaceVariantColor.copy(alpha = if (ext.isDark) 0.44f else 0.62f)
    }
    val headerSelBg = remember(primaryColor) { primaryColor.copy(alpha = 0.18f) }

    val cellTextPx = with(density) { 13.sp.toPx() }
    val headerTextPx = with(density) { 12.sp.toPx() }
    val rowNumTextPx = with(density) { 11.sp.toPx() }

    val paints = remember(
        cellTextPx, headerTextPx, rowNumTextPx,
        onSurfaceColor, onSurfaceVariantColor, errorColor, primaryColor
    ) {
        SheetGridPaints(
            regular = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                textSize = cellTextPx
                color = onSurfaceColor.toArgb()
                typeface = Typeface.DEFAULT
            },
            bold = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                textSize = cellTextPx
                color = onSurfaceColor.toArgb()
                typeface = Typeface.DEFAULT_BOLD
            },
            error = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                textSize = cellTextPx
                color = errorColor.toArgb()
                typeface = Typeface.DEFAULT
            },
            errorBold = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                textSize = cellTextPx
                color = errorColor.toArgb()
                typeface = Typeface.DEFAULT_BOLD
            },
            header = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                textSize = headerTextPx
                color = onSurfaceColor.toArgb()
                textAlign = Paint.Align.CENTER
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
            },
            headerSelected = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                textSize = headerTextPx
                color = primaryColor.toArgb()
                textAlign = Paint.Align.CENTER
                typeface = Typeface.DEFAULT_BOLD
            },
            rowIndex = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                textSize = rowNumTextPx
                color = onSurfaceVariantColor.toArgb()
                textAlign = Paint.Align.CENTER
                typeface = Typeface.DEFAULT
            },
            rowIndexSelected = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                textSize = rowNumTextPx
                color = primaryColor.toArgb()
                textAlign = Paint.Align.CENTER
                typeface = Typeface.DEFAULT_BOLD
            }
        )
    }

    var scrollX by remember(nodeId) { mutableFloatStateOf(0f) }
    var scrollY by remember(nodeId) { mutableFloatStateOf(0f) }

    val latestOnTapCell by rememberUpdatedState(onTapCell)

    BoxWithConstraints(
        modifier = modifier
            .clipToBounds()
            .semantics { contentDescription = "Spreadsheet grid, active cell ${sel.label}" }
            .testTag("sheet_canvas_grid")
    ) {
        val viewportW = constraints.maxWidth.toFloat().coerceAtLeast(rowNumW + cellW)
        val viewportH = constraints.maxHeight.toFloat().coerceAtLeast(headerH + cellH)
        val bodyW = (viewportW - rowNumW).coerceAtLeast(1f)
        val bodyH = (viewportH - headerH).coerceAtLeast(1f)
        val maxScrollX = max(0f, FormulaEngine.COLS * cellW - bodyW)
        val maxScrollY = max(0f, FormulaEngine.ROWS * cellH - bodyH)

        // Keep selected cell inside visible viewport when selection moves via formula bar/buttons
        LaunchedEffect(sel.selCol, sel.selRow, maxScrollX, maxScrollY) {
            val cellLeft = sel.selCol * cellW
            val cellRight = cellLeft + cellW
            if (cellLeft < scrollX) scrollX = cellLeft
            else if (cellRight > scrollX + bodyW) scrollX = (cellRight - bodyW).coerceIn(0f, maxScrollX)

            val cellTop = sel.selRow * cellH
            val cellBottom = cellTop + cellH
            if (cellTop < scrollY) scrollY = cellTop
            else if (cellBottom > scrollY + bodyH) scrollY = (cellBottom - bodyH).coerceIn(0f, maxScrollY)
        }

        val currentMaxScrollX by rememberUpdatedState(maxScrollX)
        val currentMaxScrollY by rememberUpdatedState(maxScrollY)

        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(nodeId) {
                    var flingJob: kotlinx.coroutines.Job? = null
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        flingJob?.cancel()
                        val tracker = VelocityTracker()
                        tracker.addPosition(down.uptimeMillis, down.position)
                        var totalDrag = 0f
                        var dragged = false

                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id }
                                ?: event.changes.firstOrNull()
                                ?: break
                            if (!change.pressed) {
                                change.consume()
                                break
                            }
                            val delta = change.positionChange()
                            if (delta != Offset.Zero) {
                                totalDrag += hypotDist(delta.x, delta.y)
                                if (!dragged && totalDrag > touchSlop) {
                                    dragged = true
                                }
                                if (dragged) {
                                    scrollX = (scrollX - delta.x).coerceIn(0f, currentMaxScrollX)
                                    scrollY = (scrollY - delta.y).coerceIn(0f, currentMaxScrollY)
                                    tracker.addPosition(change.uptimeMillis, change.position)
                                    change.consume()
                                }
                            }
                        }

                        if (!dragged) {
                            val x = down.position.x
                            val y = down.position.y
                            if (x >= rowNumW && y >= headerH) {
                                val col = floor((x - rowNumW + scrollX) / cellW).toInt()
                                    .coerceIn(0, FormulaEngine.COLS - 1)
                                val row = floor((y - headerH + scrollY) / cellH).toInt()
                                    .coerceIn(0, FormulaEngine.ROWS - 1)
                                latestOnTapCell(col, row)
                            }
                        } else {
                            val vel = tracker.calculateVelocity()
                            val vx = vel.x
                            val vy = vel.y
                            if (abs(vx) > 60f || abs(vy) > 60f) {
                                val decay = exponentialDecay<Float>(frictionMultiplier = 1.6f)
                                flingJob = scope.launch {
                                    val xAnim = Animatable(scrollX)
                                    val yAnim = Animatable(scrollY)
                                    launch {
                                        if (abs(vx) > 60f) {
                                            xAnim.animateDecay(-vx, decay) {
                                                val clamped = value.coerceIn(0f, currentMaxScrollX)
                                                scrollX = clamped
                                                if (value != clamped) return@animateDecay
                                            }
                                        }
                                    }
                                    launch {
                                        if (abs(vy) > 60f) {
                                            yAnim.animateDecay(-vy, decay) {
                                                val clamped = value.coerceIn(0f, currentMaxScrollY)
                                                scrollY = clamped
                                                if (value != clamped) return@animateDecay
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
        ) {
            val canvasW = size.width
            val canvasH = size.height
            val clampedX = scrollX.coerceIn(0f, max(0f, FormulaEngine.COLS * cellW - (canvasW - rowNumW)))
            val clampedY = scrollY.coerceIn(0f, max(0f, FormulaEngine.ROWS * cellH - (canvasH - headerH)))

            val firstCol = floor(clampedX / cellW).toInt().coerceIn(0, FormulaEngine.COLS - 1)
            val lastCol = min(
                FormulaEngine.COLS - 1,
                floor((clampedX + canvasW - rowNumW) / cellW).toInt() + 1
            )
            val firstRow = floor(clampedY / cellH).toInt().coerceIn(0, FormulaEngine.ROWS - 1)
            val lastRow = min(
                FormulaEngine.ROWS - 1,
                floor((clampedY + canvasH - headerH) / cellH).toInt() + 1
            )

            // 1. Scrollable Body Cells
            clipRect(left = rowNumW, top = headerH, right = canvasW, bottom = canvasH) {
                for (r in firstRow..lastRow) {
                    val top = headerH + r * cellH - clampedY
                    for (c in firstCol..lastCol) {
                        val left = rowNumW + c * cellW - clampedX
                        val id = FormulaEngine.refName(c, r)
                        val cell = cells[id]
                        val valAny = evaluated[id]
                        val isErr = FormulaEngine.isErrorValue(valAny, cell?.v)
                        val isPrimary = c == sel.selCol && r == sel.selRow
                        val isInRange = c in sel.c0..sel.c1 && r in sel.r0..sel.r1

                        val bg = when {
                            isPrimary -> primaryBg
                            isInRange -> rangeBg
                            else -> cellBackground
                        }
                        drawRect(color = bg, topLeft = Offset(left, top), size = Size(cellW, cellH))
                        drawRect(
                            color = outlineVariantColor,
                            topLeft = Offset(left, top),
                            size = Size(cellW, cellH),
                            style = Stroke(width = 1f)
                        )

                        val formatted = if (cell == null) "" else FormulaEngine.formatValue(valAny)
                        if (formatted.isNotEmpty()) {
                            val paint = when {
                                isErr && cell?.b == true -> paints.errorBold
                                isErr -> paints.error
                                cell?.b == true -> paints.bold
                                else -> paints.regular
                            }
                            drawCellText(
                                text = formatted,
                                paint = paint,
                                alignRight = valAny is Number,
                                left = left,
                                top = top,
                                width = cellW,
                                height = cellH,
                                hPad = hPad
                            )
                        }

                        if (isPrimary) {
                            drawRect(
                                color = primaryColor,
                                topLeft = Offset(left + 1.5f, top + 1.5f),
                                size = Size(cellW - 3f, cellH - 3f),
                                style = Stroke(width = 3f)
                            )
                        }
                    }
                }
            }

            // 2. Sticky Column Headers (A..Z)
            clipRect(left = rowNumW, top = 0f, right = canvasW, bottom = headerH) {
                drawRect(color = headerBg, topLeft = Offset(rowNumW, 0f), size = Size(canvasW - rowNumW, headerH))
                for (c in firstCol..lastCol) {
                    val left = rowNumW + c * cellW - clampedX
                    val inSelCol = c in sel.c0..sel.c1
                    if (inSelCol) {
                        drawRect(color = headerSelBg, topLeft = Offset(left, 0f), size = Size(cellW, headerH))
                    }
                    drawRect(
                        color = outlineVariantColor,
                        topLeft = Offset(left, 0f),
                        size = Size(cellW, headerH),
                        style = Stroke(width = 1f)
                    )
                    val paint = if (inSelCol) paints.headerSelected else paints.header
                    drawCenteredText(
                        text = FormulaEngine.colName(c),
                        paint = paint,
                        cx = left + cellW / 2f,
                        top = 0f,
                        height = headerH
                    )
                }
            }

            // 3. Sticky Row Index Column (1..100)
            clipRect(left = 0f, top = headerH, right = rowNumW, bottom = canvasH) {
                drawRect(color = headerBg, topLeft = Offset(0f, headerH), size = Size(rowNumW, canvasH - headerH))
                for (r in firstRow..lastRow) {
                    val top = headerH + r * cellH - clampedY
                    val inSelRow = r in sel.r0..sel.r1
                    if (inSelRow) {
                        drawRect(color = headerSelBg, topLeft = Offset(0f, top), size = Size(rowNumW, cellH))
                    }
                    drawRect(
                        color = outlineVariantColor,
                        topLeft = Offset(0f, top),
                        size = Size(rowNumW, cellH),
                        style = Stroke(width = 1f)
                    )
                    val paint = if (inSelRow) paints.rowIndexSelected else paints.rowIndex
                    drawCenteredText(
                        text = (r + 1).toString(),
                        paint = paint,
                        cx = rowNumW / 2f,
                        top = top,
                        height = cellH
                    )
                }
            }

            // 4. Top-Left Corner Header ("#")
            drawRect(color = headerBg, topLeft = Offset.Zero, size = Size(rowNumW, headerH))
            drawRect(
                color = outlineVariantColor,
                topLeft = Offset.Zero,
                size = Size(rowNumW, headerH),
                style = Stroke(width = 1f)
            )
            drawCenteredText(
                text = "#",
                paint = paints.rowIndex,
                cx = rowNumW / 2f,
                top = 0f,
                height = headerH
            )
        }
    }
}

private class SheetGridPaints(
    val regular: TextPaint,
    val bold: TextPaint,
    val error: TextPaint,
    val errorBold: TextPaint,
    val header: TextPaint,
    val headerSelected: TextPaint,
    val rowIndex: TextPaint,
    val rowIndexSelected: TextPaint
)

private fun DrawScope.drawCenteredText(
    text: String,
    paint: TextPaint,
    cx: Float,
    top: Float,
    height: Float
) {
    drawIntoCanvas { canvas ->
        val baseline = top + height / 2f - (paint.descent() + paint.ascent()) / 2f
        canvas.nativeCanvas.drawText(text, cx, baseline, paint)
    }
}

private fun DrawScope.drawCellText(
    text: String,
    paint: TextPaint,
    alignRight: Boolean,
    left: Float,
    top: Float,
    width: Float,
    height: Float,
    hPad: Float
) {
    val maxTextW = (width - hPad * 2f).coerceAtLeast(4f)
    val clipped = TextUtils.ellipsize(text, paint, maxTextW, TextUtils.TruncateAt.END)
    drawIntoCanvas { canvas ->
        val nc = canvas.nativeCanvas
        val textW = paint.measureText(clipped, 0, clipped.length)
        val x = if (alignRight) left + width - hPad - textW else left + hPad
        val baseline = top + height / 2f - (paint.descent() + paint.ascent()) / 2f
        nc.save()
        nc.clipRect(left + 1f, top + 1f, left + width - 1f, top + height - 1f)
        nc.drawText(clipped, 0, clipped.length, x, baseline, paint)
        nc.restore()
    }
}

private fun hypotDist(dx: Float, dy: Float): Float =
    kotlin.math.sqrt(dx * dx + dy * dy)
