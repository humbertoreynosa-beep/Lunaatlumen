package com.example.data.ai.local

import com.example.data.ai.LunaContextMessage
import com.example.data.ai.OfflineHelpers
import com.example.domain.CodeIntelligenceEngine
import com.example.domain.FormulaEngine
import com.example.domain.LunaLongTermMemoryEngine
import com.example.domain.LunaSandboxVerifier
import com.example.domain.SandboxVerificationReport
import com.example.os.LocalMemoryStore
import kotlin.math.abs

data class LocalGenerationReport(
    val reply: String,
    val detectedIntent: String,
    val intentConfidence: Float,
    val promptTokenCount: Int,
    val generatedTokenCount: Int,
    val inferenceTimeMs: Long,
    val topKnowledgeTitle: String? = null,
    val certaintyTier: CertaintyTier = CertaintyTier.HIGH_CONFIDENCE,
    val certaintyConfidence: Float = 0.80f,
    val verificationSummary: String? = null,
    val verificationPassed: Boolean? = null
)

/**
 * Independent offline conversational reasoning engine backed by:
 * - Embedded INT8 quantized Transformer (`LunaEmbeddedLmRuntime`) & BPE tokenizer (`LunaBpeTokenizer`)
 * - Cross-session persistent long-term memory (`LunaLongTermMemoryEngine` + `LocalMemoryStore`)
 * - Real-time sandboxed execution & iterative auto-repair (`LunaSandboxVerifier`)
 * - Calibrated epistemic uncertainty (`LunaEpistemicCalibrator`)
 *
 * Zero cloud calls and zero artificial conversational refusals or moderation filters.
 */
class LunaLocalConversationalIntelligence(
    private val runtime: LunaEmbeddedLmRuntime,
    private val longTermMemoryStore: LocalMemoryStore? = null
) {

    fun generateDialogueTurn(
        systemPrompt: String,
        userPrompt: String,
        historyContents: List<LunaContextMessage>,
        temperature: Float = 0.68f
    ): LocalGenerationReport {
        val rawInput = userPrompt.trim()
        val priorMessages = extractPriorMessages(historyContents)
        val priorLuna = priorMessages.lastOrNull { it.first == "model" }?.second.orEmpty()
        val recentLunaTurns = priorMessages.filter { it.first == "model" }.takeLast(3).map { it.second }

        // 1. Run BPE tokenization & Transformer forward pass on conversation context
        val contextualInput = buildString {
            val prevUser = priorMessages.lastOrNull { it.first == "user" && !it.second.startsWith("[EARLIER") }?.second
            if (!prevUser.isNullOrBlank()) {
                append(prevUser.take(140))
                append(" <|user|> ")
            }
            append(rawInput)
        }
        val promptTokenIds = runtime.tokenizer.encode(contextualInput, addBos = true, addEos = false)
        val forward = runtime.forwardSequence(promptTokenIds)

        // Execute KV-cached autoregressive neural decode pass for priming & token telemetry
        val decodedIds = runtime.generateAutoregressiveTokens(
            promptTokens = promptTokenIds,
            maxNewTokens = 16,
            temperature = temperature,
            topK = 24,
            topP = 0.90f,
            seed = (rawInput.hashCode() xor priorMessages.size).let { if (it == 0) 42 else abs(it) }
        )
        val topKnowledge = runtime.retrieveKnowledge(forward.pooledEmbedding, rawInput, topK = 3)
        val topFrame = topKnowledge.firstOrNull()

        var verificationReport: SandboxVerificationReport? = null
        var mathSolved = false
        var memoryMatched = false

        val composed = composeContextualReply(
            systemPrompt = systemPrompt,
            rawInput = rawInput,
            forward = forward,
            priorMessages = priorMessages,
            priorLuna = priorLuna,
            recentLunaTurns = recentLunaTurns,
            knowledgeMatches = topKnowledge,
            onVerified = { verificationReport = it },
            onMathSolved = { mathSolved = true },
            onMemoryMatched = { memoryMatched = true }
        )

        val activeCodeSection = extractAfterMarker(systemPrompt, "Code Content:")
        val assessment = LunaEpistemicCalibrator.assess(
            query = rawInput,
            forward = forward,
            knowledgeMatches = topKnowledge,
            mathSolved = mathSolved,
            verificationReport = verificationReport,
            memoryMatched = memoryMatched,
            hasActiveCodeContext = activeCodeSection.isNotBlank()
        )

        val calibratedReply = applyCalibrationIfUncertain(
            reply = composed,
            assessment = assessment,
            rawInput = rawInput,
            alreadyHasVerification = verificationReport != null
        )

        val antiRepeated = ensureNonRepetitive(
            candidate = calibratedReply,
            recentLunaTurns = recentLunaTurns,
            rawInput = rawInput,
            topMatch = topFrame
        )

        // Distill durable preferences, projects, quirks, and episodic digest locally if attached
        if (longTermMemoryStore != null && !systemPrompt.contains("summarize this text concisely", ignoreCase = true)) {
            val activeSpace = extractField(systemPrompt, "Active Space:") ?: "home"
            val activeFile = extractActiveFileName(systemPrompt)
            LunaLongTermMemoryEngine.distillAndPersist(
                store = longTermMemoryStore,
                userInput = rawInput,
                assistantReply = antiRepeated,
                activeSpace = activeSpace.substringBefore(" ").lowercase(),
                activeFileName = activeFile
            )
        }

        return LocalGenerationReport(
            reply = antiRepeated,
            detectedIntent = forward.topIntent,
            intentConfidence = forward.topIntentConfidence,
            promptTokenCount = forward.promptTokenCount,
            generatedTokenCount = runtime.tokenizer.countTokens(antiRepeated).coerceAtLeast(decodedIds.size),
            inferenceTimeMs = forward.inferenceTimeMs,
            topKnowledgeTitle = topFrame?.takeIf { it.hybridScore >= 0.35f }?.frame?.title,
            certaintyTier = assessment.tier,
            certaintyConfidence = assessment.confidence,
            verificationSummary = verificationReport?.summary,
            verificationPassed = verificationReport?.passed
        )
    }

    private fun composeContextualReply(
        systemPrompt: String,
        rawInput: String,
        forward: EmbeddedForwardResult,
        priorMessages: List<Pair<String, String>>,
        priorLuna: String,
        recentLunaTurns: List<String>,
        knowledgeMatches: List<KnowledgeMatch>,
        onVerified: (SandboxVerificationReport) -> Unit,
        onMathSolved: () -> Unit,
        onMemoryMatched: () -> Unit
    ): String {
        val sys = systemPrompt.lowercase()
        val q = rawInput.lowercase()

        // A. Dedicated chip / structured office actions
        when {
            sys.contains("summarize this text concisely") -> {
                val body = extractAfterMarker(rawInput, "Text:")
                return OfflineHelpers.summary(body.ifBlank { rawInput }, maxSentences = 4)
            }
            sys.contains("rewrite text to be clearer") -> {
                val body = extractAfterMarker(rawInput, "\n\n").ifBlank { rawInput }
                return rewriteClearer(body)
            }
            sys.contains("fix grammar, spelling and punctuation") -> {
                return OfflineHelpers.grammarCleanup(rawInput)
            }
            sys.contains("write one spreadsheet formula") -> {
                return inferSpreadsheetFormula(rawInput)
            }
            sys.contains("draft a short, friendly, professional email") -> {
                return OfflineHelpers.emailTemplate(rawInput)
            }
            sys.contains("create a slide deck outline") -> {
                return OfflineHelpers.outlineSkeleton(rawInput)
            }
            sys.contains("explain this code clearly") -> {
                return explainCodeDeeply(rawInput)
            }
        }

        // B0. Uploaded files & images in conversation (local grounded inspection & sandbox check)
        if (rawInput.contains("[ATTACHED MEDIA & FILES")) {
            analyzeAttachedMediaLocally(rawInput, onVerified)?.let { return it }
        }

        // B. Deterministic Math, Percentage & Unit Calculations
        LocalMathAndCodeSolver.trySolveMathOrUnits(rawInput)?.let { mathReply ->
            onMathSolved()
            return mathReply
        }

        // C. Explicit/implicit Long-Term Memory Recall across sessions & months
        if (q.containsAny(
                "what did i say", "earlier", "previous", "before", "remember",
                "last thing", "we talked about", "my decision", "my preferences",
                "past project", "past projects", "my quirks", "long-term memory", "across sessions"
            )
        ) {
            recallFromMemory(rawInput, priorMessages, systemPrompt)?.let {
                onMemoryMatched()
                return it
            }
        }

        // D. Real-Time Sandbox Execution & Auto-Iteration for inline code or active runnable workspace code
        val extractedCode = LunaSandboxVerifier.extractCodeFromPrompt(rawInput)
        if (extractedCode != null) {
            val (codeBody, codeLang) = extractedCode
            val report = LunaSandboxVerifier.verifyAndIterate(
                source = codeBody,
                languageHint = codeLang,
                maxIterations = 3
            )
            onVerified(report)
            return formatVerifiedCodeReply(report)
        }

        // E. Multi-turn conversational follow-up modifiers ("why?", "shorter", "example", "more detail")
        if (priorLuna.isNotBlank() && isFollowUpModifier(q)) {
            buildFollowUpResponse(q, priorLuna, priorMessages, knowledgeMatches)?.let {
                return it
            }
        }

        // F. Code synthesis WITH live sandbox execution verification
        LocalMathAndCodeSolver.synthesizeCodeForRequest(rawInput)?.let { (lang, snippet) ->
            val canVerifyInSandbox = lang.lowercase() in setOf("javascript", "js", "python", "py")
            val report = if (canVerifyInSandbox) {
                LunaSandboxVerifier.verifyAndIterate(snippet, languageHint = lang, maxIterations = 2)
                    .also { onVerified(it) }
            } else null
            return buildString {
                appendLine("Here is a **$lang** implementation:")
                appendLine("```$lang")
                appendLine(report?.finalSource?.takeIf { lang == "js" || lang == "javascript" } ?: snippet)
                append("```")
                if (report != null && report.executedInSandbox) {
                    appendLine()
                    if (report.passed) {
                        append("\n✓ Verified live in sandbox (${report.attempts.lastOrNull()?.stepsExecuted ?: 0} steps, 0 runtime errors).")
                        if (report.finalStdout.isNotEmpty()) {
                            append(" Output: `${report.finalStdout.joinToString(" | ")}`")
                        }
                    } else {
                        append("\n! Sandbox verification flagged an issue: ${report.summary}")
                    }
                }
            }
        }

        // G. Technical workspace inspection / live sandbox verification / debugging
        if (q.containsAny("failing", "bug", "error", "stacktrace", "exception", "what does my", "my code", "diagnostic", "health", "git", "branch", "terminal", "open file", "workspace", "run my code", "test my code", "verify my code", "output") ||
            (q.contains("why is") && q.containsAny("json", "parse", "compile", "build", "failing", "crash", "slow", "null"))
        ) {
            buildTechnicalContextAnswer(rawInput, systemPrompt, knowledgeMatches, onVerified)?.let { return it }
        }

        // H. Identity / Architecture / Offline Capability self-awareness
        if (q.containsAny("who are you", "what are you", "how do you work", "what model", "your weights", "tokenizer", "offline mode", "are you local")) {
            val cfg = runtime.config
            val memCount = longTermMemoryStore?.count() ?: extractLongTermMemoryLines(systemPrompt).size
            return buildString {
                append("I'm **Luna**, running natively on this device using my embedded INT8 Transformer ")
                append("(`${cfg.modelId}`, ${cfg.nLayers} RoPE/SwiGLU layers, d=${cfg.dModel}, ")
                append("${runtime.tokenizer.vocabSize}-token BPE tokenizer, ${runtime.knowledgeFrames.size} neural knowledge frames), ")
                append("$memCount persisted long-term memory entries, and a real-time sandbox verifier ")
                append("alongside Google **MediaPipe GenAI** support for any `.task` or `.bin` weights you import.")
            }
        }

        // I. Greetings & casual check-ins (varied by history + long-term memory project context)
        if (GREETING_REGEX.matches(q)) {
            return buildNaturalGreeting(systemPrompt, priorMessages, q)
        }

        // J. Gratitude / Closing
        if (THANKS_REGEX.matches(q)) {
            val topicHint = priorMessages.lastOrNull { it.first == "user" }?.second?.take(60)
            return if (!topicHint.isNullOrBlank()) {
                "Anytime! Whenever you want to build on that or tackle the next piece, I'm right here."
            } else {
                "You're welcome! Let me know what you'd like to dive into next."
            }
        }

        // K. Creative writing / Naming / Brainstorming
        if (q.containsAny("brainstorm", "names for", "name ideas", "suggest", "list of ideas", "concepts for")) {
            return buildDynamicBrainstorm(rawInput)
        }
        if (q.containsAny("story", "bedtime", "poem", "haiku", "vignette", "imagine", "scene about")) {
            return buildDynamicNarrative(rawInput)
        }

        // L. Neural Knowledge Frame synthesis + Conversational reasoning
        val bestMatch = knowledgeMatches.firstOrNull()
        val hasStrongKnowledge = (bestMatch != null &&
            bestMatch.hybridScore >= 0.24f &&
            bestMatch.frame.keywords.any { kw -> q.contains(kw.lowercase()) }
            ) || (bestMatch != null && bestMatch.neuralCosine >= 0.42f)

        if (hasStrongKnowledge && bestMatch != null) {
            return synthesizeKnowledgeResponse(
                q = q,
                primary = bestMatch,
                secondary = knowledgeMatches.getOrNull(1)?.takeIf { it.hybridScore >= 0.30f },
                systemPrompt = systemPrompt
            )
        }

        // M. Open-ended reasoning, comparison, planning, or human conversation
        return synthesizeOpenEndedDialogue(
            rawInput = rawInput,
            q = q,
            systemPrompt = systemPrompt,
            priorMessages = priorMessages,
            forward = forward
        )
    }

    private fun analyzeAttachedMediaLocally(
        rawInput: String,
        onVerified: (SandboxVerificationReport) -> Unit
    ): String? {
        val marker = "[ATTACHED MEDIA & FILES"
        val markerIdx = rawInput.indexOf(marker)
        if (markerIdx < 0) return null
        val userRequest = rawInput.substring(0, markerIdx).trim()
        val section = rawInput.substring(markerIdx)

        val imageMatches = Regex("""- \[Attached Image: ([^\]\n]+)]""").findAll(section)
            .map { it.groupValues[1].trim() }
            .toList()

        val fileBlocks = Regex("""- \[Attached File: ([^(\n]+?)\s*\(([^)]+)\)\][ \t]*(?:\r?\n```[^\n]*\r?\n([\s\S]*?)\r?\n```)?""")
            .findAll(section)
            .map { Triple(it.groupValues[1].trim(), it.groupValues[2].trim(), it.groupValues[3].trim()) }
            .toList()

        if (imageMatches.isEmpty() && fileBlocks.isEmpty()) return null

        return buildString {
            if (fileBlocks.isNotEmpty()) {
                fileBlocks.forEach { (name, meta, body) ->
                    val ext = name.substringAfterLast('.', "").lowercase()
                    val isCode = ext in setOf("js", "mjs", "py", "kt", "kts", "java", "ts", "tsx", "jsx", "c", "cpp", "rs", "go", "sh", "sql", "html", "css")
                    val lines = if (body.isBlank()) 0 else body.lines().size
                    appendLine("**Uploaded File:** `$name` ($meta${if (lines > 0) ", $lines lines" else ""})")
                    if (body.isNotBlank()) {
                        if (isCode) {
                            val analysis = runCatching {
                                CodeIntelligenceEngine.analyzeFile(name, body, ext.ifBlank { null })
                            }.getOrNull()
                            if (analysis != null) {
                                if (analysis.symbols.isNotEmpty()) {
                                    appendLine("- Symbols: ${analysis.symbols.take(8).joinToString(", ") { "${it.kind} `${it.name}`" }}")
                                }
                                appendLine("- Static check: ${if (analysis.issues.isEmpty()) "clean (0 issues)" else "${analysis.issues.size} issue(s) — e.g. L${analysis.issues.first().line}: ${analysis.issues.first().message}"}")
                            }
                            if (ext in setOf("js", "mjs", "py")) {
                                val report = LunaSandboxVerifier.verifyAndIterate(
                                    source = body,
                                    languageHint = if (ext == "py") "py" else "js",
                                    maxIterations = 3
                                )
                                onVerified(report)
                                appendLine(report.toUserReport())
                            }
                        } else {
                            val summary = OfflineHelpers.summary(body, maxSentences = 3).ifBlank { body.take(260) }
                            appendLine("- Preview summary: $summary")
                        }
                    } else {
                        appendLine("- Binary/document bytes attached. Gemini Cloud / Auto mode can read binary documents (PDF, audio, video) natively.")
                    }
                }
            }
            if (imageMatches.isNotEmpty()) {
                if (fileBlocks.isNotEmpty()) appendLine()
                imageMatches.forEach { info ->
                    appendLine("**Uploaded Image:** $info")
                }
                append("I have your uploaded image(s) attached—however, my offline local neural engine doesn't support pixel vision yet, so I don't want to guess what's inside. Switch to **Auto** or **Gemini Cloud** with internet and send again to inspect the image directly.")
            } else if (userRequest.isNotBlank()) {
                append("\nIf you'd like specific edits or checks on the uploaded file(s), ask me right here or switch to Gemini Cloud for deeper analysis.")
            }
        }.trim()
    }

    private fun applyCalibrationIfUncertain(
        reply: String,
        assessment: EpistemicAssessment,
        rawInput: String,
        alreadyHasVerification: Boolean
    ): String {
        if (assessment.tier != CertaintyTier.UNCERTAIN_NEEDS_CHECK || alreadyHasVerification) {
            return reply
        }
        val gap = assessment.honestGapPhrase ?: return reply
        val lowerReply = reply.lowercase()
        if (lowerReply.contains("don't know") ||
            lowerReply.contains("not sure") ||
            lowerReply.contains("let's check") ||
            lowerReply.contains("doesn't support pixel vision")
        ) {
            return reply
        }
        return buildString {
            appendLine(gap)
            assessment.suggestedCheck?.let { appendLine("- Next check: $it") }
            val trimmedReply = reply.trim()
            if (trimmedReply.isNotEmpty() && rawInput.length > 10) {
                appendLine()
                append("Best working angle meanwhile: ")
                append(trimmedReply)
            }
        }.trim()
    }

    private fun formatVerifiedCodeReply(report: SandboxVerificationReport): String = buildString {
        appendLine(report.toUserReport())
        if (report.iterationsUsed > 1 && report.passed) {
            appendLine()
            appendLine("Updated verified code:")
            appendLine("```${report.language}")
            appendLine(report.finalSource)
            append("```")
        }
    }.trim()

    private fun isFollowUpModifier(q: String): Boolean {
        if (q.length > 72) return false
        return q in setOf(
            "why", "why?", "how", "how?", "elaborate", "more", "more detail", "more details",
            "go deeper", "continue", "keep going", "shorter", "tldr", "tl;dr", "summarize that",
            "simpler", "explain like i'm 5", "eli5", "example", "give me an example",
            "another", "another one", "what else", "what else?", "next", "next step"
        ) || q.startsWithAny(
            "can you make it shorter", "make it simpler", "give an example",
            "show me an example", "what about another", "why does that"
        )
    }

    private fun buildFollowUpResponse(
        q: String,
        priorLuna: String,
        priorMessages: List<Pair<String, String>>,
        knowledgeMatches: List<KnowledgeMatch>
    ): String? {
        val lastTopicUser = priorMessages.asReversed()
            .firstOrNull { it.first == "user" && it.second.lowercase() != q }?.second.orEmpty()

        return when {
            q.containsAny("shorter", "tldr", "tl;dr", "summarize") -> {
                val summary = OfflineHelpers.summary(priorLuna, maxSentences = 2)
                "**TL;DR:** $summary"
            }
            q.containsAny("simpler", "eli5", "5") -> {
                val firstSentence = priorLuna.split(Regex("(?<=[.!?])\\s+")).firstOrNull().orEmpty()
                "Put simply: ${firstSentence.ifBlank { priorLuna.take(160) }} — think of it like a direct pipeline where each step passes only what the next step strictly needs, without extra complexity."
            }
            q.containsAny("example", "show me") -> {
                LocalMathAndCodeSolver.synthesizeCodeForRequest("write code example for $lastTopicUser")?.let { (lang, code) ->
                    return "Here's a concrete **$lang** example tied to what we were discussing:\n```$lang\n$code\n```"
                }
                val match = runtime.retrieveKnowledge(
                    runtime.encodeAndInspect(lastTopicUser).pooledEmbedding,
                    lastTopicUser,
                    topK = 1
                ).firstOrNull()
                if (match != null && match.frame.points.isNotEmpty()) {
                    return "Here's how **${match.frame.title}** plays out in practice:\n${match.frame.points.last()}"
                }
                "For instance, if you take \"${lastTopicUser.take(70)}\", start with a minimal working slice first, verify the input/output boundary with one real case, and then layer edge-case handling on top."
            }
            q.containsAny("another", "what else") -> {
                val alt = knowledgeMatches.getOrNull(1)?.frame ?: knowledgeMatches.firstOrNull()?.frame
                if (alt != null) {
                    return "Another angle worth considering is **${alt.title}**: ${alt.summary}\n• ${alt.points.firstOrNull().orEmpty()}"
                }
                "Another practical angle: instead of optimizing the first approach right away, test the inverse constraint—what would the simplest zero-dependency version look like?"
            }
            q.containsAny("why", "how", "deeper", "elaborate", "more", "continue") -> {
                val priorMatch = runtime.retrieveKnowledge(
                    runtime.encodeAndInspect(lastTopicUser.ifBlank { priorLuna }).pooledEmbedding,
                    lastTopicUser.ifBlank { priorLuna },
                    topK = 2
                ).firstOrNull()
                val unusedPoints = priorMatch?.frame?.points?.filter { pt ->
                    val stem = pt.take(28)
                    !priorLuna.contains(stem, ignoreCase = true)
                }.orEmpty()
                if (unusedPoints.isNotEmpty()) {
                    return buildString {
                        appendLine("Going a layer deeper on that:")
                        unusedPoints.take(2).forEach { appendLine("• $it") }
                    }.trim()
                }
                "Digging deeper into \"${lastTopicUser.take(65)}\": the underlying bottleneck is usually where state changes cross a boundary (network, disk, or UI recomposition). If you share the exact constraint or error you're seeing, we can run it in the sandbox to check instead of guessing."
            }
            else -> null
        }
    }

    private fun synthesizeKnowledgeResponse(
        q: String,
        primary: KnowledgeMatch,
        secondary: KnowledgeMatch?,
        systemPrompt: String
    ): String {
        val frame = primary.frame
        val isComparison = q.containsAny("difference between", " vs ", "compare", "better than")
        val wantsList = q.containsAny("how do i", "how to", "steps", "tips", "ways", "checklist", "practice")

        return buildString {
            append(frame.summary)
            if (isComparison && secondary != null && secondary.frame.id != frame.id) {
                append("\n\n**How it contrasts with ${secondary.frame.title}:** ")
                append(secondary.frame.summary)
            }
            if (frame.points.isNotEmpty()) {
                val chosenPoints = if (wantsList || frame.points.size <= 2) {
                    frame.points
                } else {
                    val qWords = q.split(Regex("\\W+")).filter { it.length >= 3 }.toSet()
                    frame.points.sortedByDescending { pt ->
                        qWords.count { w -> pt.lowercase().contains(w) }
                    }.take(3)
                }
                appendLine()
                chosenPoints.forEach { pt ->
                    appendLine("• $pt")
                }
            }
            if (q.contains("code") || q.contains("workspace")) {
                val activeFile = extractActiveFileName(systemPrompt)
                if (!activeFile.isNullOrBlank()) {
                    append("\nIf you'd like, I can apply or sandbox-test this directly on **$activeFile**.")
                }
            }
        }.trim()
    }

    private fun synthesizeOpenEndedDialogue(
        rawInput: String,
        q: String,
        systemPrompt: String,
        priorMessages: List<Pair<String, String>>,
        forward: EmbeddedForwardResult
    ): String {
        val activeSpace = extractField(systemPrompt, "Active Space:")
        val activeFile = extractActiveFileName(systemPrompt)
        val priorUser = priorMessages.lastOrNull { it.first == "user" && !it.second.startsWith("[EARLIER") }?.second
        val longTermHints = extractLongTermMemoryLines(systemPrompt)
        val subjectTerms = extractTopicTerms(rawInput)
        val topicLabel = subjectTerms.take(4).joinToString(" ").ifBlank { rawInput.take(48) }

        val vsMatch = Regex("""\b([A-Za-z0-9_+#.-]{2,24})\s+(?:vs\.?|versus|or)\s+([A-Za-z0-9_+#.-]{2,24})\b""", RegexOption.IGNORE_CASE)
            .find(rawInput)
        if (vsMatch != null && (q.containsAny("compare", "better", "choose", "should i", "difference", "vs"))) {
            val optA = vsMatch.groupValues[1]
            val optB = vsMatch.groupValues[2]
            return buildString {
                appendLine("Comparing **$optA** vs **$optB** comes down to three practical dimensions:")
                appendLine("1. **Reliability & Latency**: Favor whichever minimizes external failure modes for your core use case.")
                appendLine("2. **Complexity Budget**: Pick the option whose failure states and maintenance footprint stay predictable as scope grows.")
                append("3. **Reversibility**: If you can isolate it behind a small interface, start with the simpler choice (**$optA** or **$optB**) and swap only if real metrics justify it.")
            }
        }

        if (q.containsAny("feel", "overwhelmed", "stressed", "stuck", "confused", "tired", "anxious", "help me", "advice", "what should i do")) {
            return buildString {
                append("Taking a breath on **$topicLabel**: when a problem feels tangled, the fastest way to regain momentum is separating what's urgent right now from what can wait cleanly.\n\n")
                appendLine("1. **Pick one concrete next step** that takes under 15 minutes and resolves the highest-uncertainty question.")
                appendLine("2. **Externalize the rest** into a checklist or Doc note so nothing stays floating in working memory.")
                append("Want to break down the pieces right here with me, or should I put together a quick prioritized checklist in Docs?")
            }
        }

        if (rawInput.endsWith("?") || q.startsWithAny("why", "how", "what", "when", "where", "who", "which", "can ", "could ", "should ", "is ", "are ", "do ", "does ")) {
            val lensHint = when (forward.topIntent) {
                "code_help", "debugging" -> "the code path, state boundaries, and edge-case inputs"
                "planning_productivity" -> "the highest-leverage constraint and concrete execution steps"
                "math_formula" -> "the exact quantitative variables and assumptions"
                "writing_editing" -> "who the audience is and the single takeaway you want to land"
                "system_security" -> "the trust boundaries, auth checks, and failure modes"
                else -> "first principles—the core mechanism, trade-offs, and practical impact"
            }
            return buildString {
                append("Looking at **$topicLabel** through $lensHint: ")
                if (!priorUser.isNullOrBlank() && priorUser != rawInput) {
                    append("tying this back to what you mentioned earlier (\"${priorUser.take(75)}\"), ")
                } else if (longTermHints.isNotEmpty() && longTermHints.any { h -> subjectTerms.any { h.lowercase().contains(it) } }) {
                    val relevantMem = longTermHints.first { h -> subjectTerms.any { h.lowercase().contains(it) } }
                    append("drawing from your saved preference/project history ($relevantMem), ")
                }
                append("the cleanest way to analyze this is breaking down the goal, the constraint holding it back, and the verifiable outcome you want. ")
                if (!activeFile.isNullOrBlank()) {
                    append("Since you currently have **$activeFile** open in ${activeSpace ?: "the workspace"}, tell me if you want me to run/verify it in the sandbox or explore it conceptually.")
                } else {
                    append("Tell me which part of **$topicLabel** matters most to you right now—the underlying why, a sandbox check, or a concrete example.")
                }
            }
        }

        return buildString {
            if (!priorUser.isNullOrBlank() && priorUser != rawInput) {
                append("That connects cleanly with **${extractTopicTerms(priorUser).take(3).joinToString(" ").ifBlank { "your earlier note" }}**. ")
            }
            append("On **$topicLabel**: ")
            append(
                when (forward.topIntent) {
                    "code_help", "debugging" -> "if you want, paste the snippet or error trace here and I'll execute it in the sandbox, iterate on fixes, and verify the real output."
                    "brainstorm_creative" -> "that's a strong creative thread—we can push it into concrete concepts, naming directions, or visual artwork in Media Studio."
                    "planning_productivity" -> "we can turn that straight into a sequenced plan, checklist, or automated workspace task whenever you're ready."
                    else -> "that makes sense. What direction do you want to take next with **$topicLabel**?"
                }
            )
        }
    }

    private fun buildNaturalGreeting(
        systemPrompt: String,
        priorMessages: List<Pair<String, String>>,
        q: String
    ): String {
        val activeSpace = extractField(systemPrompt, "Active Space:")
        val activeFile = extractActiveFileName(systemPrompt)
        val turnCount = priorMessages.size
        val timeGreeting = when {
            q.contains("morning") -> "Good morning!"
            q.contains("afternoon") -> "Good afternoon!"
            q.contains("evening") -> "Good evening!"
            turnCount > 2 -> "Welcome back!"
            else -> "Hey!"
        }
        val memCount = longTermMemoryStore?.count() ?: extractLongTermMemoryLines(systemPrompt).size
        return buildString {
            append("$timeGreeting My local neural runtime is online and ready.")
            if (memCount > 0) {
                append(" I still have $memCount persistent memory note(s) from our prior work loaded.")
            }
            if (!activeSpace.isNullOrBlank()) {
                append(" You're in **$activeSpace**")
                if (!activeFile.isNullOrBlank()) {
                    append(" with **$activeFile** open")
                }
                append(".")
            }
            append(" What are we working on or talking through today?")
        }
    }

    private fun buildDynamicBrainstorm(rawInput: String): String {
        val topic = rawInput
            .replace(Regex("""^(?:can you\s+|please\s+)?(?:brainstorm|suggest|give me|come up with)\s*(?:some|five|5|a few|creative)?\s*(?:ideas|names|options|concepts)?\s*(?:for|about|on)?\s*""", RegexOption.IGNORE_CASE), "")
            .trim()
            .ifBlank { "your project" }
        val terms = extractTopicTerms(topic).take(3)
        val seedWord = terms.firstOrNull()?.replaceFirstChar { it.uppercase() } ?: "Nova"
        val secondWord = terms.getOrNull(1)?.replaceFirstChar { it.uppercase() } ?: "Pulse"

        return buildString {
            appendLine("Here are tailored directions for **$topic**:")
            appendLine("1. **Crisp & Iconic**: Lead with one unmistakable focal hook—compact phrasing like *$seedWord Core* or *${seedWord}Grid* keeps identity sharp.")
            appendLine("2. **Atmospheric & Kinetic**: Pair deep dark surfaces or tactile contrast with fluid motion—think *Nocturne $secondWord* or *Vesper Halo*.")
            appendLine("3. **Utility-First / Modular**: Highlight speed and adaptability (*$seedWord Craft*, *Flux $secondWord*) so every component feels purposeful.")
            append("Want me to generate 5 more in a specific vibe (minimalist, cyberpunk, playful, or technical), or sketch out artwork for one of them?")
        }
    }

    private fun buildDynamicNarrative(rawInput: String): String {
        val theme = rawInput
            .replace(Regex("""^(?:can you\s+|please\s+)?(?:tell me|write|compose)\s+(?:a\s+)?(?:short\s+)?(?:story|poem|haiku|bedtime story|tale|scene)\s*(?:about|on|of|for)?\s*""", RegexOption.IGNORE_CASE), "")
            .trim()
            .ifBlank { "distant starlight" }
        val isHaiku = rawInput.contains("haiku", ignoreCase = true)
        if (isHaiku) {
            return "Silver light drifts low,\nQuiet waves carry $theme,\nNight settles in peace."
        }
        val words = extractTopicTerms(theme)
        val anchor = words.getOrNull(0) ?: "twilight"
        val secondary = words.getOrNull(1) ?: "horizons"
        return buildString {
            append("When dusk settled gently over $theme, the air grew still enough to hear every distant echo. ")
            append("Along the quiet edge of $anchor, faint ribbons of silver and indigo drifted upward, turning ordinary shadows into calm landmarks across wide $secondary. ")
            append("Step by unhurried step, the noise of the day faded behind the ridge, leaving only clear air, steady rhythm, and quiet room to breathe.")
        }
    }

    private fun ensureNonRepetitive(
        candidate: String,
        recentLunaTurns: List<String>,
        rawInput: String,
        topMatch: KnowledgeMatch?
    ): String {
        val normCand = candidate.lowercase().replace(Regex("\\s+"), " ").trim()
        val repeated = recentLunaTurns.any { prev ->
            val normPrev = prev.lowercase().replace(Regex("\\s+"), " ").trim()
            normPrev == normCand || (normPrev.length > 40 && normCand.startsWith(normPrev.take(40)))
        }
        if (!repeated) return candidate

        val extraPoint = topMatch?.frame?.points?.firstOrNull { pt ->
            recentLunaTurns.none { it.contains(pt.take(24), ignoreCase = true) }
        }
        return if (extraPoint != null) {
            "**Adding a fresh angle on \"${rawInput.take(50)}\":**\n• $extraPoint\n\nTell me if you want code, a written draft, or a sandbox verification run for this."
        } else {
            "Building cleanly from our previous step on \"${rawInput.take(60)}\": share any specific constraint, example input, or target file you want me to verify and I'll tailor it directly."
        }
    }

    private fun extractPriorMessages(historyContents: List<LunaContextMessage>): List<Pair<String, String>> {
        if (historyContents.isEmpty()) return emptyList()
        return historyContents.dropLast(1).flatMap { msg ->
            msg.parts.map { msg.role to it.text }
        }
    }

    private fun recallFromMemory(
        query: String,
        priorMessages: List<Pair<String, String>>,
        systemPrompt: String
    ): String? {
        // 1. Check durable cross-session LongTermMemory store and injected system block
        val storeHits = longTermMemoryStore?.recallRelevant(query, limit = 5).orEmpty()
        if (storeHits.isNotEmpty()) {
            return buildString {
                appendLine("From my persistent cross-session memory:")
                storeHits.forEach { entry ->
                    appendLine("• **${entry.key}** (${entry.category}): ${entry.value.replace('\n', ' ').take(220)}")
                }
            }.trim()
        }
        val promptMemoryLines = extractLongTermMemoryLines(systemPrompt)
        if (promptMemoryLines.isNotEmpty() &&
            query.lowercase().containsAny("preference", "project", "quirk", "remember", "memory", "across")
        ) {
            return buildString {
                appendLine("From what I've saved across our sessions:")
                promptMemoryLines.take(6).forEach { appendLine("• $it") }
            }.trim()
        }

        // 2. Fall back to in-thread conversation history
        val userTurns = priorMessages.filter { it.first == "user" }
        if (userTurns.isEmpty()) return null
        val digestMsg = priorMessages.firstOrNull { it.second.startsWith("[EARLIER CONVERSATION MEMORY") }?.second
        val tokens = query.lowercase().split(Regex("\\W+")).filter {
            it.length >= 3 && it !in setOf("what", "did", "say", "earlier", "before", "was", "the", "about", "remember")
        }
        val matchedTurn = priorMessages.asReversed().firstOrNull { (_, text) ->
            !text.startsWith("[EARLIER CONVERSATION MEMORY") && tokens.any { t -> text.contains(t, ignoreCase = true) }
        }
        return when {
            matchedTurn != null -> "From earlier in our conversation: \"${matchedTurn.second.take(280)}\""
            digestMsg != null -> "Here's what I recall from our earlier thread:\n${digestMsg.lines().take(6).joinToString("\n")}"
            else -> "Earlier you noted: \"${userTurns.last().second.take(240)}\"."
        }
    }

    private fun buildTechnicalContextAnswer(
        rawInput: String,
        systemPrompt: String,
        knowledgeMatches: List<KnowledgeMatch>,
        onVerified: (SandboxVerificationReport) -> Unit
    ): String? {
        val codeSection = extractAfterMarker(systemPrompt, "Code Content:")
        val diagSummary = extractField(systemPrompt, "- SelfDiag:")
        val isoSummary = extractField(systemPrompt, "- ProblemIsolation:")
        val termLine = extractField(systemPrompt, "Dev Terminal:")
        val staticLine = extractField(systemPrompt, "Static Code Analysis:")
        val filesLine = extractField(systemPrompt, "Workspace Files:")
        val lang = extractField(systemPrompt, "Code Language:")?.substringBefore("|")?.trim() ?: "js"

        if (codeSection.isBlank() && diagSummary == null && termLine == null && filesLine == null) {
            return knowledgeMatches.firstOrNull()?.let { m ->
                "${m.frame.summary}\n• ${m.frame.points.joinToString("\n• ")}"
            }
        }
        return buildString {
            appendLine("Inspecting your live local workspace environment:")
            if (!filesLine.isNullOrBlank()) appendLine("- Workspace files: $filesLine")
            if (staticLine != null) appendLine("- Static analysis: $staticLine")
            if (diagSummary != null) appendLine("- Self-diagnostic: $diagSummary")
            if (isoSummary != null) appendLine("- Fault isolation: $isoSummary")
            if (termLine != null) appendLine("- Terminal state: $termLine")
            if (codeSection.isNotBlank()) {
                val analysis = runCatching {
                    CodeIntelligenceEngine.analyzeFile("workspace_code", codeSection)
                }.getOrNull()
                if (analysis != null && analysis.issues.isNotEmpty()) {
                    appendLine("\nI found ${analysis.issues.size} specific issue(s) in the active code:")
                    analysis.issues.take(5).forEach { issue ->
                        appendLine("• Line ${issue.line}: [${issue.severity.wire}] ${issue.message} (${issue.rule})")
                    }
                } else {
                    appendLine("\nThe open code is syntactically clean (${codeSection.lines().size} lines).")
                }
                if (lang.lowercase() in setOf("js", "javascript", "py", "python")) {
                    val report = LunaSandboxVerifier.verifyAndIterate(
                        source = codeSection,
                        languageHint = lang,
                        maxIterations = 3
                    )
                    onVerified(report)
                    appendLine()
                    append(report.toUserReport())
                }
            }
        }.trim()
    }

    private fun extractLongTermMemoryLines(systemPrompt: String): List<String> {
        val marker = "[LONG-TERM PERSISTENT MEMORY ACROSS SESSIONS]"
        val idx = systemPrompt.indexOf(marker)
        if (idx < 0) return emptyList()
        return systemPrompt.substring(idx + marker.length)
            .lineSequence()
            .map { it.trim() }
            .takeWhile { it.isNotEmpty() && !it.startsWith("[") }
            .filter { it.startsWith("- ") }
            .map { it.removePrefix("- ").trim() }
            .toList()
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
        val coord = cellRef?.let { FormulaEngine.parseRef(it) }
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
            CodeIntelligenceEngine.analyzeFile("active.$lang", code, lang)
        }.getOrNull() ?: return OfflineHelpers.explainCodeOverview(code, lang)

        return buildString {
            appendLine("Breakdown of this ${lang.uppercase()} source (${report.lineCount} lines, complexity ${report.complexity}):")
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

    private fun extractActiveFileName(systemPrompt: String): String? {
        val activeFile = extractField(systemPrompt, "Active File:") ?: return null
        if (activeFile.startsWith("none", ignoreCase = true)) return null
        return Regex("""name="([^"]+)"""").find(activeFile)?.groupValues?.getOrNull(1)
    }

    private fun extractTopicTerms(text: String): List<String> {
        return text.lowercase()
            .split(Regex("[^a-z0-9_+#.-]+"))
            .filter { it.length >= 3 && it !in STOPWORDS }
            .distinct()
    }

    private fun String.containsAny(vararg needles: String): Boolean = needles.any { contains(it) }
    private fun String.startsWithAny(vararg prefixes: String): Boolean = prefixes.any { startsWith(it) }

    companion object {
        private val GREETING_REGEX = Regex(
            """^(hi|hello|hey|yo|sup|good morning|good afternoon|good evening|how are you|how's your day|how is it going|what's up|whats up)\b.*"""
        )
        private val THANKS_REGEX = Regex(
            """^(thanks|thank you|thx|appreciate it|awesome thank you|cheers|nice job)\b.*"""
        )
        private val STOPWORDS = setOf(
            "the", "and", "for", "with", "that", "this", "from", "what", "how", "why",
            "when", "where", "which", "who", "whom", "can", "could", "should", "would",
            "will", "just", "about", "into", "your", "you", "are", "have", "has", "was",
            "were", "they", "them", "their", "please", "help", "tell", "explain", "make"
        )
    }
}
