package com.example.domain

import com.example.capabilities.CapabilityChannel
import com.example.capabilities.CapabilityCliAdapter
import com.example.capabilities.CapabilityInvocationContext
import com.example.capabilities.CapabilityRegistry
import com.example.capabilities.CapabilityRuntimeBridge
import com.example.capabilities.ControlledRuntimePolicy
import com.example.capabilities.DirectorPlanSnapshot
import com.example.capabilities.MkdirOutcome
import com.example.capabilities.MoveRenameOutcome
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
import com.example.capabilities.jsonObjectToMap
import com.example.data.model.LumenNode
import com.example.data.model.LumenNodeType
import com.example.data.model.LumenSpace
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.max

enum class TerminalLineTone {
    PROMPT,
    NORMAL,
    INFO,
    SUCCESS,
    WARN,
    ERROR,
    DIFF_ADD,
    DIFF_DEL,
    DIFF_HUNK,
    REPL
}

data class TerminalOutputLine(
    val id: String,
    val text: String,
    val tone: TerminalLineTone = TerminalLineTone.NORMAL
)

data class TerminalGitCommit(
    val sha: String,
    val parentSha: String? = null,
    val secondParentSha: String? = null,
    val branch: String,
    val author: String,
    val timestampMs: Long,
    val message: String,
    val files: Map<String, String>
)

data class TerminalGitStash(
    val message: String,
    val branch: String,
    val files: Map<String, String>,
    val timestampMs: Long
)

data class TerminalGitState(
    val initialized: Boolean = true,
    val headBranch: String = "main",
    val branches: Map<String, String?> = mapOf("main" to null),
    val commits: Map<String, TerminalGitCommit> = emptyMap(),
    val staged: Map<String, String?> = emptyMap(),
    val stashes: List<TerminalGitStash> = emptyList(),
    val tags: Map<String, String> = emptyMap(),
    val remotes: Map<String, String> = emptyMap()
) {
    val headSha: String? get() = branches[headBranch]
    val headFiles: Map<String, String>
        get() = headSha?.let { commits[it]?.files }.orEmpty()
}

data class TerminalSessionState(
    val sessionId: String = "term_1",
    val title: String = "Shell 1",
    val cwdFolderId: String = "root",
    val previousFolderId: String = "root",
    val lines: List<TerminalOutputLine> = defaultWelcomeLines(),
    val commandHistory: List<String> = emptyList(),
    val env: Map<String, String> = mapOf(
        "OS" to "Luna.OsX 4.0",
        "SHELL" to "/bin/lsh",
        "TERM" to "xterm-256color",
        "EDITOR" to "luna-code",
        "HOME" to "/"
    ),
    val aliases: Map<String, String> = mapOf(
        "ll" to "ls -l",
        "la" to "ls -la",
        "cls" to "clear"
    ),
    val macros: Map<String, String> = emptyMap(),
    val bookmarks: Map<String, String> = emptyMap(),
    val lastExitCode: Int = 0,
    val replActive: Boolean = false,
    val replScope: ReplScope = ReplScope(),
    val gitState: TerminalGitState = TerminalGitState()
) {
    companion object {
        fun defaultWelcomeLines(): List<TerminalOutputLine> = listOf(
            TerminalOutputLine("w1", "Luna.OsX Terminal (lsh 4.0) · USB-C/Local External + VFS + Git + REPL", TerminalLineTone.INFO),
            TerminalOutputLine("w2", "Try: ext devices | ls /mnt/local_primary | jq | diff | xxd | sandbox | help", TerminalLineTone.NORMAL)
        )
    }
}

interface TerminalWorkspaceActions {
    suspend fun createFile(
        type: LumenNodeType,
        parentId: String,
        name: String,
        content: Map<String, Any?>
    ): LumenNode?

    suspend fun createFolder(parentId: String, name: String): LumenNode?
    suspend fun updateFileText(node: LumenNode, newText: String, langOverride: String? = null)
    suspend fun renameOrMoveNode(node: LumenNode, targetParentId: String, newName: String)
    suspend fun trashNode(node: LumenNode)
    fun openNode(node: LumenNode)
    fun openHtmlPreview(node: LumenNode)
    fun runCorePrompt(prompt: String)
}

data class TerminalWorkspaceSnapshot(
    val userDisplayName: String,
    val userEmail: String,
    val activeSpaceLabel: String,
    val activeCodeNode: LumenNode?,
    val nodes: List<LumenNode>,
    val contentProvider: (LumenNode) -> Map<String, Any?>,
    val isDarkTheme: Boolean = true
)

object WorkspaceTerminalEngine {

    private var lineSeq = 0L
    private fun nextId(): String = "tl_${++lineSeq}_${System.nanoTime()}"
    private val standaloneSnapshotStore = WorkspaceSnapshotStore()
    private val standaloneProcessManager = SandboxedProcessManager(snapshotStore = standaloneSnapshotStore)

    private val BUILTIN_COMMANDS = (listOf(
        "app", "cap", "code", "sandbox", "ps", "kill", "snapshot",
        "bg", "jobs", "sys", "top",
        "services", "ipc", "hw", "sensors", "diag", "recover",
        "device", "order",
        "ui", "media", "img", "plugin", "plugins", "remote",
        "help", "clear", "pwd", "cd", "ls", "tree", "cat", "head", "tail", "wc",
        "sort", "uniq", "touch", "mkdir", "echo", "cp", "mv", "rm", "open", "stat",
        "grep", "rg", "find", "git", "repl", "node", "js", "eval", "run",
        "whoami", "uname", "date", "env", "export", "history", "neofetch", "core", "ai",
        "gh", "fetch", "curl", "scrape", "websearch", "browse", "browser",
        "test", "["
    ) + TerminalAdvancedCommands.ADVANCED_COMMANDS).distinct()

    private val GIT_SUBCOMMANDS = listOf(
        "init", "status", "add", "commit", "log", "diff", "show",
        "branch", "checkout", "switch", "merge", "stash", "reset", "tag",
        "remote", "clone", "fetch", "pull", "push"
    )

    fun cwdDisplayPath(cwdFolderId: String, nodes: List<LumenNode>): String {
        if (cwdFolderId == "root") return "~"
        val byId = nodes.filter { !it.trashed }.associateBy { it.id }
        val parts = mutableListOf<String>()
        var cur: LumenNode? = byId[cwdFolderId]
        var guard = 0
        while (cur != null && guard++ < 32) {
            parts.add(0, cur.name)
            cur = if (cur.parent == "root") null else byId[cur.parent]
        }
        return if (parts.isEmpty()) "~" else "~/${parts.joinToString("/")}"
    }

    fun promptPrefix(state: TerminalSessionState, snapshot: TerminalWorkspaceSnapshot): String {
        if (state.replActive) return "repl>"
        val user = snapshot.userEmail.substringBefore('@').ifBlank { "luna" }
        val path = cwdDisplayPath(state.cwdFolderId, snapshot.nodes)
        val gitPart = if (state.gitState.initialized) {
            val dirty = computeDirtyCount(state.gitState, buildVfsOverlay(snapshot)) > 0
            " (${state.gitState.headBranch}${if (dirty) "*" else ""})"
        } else ""
        return "$user@luna-osx:$path$gitPart$"
    }

    fun complete(
        rawInput: String,
        state: TerminalSessionState,
        snapshot: TerminalWorkspaceSnapshot
    ): Pair<String, List<String>> {
        if (state.replActive) {
            val suggestions = listOf(".help", ".vars", ".clear", ".exit", "Math.", "JSON.", "console.log(")
                .filter { it.startsWith(rawInput.trim()) }
            return if (suggestions.size == 1) suggestions.first() to emptyList() else rawInput to suggestions
        }

        val hasTrailingSpace = rawInput.endsWith(" ")
        val tokens = tokenizeSimple(rawInput)
        if (tokens.isEmpty()) return rawInput to BUILTIN_COMMANDS.take(10)

        val currentArg = if (hasTrailingSpace) "" else tokens.last()
        val prefix = if (hasTrailingSpace) rawInput else rawInput.dropLast(currentArg.length)

        val candidates: List<String> = when {
            tokens.size == 1 && !hasTrailingSpace -> {
                BUILTIN_COMMANDS.filter { it.startsWith(currentArg, ignoreCase = true) }
            }
            tokens.first() == "app" && (tokens.size == 1 || (tokens.size == 2 && !hasTrailingSpace)) -> {
                listOf("cap", "mcp").filter { it.startsWith(currentArg, ignoreCase = true) }
            }
            (tokens.first() == "cap" && (tokens.size == 1 || (tokens.size == 2 && !hasTrailingSpace))) ||
                (tokens.first() == "app" && tokens.getOrNull(1) == "cap" &&
                    (tokens.size == 2 || (tokens.size == 3 && !hasTrailingSpace))) -> {
                (listOf("--list", "describe") + CapabilityRegistry.ids())
                    .filter { it.startsWith(currentArg, ignoreCase = true) }
            }
            tokens.first() == "app" && tokens.getOrNull(1) == "mcp" &&
                (tokens.size == 2 || (tokens.size == 3 && !hasTrailingSpace)) -> {
                listOf("tools/list", "tools/call")
                    .filter { it.startsWith(currentArg, ignoreCase = true) }
            }
            tokens.getOrNull(tokens.size - (if (hasTrailingSpace) 1 else 2)) == "describe" -> {
                CapabilityRegistry.ids().filter { it.startsWith(currentArg, ignoreCase = true) }
            }
            tokens.first() == "git" && (tokens.size == 1 || (tokens.size == 2 && !hasTrailingSpace)) -> {
                GIT_SUBCOMMANDS.filter { it.startsWith(currentArg, ignoreCase = true) }
            }
            tokens.first() == "gh" && (tokens.size == 1 || (tokens.size == 2 && !hasTrailingSpace)) -> {
                listOf("auth", "repo", "issue", "pr", "status").filter { it.startsWith(currentArg, ignoreCase = true) }
            }
            (tokens.first() == "browse" || tokens.first() == "browser") && (tokens.size == 1 || (tokens.size == 2 && !hasTrailingSpace)) -> {
                listOf("open", "status", "close", "back", "forward", "reload", "dom", "click", "fill").filter { it.startsWith(currentArg, ignoreCase = true) }
            }
            tokens.first() == "snapshot" && (tokens.size == 1 || (tokens.size == 2 && !hasTrailingSpace)) -> {
                listOf("create", "list", "diff", "restore").filter { it.startsWith(currentArg, ignoreCase = true) }
            }
            tokens.first() == "bg" && (tokens.size == 1 || (tokens.size == 2 && !hasTrailingSpace)) -> {
                listOf("status", "list", "start", "stop", "daemon", "sweep", "schedule", "cancel")
                    .filter { it.startsWith(currentArg, ignoreCase = true) }
            }
            tokens.first() == "services" && (tokens.size == 1 || (tokens.size == 2 && !hasTrailingSpace)) -> {
                listOf("list", "start", "stop", "restart", "probe")
                    .filter { it.startsWith(currentArg, ignoreCase = true) }
            }
            tokens.first() == "ipc" && (tokens.size == 1 || (tokens.size == 2 && !hasTrailingSpace)) -> {
                listOf("status", "send", "poll", "ack")
                    .filter { it.startsWith(currentArg, ignoreCase = true) }
            }
            tokens.first() == "device" && (tokens.size == 1 || (tokens.size == 2 && !hasTrailingSpace)) -> {
                listOf("state", "clip", "notify", "vol", "speak", "audio", "open")
                    .filter { it.startsWith(currentArg, ignoreCase = true) }
            }
            tokens.first() == "diag" && (tokens.size == 1 || (tokens.size == 2 && !hasTrailingSpace)) -> {
                listOf("status", "check", "isolate", "repair")
                    .filter { it.startsWith(currentArg, ignoreCase = true) }
            }
            tokens.first() == "code" && (tokens.size == 1 || (tokens.size == 2 && !hasTrailingSpace)) -> {
                listOf("analyze", "test", "format", "repair")
                    .filter { it.startsWith(currentArg, ignoreCase = true) }
            }
            tokens.first() == "order" && (tokens.size == 1 || (tokens.size == 2 && !hasTrailingSpace)) -> {
                listOf("submit", "list", "approve", "cancel", "retry", "run")
                    .filter { it.startsWith(currentArg, ignoreCase = true) }
            }
            tokens.first() == "ui" && (tokens.size == 1 || (tokens.size == 2 && !hasTrailingSpace)) -> {
                listOf("inspect", "space", "ring", "palette", "tray", "settings", "inspector", "theme", "focus", "lite", "desktop", "toast")
                    .filter { it.startsWith(currentArg, ignoreCase = true) }
            }
            (tokens.first() == "media" || tokens.first() == "img") && (tokens.size == 1 || (tokens.size == 2 && !hasTrailingSpace)) -> {
                listOf("create", "open").filter { it.startsWith(currentArg, ignoreCase = true) }
            }
            (tokens.first() == "plugin" || tokens.first() == "plugins") && (tokens.size == 1 || (tokens.size == 2 && !hasTrailingSpace)) -> {
                listOf("search", "list", "install", "enable", "disable", "run", "uninstall")
                    .filter { it.startsWith(currentArg, ignoreCase = true) }
            }
            tokens.first() == "remote" && (tokens.size == 1 || (tokens.size == 2 && !hasTrailingSpace)) -> {
                listOf("status", "start", "stop", "rotate", "takeover", "approve", "deny", "revoke", "kill", "exec")
                    .filter { it.startsWith(currentArg, ignoreCase = true) }
            }
            tokens.first() == "ext" && (tokens.size == 1 || (tokens.size == 2 && !hasTrailingSpace)) -> {
                TerminalAdvancedCommands.EXT_SUBCOMMANDS.filter { it.startsWith(currentArg, ignoreCase = true) }
            }
            tokens.first() == "macro" && (tokens.size == 1 || (tokens.size == 2 && !hasTrailingSpace)) -> {
                listOf("list", "save", "run", "rm").filter { it.startsWith(currentArg, ignoreCase = true) }
            }
            tokens.first() == "jump" -> {
                state.bookmarks.keys.filter { it.startsWith(currentArg, ignoreCase = true) }
            }
            tokens.first() == "sandbox" && (tokens.size == 1 || (tokens.size == 2 && !hasTrailingSpace)) -> {
                ControlledRuntimePolicy.ALLOWED_COMMANDS.sorted().filter { it.startsWith(currentArg, ignoreCase = true) }
            }
            else -> {
                val capToken = tokens.firstOrNull { CapabilityRegistry.get(it) != null }
                if (capToken != null && (currentArg.isEmpty() || currentArg.startsWith("-"))) {
                    val def = CapabilityRegistry.get(capToken)
                    val flags = def?.params?.map { "--${it.name}=" }.orEmpty() + "--json"
                    flags.filter { it.startsWith(currentArg, ignoreCase = true) }
                } else if (currentArg.startsWith("/mnt") || currentArg.startsWith("ext://")) {
                    listOf("/mnt/local_primary/", "/mnt/usb_1/", "/mnt/mtp_1/")
                        .filter { it.startsWith(currentArg, ignoreCase = true) }
                } else {
                    val activeNodes = snapshot.nodes.filter { !it.trashed && it.parent == state.cwdFolderId }
                    val names = activeNodes.map { if (it.isFolder) "${it.name}/" else it.name } +
                        if (tokens.size == 1) state.aliases.keys else emptyList()
                    names.filter { it.startsWith(currentArg, ignoreCase = true) }
                }
            }
        }

        return when {
            candidates.isEmpty() -> rawInput to emptyList()
            candidates.size == 1 -> "$prefix${candidates.first()}" to emptyList()
            else -> {
                val common = commonPrefix(candidates)
                val next = if (common.length > currentArg.length) "$prefix$common" else rawInput
                next to candidates.take(8)
            }
        }
    }

    suspend fun execute(
        rawInput: String,
        state: TerminalSessionState,
        snapshot: TerminalWorkspaceSnapshot,
        actions: TerminalWorkspaceActions? = null,
        capabilityBridge: CapabilityRuntimeBridge? = null
    ): TerminalSessionState {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) return state

        val promptLine = TerminalOutputLine(
            nextId(),
            "${promptPrefix(state, snapshot)} $trimmed",
            TerminalLineTone.PROMPT
        )

        var nextState = state.copy(
            lines = (state.lines + promptLine).takeLast(400),
            commandHistory = (state.commandHistory.filterNot { it == trimmed } + trimmed).takeLast(100)
        )

        // REPL Mode handling
        if (nextState.replActive) {
            return executeReplLine(trimmed, nextState)
        }

        // Split top-level chained commands while keeping for..done and if..fi compound blocks intact
        val chains = splitTopLevelChains(trimmed)
        val overlay = buildVfsOverlay(snapshot)

        for (chainCmd in chains) {
            if (chainCmd == "clear") {
                nextState = nextState.copy(lines = emptyList(), lastExitCode = 0)
                continue
            }
            val result = executeCompoundOrPipeline(chainCmd, nextState, snapshot, overlay, actions, capabilityBridge, depth = 0)
            nextState = result.state.copy(lastExitCode = if (result.failed) 1 else 0)
            if (result.failed) break
        }

        return nextState
    }

    private suspend fun executeCompoundOrPipeline(
        commandLine: String,
        initialState: TerminalSessionState,
        snapshot: TerminalWorkspaceSnapshot,
        overlay: VfsOverlay,
        actions: TerminalWorkspaceActions?,
        capabilityBridge: CapabilityRuntimeBridge?,
        depth: Int
    ): PipelineOutcome {
        if (depth > 4) {
            val errLine = TerminalOutputLine(nextId(), "lsh: maximum compound nesting depth exceeded", TerminalLineTone.ERROR)
            return PipelineOutcome(initialState.copy(lines = (initialState.lines + errLine).takeLast(400)), failed = true)
        }
        val clean = commandLine.trim()
        // Handle `for VAR in ...; do ...; done`
        val forMatch = Regex("""^for\s+([A-Za-z_][A-Za-z0-9_]*)\s+in\s+(.+?)\s*;\s*do\s+(.+?)\s*;\s*done$""", RegexOption.DOT_MATCHES_ALL)
            .find(clean)
        if (forMatch != null) {
            val varName = forMatch.groupValues[1]
            val itemsRaw = expandCommandSubstitutions(forMatch.groupValues[2], initialState, snapshot, overlay, actions, capabilityBridge, depth + 1)
            val items = tokenizeCommand(itemsRaw).map { expandEnv(it, initialState.env + ("?" to initialState.lastExitCode.toString())) }
            val bodyRaw = forMatch.groupValues[3]
            var cur = initialState
            var failed = false
            for (item in items) {
                val loopState = cur.copy(env = cur.env + (varName to item))
                for (stmt in splitTopLevelChains(bodyRaw)) {
                    val res = executeCompoundOrPipeline(stmt, loopState, snapshot, overlay, actions, capabilityBridge, depth + 1)
                    cur = res.state
                    if (res.failed) {
                        failed = true
                        break
                    }
                }
                if (failed) break
            }
            return PipelineOutcome(cur, failed)
        }

        // Handle `if COND; then THEN_BODY [; else ELSE_BODY]; fi`
        val ifMatch = Regex("""^if\s+(.+?)\s*;\s*then\s+(.+?)(?:\s*;\s*else\s+(.+?))?\s*;\s*fi$""", RegexOption.DOT_MATCHES_ALL)
            .find(clean)
        if (ifMatch != null) {
            val condRaw = ifMatch.groupValues[1]
            val thenBody = ifMatch.groupValues[2]
            val elseBody = ifMatch.groupValues[3]
            val silentState = initialState.copy(lines = emptyList())
            val condRes = executeCompoundOrPipeline(condRaw, silentState, snapshot, overlay, actions, capabilityBridge, depth + 1)
            val branch = if (!condRes.failed) thenBody else elseBody
            var cur = initialState.copy(env = condRes.state.env, bookmarks = condRes.state.bookmarks)
            var failed = false
            if (branch.isNotBlank()) {
                for (stmt in splitTopLevelChains(branch)) {
                    val res = executeCompoundOrPipeline(stmt, cur, snapshot, overlay, actions, capabilityBridge, depth + 1)
                    cur = res.state
                    if (res.failed) {
                        failed = true
                        break
                    }
                }
            }
            return PipelineOutcome(cur, failed)
        }

        // Expand $(...) substitutions and leading alias (user + enabled plugin aliases) before pipeline execution
        val substExpanded = expandCommandSubstitutions(clean, initialState, snapshot, overlay, actions, capabilityBridge, depth + 1)
        val pluginAliases = (capabilityBridge?.pluginList()?.get("active_aliases") as? Map<*, *>)
            ?.entries
            ?.mapNotNull { (k, v) ->
                val ks = k?.toString()?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val vs = v?.toString()?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                ks to vs
            }
            ?.toMap()
            .orEmpty()
        val effectiveAliases = pluginAliases + initialState.aliases
        val aliased = expandLeadingAlias(substExpanded, effectiveAliases)
        return executeSinglePipeline(aliased, initialState, snapshot, overlay, actions, capabilityBridge)
    }

    private suspend fun expandCommandSubstitutions(
        raw: String,
        state: TerminalSessionState,
        snapshot: TerminalWorkspaceSnapshot,
        overlay: VfsOverlay,
        actions: TerminalWorkspaceActions?,
        capabilityBridge: CapabilityRuntimeBridge?,
        depth: Int
    ): String {
        if (!raw.contains("$(") || depth > 3) return raw
        val sb = StringBuilder()
        var i = 0
        var inSingle = false
        while (i < raw.length) {
            val c = raw[i]
            if (c == '\'') {
                inSingle = !inSingle
                sb.append(c)
                i++
            } else if (!inSingle && c == '$' && i + 1 < raw.length && raw[i + 1] == '(') {
                var depthParen = 1
                var j = i + 2
                while (j < raw.length && depthParen > 0) {
                    if (raw[j] == '(') depthParen++
                    else if (raw[j] == ')') depthParen--
                    j++
                }
                if (depthParen == 0) {
                    val inner = raw.substring(i + 2, j - 1).trim()
                    val tempState = state.copy(lines = emptyList())
                    val innerRes = executeCompoundOrPipeline(inner, tempState, snapshot, overlay, actions, capabilityBridge, depth + 1)
                    val captured = innerRes.state.lines
                        .filter { it.tone != TerminalLineTone.PROMPT }
                        .joinToString(" ") { it.text.trim() }
                        .trim()
                    sb.append(captured)
                    i = j
                } else {
                    sb.append(c)
                    i++
                }
            } else {
                sb.append(c)
                i++
            }
        }
        return sb.toString()
    }

    private fun expandLeadingAlias(raw: String, aliases: Map<String, String>): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return trimmed
        val firstSpace = trimmed.indexOfFirst { it.isWhitespace() }
        val head = if (firstSpace < 0) trimmed else trimmed.substring(0, firstSpace)
        val rest = if (firstSpace < 0) "" else trimmed.substring(firstSpace)
        val expanded = aliases[head] ?: return raw
        return expanded + rest
    }

    private fun executeReplLine(input: String, state: TerminalSessionState): TerminalSessionState {
        val out = mutableListOf<TerminalOutputLine>()
        when (input) {
            ".exit", "exit", "quit" -> {
                out.add(TerminalOutputLine(nextId(), "Exited REPL.", TerminalLineTone.INFO))
                return state.copy(replActive = false, lines = (state.lines + out).takeLast(400))
            }
            ".clear", "clear" -> {
                return state.copy(lines = emptyList())
            }
            ".reset" -> {
                state.replScope.clear()
                return state.copy(lines = listOf(TerminalOutputLine(nextId(), "REPL scope reset.", TerminalLineTone.INFO)))
            }
            ".vars" -> {
                if (state.replScope.vars.isEmpty()) {
                    out.add(TerminalOutputLine(nextId(), "(no variables defined)", TerminalLineTone.NORMAL))
                } else {
                    state.replScope.vars.forEach { (k, v) ->
                        out.add(TerminalOutputLine(nextId(), "  $k = ${MiniReplEvaluator.formatValue(v)}", TerminalLineTone.REPL))
                    }
                }
                return state.copy(lines = (state.lines + out).takeLast(400))
            }
            ".help", "help" -> {
                out.add(TerminalOutputLine(nextId(), "REPL commands: .vars  .clear  .reset  .exit", TerminalLineTone.INFO))
                out.add(TerminalOutputLine(nextId(), "Supports: let/const/var, Math.*, JSON.*, arrays, strings, console.log()", TerminalLineTone.NORMAL))
                return state.copy(lines = (state.lines + out).takeLast(400))
            }
        }

        val res = MiniReplEvaluator.eval(input, state.replScope)
        res.outputLines.forEach { line ->
            out.add(TerminalOutputLine(nextId(), line, if (res.isError) TerminalLineTone.ERROR else TerminalLineTone.NORMAL))
        }
        if (!res.isError && res.lastValue != null) {
            out.add(TerminalOutputLine(nextId(), "=> ${res.lastValue}", TerminalLineTone.REPL))
        }
        return state.copy(lines = (state.lines + out).takeLast(400))
    }

    private data class PipelineOutcome(
        val state: TerminalSessionState,
        val failed: Boolean = false
    )

    private suspend fun executeSinglePipeline(
        commandLine: String,
        initialState: TerminalSessionState,
        snapshot: TerminalWorkspaceSnapshot,
        overlay: VfsOverlay,
        actions: TerminalWorkspaceActions?,
        capabilityBridge: CapabilityRuntimeBridge? = null
    ): PipelineOutcome {
        // Parse redirection at end: > file or >> file
        val (pipePart, redirectMode, redirectTarget) = extractRedirection(commandLine)
        val stages = splitPipes(pipePart)
        var currentState = initialState
        var stdinLines: List<String>? = null
        var lastOutput = mutableListOf<TerminalOutputLine>()
        var hadError = false

        for ((idx, stageRaw) in stages.withIndex()) {
            val rawTokens = tokenizeCommand(stageRaw)
            if (rawTokens.isEmpty()) continue
            val expandVars = currentState.env + ("?" to currentState.lastExitCode.toString())
            val tokens = if (rawTokens.size > 1) {
                listOf(rawTokens.first()) + rawTokens.drop(1).map { tok ->
                    if (tok.contains('$')) expandEnv(tok, expandVars) else tok
                }
            } else rawTokens
            val isLastStage = idx == stages.lastIndex

            val stageOut = mutableListOf<TerminalOutputLine>()
            val stageRes = runStage(
                tokens = tokens,
                stdin = stdinLines,
                state = currentState,
                snapshot = snapshot,
                overlay = overlay,
                actions = actions,
                capabilityBridge = capabilityBridge,
                out = stageOut
            )
            currentState = stageRes.first
            hadError = stageRes.second

            if (!isLastStage) {
                stdinLines = stageOut.map { it.text }
            } else {
                lastOutput = stageOut
            }
            if (hadError) {
                lastOutput = stageOut
                break
            }
        }

        // Handle > or >> redirection when successful via unified ext.write or fs.write_file capability
        if (!hadError && redirectTarget != null) {
            val textPayload = lastOutput.joinToString("\n") { it.text }
            val bridge = capabilityBridge ?: buildStandaloneBridge(currentState, snapshot, overlay, actions)
            val extTarget = TerminalAdvancedCommands.parseExternalSpec(redirectTarget)
            if (extTarget != null) {
                val writeRes = CapabilityRegistry.invoke(
                    capabilityId = "ext.write",
                    rawArgs = mapOf(
                        "device_id" to extTarget.first,
                        "path" to extTarget.second,
                        "content" to textPayload,
                        "append" to (redirectMode == ">>"),
                        "create_dirs" to true
                    ),
                    context = CapabilityInvocationContext(CapabilityChannel.CLI, bridge)
                )
                if (!writeRes.ok) {
                    currentState = currentState.copy(
                        lines = (currentState.lines + TerminalOutputLine(
                            nextId(),
                            writeRes.errorMessage ?: writeRes.summary,
                            TerminalLineTone.ERROR
                        )).takeLast(400)
                    )
                    return PipelineOutcome(currentState, true)
                }
                currentState = currentState.copy(
                    lines = (currentState.lines + TerminalOutputLine(
                        nextId(),
                        writeRes.summary,
                        TerminalLineTone.SUCCESS
                    )).takeLast(400)
                )
                return PipelineOutcome(currentState, false)
            }
            val resolvedRelPath = resolvePathFromCwd(currentState.cwdFolderId, redirectTarget, overlay)
            val existingNode = overlay.resolveTargetInCwd(currentState.cwdFolderId, redirectTarget)
            val writeRes = CapabilityRegistry.invoke(
                capabilityId = "fs.write_file",
                rawArgs = mapOf(
                    "path" to resolvedRelPath,
                    "content" to textPayload,
                    "create_if_missing" to true,
                    "overwrite" to true,
                    "append" to (redirectMode == ">>")
                ),
                context = CapabilityInvocationContext(CapabilityChannel.CLI, bridge)
            )
            if (!writeRes.ok) {
                currentState = currentState.copy(
                    lines = (currentState.lines + TerminalOutputLine(
                        nextId(),
                        writeRes.errorMessage ?: writeRes.summary,
                        TerminalLineTone.ERROR
                    )).takeLast(400)
                )
                return PipelineOutcome(currentState, true)
            }
            // Keep in-flight VfsOverlay synchronized for chained commands
            if (existingNode != null && !existingNode.isFolder) {
                val updatedText = if (redirectMode == ">>") {
                    val prev = overlay.readText(existingNode)
                    if (prev.isEmpty()) textPayload else "$prev\n$textPayload"
                } else textPayload
                overlay.writeFile(existingNode.id, existingNode, updatedText, inferLang(existingNode.name))
                currentState = currentState.copy(
                    lines = (currentState.lines + TerminalOutputLine(
                        nextId(),
                        "Wrote ${updatedText.length} bytes to ${existingNode.name}",
                        TerminalLineTone.SUCCESS
                    )).takeLast(400)
                )
            } else {
                val cleanName = redirectTarget.substringAfterLast('/').ifBlank { "output.txt" }
                val type = inferNodeType(cleanName)
                val lang = inferLang(cleanName)
                val contentMap = contentMapForText(type, textPayload, lang)
                val synthetic = bridge.resolveNode(resolvedRelPath) ?: LumenNode(
                    id = "vfs_${nextId()}",
                    kind = "file",
                    type = type.wire,
                    name = cleanName,
                    parent = currentState.cwdFolderId,
                    content = contentMap
                )
                overlay.addNode(synthetic, textPayload)
                currentState = currentState.copy(
                    lines = (currentState.lines + TerminalOutputLine(
                        nextId(),
                        "Created $cleanName (${textPayload.length} bytes)",
                        TerminalLineTone.SUCCESS
                    )).takeLast(400)
                )
            }
            return PipelineOutcome(currentState, false)
        }

        return PipelineOutcome(
            state = currentState.copy(lines = (currentState.lines + lastOutput).takeLast(400)),
            failed = hadError
        )
    }

    private suspend fun runStage(
        tokens: List<String>,
        stdin: List<String>?,
        state: TerminalSessionState,
        snapshot: TerminalWorkspaceSnapshot,
        overlay: VfsOverlay,
        actions: TerminalWorkspaceActions?,
        capabilityBridge: CapabilityRuntimeBridge?,
        out: MutableList<TerminalOutputLine>
    ): Pair<TerminalSessionState, Boolean> {
        val cmd = tokens.first()
        val args = tokens.drop(1)
        var nextState = state
        var err = false

        fun fail(msg: String) {
            out.add(TerminalOutputLine(nextId(), msg, TerminalLineTone.ERROR))
            err = true
        }

        when (cmd) {
            "app", "cap" -> {
                val bridge = capabilityBridge ?: buildStandaloneBridge(state, snapshot, overlay, actions)
                val cliRes = if (cmd == "cap") {
                    CapabilityCliAdapter.handleCapCommand(args, bridge)
                } else {
                    CapabilityCliAdapter.executeCli(args, bridge)
                }
                cliRes.stdout.forEach {
                    out.add(TerminalOutputLine(nextId(), it, TerminalLineTone.NORMAL))
                }
                cliRes.stderr.forEach {
                    out.add(TerminalOutputLine(nextId(), it, TerminalLineTone.ERROR))
                }
                if (cliRes.exitCode != 0) err = true
            }
            "help" -> {
                out.addAll(buildHelpLines(args.firstOrNull()))
            }
            "clear" -> {
                nextState = nextState.copy(lines = emptyList())
            }
            "pwd" -> {
                out.add(TerminalOutputLine(nextId(), cwdDisplayPath(state.cwdFolderId, overlay.allNodes()), TerminalLineTone.INFO))
            }
            "cd" -> {
                val target = args.firstOrNull() ?: "/"
                val resolvedId = when (target) {
                    "/", "~" -> "root"
                    "-" -> state.previousFolderId
                    ".." -> overlay.parentOf(state.cwdFolderId)
                    "." -> state.cwdFolderId
                    else -> {
                        val node = overlay.resolveNode(state.cwdFolderId, target)
                        if (node == null) {
                            fail("cd: $target: No such directory")
                            return nextState to true
                        }
                        if (!node.isFolder) {
                            fail("cd: $target: Not a directory")
                            return nextState to true
                        }
                        node.id
                    }
                }
                nextState = nextState.copy(previousFolderId = state.cwdFolderId, cwdFolderId = resolvedId)
            }
            "ls", "ll" -> {
                val bridge = capabilityBridge ?: buildStandaloneBridge(state, snapshot, overlay, actions)
                val targetArg = args.firstOrNull { !it.startsWith("-") }
                val extSpec = targetArg?.let { TerminalAdvancedCommands.parseExternalSpec(it) }
                if (extSpec != null) {
                    TerminalAdvancedCommands.handleExternalCommand(
                        cmd = "ext",
                        args = listOf("ls", extSpec.first, extSpec.second),
                        bridge = bridge,
                        out = out,
                        nextId = ::nextId,
                        fail = ::fail
                    )
                    return nextState to err
                }
                val cliCtx = CapabilityInvocationContext(CapabilityChannel.CLI, bridge)
                val longFmt = cmd == "ll" || args.any { it.startsWith("-") && it.contains('l') }
                if (targetArg != null) {
                    val found = overlay.resolveNode(state.cwdFolderId, targetArg)
                    if (found == null) {
                        fail("ls: cannot access '$targetArg': No such file or directory")
                        return nextState to true
                    }
                    if (!found.isFolder) {
                        val fileRes = CapabilityRegistry.invoke(
                            "fs.read_file",
                            mapOf("path" to overlay.pathOf(found)),
                            cliCtx
                        )
                        val bytes = (fileRes.data["bytes"] as? Number)?.toInt() ?: overlay.readText(found).length
                        out.add(
                            TerminalOutputLine(
                                nextId(),
                                if (longFmt) formatLongEntry(found, bytes) else found.name,
                                TerminalLineTone.NORMAL
                            )
                        )
                        return nextState to false
                    }
                }
                val dirPath = if (targetArg != null) {
                    resolvePathFromCwd(state.cwdFolderId, targetArg, overlay)
                } else {
                    resolveCwdRelPath(state.cwdFolderId, overlay)
                }
                val treeRes = CapabilityRegistry.invoke(
                    "fs.read_tree",
                    mapOf("path" to dirPath, "max_depth" to 1),
                    cliCtx
                )
                val folderId = if (targetArg == null) state.cwdFolderId else {
                    overlay.resolveNode(state.cwdFolderId, targetArg)?.id ?: state.cwdFolderId
                }
                val children = overlay.childrenOf(folderId)
                    .sortedWith(compareByDescending<LumenNode> { it.isFolder }.thenBy { it.name.lowercase() })
                if (!treeRes.ok && children.isEmpty()) {
                    fail(treeRes.errorMessage ?: "ls: failed to read directory")
                } else if (children.isEmpty()) {
                    out.add(TerminalOutputLine(nextId(), "(empty)", TerminalLineTone.NORMAL))
                } else if (longFmt) {
                    children.forEach { n ->
                        val len = if (n.isFolder) 0 else overlay.readText(n).length
                        out.add(
                            TerminalOutputLine(
                                nextId(),
                                formatLongEntry(n, len),
                                if (n.isFolder) TerminalLineTone.INFO else TerminalLineTone.NORMAL
                            )
                        )
                    }
                } else {
                    val line = children.joinToString("   ") { if (it.isFolder) "${it.name}/" else it.name }
                    out.add(TerminalOutputLine(nextId(), line, TerminalLineTone.NORMAL))
                }
            }
            "tree" -> {
                val bridge = capabilityBridge ?: buildStandaloneBridge(state, snapshot, overlay, actions)
                val cliCtx = CapabilityInvocationContext(CapabilityChannel.CLI, bridge)
                val rootPath = args.firstOrNull()?.let { resolvePathFromCwd(state.cwdFolderId, it, overlay) }
                    ?: resolveCwdRelPath(state.cwdFolderId, overlay)
                CapabilityRegistry.invoke("fs.read_tree", mapOf("path" to rootPath, "max_depth" to 8), cliCtx)
                val rootId = args.firstOrNull()?.let { arg ->
                    overlay.resolveNode(state.cwdFolderId, arg)?.takeIf { it.isFolder }?.id
                } ?: state.cwdFolderId
                out.add(TerminalOutputLine(nextId(), cwdDisplayPath(rootId, overlay.allNodes()), TerminalLineTone.INFO))
                appendTreeLines(rootId, "", overlay, out)
            }
            "cat" -> {
                if (args.isEmpty()) {
                    if (stdin != null) stdin.forEach { out.add(TerminalOutputLine(nextId(), it)) }
                    else fail("cat: missing file operand")
                } else {
                    val bridge = capabilityBridge ?: buildStandaloneBridge(state, snapshot, overlay, actions)
                    val cliCtx = CapabilityInvocationContext(CapabilityChannel.CLI, bridge)
                    args.forEach { target ->
                        val extSpec = TerminalAdvancedCommands.parseExternalSpec(target)
                        if (extSpec != null) {
                            TerminalAdvancedCommands.handleExternalCommand(
                                cmd = "ext",
                                args = listOf("cat", extSpec.first, extSpec.second),
                                bridge = bridge,
                                out = out,
                                nextId = ::nextId,
                                fail = ::fail
                            )
                        } else {
                            val resolved = overlay.resolveNode(state.cwdFolderId, target)
                            val relPath = resolved?.takeIf { !it.isFolder }?.let { overlay.pathOf(it) }
                                ?: resolvePathFromCwd(state.cwdFolderId, target, overlay)
                            val res = CapabilityRegistry.invoke("fs.read_file", mapOf("path" to relPath), cliCtx)
                            if (!res.ok) {
                                fail("cat: $target: No such file")
                            } else {
                                val text = (res.data["content"] as? String)
                                    ?: resolved?.let { overlay.readText(it) }
                                    ?: ""
                                if (text.isEmpty()) out.add(TerminalOutputLine(nextId(), ""))
                                else text.lines().forEach { out.add(TerminalOutputLine(nextId(), it)) }
                            }
                        }
                    }
                }
            }
            "head", "tail" -> {
                val nFlagIdx = args.indexOf("-n")
                val count = if (nFlagIdx >= 0) args.getOrNull(nFlagIdx + 1)?.toIntOrNull() ?: 10 else 10
                val fileArg = args.firstOrNull { !it.startsWith("-") && it != args.getOrNull(nFlagIdx + 1) }
                val lines = when {
                    fileArg != null -> {
                        val node = overlay.resolveNode(state.cwdFolderId, fileArg)
                        if (node == null || node.isFolder) {
                            fail("$cmd: $fileArg: No such file")
                            return nextState to true
                        }
                        val bridge = capabilityBridge ?: buildStandaloneBridge(state, snapshot, overlay, actions)
                        readNodeTextWithBridge(node, overlay, bridge).lines()
                    }
                    stdin != null -> stdin
                    else -> {
                        fail("$cmd: missing input")
                        return nextState to true
                    }
                }
                val slice = if (cmd == "head") lines.take(count) else lines.takeLast(count)
                slice.forEach { out.add(TerminalOutputLine(nextId(), it)) }
            }
            "wc" -> {
                val linesOnly = "-l" in args
                val wordsOnly = "-w" in args
                val fileArg = args.firstOrNull { !it.startsWith("-") }
                val text = when {
                    fileArg != null -> {
                        val node = overlay.resolveNode(state.cwdFolderId, fileArg)
                        if (node == null || node.isFolder) {
                            fail("wc: $fileArg: No such file")
                            return nextState to true
                        }
                        val bridge = capabilityBridge ?: buildStandaloneBridge(state, snapshot, overlay, actions)
                        readNodeTextWithBridge(node, overlay, bridge)
                    }
                    stdin != null -> stdin.joinToString("\n")
                    else -> ""
                }
                val l = if (text.isEmpty()) 0 else text.lines().size
                val w = text.trim().split(Regex("""\s+""")).count { it.isNotEmpty() }
                val c = text.length
                val summary = when {
                    linesOnly -> "$l"
                    wordsOnly -> "$w"
                    else -> "$l lines  $w words  $c chars" + (fileArg?.let { "  $it" } ?: "")
                }
                out.add(TerminalOutputLine(nextId(), summary, TerminalLineTone.INFO))
            }
            "sort" -> {
                val rev = "-r" in args
                val bridge = capabilityBridge ?: buildStandaloneBridge(state, snapshot, overlay, actions)
                val inputLines = resolveLinesInput(args.firstOrNull { !it.startsWith("-") }, stdin, state, overlay, bridge, ::fail)
                    ?: return nextState to true
                val sorted = if (rev) inputLines.sortedDescending() else inputLines.sorted()
                sorted.forEach { out.add(TerminalOutputLine(nextId(), it)) }
            }
            "uniq" -> {
                val bridge = capabilityBridge ?: buildStandaloneBridge(state, snapshot, overlay, actions)
                val inputLines = resolveLinesInput(args.firstOrNull { !it.startsWith("-") }, stdin, state, overlay, bridge, ::fail)
                    ?: return nextState to true
                var prev: String? = null
                inputLines.forEach { l ->
                    if (l != prev) {
                        out.add(TerminalOutputLine(nextId(), l))
                        prev = l
                    }
                }
            }
            "echo" -> {
                var interpretEscapes = false
                var idx = 0
                while (idx < args.size && args[idx] in setOf("-e", "-n", "-en", "-ne")) {
                    if ('e' in args[idx]) interpretEscapes = true
                    idx++
                }
                val joined = args.drop(idx).joinToString(" ") { expandEnv(it, state.env) }
                val rendered = if (interpretEscapes) {
                    joined.replace("\\n", "\n").replace("\\t", "\t").replace("\\r", "\r")
                } else joined
                rendered.lines().forEach { line ->
                    out.add(TerminalOutputLine(nextId(), line))
                }
            }
            "touch" -> {
                val name = args.firstOrNull()
                if (name.isNullOrBlank()) {
                    fail("touch: missing file operand")
                } else {
                    val existing = overlay.resolveNode(state.cwdFolderId, name)
                    if (existing != null) {
                        out.add(TerminalOutputLine(nextId(), "Updated timestamp: ${existing.name}", TerminalLineTone.INFO))
                    } else {
                        val bridge = capabilityBridge ?: buildStandaloneBridge(state, snapshot, overlay, actions)
                        val relPath = resolvePathFromCwd(state.cwdFolderId, name, overlay)
                        val res = CapabilityRegistry.invoke(
                            "fs.write_file",
                            mapOf("path" to relPath, "content" to "", "create_if_missing" to true, "overwrite" to false),
                            CapabilityInvocationContext(CapabilityChannel.CLI, bridge)
                        )
                        if (!res.ok) {
                            fail(res.errorMessage ?: "touch: failed")
                        } else {
                            val cleanName = name.substringAfterLast('/')
                            val type = inferNodeType(cleanName)
                            val lang = inferLang(cleanName)
                            val synthetic = bridge.resolveNode(relPath) ?: LumenNode(
                                id = "vfs_${nextId()}",
                                kind = "file",
                                type = type.wire,
                                name = cleanName,
                                parent = state.cwdFolderId,
                                content = contentMapForText(type, "", lang)
                            )
                            overlay.addNode(synthetic, "")
                            out.add(TerminalOutputLine(nextId(), "Created $cleanName", TerminalLineTone.SUCCESS))
                        }
                    }
                }
            }
            "mkdir" -> {
                val name = args.firstOrNull { !it.startsWith("-") }?.trim()
                val extSpec = name?.let { TerminalAdvancedCommands.parseExternalSpec(it) }
                if (name.isNullOrBlank()) {
                    fail("mkdir: missing operand")
                } else if (extSpec != null) {
                    val bridge = capabilityBridge ?: buildStandaloneBridge(state, snapshot, overlay, actions)
                    val res = CapabilityRegistry.invoke(
                        "ext.mkdir",
                        mapOf("device_id" to extSpec.first, "path" to extSpec.second),
                        CapabilityInvocationContext(CapabilityChannel.CLI, bridge)
                    )
                    if (!res.ok) fail(res.errorMessage ?: "mkdir: failed")
                    else out.add(TerminalOutputLine(nextId(), res.summary, TerminalLineTone.SUCCESS))
                } else if (overlay.resolveNode(state.cwdFolderId, name) != null) {
                    fail("mkdir: cannot create directory '$name': File exists")
                } else {
                    val bridge = capabilityBridge ?: buildStandaloneBridge(state, snapshot, overlay, actions)
                    val relPath = resolvePathFromCwd(state.cwdFolderId, name, overlay)
                    val res = CapabilityRegistry.invoke(
                        "fs.mkdir",
                        mapOf("path" to relPath),
                        CapabilityInvocationContext(CapabilityChannel.CLI, bridge)
                    )
                    if (!res.ok) {
                        fail(res.errorMessage ?: "mkdir: failed")
                    } else {
                        val folderId = (res.data["id"] as? String) ?: "dir_${nextId()}"
                        val folderName = name.substringAfterLast('/')
                        val synthetic = bridge.resolveNode(relPath) ?: LumenNode(
                            id = folderId,
                            kind = "folder",
                            type = LumenNodeType.FOLDER.wire,
                            name = folderName,
                            parent = state.cwdFolderId
                        )
                        overlay.addNode(synthetic, "")
                        out.add(TerminalOutputLine(nextId(), "Created folder $name/", TerminalLineTone.SUCCESS))
                    }
                }
            }
            "cp" -> {
                if (args.size < 2) {
                    fail("cp: usage: cp <source | /mnt/dev/path> <dest | /mnt/dev/path>")
                } else {
                    val bridge = capabilityBridge ?: buildStandaloneBridge(state, snapshot, overlay, actions)
                    val cliCtx = CapabilityInvocationContext(CapabilityChannel.CLI, bridge)
                    val extSrc = TerminalAdvancedCommands.parseExternalSpec(args[0])
                    val extDst = TerminalAdvancedCommands.parseExternalSpec(args[1])
                    if (extSrc != null && extDst != null) {
                        val readRes = CapabilityRegistry.invoke(
                            "ext.read",
                            mapOf("device_id" to extSrc.first, "path" to extSrc.second),
                            cliCtx
                        )
                        if (!readRes.ok) {
                            fail(readRes.errorMessage ?: readRes.summary)
                        } else {
                            val content = (readRes.data["content"] as? String).orEmpty()
                            val writeRes = CapabilityRegistry.invoke(
                                "ext.write",
                                mapOf("device_id" to extDst.first, "path" to extDst.second, "content" to content, "create_dirs" to true),
                                cliCtx
                            )
                            if (!writeRes.ok) fail(writeRes.errorMessage ?: writeRes.summary)
                            else out.add(TerminalOutputLine(nextId(), writeRes.summary, TerminalLineTone.SUCCESS))
                        }
                    } else if (extSrc != null) {
                        val dstRel = resolvePathFromCwd(state.cwdFolderId, args[1], overlay)
                        val res = CapabilityRegistry.invoke(
                            "ext.import",
                            mapOf("device_id" to extSrc.first, "source_path" to extSrc.second, "dest_path" to dstRel),
                            cliCtx
                        )
                        if (!res.ok) {
                            fail(res.errorMessage ?: res.summary)
                        } else {
                            val importedPath = (res.data["workspace_path"] as? String) ?: dstRel
                            val importedNode = bridge.resolveNode(importedPath)
                            val readBack = importedNode?.let { bridge.readNodePlainText(it) } ?: ""
                            val dstName = importedPath.substringAfterLast('/')
                            val type = inferNodeType(dstName)
                            val lang = inferLang(dstName)
                            val synthetic = importedNode ?: LumenNode(
                                id = "vfs_${nextId()}",
                                kind = "file",
                                type = type.wire,
                                name = dstName,
                                parent = state.cwdFolderId,
                                content = contentMapForText(type, readBack, lang)
                            )
                            val existingDst = overlay.resolveNode(state.cwdFolderId, dstName)
                            if (existingDst == null) {
                                overlay.addNode(synthetic, readBack)
                            } else {
                                overlay.writeFile(existingDst.id, existingDst, readBack, lang)
                            }
                            out.add(TerminalOutputLine(nextId(), res.summary, TerminalLineTone.SUCCESS))
                        }
                    } else if (extDst != null) {
                        val srcNode = overlay.resolveNode(state.cwdFolderId, args[0])
                        if (srcNode == null || srcNode.isFolder) {
                            fail("cp: '${args[0]}': No such workspace file")
                        } else {
                            val res = CapabilityRegistry.invoke(
                                "ext.export",
                                mapOf(
                                    "workspace_path" to overlay.pathOf(srcNode),
                                    "device_id" to extDst.first,
                                    "dest_path" to extDst.second
                                ),
                                cliCtx
                            )
                            if (!res.ok) fail(res.errorMessage ?: res.summary)
                            else out.add(TerminalOutputLine(nextId(), res.summary, TerminalLineTone.SUCCESS))
                        }
                    } else {
                        val src = overlay.resolveNode(state.cwdFolderId, args[0])
                        if (src == null || src.isFolder) {
                            fail("cp: '${args[0]}': No such file")
                        } else {
                            val readRes = CapabilityRegistry.invoke(
                                "fs.read_file",
                                mapOf("path" to overlay.pathOf(src)),
                                cliCtx
                            )
                            val text = (readRes.data["content"] as? String) ?: overlay.readText(src)
                            val dstRel = resolvePathFromCwd(state.cwdFolderId, args[1], overlay)
                            val writeRes = CapabilityRegistry.invoke(
                                "fs.write_file",
                                mapOf("path" to dstRel, "content" to text, "create_if_missing" to true, "overwrite" to true),
                                cliCtx
                            )
                            if (!writeRes.ok) {
                                fail(writeRes.errorMessage ?: "cp: failed")
                            } else {
                                val dstName = args[1].substringAfterLast('/')
                                val type = inferNodeType(dstName)
                                val lang = inferLang(dstName)
                                val synthetic = bridge.resolveNode(dstRel) ?: LumenNode(
                                    id = "vfs_${nextId()}",
                                    kind = "file",
                                    type = type.wire,
                                    name = dstName,
                                    parent = state.cwdFolderId,
                                    content = contentMapForText(type, text, lang)
                                )
                                overlay.addNode(synthetic, text)
                                out.add(TerminalOutputLine(nextId(), "Copied ${src.name} -> $dstName", TerminalLineTone.SUCCESS))
                            }
                        }
                    }
                }
            }
            "mv" -> {
                if (args.size < 2) {
                    fail("mv: usage: mv <source> <dest>")
                } else {
                    val src = overlay.resolveNode(state.cwdFolderId, args[0])
                    if (src == null) {
                        fail("mv: cannot stat '${args[0]}': No such file or directory")
                    } else {
                        val bridge = capabilityBridge ?: buildStandaloneBridge(state, snapshot, overlay, actions)
                        val dstTarget = overlay.resolveNode(state.cwdFolderId, args[1])
                        val (targetParent, newName) = if (dstTarget != null && dstTarget.isFolder) {
                            dstTarget.id to src.name
                        } else {
                            state.cwdFolderId to args[1].substringAfterLast('/')
                        }
                        val srcRel = overlay.pathOf(src)
                        val dstRel = if (dstTarget != null && dstTarget.isFolder) {
                            overlay.pathOf(dstTarget)
                        } else {
                            resolvePathFromCwd(state.cwdFolderId, args[1], overlay)
                        }
                        val res = CapabilityRegistry.invoke(
                            "fs.move_rename",
                            mapOf("source_path" to srcRel, "target_path" to dstRel),
                            CapabilityInvocationContext(CapabilityChannel.CLI, bridge)
                        )
                        if (!res.ok) {
                            fail(res.errorMessage ?: "mv: failed")
                        } else {
                            overlay.moveNode(src.id, targetParent, newName)
                            out.add(TerminalOutputLine(nextId(), "Moved ${src.name} -> $newName", TerminalLineTone.SUCCESS))
                        }
                    }
                }
            }
            "rm" -> {
                val target = args.firstOrNull { !it.startsWith("-") }
                val extSpec = target?.let { TerminalAdvancedCommands.parseExternalSpec(it) }
                if (target.isNullOrBlank()) {
                    fail("rm: missing operand")
                } else if (extSpec != null) {
                    val bridge = capabilityBridge ?: buildStandaloneBridge(state, snapshot, overlay, actions)
                    val res = CapabilityRegistry.invoke(
                        "ext.delete",
                        mapOf("device_id" to extSpec.first, "path" to extSpec.second, "confirm" to true),
                        CapabilityInvocationContext(CapabilityChannel.CLI, bridge)
                    )
                    if (!res.ok) fail(res.errorMessage ?: "rm: failed")
                    else out.add(TerminalOutputLine(nextId(), res.summary, TerminalLineTone.WARN))
                } else {
                    val node = overlay.resolveNode(state.cwdFolderId, target)
                    if (node == null) {
                        fail("rm: cannot remove '$target': No such file or directory")
                    } else {
                        val bridge = capabilityBridge ?: buildStandaloneBridge(state, snapshot, overlay, actions)
                        val res = CapabilityRegistry.invoke(
                            "fs.delete_file",
                            mapOf("path" to overlay.pathOf(node), "confirm" to true),
                            CapabilityInvocationContext(CapabilityChannel.CLI, bridge)
                        )
                        if (!res.ok) {
                            fail(res.errorMessage ?: "rm: failed")
                        } else {
                            overlay.removeNode(node.id)
                            out.add(TerminalOutputLine(nextId(), "Moved ${node.name} to Trash", TerminalLineTone.WARN))
                        }
                    }
                }
            }
            "open" -> {
                val target = args.firstOrNull()
                val node = if (target != null) overlay.resolveNode(state.cwdFolderId, target) else snapshot.activeCodeNode
                if (node == null) {
                    fail("open: file not found")
                } else {
                    val bridge = capabilityBridge ?: buildStandaloneBridge(state, snapshot, overlay, actions)
                    val res = CapabilityRegistry.invoke(
                        "workspace.open_file",
                        mapOf("path" to overlay.pathOf(node)),
                        CapabilityInvocationContext(CapabilityChannel.CLI, bridge)
                    )
                    if (!res.ok) fail(res.errorMessage ?: "open: failed")
                    else out.add(TerminalOutputLine(nextId(), "Opened ${node.name}", TerminalLineTone.SUCCESS))
                }
            }
            "stat" -> {
                val target = args.firstOrNull()
                val node = if (target != null) overlay.resolveNode(state.cwdFolderId, target) else snapshot.activeCodeNode
                if (node == null) {
                    fail("stat: missing or unknown file")
                } else {
                    val text = overlay.readText(node)
                    out.add(TerminalOutputLine(nextId(), "File: ${overlay.pathOf(node)}", TerminalLineTone.INFO))
                    out.add(TerminalOutputLine(nextId(), "Type: ${node.nodeType.label} (${node.nodeType.wire})  Size: ${text.length} chars  Lines: ${text.lines().size}"))
                    out.add(TerminalOutputLine(nextId(), "Tags: ${if (node.tags.isEmpty()) "(none)" else node.tags.joinToString(", ")}  Fav: ${node.fav}"))
                }
            }
            "grep", "rg" -> {
                val bridge = capabilityBridge ?: buildStandaloneBridge(state, snapshot, overlay, actions)
                runGrep(args, stdin, state, overlay, bridge, out, ::fail)
            }
            "find" -> {
                runFind(args, state, overlay, out)
            }
            "git" -> {
                val bridge = capabilityBridge ?: buildStandaloneBridge(state, snapshot, overlay, actions)
                nextState = runGit(args, nextState, snapshot, overlay, actions, bridge, out, ::fail)
                capabilityBridge?.updateGitState(nextState.gitState)
            }
            "repl", "node", "js" -> {
                if (args.isNotEmpty()) {
                    val expr = args.joinToString(" ")
                    val res = MiniReplEvaluator.eval(expr, nextState.replScope)
                    res.outputLines.forEach {
                        out.add(TerminalOutputLine(nextId(), it, if (res.isError) TerminalLineTone.ERROR else TerminalLineTone.NORMAL))
                    }
                    if (!res.isError && res.lastValue != null) {
                        out.add(TerminalOutputLine(nextId(), "=> ${res.lastValue}", TerminalLineTone.REPL))
                    }
                    err = res.isError
                } else {
                    nextState = nextState.copy(replActive = true)
                    out.add(TerminalOutputLine(nextId(), "Luna.OsX Interactive REPL (type .help or .exit to return to shell)", TerminalLineTone.INFO))
                }
            }
            "eval" -> {
                if (args.isEmpty()) {
                    fail("eval: usage: eval <expression>")
                } else {
                    val res = MiniReplEvaluator.eval(args.joinToString(" "), nextState.replScope)
                    res.outputLines.forEach {
                        out.add(TerminalOutputLine(nextId(), it, if (res.isError) TerminalLineTone.ERROR else TerminalLineTone.NORMAL))
                    }
                    if (!res.isError && res.lastValue != null) {
                        out.add(TerminalOutputLine(nextId(), res.lastValue, TerminalLineTone.REPL))
                    }
                    err = res.isError
                }
            }
            "run" -> {
                val targetArg = args.firstOrNull()
                val node = if (targetArg != null) overlay.resolveNode(state.cwdFolderId, targetArg) else snapshot.activeCodeNode
                if (node == null || node.isFolder) {
                    fail("run: ${targetArg ?: "(no active file)"} not found")
                } else {
                    val lang = (overlay.langOf(node)).lowercase()
                    val body = overlay.readText(node)
                    if (lang == "html" || lang == "htm") {
                        actions?.openHtmlPreview(node)
                        out.add(TerminalOutputLine(nextId(), "Launched WebView preview for ${node.name}", TerminalLineTone.SUCCESS))
                    } else {
                        val res = MiniReplEvaluator.eval(body, nextState.replScope)
                        out.add(TerminalOutputLine(nextId(), "Running ${node.name} ($lang)…", TerminalLineTone.INFO))
                        res.outputLines.forEach {
                            out.add(TerminalOutputLine(nextId(), it, if (res.isError) TerminalLineTone.ERROR else TerminalLineTone.NORMAL))
                        }
                        if (!res.isError && res.lastValue != null) {
                            out.add(TerminalOutputLine(nextId(), "=> ${res.lastValue}", TerminalLineTone.REPL))
                        }
                        err = res.isError
                    }
                }
            }
            "whoami" -> {
                out.add(TerminalOutputLine(nextId(), "${snapshot.userDisplayName} <${snapshot.userEmail}>", TerminalLineTone.INFO))
            }
            "uname" -> {
                val all = "-a" in args
                out.add(
                    TerminalOutputLine(
                        nextId(),
                        if (all) "Luna.OsX 2.0 luna-osx-arm64 LumenKernel/2.0 Android-Compose" else "Luna.OsX",
                        TerminalLineTone.INFO
                    )
                )
            }
            "date" -> {
                val fmt = SimpleDateFormat("EEE MMM dd HH:mm:ss z yyyy", Locale.getDefault())
                out.add(TerminalOutputLine(nextId(), fmt.format(Date()), TerminalLineTone.INFO))
            }
            "env" -> {
                val bridge = capabilityBridge ?: buildStandaloneBridge(nextState, snapshot, overlay, actions)
                val mergedEnv = bridge.osEnvironment() + nextState.env
                mergedEnv.toSortedMap().forEach { (k, v) ->
                    out.add(TerminalOutputLine(nextId(), "$k=$v"))
                }
            }
            "export" -> {
                val arg = args.joinToString(" ")
                val eq = arg.indexOf('=')
                if (eq <= 0) {
                    fail("export: usage: export KEY=VALUE")
                } else {
                    val k = arg.substring(0, eq).trim()
                    val v = arg.substring(eq + 1).trim().removeSurrounding("\"").removeSurrounding("'")
                    val bridge = capabilityBridge ?: buildStandaloneBridge(nextState, snapshot, overlay, actions)
                    bridge.setOsEnvVar(k, v)
                    nextState = nextState.copy(env = nextState.env + (k to v))
                    out.add(TerminalOutputLine(nextId(), "$k=$v", TerminalLineTone.SUCCESS))
                }
            }
            "history" -> {
                nextState.commandHistory.forEachIndexed { idx, h ->
                    out.add(TerminalOutputLine(nextId(), " ${idx + 1}  $h"))
                }
            }
            "neofetch", "fastfetch" -> {
                val filesCount = overlay.allNodes().count { !it.isFolder }
                val foldersCount = overlay.allNodes().count { it.isFolder }
                val git = nextState.gitState
                val commitsCount = git.commits.size
                val themeLabel = if (snapshot.isDarkTheme) "Obsidian Liquid Glass" else "Frosted Light Glass"
                val infoLines = listOf(
                    "   .--.      ${snapshot.userDisplayName}@luna-osx",
                    "  |o_o |     ---------------------------",
                    "  |:_/ |     OS: Luna.OsX 3.0 (Android)",
                    " //   \\ \\    Shell: lsh 3.0 (unified capabilities)",
                    "(|     | )   Files: $filesCount files, $foldersCount folders",
                    "/'\\_   _/`\\  Git: ${git.headBranch} ($commitsCount commit(s))",
                    "\\___)=(___/  Theme: $themeLabel"
                )
                infoLines.forEachIndexed { i, l ->
                    out.add(TerminalOutputLine(nextId(), l, if (i <= 1) TerminalLineTone.INFO else TerminalLineTone.NORMAL))
                }
            }
            "core", "ai", "luna" -> {
                val bridge = capabilityBridge ?: buildStandaloneBridge(state, snapshot, overlay, actions)
                if (runCoreShellCommand(cmd, args, actions, bridge, out, ::fail)) err = true
            }
            "ps" -> {
                val bridge = capabilityBridge ?: buildStandaloneBridge(state, snapshot, overlay, actions)
                val cliCtx = CapabilityInvocationContext(CapabilityChannel.CLI, bridge)
                val res = CapabilityRegistry.invoke("proc.list", mapOf("limit" to 25), cliCtx)
                val procs = bridge.listProcesses(25)
                if (!res.ok) {
                    fail(res.errorMessage ?: res.summary)
                } else if (procs.isEmpty()) {
                    out.add(TerminalOutputLine(nextId(), "(no sandbox processes recorded)", TerminalLineTone.INFO))
                } else {
                    out.add(TerminalOutputLine(nextId(), "PID   OS_PID   STATUS          DURATION  SNAP         COMMAND", TerminalLineTone.INFO))
                    procs.forEach { p ->
                        val osCol = (p.osPid?.toString() ?: "-").padEnd(7)
                        val stCol = p.status.padEnd(14)
                        val durCol = "${p.durationMs}ms".padEnd(8)
                        val snapCol = (p.snapshotId ?: "-").take(12).padEnd(12)
                        out.add(
                            TerminalOutputLine(
                                nextId(),
                                "${p.pid.toString().padEnd(5)} $osCol $stCol $durCol $snapCol ${p.command}",
                                if (p.status == "running") TerminalLineTone.SUCCESS else TerminalLineTone.NORMAL
                            )
                        )
                    }
                }
            }
            "kill" -> {
                val pid = args.lastOrNull()?.toIntOrNull()
                if (pid == null) {
                    fail("kill: usage: kill <pid>")
                } else {
                    val bridge = capabilityBridge ?: buildStandaloneBridge(state, snapshot, overlay, actions)
                    val cliCtx = CapabilityInvocationContext(CapabilityChannel.CLI, bridge)
                    val capRes = CapabilityRegistry.invoke(
                        "proc.cancel",
                        mapOf("pid" to pid, "force" to true, "reason" to "Cancelled via terminal kill"),
                        cliCtx
                    )
                    if (!capRes.ok) {
                        fail(capRes.errorMessage ?: "kill: process #$pid not found")
                    } else {
                        out.add(
                            TerminalOutputLine(
                                nextId(),
                                "Process #$pid (os=${capRes.data["os_pid"] ?: "n/a"}) -> ${capRes.data["status"]} (exit=${capRes.data["exit_code"]})",
                                TerminalLineTone.WARN
                            )
                        )
                    }
                }
            }
            "sandbox" -> {
                if (args.isEmpty()) {
                    fail("sandbox: usage: sandbox [-b] <allowlisted command> (run inside isolated OS process & workspace snapshot)")
                } else {
                    val bg = args.first() == "-b" || args.first() == "--background"
                    val cmdTokens = if (bg) args.drop(1) else args
                    val rawSub = cmdTokens.joinToString(" ").trim()
                    val bridge = capabilityBridge ?: buildStandaloneBridge(state, snapshot, overlay, actions)
                    val cliCtx = CapabilityInvocationContext(CapabilityChannel.CLI, bridge)
                    val res = CapabilityRegistry.invoke(
                        "proc.spawn",
                        mapOf("command" to rawSub, "timeout_ms" to 5_000, "background" to bg, "sync_back" to false),
                        cliCtx
                    )
                    if (!res.ok) {
                        fail("sandbox policy: ${res.errorMessage ?: res.summary}")
                    } else {
                        val pid = (res.data["pid"] as? Number)?.toInt() ?: 0
                        val osPid = res.data["os_pid"]
                        val status = res.data["status"] ?: "exited"
                        val snapId = res.data["snapshot_id"] ?: "-"
                        val exitCode = (res.data["exit_code"] as? Number)?.toInt() ?: 0
                        val stdoutLines = (res.data["stdout"] as? List<*>).orEmpty().map { it.toString() }
                        val stderrLines = (res.data["stderr"] as? List<*>).orEmpty().map { it.toString() }
                        out.add(
                            TerminalOutputLine(
                                nextId(),
                                "[sandbox pid=$pid os=${osPid ?: "n/a"} status=$status snap=$snapId]",
                                TerminalLineTone.INFO
                            )
                        )
                        stdoutLines.forEach { out.add(TerminalOutputLine(nextId(), it, TerminalLineTone.NORMAL)) }
                        stderrLines.forEach { out.add(TerminalOutputLine(nextId(), it, TerminalLineTone.ERROR)) }
                        if (exitCode > 0) err = true
                    }
                }
            }
            "snapshot" -> {
                val bridge = capabilityBridge ?: buildStandaloneBridge(state, snapshot, overlay, actions)
                if (runSnapshotShellCommand(args, bridge, out, ::fail)) err = true
            }
            "bg" -> {
                val bridge = capabilityBridge ?: buildStandaloneBridge(state, snapshot, overlay, actions)
                if (runBgShellCommand(args, bridge, out, ::fail)) err = true
            }
            "jobs" -> {
                val bridge = capabilityBridge ?: buildStandaloneBridge(state, snapshot, overlay, actions)
                val cliCtx = CapabilityInvocationContext(CapabilityChannel.CLI, bridge)
                val bgRes = CapabilityRegistry.invoke("bg.list", emptyMap(), cliCtx)
                val procRes = CapabilityRegistry.invoke("proc.list", mapOf("limit" to 15), cliCtx)
                val bgJobs = (bgRes.data["jobs"] as? List<*>).orEmpty()
                val procs = bridge.listProcesses(15)
                out.add(TerminalOutputLine(nextId(), "Background Jobs (${bgJobs.size}):", TerminalLineTone.INFO))
                if (bgJobs.isEmpty()) {
                    out.add(TerminalOutputLine(nextId(), "  (none scheduled)", TerminalLineTone.NORMAL))
                } else {
                    bgJobs.forEach { raw ->
                        val j = raw as? Map<*, *> ?: return@forEach
                        out.add(TerminalOutputLine(nextId(), "  ${j["id"]} · ${j["capability"]} · ${j["interval_minutes"]}m · enabled=${j["enabled"]}", TerminalLineTone.NORMAL))
                    }
                }
                out.add(TerminalOutputLine(nextId(), "Sandbox Processes (${procs.size}, ${procRes.summary}):", TerminalLineTone.INFO))
                if (procs.isEmpty()) {
                    out.add(TerminalOutputLine(nextId(), "  (none)", TerminalLineTone.NORMAL))
                } else {
                    procs.forEach { p ->
                        out.add(TerminalOutputLine(nextId(), "  #${p.pid} [${p.status}] ${p.command} (${p.durationMs}ms)", TerminalLineTone.NORMAL))
                    }
                }
            }
            "sys" -> {
                val bridge = capabilityBridge ?: buildStandaloneBridge(state, snapshot, overlay, actions)
                val cliCtx = CapabilityInvocationContext(CapabilityChannel.CLI, bridge)
                val res = CapabilityRegistry.invoke("sys.status", emptyMap(), cliCtx)
                if (!res.ok) {
                    fail(res.errorMessage ?: res.summary)
                } else {
                    val d = res.data
                    out.add(TerminalOutputLine(nextId(), "${d["os"] ?: "Luna.OsX"} — Operating Environment Status", TerminalLineTone.INFO))
                    out.add(TerminalOutputLine(nextId(), "  Space: ${d["active_space"]} | CWD: ${d["cwd"]} | Git: ${d["git_branch"]}"))
                    out.add(TerminalOutputLine(nextId(), "  Files: ${d["files_count"]} | Folders: ${d["folders_count"]} | Snapshots: ${d["snapshots_count"]}"))
                    out.add(TerminalOutputLine(nextId(), "  Processes: ${d["running_processes"]} running / ${d["total_processes"]} total | Autonomy: ${d["autonomous_phase"]}"))
                    val bg = d["background"] as? Map<*, *>
                    out.add(TerminalOutputLine(nextId(), "  Background: enabled=${bg?.get("enabled")} | daemon=${bg?.get("daemon_running")} | interval=${bg?.get("interval_minutes")}m"))
                }
            }
            "top" -> {
                val bridge = capabilityBridge ?: buildStandaloneBridge(state, snapshot, overlay, actions)
                val cliCtx = CapabilityInvocationContext(CapabilityChannel.CLI, bridge)
                val sysRes = CapabilityRegistry.invoke("sys.status", emptyMap(), cliCtx)
                CapabilityRegistry.invoke("proc.list", mapOf("limit" to 20), cliCtx)
                val procs = bridge.listProcesses(20)
                val busCount = CapabilityRegistry.eventsFlow.value.size
                out.add(TerminalOutputLine(nextId(), "Luna.OsX Live Monitor · capabilities bus=$busCount events · procs=${procs.size}", TerminalLineTone.INFO))
                out.add(TerminalOutputLine(nextId(), "  Files=${sysRes.data["files_count"]}  Snapshots=${sysRes.data["snapshots_count"]}  Autonomy=${sysRes.data["autonomous_phase"]}", TerminalLineTone.NORMAL))
                if (procs.isEmpty()) {
                    out.add(TerminalOutputLine(nextId(), "  (no sandbox processes)", TerminalLineTone.NORMAL))
                } else {
                    procs.take(10).forEach { p ->
                        out.add(TerminalOutputLine(nextId(), "  PID ${p.pid}  ${p.status.padEnd(10)}  ${p.durationMs}ms  ${p.command}", TerminalLineTone.NORMAL))
                    }
                }
            }
            "services" -> {
                val bridge = capabilityBridge ?: buildStandaloneBridge(state, snapshot, overlay, actions)
                val cliCtx = CapabilityInvocationContext(CapabilityChannel.CLI, bridge)
                val sub = args.firstOrNull()?.lowercase() ?: "list"
                val res = when (sub) {
                    "list", "status" -> CapabilityRegistry.invoke("sys.services", emptyMap(), cliCtx)
                    "start", "stop", "restart", "probe" -> {
                        val sid = args.getOrNull(1) ?: "all"
                        CapabilityRegistry.invoke(
                            "sys.service_control",
                            mapOf("service_id" to sid, "action" to sub),
                            cliCtx
                        )
                    }
                    else -> {
                        fail("Usage: services [list | start <id> | stop <id> | restart <id> | probe]")
                        null
                    }
                }
                if (res != null) {
                    if (!res.ok) {
                        fail(res.errorMessage ?: res.summary)
                    } else {
                        out.add(TerminalOutputLine(nextId(), res.summary, TerminalLineTone.INFO))
                        val list = (res.data["services"] as? List<*>) ?: emptyList<Any?>()
                        if (list.isEmpty()) {
                            out.add(TerminalOutputLine(nextId(), "  (no managed system services in this session)", TerminalLineTone.NORMAL))
                        } else {
                            list.forEach { raw ->
                                val m = raw as? Map<*, *> ?: return@forEach
                                out.add(
                                    TerminalOutputLine(
                                        nextId(),
                                        "  ${m["id"]} [${m["state"]}] · restarts=${m["restart_count"]} · ${m["last_health_detail"]}",
                                        if (m["state"] == "degraded" || m["state"] == "failed") TerminalLineTone.ERROR else TerminalLineTone.NORMAL
                                    )
                                )
                            }
                        }
                    }
                }
            }
            "ipc" -> {
                val bridge = capabilityBridge ?: buildStandaloneBridge(state, snapshot, overlay, actions)
                val cliCtx = CapabilityInvocationContext(CapabilityChannel.CLI, bridge)
                val sub = args.firstOrNull()?.lowercase() ?: "status"
                val res = when (sub) {
                    "status" -> CapabilityRegistry.invoke("ipc.status", emptyMap(), cliCtx)
                    "send" -> {
                        val recipient = args.getOrNull(1) ?: "daemon"
                        val topic = args.getOrNull(2) ?: "cli.ping"
                        val payload = args.drop(3).joinToString(" ").ifBlank { "{}" }
                        CapabilityRegistry.invoke(
                            "ipc.send",
                            mapOf("sender" to "cli", "recipient" to recipient, "topic" to topic, "payload" to payload),
                            cliCtx
                        )
                    }
                    "poll" -> {
                        val recipient = args.getOrNull(1)
                        CapabilityRegistry.invoke(
                            "ipc.poll",
                            listOfNotNull(recipient?.let { "recipient" to it }).toMap(),
                            cliCtx
                        )
                    }
                    "ack" -> {
                        val id = args.getOrNull(1).orEmpty()
                        CapabilityRegistry.invoke("ipc.poll", mapOf("ack_id" to id), cliCtx)
                    }
                    else -> {
                        fail("Usage: ipc [status | send <recipient> <topic> [payload] | poll [recipient] | ack <id>]")
                        null
                    }
                }
                if (res != null) {
                    if (!res.ok) {
                        fail(res.errorMessage ?: res.summary)
                    } else {
                        out.add(TerminalOutputLine(nextId(), res.summary, TerminalLineTone.INFO))
                        val envs = (res.data["envelopes"] as? List<*>) ?: emptyList<Any?>()
                        envs.take(8).forEach { raw ->
                            val m = raw as? Map<*, *> ?: return@forEach
                            out.add(
                                TerminalOutputLine(
                                    nextId(),
                                    "  #${m["seq"]} ${m["id"]} [${m["status"]}] ${m["sender"]} -> ${m["recipient"]} (${m["topic"]})",
                                    TerminalLineTone.NORMAL
                                )
                            )
                        }
                    }
                }
            }
            "hw" -> {
                val bridge = capabilityBridge ?: buildStandaloneBridge(state, snapshot, overlay, actions)
                val cliCtx = CapabilityInvocationContext(CapabilityChannel.CLI, bridge)
                val res = CapabilityRegistry.invoke("hw.status", emptyMap(), cliCtx)
                if (!res.ok) {
                    fail(res.errorMessage ?: res.summary)
                } else {
                    val d = res.data
                    out.add(TerminalOutputLine(nextId(), res.summary, TerminalLineTone.INFO))
                    out.add(TerminalOutputLine(nextId(), "  Battery: ${d["battery_pct"]}% (${d["charge_source"]}) · Thermal: ${d["thermal_status"]} · PowerSave: ${d["power_save_mode"]}"))
                    out.add(TerminalOutputLine(nextId(), "  Network: ${d["network_transport"]} (online=${d["network_online"]}, validated=${d["network_validated"]}, ${d["downstream_kbps"]}kbps)"))
                    out.add(TerminalOutputLine(nextId(), "  RAM: ${d["ram_avail_mb"]}/${d["ram_total_mb"]}MB free · Disk: ${d["storage_free_mb"]}/${d["storage_total_mb"]}MB free"))
                    out.add(TerminalOutputLine(nextId(), "  Displays: ${d["display_count"]} (ext=${d["external_display_connected"]}) · HW Keyboard=${d["hardware_keyboard"]} · Sensors=${d["sensor_count"]}"))
                }
            }
            "sensors" -> {
                val bridge = capabilityBridge ?: buildStandaloneBridge(state, snapshot, overlay, actions)
                val cliCtx = CapabilityInvocationContext(CapabilityChannel.CLI, bridge)
                val res = CapabilityRegistry.invoke("hw.sensors", emptyMap(), cliCtx)
                if (!res.ok) {
                    fail(res.errorMessage ?: res.summary)
                } else {
                    out.add(TerminalOutputLine(nextId(), res.summary, TerminalLineTone.INFO))
                    val sensors = (res.data["sensors"] as? List<*>) ?: emptyList<Any?>()
                    sensors.take(12).forEach { raw ->
                        val m = raw as? Map<*, *> ?: return@forEach
                        out.add(TerminalOutputLine(nextId(), "  [${m["type"]}] ${m["name"]} (${m["vendor"]})", TerminalLineTone.NORMAL))
                    }
                    val samples = (res.data["live_samples"] as? Map<*, *>) ?: emptyMap<Any?, Any?>()
                    if (samples.isNotEmpty()) {
                        out.add(TerminalOutputLine(nextId(), "  Live samples: $samples", TerminalLineTone.SUCCESS))
                    }
                }
            }
            "diag" -> {
                val bridge = capabilityBridge ?: buildStandaloneBridge(state, snapshot, overlay, actions)
                val cliCtx = CapabilityInvocationContext(CapabilityChannel.CLI, bridge)
                when (val sub = args.firstOrNull()?.lowercase() ?: "status") {
                    "check", "self", "self_check" -> {
                        val focus = args.getOrNull(1)
                        val res = CapabilityRegistry.invoke(
                            "diag.self_check",
                            if (focus != null) mapOf("focus_path" to focus) else emptyMap(),
                            cliCtx
                        )
                        if (!res.ok) fail(res.errorMessage ?: res.summary)
                        else {
                            val d = res.data
                            val tone = if (d["healthy"] == true) TerminalLineTone.SUCCESS else TerminalLineTone.WARN
                            out.add(TerminalOutputLine(nextId(), res.summary, tone))
                            @Suppress("UNCHECKED_CAST")
                            val findings = (d["findings"] as? List<Map<String, Any?>>).orEmpty()
                            findings.take(10).forEach { f ->
                                out.add(TerminalOutputLine(nextId(), "  [${f["layer"]}/${f["severity"]}] ${f["component"]}: ${f["summary"]}", TerminalLineTone.WARN))
                            }
                        }
                    }
                    "isolate" -> {
                        val symptom = args.drop(1).joinToString(" ").ifBlank { null }
                        val res = CapabilityRegistry.invoke(
                            "diag.isolate",
                            buildMap { if (symptom != null) put("symptom", symptom) },
                            cliCtx
                        )
                        if (!res.ok) fail(res.errorMessage ?: res.summary)
                        else {
                            val d = res.data
                            out.add(TerminalOutputLine(nextId(), res.summary, TerminalLineTone.INFO))
                            out.add(TerminalOutputLine(nextId(), "  Root cause: ${d["root_cause"]}"))
                            val blast = (d["blast_radius"] as? List<*>).orEmpty()
                            if (blast.isNotEmpty()) {
                                out.add(TerminalOutputLine(nextId(), "  Blast radius: ${blast.joinToString(", ")}"))
                            }
                        }
                    }
                    "repair" -> {
                        val target = args.getOrNull(1)
                        val res = CapabilityRegistry.invoke(
                            "diag.repair",
                            buildMap {
                                if (target != null) put("target_path", target)
                                put("include_code_repairs", true)
                            },
                            cliCtx
                        )
                        if (!res.ok) fail(res.errorMessage ?: res.summary)
                        else {
                            val tone = if (res.data["ok"] == true) TerminalLineTone.SUCCESS else TerminalLineTone.WARN
                            out.add(TerminalOutputLine(nextId(), res.summary, tone))
                        }
                    }
                    else -> {
                        val res = CapabilityRegistry.invoke("diag.status", emptyMap(), cliCtx)
                        if (!res.ok) {
                            fail(res.errorMessage ?: res.summary)
                        } else {
                            val d = res.data
                            out.add(TerminalOutputLine(nextId(), res.summary, if (d["healthy"] == true) TerminalLineTone.SUCCESS else TerminalLineTone.ERROR))
                            out.add(TerminalOutputLine(nextId(), "  Corrupt=${d["corrupt_files"]} · Tmp=${d["orphan_temp_files"]} · Sandboxes=${d["orphan_sandbox_dirs"]} · IPC Dead=${d["ipc_dead_letters"]} · Crashes=${d["crash_breadcrumbs"]}"))
                            val issues = (d["issues"] as? List<*>) ?: emptyList<Any?>()
                            issues.forEach { issue ->
                                out.add(TerminalOutputLine(nextId(), "  ! $issue", TerminalLineTone.ERROR))
                            }
                        }
                    }
                }
            }
            "code" -> {
                val bridge = capabilityBridge ?: buildStandaloneBridge(state, snapshot, overlay, actions)
                val cliCtx = CapabilityInvocationContext(CapabilityChannel.CLI, bridge)
                when (val sub = args.firstOrNull()?.lowercase() ?: "analyze") {
                    "analyze", "check", "lint" -> {
                        val target = args.getOrNull(1) ?: "/"
                        val res = CapabilityRegistry.invoke("code.analyze", mapOf("path" to target, "include_symbols" to true), cliCtx)
                        if (!res.ok) fail(res.errorMessage ?: res.summary)
                        else {
                            val tone = if (res.data["overall_healthy"] == true) TerminalLineTone.SUCCESS else TerminalLineTone.WARN
                            out.add(TerminalOutputLine(nextId(), res.summary, tone))
                        }
                    }
                    "test", "eval" -> {
                        val target = args.getOrNull(1)
                        val rest = args.drop(1).joinToString(" ")
                        val evalArgs = if (!target.isNullOrBlank() && bridge.resolveNode(target) != null) {
                            mapOf("target_path" to target)
                        } else {
                            mapOf("script" to rest.ifBlank { "test('cli_sanity', () => { expect(1 + 1).toBe(2); });" })
                        }
                        val res = CapabilityRegistry.invoke("code.eval_test", evalArgs, cliCtx)
                        if (!res.ok) fail(res.errorMessage ?: res.summary)
                        else {
                            val passed = res.data["passed"] == true
                            out.add(TerminalOutputLine(nextId(), res.summary, if (passed) TerminalLineTone.SUCCESS else TerminalLineTone.ERROR))
                        }
                    }
                    "format" -> {
                        val target = args.getOrNull(1) ?: "/"
                        val res = CapabilityRegistry.invoke("code.refactor", mapOf("action" to "format_code", "path" to target), cliCtx)
                        if (!res.ok) fail(res.errorMessage ?: res.summary)
                        else out.add(TerminalOutputLine(nextId(), res.summary, TerminalLineTone.SUCCESS))
                    }
                    "repair" -> {
                        val target = args.getOrNull(1)
                        val res = CapabilityRegistry.invoke(
                            "diag.repair",
                            buildMap {
                                if (target != null) put("target_path", target)
                                put("include_code_repairs", true)
                            },
                            cliCtx
                        )
                        if (!res.ok) fail(res.errorMessage ?: res.summary)
                        else out.add(TerminalOutputLine(nextId(), res.summary, TerminalLineTone.SUCCESS))
                    }
                    else -> fail("Usage: code [analyze [path] | test <file|expr> | format [path] | repair [path]]")
                }
            }
            "recover" -> {
                val bridge = capabilityBridge ?: buildStandaloneBridge(state, snapshot, overlay, actions)
                val cliCtx = CapabilityInvocationContext(CapabilityChannel.CLI, bridge)
                val res = CapabilityRegistry.invoke("diag.recover", emptyMap(), cliCtx)
                if (!res.ok) {
                    fail(res.errorMessage ?: res.summary)
                } else {
                    out.add(TerminalOutputLine(nextId(), res.summary, TerminalLineTone.SUCCESS))
                }
            }
            "device" -> {
                val bridge = capabilityBridge ?: buildStandaloneBridge(state, snapshot, overlay, actions)
                val cliCtx = CapabilityInvocationContext(CapabilityChannel.CLI, bridge)
                val sub = args.firstOrNull()?.lowercase() ?: "state"
                when (sub) {
                    "state", "status" -> {
                        val res = CapabilityRegistry.invoke("device.state", emptyMap(), cliCtx)
                        if (!res.ok) fail(res.errorMessage ?: res.summary)
                        else {
                            val d = res.data
                            out.add(TerminalOutputLine(nextId(), res.summary, TerminalLineTone.INFO))
                            out.add(TerminalOutputLine(nextId(), "  Foreground=${d["is_app_in_foreground"]} · Ringer=${d["ringer_mode"]} · TTS=${d["tts_ready"]} · Clips=${d["clipboard_char_count"]}ch"))
                        }
                    }
                    "clip", "clipboard" -> {
                        val op = args.getOrNull(1)?.lowercase() ?: "read"
                        val text = if (op == "write") args.drop(2).joinToString(" ") else ""
                        val res = CapabilityRegistry.invoke(
                            "device.clipboard",
                            mapOf("action" to op, "text" to text),
                            cliCtx
                        )
                        if (!res.ok) fail(res.errorMessage ?: res.summary)
                        else {
                            out.add(TerminalOutputLine(nextId(), res.summary, TerminalLineTone.SUCCESS))
                            val readTxt = res.data["text"] as? String
                            if (op == "read" && !readTxt.isNullOrEmpty()) {
                                out.add(TerminalOutputLine(nextId(), "  $readTxt"))
                            }
                        }
                    }
                    "notify" -> {
                        val rest = args.drop(1).joinToString(" ")
                        val (title, msg) = if (rest.contains("|")) {
                            rest.substringBefore("|").trim() to rest.substringAfter("|").trim()
                        } else {
                            "Luna Alert" to rest.ifBlank { "Notification from Terminal" }
                        }
                        val res = CapabilityRegistry.invoke(
                            "device.notify",
                            mapOf("title" to title.ifBlank { "Luna Alert" }, "message" to msg.ifBlank { "Ready" }, "priority" to "high"),
                            cliCtx
                        )
                        if (!res.ok) fail(res.errorMessage ?: res.summary)
                        else out.add(TerminalOutputLine(nextId(), res.summary, TerminalLineTone.SUCCESS))
                    }
                    "vol", "volume" -> {
                        val pct = args.getOrNull(1)?.toIntOrNull()
                        if (pct == null) {
                            fail("usage: device vol <0..100> [music|alarm|ring|notification]")
                        } else {
                            val stream = args.getOrNull(2) ?: "music"
                            val res = CapabilityRegistry.invoke(
                                "device.audio",
                                mapOf("action" to "set_volume", "stream" to stream, "volume_pct" to pct),
                                cliCtx
                            )
                            if (!res.ok) fail(res.errorMessage ?: res.summary)
                            else out.add(TerminalOutputLine(nextId(), res.summary, TerminalLineTone.SUCCESS))
                        }
                    }
                    "speak", "say" -> {
                        val txt = args.drop(1).joinToString(" ")
                        val res = CapabilityRegistry.invoke(
                            "device.audio",
                            mapOf("action" to "speak", "speak_text" to txt),
                            cliCtx
                        )
                        if (!res.ok) fail(res.errorMessage ?: res.summary)
                        else out.add(TerminalOutputLine(nextId(), res.summary, TerminalLineTone.SUCCESS))
                    }
                    "audio" -> {
                        val res = CapabilityRegistry.invoke("device.audio", mapOf("action" to "status"), cliCtx)
                        if (!res.ok) fail(res.errorMessage ?: res.summary)
                        else out.add(TerminalOutputLine(nextId(), res.summary, TerminalLineTone.INFO))
                    }
                    "open" -> {
                        val target = args.getOrNull(1)?.lowercase()
                        val value = args.getOrNull(2).orEmpty()
                        val title = args.drop(3).joinToString(" ")
                        if (target.isNullOrBlank()) {
                            fail("usage: device open <url|settings|dial|sms|share> <value> [title]")
                        } else {
                            val res = CapabilityRegistry.invoke(
                                "device.open",
                                mapOf("target" to target, "value" to value, "title" to title),
                                cliCtx
                            )
                            if (!res.ok) fail(res.errorMessage ?: res.summary)
                            else out.add(TerminalOutputLine(nextId(), res.summary, TerminalLineTone.SUCCESS))
                        }
                    }
                    else -> fail("usage: device [state|clip <read|write>|notify <t|m>|vol <pct>|speak <text>|audio|open <target> <val>]")
                }
            }
            "order" -> {
                val bridge = capabilityBridge ?: buildStandaloneBridge(state, snapshot, overlay, actions)
                val cliCtx = CapabilityInvocationContext(CapabilityChannel.CLI, bridge)
                val sub = args.firstOrNull()?.lowercase() ?: "list"
                when (sub) {
                    "submit" -> {
                        val tokens = args.drop(1)
                        val preAuth = tokens.any { it == "--preauth" || it == "--allow-external" }
                        val speak = tokens.any { it == "--speak" }
                        val prompt = tokens.filterNot { it == "--preauth" || it == "--allow-external" || it == "--speak" }.joinToString(" ").trim()
                        if (prompt.isEmpty()) {
                            fail("usage: order submit [--preauth] [--speak] <prompt>")
                        } else {
                            val res = CapabilityRegistry.invoke(
                                "order.submit",
                                mapOf(
                                    "prompt" to prompt,
                                    "source" to "cli",
                                    "pre_authorized" to preAuth,
                                    "notify_on_complete" to true,
                                    "speak_on_complete" to speak
                                ),
                                cliCtx
                            )
                            if (!res.ok) fail(res.errorMessage ?: res.summary)
                            else out.add(TerminalOutputLine(nextId(), res.summary, TerminalLineTone.SUCCESS))
                        }
                    }
                    "list", "ls" -> {
                        val statusFilter = args.getOrNull(1)
                        val res = CapabilityRegistry.invoke(
                            "order.list",
                            if (statusFilter.isNullOrBlank()) emptyMap() else mapOf("status" to statusFilter),
                            cliCtx
                        )
                        if (!res.ok) fail(res.errorMessage ?: res.summary)
                        else {
                            out.add(TerminalOutputLine(nextId(), res.summary, TerminalLineTone.INFO))
                            val orders = (res.data["orders"] as? List<*>) ?: emptyList<Any?>()
                            orders.take(15).forEach { raw ->
                                val o = raw as? Map<*, *> ?: return@forEach
                                out.add(
                                    TerminalOutputLine(
                                        nextId(),
                                        "  ${o["order_id"]}  [${o["status"]}]  r=${o["round"]}/${o["max_rounds"]}  ${(o["prompt"] as? String)?.take(50).orEmpty()}",
                                        TerminalLineTone.NORMAL
                                    )
                                )
                            }
                        }
                    }
                    "approve", "cancel", "retry" -> {
                        val oid = args.getOrNull(1)
                        if (oid.isNullOrBlank()) {
                            fail("usage: order $sub <order_id>")
                        } else {
                            val res = CapabilityRegistry.invoke(
                                "order.control",
                                mapOf("order_id" to oid, "action" to sub),
                                cliCtx
                            )
                            if (!res.ok) fail(res.errorMessage ?: res.summary)
                            else out.add(TerminalOutputLine(nextId(), res.summary, TerminalLineTone.SUCCESS))
                        }
                    }
                    "run" -> {
                        val res = CapabilityRegistry.invoke(
                            "order.control",
                            mapOf("action" to "run_pending"),
                            cliCtx
                        )
                        if (!res.ok) fail(res.errorMessage ?: res.summary)
                        else out.add(TerminalOutputLine(nextId(), res.summary, TerminalLineTone.SUCCESS))
                    }
                    else -> fail("usage: order [submit <prompt>|list [status]|approve <id>|cancel <id>|retry <id>|run]")
                }
            }
            "ext", "lsusb", "lsblk", "df", "mount" -> {
                val bridge = capabilityBridge ?: buildStandaloneBridge(nextState, snapshot, overlay, actions)
                TerminalAdvancedCommands.handleExternalCommand(cmd, args, bridge, out, ::nextId, ::fail)
            }
            "jq" -> {
                val bridge = capabilityBridge ?: buildStandaloneBridge(nextState, snapshot, overlay, actions)
                TerminalAdvancedCommands.handleJq(
                    args = args,
                    stdin = stdin,
                    readSource = { readSourceAny(it, nextState, overlay, bridge) },
                    out = out,
                    nextId = ::nextId,
                    fail = ::fail
                )
            }
            "sed" -> {
                val bridge = capabilityBridge ?: buildStandaloneBridge(nextState, snapshot, overlay, actions)
                TerminalAdvancedCommands.handleSed(
                    args = args,
                    stdin = stdin,
                    readSource = { readSourceAny(it, nextState, overlay, bridge) },
                    writeTarget = { target, content -> writeWorkspaceFile(target, content, nextState, overlay, bridge) },
                    out = out,
                    nextId = ::nextId,
                    fail = ::fail
                )
            }
            "awk" -> {
                val bridge = capabilityBridge ?: buildStandaloneBridge(nextState, snapshot, overlay, actions)
                TerminalAdvancedCommands.handleAwk(
                    args = args,
                    stdin = stdin,
                    readSource = { readSourceAny(it, nextState, overlay, bridge) },
                    out = out,
                    nextId = ::nextId,
                    fail = ::fail
                )
            }
            "cut", "tr" -> {
                val bridge = capabilityBridge ?: buildStandaloneBridge(nextState, snapshot, overlay, actions)
                TerminalAdvancedCommands.handleCutOrTr(
                    cmd = cmd,
                    args = args,
                    stdin = stdin,
                    readSource = { readSourceAny(it, nextState, overlay, bridge) },
                    out = out,
                    nextId = ::nextId,
                    fail = ::fail
                )
            }
            "diff" -> {
                val bridge = capabilityBridge ?: buildStandaloneBridge(nextState, snapshot, overlay, actions)
                TerminalAdvancedCommands.handleDiff(
                    args = args,
                    readSource = { readSourceAny(it, nextState, overlay, bridge) },
                    out = out,
                    nextId = ::nextId,
                    fail = ::fail
                )
            }
            "xxd", "hexdump", "sha256sum", "md5sum", "base64" -> {
                val bridge = capabilityBridge ?: buildStandaloneBridge(nextState, snapshot, overlay, actions)
                TerminalAdvancedCommands.handleHexDigestBase64(
                    cmd = cmd,
                    args = args,
                    stdin = stdin,
                    readSource = { readSourceAny(it, nextState, overlay, bridge) },
                    bridge = bridge,
                    out = out,
                    nextId = ::nextId,
                    fail = ::fail
                )
            }
            "tee" -> {
                val append = "-a" in args
                val files = args.filterNot { it.startsWith("-") }
                val payload = stdin?.joinToString("\n") ?: ""
                stdin?.forEach { out.add(TerminalOutputLine(nextId(), it)) }
                if (files.isNotEmpty()) {
                    val bridge = capabilityBridge ?: buildStandaloneBridge(nextState, snapshot, overlay, actions)
                    val cliCtx = CapabilityInvocationContext(CapabilityChannel.CLI, bridge)
                    for (f in files) {
                        val rel = resolvePathFromCwd(nextState.cwdFolderId, f, overlay)
                        val writeRes = CapabilityRegistry.invoke(
                            "fs.write_file",
                            mapOf("path" to rel, "content" to payload, "create_if_missing" to true, "overwrite" to true, "append" to append),
                            cliCtx
                        )
                        if (writeRes.ok) {
                            val existing = overlay.resolveNode(nextState.cwdFolderId, f)
                            val updatedText = if (append && existing != null) {
                                val prev = overlay.readText(existing)
                                if (prev.isEmpty()) payload else "$prev\n$payload"
                            } else payload
                            if (existing != null) {
                                overlay.writeFile(existing.id, existing, updatedText, inferLang(existing.name))
                            } else {
                                val cleanName = f.substringAfterLast('/')
                                val t = inferNodeType(cleanName)
                                val l = inferLang(cleanName)
                                val synthetic = bridge.resolveNode(rel) ?: LumenNode(
                                    id = "vfs_${nextId()}",
                                    kind = "file",
                                    type = t.wire,
                                    name = cleanName,
                                    parent = nextState.cwdFolderId,
                                    content = contentMapForText(t, updatedText, l)
                                )
                                overlay.addNode(synthetic, updatedText)
                            }
                        } else {
                            fail(writeRes.errorMessage ?: "tee: cannot write '$f'")
                        }
                    }
                }
            }
            "xargs" -> {
                val subCmd = if (args.isEmpty()) listOf("echo") else args
                val items = stdin.orEmpty().flatMap { line ->
                    line.trim().split(Regex("""\s+""")).filter { it.isNotEmpty() }
                }
                if (items.isNotEmpty()) {
                    val combined = if ("{}" in subCmd) {
                        for (it in items) {
                            val invoked = subCmd.map { tok -> if (tok == "{}") it else tok }
                            val res = runStage(invoked, null, nextState, snapshot, overlay, actions, capabilityBridge, out)
                            nextState = res.first
                            if (res.second) err = true
                        }
                        null
                    } else {
                        subCmd + items
                    }
                    if (combined != null) {
                        val res = runStage(combined, null, nextState, snapshot, overlay, actions, capabilityBridge, out)
                        nextState = res.first
                        if (res.second) err = true
                    }
                }
            }
            "alias" -> {
                val raw = args.joinToString(" ").trim()
                if (raw.isEmpty()) {
                    if (nextState.aliases.isEmpty()) {
                        out.add(TerminalOutputLine(nextId(), "(no aliases defined)"))
                    } else {
                        nextState.aliases.toSortedMap().forEach { (k, v) ->
                            out.add(TerminalOutputLine(nextId(), "alias $k='$v'", TerminalLineTone.INFO))
                        }
                    }
                } else {
                    val eq = raw.indexOf('=')
                    if (eq <= 0) {
                        val hit = nextState.aliases[raw]
                        if (hit == null) fail("alias: $raw: not found")
                        else out.add(TerminalOutputLine(nextId(), "alias $raw='$hit'", TerminalLineTone.INFO))
                    } else {
                        val name = raw.substring(0, eq).trim()
                        val body = raw.substring(eq + 1).trim().removeSurrounding("'").removeSurrounding("\"")
                        nextState = nextState.copy(aliases = nextState.aliases + (name to body))
                        out.add(TerminalOutputLine(nextId(), "alias $name='$body'", TerminalLineTone.SUCCESS))
                    }
                }
            }
            "unalias" -> {
                val name = args.firstOrNull().orEmpty()
                if (name.isBlank()) fail("usage: unalias <name>")
                else if (!nextState.aliases.containsKey(name)) fail("unalias: $name: not found")
                else {
                    nextState = nextState.copy(aliases = nextState.aliases - name)
                    out.add(TerminalOutputLine(nextId(), "Removed alias '$name'", TerminalLineTone.WARN))
                }
            }
            "macro" -> {
                val sub = args.firstOrNull()?.lowercase() ?: "list"
                val bridgeForMacros = capabilityBridge ?: buildStandaloneBridge(state, snapshot, overlay, actions)
                val pluginMacros = (bridgeForMacros.pluginList()["active_macros"] as? Map<*, *>)
                    ?.entries
                    ?.mapNotNull { (k, v) ->
                        val ks = k?.toString()?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                        val vs = v?.toString()?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                        ks to vs
                    }
                    ?.toMap()
                    .orEmpty()
                when (sub) {
                    "list", "ls" -> {
                        val merged = pluginMacros + nextState.macros
                        if (merged.isEmpty()) out.add(TerminalOutputLine(nextId(), "(no saved macros — use 'macro save <name> <commands>')"))
                        else merged.toSortedMap().forEach { (k, v) ->
                            val origin = if (nextState.macros.containsKey(k)) "" else " [plugin]"
                            out.add(TerminalOutputLine(nextId(), "  $k => $v$origin", TerminalLineTone.INFO))
                        }
                    }
                    "save", "set" -> {
                        val name = args.getOrNull(1).orEmpty()
                        val body = args.drop(2).joinToString(" ").trim().removeSurrounding("\"").removeSurrounding("'")
                        if (name.isBlank() || body.isBlank()) fail("usage: macro save <name> <command pipeline>")
                        else {
                            nextState = nextState.copy(macros = nextState.macros + (name to body))
                            out.add(TerminalOutputLine(nextId(), "Saved macro '$name': $body", TerminalLineTone.SUCCESS))
                        }
                    }
                    "rm", "delete" -> {
                        val name = args.getOrNull(1).orEmpty()
                        nextState = nextState.copy(macros = nextState.macros - name)
                        out.add(TerminalOutputLine(nextId(), "Removed macro '$name'", TerminalLineTone.WARN))
                    }
                    "run" -> {
                        val name = args.getOrNull(1).orEmpty()
                        val body = nextState.macros[name] ?: pluginMacros[name]
                        if (body == null) fail("macro: '$name' not found")
                        else {
                            out.add(TerminalOutputLine(nextId(), "Running macro '$name': $body", TerminalLineTone.INFO))
                            val mRes = executeCompoundOrPipeline(body, nextState, snapshot, overlay, actions, capabilityBridge, 1)
                            nextState = mRes.state
                            if (mRes.failed) err = true
                        }
                    }
                    else -> fail("usage: macro [list | save <name> <cmd> | run <name> | rm <name>]")
                }
            }
            "mark" -> {
                val name = args.firstOrNull().orEmpty().ifBlank { "default" }
                val pathLabel = cwdDisplayPath(nextState.cwdFolderId, overlay.allNodes())
                nextState = nextState.copy(bookmarks = nextState.bookmarks + (name to nextState.cwdFolderId))
                out.add(TerminalOutputLine(nextId(), "Bookmarked '$name' -> $pathLabel", TerminalLineTone.SUCCESS))
            }
            "jump" -> {
                val name = args.firstOrNull().orEmpty().ifBlank { "default" }
                val targetId = nextState.bookmarks[name]
                if (targetId == null) {
                    fail("jump: bookmark '$name' not set (use 'mark <name>')")
                } else {
                    val pathLabel = cwdDisplayPath(targetId, overlay.allNodes())
                    nextState = nextState.copy(previousFolderId = nextState.cwdFolderId, cwdFolderId = targetId)
                    out.add(TerminalOutputLine(nextId(), "Jumped to '$name' ($pathLabel)", TerminalLineTone.INFO))
                }
            }
            "edit", "code" -> {
                val target = args.firstOrNull()
                val node = if (target != null) overlay.resolveNode(nextState.cwdFolderId, target) else snapshot.activeCodeNode
                if (node == null) {
                    fail("$cmd: file not found (${target ?: "no active file"})")
                } else {
                    actions?.openNode(node)
                    out.add(TerminalOutputLine(nextId(), "Focused '${node.name}' in Code Editor", TerminalLineTone.SUCCESS))
                }
            }
            "test", "[" -> {
                val cleanArgs = if (cmd == "[" && args.lastOrNull() == "]") args.dropLast(1) else args
                val passed = evaluateShellTest(cleanArgs, nextState, overlay)
                if (!passed) err = true
            }
            "ui" -> {
                val bridge = capabilityBridge ?: buildStandaloneBridge(state, snapshot, overlay, actions)
                if (runUiCommand(args, bridge, out)) err = true
            }
            "media", "img" -> {
                val bridge = capabilityBridge ?: buildStandaloneBridge(state, snapshot, overlay, actions)
                if (runMediaCommand(args, bridge, out)) err = true
            }
            "plugin", "plugins" -> {
                val bridge = capabilityBridge ?: buildStandaloneBridge(state, snapshot, overlay, actions)
                if (runPluginCommand(args, bridge, out)) err = true
            }
            "remote" -> {
                val bridge = capabilityBridge ?: buildStandaloneBridge(state, snapshot, overlay, actions)
                if (runRemoteCommand(args, bridge, out)) err = true
            }
            "gh" -> {
                val bridge = capabilityBridge ?: buildStandaloneBridge(state, snapshot, overlay, actions)
                val (updatedState, failed) = runGhCommand(args, nextState, bridge, overlay, out, ::fail)
                nextState = updatedState
                if (failed) err = true
            }
            "fetch", "curl" -> {
                val bridge = capabilityBridge ?: buildStandaloneBridge(state, snapshot, overlay, actions)
                if (runFetchCommand(args, bridge, out, ::fail)) err = true
            }
            "scrape" -> {
                val bridge = capabilityBridge ?: buildStandaloneBridge(state, snapshot, overlay, actions)
                if (runScrapeCommand(args, bridge, out, ::fail)) err = true
            }
            "websearch" -> {
                val bridge = capabilityBridge ?: buildStandaloneBridge(state, snapshot, overlay, actions)
                if (runWebSearchCommand(args, bridge, out, ::fail)) err = true
            }
            "browse", "browser" -> {
                val bridge = capabilityBridge ?: buildStandaloneBridge(state, snapshot, overlay, actions)
                if (runBrowserCommand(args, bridge, out, ::fail)) err = true
            }
            else -> {
                fail("lsh: $cmd: command not found (type 'help' for available commands)")
            }
        }

        return nextState to err
    }

    private suspend fun runCoreShellCommand(
        cmd: String,
        args: List<String>,
        actions: TerminalWorkspaceActions?,
        bridge: CapabilityRuntimeBridge,
        out: MutableList<TerminalOutputLine>,
        fail: (String) -> Unit
    ): Boolean {
        var failed = false
        fun reportFail(msg: String) {
            failed = true
            fail(msg)
        }
        val sub = args.firstOrNull()?.lowercase()
        val rest = args.drop(1).joinToString(" ").trim()
        val prompt = args.joinToString(" ").trim()
        val cliCtx = CapabilityInvocationContext(CapabilityChannel.CLI, bridge)
        when {
            prompt.isBlank() -> {
                reportFail("$cmd: usage: $cmd [status | collect [query] | reason <goal> | run <objective> | resume [id] | explain [id] | <prompt>]")
            }
            sub == "status" -> {
                val res = CapabilityRegistry.invoke("core.agent_status", emptyMap(), cliCtx)
                if (!res.ok) reportFail(res.errorMessage ?: res.summary)
                else {
                    out.add(TerminalOutputLine(nextId(), res.summary, TerminalLineTone.INFO))
                    val agents = (res.data["agents"] as? List<*>).orEmpty().mapNotNull { it as? Map<*, *> }
                    agents.forEach { a ->
                        out.add(TerminalOutputLine(nextId(), "  [${a["role"]}] ${a["display_name"]} — ${a["specialty"]}"))
                    }
                }
            }
            sub == "collect" -> {
                val res = CapabilityRegistry.invoke("core.collect_resources", mapOf("query" to rest), cliCtx)
                if (!res.ok) reportFail(res.errorMessage ?: res.summary)
                else out.add(TerminalOutputLine(nextId(), res.summary, TerminalLineTone.SUCCESS))
            }
            sub == "reason" && rest.isNotBlank() -> {
                val res = CapabilityRegistry.invoke("core.reason", mapOf("goal" to rest), cliCtx)
                if (!res.ok) reportFail(res.errorMessage ?: res.summary)
                else {
                    out.add(TerminalOutputLine(nextId(), res.summary, TerminalLineTone.INFO))
                    val steps = (res.data["assignments"] as? List<*>).orEmpty().mapNotNull { it as? Map<*, *> }
                    steps.forEach { st ->
                        out.add(TerminalOutputLine(nextId(), "  ${st["step_index"]}. [${st["role"]}] ${st["capability_id"]} — ${st["rationale"]}"))
                    }
                }
            }
            sub == "run" && rest.isNotBlank() -> {
                val res = CapabilityRegistry.invoke("core.execute_objective", mapOf("objective" to rest), cliCtx)
                if (!res.ok) reportFail(res.errorMessage ?: res.summary)
                else out.add(TerminalOutputLine(nextId(), res.summary, TerminalLineTone.SUCCESS))
            }
            sub == "resume" -> {
                val argsMap = if (rest.isNotBlank()) mapOf("objective_id" to rest) else emptyMap()
                val res = CapabilityRegistry.invoke("core.resume_objective", argsMap, cliCtx)
                if (!res.ok) reportFail(res.errorMessage ?: res.summary)
                else {
                    val skipped = (res.data["skipped_completed_steps"] as? List<*>).orEmpty()
                    out.add(TerminalOutputLine(nextId(), "${res.summary} (skipped_completed=${skipped.joinToString()})", TerminalLineTone.SUCCESS))
                }
            }
            sub == "explain" -> {
                val argsMap = if (rest.isNotBlank()) mapOf("objective_id" to rest) else emptyMap()
                val res = CapabilityRegistry.invoke("core.explain", argsMap, cliCtx)
                if (!res.ok) reportFail(res.errorMessage ?: res.summary)
                else {
                    val text = (res.data["accountability_text"] as? String)?.ifBlank { null } ?: res.summary
                    text.lines().forEach { line ->
                        out.add(
                            TerminalOutputLine(
                                nextId(),
                                line,
                                if (line.startsWith("Luna Accountability")) TerminalLineTone.INFO else TerminalLineTone.NORMAL
                            )
                        )
                    }
                }
            }
            else -> {
                actions?.runCorePrompt(prompt)
                out.add(TerminalOutputLine(nextId(), "Dispatched to Luna: \"$prompt\"", TerminalLineTone.SUCCESS))
            }
        }
        return failed
    }

    private suspend fun runSnapshotShellCommand(
        args: List<String>,
        bridge: CapabilityRuntimeBridge,
        out: MutableList<TerminalOutputLine>,
        fail: (String) -> Unit
    ): Boolean {
        var failed = false
        fun reportFail(msg: String) {
            failed = true
            fail(msg)
        }
        val cliCtx = CapabilityInvocationContext(CapabilityChannel.CLI, bridge)
        val sub = args.firstOrNull()?.lowercase() ?: "list"
        when (sub) {
            "create" -> {
                val label = args.drop(1).joinToString(" ").ifBlank { "terminal" }
                val res = CapabilityRegistry.invoke(
                    "workspace.snapshot_create",
                    mapOf("label" to label),
                    cliCtx
                )
                if (!res.ok) {
                    reportFail(res.errorMessage ?: res.summary)
                } else {
                    out.add(
                        TerminalOutputLine(
                            nextId(),
                            "Created ${res.data["snapshot_id"]} (${res.data["file_count"]} files, ${res.data["total_bytes"]}B, sha256:${res.data["root_hash"]?.toString()?.take(12)})",
                            TerminalLineTone.SUCCESS
                        )
                    )
                }
            }
            "list" -> {
                val res = CapabilityRegistry.invoke("workspace.snapshot_list", mapOf("limit" to 20), cliCtx)
                val snaps = bridge.listWorkspaceSnapshots(20)
                if (!res.ok) {
                    reportFail(res.errorMessage ?: res.summary)
                } else if (snaps.isEmpty()) {
                    out.add(TerminalOutputLine(nextId(), "(no snapshots captured yet — run 'snapshot create')", TerminalLineTone.INFO))
                } else {
                    snaps.forEach { s ->
                        out.add(
                            TerminalOutputLine(
                                nextId(),
                                "${s.snapshotId}  files=${s.files.size}  ${s.totalBytes}B  branch=${s.branch}  sha=${s.rootHash.take(10)}  ${s.label}",
                                TerminalLineTone.NORMAL
                            )
                        )
                    }
                }
            }
            "diff" -> {
                val fromId = args.getOrNull(1)
                val toId = args.getOrNull(2)
                if (fromId.isNullOrBlank()) {
                    reportFail("snapshot diff: usage: snapshot diff <from_snapshot_id> [to_snapshot_id]")
                } else {
                    val diffArgs = buildMap<String, Any?> {
                        put("from_snapshot_id", fromId)
                        if (!toId.isNullOrBlank()) put("to_snapshot_id", toId)
                    }
                    val res = CapabilityRegistry.invoke("workspace.snapshot_diff", diffArgs, cliCtx)
                    val d = bridge.diffWorkspaceSnapshot(fromId, toId)
                    if (!res.ok || d == null) {
                        reportFail(res.errorMessage ?: "snapshot diff: snapshot not found")
                    } else {
                        out.add(TerminalOutputLine(nextId(), "Diff ${d.fromSnapshotId} -> ${d.toTarget}:", TerminalLineTone.INFO))
                        d.added.forEach { out.add(TerminalOutputLine(nextId(), "+ $it", TerminalLineTone.DIFF_ADD)) }
                        d.modified.forEach { out.add(TerminalOutputLine(nextId(), "~ $it", TerminalLineTone.WARN)) }
                        d.deleted.forEach { out.add(TerminalOutputLine(nextId(), "- $it", TerminalLineTone.DIFF_DEL)) }
                        if (d.added.isEmpty() && d.modified.isEmpty() && d.deleted.isEmpty()) {
                            out.add(TerminalOutputLine(nextId(), "No changes (${d.unchangedCount} files identical)", TerminalLineTone.NORMAL))
                        }
                    }
                }
            }
            "restore" -> {
                val id = args.getOrNull(1)
                if (id.isNullOrBlank()) {
                    reportFail("snapshot restore: usage: snapshot restore <snapshot_id>")
                } else {
                    val res = CapabilityRegistry.invoke(
                        "workspace.snapshot_restore",
                        mapOf("snapshot_id" to id, "confirm" to true),
                        cliCtx
                    )
                    if (!res.ok) {
                        reportFail(res.errorMessage ?: "snapshot restore: snapshot '$id' not found")
                    } else {
                        out.add(
                            TerminalOutputLine(
                                nextId(),
                                "Restored ${res.data["snapshot_id"]} (${res.data["restored_files"]} files, ${res.data["trashed_extras"]} archived -> ${res.data["post_snapshot_id"]})",
                                TerminalLineTone.SUCCESS
                            )
                        )
                    }
                }
            }
            else -> reportFail("snapshot: unknown subcommand '$sub' (use create | list | diff | restore)")
        }
        return failed
    }

    private suspend fun runBgShellCommand(
        args: List<String>,
        bridge: CapabilityRuntimeBridge,
        out: MutableList<TerminalOutputLine>,
        fail: (String) -> Unit
    ): Boolean {
        var failed = false
        fun reportFail(msg: String) {
            failed = true
            fail(msg)
        }
        val cliCtx = CapabilityInvocationContext(CapabilityChannel.CLI, bridge)
        val sub = args.firstOrNull()?.lowercase() ?: "status"
        when (sub) {
            "status", "list" -> {
                val res = CapabilityRegistry.invoke("bg.list", emptyMap(), cliCtx)
                val data = res.data
                val enabled = data["enabled"] as? Boolean ?: false
                val daemon = data["daemon_running"] as? Boolean ?: false
                val interval = data["interval_minutes"] ?: 15
                val summary = data["last_sweep_summary"]?.toString()?.ifBlank { "No sweeps executed yet" } ?: ""
                out.add(TerminalOutputLine(nextId(), "Background OS: ${if (enabled) "ACTIVE" else "IDLE"} | daemon=${if (daemon) "RUNNING" else "OFF"} | interval=${interval}m", TerminalLineTone.INFO))
                if (summary.isNotBlank()) out.add(TerminalOutputLine(nextId(), "Last sweep: $summary", TerminalLineTone.NORMAL))
                val jobs = (data["jobs"] as? List<*>).orEmpty()
                if (jobs.isEmpty()) {
                    out.add(TerminalOutputLine(nextId(), "Scheduled jobs: (none)", TerminalLineTone.NORMAL))
                } else {
                    jobs.forEach { raw ->
                        val j = raw as? Map<*, *> ?: return@forEach
                        out.add(TerminalOutputLine(nextId(), "  [${j["id"]}] ${j["capability"]} every ${j["interval_minutes"]}m (${j["label"]}) runs=${j["run_count"]}", TerminalLineTone.NORMAL))
                    }
                }
            }
            "start", "on", "enable" -> {
                val res = CapabilityRegistry.invoke("bg.control", mapOf("action" to "enable_persistent"), cliCtx)
                if (!res.ok) reportFail(res.errorMessage ?: res.summary)
                else out.add(TerminalOutputLine(nextId(), res.summary, TerminalLineTone.SUCCESS))
            }
            "stop", "off", "disable" -> {
                val res = CapabilityRegistry.invoke("bg.control", mapOf("action" to "disable_persistent"), cliCtx)
                if (!res.ok) reportFail(res.errorMessage ?: res.summary)
                else out.add(TerminalOutputLine(nextId(), res.summary, TerminalLineTone.WARN))
            }
            "daemon" -> {
                val mode = args.getOrNull(1)?.lowercase() ?: "on"
                val act = if (mode == "off" || mode == "stop") "stop_daemon" else "start_daemon"
                val res = CapabilityRegistry.invoke("bg.control", mapOf("action" to act), cliCtx)
                if (!res.ok) reportFail(res.errorMessage ?: res.summary)
                else out.add(TerminalOutputLine(nextId(), res.summary, TerminalLineTone.SUCCESS))
            }
            "sweep", "now" -> {
                val res = CapabilityRegistry.invoke("bg.control", mapOf("action" to "run_sweep_now"), cliCtx)
                if (!res.ok) reportFail(res.errorMessage ?: res.summary)
                else out.add(TerminalOutputLine(nextId(), res.summary, TerminalLineTone.SUCCESS))
            }
            "schedule" -> {
                val cap = args.getOrNull(1)
                val interval = args.getOrNull(2)?.toIntOrNull() ?: 15
                if (cap.isNullOrBlank()) {
                    reportFail("bg schedule: usage: bg schedule <capability_id> [interval_minutes]")
                } else {
                    val res = CapabilityRegistry.invoke(
                        "bg.schedule",
                        mapOf("capability" to cap, "interval_minutes" to interval, "label" to "CLI: $cap"),
                        cliCtx
                    )
                    if (!res.ok) reportFail(res.errorMessage ?: res.summary)
                    else out.add(TerminalOutputLine(nextId(), res.summary, TerminalLineTone.SUCCESS))
                }
            }
            "cancel" -> {
                val jid = args.getOrNull(1)
                if (jid.isNullOrBlank()) {
                    reportFail("bg cancel: usage: bg cancel <job_id>")
                } else {
                    val res = CapabilityRegistry.invoke("bg.control", mapOf("action" to "cancel_job", "job_id" to jid), cliCtx)
                    if (!res.ok) reportFail(res.errorMessage ?: res.summary)
                    else out.add(TerminalOutputLine(nextId(), res.summary, TerminalLineTone.WARN))
                }
            }
            else -> reportFail("bg: unknown subcommand '$sub' (use status|start|stop|daemon on|off|sweep|schedule|cancel)")
        }
        return failed
    }

    private suspend fun runUiCommand(
        args: List<String>,
        bridge: CapabilityRuntimeBridge,
        out: MutableList<TerminalOutputLine>
    ): Boolean {
        val cliCtx = CapabilityInvocationContext(CapabilityChannel.CLI, bridge)
        val sub = args.firstOrNull()?.lowercase() ?: "inspect"
        val arg1 = args.getOrNull(1)?.lowercase()
        var err = false
        fun fail(msg: String) {
            err = true
            out.add(TerminalOutputLine(nextId(), msg, TerminalLineTone.ERROR))
        }
        when (sub) {
            "inspect", "status" -> {
                val res = CapabilityRegistry.invoke("ui.inspect", emptyMap(), cliCtx)
                if (!res.ok) fail(res.errorMessage ?: res.summary)
                else {
                    val d = res.data
                    out.add(TerminalOutputLine(nextId(), res.summary, TerminalLineTone.INFO))
                    out.add(TerminalOutputLine(nextId(), "  space=${d["active_space"]} file=${d["active_file"] ?: "-"} ring=${d["ring_mode"]} inspector=${d["capabilities_inspector_open"]}(${d["inspector_tab"] ?: "-"})"))
                }
            }
            "space", "tab" -> {
                val sp = arg1
                if (sp.isNullOrBlank()) fail("usage: ui space <home|files|docs|sheets|slides|media|mail|code>")
                else {
                    val res = CapabilityRegistry.invoke("ui.control", mapOf("action" to "navigate_space", "space" to sp), cliCtx)
                    if (!res.ok) fail(res.errorMessage ?: res.summary)
                    else out.add(TerminalOutputLine(nextId(), res.summary, TerminalLineTone.SUCCESS))
                }
            }
            "ring" -> {
                val action = if (arg1 == "close" || arg1 == "off") "close_ring" else "open_ring"
                val ringMode = if (arg1 in listOf("spaces", "create", "core")) arg1!! else "spaces"
                val res = CapabilityRegistry.invoke("ui.control", mapOf("action" to action, "ring_mode" to ringMode), cliCtx)
                if (!res.ok) fail(res.errorMessage ?: res.summary)
                else out.add(TerminalOutputLine(nextId(), res.summary, TerminalLineTone.SUCCESS))
            }
            "palette" -> {
                val action = if (arg1 == "close" || arg1 == "off") "close_palette" else "open_palette"
                val res = CapabilityRegistry.invoke("ui.control", mapOf("action" to action), cliCtx)
                if (!res.ok) fail(res.errorMessage ?: res.summary)
                else out.add(TerminalOutputLine(nextId(), res.summary, TerminalLineTone.SUCCESS))
            }
            "tray" -> {
                val action = if (arg1 == "close" || arg1 == "off") "close_tray" else "open_tray"
                val res = CapabilityRegistry.invoke("ui.control", mapOf("action" to action), cliCtx)
                if (!res.ok) fail(res.errorMessage ?: res.summary)
                else out.add(TerminalOutputLine(nextId(), res.summary, TerminalLineTone.SUCCESS))
            }
            "settings" -> {
                val action = if (arg1 == "close" || arg1 == "off") "close_settings" else "open_settings"
                val res = CapabilityRegistry.invoke("ui.control", mapOf("action" to action), cliCtx)
                if (!res.ok) fail(res.errorMessage ?: res.summary)
                else out.add(TerminalOutputLine(nextId(), res.summary, TerminalLineTone.SUCCESS))
            }
            "inspector" -> {
                val closing = arg1 == "close" || arg1 == "off"
                val tabArg = if (!closing) (if (arg1 == "open" || arg1 == "on") args.getOrNull(2) else args.getOrNull(1)) else null
                val uiArgs = buildMap<String, Any?> {
                    put("action", if (closing) "close_inspector" else "open_inspector")
                    if (!tabArg.isNullOrBlank()) put("message", tabArg.uppercase())
                }
                val res = CapabilityRegistry.invoke("ui.control", uiArgs, cliCtx)
                if (!res.ok) fail(res.errorMessage ?: res.summary)
                else out.add(TerminalOutputLine(nextId(), res.summary, TerminalLineTone.SUCCESS))
            }
            "theme" -> {
                val dark = arg1 != "light"
                val res = CapabilityRegistry.invoke("ui.control", mapOf("action" to "set_theme", "enabled" to dark), cliCtx)
                if (!res.ok) fail(res.errorMessage ?: res.summary)
                else out.add(TerminalOutputLine(nextId(), res.summary, TerminalLineTone.SUCCESS))
            }
            "focus" -> {
                val enabled = arg1 != "off" && arg1 != "false"
                val res = CapabilityRegistry.invoke("ui.control", mapOf("action" to "set_focus_mode", "enabled" to enabled), cliCtx)
                if (!res.ok) fail(res.errorMessage ?: res.summary)
                else out.add(TerminalOutputLine(nextId(), res.summary, TerminalLineTone.SUCCESS))
            }
            "lite" -> {
                val enabled = arg1 != "off" && arg1 != "false"
                val res = CapabilityRegistry.invoke("ui.control", mapOf("action" to "set_lite_mode", "enabled" to enabled), cliCtx)
                if (!res.ok) fail(res.errorMessage ?: res.summary)
                else out.add(TerminalOutputLine(nextId(), res.summary, TerminalLineTone.SUCCESS))
            }
            "desktop" -> {
                val enabled = arg1 != "off" && arg1 != "false"
                val res = CapabilityRegistry.invoke("ui.control", mapOf("action" to "set_desktop_preview", "enabled" to enabled), cliCtx)
                if (!res.ok) fail(res.errorMessage ?: res.summary)
                else out.add(TerminalOutputLine(nextId(), res.summary, TerminalLineTone.SUCCESS))
            }
            "toast" -> {
                val msg = args.drop(1).joinToString(" ").ifBlank { "Hello from Luna UI control" }
                val res = CapabilityRegistry.invoke("ui.control", mapOf("action" to "show_toast", "message" to msg), cliCtx)
                if (!res.ok) fail(res.errorMessage ?: res.summary)
                else out.add(TerminalOutputLine(nextId(), res.summary, TerminalLineTone.SUCCESS))
            }
            else -> fail("usage: ui [inspect|space <tab>|ring [spaces|create|core|close]|palette|tray|settings|inspector [tab]|theme [dark|light]|focus [on|off]|lite [on|off]|desktop [on|off]|toast <msg>]")
        }
        return err
    }

    private suspend fun runMediaCommand(
        args: List<String>,
        bridge: CapabilityRuntimeBridge,
        out: MutableList<TerminalOutputLine>
    ): Boolean {
        val cliCtx = CapabilityInvocationContext(CapabilityChannel.CLI, bridge)
        val sub = args.firstOrNull()?.lowercase() ?: "create"
        var err = false
        fun fail(msg: String) {
            err = true
            out.add(TerminalOutputLine(nextId(), msg, TerminalLineTone.ERROR))
        }
        when (sub) {
            "open" -> {
                val res = CapabilityRegistry.invoke("ui.control", mapOf("action" to "navigate_space", "space" to "media"), cliCtx)
                if (!res.ok) fail(res.errorMessage ?: res.summary)
                else out.add(TerminalOutputLine(nextId(), res.summary, TerminalLineTone.SUCCESS))
            }
            "create" -> {
                var style = "aurora"
                var prompt = ""
                val nameTokens = mutableListOf<String>()
                args.drop(1).forEach { tok ->
                    when {
                        tok.startsWith("--style=") -> style = tok.substringAfter("--style=").ifBlank { "aurora" }
                        tok.startsWith("--prompt=") -> prompt = tok.substringAfter("--prompt=").removeSurrounding("\"").removeSurrounding("'")
                        else -> nameTokens.add(tok)
                    }
                }
                val rawName = nameTokens.joinToString(" ").trim().ifBlank { "Luna Artwork.png" }
                val finalName = if (rawName.contains('.')) rawName else "$rawName.png"
                val title = finalName.substringBeforeLast('.')
                val res = CapabilityRegistry.invoke(
                    "media.create_image",
                    mapOf(
                        "name" to finalName,
                        "title" to title,
                        "prompt" to prompt.ifBlank { "Created from CLI in $style style" },
                        "style" to style,
                        "open_media_tab" to true
                    ),
                    cliCtx
                )
                if (!res.ok) fail(res.errorMessage ?: res.summary)
                else out.add(TerminalOutputLine(nextId(), res.summary, TerminalLineTone.SUCCESS))
            }
            else -> {
                val finalName = if (sub.contains('.')) sub else "$sub.png"
                val res = CapabilityRegistry.invoke(
                    "media.create_image",
                    mapOf("name" to finalName, "title" to finalName.substringBeforeLast('.'), "open_media_tab" to true),
                    cliCtx
                )
                if (!res.ok) fail(res.errorMessage ?: res.summary)
                else out.add(TerminalOutputLine(nextId(), res.summary, TerminalLineTone.SUCCESS))
            }
        }
        return err
    }

    private suspend fun runPluginCommand(
        args: List<String>,
        bridge: CapabilityRuntimeBridge,
        out: MutableList<TerminalOutputLine>
    ): Boolean {
        val cliCtx = CapabilityInvocationContext(CapabilityChannel.CLI, bridge)
        val sub = args.firstOrNull()?.lowercase() ?: "list"
        var err = false
        fun fail(msg: String) {
            err = true
            out.add(TerminalOutputLine(nextId(), msg, TerminalLineTone.ERROR))
        }
        when (sub) {
            "search" -> {
                val query = args.drop(1).joinToString(" ").trim()
                val res = CapabilityRegistry.invoke("plugin.search", mapOf("query" to query), cliCtx)
                if (!res.ok) fail(res.errorMessage ?: res.summary)
                else {
                    out.add(TerminalOutputLine(nextId(), res.summary, TerminalLineTone.INFO))
                    @Suppress("UNCHECKED_CAST")
                    val items = (res.data["plugins"] as? List<Map<String, Any?>>).orEmpty()
                    items.take(12).forEach { p ->
                        val tag = if (p["installed"] == true) "[installed]" else "[${p["source"] ?: "catalog"}]"
                        out.add(TerminalOutputLine(nextId(), "  ${p["id"]} $tag v${p["version"]} — ${p["name"]}: ${p["description"]}"))
                    }
                }
            }
            "list", "ls" -> {
                val res = CapabilityRegistry.invoke("plugin.list", emptyMap(), cliCtx)
                if (!res.ok) fail(res.errorMessage ?: res.summary)
                else {
                    out.add(TerminalOutputLine(nextId(), res.summary, TerminalLineTone.INFO))
                    @Suppress("UNCHECKED_CAST")
                    val items = (res.data["plugins"] as? List<Map<String, Any?>>).orEmpty()
                    if (items.isEmpty()) {
                        out.add(TerminalOutputLine(nextId(), "  (no plugins installed — try 'plugin search' or 'plugin install git_power_tools')"))
                    } else {
                        items.forEach { p ->
                            val st = if (p["enabled"] == true) "ON " else "OFF"
                            out.add(TerminalOutputLine(nextId(), "  [$st] ${p["id"]} v${p["version"]} (${p["name"]})"))
                        }
                    }
                }
            }
            "install" -> {
                val target = args.getOrNull(1).orEmpty().trim()
                if (target.isBlank()) {
                    fail("usage: plugin install <catalog_id | workspace_path | https_url>")
                } else {
                    val installArgs = when {
                        target.startsWith("https://", ignoreCase = true) || target.startsWith("http://", ignoreCase = true) ->
                            mapOf("url" to target, "enable" to true)
                        target.endsWith(".json", ignoreCase = true) ->
                            mapOf("workspace_path" to target, "enable" to true)
                        else ->
                            mapOf("plugin_id" to target, "enable" to true)
                    }
                    val res = CapabilityRegistry.invoke("plugin.install", installArgs, cliCtx)
                    if (!res.ok) fail(res.errorMessage ?: res.summary)
                    else out.add(TerminalOutputLine(nextId(), res.summary, TerminalLineTone.SUCCESS))
                }
            }
            "enable", "disable", "run", "uninstall" -> {
                val target = args.getOrNull(1).orEmpty().trim()
                val confirmed = args.any { it == "--confirm" || it == "-y" }
                if (target.isBlank()) {
                    fail("usage: plugin $sub <plugin_id>${if (sub == "uninstall") " [--confirm]" else ""}")
                } else {
                    val res = CapabilityRegistry.invoke(
                        "plugin.manage",
                        mapOf("plugin_id" to target, "action" to sub, "confirm" to (confirmed || sub != "uninstall")),
                        cliCtx
                    )
                    if (!res.ok) fail(res.errorMessage ?: res.summary)
                    else out.add(TerminalOutputLine(nextId(), res.summary, TerminalLineTone.SUCCESS))
                }
            }
            else -> fail("usage: plugin [search [q]|list|install <id|path|url>|enable <id>|disable <id>|run <id>|uninstall <id> --confirm]")
        }
        return err
    }

    private suspend fun runRemoteCommand(
        args: List<String>,
        bridge: CapabilityRuntimeBridge,
        out: MutableList<TerminalOutputLine>
    ): Boolean {
        val cliCtx = CapabilityInvocationContext(CapabilityChannel.CLI, bridge)
        val sub = args.firstOrNull()?.lowercase() ?: "status"
        var err = false
        fun fail(msg: String) {
            err = true
            out.add(TerminalOutputLine(nextId(), msg, TerminalLineTone.ERROR))
        }
        when (sub) {
            "status" -> {
                val incTok = args.any { it == "--token" || it == "-t" }
                val res = CapabilityRegistry.invoke("remote.status", mapOf("include_token" to incTok), cliCtx)
                if (!res.ok) fail(res.errorMessage ?: res.summary)
                else {
                    val d = res.data
                    out.add(TerminalOutputLine(nextId(), res.summary, TerminalLineTone.INFO))
                    out.add(TerminalOutputLine(nextId(), "  url=${d["bind_url"]} token_hint=${d["pairing_token_hint"]} emergency_stop=${d["emergency_stopped"]} active_control=${d["remote_control_active"]}"))
                    if (incTok && d["pairing_token"] != null) {
                        out.add(TerminalOutputLine(nextId(), "  pairing_token=${d["pairing_token"]}", TerminalLineTone.WARN))
                    }
                }
            }
            "start" -> {
                val port = args.getOrNull(1)?.toIntOrNull() ?: 8765
                val host = args.getOrNull(2).orEmpty().ifBlank { "127.0.0.1" }
                val res = CapabilityRegistry.invoke("remote.server", mapOf("action" to "start", "port" to port, "host" to host), cliCtx)
                if (!res.ok) fail(res.errorMessage ?: res.summary)
                else {
                    out.add(TerminalOutputLine(nextId(), res.summary, TerminalLineTone.SUCCESS))
                    out.add(TerminalOutputLine(nextId(), "  pairing_token=${res.data["pairing_token"]}", TerminalLineTone.INFO))
                }
            }
            "stop", "rotate" -> {
                val action = if (sub == "rotate") "rotate_token" else "stop"
                val res = CapabilityRegistry.invoke("remote.server", mapOf("action" to action), cliCtx)
                if (!res.ok) fail(res.errorMessage ?: res.summary)
                else out.add(TerminalOutputLine(nextId(), res.summary, TerminalLineTone.SUCCESS))
            }
            "takeover" -> {
                val reason = args.drop(1).joinToString(" ").ifBlank { "CLI requested remote control" }
                val res = CapabilityRegistry.invoke(
                    "remote.session",
                    mapOf("action" to "request_takeover", "controller_name" to "Terminal Operator", "reason" to reason),
                    cliCtx
                )
                if (!res.ok) fail(res.errorMessage ?: res.summary)
                else out.add(TerminalOutputLine(nextId(), res.summary, TerminalLineTone.WARN))
            }
            "approve", "deny", "revoke" -> {
                val sid = args.getOrNull(1)
                val res = CapabilityRegistry.invoke(
                    "remote.session",
                    buildMap {
                        put("action", sub)
                        if (!sid.isNullOrBlank()) put("session_id", sid)
                    },
                    cliCtx
                )
                if (!res.ok) fail(res.errorMessage ?: res.summary)
                else out.add(TerminalOutputLine(nextId(), res.summary, TerminalLineTone.SUCCESS))
            }
            "kill" -> {
                val res = CapabilityRegistry.invoke("remote.session", mapOf("action" to "emergency_stop"), cliCtx)
                if (!res.ok) fail(res.errorMessage ?: res.summary)
                else out.add(TerminalOutputLine(nextId(), res.summary, TerminalLineTone.WARN))
            }
            "exec" -> {
                val capId = args.getOrNull(1).orEmpty().trim()
                if (capId.isBlank()) {
                    fail("usage: remote exec <capability_id> [json_args]")
                } else {
                    val rawJson = args.drop(2).joinToString(" ").trim()
                    val parsedArgs = if (rawJson.isNotEmpty()) {
                        runCatching { jsonObjectToMap(org.json.JSONObject(rawJson)) }.getOrDefault(emptyMap())
                    } else emptyMap()
                    val res = CapabilityRegistry.invoke(
                        "remote.execute",
                        mapOf("capability" to capId, "args" to parsedArgs),
                        cliCtx
                    )
                    if (!res.ok) fail(res.errorMessage ?: res.summary)
                    else out.add(TerminalOutputLine(nextId(), res.summary, TerminalLineTone.SUCCESS))
                }
            }
            else -> fail("usage: remote [status [--token]|start [port] [host]|stop|rotate|takeover [reason]|approve [id]|deny [id]|revoke [id]|kill|exec <cap> [json]]")
        }
        return err
    }

    private fun readNodeTextWithBridge(
        node: LumenNode,
        overlay: VfsOverlay,
        bridge: CapabilityRuntimeBridge
    ): String {
        if (overlay.isDirty(node.id)) return overlay.readText(node)
        val fromOverlay = overlay.readText(node)
        if (fromOverlay.isNotEmpty()) return fromOverlay
        return bridge.readNodePlainText(node)
    }

    private suspend fun readSourceAny(
        rawSpec: String,
        state: TerminalSessionState,
        overlay: VfsOverlay,
        bridge: CapabilityRuntimeBridge
    ): String? {
        val extSpec = TerminalAdvancedCommands.parseExternalSpec(rawSpec)
        if (extSpec != null) {
            val res = bridge.externalReadFile(extSpec.first, extSpec.second, 512 * 1024)
            return if (res["ok"] == true) (res["content"] as? String).orEmpty() else null
        }
        val node = overlay.resolveNode(state.cwdFolderId, rawSpec)
            ?: overlay.resolveNodeByRelPath(rawSpec)
            ?: return null
        if (node.isFolder) return null
        return readNodeTextWithBridge(node, overlay, bridge)
    }

    private suspend fun writeWorkspaceFile(
        rawPath: String,
        text: String,
        state: TerminalSessionState,
        overlay: VfsOverlay,
        bridge: CapabilityRuntimeBridge
    ): Boolean {
        val rel = resolvePathFromCwd(state.cwdFolderId, rawPath, overlay)
        val res = CapabilityRegistry.invoke(
            "fs.write_file",
            mapOf("path" to rel, "content" to text, "create_if_missing" to true, "overwrite" to true),
            CapabilityInvocationContext(CapabilityChannel.CLI, bridge)
        )
        if (!res.ok) return false
        val existing = overlay.resolveNode(state.cwdFolderId, rawPath)
            ?: overlay.resolveNodeByRelPath(rel)
        if (existing != null) {
            overlay.writeFile(existing.id, existing, text, inferLang(existing.name))
        } else {
            bridge.resolveNode(rel)?.let { overlay.addNode(it, text) }
        }
        return true
    }

    private fun evaluateShellTest(args: List<String>, state: TerminalSessionState, overlay: VfsOverlay): Boolean {
        val expanded = args.map { expandEnv(it, state.env + ("?" to state.lastExitCode.toString())) }
        if (expanded.isEmpty()) return false
        if (expanded.size == 1) return expanded[0].isNotEmpty()
        if (expanded.size == 2) {
            val op = expanded[0]
            val arg = expanded[1]
            return when (op) {
                "-z" -> arg.isEmpty()
                "-n" -> arg.isNotEmpty()
                "-f" -> overlay.resolveNode(state.cwdFolderId, arg)?.let { !it.isFolder } == true
                "-d" -> overlay.resolveNode(state.cwdFolderId, arg)?.isFolder == true
                "-e" -> overlay.resolveNode(state.cwdFolderId, arg) != null
                "!" -> arg.isEmpty()
                else -> false
            }
        }
        if (expanded.size >= 3) {
            val a = expanded[0]
            val op = expanded[1]
            val b = expanded[2]
            return when (op) {
                "=", "==" -> a == b
                "!=" -> a != b
                "-eq" -> a.toLongOrNull() != null && a.toLongOrNull() == b.toLongOrNull()
                "-ne" -> a.toLongOrNull() != b.toLongOrNull()
                "-gt" -> (a.toLongOrNull() ?: 0L) > (b.toLongOrNull() ?: 0L)
                "-lt" -> (a.toLongOrNull() ?: 0L) < (b.toLongOrNull() ?: 0L)
                else -> false
            }
        }
        return false
    }

    private fun resolveCwdRelPath(cwdFolderId: String, overlay: VfsOverlay): String {
        if (cwdFolderId == "root") return "/"
        val dirNode = overlay.allNodes().firstOrNull { it.id == cwdFolderId } ?: return "/"
        return overlay.pathOf(dirNode)
    }

    private fun resolvePathFromCwd(cwdFolderId: String, rawArg: String, overlay: VfsOverlay): String {
        val trimmed = rawArg.trim()
        if (trimmed.isEmpty() || trimmed == ".") return resolveCwdRelPath(cwdFolderId, overlay)
        if (trimmed.startsWith("/") || trimmed.startsWith("~/")) {
            return trimmed.removePrefix("~/").removePrefix("/").ifEmpty { "/" }
        }
        val clean = trimmed.removePrefix("./")
        val resolved = overlay.resolveNode(cwdFolderId, trimmed)
        if (resolved != null) return overlay.pathOf(resolved)
        val cwdRel = resolveCwdRelPath(cwdFolderId, overlay)
        return if (cwdRel == "/" || cwdRel.isEmpty()) clean else "$cwdRel/$clean"
    }

    private suspend fun runGrep(
        args: List<String>,
        stdin: List<String>?,
        state: TerminalSessionState,
        overlay: VfsOverlay,
        bridge: CapabilityRuntimeBridge,
        out: MutableList<TerminalOutputLine>,
        fail: (String) -> Unit
    ) {
        var ignoreCase = false
        var lineNumbers = true
        var countOnly = false
        var invertMatch = false
        val positional = mutableListOf<String>()

        for (a in args) {
            if (a.startsWith("-") && a.length > 1) {
                a.drop(1).forEach { flag ->
                    when (flag) {
                        'i' -> ignoreCase = true
                        'n' -> lineNumbers = true
                        'c' -> countOnly = true
                        'v' -> invertMatch = true
                        'r', 'R' -> Unit // workspace search recurses when target is dir or omitted
                    }
                }
            } else {
                positional.add(a)
            }
        }

        val pattern = positional.firstOrNull()
        if (pattern.isNullOrBlank()) {
            fail("grep: usage: grep [-incv] <pattern> [file|folder]")
            return
        }

        val regex = try {
            val opts = if (ignoreCase) setOf(RegexOption.IGNORE_CASE) else emptySet()
            Regex(pattern, opts)
        } catch (_: Exception) {
            val opts = if (ignoreCase) setOf(RegexOption.IGNORE_CASE, RegexOption.LITERAL) else setOf(RegexOption.LITERAL)
            Regex(pattern, opts)
        }

        val targetArg = positional.getOrNull(1)
        if (targetArg == null && stdin != null) {
            var count = 0
            stdin.forEachIndexed { idx, line ->
                val matched = regex.containsMatchIn(line)
                if (matched != invertMatch) {
                    count++
                    if (!countOnly) {
                        val prefix = if (lineNumbers) "${idx + 1}:" else ""
                        out.add(TerminalOutputLine(nextId(), "$prefix$line", TerminalLineTone.NORMAL))
                    }
                }
            }
            if (countOnly) out.add(TerminalOutputLine(nextId(), count.toString(), TerminalLineTone.INFO))
            return
        }

        if (targetArg != null && TerminalAdvancedCommands.parseExternalSpec(targetArg) != null) {
            val spec = TerminalAdvancedCommands.parseExternalSpec(targetArg)!!
            val res = bridge.externalReadFile(spec.first, spec.second, 262144)
            if (res["ok"] != true) {
                fail("grep: $targetArg: ${res["error_message"] ?: "Unable to read external file"}")
                return
            }
            val fileLines = (res["content"] as? String ?: "").lines()
            var count = 0
            fileLines.forEachIndexed { idx, line ->
                val matched = regex.containsMatchIn(line)
                if (matched != invertMatch) {
                    count++
                    if (!countOnly) {
                        val prefix = if (lineNumbers) "${idx + 1}:" else ""
                        out.add(TerminalOutputLine(nextId(), "$prefix$line", TerminalLineTone.NORMAL))
                    }
                }
            }
            if (countOnly) out.add(TerminalOutputLine(nextId(), count.toString(), TerminalLineTone.INFO))
            return
        }

        if (targetArg != null && overlay.resolveNode(state.cwdFolderId, targetArg) == null) {
            fail("grep: $targetArg: No such file or directory")
            return
        }

        if (!countOnly && !invertMatch) {
            val scopePath = if (targetArg != null) {
                resolvePathFromCwd(state.cwdFolderId, targetArg, overlay)
            } else {
                resolveCwdRelPath(state.cwdFolderId, overlay)
            }
            val res = CapabilityRegistry.invoke(
                "fs.grep",
                buildMap {
                    put("pattern", pattern)
                    if (scopePath != "/") put("path", scopePath)
                    put("ignore_case", ignoreCase)
                    put("max_results", 150)
                },
                CapabilityInvocationContext(CapabilityChannel.CLI, bridge)
            )
            val matches = (res.data["matches"] as? List<*>).orEmpty()
            if (matches.isEmpty()) {
                out.add(TerminalOutputLine(nextId(), "No matches for '$pattern'", TerminalLineTone.WARN))
            } else {
                matches.forEach { raw ->
                    val m = raw as? Map<*, *> ?: return@forEach
                    val path = m["path"]?.toString().orEmpty()
                    val lineNum = (m["line"] as? Number)?.toInt() ?: 1
                    val text = m["text"]?.toString().orEmpty()
                    val lineNo = if (lineNumbers) "$lineNum:" else ""
                    out.add(TerminalOutputLine(nextId(), "$path:$lineNo $text", TerminalLineTone.NORMAL))
                }
            }
            return
        }

        val candidates: List<LumenNode> = if (targetArg == null) {
            overlay.allFilesUnder(state.cwdFolderId)
        } else {
            val resolved = overlay.resolveNode(state.cwdFolderId, targetArg)!!
            if (resolved.isFolder) overlay.allFilesUnder(resolved.id) else listOf(resolved)
        }

        var totalMatches = 0
        for (file in candidates) {
            val path = overlay.pathOf(file)
            val lines = readNodeTextWithBridge(file, overlay, bridge).lines()
            var fileMatches = 0
            lines.forEachIndexed { idx, line ->
                val matched = regex.containsMatchIn(line)
                if (matched != invertMatch) {
                    fileMatches++
                    totalMatches++
                    if (!countOnly) {
                        val lineNo = if (lineNumbers) "${idx + 1}:" else ""
                        out.add(TerminalOutputLine(nextId(), "$path:$lineNo $line", TerminalLineTone.NORMAL))
                    }
                }
            }
            if (countOnly && fileMatches > 0) {
                out.add(TerminalOutputLine(nextId(), "$path:$fileMatches", TerminalLineTone.INFO))
            }
        }
        if (totalMatches == 0) {
            out.add(TerminalOutputLine(nextId(), "No matches for '$pattern'", TerminalLineTone.WARN))
        }
    }

    private fun runFind(
        args: List<String>,
        state: TerminalSessionState,
        overlay: VfsOverlay,
        out: MutableList<TerminalOutputLine>
    ) {
        var nameFilter: String? = null
        var typeFilter: String? = null
        var startPath: String? = null
        var i = 0
        while (i < args.size) {
            when (args[i]) {
                "-name" -> { nameFilter = args.getOrNull(i + 1); i += 2 }
                "-type" -> { typeFilter = args.getOrNull(i + 1); i += 2 }
                else -> { if (!args[i].startsWith("-")) startPath = args[i]; i++ }
            }
        }
        val rootId = startPath?.let { overlay.resolveNode(state.cwdFolderId, it)?.id } ?: state.cwdFolderId
        val nameRegex = nameFilter?.let { globToRegex(it) }
        val nodes = overlay.allNodesUnder(rootId)
        val matches = nodes.filter { n ->
            val typeOk = when (typeFilter) {
                "f" -> !n.isFolder
                "d" -> n.isFolder
                else -> true
            }
            val nameOk = nameRegex?.matches(n.name) ?: true
            typeOk && nameOk
        }
        if (matches.isEmpty()) {
            out.add(TerminalOutputLine(nextId(), "(no matches)", TerminalLineTone.WARN))
        } else {
            matches.forEach { n ->
                out.add(TerminalOutputLine(nextId(), overlay.pathOf(n), if (n.isFolder) TerminalLineTone.INFO else TerminalLineTone.NORMAL))
            }
        }
    }

    private suspend fun runGit(
        args: List<String>,
        state: TerminalSessionState,
        snapshot: TerminalWorkspaceSnapshot,
        overlay: VfsOverlay,
        actions: TerminalWorkspaceActions?,
        bridge: CapabilityRuntimeBridge?,
        out: MutableList<TerminalOutputLine>,
        fail: (String) -> Unit
    ): TerminalSessionState {
        val sub = args.firstOrNull()
        if (sub == null) {
            out.addAll(buildHelpLines("git"))
            return state
        }

        val git = state.gitState
        if (!git.initialized && sub != "init" && sub != "clone") {
            fail("fatal: not a git repository (run 'git init')")
            return state
        }

        val workTree = overlay.workTreeSnapshot()
        val headTree = git.headFiles

        when (sub) {
            "init" -> {
                val initGit = if (git.initialized) git else TerminalGitState(initialized = true)
                out.add(TerminalOutputLine(nextId(), "Initialized Luna.OsX Git repository on branch '${initGit.headBranch}'", TerminalLineTone.SUCCESS))
                return state.copy(gitState = initGit)
            }
            "status" -> {
                out.add(TerminalOutputLine(nextId(), "On branch ${git.headBranch}", TerminalLineTone.INFO))
                val stagedChanges = diffKeys(headTree, effectiveStagedTree(git))
                val stagedMap = stagedChanges.toMap()
                val currentVsStaged = diffKeys(effectiveStagedTree(git), workTree)

                if (stagedChanges.isEmpty() && currentVsStaged.isEmpty()) {
                    out.add(TerminalOutputLine(nextId(), "nothing to commit, working tree clean", TerminalLineTone.SUCCESS))
                } else {
                    if (stagedChanges.isNotEmpty()) {
                        out.add(TerminalOutputLine(nextId(), "Changes to be committed:", TerminalLineTone.INFO))
                        stagedChanges.forEach { (path, kind) ->
                            out.add(TerminalOutputLine(nextId(), "  $kind:   $path", TerminalLineTone.DIFF_ADD))
                        }
                    }
                    val modified = currentVsStaged.filter { it.second == "modified" || it.second == "deleted" }
                    val untracked = currentVsStaged.filter { it.second == "new file" && !stagedMap.containsKey(it.first) }
                    if (modified.isNotEmpty()) {
                        out.add(TerminalOutputLine(nextId(), "Changes not staged for commit:", TerminalLineTone.WARN))
                        modified.forEach { (path, kind) ->
                            out.add(TerminalOutputLine(nextId(), "  $kind:   $path", TerminalLineTone.DIFF_DEL))
                        }
                    }
                    if (untracked.isNotEmpty()) {
                        out.add(TerminalOutputLine(nextId(), "Untracked files:", TerminalLineTone.WARN))
                        untracked.forEach { (path, _) ->
                            out.add(TerminalOutputLine(nextId(), "  $path", TerminalLineTone.WARN))
                        }
                    }
                }
                return state
            }
            "add" -> {
                val targets = args.drop(1)
                if (targets.isEmpty()) {
                    fail("Nothing specified, nothing added. Try 'git add .' or 'git add <file>'")
                    return state
                }
                val newStaged = git.staged.toMutableMap()
                var count = 0
                if (targets.any { it == "." || it == "-A" || it == "--all" }) {
                    val allPaths = headTree.keys + workTree.keys
                    allPaths.forEach { path ->
                        val w = workTree[path]
                        val h = headTree[path]
                        if (w != h) {
                            newStaged[path] = w
                            count++
                        }
                    }
                } else {
                    for (t in targets) {
                        val rel = overlay.resolveRelativePath(state.cwdFolderId, t)
                        if (rel == null) {
                            fail("fatal: pathspec '$t' did not match any files")
                            return state
                        }
                        if (workTree.containsKey(rel)) {
                            newStaged[rel] = workTree[rel]
                            count++
                        } else if (headTree.containsKey(rel)) {
                            newStaged[rel] = null
                            count++
                        }
                    }
                }
                out.add(TerminalOutputLine(nextId(), "Staged $count file change(s).", TerminalLineTone.SUCCESS))
                return state.copy(gitState = git.copy(staged = newStaged))
            }
            "commit" -> {
                val rest = args.drop(1)
                val autoStageAll = rest.any { it == "-am" || it == "-a" }
                val mIdx = rest.indexOfFirst { it == "-m" || it == "-am" }
                val msg = if (mIdx >= 0) rest.getOrNull(mIdx + 1) else null
                if (msg.isNullOrBlank()) {
                    fail("error: please supply commit message with -m \"...\"")
                    return state
                }
                val stagedMap = git.staged.toMutableMap()
                if (autoStageAll) {
                    headTree.keys.forEach { p ->
                        if (workTree[p] != headTree[p]) stagedMap[p] = workTree[p]
                    }
                }
                val committedTree = buildCommittedTree(headTree, stagedMap)
                if (committedTree == headTree && git.headSha != null) {
                    out.add(TerminalOutputLine(nextId(), "nothing to commit (use 'git add .' to stage changes)", TerminalLineTone.WARN))
                    return state
                }
                val sha = computeSha("${git.headBranch}:${git.headSha}:$msg:${System.nanoTime()}")
                val commit = TerminalGitCommit(
                    sha = sha,
                    parentSha = git.headSha,
                    branch = git.headBranch,
                    author = "${snapshot.userDisplayName} <${snapshot.userEmail}>",
                    timestampMs = System.currentTimeMillis(),
                    message = msg,
                    files = committedTree
                )
                val nextGit = git.copy(
                    branches = git.branches + (git.headBranch to sha),
                    commits = git.commits + (sha to commit),
                    staged = emptyMap()
                )
                out.add(TerminalOutputLine(nextId(), "[${git.headBranch} ${sha.take(7)}] $msg", TerminalLineTone.SUCCESS))
                return state.copy(gitState = nextGit)
            }
            "log" -> {
                val oneline = "--oneline" in args
                val nIdx = args.indexOf("-n")
                val limit = if (nIdx >= 0) args.getOrNull(nIdx + 1)?.toIntOrNull() ?: 20 else 20
                val chain = walkCommitChain(git.headSha, git.commits).take(limit)
                if (chain.isEmpty()) {
                    out.add(TerminalOutputLine(nextId(), "fatal: your current branch '${git.headBranch}' does not have any commits yet", TerminalLineTone.WARN))
                    return state
                }
                val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())
                chain.forEach { c ->
                    val branchRefs = git.branches.filterValues { it == c.sha }.keys
                    val tagRefs = git.tags.filterValues { it == c.sha }.keys.map { "tag: $it" }
                    val refs = (branchRefs.map { if (it == git.headBranch) "HEAD -> $it" else it } + tagRefs)
                    val refLabel = if (refs.isEmpty()) "" else " (${refs.joinToString(", ")})"
                    if (oneline) {
                        out.add(TerminalOutputLine(nextId(), "${c.sha.take(7)}$refLabel ${c.message}", TerminalLineTone.INFO))
                    } else {
                        out.add(TerminalOutputLine(nextId(), "commit ${c.sha}$refLabel", TerminalLineTone.INFO))
                        out.add(TerminalOutputLine(nextId(), "Author: ${c.author}"))
                        out.add(TerminalOutputLine(nextId(), "Date:   ${fmt.format(Date(c.timestampMs))}"))
                        out.add(TerminalOutputLine(nextId(), "    ${c.message}"))
                    }
                }
                return state
            }
            "diff" -> {
                val stagedOnly = "--staged" in args || "--cached" in args
                val fileArg = args.drop(1).firstOrNull { !it.startsWith("-") }
                val baseTree = if (stagedOnly) headTree else effectiveStagedTree(git)
                val targetTree = if (stagedOnly) effectiveStagedTree(git) else workTree
                val paths = (baseTree.keys + targetTree.keys).sorted().filter { path ->
                    fileArg == null || path == fileArg || path.endsWith("/$fileArg")
                }
                var anyDiff = false
                for (path in paths) {
                    val before = baseTree[path] ?: ""
                    val after = targetTree[path] ?: ""
                    if (before != after) {
                        anyDiff = true
                        appendUnifiedDiff(path, before, after, out)
                    }
                }
                if (!anyDiff) {
                    out.add(TerminalOutputLine(nextId(), "(no differences)", TerminalLineTone.NORMAL))
                }
                return state
            }
            "show" -> {
                val ref = args.getOrNull(1) ?: "HEAD"
                val commit = resolveCommitRef(ref, git)
                if (commit == null) {
                    fail("fatal: bad object $ref")
                    return state
                }
                out.add(TerminalOutputLine(nextId(), "commit ${commit.sha} (${commit.branch})", TerminalLineTone.INFO))
                out.add(TerminalOutputLine(nextId(), "Author: ${commit.author}"))
                out.add(TerminalOutputLine(nextId(), "    ${commit.message}"))
                val parentFiles = commit.parentSha?.let { git.commits[it]?.files }.orEmpty()
                (parentFiles.keys + commit.files.keys).sorted().forEach { p ->
                    val b = parentFiles[p] ?: ""
                    val a = commit.files[p] ?: ""
                    if (b != a) appendUnifiedDiff(p, b, a, out)
                }
                return state
            }
            "branch" -> {
                val delIdx = args.indexOfFirst { it == "-d" || it == "-D" }
                if (delIdx >= 0) {
                    val target = args.getOrNull(delIdx + 1)
                    if (target.isNullOrBlank()) {
                        fail("fatal: branch name required")
                        return state
                    }
                    if (target == git.headBranch) {
                        fail("error: Cannot delete checked out branch '$target'")
                        return state
                    }
                    if (!git.branches.containsKey(target)) {
                        fail("error: branch '$target' not found")
                        return state
                    }
                    out.add(TerminalOutputLine(nextId(), "Deleted branch $target", TerminalLineTone.WARN))
                    return state.copy(gitState = git.copy(branches = git.branches - target))
                }
                val newName = args.getOrNull(1)
                if (newName == null) {
                    git.branches.keys.sorted().forEach { b ->
                        val prefix = if (b == git.headBranch) "* " else "  "
                        out.add(TerminalOutputLine(nextId(), "$prefix$b", if (b == git.headBranch) TerminalLineTone.SUCCESS else TerminalLineTone.NORMAL))
                    }
                    return state
                }
                if (git.branches.containsKey(newName)) {
                    fail("fatal: A branch named '$newName' already exists.")
                    return state
                }
                out.add(TerminalOutputLine(nextId(), "Created branch '$newName'", TerminalLineTone.SUCCESS))
                return state.copy(gitState = git.copy(branches = git.branches + (newName to git.headSha)))
            }
            "checkout", "switch" -> {
                val createBranch = args.any { it == "-b" || it == "-c" }
                val dashDashIdx = args.indexOf("--")
                if (dashDashIdx >= 0) {
                    val fileTarget = args.getOrNull(dashDashIdx + 1)
                    val rel = fileTarget?.let { overlay.resolveRelativePath(state.cwdFolderId, it) }
                    val restored = rel?.let { headTree[it] }
                    if (rel == null || restored == null) {
                        fail("error: pathspec '${fileTarget ?: ""}' did not match any committed file")
                        return state
                    }
                    val node = overlay.resolveNodeByRelPath(rel)
                    if (node != null) {
                        overlay.writeFile(node.id, node, restored, inferLang(node.name))
                        actions?.updateFileText(node, restored, inferLang(node.name))
                    }
                    out.add(TerminalOutputLine(nextId(), "Updated 1 path from HEAD ($rel)", TerminalLineTone.SUCCESS))
                    return state
                }
                val targetBranch = args.drop(1).firstOrNull { !it.startsWith("-") }
                if (targetBranch.isNullOrBlank()) {
                    fail("error: missing branch name")
                    return state
                }
                if (createBranch) {
                    if (git.branches.containsKey(targetBranch)) {
                        fail("fatal: A branch named '$targetBranch' already exists.")
                        return state
                    }
                    val nextGit = git.copy(
                        headBranch = targetBranch,
                        branches = git.branches + (targetBranch to git.headSha)
                    )
                    out.add(TerminalOutputLine(nextId(), "Switched to a new branch '$targetBranch'", TerminalLineTone.SUCCESS))
                    return state.copy(gitState = nextGit)
                } else {
                    if (!git.branches.containsKey(targetBranch)) {
                        fail("error: pathspec '$targetBranch' did not match any branch known to git")
                        return state
                    }
                    val dirty = computeDirtyCount(git, overlay)
                    if (dirty > 0) {
                        fail("error: You have $dirty uncommitted change(s). Commit or stash them before switching branches.")
                        return state
                    }
                    val targetSha = git.branches[targetBranch]
                    val targetFiles = targetSha?.let { git.commits[it]?.files }.orEmpty()
                    applyTreeSnapshot(targetFiles, overlay, actions)
                    out.add(TerminalOutputLine(nextId(), "Switched to branch '$targetBranch'", TerminalLineTone.SUCCESS))
                    return state.copy(gitState = git.copy(headBranch = targetBranch, staged = emptyMap()))
                }
            }
            "merge" -> {
                val srcBranch = args.getOrNull(1)
                if (srcBranch.isNullOrBlank()) {
                    fail("merge: usage: git merge <branch>")
                    return state
                }
                val srcSha = git.branches[srcBranch]
                if (!git.branches.containsKey(srcBranch)) {
                    fail("merge: $srcBranch - not something we can merge")
                    return state
                }
                if (srcSha == null || srcSha == git.headSha) {
                    out.add(TerminalOutputLine(nextId(), "Already up to date.", TerminalLineTone.SUCCESS))
                    return state
                }
                val curSha = git.headSha
                if (curSha == null || isAncestor(curSha, srcSha, git.commits)) {
                    val targetFiles = git.commits[srcSha]?.files.orEmpty()
                    applyTreeSnapshot(targetFiles, overlay, actions)
                    out.add(TerminalOutputLine(nextId(), "Fast-forward merge from '$srcBranch' -> '${git.headBranch}'", TerminalLineTone.SUCCESS))
                    return state.copy(gitState = git.copy(branches = git.branches + (git.headBranch to srcSha), staged = emptyMap()))
                }
                // 3-way merge
                val baseFiles = findLca(curSha, srcSha, git.commits)?.let { git.commits[it]?.files }.orEmpty()
                val ours = headTree
                val theirs = git.commits[srcSha]?.files.orEmpty()
                val merged = linkedMapOf<String, String>()
                val conflicts = mutableListOf<String>()
                for (path in (baseFiles.keys + ours.keys + theirs.keys).sorted()) {
                    val b = baseFiles[path]
                    val o = ours[path]
                    val t = theirs[path]
                    when {
                        o == t -> if (o != null) merged[path] = o
                        o == b -> if (t != null) merged[path] = t
                        t == b -> if (o != null) merged[path] = o
                        else -> {
                            conflicts.add(path)
                            merged[path] = buildString {
                                appendLine("<<<<<<< HEAD (${git.headBranch})")
                                appendLine(o ?: "")
                                appendLine("=======")
                                appendLine(t ?: "")
                                append(">>>>>>> $srcBranch")
                            }
                        }
                    }
                }
                applyTreeSnapshot(merged, overlay, actions)
                if (conflicts.isNotEmpty()) {
                    conflicts.forEach { c ->
                        out.add(TerminalOutputLine(nextId(), "CONFLICT (content): Merge conflict in $c", TerminalLineTone.ERROR))
                    }
                    out.add(TerminalOutputLine(nextId(), "Resolve conflicts, then 'git add .' and 'git commit -m \"merge\"'.", TerminalLineTone.WARN))
                    return state
                }
                val mergeSha = computeSha("${git.headBranch}:$curSha:$srcSha:${System.nanoTime()}")
                val commit = TerminalGitCommit(
                    sha = mergeSha,
                    parentSha = curSha,
                    secondParentSha = srcSha,
                    branch = git.headBranch,
                    author = "${snapshot.userDisplayName} <${snapshot.userEmail}>",
                    timestampMs = System.currentTimeMillis(),
                    message = "Merge branch '$srcBranch' into ${git.headBranch}",
                    files = merged
                )
                out.add(TerminalOutputLine(nextId(), "Merged branch '$srcBranch' into '${git.headBranch}' (${mergeSha.take(7)})", TerminalLineTone.SUCCESS))
                return state.copy(
                    gitState = git.copy(
                        branches = git.branches + (git.headBranch to mergeSha),
                        commits = git.commits + (mergeSha to commit),
                        staged = emptyMap()
                    )
                )
            }
            "stash" -> {
                val action = args.getOrNull(1) ?: "push"
                when (action) {
                    "list" -> {
                        if (git.stashes.isEmpty()) {
                            out.add(TerminalOutputLine(nextId(), "(no stashes)", TerminalLineTone.NORMAL))
                        } else {
                            git.stashes.forEachIndexed { idx, s ->
                                out.add(TerminalOutputLine(nextId(), "stash@{$idx}: On ${s.branch}: ${s.message}", TerminalLineTone.INFO))
                            }
                        }
                        return state
                    }
                    "pop" -> {
                        val top = git.stashes.lastOrNull()
                        if (top == null) {
                            fail("error: No stash entries found.")
                            return state
                        }
                        applyTreeSnapshot(top.files, overlay, actions)
                        out.add(TerminalOutputLine(nextId(), "Restored stash@{0} (${top.message})", TerminalLineTone.SUCCESS))
                        return state.copy(gitState = git.copy(stashes = git.stashes.dropLast(1)))
                    }
                    else -> {
                        if (computeDirtyCount(git, overlay) == 0) {
                            out.add(TerminalOutputLine(nextId(), "No local changes to save", TerminalLineTone.NORMAL))
                            return state
                        }
                        val msg = if (action == "push") args.drop(2).joinToString(" ").ifBlank { "WIP on ${git.headBranch}" } else "WIP on ${git.headBranch}"
                        val stash = TerminalGitStash(msg, git.headBranch, workTree, System.currentTimeMillis())
                        applyTreeSnapshot(headTree, overlay, actions)
                        out.add(TerminalOutputLine(nextId(), "Saved working directory state to stash@{0}: $msg", TerminalLineTone.SUCCESS))
                        return state.copy(gitState = git.copy(stashes = git.stashes + stash, staged = emptyMap()))
                    }
                }
            }
            "reset" -> {
                val hard = "--hard" in args
                val ref = args.drop(1).firstOrNull { !it.startsWith("-") }
                if (ref == null) {
                    out.add(TerminalOutputLine(nextId(), "Unstaged all pending changes.", TerminalLineTone.INFO))
                    return state.copy(gitState = git.copy(staged = emptyMap()))
                }
                val commit = resolveCommitRef(ref, git)
                if (commit == null) {
                    val rel = overlay.resolveRelativePath(state.cwdFolderId, ref)
                    if (rel != null && git.staged.containsKey(rel)) {
                        out.add(TerminalOutputLine(nextId(), "Unstaged $rel", TerminalLineTone.INFO))
                        return state.copy(gitState = git.copy(staged = git.staged - rel))
                    }
                    fail("fatal: ambiguous argument '$ref': unknown revision or path")
                    return state
                }
                if (hard) applyTreeSnapshot(commit.files, overlay, actions)
                out.add(TerminalOutputLine(nextId(), "HEAD is now at ${commit.sha.take(7)} ${commit.message}", TerminalLineTone.SUCCESS))
                return state.copy(gitState = git.copy(branches = git.branches + (git.headBranch to commit.sha), staged = emptyMap()))
            }
            "tag" -> {
                val tagName = args.getOrNull(1)
                if (tagName == null) {
                    if (git.tags.isEmpty()) out.add(TerminalOutputLine(nextId(), "(no tags)", TerminalLineTone.NORMAL))
                    else git.tags.keys.sorted().forEach { out.add(TerminalOutputLine(nextId(), it, TerminalLineTone.INFO)) }
                    return state
                }
                val sha = git.headSha
                if (sha == null) {
                    fail("fatal: Failed to resolve 'HEAD' as a valid ref.")
                    return state
                }
                out.add(TerminalOutputLine(nextId(), "Created tag '$tagName' at ${sha.take(7)}", TerminalLineTone.SUCCESS))
                return state.copy(gitState = git.copy(tags = git.tags + (tagName to sha)))
            }
            "remote" -> {
                val subOp = args.getOrNull(1)
                when (subOp) {
                    null -> {
                        if (git.remotes.isEmpty()) out.add(TerminalOutputLine(nextId(), "(no remotes configured)", TerminalLineTone.NORMAL))
                        else git.remotes.keys.sorted().forEach { out.add(TerminalOutputLine(nextId(), it, TerminalLineTone.INFO)) }
                        return state
                    }
                    "-v" -> {
                        if (git.remotes.isEmpty()) out.add(TerminalOutputLine(nextId(), "(no remotes configured)", TerminalLineTone.NORMAL))
                        else git.remotes.entries.sortedBy { it.key }.forEach { (k, u) ->
                            out.add(TerminalOutputLine(nextId(), "$k\t$u (fetch)", TerminalLineTone.INFO))
                            out.add(TerminalOutputLine(nextId(), "$k\t$u (push)", TerminalLineTone.INFO))
                        }
                        return state
                    }
                    "add" -> {
                        val name = args.getOrNull(2).orEmpty().trim()
                        val url = args.getOrNull(3).orEmpty().trim()
                        if (name.isEmpty() || url.isEmpty()) {
                            fail("usage: git remote add <name> <url>")
                            return state
                        }
                        out.add(TerminalOutputLine(nextId(), "Added remote '$name' -> $url", TerminalLineTone.SUCCESS))
                        return state.copy(gitState = git.copy(remotes = git.remotes + (name to url)))
                    }
                    "remove", "rm" -> {
                        val name = args.getOrNull(2).orEmpty().trim()
                        if (name.isEmpty() || !git.remotes.containsKey(name)) {
                            fail("error: No such remote '$name'")
                            return state
                        }
                        out.add(TerminalOutputLine(nextId(), "Removed remote '$name'", TerminalLineTone.WARN))
                        return state.copy(gitState = git.copy(remotes = git.remotes - name))
                    }
                    else -> {
                        fail("usage: git remote [-v | add <name> <url> | remove <name>]")
                        return state
                    }
                }
            }
            "clone" -> {
                val repoArg = args.drop(1).firstOrNull { !it.startsWith("-") }.orEmpty()
                val folderArg = args.drop(2).firstOrNull { !it.startsWith("-") }
                val client = bridge?.gitHubClient() ?: com.example.data.service.GitHubApiClient()
                val ref = client.parseRepoRef(repoArg)
                if (ref == null || bridge == null) {
                    fail("usage: git clone <owner/repo|https://github.com/owner/repo> [dir]")
                    return state
                }
                val token = bridge.getGitHubToken()
                val res = client.cloneIntoWorkspace(ref = ref, targetFolder = folderArg, token = token, bridge = bridge)
                if (res["ok"] != true) {
                    fail((res["error_message"] as? String) ?: "git clone failed for ${ref.fullName}")
                    return state
                }
                val resolvedBranch = (res["branch"] as? String) ?: "main"
                @Suppress("UNCHECKED_CAST")
                val committed = (res["committed_tree"] as? Map<String, String>).orEmpty()
                val sha = computeSha("clone:${ref.fullName}:$resolvedBranch:${System.nanoTime()}")
                val commit = TerminalGitCommit(
                    sha = sha,
                    parentSha = git.headSha,
                    branch = resolvedBranch,
                    author = "GitHub <noreply@github.com>",
                    timestampMs = System.currentTimeMillis(),
                    message = "Clone ${ref.fullName}@$resolvedBranch",
                    files = headTree + committed
                )
                out.add(TerminalOutputLine(nextId(), (res["summary"] as? String) ?: "Cloned ${ref.fullName}", TerminalLineTone.SUCCESS))
                return state.copy(
                    gitState = git.copy(
                        initialized = true,
                        headBranch = resolvedBranch,
                        branches = git.branches + (resolvedBranch to sha),
                        commits = git.commits + (sha to commit),
                        remotes = git.remotes + ("origin" to ref.cloneUrl)
                    )
                )
            }
            "fetch", "pull" -> {
                val remoteName = args.getOrNull(1)?.takeIf { !it.startsWith("-") } ?: "origin"
                val remoteUrl = git.remotes[remoteName]
                val client = bridge?.gitHubClient() ?: com.example.data.service.GitHubApiClient()
                val ref = remoteUrl?.let { client.parseRepoRef(it) }
                if (ref == null || bridge == null) {
                    fail("fatal: No GitHub remote '$remoteName' configured (use 'git remote add origin owner/repo').")
                    return state
                }
                val token = bridge.getGitHubToken()
                val res = client.cloneIntoWorkspace(
                    ref = ref,
                    branch = git.headBranch,
                    targetFolder = ref.repo,
                    token = token,
                    bridge = bridge
                )
                if (res["ok"] != true) {
                    fail((res["error_message"] as? String) ?: "git $sub failed")
                    return state
                }
                @Suppress("UNCHECKED_CAST")
                val committed = (res["committed_tree"] as? Map<String, String>).orEmpty()
                if (sub == "pull" && committed.isNotEmpty()) {
                    val sha = computeSha("pull:${ref.fullName}:${System.nanoTime()}")
                    val commit = TerminalGitCommit(
                        sha = sha,
                        parentSha = git.headSha,
                        branch = git.headBranch,
                        author = "GitHub <noreply@github.com>",
                        timestampMs = System.currentTimeMillis(),
                        message = "Pull ${ref.fullName}@${git.headBranch}",
                        files = headTree + committed
                    )
                    out.add(TerminalOutputLine(nextId(), "Pulled ${committed.size} file(s) from ${ref.fullName}@${git.headBranch}", TerminalLineTone.SUCCESS))
                    return state.copy(
                        gitState = git.copy(
                            branches = git.branches + (git.headBranch to sha),
                            commits = git.commits + (sha to commit)
                        )
                    )
                }
                out.add(TerminalOutputLine(nextId(), "Fetched ${ref.fullName}@${git.headBranch}", TerminalLineTone.SUCCESS))
                return state
            }
            "push" -> {
                val remoteName = args.drop(1).firstOrNull { !it.startsWith("-") && it !in git.branches.keys } ?: "origin"
                val remoteUrl = git.remotes[remoteName]
                val client = bridge?.gitHubClient() ?: com.example.data.service.GitHubApiClient()
                val ref = remoteUrl?.let { client.parseRepoRef(it) }
                if (ref == null || bridge == null) {
                    fail("fatal: No GitHub remote '$remoteName' configured (use 'git remote add origin owner/repo').")
                    return state
                }
                val token = bridge.getGitHubToken()
                if (token.isNullOrBlank()) {
                    fail("fatal: GitHub authentication required to push (run 'gh auth login <PAT>' or connect in Assistant Tools).")
                    return state
                }
                val prefix = "${ref.repo}/"
                val filesToPush = workTree.entries.filter { (p, _) -> p.startsWith(prefix) || p in headTree.keys }
                if (filesToPush.isEmpty()) {
                    out.add(TerminalOutputLine(nextId(), "Everything up-to-date", TerminalLineTone.SUCCESS))
                    return state
                }
                var pushed = 0
                val lastCommitMsg = git.headSha?.let { git.commits[it]?.message } ?: "Push from Luna.OsX"
                for ((path, content) in filesToPush.take(25)) {
                    val remotePath = path.removePrefix(prefix)
                    val pushRes = client.commitAndPushFile(
                        ref = ref,
                        branch = git.headBranch,
                        path = remotePath,
                        content = content,
                        message = lastCommitMsg,
                        token = token
                    )
                    if (pushRes["ok"] == true) {
                        pushed++
                    } else {
                        fail((pushRes["error_message"] as? String) ?: "Failed pushing $remotePath")
                        return state
                    }
                }
                out.add(TerminalOutputLine(nextId(), "Pushed $pushed file(s) to ${ref.fullName}@${git.headBranch}", TerminalLineTone.SUCCESS))
                return state
            }
            else -> {
                fail("git: '$sub' is not a git command. See 'help git'.")
                return state
            }
        }
    }

    private suspend fun runFetchCommand(
        args: List<String>,
        bridge: CapabilityRuntimeBridge,
        out: MutableList<TerminalOutputLine>,
        fail: (String) -> Unit
    ): Boolean {
        val url = args.firstOrNull { !it.startsWith("-") }
        if (url.isNullOrBlank()) {
            fail("usage: fetch <url>")
            return true
        }
        val res = bridge.webEngine().fetchUrl(rawUrl = url)
        if (!res.ok) {
            fail("${res.errorCode ?: "FETCH_ERROR"}: ${res.errorMessage ?: "Failed fetching $url"}")
            return true
        }
        out.add(TerminalOutputLine(nextId(), "HTTP ${res.statusCode} · ${res.finalUrl} (${res.bytesRead} bytes)", TerminalLineTone.INFO))
        res.body.take(8_000).lines().take(120).forEach { line ->
            out.add(TerminalOutputLine(nextId(), line))
        }
        return false
    }

    private suspend fun runScrapeCommand(
        args: List<String>,
        bridge: CapabilityRuntimeBridge,
        out: MutableList<TerminalOutputLine>,
        fail: (String) -> Unit
    ): Boolean {
        val url = args.firstOrNull { !it.startsWith("-") }
        if (url.isNullOrBlank()) {
            fail("usage: scrape <url> [css_selector]")
            return true
        }
        val selector = args.drop(1).firstOrNull { !it.startsWith("-") }
        val res = bridge.webEngine().scrapePage(rawUrl = url, cssSelector = selector)
        if (!res.ok) {
            fail("${res.errorCode ?: "SCRAPE_ERROR"}: ${res.errorMessage ?: "Failed scraping $url"}")
            return true
        }
        out.add(TerminalOutputLine(nextId(), "Title: ${res.title.ifBlank { res.finalUrl }} (HTTP ${res.statusCode})", TerminalLineTone.INFO))
        out.add(TerminalOutputLine(nextId(), "Headings: ${res.headings.size}  Links: ${res.links.size}  Tables: ${res.tables.size}", TerminalLineTone.SUCCESS))
        if (res.selectorMatches.isNotEmpty()) {
            out.add(TerminalOutputLine(nextId(), "Selector matches (${res.selectorMatches.size}):", TerminalLineTone.INFO))
            res.selectorMatches.take(25).forEach { m ->
                out.add(TerminalOutputLine(nextId(), "  [${m["tag"]}] ${m["text"]}"))
            }
        } else {
            res.readableText.take(6_000).lines().take(80).forEach { line ->
                out.add(TerminalOutputLine(nextId(), line))
            }
        }
        return false
    }

    private suspend fun runWebSearchCommand(
        args: List<String>,
        bridge: CapabilityRuntimeBridge,
        out: MutableList<TerminalOutputLine>,
        fail: (String) -> Unit
    ): Boolean {
        val query = args.joinToString(" ").trim()
        if (query.isEmpty()) {
            fail("usage: websearch <query>")
            return true
        }
        val res = bridge.webEngine().searchWeb(query)
        if (!res.ok) {
            fail("${res.errorCode ?: "SEARCH_ERROR"}: ${res.errorMessage ?: "Search failed"}")
            return true
        }
        out.add(TerminalOutputLine(nextId(), "Web search: '$query' (${res.results.size} result(s))", TerminalLineTone.INFO))
        res.results.forEach { hit ->
            out.add(TerminalOutputLine(nextId(), "${hit.rank}. ${hit.title}", TerminalLineTone.SUCCESS))
            out.add(TerminalOutputLine(nextId(), "   ${hit.url}"))
            if (hit.snippet.isNotBlank()) out.add(TerminalOutputLine(nextId(), "   ${hit.snippet}"))
        }
        return false
    }

    private suspend fun runBrowserCommand(
        args: List<String>,
        bridge: CapabilityRuntimeBridge,
        out: MutableList<TerminalOutputLine>,
        fail: (String) -> Unit
    ): Boolean {
        val first = args.firstOrNull()?.trim().orEmpty()
        val action: String
        val url: String?
        val target: String?
        val value: String?
        when (first.lowercase()) {
            "" -> {
                action = "status"; url = null; target = null; value = null
            }
            "status", "close", "back", "forward", "reload", "dom", "extract_dom" -> {
                action = if (first.equals("dom", true)) "extract_dom" else first.lowercase()
                url = null; target = null; value = null
            }
            "open" -> {
                action = "open"; url = args.getOrNull(1); target = null; value = null
            }
            "click" -> {
                action = "click"; url = null; target = args.drop(1).joinToString(" "); value = null
            }
            "fill" -> {
                action = "fill"; url = null; target = args.getOrNull(1); value = args.drop(2).joinToString(" ")
            }
            else -> {
                action = "open"; url = first; target = null; value = null
            }
        }
        val res = bridge.browserControl(action = action, url = url, target = target, value = value)
        if (res["ok"] == false) {
            fail((res["error_message"] as? String) ?: "browser $action failed")
            return true
        }
        out.add(TerminalOutputLine(nextId(), (res["summary"] as? String) ?: "browser $action ok", TerminalLineTone.SUCCESS))
        val dom = res["dom_text"] as? String
        if (!dom.isNullOrBlank()) {
            dom.lines().take(35).forEach { out.add(TerminalOutputLine(nextId(), it)) }
        }
        return false
    }

    private suspend fun runGhCommand(
        args: List<String>,
        state: TerminalSessionState,
        bridge: CapabilityRuntimeBridge,
        overlay: VfsOverlay,
        out: MutableList<TerminalOutputLine>,
        fail: (String) -> Unit
    ): Pair<TerminalSessionState, Boolean> {
        val sub = args.firstOrNull()?.lowercase()
        val client = bridge.gitHubClient()
        val token = bridge.getGitHubToken()
        when (sub) {
            null, "status" -> {
                if (token.isNullOrBlank()) {
                    out.add(TerminalOutputLine(nextId(), "GitHub: not authenticated (use 'gh auth login <PAT>')", TerminalLineTone.WARN))
                } else {
                    val user = client.getAuthenticatedUser(token)
                    out.add(TerminalOutputLine(nextId(), (user["summary"] as? String) ?: "GitHub connected", TerminalLineTone.SUCCESS))
                }
                return state to false
            }
            "auth" -> {
                val op = args.getOrNull(1)?.lowercase()
                when (op) {
                    "login" -> {
                        val pat = args.getOrNull(2).orEmpty().trim()
                        if (pat.isEmpty()) {
                            fail("usage: gh auth login <personal_access_token>")
                            return state to true
                        }
                        val verify = client.getAuthenticatedUser(pat)
                        if (verify["ok"] != true) {
                            fail((verify["error_message"] as? String) ?: "GitHub authentication failed")
                            return state to true
                        }
                        val login = (verify["login"] as? String).orEmpty()
                        bridge.saveGitHubToken(pat, login)
                        out.add(TerminalOutputLine(nextId(), "Authenticated with GitHub as @$login (encrypted)", TerminalLineTone.SUCCESS))
                        return state to false
                    }
                    "logout" -> {
                        bridge.clearGitHubToken()
                        out.add(TerminalOutputLine(nextId(), "Cleared stored GitHub credentials.", TerminalLineTone.INFO))
                        return state to false
                    }
                    else -> {
                        if (token.isNullOrBlank()) {
                            out.add(TerminalOutputLine(nextId(), "Not logged into GitHub. Run 'gh auth login <token>'.", TerminalLineTone.WARN))
                        } else {
                            val u = client.getAuthenticatedUser(token)
                            out.add(TerminalOutputLine(nextId(), (u["summary"] as? String) ?: "Logged in", TerminalLineTone.SUCCESS))
                        }
                        return state to false
                    }
                }
            }
            "repo" -> {
                val op = args.getOrNull(1)?.lowercase()
                when (op) {
                    "list" -> {
                        val owner = args.getOrNull(2)
                        val res = client.listRepositories(owner = owner, token = token)
                        if (res["ok"] != true) {
                            fail((res["error_message"] as? String) ?: "Failed listing repos")
                            return state to true
                        }
                        @Suppress("UNCHECKED_CAST")
                        val repos = (res["repositories"] as? List<Map<String, Any?>>).orEmpty()
                        repos.forEach { r ->
                            out.add(TerminalOutputLine(nextId(), "${r["full_name"]}  ★${r["stargazers_count"]}  [${r["default_branch"]}]  ${r["description"]}", TerminalLineTone.INFO))
                        }
                        return state to false
                    }
                    "clone" -> {
                        val next = runGit(listOf("clone") + args.drop(2), state, TerminalWorkspaceSnapshot("Luna", "luna@local", "Code", null, bridge.listNodes(), { emptyMap() }), overlay, null, bridge, out, fail)
                        bridge.updateGitState(next.gitState)
                        return next to false
                    }
                    "search" -> {
                        val query = args.drop(2).joinToString(" ").trim()
                        val res = client.searchRepositories(query = query, token = token)
                        if (res["ok"] != true) {
                            fail((res["error_message"] as? String) ?: "Search failed")
                            return state to true
                        }
                        @Suppress("UNCHECKED_CAST")
                        val repos = (res["repositories"] as? List<Map<String, Any?>>).orEmpty()
                        repos.forEach { r ->
                            out.add(TerminalOutputLine(nextId(), "${r["full_name"]}  ★${r["stargazers_count"]}  ${r["description"]}", TerminalLineTone.INFO))
                        }
                        return state to false
                    }
                    else -> {
                        fail("usage: gh repo [list [owner] | search <q> | clone <owner/repo>]")
                        return state to true
                    }
                }
            }
            "issue" -> {
                val op = args.getOrNull(1)?.lowercase() ?: "list"
                val repoArg = args.getOrNull(2).orEmpty()
                val ref = client.parseRepoRef(repoArg)
                if (ref == null) {
                    fail("usage: gh issue list <owner/repo> | gh issue create <owner/repo> <title> [body]")
                    return state to true
                }
                if (op == "create") {
                    val title = args.getOrNull(3).orEmpty()
                    val body = args.drop(4).joinToString(" ")
                    val res = client.createIssue(ref, title, body, token.orEmpty())
                    if (res["ok"] != true) {
                        fail((res["error_message"] as? String) ?: "Issue creation failed")
                        return state to true
                    }
                    out.add(TerminalOutputLine(nextId(), (res["summary"] as? String) ?: "Created issue", TerminalLineTone.SUCCESS))
                } else {
                    val res = client.listIssues(ref, token = token)
                    if (res["ok"] != true) {
                        fail((res["error_message"] as? String) ?: "Failed listing issues")
                        return state to true
                    }
                    @Suppress("UNCHECKED_CAST")
                    (res["issues"] as? List<Map<String, Any?>>).orEmpty().forEach { iss ->
                        out.add(TerminalOutputLine(nextId(), "#${iss["number"]} [${iss["state"]}] ${iss["title"]} (@${iss["author"]})", TerminalLineTone.INFO))
                    }
                }
                return state to false
            }
            "pr" -> {
                val repoArg = args.getOrNull(2).orEmpty()
                val ref = client.parseRepoRef(repoArg)
                if (ref == null) {
                    fail("usage: gh pr list <owner/repo>")
                    return state to true
                }
                val res = client.listPullRequests(ref, token = token)
                if (res["ok"] != true) {
                    fail((res["error_message"] as? String) ?: "Failed listing PRs")
                    return state to true
                }
                @Suppress("UNCHECKED_CAST")
                (res["pull_requests"] as? List<Map<String, Any?>>).orEmpty().forEach { pr ->
                    out.add(TerminalOutputLine(nextId(), "PR #${pr["number"]} ${pr["title"]} (${pr["head"]} -> ${pr["base"]})", TerminalLineTone.INFO))
                }
                return state to false
            }
            else -> {
                fail("gh: unknown subcommand '$sub'. Try: gh auth | gh repo | gh issue | gh pr | gh status")
                return state to true
            }
        }
    }

    private suspend fun applyTreeSnapshot(
        targetFiles: Map<String, String>,
        overlay: VfsOverlay,
        actions: TerminalWorkspaceActions?
    ) {
        for ((relPath, text) in targetFiles) {
            val existing = overlay.resolveNodeByRelPath(relPath)
            if (existing != null) {
                if (overlay.readText(existing) != text) {
                    overlay.writeFile(existing.id, existing, text, inferLang(existing.name))
                    actions?.updateFileText(existing, text, inferLang(existing.name))
                }
            } else {
                val fileName = relPath.substringAfterLast('/')
                val type = inferNodeType(fileName)
                val lang = inferLang(fileName)
                val contentMap = contentMapForText(type, text, lang)
                val created = actions?.createFile(type, "root", fileName, contentMap)
                val synthetic = created ?: LumenNode(
                    id = "vfs_${nextId()}",
                    kind = "file",
                    type = type.wire,
                    name = fileName,
                    parent = "root",
                    content = contentMap
                )
                overlay.addNode(synthetic, text)
            }
        }
    }

    private fun computeDirtyCount(git: TerminalGitState, overlay: VfsOverlay): Int {
        if (!git.initialized) return 0
        val work = overlay.workTreeSnapshot()
        val head = git.headFiles
        val stagedCount = git.staged.size
        val unstagedCount = (work.keys + head.keys).count { p ->
            val target = if (git.staged.containsKey(p)) git.staged[p] else head[p]
            work[p] != target
        }
        return max(stagedCount, 0) + unstagedCount
    }

    private fun effectiveStagedTree(git: TerminalGitState): Map<String, String> =
        buildCommittedTree(git.headFiles, git.staged)

    private fun buildCommittedTree(head: Map<String, String>, staged: Map<String, String?>): Map<String, String> {
        val out = head.toMutableMap()
        staged.forEach { (k, v) ->
            if (v == null) out.remove(k) else out[k] = v
        }
        return out
    }

    private fun diffKeys(a: Map<String, String>, b: Map<String, String>): List<Pair<String, String>> {
        val out = mutableListOf<Pair<String, String>>()
        (a.keys + b.keys).sorted().forEach { path ->
            val av = a[path]
            val bv = b[path]
            when {
                av == null && bv != null -> out.add(path to "new file")
                av != null && bv == null -> out.add(path to "deleted")
                av != bv -> out.add(path to "modified")
            }
        }
        return out
    }

    private fun appendUnifiedDiff(
        path: String,
        before: String,
        after: String,
        out: MutableList<TerminalOutputLine>
    ) {
        out.add(TerminalOutputLine(nextId(), "--- a/$path", TerminalLineTone.DIFF_HUNK))
        out.add(TerminalOutputLine(nextId(), "+++ b/$path", TerminalLineTone.DIFF_HUNK))
        val oldLines = if (before.isEmpty()) emptyList() else before.lines()
        val newLines = if (after.isEmpty()) emptyList() else after.lines()

        // Simple LCS line diff
        val m = oldLines.size
        val n = newLines.size
        val dp = Array(m + 1) { IntArray(n + 1) }
        for (i in m - 1 downTo 0) {
            for (j in n - 1 downTo 0) {
                dp[i][j] = if (oldLines[i] == newLines[j]) dp[i + 1][j + 1] + 1 else max(dp[i + 1][j], dp[i][j + 1])
            }
        }
        out.add(TerminalOutputLine(nextId(), "@@ -1,$m +1,$n @@", TerminalLineTone.DIFF_HUNK))
        var i = 0
        var j = 0
        while (i < m && j < n) {
            if (oldLines[i] == newLines[j]) {
                out.add(TerminalOutputLine(nextId(), " ${oldLines[i]}", TerminalLineTone.NORMAL))
                i++; j++
            } else if (dp[i + 1][j] >= dp[i][j + 1]) {
                out.add(TerminalOutputLine(nextId(), "-${oldLines[i]}", TerminalLineTone.DIFF_DEL))
                i++
            } else {
                out.add(TerminalOutputLine(nextId(), "+${newLines[j]}", TerminalLineTone.DIFF_ADD))
                j++
            }
        }
        while (i < m) {
            out.add(TerminalOutputLine(nextId(), "-${oldLines[i]}", TerminalLineTone.DIFF_DEL))
            i++
        }
        while (j < n) {
            out.add(TerminalOutputLine(nextId(), "+${newLines[j]}", TerminalLineTone.DIFF_ADD))
            j++
        }
    }

    private fun walkCommitChain(startSha: String?, commits: Map<String, TerminalGitCommit>): List<TerminalGitCommit> {
        val list = mutableListOf<TerminalGitCommit>()
        var cur = startSha
        val seen = mutableSetOf<String>()
        while (cur != null && seen.add(cur)) {
            val c = commits[cur] ?: break
            list.add(c)
            cur = c.parentSha
        }
        return list
    }

    private fun isAncestor(candidateSha: String, tipSha: String, commits: Map<String, TerminalGitCommit>): Boolean {
        val queue = ArrayDeque<String>()
        val seen = mutableSetOf<String>()
        queue.add(tipSha)
        while (queue.isNotEmpty()) {
            val cur = queue.removeFirst()
            if (cur == candidateSha) return true
            if (!seen.add(cur)) continue
            val c = commits[cur] ?: continue
            c.parentSha?.let { queue.add(it) }
            c.secondParentSha?.let { queue.add(it) }
        }
        return false
    }

    private fun findLca(aSha: String, bSha: String, commits: Map<String, TerminalGitCommit>): String? {
        val ancestorsA = mutableSetOf<String>()
        val qa = ArrayDeque<String>()
        qa.add(aSha)
        while (qa.isNotEmpty()) {
            val cur = qa.removeFirst()
            if (!ancestorsA.add(cur)) continue
            val c = commits[cur] ?: continue
            c.parentSha?.let { qa.add(it) }
            c.secondParentSha?.let { qa.add(it) }
        }
        val qb = ArrayDeque<String>()
        val seenB = mutableSetOf<String>()
        qb.add(bSha)
        while (qb.isNotEmpty()) {
            val cur = qb.removeFirst()
            if (cur in ancestorsA) return cur
            if (!seenB.add(cur)) continue
            val c = commits[cur] ?: continue
            c.parentSha?.let { qb.add(it) }
            c.secondParentSha?.let { qb.add(it) }
        }
        return null
    }

    private fun resolveCommitRef(ref: String, git: TerminalGitState): TerminalGitCommit? {
        if (ref == "HEAD") return git.headSha?.let { git.commits[it] }
        if (ref.startsWith("HEAD~")) {
            val steps = ref.removePrefix("HEAD~").toIntOrNull() ?: 1
            var cur = git.headSha
            repeat(steps) { cur = cur?.let { git.commits[it]?.parentSha } }
            return cur?.let { git.commits[it] }
        }
        git.branches[ref]?.let { return git.commits[it] }
        git.tags[ref]?.let { return git.commits[it] }
        git.commits[ref]?.let { return it }
        return git.commits.entries.firstOrNull { it.key.startsWith(ref) }?.value
    }

    private fun computeSha(seed: String): String {
        val digest = MessageDigest.getInstance("SHA-1").digest(seed.toByteArray())
        return digest.joinToString("") { "%02x".format(it) }
    }

    private fun appendTreeLines(
        folderId: String,
        indent: String,
        overlay: VfsOverlay,
        out: MutableList<TerminalOutputLine>,
        depth: Int = 0
    ) {
        if (depth > 8) return
        val children = overlay.childrenOf(folderId)
            .sortedWith(compareByDescending<LumenNode> { it.isFolder }.thenBy { it.name.lowercase() })
        children.forEachIndexed { idx, child ->
            val last = idx == children.lastIndex
            val branch = if (last) "└── " else "├── "
            val label = if (child.isFolder) "${child.name}/" else child.name
            out.add(TerminalOutputLine(nextId(), "$indent$branch$label", if (child.isFolder) TerminalLineTone.INFO else TerminalLineTone.NORMAL))
            if (child.isFolder) {
                val childIndent = indent + if (last) "    " else "│   "
                appendTreeLines(child.id, childIndent, overlay, out, depth + 1)
            }
        }
    }

    private fun resolveLinesInput(
        fileArg: String?,
        stdin: List<String>?,
        state: TerminalSessionState,
        overlay: VfsOverlay,
        bridge: CapabilityRuntimeBridge,
        fail: (String) -> Unit
    ): List<String>? = when {
        fileArg != null -> {
            val node = overlay.resolveNode(state.cwdFolderId, fileArg)
            if (node == null || node.isFolder) {
                fail("$fileArg: No such file")
                null
            } else readNodeTextWithBridge(node, overlay, bridge).lines()
        }
        stdin != null -> stdin
        else -> {
            fail("missing input")
            null
        }
    }

    private fun formatLongEntry(node: LumenNode, sizeBytes: Int): String {
        val mode = if (node.isFolder) "drwxr-xr-x" else "-rw-r--r--"
        val kind = if (node.isFolder) "dir " else node.nodeType.wire.padEnd(4)
        val name = if (node.isFolder) "${node.name}/" else node.name
        return "$mode  $kind  ${sizeBytes.toString().padStart(6)}  $name"
    }

    private fun buildHelpLines(topic: String?): List<TerminalOutputLine> = when (topic?.lowercase()) {
        "git" -> listOf(
            TerminalOutputLine(nextId(), "Git commands (backed by your live Luna.OsX workspace):", TerminalLineTone.INFO),
            TerminalOutputLine(nextId(), "  git init | status | add <file|.> | commit -m \"msg\" | commit -am \"msg\""),
            TerminalOutputLine(nextId(), "  git log [--oneline] [-n N] | diff [--staged] [file] | show [ref]"),
            TerminalOutputLine(nextId(), "  git branch [name|-d name] | checkout [-b] <branch> | switch [-c] <branch>"),
            TerminalOutputLine(nextId(), "  git merge <branch> | stash [push|pop|list] | reset [--hard] [HEAD~1] | tag [name]"),
            TerminalOutputLine(nextId(), "  git remote [-v|add|remove] | clone <owner/repo> | fetch | pull | push"),
            TerminalOutputLine(nextId(), "  gh auth [login <PAT>|status|logout] | gh repo [list|search|clone] | gh issue | gh pr")
        )
        "repl" -> listOf(
            TerminalOutputLine(nextId(), "Interactive REPL & Script Runner:", TerminalLineTone.INFO),
            TerminalOutputLine(nextId(), "  repl | js | node           Enter interactive REPL mode (.vars, .clear, .exit)"),
            TerminalOutputLine(nextId(), "  eval <expr>                Evaluate expression (let/const, Math.*, JSON.*, arrays)"),
            TerminalOutputLine(nextId(), "  run [file]                 Execute script or launch HTML WebView preview")
        )
        "cap", "app" -> listOf(
            TerminalOutputLine(nextId(), "Luna.OsX Capabilities & Sandbox CLI (capabilities/ ← single source of truth):", TerminalLineTone.INFO),
            TerminalOutputLine(nextId(), "  app cap --list [--json]             List all capabilities from single registry"),
            TerminalOutputLine(nextId(), "  app cap describe <id> [--json]      Inspect params, annotations, returns, preconditions"),
            TerminalOutputLine(nextId(), "  app cap fs.read_tree --json         Read workspace VFS tree as structured JSON"),
            TerminalOutputLine(nextId(), "  app cap proc.spawn command=\"...\"    Spawn real sandboxed OS process in snapshot"),
            TerminalOutputLine(nextId(), "  app cap proc.status pid=<id>        Inspect running/finished process & streams"),
            TerminalOutputLine(nextId(), "  app cap proc.cancel pid=<id>        Cancel running sandboxed OS process"),
            TerminalOutputLine(nextId(), "  app cap workspace.snapshot_create   Capture SHA-256 point-in-time snapshot"),
            TerminalOutputLine(nextId(), "  app mcp tools/list                  Emit MCP JSON-RPC 2.0 tools/list manifest")
        )
        else -> listOf(
            TerminalOutputLine(nextId(), "Luna.OsX Terminal (lsh 4.0) — Unified Operating Environment", TerminalLineTone.INFO),
            TerminalOutputLine(nextId(), "  External: ext [devices|mount|unmount|ls|cat|write|mkdir|rm|xxd|sha256|cp|export]  lsusb  lsblk  df  /mnt/<dev>/path"),
            TerminalOutputLine(nextId(), "  Files:    ls [-l]  cd <dir>  pwd  tree  cat  head  tail  wc  touch  mkdir  cp  mv  rm  edit  stat"),
            TerminalOutputLine(nextId(), "  Streams:  jq '<filter>'  sed [-i] 's/a/b/g'  awk  cut  tr  diff  xxd  sha256sum  base64  tee  xargs"),
            TerminalOutputLine(nextId(), "  Shell:    alias  macro [save|run|list]  mark/jump  $(cmd)  for x in ..; do ..; done  if/test"),
            TerminalOutputLine(nextId(), "  Search:   grep [-incv] <pattern> [file|dir]   find [path] [-name glob] [-type f|d]"),
            TerminalOutputLine(nextId(), "  Git/GH:   git [status|add|commit|diff|log|branch|remote|clone|pull|push]  gh [auth|repo|issue|pr]"),
            TerminalOutputLine(nextId(), "  Web:      fetch <url>   scrape <url> [css]   websearch <q>   browse [open <url>|dom|click|fill|close]"),
            TerminalOutputLine(nextId(), "  Sandbox:  sandbox [-b] <cmd>   ps   kill <pid>   snapshot [create|list|diff|restore]"),
            TerminalOutputLine(nextId(), "  OS/Dev:   bg  services  ipc  hw  sensors  diag  recover  device  order  jobs  sys  top"),
            TerminalOutputLine(nextId(), "  Control:  ui [inspect|space <tab>|ring|theme|toast]  media create [name]  plugin [search|install|list|run]  remote [status|start|takeover|approve|kill]"),
            TerminalOutputLine(nextId(), "  REPL/MCP: repl  eval <expr>  run [file]  app cap --list [--json]  app mcp tools/list")
        )
    }

    private fun buildStandaloneBridge(
        state: TerminalSessionState,
        snapshot: TerminalWorkspaceSnapshot,
        overlay: VfsOverlay,
        actions: TerminalWorkspaceActions?
    ): CapabilityRuntimeBridge = object : CapabilityRuntimeBridge {
        override val activeSpace: LumenSpace = LumenSpace.CODE
        override val activeNode: LumenNode? = snapshot.activeCodeNode
        override val isDarkTheme: Boolean = snapshot.isDarkTheme
        override val focusMode: Boolean = false
        override val liteMode: Boolean = false
        override val desktopModeActive: Boolean = false
        override val gitBranch: String = state.gitState.headBranch
        override val cwdFolderId: String = state.cwdFolderId
        override val cwdPath: String = cwdDisplayPath(state.cwdFolderId, overlay.allNodes())

        override fun listNodes(includeTrashed: Boolean): List<LumenNode> =
            if (includeTrashed) snapshot.nodes else overlay.allNodes()

        override fun readNodeContent(node: LumenNode): Map<String, Any?> =
            snapshot.contentProvider(node)

        override fun readNodePlainText(node: LumenNode): String = overlay.readText(node)

        override fun nodePath(node: LumenNode): String = overlay.pathOf(node)

        override fun resolveNode(rawPath: String): LumenNode? =
            overlay.resolveNode(state.cwdFolderId, rawPath) ?: overlay.resolveNodeByRelPath(rawPath)

        override fun resolveFolderId(rawPath: String?): String? {
            val clean = rawPath?.trim().orEmpty()
            if (clean.isEmpty() || clean == "/" || clean == "~") return "root"
            if (clean == ".") return state.cwdFolderId
            if (clean == "..") return overlay.parentOf(state.cwdFolderId)
            return overlay.resolveNode(state.cwdFolderId, clean)?.takeIf { it.isFolder }?.id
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
                    val prev = overlay.readText(existing)
                    if (prev.isEmpty()) contentText else "$prev\n$contentText"
                } else contentText
                val lang = inferLangForFileName(existing.name)
                overlay.writeFile(existing.id, existing, updated, lang)
                actions?.updateFileText(existing, updated, lang)
                return WriteFileOutcome(
                    node = existing,
                    path = overlay.pathOf(existing),
                    created = false,
                    bytesWritten = updated.length
                )
            }
            val cleanName = rawPath.substringAfterLast('/').ifBlank { "untitled.txt" }
            val parentPart = rawPath.substringBeforeLast('/', "")
            val targetParentId = if (parentPart.isNotEmpty() && parentPart != rawPath) {
                resolveFolderId(parentPart) ?: state.cwdFolderId
            } else {
                state.cwdFolderId
            }
            val type = inferTypeForFileName(cleanName)
            val lang = inferLangForFileName(cleanName)
            val contentMap = contentMapForText(type, contentText, lang)
            val created = actions?.createFile(type, targetParentId, cleanName, contentMap)
            val synthetic = created ?: LumenNode(
                id = "vfs_${nextId()}",
                kind = "file",
                type = type.wire,
                name = cleanName,
                parent = targetParentId,
                content = contentMap
            )
            overlay.addNode(synthetic, contentText)
            return WriteFileOutcome(
                node = synthetic,
                path = overlay.pathOf(synthetic),
                created = true,
                bytesWritten = contentText.length
            )
        }

        override suspend fun trashNode(node: LumenNode): Boolean {
            overlay.removeNode(node.id)
            actions?.trashNode(node)
            return true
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
        ): SpawnedProcessRecord {
            return standaloneProcessManager.spawn(
                command = command,
                bridge = this,
                channel = CapabilityChannel.CLI,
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
        }

        override fun getProcessStatus(pid: Int): SpawnedProcessRecord? =
            standaloneProcessManager.getStatus(pid)

        override suspend fun cancelProcess(pid: Int, force: Boolean, reason: String): SpawnedProcessRecord? =
            standaloneProcessManager.cancel(pid, force = force, reason = reason)

        override fun listProcesses(limit: Int, statusFilter: String?): List<SpawnedProcessRecord> =
            standaloneProcessManager.list(limit = limit, statusFilter = statusFilter)

        override suspend fun createWorkspaceSnapshot(
            label: String,
            channel: CapabilityChannel,
            materialize: Boolean
        ): WorkspaceSnapshot = standaloneSnapshotStore.capture(
            bridge = this,
            label = label,
            channel = channel,
            materializeDir = if (materialize) java.io.File(SandboxedProcessManager.defaultSandboxBaseDir(), "snap_${System.currentTimeMillis()}") else null
        )

        override fun listWorkspaceSnapshots(limit: Int): List<WorkspaceSnapshot> =
            standaloneSnapshotStore.list(limit)

        override fun diffWorkspaceSnapshot(fromSnapshotId: String, toSnapshotId: String?): SnapshotDiffResult? =
            standaloneSnapshotStore.diff(fromSnapshotId, toSnapshotId, this)

        override suspend fun restoreWorkspaceSnapshot(snapshotId: String): SnapshotRestoreOutcome? =
            standaloneSnapshotStore.restore(snapshotId, this, CapabilityChannel.CLI)

        private val localEnv = linkedMapOf<String, String>().apply { putAll(state.env) }

        override fun osEnvironment(): Map<String, String> = localEnv.toMap()

        override fun setOsEnvVar(key: String, value: String?): Map<String, String> {
            if (value == null) localEnv.remove(key) else localEnv[key] = value
            return localEnv.toMap()
        }

        override suspend fun createDirectory(rawPath: String): MkdirOutcome {
            val clean = rawPath.trim().removeSuffix("/").removePrefix("~/").removePrefix("/")
            val existing = resolveNode(clean)?.takeIf { it.isFolder }
            if (existing != null) return MkdirOutcome(existing, overlay.pathOf(existing), created = false)
            val folderName = clean.substringAfterLast('/')
            val parentPart = clean.substringBeforeLast('/', "")
            val targetParentId = if (parentPart.isNotEmpty() && parentPart != clean) {
                resolveFolderId(parentPart) ?: state.cwdFolderId
            } else {
                state.cwdFolderId
            }
            val created = actions?.createFolder(targetParentId, folderName)
            val synthetic = created ?: LumenNode(
                id = "dir_${nextId()}",
                kind = "folder",
                type = LumenNodeType.FOLDER.wire,
                name = folderName,
                parent = targetParentId
            )
            overlay.addNode(synthetic, "")
            return MkdirOutcome(synthetic, overlay.pathOf(synthetic), created = true)
        }

        override suspend fun moveOrRenameNode(sourcePath: String, targetPath: String): MoveRenameOutcome? {
            val src = resolveNode(sourcePath) ?: return null
            val fromPath = overlay.pathOf(src)
            val dstFolder = resolveNode(targetPath)?.takeIf { it.isFolder }
            val (targetParent, newName) = if (dstFolder != null) {
                dstFolder.id to src.name
            } else {
                val clean = targetPath.trim().removePrefix("~/").removePrefix("/")
                val parentPart = clean.substringBeforeLast('/', "")
                val resolvedParent = if (parentPart.isNotEmpty() && parentPart != clean) {
                    resolveFolderId(parentPart) ?: state.cwdFolderId
                } else state.cwdFolderId
                resolvedParent to clean.substringAfterLast('/').ifBlank { src.name }
            }
            overlay.moveNode(src.id, targetParent, newName)
            actions?.renameOrMoveNode(src, targetParent, newName)
            val updated = src.copy(parent = targetParent, name = newName)
            return MoveRenameOutcome(updated, fromPath, overlay.pathOf(updated))
        }

        override suspend fun setNodeFavorite(rawPath: String, favorite: Boolean?): Pair<LumenNode, Boolean>? {
            val node = resolveNode(rawPath) ?: return null
            val nextFav = favorite ?: !node.fav
            return node.copy(fav = nextFav) to nextFav
        }

        override fun currentPlan(): DirectorPlanSnapshot? = null
        override fun createPlan(intent: String, summary: String, actions: List<PlanRevisionAction>): DirectorPlanSnapshot? = null
        override fun revisePlan(reason: String, newSummary: String?, actions: List<PlanRevisionAction>): DirectorPlanSnapshot? = null
        override suspend fun setWorkspaceSetting(setting: String, enabled: Boolean?): String = "noop ($setting)"
        override suspend fun navigateSpace(spaceKey: String): Boolean = false
        override suspend fun openNode(node: LumenNode) {
            actions?.openNode(node)
        }
    }

    // ---- VFS Overlay for real-time chained operations & Git ----

    private fun buildVfsOverlay(snapshot: TerminalWorkspaceSnapshot): VfsOverlay {
        val active = snapshot.nodes.filter { !it.trashed }
        val texts = mutableMapOf<String, String>()
        val langs = mutableMapOf<String, String>()
        active.forEach { n ->
            if (!n.isFolder) {
                val map = snapshot.contentProvider(n)
                texts[n.id] = extractReadableText(n, map)
                langs[n.id] = (map["lang"] as? String) ?: inferLang(n.name)
            }
        }
        return VfsOverlay(active.toMutableList(), texts, langs)
    }

    private fun extractReadableText(node: LumenNode, content: Map<String, Any?>): String = when (node.nodeType) {
        LumenNodeType.CODE -> content["text"] as? String ?: ""
        LumenNodeType.DOC -> {
            val html = content["html"] as? String ?: ""
            LumenPackage.htmlStripToPlain(html).ifBlank { html }
        }
        LumenNodeType.SHEET -> {
            val cells = LumenDefaults.mapToCells(content)
            cells.entries.sortedBy { it.key }.joinToString("\n") { (k, c) -> "$k=${c.v}" }
        }
        LumenNodeType.SLIDES -> {
            val deck = LumenDefaults.mapToDeck(content)
            deck.slides.mapIndexed { idx, s ->
                val text = s.els.joinToString(" | ") { LumenPackage.htmlStripToPlain(it.html) }
                "Slide ${idx + 1}: $text"
            }.joinToString("\n")
        }
        LumenNodeType.IMAGE -> "[Image asset: ${node.name}]"
        LumenNodeType.FOLDER -> ""
    }

    private class VfsOverlay(
        private val nodes: MutableList<LumenNode>,
        private val texts: MutableMap<String, String>,
        private val langs: MutableMap<String, String>
    ) {
        private val dirtyIds = mutableSetOf<String>()

        fun isDirty(id: String): Boolean = dirtyIds.contains(id)
        fun allNodes(): List<LumenNode> = nodes
        fun childrenOf(folderId: String): List<LumenNode> = nodes.filter { it.parent == folderId }

        fun parentOf(folderId: String): String =
            nodes.firstOrNull { it.id == folderId }?.parent ?: "root"

        fun allNodesUnder(rootId: String): List<LumenNode> {
            val result = mutableListOf<LumenNode>()
            fun walk(pid: String) {
                childrenOf(pid).forEach { c ->
                    result.add(c)
                    if (c.isFolder) walk(c.id)
                }
            }
            walk(rootId)
            return result
        }

        fun allFilesUnder(rootId: String): List<LumenNode> = allNodesUnder(rootId).filter { !it.isFolder }

        fun pathOf(node: LumenNode): String {
            val byId = nodes.associateBy { it.id }
            val parts = mutableListOf<String>()
            var cur: LumenNode? = node
            var guard = 0
            while (cur != null && guard++ < 32) {
                parts.add(0, cur.name)
                cur = if (cur.parent == "root") null else byId[cur.parent]
            }
            return parts.joinToString("/")
        }

        fun resolveNode(cwdId: String, rawPath: String): LumenNode? {
            val trimmed = rawPath.trim().removeSuffix("/")
            if (trimmed.isEmpty() || trimmed == ".") {
                return nodes.firstOrNull { it.id == cwdId }
            }
            val startId = if (trimmed.startsWith("/") || trimmed.startsWith("~/")) "root" else cwdId
            val clean = trimmed.removePrefix("~/").removePrefix("/")
            if (clean.isEmpty()) return null
            val parts = clean.split('/').filter { it.isNotEmpty() && it != "." }
            var curId = startId
            var lastNode: LumenNode? = null
            for (part in parts) {
                if (part == "..") {
                    curId = parentOf(curId)
                    lastNode = nodes.firstOrNull { it.id == curId }
                } else {
                    val match = childrenOf(curId).firstOrNull { it.name.equals(part, ignoreCase = false) }
                        ?: childrenOf(curId).firstOrNull { it.name.equals(part, ignoreCase = true) }
                        ?: return null
                    lastNode = match
                    curId = match.id
                }
            }
            return lastNode
        }

        fun resolveTargetInCwd(cwdId: String, rawPath: String): LumenNode? = resolveNode(cwdId, rawPath)

        fun resolveRelativePath(cwdId: String, rawPath: String): String? {
            val node = resolveNode(cwdId, rawPath)
            return if (node != null && !node.isFolder) pathOf(node) else rawPath.trim().removePrefix("./")
        }

        fun resolveNodeByRelPath(relPath: String): LumenNode? =
            nodes.firstOrNull { !it.isFolder && pathOf(it).equals(relPath, ignoreCase = true) }

        fun readText(node: LumenNode): String = texts[node.id] ?: ""
        fun langOf(node: LumenNode): String = langs[node.id] ?: inferLang(node.name)

        fun writeFile(id: String, node: LumenNode, text: String, lang: String) {
            texts[id] = text
            langs[id] = lang
            dirtyIds.add(id)
            val idx = nodes.indexOfFirst { it.id == id }
            if (idx >= 0) {
                nodes[idx] = node.copy(content = contentMapForText(node.nodeType, text, lang))
            }
        }

        fun addNode(node: LumenNode, text: String) {
            nodes.add(node)
            if (!node.isFolder) {
                texts[node.id] = text
                langs[node.id] = inferLang(node.name)
                dirtyIds.add(node.id)
            }
        }

        fun moveNode(id: String, targetParent: String, newName: String) {
            val idx = nodes.indexOfFirst { it.id == id }
            if (idx >= 0) nodes[idx] = nodes[idx].copy(parent = targetParent, name = newName)
        }

        fun removeNode(id: String) {
            nodes.removeAll { it.id == id }
            texts.remove(id)
        }

        fun workTreeSnapshot(): Map<String, String> =
            nodes.filter { !it.isFolder && it.nodeType != LumenNodeType.IMAGE }
                .associate { pathOf(it) to (texts[it.id] ?: "") }
    }

    // ---- Shell Lexing Helpers ----

    private fun splitTopLevelChains(input: String): List<String> {
        val rawParts = splitChains(input)
        val merged = mutableListOf<String>()
        var i = 0
        while (i < rawParts.size) {
            val part = rawParts[i]
            val lower = part.trim().lowercase()
            when {
                lower.startsWith("for ") && !lower.endsWith("done") -> {
                    val buf = mutableListOf(part)
                    var j = i + 1
                    while (j < rawParts.size) {
                        buf.add(rawParts[j])
                        if (rawParts[j].trim().lowercase() == "done" || rawParts[j].trim().lowercase().endsWith(" done")) break
                        j++
                    }
                    merged.add(buf.joinToString("; "))
                    i = j + 1
                }
                lower.startsWith("if ") && !lower.endsWith("fi") -> {
                    val buf = mutableListOf(part)
                    var j = i + 1
                    while (j < rawParts.size) {
                        buf.add(rawParts[j])
                        if (rawParts[j].trim().lowercase() == "fi" || rawParts[j].trim().lowercase().endsWith(" fi")) break
                        j++
                    }
                    merged.add(buf.joinToString("; "))
                    i = j + 1
                }
                else -> {
                    merged.add(part)
                    i++
                }
            }
        }
        return merged
    }

    private fun splitChains(input: String): List<String> {
        val out = mutableListOf<String>()
        val cur = StringBuilder()
        var quote: Char? = null
        var parenDepth = 0
        var i = 0
        while (i < input.length) {
            val c = input[i]
            if (quote != null) {
                cur.append(c)
                if (c == quote) quote = null
                i++
            } else if (c == '"' || c == '\'') {
                quote = c
                cur.append(c)
                i++
            } else if (c == '$' && i + 1 < input.length && input[i + 1] == '(') {
                parenDepth++
                cur.append("$(")
                i += 2
            } else if (c == ')' && parenDepth > 0) {
                parenDepth--
                cur.append(c)
                i++
            } else if (parenDepth == 0 && c == ';') {
                out.add(cur.toString().trim())
                cur.clear()
                i++
            } else if (parenDepth == 0 && c == '&' && i + 1 < input.length && input[i + 1] == '&') {
                out.add(cur.toString().trim())
                cur.clear()
                i += 2
            } else {
                cur.append(c)
                i++
            }
        }
        val tail = cur.toString().trim()
        if (tail.isNotEmpty()) out.add(tail)
        return out.filter { it.isNotEmpty() }
    }

    private fun extractRedirection(cmd: String): Triple<String, String?, String?> {
        var quote: Char? = null
        var idx = -1
        var mode: String? = null
        var i = 0
        while (i < cmd.length) {
            val c = cmd[i]
            if (quote != null) {
                if (c == quote) quote = null
            } else if (c == '"' || c == '\'') {
                quote = c
            } else if (c == '>') {
                idx = i
                if (i + 1 < cmd.length && cmd[i + 1] == '>') {
                    mode = ">>"
                    i++
                } else {
                    mode = ">"
                }
            }
            i++
        }
        if (idx < 0 || mode == null) return Triple(cmd, null, null)
        val left = cmd.substring(0, idx).trim()
        val right = cmd.substring(idx + mode.length).trim().removeSurrounding("\"").removeSurrounding("'")
        return if (right.isEmpty()) Triple(cmd, null, null) else Triple(left, mode, right)
    }

    private fun splitPipes(input: String): List<String> {
        val out = mutableListOf<String>()
        val cur = StringBuilder()
        var quote: Char? = null
        for (c in input) {
            if (quote != null) {
                cur.append(c)
                if (c == quote) quote = null
            } else if (c == '"' || c == '\'') {
                quote = c
                cur.append(c)
            } else if (c == '|') {
                out.add(cur.toString().trim())
                cur.clear()
            } else {
                cur.append(c)
            }
        }
        val tail = cur.toString().trim()
        if (tail.isNotEmpty()) out.add(tail)
        return out
    }

    private fun tokenizeCommand(input: String): List<String> {
        val tokens = mutableListOf<String>()
        val cur = StringBuilder()
        var quote: Char? = null
        var hasToken = false
        for (c in input) {
            if (quote != null) {
                if (c == quote) quote = null else cur.append(c)
                hasToken = true
            } else when {
                c == '"' || c == '\'' -> { quote = c; hasToken = true }
                c.isWhitespace() -> {
                    if (hasToken) {
                        tokens.add(cur.toString())
                        cur.clear()
                        hasToken = false
                    }
                }
                else -> { cur.append(c); hasToken = true }
            }
        }
        if (hasToken) tokens.add(cur.toString())
        return tokens
    }

    private fun tokenizeSimple(input: String): List<String> =
        input.trim().split(Regex("""\s+""")).filter { it.isNotEmpty() }

    private fun expandEnv(token: String, env: Map<String, String>): String {
        val varRegex = Regex("""\$\{([A-Za-z_?][A-Za-z0-9_]*)\}|\$([A-Za-z_?][A-Za-z0-9_]*)""")
        return varRegex.replace(token) { m ->
            val key = m.groupValues[1].ifEmpty { m.groupValues[2] }
            env[key] ?: m.value
        }
    }

    private fun globToRegex(glob: String): Regex {
        val escaped = buildString {
            append("^")
            glob.forEach { c ->
                when (c) {
                    '*' -> append(".*")
                    '?' -> append(".")
                    '.', '+', '(', ')', '[', ']', '{', '}', '^', '$', '|', '\\' -> append("\\$c")
                    else -> append(c)
                }
            }
            append("$")
        }
        return Regex(escaped, RegexOption.IGNORE_CASE)
    }

    private fun commonPrefix(items: List<String>): String {
        if (items.isEmpty()) return ""
        var prefix = items.first()
        for (item in items.drop(1)) {
            while (!item.startsWith(prefix, ignoreCase = true) && prefix.isNotEmpty()) {
                prefix = prefix.dropLast(1)
            }
        }
        return prefix
    }

    fun inferNodeType(fileName: String): LumenNodeType {
        val ext = fileName.substringAfterLast('.', "").lowercase()
        return when (ext) {
            "doc", "rtf" -> LumenNodeType.DOC
            "csv" -> LumenNodeType.SHEET
            else -> LumenNodeType.CODE
        }
    }

    fun inferLang(fileName: String): String {
        val ext = fileName.substringAfterLast('.', "").lowercase()
        return when (ext) {
            "html", "htm" -> "html"
            "js", "mjs" -> "js"
            "css" -> "css"
            "json" -> "json"
            "py" -> "py"
            "kt", "kts" -> "kt"
            "md", "markdown" -> "md"
            else -> "txt"
        }
    }

    fun contentMapForText(type: LumenNodeType, text: String, lang: String): Map<String, Any?> = when (type) {
        LumenNodeType.DOC -> mapOf("html" to "<p>${text.replace("\n", "</p><p>")}</p>")
        else -> mapOf("text" to text, "lang" to lang)
    }
}
