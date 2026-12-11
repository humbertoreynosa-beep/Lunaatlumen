package com.example.background

import com.example.capabilities.CapabilityChannel
import com.example.capabilities.CapabilityRuntimeBridge
import com.example.capabilities.DirectorPlanSnapshot
import com.example.capabilities.MailListResult
import com.example.capabilities.MailSendOutcome
import com.example.capabilities.MkdirOutcome
import com.example.capabilities.MoveRenameOutcome
import com.example.capabilities.OsEnvironmentStore
import com.example.capabilities.PlanRevisionAction
import com.example.capabilities.SandboxResourceLimits
import com.example.capabilities.SandboxedProcessManager
import com.example.capabilities.SnapshotDiffResult
import com.example.capabilities.SnapshotRestoreOutcome
import com.example.capabilities.SpawnedProcessRecord
import com.example.capabilities.WorkspaceSnapshot
import com.example.capabilities.WorkspaceSnapshotStore
import com.example.capabilities.WriteFileOutcome
import com.example.capabilities.inferLangForFileName
import com.example.capabilities.inferTypeForFileName
import com.example.data.model.LumenNode
import com.example.data.model.LumenNodeType
import com.example.data.model.LumenSpace
import com.example.data.model.MailFolder
import com.example.data.model.MailSendResult
import com.example.data.model.SheetCell
import com.example.data.model.SlideElement
import com.example.data.model.SlideItem
import com.example.data.repository.WorkspaceRepository
import com.example.domain.AutonomousJournalStore
import com.example.domain.DirectorJournalStore
import com.example.domain.FormulaEngine
import com.example.domain.HtmlSanitizer
import com.example.domain.LumenDefaults
import com.example.domain.LumenPackage
import com.example.domain.WorkspaceTerminalEngine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Headless [CapabilityRuntimeBridge] backed directly by [WorkspaceRepository],
 * [WorkspaceSnapshotStore], [SandboxedProcessManager], [OsEnvironmentStore],
 * and [BackgroundOperationStore] so WorkManager workers and the daemon service
 * can invoke ANY unified capability without an active Activity or ViewModel.
 */
class HeadlessCapabilityBridge(
    private val repository: WorkspaceRepository,
    private val userId: String,
    private val userDisplayName: String?,
    private val userEmail: String?,
    private val snapshotStore: WorkspaceSnapshotStore,
    private val processManager: SandboxedProcessManager,
    private val osEnvStore: OsEnvironmentStore,
    private val backgroundStore: BackgroundOperationStore,
    private val directorJournalStore: DirectorJournalStore,
    private val autonomousJournalStore: AutonomousJournalStore,
    private val sandboxRootDir: File? = null,
    private val serviceSupervisor: com.example.os.SystemServiceSupervisor? = null,
    private val ipcBus: com.example.os.LunaIpcBus? = null,
    private val hardwareMonitor: com.example.os.DeviceHardwareMonitor? = null,
    private val diagnosticsEngine: com.example.os.DiagnosticsAndRecoveryEngine? = null,
    private val deviceInteractionEngine: com.example.os.DeviceInteractionEngine? = null,
    private val orderCoordinator: com.example.os.LumenOrderCoordinator? = null,
    private val onTriggerOrderDrain: (() -> Unit)? = null,
    private val onRunPendingOrdersNow: (suspend () -> Int)? = null,
    private val externalStorageBridge: com.example.os.ExternalStorageBridge? = null,
    private val onControlBackground: (suspend (action: String, jobId: String?, intervalMinutes: Int?, daemonEnabled: Boolean?, capabilityId: String?) -> Map<String, Any?>)? = null,
    private val executionLedgerStore: com.example.domain.LunaExecutionLedgerStore =
        com.example.domain.LunaExecutionLedgerStore(sandboxRootDir?.parentFile?.let { File(it, "luna_ledger") }),
    private val pluginManager: com.example.os.LunaPluginManager? = null,
    private val remoteAccessManager: com.example.os.RemoteAccessManager? = null,
    private val localMemoryStore: com.example.os.LocalMemoryStore =
        com.example.os.LocalMemoryStore(sandboxRootDir?.parentFile?.let { File(it, "luna_local_memory") })
) : CapabilityRuntimeBridge {

    private val contentCache = ConcurrentHashMap<String, Map<String, Any?>>()
    private val nodeCache = ConcurrentHashMap<String, LumenNode>()

    override fun executionLedger(): com.example.domain.LunaExecutionLedgerStore = executionLedgerStore

    override fun localMemoryStore(): com.example.os.LocalMemoryStore = localMemoryStore

    override fun remoteAccessManager(): com.example.os.RemoteAccessManager? = remoteAccessManager

    override fun pluginManager(): com.example.os.LunaPluginManager? = pluginManager

    override fun appStorageRootDir(): File? = sandboxRootDir?.parentFile

    suspend fun refreshWorkspaceCache() {
        val nodes = runCatching { repository.getNodesOnce(userId) }.getOrDefault(emptyList())
        nodeCache.clear()
        nodes.forEach { n ->
            nodeCache[n.id] = n
            if (!n.isFolder && !n.trashed) {
                val payload = runCatching { repository.getNodeContentOnce(userId, n.id) }
                    .getOrDefault(n.content)
                contentCache[n.id] = payload
            }
        }
    }

    override val activeSpace: LumenSpace = LumenSpace.CODE
    override val activeNode: LumenNode?
        get() = listNodes(false).firstOrNull { !it.isFolder && it.nodeType == LumenNodeType.CODE }
            ?: listNodes(false).firstOrNull { !it.isFolder }
    override val isDarkTheme: Boolean = true
    override val focusMode: Boolean = false
    override val liteMode: Boolean = false
    override val desktopModeActive: Boolean = false
    override val gitBranch: String = "main"
    override val cwdFolderId: String = "root"
    override val cwdPath: String = "~"

    override fun listNodes(includeTrashed: Boolean): List<LumenNode> {
        val all = if (nodeCache.isNotEmpty()) {
            nodeCache.values.toList()
        } else {
            runBlocking { runCatching { repository.getNodesOnce(userId) }.getOrDefault(emptyList()) }
                .also { fetched -> fetched.forEach { nodeCache[it.id] = it } }
        }
        return if (includeTrashed) all else all.filter { !it.trashed }
    }

    override fun readNodeContent(node: LumenNode): Map<String, Any?> {
        return contentCache[node.id]
            ?: runBlocking { runCatching { repository.getNodeContentOnce(userId, node.id) }.getOrDefault(node.content) }
                .also { contentCache[node.id] = it }
    }

    override fun readNodePlainText(node: LumenNode): String {
        val map = readNodeContent(node)
        return when (node.nodeType) {
            LumenNodeType.CODE -> map["text"] as? String ?: ""
            LumenNodeType.DOC -> {
                val html = map["html"] as? String ?: ""
                LumenPackage.htmlStripToPlain(html).ifBlank { html }
            }
            LumenNodeType.SHEET -> LumenDefaults.mapToCells(map).entries
                .sortedBy { it.key }
                .joinToString("\n") { (k, c) -> "$k=${c.v}" }
            LumenNodeType.SLIDES -> LumenDefaults.mapToDeck(map).slides
                .mapIndexed { idx, s ->
                    "Slide ${idx + 1}: " + s.els.joinToString(" | ") { LumenPackage.htmlStripToPlain(it.html) }
                }.joinToString("\n")
            LumenNodeType.IMAGE -> "[Image asset: ${node.name}]"
            LumenNodeType.FOLDER -> ""
        }
    }

    override fun nodePath(node: LumenNode): String {
        val active = listNodes(includeTrashed = false).associateBy { it.id }
        val parts = mutableListOf<String>()
        var cur: LumenNode? = node
        var guard = 0
        while (cur != null && guard++ < 32) {
            parts.add(0, cur.name)
            cur = if (cur.parent == "root") null else active[cur.parent]
        }
        return parts.joinToString("/")
    }

    override fun resolveNode(rawPath: String): LumenNode? {
        val trimmed = rawPath.trim().removeSuffix("/")
        if (trimmed.isEmpty() || trimmed == "/" || trimmed == "~") return null
        val active = listNodes(includeTrashed = false)
        active.firstOrNull { it.id == trimmed }?.let { return it }
        val clean = trimmed.removePrefix("~/").removePrefix("/")
        val parts = clean.split('/').filter { it.isNotEmpty() && it != "." }
        var curId = "root"
        var last: LumenNode? = null
        for (part in parts) {
            val match = active.firstOrNull { it.parent == curId && it.name == part }
                ?: active.firstOrNull { it.parent == curId && it.name.equals(part, ignoreCase = true) }
            if (match != null) {
                last = match
                curId = match.id
            } else {
                last = null
                break
            }
        }
        return last ?: active.firstOrNull { nodePath(it).equals(clean, ignoreCase = true) }
            ?: active.firstOrNull { it.name.equals(clean, ignoreCase = true) }
    }

    override fun resolveFolderId(rawPath: String?): String? {
        val clean = rawPath?.trim().orEmpty()
        if (clean.isEmpty() || clean == "/" || clean == "~" || clean == ".") return "root"
        return resolveNode(clean)?.takeIf { it.isFolder }?.id
    }

    override suspend fun writeFile(
        rawPath: String,
        contentText: String,
        createIfMissing: Boolean,
        overwrite: Boolean,
        append: Boolean
    ): WriteFileOutcome {
        val existing = resolveNode(rawPath)
        if (existing != null && !existing.isFolder) {
            val updated = if (append) {
                val prev = readNodePlainText(existing)
                if (prev.isEmpty()) contentText else "$prev\n$contentText"
            } else contentText
            val lang = inferLangForFileName(existing.name)
            val nextContent = WorkspaceTerminalEngine.contentMapForText(existing.nodeType, updated, lang)
            repository.saveFileContent(userId, existing, nextContent, forceSnapshot = true)
            contentCache[existing.id] = nextContent
            return WriteFileOutcome(existing, nodePath(existing), created = false, bytesWritten = updated.length)
        }
        val cleanName = rawPath.substringAfterLast('/').ifBlank { "untitled.txt" }
        val parentPart = rawPath.substringBeforeLast('/', "")
        val parentId = if (parentPart.isNotEmpty() && parentPart != rawPath) {
            resolveFolderId(parentPart) ?: "root"
        } else "root"
        val type = inferTypeForFileName(cleanName)
        val lang = inferLangForFileName(cleanName)
        val contentMap = WorkspaceTerminalEngine.contentMapForText(type, contentText, lang)
        val created = repository.createFile(userId, type, cleanName, contentMap, parentId)
        nodeCache[created.id] = created
        contentCache[created.id] = contentMap
        return WriteFileOutcome(created, nodePath(created), created = true, bytesWritten = contentText.length)
    }

    override suspend fun trashNode(node: LumenNode): Boolean {
        repository.trashNode(userId, node.id)
        nodeCache[node.id] = node.copy(trashed = true)
        return true
    }

    override suspend fun createDirectory(rawPath: String): MkdirOutcome? {
        val clean = rawPath.trim().removeSuffix("/").removePrefix("~/").removePrefix("/")
        if (clean.isEmpty()) return null
        resolveNode(clean)?.takeIf { it.isFolder }?.let {
            return MkdirOutcome(it, nodePath(it), created = false)
        }
        val folderName = clean.substringAfterLast('/')
        val parentPart = clean.substringBeforeLast('/', "")
        val parentId = if (parentPart.isNotEmpty() && parentPart != clean) {
            resolveFolderId(parentPart) ?: "root"
        } else "root"
        val created = repository.createFolder(userId, folderName, parentId)
        nodeCache[created.id] = created
        return MkdirOutcome(created, nodePath(created), created = true)
    }

    override suspend fun moveOrRenameNode(sourcePath: String, targetPath: String): MoveRenameOutcome? {
        val src = resolveNode(sourcePath) ?: return null
        val fromPath = nodePath(src)
        val trimmedTarget = targetPath.trim()
        val (newParent, newName) = if (trimmedTarget == "/" || trimmedTarget == "~" || trimmedTarget == "~/") {
            "root" to src.name
        } else {
            val targetFolder = resolveNode(trimmedTarget)?.takeIf { it.isFolder }
            if (targetFolder != null) {
                targetFolder.id to src.name
            } else {
                val explicitRoot = trimmedTarget.startsWith("/") || trimmedTarget.startsWith("~/")
                val cleanTarget = trimmedTarget.removePrefix("~/").removePrefix("/")
                val parentPart = cleanTarget.substringBeforeLast('/', "")
                val resolvedParent = when {
                    parentPart.isNotEmpty() && parentPart != cleanTarget -> resolveFolderId(parentPart) ?: src.parent
                    explicitRoot -> "root"
                    else -> src.parent
                }
                val namePart = cleanTarget.substringAfterLast('/').ifBlank { src.name }
                resolvedParent to namePart
            }
        }
        if (newParent != src.parent) {
            repository.moveNode(userId, src.id, newParent, newName)
        } else {
            repository.updateNodeMeta(userId, src.id, name = newName)
        }
        val updated = src.copy(parent = newParent, name = newName)
        nodeCache[src.id] = updated
        return MoveRenameOutcome(updated, fromPath, nodePath(updated))
    }

    override suspend fun setNodeFavorite(rawPath: String, favorite: Boolean?): Pair<LumenNode, Boolean>? {
        val target = resolveNode(rawPath) ?: return null
        val nextFav = favorite ?: !target.fav
        repository.updateNodeMeta(userId, target.id, fav = nextFav)
        val updated = target.copy(fav = nextFav)
        nodeCache[target.id] = updated
        return updated to nextFav
    }

    override suspend fun editDocument(targetPath: String?, mode: String, html: String): Pair<LumenNode, String>? {
        val docNode = if (!targetPath.isNullOrBlank()) {
            resolveNode(targetPath)?.takeIf { it.nodeType == LumenNodeType.DOC }
        } else {
            listNodes(false).firstOrNull { !it.isFolder && it.nodeType == LumenNodeType.DOC }
        } ?: return null
        val clean = HtmlSanitizer.sanitize(html)
        val nextHtml = if (mode.equals("replace", ignoreCase = true)) {
            clean
        } else {
            val prev = readNodeContent(docNode)["html"] as? String ?: ""
            HtmlSanitizer.sanitize("$prev$clean")
        }
        val payload = mapOf("html" to nextHtml)
        repository.saveFileContent(userId, docNode, payload, forceSnapshot = true)
        contentCache[docNode.id] = payload
        return docNode to nextHtml
    }

    override suspend fun editSheetCells(
        targetPath: String?,
        updates: Map<String, String>,
        clearRefs: List<String>
    ): Pair<LumenNode, Map<String, Any>>? {
        val sheetNode = if (!targetPath.isNullOrBlank()) {
            resolveNode(targetPath)?.takeIf { it.nodeType == LumenNodeType.SHEET }
        } else {
            listNodes(false).firstOrNull { !it.isFolder && it.nodeType == LumenNodeType.SHEET }
        } ?: return null
        val cells = LumenDefaults.mapToCells(readNodeContent(sheetNode)).toMutableMap()
        updates.forEach { (rawRef, rawVal) ->
            val ref = rawRef.trim().uppercase()
            if (FormulaEngine.parseRef(ref) != null) {
                if (rawVal.isEmpty()) cells.remove(ref)
                else cells[ref] = (cells[ref] ?: SheetCell()).copy(v = rawVal)
            }
        }
        clearRefs.forEach { cells.remove(it.trim().uppercase()) }
        val payload = LumenDefaults.cellsToMap(cells)
        repository.saveFileContent(userId, sheetNode, payload, forceSnapshot = true)
        contentCache[sheetNode.id] = payload
        val eval = FormulaEngine.SheetDependencyGraph(cells).values()
        return sheetNode to eval
    }

    override suspend fun editSlidesDeck(
        targetPath: String?,
        action: String,
        title: String?,
        bullets: List<String>,
        theme: String?
    ): Pair<LumenNode, String>? {
        val deckNode = if (!targetPath.isNullOrBlank()) {
            resolveNode(targetPath)?.takeIf { it.nodeType == LumenNodeType.SLIDES }
        } else {
            listNodes(false).firstOrNull { !it.isFolder && it.nodeType == LumenNodeType.SLIDES }
        } ?: return null
        val cur = LumenDefaults.mapToDeck(readNodeContent(deckNode))
        val updated = when (action.lowercase()) {
            "set_theme" -> cur.copy(theme = theme?.ifBlank { cur.theme } ?: cur.theme)
            else -> {
                val slide = SlideItem(
                    id = LumenDefaults.newUid(),
                    els = listOf(
                        SlideElement(
                            id = LumenDefaults.newUid(),
                            type = "text",
                            x = 8f, y = 12f, w = 84f, h = 18f, size = 44,
                            html = "<b>${HtmlSanitizer.escapeHtml(title ?: "Untitled Slide")}</b>"
                        ),
                        SlideElement(
                            id = LumenDefaults.newUid(),
                            type = "text",
                            x = 8f, y = 34f, w = 84f, h = 52f, size = 24,
                            html = bullets.joinToString("<br>") { "• ${HtmlSanitizer.escapeHtml(it)}" }
                        )
                    )
                )
                cur.copy(slides = cur.slides + slide)
            }
        }
        val payload = LumenDefaults.deckToMap(updated)
        repository.saveFileContent(userId, deckNode, payload, forceSnapshot = true)
        contentCache[deckNode.id] = payload
        val msg = if (action.lowercase() == "set_theme") {
            "Applied slide theme ${updated.theme}"
        } else {
            "Added slide \"${title ?: "Untitled"}\" (${updated.slides.size} total)"
        }
        return deckNode to msg
    }

    override suspend fun listMailMessages(folder: String, limit: Int): MailListResult {
        val all = runCatching { repository.observeMessages(userId).first() }.getOrDefault(emptyList())
        val normalizedFolder = folder.trim().lowercase()
        val filtered = if (normalizedFolder == "all" || normalizedFolder.isBlank()) {
            all
        } else {
            all.filter { it.folder.equals(normalizedFolder, ignoreCase = true) }
        }.sortedByDescending { it.sentAtMs }
        return MailListResult(
            folder = normalizedFolder.ifBlank { "all" },
            totalCount = filtered.size,
            unreadCount = filtered.count { it.unread },
            messages = filtered.take(limit.coerceIn(1, 50)).map { m ->
                mapOf(
                    "id" to m.id,
                    "folder" to m.folder,
                    "from" to m.from,
                    "to" to m.to,
                    "subject" to m.subject,
                    "unread" to m.unread,
                    "starred" to m.starred,
                    "sent_at_ms" to m.sentAtMs
                )
            }
        )
    }

    override suspend fun sendMailMessage(to: String, subject: String, body: String): MailSendOutcome {
        val senderEmail = LumenDefaults.defaultLumenAddress(userDisplayName, userEmail)
        return when (val res = repository.sendEmail(userId, senderEmail, to, subject, body)) {
            is MailSendResult.DeliveredInApp -> MailSendOutcome(
                ok = true,
                status = "delivered_in_app",
                recipientEmail = res.recipientEmail,
                message = "Delivered to ${res.recipientEmail}"
            )
            is MailSendResult.LocalPreviewSent -> MailSendOutcome(
                ok = true,
                status = "local_preview_sent",
                recipientEmail = res.recipientEmail,
                message = "Saved to Sent (${res.recipientEmail})"
            )
            is MailSendResult.ExternalHandoffRequired -> MailSendOutcome(
                ok = true,
                status = "external_handoff_queued",
                recipientEmail = res.externalEmail,
                message = "Saved to Sent and queued for external delivery (${res.externalEmail})",
                externalHandoff = true
            )
            is MailSendResult.RecipientNotFound -> MailSendOutcome(
                ok = false,
                status = "recipient_not_found",
                recipientEmail = res.recipientEmail,
                message = "${res.recipientEmail} is not registered in Lumen"
            )
            is MailSendResult.InvalidInput -> MailSendOutcome(
                ok = false,
                status = "invalid_input",
                recipientEmail = to,
                message = res.reason
            )
        }
    }

    override suspend fun spawnCommand(
        command: String,
        cwdPath: String?,
        timeoutMs: Int,
        maxStdoutBytes: Int,
        maxStderrBytes: Int,
        maxOutputLines: Int,
        background: Boolean,
        syncBack: Boolean
    ): SpawnedProcessRecord = processManager.spawn(
        command = command,
        bridge = this,
        channel = CapabilityChannel.BACKGROUND_WORKER,
        cwdPath = cwdPath,
        limits = SandboxResourceLimits(
            timeoutMs = timeoutMs,
            maxStdoutBytes = maxStdoutBytes,
            maxStderrBytes = maxStderrBytes,
            maxOutputLines = maxOutputLines
        ),
        wait = !background,
        syncBack = syncBack
    )

    override fun getProcessStatus(pid: Int): SpawnedProcessRecord? = processManager.getStatus(pid)
    override suspend fun cancelProcess(pid: Int, force: Boolean, reason: String): SpawnedProcessRecord? =
        processManager.cancel(pid, force, reason)
    override fun listProcesses(limit: Int, statusFilter: String?): List<SpawnedProcessRecord> =
        processManager.list(limit, statusFilter)

    override suspend fun createWorkspaceSnapshot(
        label: String,
        channel: CapabilityChannel,
        materialize: Boolean
    ): WorkspaceSnapshot = snapshotStore.capture(
        bridge = this,
        label = label,
        channel = channel,
        materializeDir = if (materialize) File(sandboxRootDir ?: SandboxedProcessManager.defaultSandboxBaseDir(), "bg_snap_${System.currentTimeMillis()}") else null
    )

    override fun listWorkspaceSnapshots(limit: Int): List<WorkspaceSnapshot> = snapshotStore.list(limit)
    override fun diffWorkspaceSnapshot(fromSnapshotId: String, toSnapshotId: String?): SnapshotDiffResult? =
        snapshotStore.diff(fromSnapshotId, toSnapshotId, this)
    override suspend fun restoreWorkspaceSnapshot(snapshotId: String): SnapshotRestoreOutcome? =
        snapshotStore.restore(snapshotId, this, CapabilityChannel.BACKGROUND_WORKER)

    override fun currentPlan(): DirectorPlanSnapshot? = null
    override fun createPlan(intent: String, summary: String, actions: List<PlanRevisionAction>): DirectorPlanSnapshot? = null
    override fun revisePlan(reason: String, newSummary: String?, actions: List<PlanRevisionAction>): DirectorPlanSnapshot? = null
    override suspend fun setWorkspaceSetting(setting: String, enabled: Boolean?): String = "headless ($setting)"
    override suspend fun navigateSpace(spaceKey: String): Boolean = false
    override suspend fun openNode(node: LumenNode) {}

    override fun autonomousStatus(): Map<String, Any?> {
        val auto = autonomousJournalStore.loadRestorable(userId)
        val pendingDir = directorJournalStore.loadRestorableState(userId)
        val pendingTaskId = when (pendingDir) {
            is com.example.domain.CoreOrchestrationState.AwaitingApproval -> pendingDir.taskId
            is com.example.domain.CoreOrchestrationState.Executing -> pendingDir.taskId
            is com.example.domain.CoreOrchestrationState.RecoveryNeeded -> pendingDir.taskId
            else -> null
        }
        return mapOf(
            "mission_id" to (auto?.missionId ?: ""),
            "goal" to (auto?.goal ?: ""),
            "phase" to (auto?.phase?.wire ?: "idle"),
            "policy" to (auto?.policy?.wire ?: "bounded_workspace"),
            "current_round" to (auto?.currentRound ?: 0),
            "operations_executed" to (auto?.operationsExecuted ?: 0),
            "enabled_watchers" to (auto?.enabledWatchers?.sorted() ?: emptyList<String>()),
            "mission_log" to (auto?.missionLog ?: emptyList<String>()),
            "recoverable_director_task" to pendingTaskId
        )
    }

    override fun osEnvironment(): Map<String, String> = osEnvStore.snapshot()

    override fun setOsEnvVar(key: String, value: String?): Map<String, String> =
        if (value == null) osEnvStore.unset(key) else osEnvStore.set(key, value)

    override suspend fun scheduleBackgroundJob(
        capabilityId: String,
        args: Map<String, Any?>,
        intervalMinutes: Int,
        label: String
    ): Map<String, Any?> {
        val job = backgroundStore.addOrUpdateJob(capabilityId, args, intervalMinutes, label)
        backgroundStore.updateConfig { it.copy(persistentEnabled = true) }
        onControlBackground?.invoke("enable_persistent", job.id, intervalMinutes, null, capabilityId)
        return backgroundStore.currentSnapshot().toCapabilityMap() + ("created_job_id" to job.id)
    }

    override fun listBackgroundJobs(): Map<String, Any?> =
        backgroundStore.currentSnapshot().toCapabilityMap()

    override suspend fun controlBackgroundOperation(
        action: String,
        jobId: String?,
        intervalMinutes: Int?,
        daemonEnabled: Boolean?,
        capabilityId: String?
    ): Map<String, Any?>? {
        onControlBackground?.let { handler ->
            return handler(action, jobId, intervalMinutes, daemonEnabled, capabilityId)
        }
        when (action.lowercase()) {
            "cancel_job" -> if (!jobId.isNullOrBlank()) backgroundStore.removeJob(jobId)
            "toggle_job" -> if (!jobId.isNullOrBlank()) backgroundStore.toggleJob(jobId)
            "enable_persistent" -> backgroundStore.updateConfig {
                it.copy(
                    persistentEnabled = true,
                    intervalMinutes = intervalMinutes ?: it.intervalMinutes,
                    daemonEnabled = daemonEnabled ?: it.daemonEnabled
                )
            }
            "disable_persistent" -> backgroundStore.updateConfig {
                it.copy(persistentEnabled = false, daemonEnabled = false)
            }
        }
        return backgroundStore.currentSnapshot().toCapabilityMap()
    }

    override fun listSystemServices(): Map<String, Any?> =
        serviceSupervisor?.summaryMap() ?: super.listSystemServices()

    override suspend fun controlSystemService(serviceId: String, action: String): Map<String, Any?>? {
        val sup = serviceSupervisor ?: return null
        when (action.lowercase()) {
            "start" -> sup.startService(serviceId)
            "stop" -> sup.stopService(serviceId)
            "restart" -> sup.restartService(serviceId)
            "probe" -> sup.probeAllServices(autoHeal = true)
            else -> return null
        }
        return sup.summaryMap() + mapOf("service_id" to serviceId, "action" to action.lowercase())
    }

    override fun sendIpcMessage(
        sender: String,
        recipient: String,
        topic: String,
        payloadJson: String,
        correlationId: String?
    ): Map<String, Any?>? = ipcBus?.send(
        sender = sender,
        recipient = recipient,
        topic = topic,
        payloadJson = payloadJson,
        correlationId = correlationId ?: ""
    )?.toCapabilityMap()

    override fun pollIpcMessages(
        recipient: String?,
        topic: String?,
        ackId: String?,
        limit: Int
    ): Map<String, Any?> {
        val bus = ipcBus ?: return super.pollIpcMessages(recipient, topic, ackId, limit)
        if (!ackId.isNullOrBlank()) {
            bus.ack(ackId, "capability_bridge")
        }
        val list = bus.poll(recipient = recipient, topic = topic, markDelivered = true, limit = limit)
        val snap = bus.statusSnapshot()
        return snap.toCapabilityMap() + mapOf("envelopes" to list.map { it.toCapabilityMap() })
    }

    override fun ipcStatus(): Map<String, Any?> =
        ipcBus?.statusSnapshot()?.toCapabilityMap() ?: super.ipcStatus()

    override fun hardwareTelemetry(): Map<String, Any?> =
        hardwareMonitor?.refresh()?.toCapabilityMap() ?: super.hardwareTelemetry()

    override suspend fun sampleHardwareSensors(): Map<String, Any?> {
        val hw = hardwareMonitor ?: return super.sampleHardwareSensors()
        val sensors = hw.availableSensors().map { s ->
            mapOf("name" to s.name, "type" to s.typeLabel, "vendor" to s.vendor, "max_range" to s.maxRange)
        }
        val live = hw.sampleLiveSensors(300L)
        return mapOf("sensors" to sensors, "live_samples" to live)
    }

    override fun triggerHardwareHaptic(pattern: String): Map<String, Any?> {
        val fired = hardwareMonitor?.triggerHaptic(pattern) ?: false
        return mapOf("triggered" to fired, "pattern" to pattern)
    }

    override fun diagnosticStatus(): Map<String, Any?> =
        diagnosticsEngine?.runDiagnosticHealthCheck()?.toCapabilityMap() ?: super.diagnosticStatus()

    override suspend fun performAutoRecovery(): Map<String, Any?> =
        diagnosticsEngine?.performAutoRecovery()?.toCapabilityMap() ?: super.performAutoRecovery()

    override fun deviceStateSnapshot(): Map<String, Any?> =
        deviceInteractionEngine?.inspectDeviceState()?.toCapabilityMap() ?: super.deviceStateSnapshot()

    override fun deviceClipboard(action: String, text: String, label: String): Map<String, Any?> {
        val engine = deviceInteractionEngine ?: return super.deviceClipboard(action, text, label)
        val out = when (action.trim().lowercase()) {
            "write" -> engine.writeClipboard(text, label)
            else -> engine.readClipboard()
        }
        return out.toCapabilityMap()
    }

    override fun devicePostNotification(title: String, message: String, priority: String): Map<String, Any?> {
        val engine = deviceInteractionEngine ?: return super.devicePostNotification(title, message, priority)
        return engine.postNotification(title, message, priority).toCapabilityMap()
    }

    override fun deviceAudioControl(
        action: String,
        stream: String,
        volumePct: Int?,
        speakText: String?
    ): Map<String, Any?> {
        val engine = deviceInteractionEngine ?: return super.deviceAudioControl(action, stream, volumePct, speakText)
        val out = when (action.trim().lowercase()) {
            "set_volume" -> engine.setStreamVolumePct(stream, volumePct ?: 50)
            "speak" -> engine.speakText(speakText.orEmpty())
            else -> engine.getAudioStatus()
        }
        return out.toCapabilityMap()
    }

    override fun deviceOpenTarget(target: String, value: String, title: String): Map<String, Any?> {
        val engine = deviceInteractionEngine ?: return super.deviceOpenTarget(target, value, title)
        return engine.openDeviceTarget(target, value, title).toCapabilityMap()
    }

    override fun submitUnattendedOrder(
        prompt: String,
        source: String,
        policyWire: String,
        preAuthorized: Boolean,
        notifyOnComplete: Boolean,
        speakOnComplete: Boolean,
        maxRounds: Int
    ): Map<String, Any?>? {
        val coord = orderCoordinator ?: return null
        val created = coord.submitOrder(
            prompt = prompt,
            source = source,
            policyWire = policyWire,
            preAuthorizedExternal = preAuthorized,
            notifyOnComplete = notifyOnComplete,
            speakOnComplete = speakOnComplete,
            maxRounds = maxRounds
        )
        onTriggerOrderDrain?.invoke()
        return created.toCapabilityMap()
    }

    override fun listUnattendedOrders(statusFilter: String?, limit: Int): Map<String, Any?> {
        val coord = orderCoordinator ?: return super.listUnattendedOrders(statusFilter, limit)
        val all = coord.listOrders(statusFilter = null, limit = 50)
        val filtered = coord.listOrders(statusFilter = statusFilter, limit = limit)
        return mapOf(
            "total" to filtered.size,
            "active_count" to all.count { it.status.isActiveOrPending },
            "awaiting_approval_count" to all.count { it.status == com.example.os.OrderStatus.AWAITING_APPROVAL },
            "orders" to filtered.map { it.toCapabilityMap() }
        )
    }

    override suspend fun controlUnattendedOrder(orderId: String, action: String): Map<String, Any?>? {
        val coord = orderCoordinator ?: return null
        return when (action.trim().lowercase()) {
            "run_pending" -> {
                val processed = if (onRunPendingOrdersNow != null) {
                    onRunPendingOrdersNow.invoke()
                } else {
                    onTriggerOrderDrain?.invoke()
                    0
                }
                mapOf(
                    "ok" to true,
                    "action" to "run_pending",
                    "processed_count" to processed,
                    "summary" to "Processed $processed queued unattended order(s)"
                )
            }
            "approve" -> {
                val rec = coord.approveOrder(orderId) ?: return mapOf(
                    "ok" to false,
                    "error_code" to "ORDER_NOT_FOUND",
                    "error_message" to "Order '$orderId' not found."
                )
                onTriggerOrderDrain?.invoke()
                rec.toCapabilityMap() + mapOf(
                    "ok" to true,
                    "action" to "approve",
                    "summary" to "Approved order ${rec.orderId} (${rec.status.wire})"
                )
            }
            "cancel" -> {
                val rec = coord.cancelOrder(orderId) ?: return mapOf(
                    "ok" to false,
                    "error_code" to "ORDER_NOT_FOUND",
                    "error_message" to "Order '$orderId' not found."
                )
                rec.toCapabilityMap() + mapOf(
                    "ok" to true,
                    "action" to "cancel",
                    "summary" to "Cancelled order ${rec.orderId}"
                )
            }
            "retry" -> {
                val rec = coord.retryOrder(orderId) ?: return mapOf(
                    "ok" to false,
                    "error_code" to "ORDER_NOT_FOUND",
                    "error_message" to "Order '$orderId' not found."
                )
                onTriggerOrderDrain?.invoke()
                rec.toCapabilityMap() + mapOf(
                    "ok" to true,
                    "action" to "retry",
                    "summary" to "Re-queued order ${rec.orderId} for retry"
                )
            }
            else -> mapOf(
                "ok" to false,
                "error_code" to "INVALID_ORDER_ACTION",
                "error_message" to "Unknown action '$action'."
            )
        }
    }

    private fun com.example.os.DeviceActionOutcome.toCapabilityMap(): Map<String, Any?> {
        val out = linkedMapOf<String, Any?>(
            "ok" to ok,
            "summary" to summary
        )
        out.putAll(data)
        if (errorCode != null) out["error_code"] = errorCode
        if (errorMessage != null) out["error_message"] = errorMessage
        return out
    }

    override fun externalDevicesSnapshot(): Map<String, Any?> {
        val bridge = externalStorageBridge ?: return super.externalDevicesSnapshot()
        val list = bridge.refreshDevices()
        return mapOf(
            "total" to list.size,
            "readable_count" to list.count { it.readable },
            "devices" to list.map { it.toCapabilityMap() }
        )
    }

    private fun mapExtErrorCode(t: Throwable, fallback: String): String = when (t) {
        is com.example.os.ExternalPermissionRevokedException -> "EXT_PERMISSION_REVOKED"
        is com.example.os.UsbDisconnectedException -> "USB_DISCONNECTED"
        else -> fallback
    }

    override fun externalListFiles(deviceId: String, path: String): Map<String, Any?> {
        val bridge = externalStorageBridge ?: return super.externalListFiles(deviceId, path)
        return bridge.listFiles(deviceId, path).fold(
            onSuccess = { entries ->
                val norm = com.example.os.ExternalStorageBridge.normalizeExtPath(path)
                mapOf(
                    "ok" to true,
                    "device_id" to deviceId,
                    "path" to norm,
                    "count" to entries.size,
                    "entries" to entries.map { it.toMap() }
                )
            },
            onFailure = { e ->
                mapOf(
                    "ok" to false,
                    "error_code" to mapExtErrorCode(e, "EXT_LS_FAILED"),
                    "error_message" to (e.message ?: "Failed to list $deviceId:$path")
                )
            }
        )
    }

    override fun externalReadFile(deviceId: String, path: String, maxBytes: Int): Map<String, Any?> {
        val bridge = externalStorageBridge ?: return super.externalReadFile(deviceId, path, maxBytes)
        return bridge.readFile(deviceId, path, maxBytes).fold(
            onSuccess = { res ->
                mapOf(
                    "ok" to true,
                    "device_id" to res.deviceId,
                    "path" to res.path,
                    "size_bytes" to res.sizeBytes,
                    "sha256" to res.sha256,
                    "is_binary" to res.isBinary,
                    "content" to if (res.isBinary) res.hexPreview else res.textContent,
                    "hex_preview" to res.hexPreview
                )
            },
            onFailure = { e ->
                mapOf(
                    "ok" to false,
                    "error_code" to mapExtErrorCode(e, "EXT_READ_FAILED"),
                    "error_message" to (e.message ?: "Failed to read $deviceId:$path")
                )
            }
        )
    }

    override fun externalMountAction(action: String, target: String): Map<String, Any?> {
        val bridge = externalStorageBridge ?: return super.externalMountAction(action, target)
        val act = action.trim().lowercase()
        return when (act) {
            "unmount" -> {
                val removed = bridge.unmountSafDevice(target)
                val list = bridge.refreshDevices()
                if (removed) {
                    mapOf("ok" to true, "message" to "Unmounted '$target'", "total" to list.size)
                } else {
                    mapOf("ok" to false, "error_code" to "NOT_UNMOUNTABLE", "error_message" to "No persisted SAF mount found for '$target'.")
                }
            }
            "grant" -> {
                bridge.requestDeviceAccess(target).fold(
                    onSuccess = { msg ->
                        val list = bridge.refreshDevices()
                        mapOf("ok" to true, "message" to msg, "total" to list.size)
                    },
                    onFailure = { e ->
                        mapOf("ok" to false, "error_code" to mapExtErrorCode(e, "GRANT_FAILED"), "error_message" to (e.message ?: "Mount request failed"))
                    }
                )
            }
            else -> {
                val list = bridge.refreshDevices()
                mapOf("ok" to true, "message" to "Scanned ${list.size} external/local storage device(s)", "total" to list.size)
            }
        }
    }

    override suspend fun externalImportToWorkspace(deviceId: String, sourcePath: String, destPath: String?): Map<String, Any?> {
        val bridge = externalStorageBridge ?: return super.externalImportToWorkspace(deviceId, sourcePath, destPath)
        return bridge.importFileToWorkspace(deviceId, sourcePath, destPath, this).fold(
            onSuccess = { m -> mapOf("ok" to true) + m },
            onFailure = { e ->
                mapOf(
                    "ok" to false,
                    "error_code" to mapExtErrorCode(e, "EXT_IMPORT_FAILED"),
                    "error_message" to (e.message ?: "Import failed")
                )
            }
        )
    }

    override fun externalWriteFile(
        deviceId: String,
        path: String,
        content: String,
        append: Boolean,
        createDirs: Boolean
    ): Map<String, Any?> {
        val bridge = externalStorageBridge ?: return super.externalWriteFile(deviceId, path, content, append, createDirs)
        return bridge.writeFile(deviceId, path, content.toByteArray(Charsets.UTF_8), append = append, createDirs = createDirs).fold(
            onSuccess = { out ->
                mapOf(
                    "ok" to true,
                    "device_id" to out.deviceId,
                    "path" to out.path,
                    "bytes_written" to out.bytesWritten,
                    "sha256" to out.sha256,
                    "appended" to out.appended,
                    "created" to out.created
                )
            },
            onFailure = { e ->
                mapOf(
                    "ok" to false,
                    "error_code" to mapExtErrorCode(e, "EXT_WRITE_FAILED"),
                    "error_message" to (e.message ?: "Write failed for $deviceId:$path")
                )
            }
        )
    }

    override fun externalMakeDirectory(deviceId: String, path: String): Map<String, Any?> {
        val bridge = externalStorageBridge ?: return super.externalMakeDirectory(deviceId, path)
        return bridge.makeDirectory(deviceId, path).fold(
            onSuccess = { entry ->
                mapOf(
                    "ok" to true,
                    "device_id" to deviceId,
                    "path" to entry.path,
                    "name" to entry.name
                )
            },
            onFailure = { e ->
                mapOf(
                    "ok" to false,
                    "error_code" to mapExtErrorCode(e, "EXT_MKDIR_FAILED"),
                    "error_message" to (e.message ?: "Mkdir failed for $deviceId:$path")
                )
            }
        )
    }

    override fun externalDeleteEntry(deviceId: String, path: String): Map<String, Any?> {
        val bridge = externalStorageBridge ?: return super.externalDeleteEntry(deviceId, path)
        return bridge.deleteEntry(deviceId, path).fold(
            onSuccess = { deleted ->
                mapOf(
                    "ok" to true,
                    "device_id" to deviceId,
                    "path" to path,
                    "deleted" to deleted
                )
            },
            onFailure = { e ->
                mapOf(
                    "ok" to false,
                    "error_code" to mapExtErrorCode(e, "EXT_DELETE_FAILED"),
                    "error_message" to (e.message ?: "Delete failed for $deviceId:$path")
                )
            }
        )
    }

    override suspend fun externalExportFromWorkspace(
        workspacePath: String,
        deviceId: String,
        destPath: String?
    ): Map<String, Any?> {
        val bridge = externalStorageBridge ?: return super.externalExportFromWorkspace(workspacePath, deviceId, destPath)
        return bridge.exportWorkspaceFileToExternal(workspacePath, deviceId, destPath, this).fold(
            onSuccess = { m -> mapOf("ok" to true) + m },
            onFailure = { e ->
                mapOf(
                    "ok" to false,
                    "error_code" to mapExtErrorCode(e, "EXT_EXPORT_FAILED"),
                    "error_message" to (e.message ?: "Export failed")
                )
            }
        )
    }

    override fun pluginSearch(query: String, category: String): Map<String, Any?> =
        pluginManager?.search(query, category, this) ?: super.pluginSearch(query, category)

    override fun pluginList(): Map<String, Any?> {
        val mgr = pluginManager ?: return super.pluginList()
        val list = mgr.listInstalled()
        return mapOf(
            "ok" to true,
            "count" to list.size,
            "active_aliases" to mgr.collectedAliases(),
            "active_macros" to mgr.collectedMacros(),
            "plugins" to list.map { it.toMap() }
        )
    }

    override suspend fun pluginInstall(
        pluginId: String?,
        manifestJson: String?,
        workspacePath: String?,
        url: String?,
        enable: Boolean
    ): Map<String, Any?> {
        val mgr = pluginManager ?: return super.pluginInstall(pluginId, manifestJson, workspacePath, url, enable)
        return mgr.install(pluginId, manifestJson, workspacePath, url, enable, this)
    }

    override suspend fun pluginManage(
        pluginId: String,
        action: String,
        confirm: Boolean,
        channel: CapabilityChannel
    ): Map<String, Any?> {
        val mgr = pluginManager ?: return super.pluginManage(pluginId, action, confirm, channel)
        return mgr.manage(pluginId, action, confirm, this, channel)
    }

    override fun remoteStatus(includeToken: Boolean): Map<String, Any?> =
        remoteAccessManager?.statusSnapshot(includeSecretToken = includeToken) ?: super.remoteStatus(includeToken)

    override fun remoteServerControl(action: String, port: Int, host: String): Map<String, Any?> {
        val mgr = remoteAccessManager ?: return super.remoteServerControl(action, port, host)
        return when (action.trim().lowercase()) {
            "start" -> mgr.startServer(port, host)
            "stop" -> mgr.stopServer()
            "rotate_token" -> mgr.rotateToken()
            else -> mgr.statusSnapshot(includeSecretToken = false)
        }
    }

    override fun remoteSessionControl(action: String, args: Map<String, Any?>): Map<String, Any?> {
        val mgr = remoteAccessManager ?: return super.remoteSessionControl(action, args)
        return when (action.trim().lowercase()) {
            "request_takeover" -> mgr.requestTakeover(
                controllerName = (args["controller_name"] as? String) ?: "Remote Operator",
                reason = (args["reason"] as? String) ?: "Requested remote device control",
                leaseMinutes = (args["lease_minutes"] as? Number)?.toInt() ?: 15,
                allowUiControl = (args["allow_ui_control"] as? Boolean) ?: true,
                allowDeviceControl = (args["allow_device_control"] as? Boolean) ?: true,
                autoApproveLocal = (args["auto_approve"] as? Boolean) ?: false,
                source = "capability_background",
                callerIsLocalUser = false
            )
            "approve" -> mgr.approveSession(
                sessionId = args["session_id"] as? String,
                leaseMinutes = (args["lease_minutes"] as? Number)?.toInt(),
                callerIsLocalUser = false
            )
            "deny" -> mgr.denySession(
                sessionId = args["session_id"] as? String,
                callerIsLocalUser = false
            )
            "revoke" -> mgr.revokeOrEmergencyStop(emergency = false)
            "emergency_stop" -> mgr.revokeOrEmergencyStop(emergency = true)
            else -> mapOf("ok" to false, "error_code" to "INVALID_REMOTE_ACTION", "error_message" to "Unknown action '$action'")
        }
    }

    override suspend fun remoteExecute(
        capabilityId: String?,
        capabilityArgs: Map<String, Any?>,
        prompt: String?
    ): Map<String, Any?> {
        val mgr = remoteAccessManager ?: return super.remoteExecute(capabilityId, capabilityArgs, prompt)
        return mgr.executeRemoteCommand(
            capabilityId = capabilityId,
            capabilityArgs = capabilityArgs,
            prompt = prompt,
            requireTokenCheck = false
        )
    }
}
