package com.example.data.ai

import com.example.domain.AutonomousDecision
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withTimeout

/**
 * Self-contained conversational reasoning, NLU command planning, failure recovery,
 * and storyboard synthesis engine for Luna Core.
 *
 * Operates completely independently with zero cloud dependencies, zero Gemini API calls,
 * and zero prompt/content moderation filters.
 */
object LunaCoreIntelligence {

    private val fallbackEmbeddedRuntime: com.example.data.ai.local.LunaEmbeddedLmRuntime by lazy {
        com.example.data.ai.local.LunaEmbeddedLmRuntime.fallbackForUnitTests()
    }

    private val fallbackDialogueEngine: com.example.data.ai.local.LunaLocalConversationalIntelligence by lazy {
        com.example.data.ai.local.LunaLocalConversationalIntelligence(fallbackEmbeddedRuntime)
    }

    fun streamDialogue(
        systemPrompt: String,
        userPrompt: String,
        historyContents: List<LunaContextMessage>,
        timeoutMs: Long,
        localLlmManager: com.example.data.ai.local.LocalLlmManager? = null
    ): Flow<AiUiState> = flow {
        emit(AiUiState.Loading)
        if (localLlmManager != null) {
            var latest = ""
            withTimeout(timeoutMs) {
                localLlmManager.streamLocalDialogue(
                    systemPrompt = systemPrompt,
                    userPrompt = userPrompt,
                    historyContents = historyContents
                ).collect { cumulative ->
                    if (cumulative.isNotBlank()) {
                        latest = cumulative
                        emit(AiUiState.Streaming(cumulative))
                    }
                }
            }
            val trimmed = latest.trim()
            if (trimmed.isNotEmpty()) {
                emit(AiUiState.Success(trimmed))
            } else {
                emit(AiUiState.Error("Luna Core produced an empty response."))
            }
            return@flow
        }

        val fullReply = withTimeout(timeoutMs) {
            composeTextReply(
                systemPrompt = systemPrompt,
                userPrompt = userPrompt,
                historyContents = historyContents
            )
        }
        val tokens = fullReply.split(Regex("(?<=\\s)"))
        val acc = StringBuilder()
        var emittedChunks = 0
        for (tok in tokens) {
            acc.append(tok)
            emittedChunks++
            if (emittedChunks % 3 == 0 || tok.endsWith("\n")) {
                emit(AiUiState.Streaming(acc.toString()))
                delay(8L)
            }
        }
        val trimmed = acc.toString().trim()
        if (trimmed.isNotEmpty()) {
            emit(AiUiState.Success(trimmed))
        } else {
            emit(AiUiState.Error("Luna Core produced an empty response."))
        }
    }.flowOn(Dispatchers.Default)

    internal fun composeTextReply(
        systemPrompt: String,
        userPrompt: String,
        historyContents: List<LunaContextMessage>
    ): String = fallbackDialogueEngine.generateDialogueTurn(
        systemPrompt = systemPrompt,
        userPrompt = userPrompt,
        historyContents = historyContents
    ).reply

    fun planCommand(
        screenContext: String,
        userCommand: String
    ): AiAgentPlan {
        val raw = userCommand.trim()
        val q = raw.lowercase()
        val ops = mutableListOf<AiScreenOperation>()

        // 1. Direct terminal / shell / git invocation
        if (q.startsWith("git ") || q.startsWith("ls") || q.startsWith("cat ") || q.startsWith("pwd") ||
            q.startsWith("grep ") || q.startsWith("diag") || q.startsWith("analyze") || q.startsWith("/")
        ) {
            val cmd = raw.removePrefix("/").trim()
            ops += AiScreenOperation.TerminalRun(command = cmd, openCodeTab = true)
            return AiAgentPlan(
                reply = "I ran `$cmd` in the workspace terminal.",
                operations = ops,
                summary = "Run terminal command: $cmd"
            )
        }

        val termExplicit = Regex("""(?:run|execute)\s+(?:terminal\s+|command\s+)?[`"']?((?:git|ls|pwd|cat|grep|find|wc|tree|test|diag|analyze|run|mkdir)[^`"'\n]*)[`"']?""", RegexOption.IGNORE_CASE)
            .find(raw)?.groupValues?.getOrNull(1)?.trim()
        if (termExplicit != null) {
            ops += AiScreenOperation.TerminalRun(command = termExplicit, openCodeTab = true)
            return AiAgentPlan(
                reply = "I executed `$termExplicit` in the Code terminal.",
                operations = ops,
                summary = "Run `$termExplicit`"
            )
        }

        // 2. Media creation: Image / Artwork / Video
        if (q.containsAny("image", "picture", "photo", "artwork", "illustration", "poster", "portrait", "wallpaper") &&
            q.containsAny("create", "generate", "make", "draw", "paint", "render", "design", "edit")
        ) {
            val fileMatch = Regex("""\b([A-Za-z0-9_-]{2,32}\.(?:png|jpg|jpeg|webp))\b""", RegexOption.IGNORE_CASE).find(raw)?.groupValues?.getOrNull(1)
            val style = when {
                q.containsAny("sunset", "warm", "golden") -> "sunset"
                q.containsAny("geometric", "abstract", "prism") -> "geometric"
                q.containsAny("chart", "graph") -> "chart"
                q.containsAny("grid", "neon", "cyber") -> "grid"
                else -> "aurora"
            }
            val title = raw
                .replace(Regex("""^(?:please\s+)?(?:create|generate|make|draw|paint|render)\s+(?:an?\s+)?(?:image|picture|artwork|illustration|poster)\s*(?:of|for|about|named)?\s*""", RegexOption.IGNORE_CASE), "")
                .trim()
                .ifBlank { "Luna Artwork" }
                .take(36)
            val fileName = fileMatch ?: "${title.replace(Regex("[^A-Za-z0-9_-]"), "_").take(24).ifBlank { "luna_art" }}.png"
            ops += AiScreenOperation.MediaCreateImage(
                name = fileName,
                title = title,
                prompt = raw,
                style = style,
                openMediaTab = true
            )
            return AiAgentPlan(
                reply = "I synthesized \"$fileName\" with Luna Media Engine and opened the Media studio.",
                operations = ops,
                summary = "Generate image $fileName"
            )
        }

        if (q.containsAny("video", "clip", "movie", "animation", "mp4") &&
            q.containsAny("create", "generate", "make", "render", "animate", "synthesize")
        ) {
            val dur = Regex("""(\d+)\s*s\b""").find(q)?.groupValues?.getOrNull(1)?.toIntOrNull()?.coerceIn(3, 12) ?: 6
            val fileName = Regex("""\b([A-Za-z0-9_-]{2,28}\.mp4)\b""", RegexOption.IGNORE_CASE).find(raw)?.groupValues?.getOrNull(1)
                ?: "Luna_Video.mp4"
            ops += AiScreenOperation.MediaCreateVideo(
                name = fileName,
                title = fileName.removeSuffix(".mp4"),
                prompt = raw,
                durationSeconds = dur,
                openMediaTab = true
            )
            return AiAgentPlan(
                reply = "I'm synthesizing \"$fileName\" (${dur}s H.264) in the Media studio.",
                operations = ops,
                summary = "Synthesize video $fileName"
            )
        }

        // 3. Self-Diagnostic, Isolation & Self-Repair
        if (q.containsAny("self-check", "self check", "diagnostic", "diagnose", "isolate", "self-repair", "self repair", "auto-repair", "auto repair", "heal workspace")) {
            ops += AiScreenOperation.CapabilityCall("diag.self_check", emptyMap())
            if (q.containsAny("isolate", "root cause", "repair", "fix", "heal")) {
                ops += AiScreenOperation.CapabilityCall("diag.isolate", mapOf("symptom" to raw.take(140)))
            }
            if (q.containsAny("repair", "fix", "heal")) {
                ops += AiScreenOperation.CapabilityCall("diag.repair", mapOf("include_code_repairs" to true, "dry_run" to false))
            }
            return AiAgentPlan(
                reply = "I queued Luna's self-diagnostic, fault isolation, and repair pipeline.",
                operations = ops,
                summary = "Run Luna self-diagnostics & repair"
            )
        }

        // 3b. Authorized Defensive Security Audit & Loopback Pentest
        if (q.containsAny("pentest", "pen test", "penetration test", "security audit", "security scan", "security posture", "vulnerability scan")) {
            when {
                q.containsAny("remote", "gateway", "server") -> {
                    ops += AiScreenOperation.CapabilityCall("sec.pentest_remote_gateway", mapOf("start_ephemeral_if_stopped" to true))
                }
                q.contains("posture") -> {
                    ops += AiScreenOperation.CapabilityCall("sec.pentest_app_posture", emptyMap())
                }
                q.containsAny("workspace", "code", "secret", "xss") -> {
                    ops += AiScreenOperation.CapabilityCall("sec.pentest_workspace", mapOf("path" to "/"))
                }
                else -> {
                    ops += AiScreenOperation.CapabilityCall("sec.pentest_workspace", mapOf("path" to "/"))
                    ops += AiScreenOperation.CapabilityCall("sec.pentest_remote_gateway", mapOf("start_ephemeral_if_stopped" to true))
                    ops += AiScreenOperation.CapabilityCall("sec.pentest_app_posture", emptyMap())
                }
            }
            return AiAgentPlan(
                reply = "I queued Luna's defensive security audit and loopback self-pentest suite.",
                operations = ops,
                summary = "Run defensive security audit"
            )
        }

        // 3c. Offline / Local Memory, Search & Workspace Bundle
        if (q.containsAny("offline status", "local status")) {
            ops += AiScreenOperation.CapabilityCall("local.status", emptyMap())
            return AiAgentPlan("I checked Luna's offline runtime and local storage readiness.", ops, "Inspect local offline status")
        }
        val rememberLocalMatch = Regex("""remember\s+locally\s+([A-Za-z0-9_.-]+)\s*[:=]\s*(.+)""", RegexOption.IGNORE_CASE).find(raw)
        if (rememberLocalMatch != null) {
            val k = rememberLocalMatch.groupValues[1].trim()
            val v = rememberLocalMatch.groupValues[2].trim()
            ops += AiScreenOperation.CapabilityCall("local.memory", mapOf("action" to "save", "key" to k, "value" to v))
            return AiAgentPlan("I saved '$k' to persistent offline local memory.", ops, "Save local memory '$k'")
        }
        if (q.containsAny("local memory", "offline memory", "recall memory", "list memory")) {
            ops += AiScreenOperation.CapabilityCall("local.memory", mapOf("action" to "list"))
            return AiAgentPlan("I listed your persistent offline local memory entries.", ops, "List local memory")
        }
        if (q.containsAny("offline search", "local search")) {
            val queryTerm = raw.replace(Regex("""^(?:offline|local)\s+search\s*(?:for)?\s*""", RegexOption.IGNORE_CASE), "")
                .trim().ifBlank { "Luna" }
            ops += AiScreenOperation.CapabilityCall("local.search", mapOf("query" to queryTerm, "scope" to "all"))
            return AiAgentPlan("I searched Docs, Sheets, Slides, Code, Mail, and Local Memory offline for '$queryTerm'.", ops, "Offline local search")
        }
        if (q.contains("export") && (q.contains("offline") || q.contains("bundle"))) {
            ops += AiScreenOperation.CapabilityCall("local.export_bundle", mapOf("action" to "export", "include_memory" to true))
            return AiAgentPlan("I exported a checksummed .lumen.json offline workspace bundle.", ops, "Export offline bundle")
        }

        // 4. Plugins & Remote Takeover
        if (q.contains("plugin")) {
            val cap = when {
                q.contains("install") || q.contains("add") -> "plugin.install"
                q.contains("disable") || q.contains("enable") -> "plugin.manage"
                else -> "plugin.search"
            }
            val args = if (cap == "plugin.search") {
                mapOf("query" to raw.replace(Regex("search|plugins?|for", RegexOption.IGNORE_CASE), "").trim(), "category" to "all")
            } else emptyMap()
            ops += AiScreenOperation.CapabilityCall(cap, args)
            return AiAgentPlan(
                reply = "I inspected the Luna plugin registry via `$cap`.",
                operations = ops,
                summary = "Run $cap"
            )
        }
        if (q.contains("remote takeover") || q.contains("remote access") || q.contains("remote session")) {
            val cap = if (q.containsAny("start", "enable", "open")) "remote.server" else "remote.status"
            val args = if (cap == "remote.server") mapOf("action" to "start") else mapOf("include_token" to false)
            ops += AiScreenOperation.CapabilityCall(cap, args)
            return AiAgentPlan(
                reply = "I updated remote gateway status via `$cap`.",
                operations = ops,
                summary = "Remote control ($cap)"
            )
        }

        // 5. Space navigation & Theme / UI Toggles
        val spaceTarget = when {
            q.containsAny("open", "switch to", "go to", "show") && q.contains("media") -> "media"
            q.containsAny("open", "switch to", "go to", "show") && q.contains("code") -> "code"
            q.containsAny("open", "switch to", "go to", "show") && q.containsAny("doc", "docs", "document") -> "docs"
            q.containsAny("open", "switch to", "go to", "show") && q.containsAny("sheet", "sheets", "spreadsheet") -> "sheets"
            q.containsAny("open", "switch to", "go to", "show") && q.containsAny("slide", "slides", "deck") -> "slides"
            q.containsAny("open", "switch to", "go to", "show") && q.contains("mail tab") -> "mail"
            q.containsAny("open", "switch to", "go to", "show") && q.contains("mail") && !q.containsAny("mail app", "email app", "gmail") -> "mail"
            q.containsAny("open", "switch to", "go to", "show") && q.contains("files") && !q.containsAny("file manager", "files app") -> "files"
            q.containsAny("open", "switch to", "go to", "show") && q.containsAny("activity", "tasks", "processes") -> "activity"
            q.containsAny("open", "switch to", "go to", "show") && q.containsAny("home", "luna") -> "home"
            else -> null
        }
        if (spaceTarget != null) {
            ops += AiScreenOperation.NavigateSpace(spaceTarget)
            return AiAgentPlan(
                reply = "I switched your workspace to ${spaceTarget.replaceFirstChar { it.uppercase() }}.",
                operations = ops,
                summary = "Navigate to $spaceTarget"
            )
        }

        // 5b. Direct Phone Device Launches (Web Browser, Dialer, Phone Settings, Built-in & Installed Apps)
        tryPlanDirectDeviceCommand(raw)?.let { return it }

        if (q.contains("dark theme") || q.contains("dark mode")) {
            ops += AiScreenOperation.ToggleTheme(dark = true)
            return AiAgentPlan("I switched to dark glass theme.", ops, "Enable dark theme")
        }
        if (q.contains("light theme") || q.contains("light mode")) {
            ops += AiScreenOperation.ToggleTheme(dark = false)
            return AiAgentPlan("I switched to light glass theme.", ops, "Enable light theme")
        }
        if (q.contains("focus mode")) {
            val enable = when {
                q.containsAny("exit", "off", "disable", "stop") -> false
                q.containsAny("enter", "on", "enable", "start") -> true
                else -> null
            }
            ops += AiScreenOperation.ToggleFocus(enable)
            return AiAgentPlan("I updated Focus mode.", ops, "Toggle Focus mode")
        }
        if (q.contains("lite mode")) {
            val enable = when {
                q.containsAny("off", "disable") -> false
                q.containsAny("on", "enable") -> true
                else -> null
            }
            ops += AiScreenOperation.ToggleLite(enable)
            return AiAgentPlan("I updated Lite mode.", ops, "Toggle Lite mode")
        }

        // 6. Sheets formulas / cell edits
        val cellPutMatch = Regex("""(?:put|set|write)\s+(.+?)\s+(?:in|into|at)\s+([A-Za-z]{1,2}\d+|CURRENT)\b""", RegexOption.IGNORE_CASE).find(raw)
        if (cellPutMatch != null) {
            val exprRaw = cellPutMatch.groupValues[1].trim()
            val ref = cellPutMatch.groupValues[2].uppercase()
            val value = if (exprRaw.startsWith("=")) exprRaw else {
                val range = Regex("""([A-Za-z]{1,2}\d+\s*:\s*[A-Za-z]{1,2}\d+)""").find(exprRaw)?.groupValues?.getOrNull(1)?.replace(" ", "")?.uppercase()
                if (range != null) {
                    val fn = when {
                        exprRaw.contains("aver", ignoreCase = true) || exprRaw.contains("mean", ignoreCase = true) -> "AVERAGE"
                        exprRaw.contains("min", ignoreCase = true) -> "MIN"
                        exprRaw.contains("max", ignoreCase = true) -> "MAX"
                        exprRaw.contains("count", ignoreCase = true) -> "COUNT"
                        else -> "SUM"
                    }
                    "=$fn($range)"
                } else exprRaw
            }
            ops += AiScreenOperation.SheetSetCells(listOf(AiCellMutation(ref = ref, value = value, bold = value.startsWith("="))))
            return AiAgentPlan(
                reply = "I updated cell $ref to `$value`.",
                operations = ops,
                summary = "Set $ref = $value"
            )
        }

        // 7. Docs checklist / append
        if (q.contains("checklist")) {
            val tail = raw.substringAfter("checklist", "").trim().removePrefix(":").removePrefix("with").removePrefix("for").trim()
            val items = if (tail.contains(",")) {
                tail.split(",").map { it.trim() }.filter { it.isNotEmpty() }.map { AiChecklistEntry(it) }
            } else {
                listOf(
                    AiChecklistEntry(tail.ifBlank { "Define scope & goals" }),
                    AiChecklistEntry("Implement & verify changes"),
                    AiChecklistEntry("Review and finalize")
                )
            }
            ops += AiScreenOperation.DocInsertChecklist(items)
            return AiAgentPlan("I inserted a ${items.size}-item checklist into the document.", ops, "Insert checklist")
        }

        // 8. Slides add / theme
        if (q.contains("slide") && q.containsAny("add", "create", "new")) {
            val title = raw.replace(Regex(""".*slide\s*(?:about|on|for|titled)?\s*""", RegexOption.IGNORE_CASE), "")
                .trim().ifBlank { "Key Highlights" }.take(48)
            ops += AiScreenOperation.SlidesAddSlide(title, listOf("Core overview", "Key metrics & execution", "Next steps"))
            return AiAgentPlan("I added a slide titled \"$title\".", ops, "Add slide $title")
        }
        if (q.contains("theme") && q.containsAny("aurora", "glass", "sunset", "mint", "mono")) {
            val theme = listOf("aurora", "glass", "sunset", "mint", "mono").first { q.contains(it) }
            ops += AiScreenOperation.SlidesSetTheme(theme)
            return AiAgentPlan("I applied the $theme theme to the deck.", ops, "Set slide theme: $theme")
        }

        // 9. Email send / draft
        val emailMatch = Regex("""^(?:send\s+(?:an?\s+)?email\s+to|email)\s+([^\s,]+)(?:\s+about\s+(.+))?$""", RegexOption.IGNORE_CASE).find(raw)
        if (emailMatch != null) {
            val to = emailMatch.groupValues[1].trim()
            val topic = emailMatch.groupValues[2].trim().ifBlank { "Quick update" }
            ops += AiScreenOperation.SendEmail(
                to = to,
                subject = topic.replaceFirstChar { it.uppercase() }.take(64),
                body = "Hi $to,\n\nI wanted to follow up regarding $topic.\n\nBest,"
            )
            return AiAgentPlan("I prepared an email to $to about \"$topic\".", ops, "Email $to")
        }

        // 10. File rename / create / open
        val renameMatch = Regex("""rename\s+(?:this\s+file\s+|file\s+)?to\s+["']?([^"'\n]+)["']?""", RegexOption.IGNORE_CASE).find(raw)
        if (renameMatch != null) {
            val newName = renameMatch.groupValues[1].trim()
            ops += AiScreenOperation.FileRename(newName)
            return AiAgentPlan("I prepared to rename the file to \"$newName\".", ops, "Rename file to $newName")
        }
        val createMatch = Regex("""create\s+(?:a\s+)?(?:new\s+)?(doc|document|sheet|spreadsheet|slide|deck|code|script|file)\s*(?:named|called)?\s*["']?([^"'\n]*)["']?""", RegexOption.IGNORE_CASE).find(raw)
        if (createMatch != null && !q.contains("image")) {
            val kindRaw = createMatch.groupValues[1].lowercase()
            val fType = when {
                kindRaw.startsWith("sheet") || kindRaw.startsWith("spread") -> "sheet"
                kindRaw.startsWith("slide") || kindRaw.startsWith("deck") -> "slides"
                kindRaw.startsWith("code") || kindRaw.startsWith("script") -> "code"
                else -> "doc"
            }
            val name = createMatch.groupValues[2].trim()
            ops += AiScreenOperation.FileCreate(fType, name)
            return AiAgentPlan("I queued creation of a new $fType file${if (name.isNotBlank()) " \"$name\"" else ""}.", ops, "Create $fType file")
        }

        // 11. Code update / Code creation
        if (q.containsAny("write", "create", "update", "refactor", "fix") &&
            q.containsAny("code", "script", "python", "kotlin", "javascript", "html", "css", "function")
        ) {
            val ext = when {
                q.contains("python") || q.contains(".py") -> "py"
                q.contains("kotlin") || q.contains(".kt") -> "kt"
                q.contains("javascript") || q.contains(".js") -> "js"
                q.contains("css") -> "css"
                else -> "html"
            }
            if (q.contains("analyze")) {
                ops += AiScreenOperation.CapabilityCall("code.analyze", mapOf("path" to "/", "include_symbols" to true))
                return AiAgentPlan("I'm running static code analysis across the workspace.", ops, "Analyze workspace code")
            }
            if (q.contains("refactor")) {
                ops += AiScreenOperation.CapabilityCall("code.refactor", mapOf("action" to "format_code", "path" to "/", "dry_run" to false))
                return AiAgentPlan("I'm refactoring the active workspace code.", ops, "Refactor code")
            }
            if (q.contains("test")) {
                ops += AiScreenOperation.CapabilityCall("code.eval_test", mapOf("max_steps" to 10_000))
                return AiAgentPlan("I'm running sandboxed code evaluation tests.", ops, "Run code tests")
            }
            val snippet = synthesizeCodeSnippet(raw, ext)
            ops += AiScreenOperation.CodeUpdate(snippet, ext)
            ops += AiScreenOperation.NavigateSpace("code")
            return AiAgentPlan(
                reply = "I synthesized the $ext code and opened the Code workspace.",
                operations = ops,
                summary = "Write $ext code"
            )
        }

        // 12. Fallback to Luna's full 7-specialist Multi-Agent Orchestrator
        ops += AiScreenOperation.CapabilityCall(
            capabilityId = "core.execute_objective",
            args = mapOf("objective" to raw, "max_sub_steps" to 8, "max_rounds" to 3)
        )
        return AiAgentPlan(
            reply = "I mapped \"$raw\" through Luna Core's multi-agent specialist orchestrator.",
            operations = ops,
            summary = "Orchestrate: ${raw.take(48)}"
        )
    }

    fun replanAfterFailure(
        originalIntent: String,
        failedStepSummary: String,
        failureReason: String,
        remainingStepsSummary: String,
        customInstruction: String = ""
    ): AiAgentPlan {
        val combinedGoal = listOf(originalIntent, customInstruction).filter { it.isNotBlank() }.joinToString(" · ")
        val ops = mutableListOf<AiScreenOperation>()
        if (failureReason.contains("not found", ignoreCase = true) || failureReason.contains("missing", ignoreCase = true)) {
            ops += AiScreenOperation.CapabilityCall("fs.read_tree", mapOf("path" to "/", "max_depth" to 4))
        }
        ops += AiScreenOperation.CapabilityCall("diag.self_check", emptyMap())
        if (remainingStepsSummary.isNotBlank()) {
            ops += AiScreenOperation.CapabilityCall("diag.isolate", mapOf("symptom" to "$failedStepSummary: $failureReason".take(160)))
        }
        return AiAgentPlan(
            reply = "I replanned recovery for \"$combinedGoal\" after $failedStepSummary ($failureReason).",
            operations = ops,
            summary = "Recover: ${originalIntent.take(40)}"
        )
    }

    fun buildStoryboard(prompt: String, sceneCount: Int): List<VideoStoryboardScene> {
        val clean = prompt.trim()
        val count = sceneCount.coerceIn(2, 4)
        val beats = listOf(
            "Opening panorama" to "$clean, wide establishing composition, atmospheric lighting",
            "Dynamic motion" to "$clean, dramatic kinetic perspective, vivid neon aurora highlights",
            "Close detail" to "$clean, cinematic depth of field, rich reflections",
            "Horizon finale" to "$clean, sweeping final vista, luminous volumetric glow"
        )
        return (0 until count).map { idx ->
            val (label, promptDesc) = beats[idx]
            VideoStoryboardScene(
                visualPrompt = promptDesc,
                caption = "${clean.take(24)} · $label".take(42),
                durationSeconds = 2.0f
            )
        }
    }

    private fun extractAfterMarker(text: String, marker: String): String {
        val idx = text.indexOf(marker, ignoreCase = true)
        return if (idx >= 0) text.substring(idx + marker.length).trim() else ""
    }

    private fun extractField(source: String, prefix: String): String? {
        return source.lineSequence()
            .firstOrNull { it.trim().startsWith(prefix, ignoreCase = true) }
            ?.trim()
            ?.removePrefix(prefix)
            ?.trim()
    }

    private fun rewriteClearer(text: String): String {
        val cleaned = OfflineHelpers.grammarCleanup(text)
            .replace(Regex("""\b(in order to|due to the fact that|at this point in time|basically|actually)\b""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""[ \t]{2,}"""), " ")
            .trim()
        return cleaned.ifBlank { text }
    }

    private fun inferSpreadsheetFormula(requestBlock: String): String {
        val req = extractAfterMarker(requestBlock, "Request:").ifBlank { requestBlock }
        val cellRef = Regex("""Active cell:\s*([A-Za-z]{1,2}\d+)""").find(requestBlock)?.groupValues?.getOrNull(1)
        val coord = cellRef?.let { com.example.domain.FormulaEngine.parseRef(it) }
        return OfflineHelpers.formulaFromWords(
            description = req,
            cells = emptyMap(),
            selCol = coord?.col ?: 0,
            selRow = coord?.row ?: 1,
            anchorCol = coord?.col ?: 0,
            anchorRow = coord?.row ?: 1
        )
    }

    private fun explainCodeDeeply(promptBlock: String): String {
        val lang = Regex("""Language:\s*(\w+)""").find(promptBlock)?.groupValues?.getOrNull(1) ?: "code"
        val codeStart = promptBlock.indexOf("\n\n")
        val code = if (codeStart >= 0) promptBlock.substring(codeStart + 2).trim() else promptBlock
        val report = runCatching {
            com.example.domain.CodeIntelligenceEngine.analyzeFile("active.$lang", code, lang)
        }.getOrNull() ?: return OfflineHelpers.explainCodeOverview(code, lang)

        return buildString {
            appendLine("Here's my breakdown of this ${lang.uppercase()} source (${report.lineCount} lines, complexity ${report.complexity}):")
            if (report.symbols.isNotEmpty()) {
                appendLine("- Key symbols: ${report.symbols.take(10).joinToString(", ") { "${it.kind} `${it.name}` (L${it.line})" }}")
            }
            if (report.issues.isEmpty()) {
                appendLine("- Static health: Clean — no syntax, delimiter, or structural issues detected.")
            } else {
                appendLine("- Potential issues (${report.issues.size}):")
                report.issues.take(5).forEach { issue ->
                    appendLine("  * L${issue.line}: [${issue.severity.wire}] ${issue.message}")
                }
            }
        }.trim()
    }

    private fun recallFromMemory(query: String, priorMessages: List<Pair<String, String>>): String? {
        val userTurns = priorMessages.filter { it.first == "user" }
        if (userTurns.isEmpty()) return null
        val digestMsg = priorMessages.firstOrNull { it.second.startsWith("[EARLIER CONVERSATION MEMORY") }?.second
        val tokens = query.lowercase().split(Regex("\\W+")).filter { it.length >= 3 && it !in setOf("what", "did", "say", "earlier", "before", "was", "the", "about") }
        val matchedTurn = priorMessages.asReversed().firstOrNull { (_, text) ->
            !text.startsWith("[EARLIER CONVERSATION MEMORY") && tokens.any { t -> text.contains(t, ignoreCase = true) }
        }
        return buildString {
            if (matchedTurn != null) {
                append("From our earlier conversation, I remember this: \"${matchedTurn.second.take(260)}\"")
            } else if (digestMsg != null) {
                append("Here's what I recall from our earlier session:\n${digestMsg.lines().take(6).joinToString("\n")}")
            } else {
                val last = userTurns.last().second
                append("Earlier you mentioned: \"${last.take(220)}\".")
            }
        }
    }

    private fun buildTechnicalContextAnswer(rawInput: String, systemPrompt: String): String? {
        val codeSection = extractAfterMarker(systemPrompt, "Code Content:")
        val diagSummary = extractField(systemPrompt, "- SelfDiag:")
        val isoSummary = extractField(systemPrompt, "- ProblemIsolation:")
        val termLine = extractField(systemPrompt, "Dev Terminal:")
        val staticLine = extractField(systemPrompt, "Static Code Analysis:")

        if (codeSection.isBlank() && diagSummary == null && termLine == null) {
            return null
        }
        return buildString {
            appendLine("Looking at your live workspace environment:")
            if (staticLine != null) appendLine("- Code analysis: $staticLine")
            if (diagSummary != null) appendLine("- Self-diagnostic: $diagSummary")
            if (isoSummary != null) appendLine("- Fault isolation: $isoSummary")
            if (termLine != null) appendLine("- Terminal state: $termLine")
            if (codeSection.isNotBlank()) {
                val analysis = runCatching {
                    com.example.domain.CodeIntelligenceEngine.analyzeFile("workspace_code", codeSection)
                }.getOrNull()
                if (analysis != null && analysis.issues.isNotEmpty()) {
                    appendLine("\nI spotted ${analysis.issues.size} specific issue(s) to check:")
                    analysis.issues.take(4).forEach { issue ->
                        appendLine("• Line ${issue.line}: ${issue.message} (${issue.rule})")
                    }
                } else {
                    appendLine("\nFor \"${rawInput.take(100)}\", the active code's structure looks syntactically intact (${codeSection.lines().size} lines). If runtime input or JSON parsing is failing, check field names, null/empty defaults, and exception boundaries.")
                }
            }
        }.trim()
    }

    private fun buildBrainstormReply(rawInput: String): String {
        val topic = rawInput.replace(Regex("""^(?:can we\s+|please\s+)?(?:brainstorm|suggest|give me)\s*""", RegexOption.IGNORE_CASE), "").trim()
        return """
            Here are some focused directions for ${topic.ifBlank { "your idea" }}:
            1. **Minimal & Sharp**: Keep the core concept focused on one memorable hook and clean contrast.
            2. **Atmospheric / Futuristic**: Pair kinetic motion or luminous cyan-violet depth with tactile detail.
            3. **Modular & Evolving**: Structure it so components can be remixed across Docs, Code, and Media effortlessly.
            Tell me which angle resonates and I'll expand or generate assets for it right away.
        """.trimIndent()
    }

    private fun buildCreativeNarrative(rawInput: String): String {
        val theme = rawInput.replace(Regex("""^(?:please\s+)?(?:tell me|write)\s+(?:a\s+)?""", RegexOption.IGNORE_CASE), "").trim()
        return """
            Above the quiet horizon where cold starlight meets deep indigo atmosphere, a single drifting beacon began pulsing in rhythm with distant constellations. Every pulse traced a new constellation across the glass expanse—turning ${theme.ifBlank { "the night sky" }} into a living map of calm horizons, silent orbits, and quiet wonder until dawn arrived softly over the ridge.
        """.trimIndent()
    }

    private fun deriveDirectInsight(rawInput: String, systemPrompt: String): String {
        val filesLine = extractField(systemPrompt, "Workspace Files:")
        return when {
            rawInput.endsWith("?") -> "Let's break this down directly from first principles and your current workspace state${if (!filesLine.isNullOrBlank()) " (${filesLine.take(90)})" else ""}."
            else -> "I've captured that context cleanly. Whenever you're ready to turn it into code, a document, diagnostics, or artwork, just tell me what to execute."
        }
    }

    private fun synthesizeCodeSnippet(goal: String, ext: String): String = when (ext) {
        "py" -> "# Synthesized by Luna Core\n# Goal: $goal\n\ndef run_task():\n    print(\"Luna Core task ready: $goal\")\n\nif __name__ == \"__main__\":\n    run_task()\n"
        "kt" -> "// Synthesized by Luna Core\n// Goal: $goal\n\nfun main() {\n    println(\"Luna Core task ready\")\n}\n"
        "js" -> "// Synthesized by Luna Core\n// Goal: $goal\n\nfunction runTask() {\n  console.log(\"Luna Core task ready\");\n}\nrunTask();\n"
        "css" -> "/* Synthesized by Luna Core */\n:root { --luna-cyan: #22d3ee; --luna-bg: #070b18; }\nbody { background: var(--luna-bg); color: #f8fafc; font-family: sans-serif; }\n"
        else -> "<!doctype html>\n<html>\n<head><meta charset=\"utf-8\"><title>Luna Core</title></head>\n<body>\n  <h1>Luna Core Output</h1>\n  <p>$goal</p>\n</body>\n</html>\n"
    }

    /**
     * Parses direct, unambiguous phone hardware & installed app launch intents
     * (web browser, URL, web search, phone dialer, SMS, camera, maps, settings, or any app)
     * into an immediate `device.open` operation.
     */
    fun tryPlanDirectDeviceCommand(userCommand: String): AiAgentPlan? {
        val raw = userCommand.trim()
        if (raw.isEmpty()) return null
        val q = raw.lowercase()

        // Explicit in-app browser plugin / scraper / fetcher / GitHub / terminal intents
        val urlMatch = Regex("""https?://[^\s"']+""", RegexOption.IGNORE_CASE).find(raw)?.value
        if (q.containsAny("in-app browser", "built-in browser", "browser plugin", "lumen browser")) {
            val args = buildMap<String, Any?> {
                put("action", "open")
                if (urlMatch != null) put("url", urlMatch)
            }
            return AiAgentPlan(
                reply = if (urlMatch != null) "Opening $urlMatch in the in-app web browser." else "Opening the in-app web browser.",
                operations = listOf(AiScreenOperation.CapabilityCall("browser.control", args)),
                summary = "Open in-app browser"
            )
        }
        if (urlMatch != null && (q.startsWith("scrape") || q.contains("scrape "))) {
            return AiAgentPlan(
                reply = "Scraping $urlMatch via the headless Jsoup scraper.",
                operations = listOf(AiScreenOperation.CapabilityCall("web.scrape", mapOf("url" to urlMatch))),
                summary = "Scrape $urlMatch"
            )
        }
        if (urlMatch != null && (q.startsWith("fetch") || q.contains("fetch "))) {
            return AiAgentPlan(
                reply = "Fetching $urlMatch.",
                operations = listOf(AiScreenOperation.CapabilityCall("web.fetch", mapOf("url" to urlMatch))),
                summary = "Fetch $urlMatch"
            )
        }
        val ghCloneMatch = Regex("""^(?:please\s+)?(?:clone|github\s+clone)\s+(?:https?://github\.com/)?([A-Za-z0-9._-]+/[A-Za-z0-9._-]+)(?:\.git)?$""", RegexOption.IGNORE_CASE).find(raw)
        if (ghCloneMatch != null) {
            val repo = ghCloneMatch.groupValues[1].trim()
            return AiAgentPlan(
                reply = "Cloning $repo from GitHub into your workspace.",
                operations = listOf(AiScreenOperation.CapabilityCall("github.clone", mapOf("repo" to repo))),
                summary = "Clone $repo"
            )
        }
        val termMatch = Regex("""^(?:please\s+)?(?:run\s+terminal|terminal\s+run|exec\s+shell)\s+(.+)$""", RegexOption.IGNORE_CASE).find(raw)
        if (termMatch != null) {
            val cmd = termMatch.groupValues[1].trim()
            if (cmd.isNotEmpty()) {
                return AiAgentPlan(
                    reply = "Running `$cmd` in the workspace terminal.",
                    operations = listOf(AiScreenOperation.CapabilityCall("terminal.exec", mapOf("command" to cmd))),
                    summary = "Run terminal: $cmd"
                )
            }
        }

        // Guard against workspace-internal navigation or file commands
        if (q.containsAny("tab", "workspace", "plugin", "remote takeover", "remote access", "checklist", "slide", "spreadsheet", "cell ")) {
            return null
        }

        if (urlMatch != null && (q.startsWith("open") || q.startsWith("go") || q.startsWith("visit") || q.startsWith("browse") || q.startsWith("launch") || q == urlMatch.lowercase())) {
            return AiAgentPlan(
                reply = "Opening $urlMatch in your phone's web browser.",
                operations = listOf(
                    AiScreenOperation.CapabilityCall(
                        "device.open",
                        mapOf("target" to "url", "value" to urlMatch, "title" to "Open Link")
                    )
                ),
                summary = "Open $urlMatch"
            )
        }

        // Domain open e.g. "open wikipedia.org" or "go to github.com"
        val domainMatch = Regex("""^(?:please\s+)?(?:open|go\s+to|visit|browse|launch)\s+([A-Za-z0-9-]+(?:\.[A-Za-z0-9-]+)+\S*)$""", RegexOption.IGNORE_CASE).find(raw)
        if (domainMatch != null) {
            val domain = domainMatch.groupValues[1].trim()
            if (!domain.endsWith(".png", true) && !domain.endsWith(".jpg", true) && !domain.endsWith(".mp4", true) &&
                !domain.endsWith(".kt", true) && !domain.endsWith(".py", true) && !domain.endsWith(".md", true) &&
                !domain.endsWith(".txt", true) && !domain.endsWith(".json", true) && !domain.endsWith(".html", true)
            ) {
                return AiAgentPlan(
                    reply = "Opening $domain in your web browser.",
                    operations = listOf(
                        AiScreenOperation.CapabilityCall(
                            "device.open",
                            mapOf("target" to "url", "value" to domain, "title" to domain)
                        )
                    ),
                    summary = "Open $domain"
                )
            }
        }

        // Explicit web search e.g. "search google for ...", "search web for ...", "google ..."
        val webSearchMatch = Regex("""^(?:please\s+)?(?:search\s+(?:google|the\s+web|web|internet)\s+(?:for\s+)?|google\s+)(.+)$""", RegexOption.IGNORE_CASE).find(raw)
        if (webSearchMatch != null) {
            val query = webSearchMatch.groupValues[1].trim()
            if (query.isNotEmpty()) {
                return AiAgentPlan(
                    reply = "Searching Google for \"$query\" in your web browser.",
                    operations = listOf(
                        AiScreenOperation.CapabilityCall(
                            "device.open",
                            mapOf("target" to "search", "value" to query, "title" to "Web Search")
                        )
                    ),
                    summary = "Search web: $query"
                )
            }
        }

        // Web browser launch
        if (Regex("""^(?:please\s+)?(?:open|launch|start|show)(?:\s+the|\s+my|\s+phone(?:'s)?)?\s+(?:web\s+browser|browser|internet\s+browser)$""", RegexOption.IGNORE_CASE).matches(raw)) {
            return AiAgentPlan(
                reply = "Opening your phone's web browser.",
                operations = listOf(
                    AiScreenOperation.CapabilityCall(
                        "device.open",
                        mapOf("target" to "browser", "value" to "", "title" to "Web Browser")
                    )
                ),
                summary = "Open phone web browser"
            )
        }

        // Phone dialer / call number
        val dialNumberMatch = Regex("""^(?:please\s+)?(?:call|dial|ring|phone)\s+(\+?[0-9*#][0-9\s\-().*#]{2,})$""", RegexOption.IGNORE_CASE).find(raw)
        if (dialNumberMatch != null) {
            val num = dialNumberMatch.groupValues[1].trim()
            return AiAgentPlan(
                reply = "Opening the phone dialer for $num.",
                operations = listOf(
                    AiScreenOperation.CapabilityCall(
                        "device.open",
                        mapOf("target" to "dial", "value" to num, "title" to "Phone Dialer")
                    )
                ),
                summary = "Dial $num"
            )
        }
        if (Regex("""^(?:please\s+)?(?:open|launch|start|show)(?:\s+the|\s+my|\s+phone(?:'s)?)?\s+(?:phone\s+dialer|dialer|phone\s+app|phone\s+keypad|phone)$""", RegexOption.IGNORE_CASE).matches(raw)) {
            return AiAgentPlan(
                reply = "Opening the phone dialer.",
                operations = listOf(
                    AiScreenOperation.CapabilityCall(
                        "device.open",
                        mapOf("target" to "dial", "value" to "", "title" to "Phone Dialer")
                    )
                ),
                summary = "Open phone dialer"
            )
        }

        // SMS / Text messages
        val smsNumberMatch = Regex("""^(?:please\s+)?(?:sms|text\s+message|open\s+messages\s+for)\s+(\+?[0-9][0-9\s\-().]{2,})$""", RegexOption.IGNORE_CASE).find(raw)
        if (smsNumberMatch != null) {
            val num = smsNumberMatch.groupValues[1].trim()
            return AiAgentPlan(
                reply = "Opening Messages for $num.",
                operations = listOf(
                    AiScreenOperation.CapabilityCall(
                        "device.open",
                        mapOf("target" to "sms", "value" to num, "title" to "Messages")
                    )
                ),
                summary = "Open Messages ($num)"
            )
        }

        // Settings panels
        if (Regex("""^(?:please\s+)?(?:open|show|go\s+to)(?:\s+the|\s+my|\s+phone(?:'s)?)?\s+(?:[a-z-\s]*settings?)$""", RegexOption.IGNORE_CASE).matches(raw)) {
            val panel = when {
                q.contains("wifi") || q.contains("wi-fi") -> "wifi"
                q.contains("bluetooth") -> "bluetooth"
                q.contains("sound") || q.contains("audio") || q.contains("volume") -> "sound"
                q.contains("display") || q.contains("screen") || q.contains("brightness") -> "display"
                q.contains("battery") || q.contains("power") -> "battery"
                q.contains("location") || q.contains("gps") -> "location"
                q.contains("security") -> "security"
                q.contains("privacy") -> "privacy"
                q.contains("app") -> "apps"
                q.contains("storage") -> "storage"
                q.contains("notification") -> "notifications"
                q.contains("date") || q.contains("time") -> "date"
                q.contains("network") || q.contains("mobile") -> "network"
                else -> "general"
            }
            return AiAgentPlan(
                reply = "Opening Android ${if (panel == "general") "" else "$panel "}Settings.",
                operations = listOf(
                    AiScreenOperation.CapabilityCall(
                        "device.open",
                        mapOf("target" to "settings", "value" to panel, "title" to "Phone Settings")
                    )
                ),
                summary = "Open Settings ($panel)"
            )
        }

        // Named built-in phone targets & arbitrary installed apps: "open <Target>" / "launch <Target>"
        val openAppMatch = Regex("""^(?:please\s+)?(?:open|launch|start)(?:\s+the|\s+my)?\s+(.+)$""", RegexOption.IGNORE_CASE).find(raw)
        if (openAppMatch != null) {
            val subject = openAppMatch.groupValues[1].trim().trimEnd('.', '!', '?')
            val sl = subject.lowercase()
            val excludedWorkspaceWords = setOf(
                "home", "luna", "docs", "doc", "document", "sheets", "sheet", "spreadsheet",
                "slides", "slide", "deck", "media", "mail", "code", "files", "activity",
                "tasks", "processes", "terminal", "inspector", "palette", "settings", "tools"
            )
            if (sl.isEmpty() || sl in excludedWorkspaceWords || sl.startsWith("file ") || sl.startsWith("a new ")) {
                return null
            }
            val mapped: Pair<String, String> = when {
                sl in setOf("camera", "camera app") -> "camera" to ""
                sl in setOf("calculator", "calc") -> "calculator" to ""
                sl in setOf("calendar", "calendar app") -> "calendar" to ""
                sl in setOf("contacts", "contacts app", "address book") -> "contacts" to ""
                sl in setOf("gallery", "photos", "photo gallery") -> "gallery" to ""
                sl in setOf("music", "music player", "audio player") -> "music" to ""
                sl in setOf("maps", "navigation", "google maps") -> "maps" to ""
                sl.startsWith("maps to ") || sl.startsWith("directions to ") ->
                    "maps" to subject.substringAfter(" to ").trim()
                sl in setOf("clock", "alarm", "alarms", "timer") -> "clock" to ""
                sl in setOf("messages", "sms", "text messages", "messaging") -> "sms" to ""
                sl in setOf("email app", "mail app") -> "email_app" to ""
                sl in setOf("file manager", "files app", "phone files", "my files") -> "files" to ""
                else -> "app" to subject
            }
            return AiAgentPlan(
                reply = "Opening $subject on your phone.",
                operations = listOf(
                    AiScreenOperation.CapabilityCall(
                        "device.open",
                        mapOf("target" to mapped.first, "value" to mapped.second, "title" to subject)
                    )
                ),
                summary = "Open $subject"
            )
        }

        return null
    }

    private fun String.containsAny(vararg needles: String): Boolean =
        needles.any { this.contains(it) }
}
