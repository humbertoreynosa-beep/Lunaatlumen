package com.example.capabilities

import com.example.data.model.LumenNode
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicInteger

data class SnapshotFileEntry(
    val path: String,
    val nodeId: String,
    val nodeType: String,
    val contentText: String,
    val sha256: String,
    val byteSize: Int,
    val parentId: String
) {
    fun toJsonObject(): JSONObject = JSONObject().apply {
        put("path", path)
        put("node_id", nodeId)
        put("node_type", nodeType)
        put("sha256", sha256)
        put("bytes", byteSize)
    }
}

data class WorkspaceSnapshot(
    val snapshotId: String,
    val createdAtMs: Long,
    val label: String,
    val channel: String,
    val branch: String,
    val rootHash: String,
    val totalBytes: Long,
    val directories: Set<String>,
    val files: Map<String, SnapshotFileEntry>,
    val materializedDir: String? = null
) {
    fun toSummaryJson(): JSONObject = JSONObject().apply {
        put("snapshot_id", snapshotId)
        put("created_at_ms", createdAtMs)
        put("label", label)
        put("channel", channel)
        put("branch", branch)
        put("root_hash", rootHash)
        put("file_count", files.size)
        put("directory_count", directories.size)
        put("total_bytes", totalBytes)
        if (materializedDir != null) put("materialized_dir", materializedDir)
    }

    fun toDetailJson(): JSONObject = toSummaryJson().apply {
        put(
            "directories",
            JSONArray(directories.sorted())
        )
        put(
            "files",
            JSONArray().apply {
                files.keys.sorted().forEach { path ->
                    files[path]?.let { put(it.toJsonObject()) }
                }
            }
        )
    }
}

data class SnapshotDiffResult(
    val fromSnapshotId: String,
    val toTarget: String,
    val added: List<String>,
    val modified: List<String>,
    val deleted: List<String>,
    val unchangedCount: Int
) {
    fun toJsonObject(): JSONObject = JSONObject().apply {
        put("from_snapshot_id", fromSnapshotId)
        put("to_target", toTarget)
        put("added", JSONArray(added))
        put("modified", JSONArray(modified))
        put("deleted", JSONArray(deleted))
        put("unchanged_count", unchangedCount)
        put("has_changes", added.isNotEmpty() || modified.isNotEmpty() || deleted.isNotEmpty())
    }
}

data class SandboxFilesystemDelta(
    val upserts: Map<String, String>, // relPath -> content
    val deleted: List<String>,        // relPath
    val skippedReason: String? = null
) {
    val changedPaths: List<String> get() = (upserts.keys + deleted).sorted()
}

data class SnapshotRestoreOutcome(
    val snapshotId: String,
    val rootHash: String,
    val restoredFiles: Int,
    val trashedExtras: Int,
    val postSnapshotId: String
) {
    fun toJsonObject(): JSONObject = JSONObject().apply {
        put("snapshot_id", snapshotId)
        put("root_hash", rootHash)
        put("restored_files", restoredFiles)
        put("trashed_extras", trashedExtras)
        put("post_snapshot_id", postSnapshotId)
    }
}

/**
 * Immutable point-in-time workspace snapshots shared consistently across all Luna.OsX
 * applications (Docs, Sheets, Slides, Code, Files, Terminal) and capability channels
 * (Internal Harness, CLI, MCP, and Sandboxed Process Executor).
 */
class WorkspaceSnapshotStore(
    private val defaultMaterializeRoot: File? = null,
    private val maxRetainedSnapshots: Int = 32
) {
    private val lock = Any()
    private val seq = AtomicInteger(0)
    private val snapshots = linkedMapOf<String, WorkspaceSnapshot>()

    fun capture(
        bridge: CapabilityRuntimeBridge,
        label: String = "manual",
        channel: CapabilityChannel = CapabilityChannel.INTERNAL_HARNESS,
        materializeDir: File? = null,
        limits: SandboxResourceLimits = SandboxResourceLimits()
    ): WorkspaceSnapshot {
        val activeNodes = bridge.listNodes(includeTrashed = false)
        val dirs = linkedSetOf<String>()
        val fileMap = linkedMapOf<String, SnapshotFileEntry>()
        var totalBytes = 0L

        // Deterministic sort so identical workspace state always produces the same rootHash
        val sortedNodes = activeNodes.sortedBy { bridge.nodePath(it).lowercase() }
        for (node in sortedNodes) {
            val rawPath = bridge.nodePath(node)
            val safePath = sanitizeRelativePath(rawPath) ?: continue
            if (node.isFolder) {
                dirs += safePath
            } else {
                val text = bridge.readNodePlainText(node)
                val bytes = text.toByteArray(Charsets.UTF_8)
                val hash = sha256Hex(bytes)
                totalBytes += bytes.size
                fileMap[safePath] = SnapshotFileEntry(
                    path = safePath,
                    nodeId = node.id,
                    nodeType = node.type,
                    contentText = text,
                    sha256 = hash,
                    byteSize = bytes.size,
                    parentId = node.parent
                )
            }
        }

        val manifestString = buildString {
            dirs.sorted().forEach { append("D:").append(it).append('\n') }
            fileMap.keys.sorted().forEach { path ->
                val f = fileMap[path]!!
                append("F:").append(path).append('=').append(f.sha256).append('\n')
            }
        }
        val rootHash = sha256Hex(manifestString.toByteArray(Charsets.UTF_8))
        val idNum = seq.incrementAndGet()
        val id = "snap_${idNum.toString().padStart(4, '0')}_${rootHash.take(8)}"

        val resolvedMatDir = materializeDir ?: if (defaultMaterializeRoot != null) {
            File(defaultMaterializeRoot, id)
        } else null

        val materializedPath = if (materializeDir != null) {
            materializeSnapshotToDirectory(
                directories = dirs,
                files = fileMap,
                targetRoot = materializeDir,
                limits = limits
            )
            materializeDir.canonicalPath
        } else {
            null
        }

        val snap = WorkspaceSnapshot(
            snapshotId = id,
            createdAtMs = System.currentTimeMillis(),
            label = label.trim().ifEmpty { "manual" },
            channel = channel.wire,
            branch = bridge.gitBranch,
            rootHash = rootHash,
            totalBytes = totalBytes,
            directories = dirs,
            files = fileMap,
            materializedDir = materializedPath
        )

        synchronized(lock) {
            snapshots[id] = snap
            while (snapshots.size > maxRetainedSnapshots) {
                val oldest = snapshots.keys.firstOrNull() ?: break
                snapshots.remove(oldest)
            }
        }
        return snap
    }

    fun get(snapshotId: String): WorkspaceSnapshot? = synchronized(lock) {
        snapshots[snapshotId]
    }

    fun list(limit: Int = 20): List<WorkspaceSnapshot> = synchronized(lock) {
        snapshots.values.toList().reversed().take(limit.coerceIn(1, maxRetainedSnapshots))
    }

    fun diff(
        fromSnapshotId: String,
        toSnapshotId: String?,
        bridge: CapabilityRuntimeBridge
    ): SnapshotDiffResult? {
        val fromSnap = get(fromSnapshotId) ?: return null
        val targetEntries: Map<String, String>
        val targetName: String
        if (!toSnapshotId.isNullOrBlank()) {
            val toSnap = get(toSnapshotId) ?: return null
            targetEntries = toSnap.files.mapValues { it.value.sha256 }
            targetName = toSnap.snapshotId
        } else {
            val live = capture(bridge, label = "diff_probe", channel = CapabilityChannel.INTERNAL_HARNESS)
            targetEntries = live.files.mapValues { it.value.sha256 }
            targetName = "live_workspace"
        }

        val fromHashes = fromSnap.files.mapValues { it.value.sha256 }
        val allPaths = (fromHashes.keys + targetEntries.keys).sorted()
        val added = mutableListOf<String>()
        val modified = mutableListOf<String>()
        val deleted = mutableListOf<String>()
        var unchanged = 0

        for (p in allPaths) {
            val a = fromHashes[p]
            val b = targetEntries[p]
            when {
                a == null && b != null -> added += p
                a != null && b == null -> deleted += p
                a != b -> modified += p
                else -> unchanged++
            }
        }

        return SnapshotDiffResult(
            fromSnapshotId = fromSnapshotId,
            toTarget = targetName,
            added = added,
            modified = modified,
            deleted = deleted,
            unchangedCount = unchanged
        )
    }

    suspend fun restore(
        snapshotId: String,
        bridge: CapabilityRuntimeBridge,
        channel: CapabilityChannel = CapabilityChannel.INTERNAL_HARNESS
    ): SnapshotRestoreOutcome? {
        val target = get(snapshotId) ?: return null

        // 1) Write / update every file recorded in the snapshot
        var restored = 0
        for (path in target.files.keys.sorted()) {
            val entry = target.files[path] ?: continue
            bridge.writeFile(
                rawPath = path,
                contentText = entry.contentText,
                createIfMissing = true,
                overwrite = true,
                append = false
            )
            restored++
        }

        // 2) Move files created after the snapshot to Trash so state matches exactly
        var trashed = 0
        val currentFiles = bridge.listNodes(includeTrashed = false).filter { !it.isFolder }
        for (node in currentFiles) {
            val rel = sanitizeRelativePath(bridge.nodePath(node)) ?: continue
            if (!target.files.containsKey(rel)) {
                if (bridge.trashNode(node)) trashed++
            }
        }

        val post = capture(
            bridge = bridge,
            label = "restore:$snapshotId",
            channel = channel
        )

        return SnapshotRestoreOutcome(
            snapshotId = snapshotId,
            rootHash = target.rootHash,
            restoredFiles = restored,
            trashedExtras = trashed,
            postSnapshotId = post.snapshotId
        )
    }

    fun materializeSnapshotToDirectory(
        directories: Set<String>,
        files: Map<String, SnapshotFileEntry>,
        targetRoot: File,
        limits: SandboxResourceLimits
    ) {
        if (files.size > limits.maxWorkspaceFiles) {
            throw SandboxQuotaException(
                "Workspace file count (${files.size}) exceeds sandbox limit (${limits.maxWorkspaceFiles})"
            )
        }
        val total = files.values.sumOf { it.byteSize.toLong() }
        if (total > limits.maxWorkspaceBytes) {
            throw SandboxQuotaException(
                "Workspace size ($total bytes) exceeds sandbox limit (${limits.maxWorkspaceBytes} bytes)"
            )
        }

        if (!targetRoot.exists()) {
            targetRoot.mkdirs()
        }
        val canonicalRoot = targetRoot.canonicalFile

        directories.sorted().forEach { relDir ->
            val safe = sanitizeRelativePath(relDir) ?: return@forEach
            val destDir = resolveJailedFile(canonicalRoot, safe)
            destDir.mkdirs()
        }

        files.values.forEach { entry ->
            val safe = sanitizeRelativePath(entry.path) ?: return@forEach
            val destFile = resolveJailedFile(canonicalRoot, safe)
            destFile.parentFile?.mkdirs()
            destFile.writeText(entry.contentText, Charsets.UTF_8)
        }
    }

    fun collectSandboxDiffs(
        baseSnapshot: WorkspaceSnapshot,
        sandboxDir: File,
        limits: SandboxResourceLimits
    ): SandboxFilesystemDelta {
        if (!sandboxDir.exists()) {
            return SandboxFilesystemDelta(emptyMap(), emptyList())
        }
        val canonicalRoot = sandboxDir.canonicalFile
        val diskFiles = linkedMapOf<String, String>()
        var fileCount = 0
        var totalBytes = 0L

        fun scan(dir: File) {
            val children = dir.listFiles() ?: return
            for (child in children) {
                if (child.name == ".luna_tmp" || child.name == ".git") continue
                // Guard against symlink escapes out of sandbox jail
                val canonicalChild = runCatching { child.canonicalFile }.getOrNull() ?: continue
                if (!canonicalChild.path.startsWith(canonicalRoot.path + File.separator) &&
                    canonicalChild != canonicalRoot
                ) {
                    continue
                }
                if (child.isDirectory) {
                    scan(child)
                } else if (child.isFile) {
                    fileCount++
                    if (fileCount > limits.maxWorkspaceFiles) {
                        throw SandboxQuotaException("Sandbox created more than ${limits.maxWorkspaceFiles} files")
                    }
                    val size = child.length()
                    totalBytes += size
                    if (totalBytes > limits.maxWorkspaceBytes) {
                        throw SandboxQuotaException("Sandbox workspace writes exceed ${limits.maxWorkspaceBytes} bytes")
                    }
                    val rel = canonicalChild.relativeTo(canonicalRoot)
                        .path
                        .replace(File.separatorChar, '/')
                    val safeRel = sanitizeRelativePath(rel) ?: continue
                    diskFiles[safeRel] = canonicalChild.readText(Charsets.UTF_8)
                }
            }
        }

        return try {
            scan(canonicalRoot)
            val upserts = linkedMapOf<String, String>()
            val deleted = mutableListOf<String>()

            for ((path, content) in diskFiles) {
                val baseEntry = baseSnapshot.files[path]
                if (baseEntry == null || baseEntry.contentText != content) {
                    upserts[path] = content
                }
            }
            for (path in baseSnapshot.files.keys) {
                if (!diskFiles.containsKey(path)) {
                    deleted += path
                }
            }
            SandboxFilesystemDelta(upserts = upserts, deleted = deleted)
        } catch (q: SandboxQuotaException) {
            SandboxFilesystemDelta(emptyMap(), emptyList(), skippedReason = q.message)
        }
    }

    companion object {
        fun sanitizeRelativePath(raw: String): String? {
            val cleaned = raw.trim()
                .replace('\\', '/')
                .removePrefix("~/")
                .removePrefix("/")
                .trim('/')
            if (cleaned.isEmpty()) return null
            val parts = cleaned.split('/').filter { it.isNotEmpty() && it != "." }
            if (parts.isEmpty() || parts.any { it == ".." || it.contains('\u0000') }) return null
            return parts.joinToString("/")
        }

        fun resolveJailedFile(canonicalRoot: File, safeRelPath: String): File {
            val target = File(canonicalRoot, safeRelPath).canonicalFile
            val rootPath = canonicalRoot.path
            val targetPath = target.path
            require(targetPath == rootPath || targetPath.startsWith(rootPath + File.separator)) {
                "Sandbox path escape rejected: $safeRelPath"
            }
            return target
        }

        fun sha256Hex(bytes: ByteArray): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
            return digest.joinToString("") { "%02x".format(it) }
        }
    }
}

class SandboxQuotaException(message: String) : RuntimeException(message)
