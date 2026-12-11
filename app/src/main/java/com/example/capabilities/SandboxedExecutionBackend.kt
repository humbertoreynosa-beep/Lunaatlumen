package com.example.capabilities

import android.os.Build
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.min

enum class ProcessExecutionStatus(val wire: String, val isTerminal: Boolean) {
    QUEUED("queued", false),
    RUNNING("running", false),
    EXITED("exited", true),
    FAILED("failed", true),
    TIMED_OUT("timed_out", true),
    CANCELLED("cancelled", true),
    LIMIT_EXCEEDED("limit_exceeded", true)
}

data class SandboxResourceLimits(
    val timeoutMs: Int = 5_000,
    val maxStdoutBytes: Int = 65_536,
    val maxStderrBytes: Int = 32_768,
    val maxOutputLines: Int = 500,
    val maxWorkspaceBytes: Long = 2_097_152L,
    val maxWorkspaceFiles: Int = 256,
    val maxConcurrentProcesses: Int = 4
) {
    fun clamped(): SandboxResourceLimits = SandboxResourceLimits(
        timeoutMs = timeoutMs.coerceIn(100, 30_000),
        maxStdoutBytes = maxStdoutBytes.coerceIn(256, 262_144),
        maxStderrBytes = maxStderrBytes.coerceIn(256, 131_072),
        maxOutputLines = maxOutputLines.coerceIn(10, 2_000),
        maxWorkspaceBytes = maxWorkspaceBytes.coerceIn(4_096L, 16_777_216L),
        maxWorkspaceFiles = maxWorkspaceFiles.coerceIn(8, 1_024),
        maxConcurrentProcesses = maxConcurrentProcesses.coerceIn(1, 16)
    )

    fun toSummary(): SandboxLimitsSummary = SandboxLimitsSummary(
        timeoutMs = timeoutMs,
        maxStdoutBytes = maxStdoutBytes,
        maxStderrBytes = maxStderrBytes,
        maxOutputLines = maxOutputLines,
        maxWorkspaceBytes = maxWorkspaceBytes,
        maxWorkspaceFiles = maxWorkspaceFiles,
        maxConcurrentProcesses = maxConcurrentProcesses
    )

    fun toJsonObject(): JSONObject = toSummary().toJsonObject()
}

data class ControlledCommandParseResult(
    val ok: Boolean,
    val stages: List<List<String>> = emptyList(),
    val errorReason: String? = null
)

/**
 * Enforces a controlled, deliberately sandboxed runtime policy rather than granting
 * unrestricted shell (`/bin/sh -c`) access.
 */
object ControlledRuntimePolicy {

    val ALLOWED_COMMANDS: Set<String> = setOf(
        "ls", "cat", "head", "tail", "wc", "grep", "find",
        "sort", "uniq", "echo", "printf", "pwd", "date", "uname",
        "env", "printenv", "stat", "mkdir", "touch", "cp", "mv", "rm",
        "diff", "sha256sum", "tr", "cut", "seq", "true", "false",
        "sleep", "basename", "dirname", "expr", "id", "whoami"
    )

    private val BLOCKED_SHELL_OR_ESCAPE_BINARIES: Set<String> = setOf(
        "sh", "bash", "ash", "dash", "zsh", "ksh", "csh", "tcsh",
        "su", "sudo", "doas", "chroot", "nsenter", "unshare",
        "curl", "wget", "nc", "netcat", "ncat", "ssh", "scp", "sftp", "telnet", "ftp", "ping",
        "python", "python3", "perl", "ruby", "php", "node", "nodejs", "java", "dalvikvm", "app_process",
        "chmod", "chown", "chgrp", "mount", "umount", "ln", "dd", "mkfs", "kill", "pkill", "killall",
        "am", "pm", "cmd", "service", "settings", "dumpsys", "logcat"
    )

    private val SYSTEM_BIN_DIRS = listOf("/system/bin", "/bin", "/usr/bin")

    fun validateAndParse(commandLine: String): ControlledCommandParseResult {
        val trimmed = commandLine.trim()
        if (trimmed.isEmpty()) {
            return ControlledCommandParseResult(false, errorReason = "Command cannot be blank.")
        }
        if (trimmed.contains('\u0000') || trimmed.contains('\n') || trimmed.contains('\r')) {
            return ControlledCommandParseResult(false, errorReason = "Multiline or NUL characters are disallowed in controlled runtime.")
        }

        // Tokenize preserving quotes while rejecting dangerous unquoted shell operators
        val stages = mutableListOf<MutableList<String>>()
        var currentStage = mutableListOf<String>()
        val tokenBuf = StringBuilder()
        var inToken = false
        var inSingleQuote = false
        var inDoubleQuote = false
        var i = 0

        fun flushToken() {
            if (inToken) {
                currentStage += tokenBuf.toString()
                tokenBuf.setLength(0)
                inToken = false
            }
        }

        while (i < trimmed.length) {
            val c = trimmed[i]
            when {
                inSingleQuote -> {
                    if (c == '\'') inSingleQuote = false
                    else tokenBuf.append(c)
                    inToken = true
                }
                inDoubleQuote -> {
                    if (c == '\\' && i + 1 < trimmed.length) {
                        tokenBuf.append(trimmed[++i])
                    } else if (c == '"') {
                        inDoubleQuote = false
                    } else if (c == '$' && i + 1 < trimmed.length && trimmed[i + 1] == '(') {
                        return ControlledCommandParseResult(
                            false,
                            errorReason = "Shell command substitution '\$(...)' is disallowed in controlled runtime."
                        )
                    } else if (c == '`') {
                        return ControlledCommandParseResult(
                            false,
                            errorReason = "Backtick command substitution is disallowed in controlled runtime."
                        )
                    } else {
                        tokenBuf.append(c)
                    }
                    inToken = true
                }
                else -> {
                    when (c) {
                        '\'' -> {
                            inSingleQuote = true
                            inToken = true
                        }
                        '"' -> {
                            inDoubleQuote = true
                            inToken = true
                        }
                        '\\' -> {
                            if (i + 1 >= trimmed.length) {
                                return ControlledCommandParseResult(false, errorReason = "Trailing escape '\\'.")
                            }
                            tokenBuf.append(trimmed[++i])
                            inToken = true
                        }
                        ' ', '\t' -> flushToken()
                        '|' -> {
                            if (i + 1 < trimmed.length && trimmed[i + 1] == '|') {
                                return ControlledCommandParseResult(false, errorReason = "Unrestricted shell operator '||' is disallowed.")
                            }
                            flushToken()
                            if (currentStage.isEmpty()) {
                                return ControlledCommandParseResult(false, errorReason = "Empty pipeline stage before '|'.")
                            }
                            stages += currentStage
                            currentStage = mutableListOf()
                        }
                        ';', '&', '<', '>', '`' -> {
                            return ControlledCommandParseResult(
                                false,
                                errorReason = "Unrestricted shell operator '$c' is disallowed in controlled runtime."
                            )
                        }
                        '$' -> {
                            if (i + 1 < trimmed.length && trimmed[i + 1] == '(') {
                                return ControlledCommandParseResult(
                                    false,
                                    errorReason = "Shell command substitution '\$(...)' is disallowed."
                                )
                            }
                            tokenBuf.append(c)
                            inToken = true
                        }
                        else -> {
                            tokenBuf.append(c)
                            inToken = true
                        }
                    }
                }
            }
            i++
        }

        if (inSingleQuote || inDoubleQuote) {
            return ControlledCommandParseResult(false, errorReason = "Unterminated quote in command.")
        }
        flushToken()
        if (currentStage.isEmpty()) {
            return ControlledCommandParseResult(false, errorReason = "Trailing '|' with empty command stage.")
        }
        stages += currentStage

        if (stages.size > 4) {
            return ControlledCommandParseResult(false, errorReason = "Pipeline depth (${stages.size}) exceeds max 4 stages.")
        }

        for (stage in stages) {
            val rawBin = stage.first()
            if (rawBin.contains('/') || rawBin.contains('\\')) {
                return ControlledCommandParseResult(
                    false,
                    errorReason = "Path-qualified executables ('$rawBin') are blocked; use allowlisted runtime commands only."
                )
            }
            val cmdName = rawBin.lowercase()
            if (cmdName in BLOCKED_SHELL_OR_ESCAPE_BINARIES || cmdName !in ALLOWED_COMMANDS) {
                return ControlledCommandParseResult(
                    false,
                    errorReason = "Command '$rawBin' is not allowed in the controlled sandbox runtime (no unrestricted shell). Allowed: ${ALLOWED_COMMANDS.sorted().joinToString(", ")}"
                )
            }
            val argCheck = checkStaticArgumentSafety(cmdName, stage.drop(1))
            if (argCheck != null) {
                return ControlledCommandParseResult(false, errorReason = argCheck)
            }
        }

        return ControlledCommandParseResult(true, stages = stages)
    }

    private fun checkStaticArgumentSafety(cmdName: String, args: List<String>): String? {
        for (arg in args) {
            if (arg.contains('\u0000')) return "NUL byte in argument is disallowed."
            // Disallow parent directory traversal in any argument
            val normalized = arg.replace('\\', '/')
            val segments = normalized.split('/')
            if (segments.any { it == ".." }) {
                return "Path traversal '..' is blocked by sandbox jail: '$arg'"
            }
            // Reject host absolute filesystem paths when not a pure option flag
            if (!arg.startsWith("-") && arg.startsWith("/") && arg != "/") {
                return "Host absolute path '$arg' is blocked by sandbox jail; use workspace-relative paths."
            }
            if (arg.startsWith("~/") || arg == "~") {
                return "Home directory path '$arg' is outside sandbox jail; use '.' or workspace-relative paths."
            }
            // Block destructive wipe of sandbox root
            if (cmdName == "rm" && (arg == "." || arg == "./" || arg == "/")) {
                return "Refusing destructive removal of sandbox root '$arg'."
            }
        }
        if (cmdName == "sleep") {
            val secArg = args.firstOrNull { !it.startsWith("-") }
            val secVal = secArg?.toDoubleOrNull()
            if (secVal == null || secVal < 0.0 || secVal > 60.0) {
                return "sleep duration must be 0..60 seconds in controlled runtime."
            }
        }
        return null
    }

    fun rewriteAndJailStageArgs(
        rawStage: List<String>,
        sandboxRoot: File,
        cwdDir: File
    ): Pair<List<String>?, String?> {
        val cmdName = rawStage.first().lowercase()
        val rewritten = mutableListOf<String>()
        val canonicalRoot = sandboxRoot.canonicalFile

        for (rawArg in rawStage.drop(1)) {
            if (rawArg == "/") {
                rewritten += "."
                continue
            }
            // For any path-like token (not a flag, or has '/' or matches file/dir checks) verify jail
            if (!rawArg.startsWith("-") && rawArg.contains('/')) {
                val resolved = File(cwdDir, rawArg).canonicalFile
                if (resolved != canonicalRoot && !resolved.path.startsWith(canonicalRoot.path + File.separator)) {
                    return null to "Path '$rawArg' resolves outside sandbox jail."
                }
            }
            rewritten += rawArg
        }

        val exe = resolveExecutable(cmdName)
            ?: return null to "Binary '$cmdName' is unavailable on this host's controlled runtime paths."
        return (exe + rewritten) to null
    }

    fun resolveExecutable(commandName: String): List<String>? {
        val clean = commandName.lowercase()
        if (clean !in ALLOWED_COMMANDS) return null
        for (dir in SYSTEM_BIN_DIRS) {
            val bin = File(dir, clean)
            if (bin.exists() && bin.canExecute()) {
                return listOf(bin.absolutePath)
            }
        }
        // Android toybox multiplex fallback
        val toybox = File("/system/bin/toybox")
        if (toybox.exists() && toybox.canExecute()) {
            return listOf(toybox.absolutePath, clean)
        }
        return null
    }
}

/**
 * Real OS process execution backend for Luna.OsX capabilities and terminal.
 * Uses `java.lang.ProcessBuilder` in an isolated temporary directory populated
 * from an immutable `WorkspaceSnapshot`, enforces scrubbed environment, real
 * OS PID tracking, stdout/stderr byte/line caps, timeout watchdog, and cancellation.
 */
class SandboxedProcessManager(
    sandboxBaseDir: File? = null,
    val snapshotStore: WorkspaceSnapshotStore = WorkspaceSnapshotStore(),
    val envStore: OsEnvironmentStore? = null,
    reapOnInit: Boolean = true
) {
    private val baseDir: File by lazy {
        (sandboxBaseDir ?: defaultSandboxBaseDir()).apply { mkdirs() }
    }
    private val pidSeq = AtomicInteger(100)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val entries = ConcurrentHashMap<Int, ManagedEntry>()
    private val activePids = Collections.synchronizedSet(mutableSetOf<Int>())

    private val _processesFlow = MutableStateFlow<List<SpawnedProcessRecord>>(emptyList())
    val processesFlow: StateFlow<List<SpawnedProcessRecord>> = _processesFlow.asStateFlow()

    init {
        if (reapOnInit) {
            reapOrphanSandboxes()
        }
    }

    private class ManagedEntry(
        val pid: Int,
        val command: String,
        val cwdDisplay: String,
        val channel: String,
        val limits: SandboxResourceLimits,
        val snapshotId: String,
        val sandboxDir: File,
        val startedAtMs: Long,
        val syncBack: Boolean,
        val bridge: CapabilityRuntimeBridge
    ) {
        @Volatile var osPid: Long? = null
        @Volatile var status: ProcessExecutionStatus = ProcessExecutionStatus.QUEUED
        @Volatile var exitCode: Int = -1
        @Volatile var endedAtMs: Long? = null
        @Volatile var stdoutBytes: Int = 0
        @Volatile var stderrBytes: Int = 0
        @Volatile var truncated: Boolean = false
        @Volatile var cancelReason: String? = null
        @Volatile var postSnapshotId: String? = null
        @Volatile var changedFiles: List<String> = emptyList()
        val cancelFlag = AtomicBoolean(false)
        val timeoutFlag = AtomicBoolean(false)
        val limitFlag = AtomicBoolean(false)
        val stageProcesses: MutableList<Process> = Collections.synchronizedList(mutableListOf())
        val stdoutLines: MutableList<String> = Collections.synchronizedList(mutableListOf())
        val stderrLines: MutableList<String> = Collections.synchronizedList(mutableListOf())
        @Volatile var job: Job? = null

        fun killAllProcesses(force: Boolean = true) {
            val snapshotList = synchronized(stageProcesses) { stageProcesses.toList() }
            for (p in snapshotList) {
                destroyProcessTree(p, force = force)
            }
        }

        private fun destroyProcessTree(process: Process, force: Boolean) {
            // Terminate descendants first (Process.descendants() on Java 9+ / API 33+ via reflection)
            runCatching {
                val descMethod = Process::class.java.getMethod("descendants")
                val stream = descMethod.invoke(process)
                if (stream != null) {
                    val toList = stream.javaClass.getMethod("toList").invoke(stream) as? List<*>
                    toList?.forEach { handle ->
                        if (handle != null) {
                            runCatching { handle.javaClass.getMethod("destroy").invoke(handle) }
                            if (force) {
                                runCatching { handle.javaClass.getMethod("destroyForcibly").invoke(handle) }
                            }
                        }
                    }
                }
            }
            runCatching { process.destroy() }
            if (force && isProcessAliveCompat(process)) {
                destroyForciblyCompat(process)
            }
        }

        fun toRecord(): SpawnedProcessRecord {
            val now = endedAtMs ?: System.currentTimeMillis()
            val outCopy = synchronized(stdoutLines) { stdoutLines.toList() }
            val errCopy = synchronized(stderrLines) { stderrLines.toList() }
            return SpawnedProcessRecord(
                pid = pid,
                command = command,
                cwd = cwdDisplay,
                exitCode = exitCode,
                stdout = outCopy,
                stderr = errCopy,
                status = status.wire,
                durationMs = (now - startedAtMs).coerceAtLeast(1L),
                startedAtMs = startedAtMs,
                osPid = osPid,
                runtime = "sandbox_posix",
                snapshotId = snapshotId,
                postSnapshotId = postSnapshotId,
                endedAtMs = endedAtMs,
                stdoutBytes = stdoutBytes,
                stderrBytes = stderrBytes,
                truncatedOutput = truncated,
                cancelReason = cancelReason,
                changedFiles = changedFiles,
                resourceLimits = limits.toSummary()
            )
        }
    }

    suspend fun spawn(
        command: String,
        bridge: CapabilityRuntimeBridge,
        channel: CapabilityChannel = CapabilityChannel.INTERNAL_HARNESS,
        cwdPath: String? = null,
        limits: SandboxResourceLimits = SandboxResourceLimits(),
        wait: Boolean = true,
        syncBack: Boolean = false
    ): SpawnedProcessRecord {
        val effectiveLimits = limits.clamped()
        val policyParse = ControlledRuntimePolicy.validateAndParse(command)
        val resolvedCwdDisplay = cwdPath?.trim().takeUnless { it.isNullOrEmpty() || it == "." } ?: bridge.cwdPath

        if (!policyParse.ok) {
            val rejected = buildImmediateFailureRecord(
                command = command,
                cwd = resolvedCwdDisplay,
                status = ProcessExecutionStatus.FAILED,
                exitCode = 126,
                stderr = listOf(policyParse.errorReason ?: "Command rejected by controlled runtime policy."),
                limits = effectiveLimits
            )
            publishRecord(rejected)
            return rejected
        }

        if (activePids.size >= effectiveLimits.maxConcurrentProcesses) {
            val limitHit = buildImmediateFailureRecord(
                command = command,
                cwd = resolvedCwdDisplay,
                status = ProcessExecutionStatus.LIMIT_EXCEEDED,
                exitCode = 125,
                stderr = listOf(
                    "Concurrency resource limit reached (${activePids.size}/${effectiveLimits.maxConcurrentProcesses} running processes)."
                ),
                limits = effectiveLimits,
                cancelReason = "max_concurrent_processes limit exceeded"
            )
            publishRecord(limitHit)
            return limitHit
        }

        val pid = pidSeq.incrementAndGet()
        val sandboxDir = File(baseDir, "proc_$pid")
        val tmpDir = File(sandboxDir, ".luna_tmp").apply { mkdirs() }

        // Capture point-in-time consistent snapshot & materialize into isolated sandbox directory
        val baseSnapshot = try {
            withContext(Dispatchers.IO) {
                snapshotStore.capture(
                    bridge = bridge,
                    label = "exec:proc_$pid",
                    channel = channel,
                    materializeDir = sandboxDir,
                    limits = effectiveLimits
                )
            }
        } catch (q: SandboxQuotaException) {
            sandboxDir.deleteRecursively()
            val quotaRec = buildImmediateFailureRecord(
                pidOverride = pid,
                command = command,
                cwd = resolvedCwdDisplay,
                status = ProcessExecutionStatus.LIMIT_EXCEEDED,
                exitCode = 125,
                stderr = listOf(q.message ?: "Workspace resource limit exceeded."),
                limits = effectiveLimits,
                cancelReason = q.message
            )
            publishRecord(quotaRec)
            return quotaRec
        }

        // Resolve working directory inside jailed sandbox
        val relCwd = resolveSandboxRelativeCwd(cwdPath, bridge)
        val cwdDir = if (relCwd.isEmpty()) {
            sandboxDir.canonicalFile
        } else {
            WorkspaceSnapshotStore.resolveJailedFile(sandboxDir.canonicalFile, relCwd).apply {
                if (!exists()) mkdirs()
            }
        }

        // Translate stages into real resolved executables + validate path jail
        val resolvedStages = mutableListOf<List<String>>()
        for (stage in policyParse.stages) {
            val (argv, argErr) = ControlledRuntimePolicy.rewriteAndJailStageArgs(
                rawStage = stage,
                sandboxRoot = sandboxDir,
                cwdDir = cwdDir
            )
            if (argv == null) {
                sandboxDir.deleteRecursively()
                val errRec = buildImmediateFailureRecord(
                    pidOverride = pid,
                    command = command,
                    cwd = resolvedCwdDisplay,
                    snapshotId = baseSnapshot.snapshotId,
                    status = ProcessExecutionStatus.FAILED,
                    exitCode = 126,
                    stderr = listOf(argErr ?: "Blocked argument in sandbox jail."),
                    limits = effectiveLimits
                )
                publishRecord(errRec)
                return errRec
            }
            resolvedStages += argv
        }

        val entry = ManagedEntry(
            pid = pid,
            command = command,
            cwdDisplay = resolvedCwdDisplay,
            channel = channel.wire,
            limits = effectiveLimits,
            snapshotId = baseSnapshot.snapshotId,
            sandboxDir = sandboxDir,
            startedAtMs = System.currentTimeMillis(),
            syncBack = syncBack,
            bridge = bridge
        )

        entries[pid] = entry
        activePids.add(pid)
        refreshPublishedFlow()

        // Start real OS process(es) before returning (even for background=true so pid/osPid & RUNNING status exist immediately!)
        val startError = withContext(Dispatchers.IO) {
            launchProcessesLocked(entry, resolvedStages, sandboxDir, cwdDir, tmpDir)
        }
        if (startError != null) {
            activePids.remove(pid)
            entry.status = ProcessExecutionStatus.FAILED
            entry.exitCode = 127
            entry.endedAtMs = System.currentTimeMillis()
            entry.stderrLines += startError
            entry.killAllProcesses()
            sandboxDir.deleteRecursively()
            val rec = entry.toRecord()
            refreshPublishedFlow()
            return rec
        }

        // Supervise streams, pipe wiring, timeout, cancellation, and cleanup asynchronously
        val monitorJob = scope.launch {
            superviseRunningEntry(entry, baseSnapshot)
        }
        entry.job = monitorJob

        if (!wait) {
            // Return immediately with active PID, real OS PID, and RUNNING status
            refreshPublishedFlow()
            return entry.toRecord()
        }

        try {
            monitorJob.join()
        } catch (ce: CancellationException) {
            entry.cancelFlag.set(true)
            entry.cancelReason = "Caller coroutine cancelled"
            entry.killAllProcesses()
            monitorJob.cancel()
            throw ce
        }

        refreshPublishedFlow()
        return entry.toRecord()
    }

    private fun launchProcessesLocked(
        entry: ManagedEntry,
        resolvedStages: List<List<String>>,
        sandboxRoot: File,
        cwdDir: File,
        tmpDir: File
    ): String? {
        return try {
            for (argv in resolvedStages) {
                val pb = ProcessBuilder(argv)
                pb.directory(cwdDir)
                val env = pb.environment()
                env.clear()
                envStore?.safeSubprocessEnv()?.forEach { (k, v) -> env[k] = v }
                env["HOME"] = sandboxRoot.canonicalPath
                env["PWD"] = cwdDir.canonicalPath
                env["TMPDIR"] = tmpDir.canonicalPath
                env["PATH"] = "/system/bin:/bin:/usr/bin"
                env["LANG"] = "C.UTF-8"
                env["LC_ALL"] = "C.UTF-8"
                env["LUNA_SANDBOX"] = "1"
                env["LUNA_PID"] = entry.pid.toString()
                env["LUNA_SNAPSHOT_ID"] = entry.snapshotId

                val process = pb.start()
                entry.stageProcesses += process
            }
            entry.osPid = entry.stageProcesses.lastOrNull()?.let { extractOsPid(it) }
            entry.status = ProcessExecutionStatus.RUNNING
            refreshPublishedFlow()
            null
        } catch (e: Exception) {
            entry.killAllProcesses()
            "Failed to start sandboxed process: ${e.localizedMessage ?: e.javaClass.simpleName}"
        }
    }

    private suspend fun superviseRunningEntry(
        entry: ManagedEntry,
        baseSnapshot: WorkspaceSnapshot
    ) {
        val stages = synchronized(entry.stageProcesses) { entry.stageProcesses.toList() }
        val pipeThreads = mutableListOf<Thread>()

        // Connect intermediate pipeline stages cleanly in memory-bounded Kotlin threads (no shell)
        for (idx in 0 until stages.size - 1) {
            val producer = stages[idx]
            val consumer = stages[idx + 1]
            val t = Thread({
                runCatching {
                    producer.inputStream.use { src ->
                        consumer.outputStream.use { dst ->
                            val buf = ByteArray(4096)
                            while (true) {
                                val read = src.read(buf)
                                if (read <= 0) break
                                dst.write(buf, 0, read)
                                dst.flush()
                            }
                        }
                    }
                }
            }, "luna-pipe-${entry.pid}-$idx").apply {
                isDaemon = true
                start()
            }
            pipeThreads += t
        }

        // Drain final stdout and ALL stage stderr concurrently with strict resource caps
        val lastStage = stages.last()
        val stdoutThread = Thread({
            drainStreamBounded(
                stream = lastStage.inputStream,
                targetLines = entry.stdoutLines,
                maxBytes = entry.limits.maxStdoutBytes,
                maxLines = entry.limits.maxOutputLines,
                isStdout = true,
                entry = entry
            )
        }, "luna-out-${entry.pid}").apply {
            isDaemon = true
            start()
        }

        val stderrThreads = stages.mapIndexed { idx, proc ->
            Thread({
                drainStreamBounded(
                    stream = proc.errorStream,
                    targetLines = entry.stderrLines,
                    maxBytes = entry.limits.maxStderrBytes,
                    maxLines = entry.limits.maxOutputLines,
                    isStdout = false,
                    entry = entry
                )
            }, "luna-err-${entry.pid}-$idx").apply {
                isDaemon = true
                start()
            }
        }

        // Close stdin on first stage immediately so commands expecting EOF don't hang
        runCatching { stages.first().outputStream.close() }

        // Timeout watchdog coroutine
        val watchdog = scope.launch {
            delay(entry.limits.timeoutMs.toLong())
            if (stages.any { isProcessAliveCompat(it) } && !entry.cancelFlag.get()) {
                entry.timeoutFlag.set(true)
                entry.cancelReason = "Timed out after ${entry.limits.timeoutMs}ms"
                entry.stderrLines += "[sandbox] Process #${entry.pid} timed out after ${entry.limits.timeoutMs}ms"
                entry.killAllProcesses()
            }
        }

        try {
            // Wait for every stage process to terminate cleanly
            var finalExitCode = 0
            for (proc in stages) {
                val code = proc.waitFor()
                finalExitCode = code
            }
            watchdog.cancel()

            pipeThreads.forEach { runCatching { it.join(500) } }
            stdoutThread.join(1000)
            stderrThreads.forEach { runCatching { it.join(1000) } }

            if (entry.limitFlag.get() && entry.stderrLines.none { it.contains("[sandbox]") }) {
                entry.stderrLines += "[sandbox] Output truncated & killed: ${entry.cancelReason ?: "resource limit exceeded"}"
            }

            // Ensure OS exit codes and resource flags are resolved cleanly
            entry.status = when {
                entry.limitFlag.get() -> ProcessExecutionStatus.LIMIT_EXCEEDED
                entry.timeoutFlag.get() -> ProcessExecutionStatus.TIMED_OUT
                entry.cancelFlag.get() -> ProcessExecutionStatus.CANCELLED
                finalExitCode == 0 -> ProcessExecutionStatus.EXITED
                else -> ProcessExecutionStatus.FAILED
            }

            entry.exitCode = when (entry.status) {
                ProcessExecutionStatus.TIMED_OUT -> 124
                ProcessExecutionStatus.CANCELLED -> if (entry.cancelReason?.contains("SIGKILL") == true) 137 else 130
                ProcessExecutionStatus.LIMIT_EXCEEDED -> 137
                else -> finalExitCode
            }

            // Collect diffs produced inside sandbox
            val delta = snapshotStore.collectSandboxDiffs(baseSnapshot, entry.sandboxDir, entry.limits)
            if (delta.skippedReason != null) {
                entry.status = ProcessExecutionStatus.LIMIT_EXCEEDED
                entry.exitCode = 125
                entry.stderrLines += "[sandbox] ${delta.skippedReason}"
            } else {
                entry.changedFiles = delta.changedPaths
                if (entry.syncBack && entry.status == ProcessExecutionStatus.EXITED && delta.changedPaths.isNotEmpty()) {
                    applySandboxDeltaToWorkspace(delta, entry.bridge)
                    val postSnap = snapshotStore.capture(
                        bridge = entry.bridge,
                        label = "post-exec:proc_${entry.pid}",
                        channel = CapabilityChannel.INTERNAL_HARNESS
                    )
                    entry.postSnapshotId = postSnap.snapshotId
                }
            }
        } catch (ce: CancellationException) {
            watchdog.cancel()
            entry.cancelFlag.set(true)
            entry.status = ProcessExecutionStatus.CANCELLED
            entry.exitCode = 130
            entry.killAllProcesses()
            throw ce
        } finally {
            watchdog.cancel()
            entry.endedAtMs = System.currentTimeMillis()
            activePids.remove(entry.pid)
            runCatching { entry.sandboxDir.deleteRecursively() }
            refreshPublishedFlow()
        }
    }

    private suspend fun applySandboxDeltaToWorkspace(
        delta: SandboxFilesystemDelta,
        bridge: CapabilityRuntimeBridge
    ) {
        for ((relPath, content) in delta.upserts) {
            bridge.writeFile(
                rawPath = relPath,
                contentText = content,
                createIfMissing = true,
                overwrite = true,
                append = false
            )
        }
        for (deletedPath in delta.deleted) {
            val node = bridge.resolveNode(deletedPath) ?: continue
            if (!node.isFolder) {
                bridge.trashNode(node)
            }
        }
    }

    private fun drainStreamBounded(
        stream: InputStream,
        targetLines: MutableList<String>,
        maxBytes: Int,
        maxLines: Int,
        isStdout: Boolean,
        entry: ManagedEntry
    ) {
        val rawAcc = ByteArrayOutputStream()
        val buf = ByteArray(1024)
        var totalBytes = 0
        var lineOverflow = false

        try {
            while (true) {
                val n = stream.read(buf)
                if (n <= 0) break
                val nextTotal = totalBytes + n
                if (nextTotal > maxBytes) {
                    val allowed = (maxBytes - totalBytes).coerceAtLeast(0)
                    if (allowed > 0) rawAcc.write(buf, 0, allowed)
                    totalBytes = maxBytes
                    entry.truncated = true
                    entry.limitFlag.set(true)
                    entry.cancelReason = "${if (isStdout) "stdout" else "stderr"} exceeded max ${maxBytes} bytes"
                    entry.killAllProcesses()
                    break
                }
                rawAcc.write(buf, 0, n)
                totalBytes = nextTotal

                // Stream live lines periodically for background process inspection
                val currentText = rawAcc.toString(Charsets.UTF_8.name())
                val splitLines = currentText.split('\n').dropLast(1)
                if (splitLines.size > maxLines) {
                    lineOverflow = true
                    entry.truncated = true
                    entry.limitFlag.set(true)
                    entry.cancelReason = "Output exceeded max $maxLines lines"
                    synchronized(targetLines) {
                        targetLines.clear()
                        targetLines.addAll(splitLines.take(maxLines))
                    }
                    entry.killAllProcesses()
                    break
                } else if (splitLines.isNotEmpty()) {
                    synchronized(targetLines) {
                        targetLines.clear()
                        targetLines.addAll(splitLines)
                    }
                }
                if (isStdout) entry.stdoutBytes = totalBytes else entry.stderrBytes = totalBytes
                refreshPublishedFlow()
            }
        } catch (_: Exception) {
            // Stream closed due to process kill/exit
        } finally {
            if (!lineOverflow) {
                val finalStr = rawAcc.toString(Charsets.UTF_8.name())
                val finalLines = if (finalStr.isEmpty()) emptyList() else {
                    val list = finalStr.trimEnd('\r', '\n').lines()
                    if (list.size > maxLines) {
                        entry.truncated = true
                        entry.limitFlag.set(true)
                        entry.cancelReason = "Output exceeded max $maxLines lines"
                        list.take(maxLines)
                    } else list
                }
                synchronized(targetLines) {
                    targetLines.clear()
                    targetLines.addAll(finalLines)
                    if (entry.limitFlag.get() && !isStdout) {
                        targetLines += "[sandbox] Output truncated & killed: ${entry.cancelReason}"
                    }
                }
            }
            if (isStdout) entry.stdoutBytes = totalBytes else entry.stderrBytes = totalBytes
        }
    }

    fun getStatus(pid: Int): SpawnedProcessRecord? = entries[pid]?.toRecord()

    suspend fun cancel(
        pid: Int,
        force: Boolean = true,
        reason: String = "Cancelled by caller"
    ): SpawnedProcessRecord? {
        val entry = entries[pid] ?: return null
        if (!entry.status.isTerminal) {
            entry.cancelFlag.set(true)
            entry.cancelReason = if (force) "$reason (SIGKILL)" else "$reason (SIGTERM)"
            withContext(Dispatchers.IO) {
                entry.killAllProcesses(force = force)
                val procs = synchronized(entry.stageProcesses) { entry.stageProcesses.toList() }
                procs.forEach { p ->
                    waitForMillisCompat(p, 500L)
                }
            }
            entry.job?.join()
        }
        return entry.toRecord()
    }

    fun list(limit: Int = 20, statusFilter: String? = null): List<SpawnedProcessRecord> {
        val filterNorm = statusFilter?.trim()?.lowercase()?.takeIf { it.isNotEmpty() && it != "all" }
        return entries.values
            .asSequence()
            .map { it.toRecord() }
            .filter { filterNorm == null || it.status.equals(filterNorm, ignoreCase = true) }
            .sortedByDescending { it.pid }
            .take(limit.coerceIn(1, 100))
            .toList()
    }

    fun activeProcessCount(): Int = activePids.size

    fun reapOrphanSandboxes(): Int {
        if (!baseDir.exists() || !baseDir.isDirectory) return 0
        var reaped = 0
        val activeNames = activePids.map { "proc_$it" }.toSet()
        baseDir.listFiles()?.forEach { child ->
            if (child.isDirectory && child.name.startsWith("proc_") && child.name !in activeNames) {
                if (runCatching { child.deleteRecursively() }.getOrDefault(false)) {
                    reaped++
                }
            }
        }
        return reaped
    }

    fun auditSandboxHealth(): Map<String, Any?> {
        val procDirs = baseDir.listFiles()?.count { it.isDirectory && it.name.startsWith("proc_") } ?: 0
        val orphanDirs = baseDir.listFiles()?.count {
            it.isDirectory && it.name.startsWith("proc_") &&
                it.name.removePrefix("proc_").toIntOrNull()?.let { pid -> pid !in activePids } ?: true
        } ?: 0
        return mapOf(
            "base_dir" to baseDir.absolutePath,
            "active_pids" to activePids.size,
            "tracked_records" to entries.size,
            "sandbox_dirs" to procDirs,
            "orphan_dirs" to orphanDirs
        )
    }

    fun shutdown() {
        entries.values.forEach { entry ->
            if (!entry.status.isTerminal) {
                entry.cancelFlag.set(true)
                entry.cancelReason = "Shutdown"
                entry.killAllProcesses(force = true)
            }
        }
        activePids.clear()
        scope.cancel()
        runCatching { baseDir.deleteRecursively() }
    }

    private fun refreshPublishedFlow() {
        evictOldTerminalEntriesLocked()
        _processesFlow.value = list(limit = 50)
    }

    private fun evictOldTerminalEntriesLocked() {
        if (entries.size <= MAX_RETAINED_RECORDS) return
        val removable = entries.values
            .filter { it.status.isTerminal && it.pid !in activePids }
            .sortedBy { it.endedAtMs ?: it.startedAtMs }
        val excess = entries.size - MAX_RETAINED_RECORDS
        removable.take(excess.coerceAtLeast(0)).forEach { entries.remove(it.pid) }
    }

    private fun publishRecord(record: SpawnedProcessRecord) {
        val synthetic = ManagedEntry(
            pid = record.pid,
            command = record.command,
            cwdDisplay = record.cwd,
            channel = CapabilityChannel.CLI.wire,
            limits = SandboxResourceLimits(),
            snapshotId = record.snapshotId ?: "none",
            sandboxDir = File(baseDir, "proc_${record.pid}"),
            startedAtMs = record.startedAtMs,
            syncBack = false,
            bridge = NoopBridge
        ).apply {
            status = ProcessExecutionStatus.entries.firstOrNull { it.wire == record.status } ?: ProcessExecutionStatus.FAILED
            exitCode = record.exitCode
            endedAtMs = record.endedAtMs ?: System.currentTimeMillis()
            stdoutLines += record.stdout
            stderrLines += record.stderr
            cancelReason = record.cancelReason
        }
        entries[record.pid] = synthetic
        refreshPublishedFlow()
    }

    private fun buildImmediateFailureRecord(
        pidOverride: Int? = null,
        command: String,
        cwd: String,
        snapshotId: String? = null,
        status: ProcessExecutionStatus,
        exitCode: Int,
        stderr: List<String>,
        limits: SandboxResourceLimits,
        cancelReason: String? = null
    ): SpawnedProcessRecord {
        val pid = pidOverride ?: pidSeq.incrementAndGet()
        val now = System.currentTimeMillis()
        val errBytes = stderr.joinToString("\n").toByteArray(Charsets.UTF_8).size
        return SpawnedProcessRecord(
            pid = pid,
            command = command,
            cwd = cwd,
            exitCode = exitCode,
            stdout = emptyList(),
            stderr = stderr,
            status = status.wire,
            durationMs = 1L,
            startedAtMs = now,
            osPid = null,
            runtime = "sandbox_posix",
            snapshotId = snapshotId,
            endedAtMs = now,
            stdoutBytes = 0,
            stderrBytes = errBytes,
            cancelReason = cancelReason,
            resourceLimits = limits.toSummary()
        )
    }

    private fun resolveSandboxRelativeCwd(rawCwdPath: String?, bridge: CapabilityRuntimeBridge): String {
        val candidate = rawCwdPath?.trim().orEmpty()
        if (candidate.isEmpty() || candidate == "." || candidate == "/" || candidate == "~") {
            // If cwdPath omitted, use bridge's current folder if not root
            if (candidate.isEmpty() && bridge.cwdFolderId != "root") {
                val folderNode = bridge.listNodes(false).firstOrNull { it.id == bridge.cwdFolderId }
                return folderNode?.let { WorkspaceSnapshotStore.sanitizeRelativePath(bridge.nodePath(it)) }.orEmpty()
            }
            return ""
        }
        val clean = WorkspaceSnapshotStore.sanitizeRelativePath(candidate)
        return clean ?: ""
    }

    private fun extractOsPid(process: Process): Long? {
        // Reflective Process.pid() works on Java 9+ and Android API 34+ without tripping NewApi lint on API 24
        runCatching {
            val m = Process::class.java.getMethod("pid")
            (m.invoke(process) as? Number)?.toLong()?.let { return it }
        }
        // Fallback for Android API 24..33 UNIXProcess field/toString
        runCatching {
            val f = process.javaClass.getDeclaredField("pid")
            f.isAccessible = true
            (f.get(process) as? Number)?.toLong()?.let { return it }
        }
        val regexMatch = Regex("""pid=(\d+)""").find(process.toString())
        return regexMatch?.groupValues?.getOrNull(1)?.toLongOrNull()
    }

    companion object {
        private const val MAX_RETAINED_RECORDS = 80

        private fun isProcessAliveCompat(process: Process): Boolean {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                return runCatching { process.isAlive }.getOrDefault(false)
            }
            return try {
                process.exitValue()
                false
            } catch (_: IllegalThreadStateException) {
                true
            } catch (_: Throwable) {
                false
            }
        }

        private fun destroyForciblyCompat(process: Process) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                runCatching { process.destroyForcibly() }
            } else {
                runCatching { process.destroy() }
            }
        }

        private fun waitForMillisCompat(process: Process, timeoutMs: Long): Boolean {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                return runCatching { process.waitFor(timeoutMs, TimeUnit.MILLISECONDS) }.getOrDefault(false)
            }
            val deadline = System.currentTimeMillis() + timeoutMs.coerceAtLeast(1L)
            while (System.currentTimeMillis() < deadline) {
                if (!isProcessAliveCompat(process)) return true
                try {
                    Thread.sleep(20L)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    return !isProcessAliveCompat(process)
                }
            }
            return !isProcessAliveCompat(process)
        }

        fun defaultSandboxBaseDir(): File {
            val tmp = System.getProperty("java.io.tmpdir") ?: "/data/local/tmp"
            return File(tmp, "luna_osx_sandbox")
        }
    }

    private object NoopBridge : CapabilityRuntimeBridge {
        override val activeSpace = com.example.data.model.LumenSpace.CODE
        override val activeNode: com.example.data.model.LumenNode? = null
        override val isDarkTheme = true
        override val focusMode = false
        override val liteMode = false
        override val desktopModeActive = false
        override val gitBranch = "main"
        override val cwdFolderId = "root"
        override val cwdPath = "~"
        override fun listNodes(includeTrashed: Boolean) = emptyList<com.example.data.model.LumenNode>()
        override fun readNodeContent(node: com.example.data.model.LumenNode) = emptyMap<String, Any?>()
        override fun readNodePlainText(node: com.example.data.model.LumenNode) = ""
        override fun nodePath(node: com.example.data.model.LumenNode) = node.name
        override fun resolveNode(rawPath: String): com.example.data.model.LumenNode? = null
        override fun resolveFolderId(rawPath: String?): String? = "root"
        override suspend fun writeFile(rawPath: String, contentText: String, createIfMissing: Boolean, overwrite: Boolean, append: Boolean) =
            throw UnsupportedOperationException()
        override suspend fun trashNode(node: com.example.data.model.LumenNode) = false
        override suspend fun spawnCommand(
            command: String,
            cwdPath: String?,
            timeoutMs: Int,
            maxStdoutBytes: Int,
            maxStderrBytes: Int,
            maxOutputLines: Int,
            background: Boolean,
            syncBack: Boolean
        ): SpawnedProcessRecord = throw UnsupportedOperationException()
        override fun getProcessStatus(pid: Int): SpawnedProcessRecord? = null
        override suspend fun cancelProcess(pid: Int, force: Boolean, reason: String): SpawnedProcessRecord? = null
        override fun listProcesses(limit: Int, statusFilter: String?) = emptyList<SpawnedProcessRecord>()
        override fun currentPlan(): DirectorPlanSnapshot? = null
        override fun createPlan(intent: String, summary: String, actions: List<PlanRevisionAction>): DirectorPlanSnapshot? = null
        override fun revisePlan(reason: String, newSummary: String?, actions: List<PlanRevisionAction>): DirectorPlanSnapshot? = null
        override suspend fun createWorkspaceSnapshot(label: String, channel: CapabilityChannel, materialize: Boolean): WorkspaceSnapshot =
            throw UnsupportedOperationException()
        override fun listWorkspaceSnapshots(limit: Int): List<WorkspaceSnapshot> = emptyList()
        override fun diffWorkspaceSnapshot(fromSnapshotId: String, toSnapshotId: String?): SnapshotDiffResult? = null
        override suspend fun restoreWorkspaceSnapshot(snapshotId: String): SnapshotRestoreOutcome? = null
        override suspend fun setWorkspaceSetting(setting: String, enabled: Boolean?) = ""
        override suspend fun navigateSpace(spaceKey: String) = false
        override suspend fun openNode(node: com.example.data.model.LumenNode) {}
    }
}
