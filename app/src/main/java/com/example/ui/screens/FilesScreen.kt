package com.example.ui.screens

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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.DriveFileMove
import androidx.compose.material.icons.automirrored.rounded.Label
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.automirrored.rounded.ViewList
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.Crop
import androidx.compose.material.icons.rounded.DeleteForever
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DriveFileRenameOutline
import androidx.compose.material.icons.rounded.FileCopy
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.RestoreFromTrash
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Slideshow
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material.icons.rounded.TableChart
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.model.FilesScope
import com.example.data.model.FilesSort
import com.example.data.model.LumenNode
import com.example.data.model.LumenNodeType
import com.example.ui.UiState
import com.example.ui.components.GlassCard
import com.example.ui.components.LumenGlassBottomSheet
import com.example.ui.components.LumenGlassDropdownMenu
import com.example.ui.components.MoveNodeDialog
import com.example.ui.components.TextPromptDialog
import com.example.ui.components.typeBrush
import com.example.ui.theme.LocalLumenColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FilesScreen(
    nodesState: UiState<List<LumenNode>>,
    scope: FilesScope,
    folderId: String,
    activeTag: String?,
    searchQuery: String,
    isGrid: Boolean,
    sort: FilesSort,
    onSetScopeFolder: (String) -> Unit,
    onSetQuickScope: (FilesScope, String?) -> Unit,
    onSearchChange: (String) -> Unit,
    onToggleGrid: () -> Unit,
    onSetSort: (FilesSort) -> Unit,
    onCreateFolder: (String, String) -> Unit,
    onCreateFile: (LumenNodeType, String) -> Unit,
    onImportDevice: () -> Unit,
    onOpenNode: (LumenNode) -> Unit,
    onRenameNode: (LumenNode, String) -> Unit,
    onMoveNode: (LumenNode, String) -> Unit,
    onToggleFavorite: (LumenNode) -> Unit,
    onUpdateTags: (LumenNode, String) -> Unit,
    onDuplicateNode: (LumenNode) -> Unit,
    onExportLumen: (LumenNode) -> Unit,
    onTrashNode: (LumenNode) -> Unit,
    onRestoreNode: (LumenNode) -> Unit,
    onPurgeNode: (LumenNode) -> Unit,
    onEmptyTrash: () -> Unit,
    modifier: Modifier = Modifier
) {
    val allNodes = (nodesState as? UiState.Success)?.data ?: emptyList()
    val byId = remember(allNodes) { allNodes.associateBy { it.id } }

    fun isInTrash(n: LumenNode): Boolean {
        var cur: LumenNode? = n
        var g = 0
        while (cur != null && g++ < 40) {
            if (cur.trashed) return true
            cur = if (cur.parent == "root") null else byId[cur.parent]
        }
        return false
    }

    val breadcrumbs = remember(folderId, allNodes) {
        val out = mutableListOf<LumenNode>()
        var cur: LumenNode? = byId[folderId]
        var g = 0
        while (cur != null && g++ < 40) {
            out.add(0, cur)
            cur = if (cur.parent == "root") null else byId[cur.parent]
        }
        out
    }

    val allTags = remember(allNodes) {
        allNodes.filter { !it.isFolder && !isInTrash(it) }
            .flatMap { it.tags }
            .distinct()
            .sorted()
    }

    val rootFolders = remember(allNodes) {
        allNodes.filter { it.isFolder && it.parent == "root" && !isInTrash(it) }
            .sortedBy { it.name.lowercase() }
    }

    val visibleItems = remember(allNodes, scope, folderId, activeTag, searchQuery, sort) {
        val q = searchQuery.trim().lowercase()
        val raw = when {
            q.isNotEmpty() || scope == FilesScope.SEARCH -> {
                allNodes.filter { !isInTrash(it) && (q.isEmpty() || it.name.lowercase().contains(q) || it.tags.any { t -> t.lowercase().contains(q) }) }
            }
            scope == FilesScope.TRASH -> allNodes.filter { it.trashed }
            scope == FilesScope.FAVORITES -> allNodes.filter { it.fav && !isInTrash(it) }
            scope == FilesScope.RECENT -> allNodes.filter { !it.isFolder && !isInTrash(it) }
                .sortedByDescending { maxOf(it.opened, it.updatedMillis) }
                .take(24)
            scope == FilesScope.TAG -> allNodes.filter { !isInTrash(it) && activeTag != null && activeTag in it.tags }
            else -> allNodes.filter { it.parent == folderId && !isInTrash(it) }
        }
        raw.sortedWith { a, b ->
            if (scope != FilesScope.RECENT && a.isFolder != b.isFolder) {
                return@sortedWith if (a.isFolder) -1 else 1
            }
            when (sort) {
                FilesSort.NAME -> a.name.lowercase().compareTo(b.name.lowercase())
                FilesSort.TYPE -> a.type.compareTo(b.type).let { if (it != 0) it else a.name.compareTo(b.name) }
                FilesSort.CREATED -> b.createdMillis.compareTo(a.createdMillis)
                FilesSort.UPDATED -> b.updatedMillis.compareTo(a.updatedMillis)
            }
        }
    }

    var showNewFolderDialog by remember { mutableStateOf(false) }
    var actionNode by remember { mutableStateOf<LumenNode?>(null) }
    var renameNodeTarget by remember { mutableStateOf<LumenNode?>(null) }
    var tagsNodeTarget by remember { mutableStateOf<LumenNode?>(null) }
    var moveNodeTarget by remember { mutableStateOf<LumenNode?>(null) }
    var sortMenuExpanded by remember { mutableStateOf(false) }
    var newFileMenuExpanded by remember { mutableStateOf(false) }

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val cols = when {
            !isGrid -> 1
            maxWidth >= 860.dp -> 3
            maxWidth >= 520.dp -> 2
            else -> 1
        }

        Column(modifier = Modifier.fillMaxSize()) {
            // Toolbar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = onSearchChange,
                    placeholder = { Text("Search files & tags…") },
                    leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                    singleLine = true,
                    shape = CircleShape,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("files_search_input")
                )
                Box {
                    IconButton(
                        onClick = { sortMenuExpanded = true },
                        modifier = Modifier.testTag("files_sort_btn")
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.Sort, contentDescription = "Sort files")
                    }
                    LumenGlassDropdownMenu(
                        expanded = sortMenuExpanded,
                        onDismissRequest = { sortMenuExpanded = false }
                    ) {
                        FilesSort.entries.forEach { option ->
                            DropdownMenuItem(
                                text = { Text("${option.label}${if (sort == option) " ✓" else ""}") },
                                onClick = {
                                    onSetSort(option)
                                    sortMenuExpanded = false
                                }
                            )
                        }
                    }
                }
                IconButton(
                    onClick = onToggleGrid,
                    modifier = Modifier.testTag("files_grid_toggle")
                ) {
                    Icon(
                        if (isGrid) Icons.AutoMirrored.Rounded.ViewList else Icons.Rounded.GridView,
                        contentDescription = if (isGrid) "List view" else "Grid view"
                    )
                }
            }

            // Scope filter chips + action bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                FilterChip(
                    selected = scope == FilesScope.FOLDER && folderId == "root",
                    onClick = { onSetScopeFolder("root") },
                    label = { Text("My files") },
                    modifier = Modifier.testTag("scope_root")
                )
                FilterChip(
                    selected = scope == FilesScope.RECENT,
                    onClick = { onSetQuickScope(FilesScope.RECENT, null) },
                    label = { Text("Recent") },
                    modifier = Modifier.testTag("scope_recent")
                )
                FilterChip(
                    selected = scope == FilesScope.FAVORITES,
                    onClick = { onSetQuickScope(FilesScope.FAVORITES, null) },
                    label = { Text("Favorites") },
                    modifier = Modifier.testTag("scope_favorites")
                )
                FilterChip(
                    selected = scope == FilesScope.TRASH,
                    onClick = { onSetQuickScope(FilesScope.TRASH, null) },
                    label = { Text("Trash") },
                    modifier = Modifier.testTag("scope_trash")
                )
                rootFolders.forEach { f ->
                    FilterChip(
                        selected = scope == FilesScope.FOLDER && folderId == f.id,
                        onClick = { onSetScopeFolder(f.id) },
                        leadingIcon = { Icon(Icons.Rounded.Folder, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        label = { Text(f.name) },
                        modifier = Modifier.testTag("scope_folder_${f.id}")
                    )
                }
                allTags.forEach { t ->
                    FilterChip(
                        selected = scope == FilesScope.TAG && activeTag == t,
                        onClick = { onSetQuickScope(FilesScope.TAG, t) },
                        label = { Text("#$t") },
                        modifier = Modifier.testTag("scope_tag_$t")
                    )
                }
            }

            // Breadcrumbs & quick actions
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .horizontalScroll(rememberScrollState()),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val heading = when (scope) {
                        FilesScope.RECENT -> "Recent"
                        FilesScope.FAVORITES -> "Favorites"
                        FilesScope.TRASH -> "Trash"
                        FilesScope.TAG -> "#${activeTag ?: ""}"
                        FilesScope.SEARCH -> "Search"
                        FilesScope.FOLDER -> "My files"
                    }
                    Text(
                        text = heading,
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.clickable { onSetScopeFolder("root") }
                    )
                    if (scope == FilesScope.FOLDER) {
                        breadcrumbs.forEach { crumb ->
                            Text("  ›  ", color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(
                                text = crumb.name,
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.clickable { onSetScopeFolder(crumb.id) }
                            )
                        }
                    }
                }

                if (scope == FilesScope.TRASH && visibleItems.isNotEmpty()) {
                    OutlinedButton(
                        onClick = onEmptyTrash,
                        modifier = Modifier.testTag("files_empty_trash_btn")
                    ) {
                        Text("Empty trash")
                    }
                } else {
                    IconButton(
                        onClick = { showNewFolderDialog = true },
                        modifier = Modifier.testTag("files_new_folder_btn")
                    ) {
                        Icon(Icons.Rounded.CreateNewFolder, contentDescription = "New folder")
                    }
                    IconButton(
                        onClick = onImportDevice,
                        modifier = Modifier.testTag("files_import_btn")
                    ) {
                        Icon(Icons.Rounded.FileUpload, contentDescription = "Import file")
                    }
                    Box {
                        Button(
                            onClick = { newFileMenuExpanded = true },
                            modifier = Modifier.testTag("files_new_file_btn")
                        ) {
                            Text("+ New")
                        }
                        LumenGlassDropdownMenu(
                            expanded = newFileMenuExpanded,
                            onDismissRequest = { newFileMenuExpanded = false }
                        ) {
                            val targetParent = if (scope == FilesScope.FOLDER) folderId else "root"
                            DropdownMenuItem(
                                text = { Text("Document") },
                                leadingIcon = { Icon(Icons.Rounded.Description, contentDescription = null) },
                                onClick = { newFileMenuExpanded = false; onCreateFile(LumenNodeType.DOC, targetParent) }
                            )
                            DropdownMenuItem(
                                text = { Text("Spreadsheet") },
                                leadingIcon = { Icon(Icons.Rounded.TableChart, contentDescription = null) },
                                onClick = { newFileMenuExpanded = false; onCreateFile(LumenNodeType.SHEET, targetParent) }
                            )
                            DropdownMenuItem(
                                text = { Text("Presentation") },
                                leadingIcon = { Icon(Icons.Rounded.Slideshow, contentDescription = null) },
                                onClick = { newFileMenuExpanded = false; onCreateFile(LumenNodeType.SLIDES, targetParent) }
                            )
                            DropdownMenuItem(
                                text = { Text("Code file") },
                                leadingIcon = { Icon(Icons.Rounded.Code, contentDescription = null) },
                                onClick = { newFileMenuExpanded = false; onCreateFile(LumenNodeType.CODE, targetParent) }
                            )
                        }
                    }
                }
            }

            LazyVerticalGrid(
                columns = GridCells.Fixed(cols),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 24.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                if (visibleItems.isEmpty()) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        GlassCard(modifier = Modifier.fillMaxWidth()) {
                            Column(
                                modifier = Modifier.padding(28.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Text(
                                    text = if (scope == FilesScope.TRASH) "Trash is empty." else "Nothing here yet.",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                } else {
                    items(visibleItems, key = { it.id }) { node ->
                        FileNodeCard(
                            node = node,
                            inTrash = scope == FilesScope.TRASH,
                            onClick = {
                                if (scope == FilesScope.TRASH) actionNode = node else onOpenNode(node)
                            },
                            onToggleFav = { onToggleFavorite(node) },
                            onMore = { actionNode = node }
                        )
                    }
                }
            }
        }
    }

    if (showNewFolderDialog) {
        TextPromptDialog(
            title = "New folder",
            initialValue = "",
            placeholder = "Folder name",
            confirmLabel = "Create",
            onDismiss = { showNewFolderDialog = false },
            onConfirm = { name ->
                val targetParent = if (scope == FilesScope.FOLDER) folderId else "root"
                onCreateFolder(name, targetParent)
            }
        )
    }

    actionNode?.let { node ->
        val inTrash = isInTrash(node)
        LumenGlassBottomSheet(onDismissRequest = { actionNode = null }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(node.name, style = MaterialTheme.typography.titleLarge)
                Text(
                    node.nodeType.label,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))

                if (inTrash) {
                    SheetActionRow("Restore", Icons.Rounded.RestoreFromTrash) {
                        actionNode = null
                        onRestoreNode(node)
                    }
                    SheetActionRow("Delete forever", Icons.Rounded.DeleteForever) {
                        actionNode = null
                        onPurgeNode(node)
                    }
                } else {
                    SheetActionRow("Open", Icons.Rounded.Description) {
                        actionNode = null
                        onOpenNode(node)
                    }
                    SheetActionRow("Rename", Icons.Rounded.DriveFileRenameOutline) {
                        actionNode = null
                        renameNodeTarget = node
                    }
                    SheetActionRow("Move to folder…", Icons.AutoMirrored.Rounded.DriveFileMove) {
                        actionNode = null
                        moveNodeTarget = node
                    }
                    SheetActionRow(
                        if (node.fav) "Remove favorite" else "Add to favorites",
                        if (node.fav) Icons.Rounded.Star else Icons.Rounded.StarBorder
                    ) {
                        actionNode = null
                        onToggleFavorite(node)
                    }
                    SheetActionRow("Edit tags", Icons.AutoMirrored.Rounded.Label) {
                        actionNode = null
                        tagsNodeTarget = node
                    }
                    if (!node.isFolder) {
                        SheetActionRow("Duplicate", Icons.Rounded.FileCopy) {
                            actionNode = null
                            onDuplicateNode(node)
                        }
                        SheetActionRow("Save as .lumen package", Icons.Rounded.Download) {
                            actionNode = null
                            onExportLumen(node)
                        }
                    }
                    SheetActionRow("Move to Trash", Icons.Rounded.DeleteForever) {
                        actionNode = null
                        onTrashNode(node)
                    }
                }
            }
        }
    }

    renameNodeTarget?.let { node ->
        TextPromptDialog(
            title = "Rename",
            initialValue = node.name,
            confirmLabel = "Save",
            onDismiss = { renameNodeTarget = null },
            onConfirm = { newName -> onRenameNode(node, newName) }
        )
    }

    tagsNodeTarget?.let { node ->
        TextPromptDialog(
            title = "Tags (comma separated)",
            initialValue = node.tags.joinToString(", "),
            placeholder = "work, q3, draft",
            confirmLabel = "Save",
            onDismiss = { tagsNodeTarget = null },
            onConfirm = { raw -> onUpdateTags(node, raw) }
        )
    }

    moveNodeTarget?.let { node ->
        MoveNodeDialog(
            node = node,
            allNodes = allNodes,
            onDismiss = { moveNodeTarget = null },
            onMoveTo = { target -> onMoveNode(node, target) }
        )
    }
}

@Composable
private fun SheetActionRow(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp))
        Text(label, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun FileNodeCard(
    node: LumenNode,
    inTrash: Boolean,
    onClick: () -> Unit,
    onToggleFav: () -> Unit,
    onMore: () -> Unit
) {
    val dateFmt = remember { SimpleDateFormat("MMM d", Locale.getDefault()) }
    GlassCard(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .testTag("file_item_${node.id}"),
        shape = RoundedCornerShape(16.dp)
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(typeBrush(node.nodeType)),
                contentAlignment = Alignment.Center
            ) {
                val icon = when (node.nodeType) {
                    LumenNodeType.FOLDER -> Icons.Rounded.Folder
                    LumenNodeType.DOC -> Icons.Rounded.Description
                    LumenNodeType.SHEET -> Icons.Rounded.TableChart
                    LumenNodeType.SLIDES -> Icons.Rounded.Slideshow
                    LumenNodeType.CODE -> Icons.Rounded.Code
                    LumenNodeType.IMAGE -> Icons.Rounded.Crop
                }
                Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(20.dp))
            }

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = node.name,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${node.nodeType.label} · ${dateFmt.format(Date(node.updatedMillis))}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (node.tags.isNotEmpty()) {
                    val ext = LocalLumenColors.current
                    Spacer(Modifier.height(4.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        node.tags.take(3).forEach { tag ->
                            Surface(
                                shape = CircleShape,
                                color = ext.glassSurface,
                                border = BorderStroke(1.dp, ext.glassRimBrush)
                            ) {
                                Text(
                                    "#$tag",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }
                    }
                }
            }

            if (!inTrash) {
                IconButton(
                    onClick = onToggleFav,
                    modifier = Modifier.testTag("file_fav_${node.id}")
                ) {
                    Icon(
                        if (node.fav) Icons.Rounded.Star else Icons.Rounded.StarBorder,
                        contentDescription = if (node.fav) "Unfavorite" else "Favorite",
                        tint = if (node.fav) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            IconButton(
                onClick = onMore,
                modifier = Modifier.testTag("file_more_${node.id}")
            ) {
                Icon(Icons.Rounded.MoreVert, contentDescription = "File actions")
            }
        }
    }
}
