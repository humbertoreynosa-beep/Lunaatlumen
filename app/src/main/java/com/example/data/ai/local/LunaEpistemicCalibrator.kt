package com.example.data.ai.local

import com.example.domain.SandboxVerificationReport

enum class CertaintyTier(
    val wire: String,
    val label: String
) {
    VERIFIED_EXECUTED("verified", "Verified"),
    HIGH_CONFIDENCE("grounded", "Grounded"),
    UNCERTAIN_NEEDS_CHECK("uncertain", "Uncertain — let's check")
}

data class EpistemicAssessment(
    val tier: CertaintyTier,
    val confidence: Float,
    val reasons: List<String>,
    val suggestedCheck: String? = null,
    val honestGapPhrase: String? = null
)

/**
 * Calibrates epistemic certainty across Luna's local neural runtime and cloud Gemini prompts,
 * distinguishing verified execution/storage evidence from guesses or unverified edge cases and
 * surfacing natural "I don't know, let's check" disclosures whenever certainty is low.
 */
object LunaEpistemicCalibrator {

    const val CALIBRATION_SYSTEM_RULES = """
Uncertainty Calibration Rules:
- Distinguish clearly between (1) facts directly verified from tool output, sandbox execution, workspace files, or stored memory, versus (2) hypotheses or inferences.
- Never guess or bluff with false confidence on unverified runtime outputs, obscure edge cases, live external events/versions you cannot observe, or underspecified bugs without logs/code.
- When certainty is low or verification hasn't run yet, say naturally "I don't know for certain without checking..." or "I'm not sure on that edge case yet—let's check..." and state the exact check to run.
    """

    private val LIVE_OR_EXTERNAL_UNKNOWN_PATTERNS = listOf(
        Regex("""\b(right now|today'?s|live score|current price|weather|stock price|latest version released|latest breaking news|real-?time)\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(predict exact|guarantee|100% sure|without running)\b""", RegexOption.IGNORE_CASE)
    )

    private val EDGE_CASE_OR_RUNTIME_GUESS_PATTERNS = listOf(
        Regex("""\b(edge case|race condition|memory leak|undefined behavior|exact output|does this compile|will this crash|what happens if|proprietary|internal server|production db|my private)\b""", RegexOption.IGNORE_CASE)
    )

    fun assess(
        query: String,
        forward: EmbeddedForwardResult?,
        knowledgeMatches: List<KnowledgeMatch>,
        mathSolved: Boolean = false,
        verificationReport: SandboxVerificationReport? = null,
        memoryMatched: Boolean = false,
        hasActiveCodeContext: Boolean = false
    ): EpistemicAssessment {
        val q = query.trim().lowercase()

        // 1. Sandbox-verified or deterministic math/memory evidence
        if (verificationReport != null && verificationReport.executedInSandbox) {
            return if (verificationReport.passed) {
                EpistemicAssessment(
                    tier = CertaintyTier.VERIFIED_EXECUTED,
                    confidence = 0.96f,
                    reasons = listOf("Verified live in sandbox (${verificationReport.iterationsUsed} run(s), all assertions/statements passed)")
                )
            } else {
                EpistemicAssessment(
                    tier = CertaintyTier.UNCERTAIN_NEEDS_CHECK,
                    confidence = 0.42f,
                    reasons = listOf("Sandbox run hit an error (${verificationReport.attempts.lastOrNull()?.errorCode ?: "failure"})"),
                    suggestedCheck = "Inspect line details or add explicit test inputs to confirm the remaining failure.",
                    honestGapPhrase = "I ran this in the sandbox rather than guessing, and it failed—I can't verify a clean pass until we resolve the error below:"
                )
            }
        }

        if (mathSolved) {
            return EpistemicAssessment(
                tier = CertaintyTier.VERIFIED_EXECUTED,
                confidence = 0.99f,
                reasons = listOf("Evaluated deterministically via arithmetic & unit solver")
            )
        }

        if (memoryMatched) {
            return EpistemicAssessment(
                tier = CertaintyTier.VERIFIED_EXECUTED,
                confidence = 0.94f,
                reasons = listOf("Matched persisted long-term memory entry")
            )
        }

        // 2. Live external unknown questions offline or unverifiable real-world state
        if (LIVE_OR_EXTERNAL_UNKNOWN_PATTERNS.any { it.containsMatchIn(q) }) {
            return EpistemicAssessment(
                tier = CertaintyTier.UNCERTAIN_NEEDS_CHECK,
                confidence = 0.22f,
                reasons = listOf("Requires live external network state that isn't observable locally"),
                suggestedCheck = "Switch to Auto/Gemini Cloud with network access or open your phone browser to check live data.",
                honestGapPhrase = "I don't know this live value for sure locally—let's check with an online search or your browser rather than guessing."
            )
        }

        // 3. Debugging/edge-case question with NO code or logs supplied
        val asksAboutBugOrEdgeCase = EDGE_CASE_OR_RUNTIME_GUESS_PATTERNS.any { it.containsMatchIn(q) } ||
            (q.contains("why") && q.contains("fail") && !hasActiveCodeContext && !q.contains("```"))
        if (asksAboutBugOrEdgeCase && !hasActiveCodeContext) {
            return EpistemicAssessment(
                tier = CertaintyTier.UNCERTAIN_NEEDS_CHECK,
                confidence = 0.34f,
                reasons = listOf("Runtime edge case or failure asked without runnable code, stack trace, or workspace context"),
                suggestedCheck = "Paste the snippet or open the file in the Code tab so I can run it in the sandbox and check the actual output.",
                honestGapPhrase = "I don't know for certain without seeing and running the exact code path—let's check it in the sandbox instead of guessing."
            )
        }

        // 4. Strong neural knowledge retrieval + high intent confidence
        val top = knowledgeMatches.firstOrNull()
        val hasStrongMatch = top != null && (
            (top.hybridScore >= 0.30f && top.frame.keywords.any { kw -> q.contains(kw.lowercase()) }) ||
                top.neuralCosine >= 0.45f
            )
        if (hasStrongMatch && top != null) {
            val conf = ((top.hybridScore * 0.65f) + ((forward?.topIntentConfidence ?: 0.5f) * 0.35f)).coerceIn(0.68f, 0.91f)
            return EpistemicAssessment(
                tier = CertaintyTier.HIGH_CONFIDENCE,
                confidence = conf,
                reasons = listOf("Grounded in knowledge frame '${top.frame.title}' (cosine=${"%.2f".format(top.neuralCosine)})")
            )
        }

        // 5. Fallback heuristic: ambiguous factual/technical questions with low neural resonance
        val isFactualQuestion = q.endsWith("?") && (
            q.startsWith("what is ") || q.startsWith("how does ") || q.startsWith("who ") ||
                q.startsWith("when ") || q.startsWith("where ") || q.startsWith("is it true") ||
                q.startsWith("can you verify")
            )
        val intentConf = forward?.topIntentConfidence ?: 0.25f
        if (isFactualQuestion && (top == null || top.hybridScore < 0.26f) && intentConf < 0.45f) {
            return EpistemicAssessment(
                tier = CertaintyTier.UNCERTAIN_NEEDS_CHECK,
                confidence = intentConf.coerceIn(0.18f, 0.44f),
                reasons = listOf("Low semantic grounding score (${"%.2f".format(top?.hybridScore ?: 0f)}) in offline model weights"),
                suggestedCheck = "Share more specifics, open the relevant file, or let me verify against Gemini Cloud / web search.",
                honestGapPhrase = "I don't know enough to answer that reliably from my local weights alone—let's check it together."
            )
        }

        return EpistemicAssessment(
            tier = CertaintyTier.HIGH_CONFIDENCE,
            confidence = 0.72f,
            reasons = listOf("Conversational reasoning grounded in session context")
        )
    }
}
