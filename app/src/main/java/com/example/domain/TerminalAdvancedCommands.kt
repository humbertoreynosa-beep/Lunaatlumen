package com.example.domain

import android.util.Base64
import com.example.capabilities.CapabilityChannel
import com.example.capabilities.CapabilityInvocationContext
import com.example.capabilities.CapabilityRegistry
import com.example.capabilities.CapabilityRuntimeBridge
import com.example.os.ExternalStorageBridge
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.security.MessageDigest
import kotlin.math.max
import kotlin.math.min

/**
 * Modular suite of advanced POSIX / Developer & External-Storage CLI tools for Luna.OsX Terminal (`lsh 4.0`):
 * - External device mounts (`ext`, `lsusb`, `lsblk`, `df`, plus `/mnt/<dev>/path` & `ext://<dev>/path`)
 * - Data & stream processors (`jq`, `sed [-i]`, `awk`, `cut`, `tr`, `tee`, `xargs`)
 * - Binary & crypto inspection (`xxd`, `hexdump`, `sha256sum`, `md5sum`, `base64`, `diff`)
 * - Shell productivity (`alias`, `unalias`, `macro`, `mark`, `jump`, `test`/`[`, `code`/`edit`)
 */
object TerminalAdvancedCommands {

    val ADVANCED_COMMANDS = listOf(
        "ext", "lsusb", "lsblk", "df", "mount",
        "jq", "sed", "awk", "cut", "tr", "diff", "xxd", "hexdump",
        "sha256sum", "md5sum", "base64", "tee", "xargs",
        "alias", "unalias", "macro", "mark", "jump", "edit", "code"
    )

    val EXT_SUBCOMMANDS = listOf(
        "devices", "ls", "cat", "write", "append", "mkdir", "rm", "delete",
        "xxd", "hexdump", "sha256", "find", "grep", "mount", "unmount", "cp", "import", "export", "push"
    )

    fun parseExternalSpec(raw: String): Pair<String, String>? {
        val trimmed = raw.trim()
        ExternalStorageBridge.parseVirtualPath(trimmed)?.let { return it }
        if (':' in trimmed && !trimmed.startsWith("http:") && !trimmed.startsWith("https:")) {
            val dev = trimmed.substringBefore(':').trim()
            val path = trimmed.substringAfter(':').trim().ifBlank { "/" }
            if (dev.isNotEmpty() && !dev.contains('/')) {
                return dev to ExternalStorageBridge.normalizeExtPath(path)
            }
        }
        return null
    }

    suspend fun handleExternalCommand(
        cmd: String,
        args: List<String>,
        bridge: CapabilityRuntimeBridge,
        out: MutableList<TerminalOutputLine>,
        nextId: () -> String,
        fail: (String) -> Unit
    ) {
        val cliCtx = CapabilityInvocationContext(CapabilityChannel.CLI, bridge)
        when (cmd) {
            "lsusb", "lsblk", "df" -> {
                val res = CapabilityRegistry.invoke("ext.devices", emptyMap(), cliCtx)
                if (!res.ok) {
                    fail(res.errorMessage ?: res.summary)
                    return
                }
                val devs = (res.data["devices"] as? List<*>).orEmpty().mapNotNull { it as? Map<*, *> }
                if (cmd == "df") {
                    out.add(TerminalOutputLine(nextId(), "Filesystem       Total      Free       Mount                 Transport", TerminalLineTone.INFO))
                    devs.forEach { d ->
                        val fs = (d["filesystem"]?.toString() ?: "-").take(15).padEnd(16)
                        val tot = ExternalStorageBridge.formatBytes((d["total_bytes"] as? Number)?.toLong() ?: 0L).padEnd(10)
                        val free = ExternalStorageBridge.formatBytes((d["free_bytes"] as? Number)?.toLong() ?: 0L).padEnd(10)
                        val mnt = (d["mount_path"]?.toString() ?: "-").padEnd(21)
                        val tr = d["transport"]?.toString() ?: ""
                        out.add(TerminalOutputLine(nextId(), "$fs $tot $free $mnt $tr"))
                    }
                } else {
                    out.add(TerminalOutputLine(nextId(), "External Storage & USB-C Bus (${devs.size} device(s)):", TerminalLineTone.INFO))
                    if (devs.isEmpty()) {
                        out.add(TerminalOutputLine(nextId(), "  (no devices detected)"))
                    } else {
                        devs.forEach { d ->
                            val vid = (d["usb_vendor_id"] as? Number)?.toInt()?.let { "0x${it.toString(16).padStart(4, '0')}" } ?: "----"
                            val pid = (d["usb_product_id"] as? Number)?.toInt()?.let { "0x${it.toString(16).padStart(4, '0')}" } ?: "----"
                            val ready = if (d["readable"] == true) "READY" else "NEEDS_GRANT"
                            val rw = if (d["writable"] == true) "RW" else "RO"
                            out.add(
                                TerminalOutputLine(
                                    nextId(),
                                    "  [${d["device_id"]}] $vid:$pid [$ready|$rw] ${d["label"]} · ${d["transport"]} · ${d["mount_path"]}",
                                    if (d["readable"] == true) TerminalLineTone.SUCCESS else TerminalLineTone.WARN
                                )
                            )
                            val detail = d["detail"]?.toString().orEmpty()
                            if (detail.isNotBlank()) out.add(TerminalOutputLine(nextId(), "      $detail"))
                        }
                    }
                }
            }
            "mount" -> {
                val target = args.firstOrNull() ?: "local"
                val res = CapabilityRegistry.invoke("ext.mount", mapOf("action" to "grant", "target" to target), cliCtx)
                if (!res.ok) fail(res.errorMessage ?: res.summary)
                else out.add(TerminalOutputLine(nextId(), res.summary, TerminalLineTone.SUCCESS))
            }
            "ext" -> {
                val sub = args.firstOrNull()?.lowercase() ?: "devices"
                val rest = args.drop(1)
                when (sub) {
                    "devices", "list", "scan" -> handleExternalCommand("lsusb", emptyList(), bridge, out, nextId, fail)
                    "mount", "grant" -> {
                        val target = rest.firstOrNull() ?: "local_primary"
                        val res = CapabilityRegistry.invoke("ext.mount", mapOf("action" to "grant", "target" to target), cliCtx)
                        if (!res.ok) fail(res.errorMessage ?: res.summary)
                        else out.add(TerminalOutputLine(nextId(), res.summary, TerminalLineTone.SUCCESS))
                    }
                    "unmount", "umount" -> {
                        val target = rest.firstOrNull().orEmpty()
                        if (target.isBlank()) {
                            fail("usage: ext unmount <device_id>")
                        } else {
                            val res = CapabilityRegistry.invoke("ext.mount", mapOf("action" to "unmount", "target" to target), cliCtx)
                            if (!res.ok) fail(res.errorMessage ?: res.summary)
                            else out.add(TerminalOutputLine(nextId(), res.summary, TerminalLineTone.WARN))
                        }
                    }
                    "ls", "dir" -> {
                        val spec = rest.firstOrNull()?.let { parseExternalSpec(it) }
                        val dev = spec?.first ?: rest.firstOrNull() ?: "local_primary"
                        val path = spec?.second ?: rest.getOrNull(1) ?: "/"
                        val res = CapabilityRegistry.invoke("ext.ls", mapOf("device_id" to dev, "path" to path), cliCtx)
                        if (!res.ok) {
                            fail(res.errorMessage ?: res.summary)
                        } else {
                            val entries = (res.data["entries"] as? List<*>).orEmpty().mapNotNull { it as? Map<*, *> }
                            out.add(TerminalOutputLine(nextId(), "/mnt/$dev$path (${entries.size} item(s)):", TerminalLineTone.INFO))
                            if (entries.isEmpty()) {
                                out.add(TerminalOutputLine(nextId(), "  (empty)"))
                            } else {
                                entries.forEach { e ->
                                    val isDir = e["is_directory"] == true
                                    val size = (e["size_bytes"] as? Number)?.toLong() ?: 0L
                                    val szLabel = if (isDir) "<DIR>" else ExternalStorageBridge.formatBytes(size)
                                    val name = e["name"]?.toString().orEmpty() + if (isDir) "/" else ""
                                    out.add(
                                        TerminalOutputLine(
                                            nextId(),
                                            "  ${szLabel.padStart(9)}  $name  (/mnt/$dev${e["path"]})",
                                            if (isDir) TerminalLineTone.INFO else TerminalLineTone.NORMAL
                                        )
                                    )
                                }
                            }
                        }
                    }
                    "cat", "read", "xxd", "hexdump", "sha256" -> {
                        val rawTarget = rest.firstOrNull()
                        if (rawTarget.isNullOrBlank()) {
                            fail("usage: ext $sub <device_id:/path | /mnt/dev/path>")
                            return
                        }
                        val spec = parseExternalSpec(rawTarget)
                        val dev = spec?.first ?: rest.first()
                        val path = spec?.second ?: rest.getOrNull(1) ?: run {
                            fail("usage: ext $sub <device_id:/path | /mnt/dev/path>")
                            return
                        }
                        val res = CapabilityRegistry.invoke("ext.read", mapOf("device_id" to dev, "path" to path), cliCtx)
                        if (!res.ok) {
                            fail(res.errorMessage ?: res.summary)
                        } else {
                            when (sub) {
                                "sha256" -> out.add(TerminalOutputLine(nextId(), "${res.data["sha256"]}  /mnt/$dev$path", TerminalLineTone.INFO))
                                "xxd", "hexdump" -> {
                                    val hex = (res.data["hex_preview"] as? String).orEmpty()
                                    out.add(TerminalOutputLine(nextId(), "Hex /mnt/$dev$path (${res.data["size_bytes"]}B, sha=${res.data["sha256"]?.toString()?.take(12)}):", TerminalLineTone.INFO))
                                    hex.lines().forEach { out.add(TerminalOutputLine(nextId(), it)) }
                                }
                                else -> {
                                    val content = (res.data["content"] as? String).orEmpty()
                                    if (content.isEmpty()) out.add(TerminalOutputLine(nextId(), "(empty file)"))
                                    else content.lines().forEach { out.add(TerminalOutputLine(nextId(), it)) }
                                }
                            }
                        }
                    }
                    "cp", "import" -> {
                        val rawSrc = rest.firstOrNull()
                        if (rawSrc.isNullOrBlank()) {
                            fail("usage: ext cp <device_id:/path | /mnt/dev/path> [workspace_dest]")
                            return
                        }
                        val spec = parseExternalSpec(rawSrc)
                        val dev = spec?.first ?: rest.first()
                        val srcPath = spec?.second ?: rest.getOrNull(1) ?: run {
                            fail("usage: ext cp <device_id:/path> [workspace_dest]")
                            return
                        }
                        val dst = if (spec != null) rest.getOrNull(1).orEmpty() else rest.getOrNull(2).orEmpty()
                        val res = CapabilityRegistry.invoke(
                            "ext.import",
                            mapOf("device_id" to dev, "source_path" to srcPath, "dest_path" to dst),
                            cliCtx
                        )
                        if (!res.ok) fail(res.errorMessage ?: res.summary)
                        else out.add(TerminalOutputLine(nextId(), res.summary, TerminalLineTone.SUCCESS))
                    }
                    "write", "append" -> {
                        val rawTarget = rest.firstOrNull()
                        if (rawTarget.isNullOrBlank()) {
                            fail("usage: ext $sub <device_id:/path | /mnt/dev/path> <content...>")
                            return
                        }
                        val spec = parseExternalSpec(rawTarget)
                        val dev = spec?.first ?: rest.first()
                        val path = spec?.second ?: rest.getOrNull(1) ?: run {
                            fail("usage: ext $sub <device_id:/path | /mnt/dev/path> <content...>")
                            return
                        }
                        val contentStartIdx = if (spec != null) 1 else 2
                        val payload = rest.drop(contentStartIdx).joinToString(" ")
                        val res = CapabilityRegistry.invoke(
                            "ext.write",
                            mapOf(
                                "device_id" to dev,
                                "path" to path,
                                "content" to payload,
                                "append" to (sub == "append"),
                                "create_dirs" to true
                            ),
                            cliCtx
                        )
                        if (!res.ok) fail(res.errorMessage ?: res.summary)
                        else out.add(TerminalOutputLine(nextId(), res.summary, TerminalLineTone.SUCCESS))
                    }
                    "mkdir" -> {
                        val rawTarget = rest.firstOrNull()
                        if (rawTarget.isNullOrBlank()) {
                            fail("usage: ext mkdir <device_id:/path | /mnt/dev/path>")
                            return
                        }
                        val spec = parseExternalSpec(rawTarget)
                        val dev = spec?.first ?: rest.first()
                        val path = spec?.second ?: rest.getOrNull(1) ?: run {
                            fail("usage: ext mkdir <device_id:/path | /mnt/dev/path>")
                            return
                        }
                        val res = CapabilityRegistry.invoke(
                            "ext.mkdir",
                            mapOf("device_id" to dev, "path" to path),
                            cliCtx
                        )
                        if (!res.ok) fail(res.errorMessage ?: res.summary)
                        else out.add(TerminalOutputLine(nextId(), res.summary, TerminalLineTone.SUCCESS))
                    }
                    "rm", "delete" -> {
                        val rawTarget = rest.firstOrNull()
                        if (rawTarget.isNullOrBlank()) {
                            fail("usage: ext rm <device_id:/path | /mnt/dev/path>")
                            return
                        }
                        val spec = parseExternalSpec(rawTarget)
                        val dev = spec?.first ?: rest.first()
                        val path = spec?.second ?: rest.getOrNull(1) ?: run {
                            fail("usage: ext rm <device_id:/path | /mnt/dev/path>")
                            return
                        }
                        val res = CapabilityRegistry.invoke(
                            "ext.delete",
                            mapOf("device_id" to dev, "path" to path, "confirm" to true),
                            cliCtx
                        )
                        if (!res.ok) fail(res.errorMessage ?: res.summary)
                        else out.add(TerminalOutputLine(nextId(), res.summary, TerminalLineTone.WARN))
                    }
                    "export", "push" -> {
                        val wsSrc = rest.firstOrNull()
                        val rawDst = rest.getOrNull(1)
                        if (wsSrc.isNullOrBlank() || rawDst.isNullOrBlank()) {
                            fail("usage: ext export <workspace_path> <device_id:/path | /mnt/dev/path | device_id>")
                            return
                        }
                        val spec = parseExternalSpec(rawDst)
                        val dev = spec?.first ?: rawDst
                        val dstPath = spec?.second ?: rest.getOrNull(2).orEmpty()
                        val res = CapabilityRegistry.invoke(
                            "ext.export",
                            mapOf("workspace_path" to wsSrc, "device_id" to dev, "dest_path" to dstPath),
                            cliCtx
                        )
                        if (!res.ok) fail(res.errorMessage ?: res.summary)
                        else out.add(TerminalOutputLine(nextId(), res.summary, TerminalLineTone.SUCCESS))
                    }
                    else -> fail("usage: ext [devices | mount [local|saf|<id>] | unmount <id> | ls <dev:/p> | cat <dev:/p> | write <dev:/p> <text> | mkdir <dev:/p> | rm <dev:/p> | xxd <dev:/p> | sha256 <dev:/p> | cp <dev:/p> [dest] | export <ws> <dev:/p>]")
                }
            }
        }
    }

    suspend fun handleJq(
        args: List<String>,
        stdin: List<String>?,
        readSource: suspend (String) -> String?,
        out: MutableList<TerminalOutputLine>,
        nextId: () -> String,
        fail: (String) -> Unit
    ) {
        val rawOutput = "-r" in args || "--raw-output" in args
        val positional = args.filterNot { it.startsWith("-") }
        val filter = positional.firstOrNull()?.ifBlank { "." } ?: "."
        val fileArg = positional.getOrNull(1)
        val jsonText = when {
            fileArg != null -> readSource(fileArg) ?: run {
                fail("jq: cannot read '$fileArg'")
                return
            }
            stdin != null -> stdin.joinToString("\n")
            else -> {
                fail("jq: usage: jq [-r] '<filter>' [file] (or pipe JSON stdin)")
                return
            }
        }.trim()

        val parsed = runCatching { JSONTokener(jsonText).nextValue() }.getOrElse {
            fail("jq: invalid JSON (${it.message})")
            return
        }
        val selected = runCatching { evaluateJqFilter(parsed, filter) }.getOrElse {
            fail("jq: ${it.message}")
            return
        }
        formatJqValue(selected, rawOutput).lines().forEach { line ->
            out.add(TerminalOutputLine(nextId(), line, TerminalLineTone.NORMAL))
        }
    }

    suspend fun handleSed(
        args: List<String>,
        stdin: List<String>?,
        readSource: suspend (String) -> String?,
        writeTarget: suspend (String, String) -> Boolean,
        out: MutableList<TerminalOutputLine>,
        nextId: () -> String,
        fail: (String) -> Unit
    ) {
        val inPlace = "-i" in args
        val positional = args.filterNot { it == "-i" || it == "-E" }
        val expr = positional.firstOrNull()
        val fileArg = positional.getOrNull(1)
        if (expr.isNullOrBlank()) {
            fail("sed: usage: sed [-i] 's/pattern/replacement/[g]' [file]")
            return
        }
        val sub = parseSedSubstitute(expr) ?: run {
            fail("sed: invalid expression '$expr' (expected s/pat/repl/ or s/pat/repl/g)")
            return
        }
        val sourceText = when {
            fileArg != null -> readSource(fileArg) ?: run {
                fail("sed: cannot read '$fileArg'")
                return
            }
            stdin != null -> stdin.joinToString("\n")
            else -> {
                fail("sed: missing file or stdin")
                return
            }
        }

        val regex = runCatching {
            val opts = if (sub.ignoreCase) setOf(RegexOption.IGNORE_CASE) else emptySet()
            Regex(sub.pattern, opts)
        }.getOrElse { Regex(sub.pattern, RegexOption.LITERAL) }

        val replaced = sourceText.lines().joinToString("\n") { line ->
            if (sub.global) regex.replace(line, sub.replacement) else regex.replaceFirst(line, sub.replacement)
        }
        if (inPlace) {
            if (fileArg == null) {
                fail("sed: -i requires a workspace file path")
                return
            }
            if (writeTarget(fileArg, replaced)) {
                out.add(TerminalOutputLine(nextId(), "Updated $fileArg in-place (${replaced.length}B)", TerminalLineTone.SUCCESS))
            } else {
                fail("sed: cannot write '$fileArg'")
            }
        } else {
            replaced.lines().forEach { out.add(TerminalOutputLine(nextId(), it)) }
        }
    }

    suspend fun handleAwk(
        args: List<String>,
        stdin: List<String>?,
        readSource: suspend (String) -> String?,
        out: MutableList<TerminalOutputLine>,
        nextId: () -> String,
        fail: (String) -> Unit
    ) {
        val fIdx = args.indexOf("-F")
        val delim = if (fIdx >= 0) args.getOrNull(fIdx + 1) else null
        val positional = args.filterIndexed { idx, s ->
            idx != fIdx && (fIdx < 0 || idx != fIdx + 1) && !s.startsWith("-F")
        }.let { list ->
            val inlineF = args.firstOrNull { it.startsWith("-F") && it.length > 2 }
            list
        }
        val resolvedDelim = delim ?: args.firstOrNull { it.startsWith("-F") && it.length > 2 }?.drop(2)
        val program = positional.firstOrNull()
        val fileArg = positional.getOrNull(1)
        if (program.isNullOrBlank()) {
            fail("awk: usage: awk [-F delim] '{print $1, $2}' [file]")
            return
        }
        val lines = when {
            fileArg != null -> (readSource(fileArg) ?: run {
                fail("awk: cannot read '$fileArg'")
                return
            }).lines()
            stdin != null -> stdin
            else -> {
                fail("awk: missing file or stdin")
                return
            }
        }

        val body = program.trim().removePrefix("{").removeSuffix("}").trim()
        val printSpec = Regex("""^print\s*(.*)$""").find(body)?.groupValues?.get(1)?.trim() ?: "$0"
        val items = when {
            printSpec.isBlank() -> listOf("$0")
            ',' in printSpec -> printSpec.split(',').map { it.trim() }
            else -> Regex("""\$\d+|"[^"]*"|\bNR\b|\bNF\b""")
                .findAll(printSpec)
                .map { it.value }
                .toList()
                .ifEmpty { listOf(printSpec) }
        }
        lines.forEachIndexed { lineIdx, line ->
            val fields = if (resolvedDelim != null) {
                line.split(resolvedDelim)
            } else {
                line.trim().split(Regex("""\s+""")).filter { it.isNotEmpty() }
            }
            val rendered = items.joinToString(" ") { expr ->
                when (expr) {
                    "$0" -> line
                    "NR" -> (lineIdx + 1).toString()
                    "NF" -> fields.size.toString()
                    else -> {
                        if (expr.startsWith("$")) {
                            val idx = expr.drop(1).toIntOrNull()
                            if (idx != null && idx in 1..fields.size) fields[idx - 1] else ""
                        } else {
                            expr.removeSurrounding("\"")
                        }
                    }
                }
            }
            out.add(TerminalOutputLine(nextId(), rendered))
        }
    }

    suspend fun handleCutOrTr(
        cmd: String,
        args: List<String>,
        stdin: List<String>?,
        readSource: suspend (String) -> String?,
        out: MutableList<TerminalOutputLine>,
        nextId: () -> String,
        fail: (String) -> Unit
    ) {
        if (cmd == "cut") {
            val dIdx = args.indexOf("-d")
            val delim = if (dIdx >= 0) args.getOrNull(dIdx + 1) ?: "\t" else "\t"
            val fIdx = args.indexOf("-f")
            val fieldsSpec = if (fIdx >= 0) args.getOrNull(fIdx + 1) else null
            val fileArg = args.firstOrNull { !it.startsWith("-") && it != delim && it != fieldsSpec }
            if (fieldsSpec.isNullOrBlank()) {
                fail("cut: usage: cut -d <delim> -f 1,2 [file]")
                return
            }
            val lines = when {
                fileArg != null -> (readSource(fileArg) ?: run { fail("cut: cannot read '$fileArg'"); return }).lines()
                stdin != null -> stdin
                else -> emptyList()
            }
            val indices = fieldsSpec.split(',').mapNotNull { it.trim().toIntOrNull() }
            lines.forEach { l ->
                val parts = l.split(delim)
                val row = indices.mapNotNull { idx -> parts.getOrNull(idx - 1) }.joinToString(delim)
                out.add(TerminalOutputLine(nextId(), row))
            }
        } else {
            // tr
            val pos = args.filterNot { it.startsWith("-") }
            val from = pos.getOrNull(0)
            val to = pos.getOrNull(1)
            if (from == null || to == null) {
                fail("tr: usage: <cmd> | tr <from_chars> <to_chars>")
                return
            }
            val fromExpanded = expandCharSet(from)
            val toExpanded = expandCharSet(to)
            val src = stdin ?: emptyList()
            src.forEach { line ->
                val mapped = buildString {
                    line.forEach { ch ->
                        val i = fromExpanded.indexOf(ch)
                        if (i >= 0) {
                            append(toExpanded.getOrElse(i) { toExpanded.last() })
                        } else append(ch)
                    }
                }
                out.add(TerminalOutputLine(nextId(), mapped))
            }
        }
    }

    suspend fun handleDiff(
        args: List<String>,
        readSource: suspend (String) -> String?,
        out: MutableList<TerminalOutputLine>,
        nextId: () -> String,
        fail: (String) -> Unit
    ) {
        if (args.size < 2) {
            fail("diff: usage: diff <fileA> <fileB> (supports workspace files and /mnt/... external files)")
            return
        }
        val aText = readSource(args[0]) ?: run {
            fail("diff: cannot read '${args[0]}'")
            return
        }
        val bText = readSource(args[1]) ?: run {
            fail("diff: cannot read '${args[1]}'")
            return
        }
        if (aText == bText) {
            out.add(TerminalOutputLine(nextId(), "Files '${args[0]}' and '${args[1]}' are identical.", TerminalLineTone.SUCCESS))
            return
        }
        out.add(TerminalOutputLine(nextId(), "--- ${args[0]}", TerminalLineTone.DIFF_HUNK))
        out.add(TerminalOutputLine(nextId(), "+++ ${args[1]}", TerminalLineTone.DIFF_HUNK))
        val oldLines = aText.lines()
        val newLines = bText.lines()
        val m = oldLines.size
        val n = newLines.size
        val dp = Array(m + 1) { IntArray(n + 1) }
        for (i in m - 1 downTo 0) {
            for (j in n - 1 downTo 0) {
                dp[i][j] = if (oldLines[i] == newLines[j]) dp[i + 1][j + 1] + 1 else max(dp[i + 1][j], dp[i][j + 1])
            }
        }
        var i = 0
        var j = 0
        while (i < m && j < n) {
            if (oldLines[i] == newLines[j]) {
                out.add(TerminalOutputLine(nextId(), " ${oldLines[i]}"))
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
            out.add(TerminalOutputLine(nextId(), "-${oldLines[i++]}", TerminalLineTone.DIFF_DEL))
        }
        while (j < n) {
            out.add(TerminalOutputLine(nextId(), "+${newLines[j++]}", TerminalLineTone.DIFF_ADD))
        }
    }

    suspend fun handleHexDigestBase64(
        cmd: String,
        args: List<String>,
        stdin: List<String>?,
        readSource: suspend (String) -> String?,
        bridge: CapabilityRuntimeBridge,
        out: MutableList<TerminalOutputLine>,
        nextId: () -> String,
        fail: (String) -> Unit
    ) {
        when (cmd) {
            "xxd", "hexdump" -> {
                val target = args.firstOrNull { !it.startsWith("-") }
                val spec = target?.let { parseExternalSpec(it) }
                if (spec != null) {
                    val res = bridge.externalReadFile(spec.first, spec.second, 4096)
                    if (res["ok"] == false) {
                        fail((res["error_message"] as? String) ?: "Cannot read $target")
                    } else {
                        val hex = (res["hex_preview"] as? String).orEmpty()
                        hex.lines().forEach { out.add(TerminalOutputLine(nextId(), it)) }
                    }
                    return
                }
                val bytes = when {
                    target != null -> (readSource(target) ?: run { fail("$cmd: cannot read '$target'"); return }).toByteArray()
                    stdin != null -> stdin.joinToString("\n").toByteArray()
                    else -> { fail("$cmd: usage: $cmd <file>"); return }
                }
                ExternalStorageBridge.formatHexDump(bytes, maxLines = 48).lines().forEach {
                    out.add(TerminalOutputLine(nextId(), it))
                }
            }
            "sha256sum", "md5sum" -> {
                val algo = if (cmd == "sha256sum") "SHA-256" else "MD5"
                val target = args.firstOrNull { !it.startsWith("-") }
                val spec = target?.let { parseExternalSpec(it) }
                if (spec != null && cmd == "sha256sum") {
                    val res = bridge.externalReadFile(spec.first, spec.second, 512 * 1024)
                    if (res["ok"] == false) fail((res["error_message"] as? String) ?: "Cannot hash $target")
                    else out.add(TerminalOutputLine(nextId(), "${res["sha256"]}  $target", TerminalLineTone.INFO))
                    return
                }
                val text = when {
                    target != null -> readSource(target) ?: run { fail("$cmd: cannot read '$target'"); return }
                    stdin != null -> stdin.joinToString("\n")
                    else -> { fail("$cmd: missing input"); return }
                }
                val hex = MessageDigest.getInstance(algo).digest(text.toByteArray()).joinToString("") { "%02x".format(it) }
                out.add(TerminalOutputLine(nextId(), "$hex  ${target ?: "-"}", TerminalLineTone.INFO))
            }
            "base64" -> {
                val decode = "-d" in args || "--decode" in args
                val arg = args.firstOrNull { !it.startsWith("-") }
                val raw = when {
                    arg != null -> readSource(arg) ?: arg
                    stdin != null -> stdin.joinToString("\n")
                    else -> { fail("base64: missing input"); return }
                }
                val result = runCatching {
                    if (decode) String(Base64.decode(raw.trim(), Base64.DEFAULT), Charsets.UTF_8)
                    else Base64.encodeToString(raw.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
                }.getOrElse {
                    fail("base64: invalid input (${it.message})")
                    return
                }
                result.lines().forEach { out.add(TerminalOutputLine(nextId(), it)) }
            }
        }
    }

    private data class SedSub(val pattern: String, val replacement: String, val global: Boolean, val ignoreCase: Boolean)

    private fun parseSedSubstitute(expr: String): SedSub? {
        val clean = expr.trim()
        if (!clean.startsWith("s") || clean.length < 4) return null
        val delim = clean[1]
        val parts = mutableListOf<String>()
        val cur = StringBuilder()
        var escaped = false
        for (i in 2 until clean.length) {
            val c = clean[i]
            if (escaped) {
                cur.append(c)
                escaped = false
            } else if (c == '\\') {
                cur.append(c)
                escaped = true
            } else if (c == delim) {
                parts += cur.toString()
                cur.clear()
            } else {
                cur.append(c)
            }
        }
        parts += cur.toString()
        if (parts.size < 3) return null
        val flags = parts.getOrNull(2).orEmpty()
        return SedSub(
            pattern = parts[0],
            replacement = parts[1],
            global = 'g' in flags,
            ignoreCase = 'i' in flags
        )
    }

    private fun evaluateJqFilter(root: Any, filter: String): Any? {
        val f = filter.trim()
        if (f == ".") return root
        if (f == "keys" && root is JSONObject) {
            val arr = JSONArray()
            root.keys().forEachRemaining { arr.put(it) }
            return arr
        }
        if (f == "length") {
            return when (root) {
                is JSONArray -> root.length()
                is JSONObject -> root.length()
                is String -> root.length
                else -> 0
            }
        }
        val clean = f.removePrefix(".")
        if (clean.isEmpty()) return root
        var cur: Any? = root
        val segments = Regex("""([^.\[\]]+)|(\[\d+\])""").findAll(clean).map { it.value }.toList()
        for (seg in segments) {
            cur = when {
                seg.startsWith("[") && seg.endsWith("]") -> {
                    val idx = seg.drop(1).dropLast(1).toIntOrNull() ?: error("Bad index $seg")
                    when (cur) {
                        is JSONArray -> cur.opt(idx)
                        else -> null
                    }
                }
                seg == "keys" && cur is JSONObject -> {
                    JSONArray().apply { cur.keys().forEachRemaining { put(it) } }
                }
                seg == "length" -> when (cur) {
                    is JSONArray -> cur.length()
                    is JSONObject -> cur.length()
                    is String -> cur.length
                    else -> 0
                }
                else -> when (cur) {
                    is JSONObject -> if (cur.has(seg)) cur.opt(seg) else null
                    else -> null
                }
            }
        }
        return cur
    }

    private fun formatJqValue(value: Any?, raw: Boolean): String = when (value) {
        null, JSONObject.NULL -> "null"
        is JSONObject -> value.toString(2)
        is JSONArray -> value.toString(2)
        is String -> if (raw) value else JSONObject.quote(value)
        else -> value.toString()
    }

    private fun expandCharSet(spec: String): String {
        val sb = StringBuilder()
        var i = 0
        while (i < spec.length) {
            if (i + 2 < spec.length && spec[i + 1] == '-') {
                val start = spec[i]
                val end = spec[i + 2]
                if (start <= end) {
                    for (c in start..end) sb.append(c)
                }
                i += 3
            } else {
                sb.append(spec[i])
                i++
            }
        }
        return sb.toString()
    }
}
