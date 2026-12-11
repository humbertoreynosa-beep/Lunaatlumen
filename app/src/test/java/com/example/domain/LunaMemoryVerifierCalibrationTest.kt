package com.example.domain

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.background.BackgroundOperationStore
import com.example.background.HeadlessCapabilityBridge
import com.example.capabilities.CapabilityChannel
import com.example.capabilities.CapabilityInvocationContext
import com.example.capabilities.CapabilityRegistry
import com.example.capabilities.OsEnvironmentStore
import com.example.capabilities.SandboxedProcessManager
import com.example.capabilities.WorkspaceSnapshotStore
import com.example.data.ai.LunaContextMessage
import com.example.data.ai.LunaTurnPart
import com.example.data.ai.local.CertaintyTier
import com.example.data.ai.local.LunaEmbeddedLmRuntime
import com.example.data.ai.local.LunaEpistemicCalibrator
import com.example.data.ai.local.LunaLocalConversationalIntelligence
import com.example.data.repository.LocalWorkspaceRepository
import com.example.os.ExternalStorageBridge
import com.example.os.LocalMemoryStore
import com.example.os.MemoryCategory
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class LunaMemoryVerifierCalibrationTest {

    private lateinit var context: Context
    private lateinit var tempDir: File

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        tempDir = File(System.getProperty("java.io.tmpdir"), "luna_mem_ver_cal_${UUID.randomUUID()}").apply {
            mkdirs()
        }
    }

    @After
    fun tearDown() {
        tempDir.deleteRecursively()
    }

    private suspend fun createBridge(): HeadlessCapabilityBridge {
        val repo = LocalWorkspaceRepository(storageDir = File(tempDir, "repo"))
        val userId = "mem_ver_u1"
        repo.ensureWorkspaceAndSeed(userId, "Tester")
        return HeadlessCapabilityBridge(
            repository = repo,
            userId = userId,
            userDisplayName = "Tester",
            userEmail = "tester@example.com",
            snapshotStore = WorkspaceSnapshotStore(File(tempDir, "snaps")),
            processManager = SandboxedProcessManager(File(tempDir, "proc")),
            osEnvStore = OsEnvironmentStore(File(tempDir, "env")),
            backgroundStore = BackgroundOperationStore(File(tempDir, "bg")),
            directorJournalStore = DirectorJournalStore(File(tempDir, "dir")),
            autonomousJournalStore = AutonomousJournalStore(File(tempDir, "auto")),
            sandboxRootDir = File(tempDir, "sandbox"),
            externalStorageBridge = ExternalStorageBridge(context, storageDir = File(tempDir, "ext"))
        )
    }

    @Test
    fun longTermMemory_persistsPreferencesProjectsAndQuirksAcrossMonthsAndRestarts() {
        val storageDir = File(tempDir, "luna_mem").apply { mkdirs() }
        val nowMs = System.currentTimeMillis()
        val threeMonthsAgoMs = nowMs - 95L * 86_400_000L

        val store1 = LocalMemoryStore(storageDir)
        store1.saveStructured(
            key = "pref.kotlin_concise",
            value = "I prefer concise Kotlin answers without boilerplate.",
            tags = listOf("preference", "kotlin"),
            category = MemoryCategory.PREFERENCE.wire,
            importance = 0.90f,
            source = "distilled_chat",
            pinned = false,
            nowMs = threeMonthsAgoMs
        )
        store1.saveStructured(
            key = "quirk.tdd_first",
            value = "My quirk is writing failing Robolectric tests before implementing UI.",
            tags = listOf("quirk", "testing"),
            category = MemoryCategory.QUIRK.wire,
            importance = 0.88f,
            source = "distilled_quirk",
            pinned = false,
            nowMs = threeMonthsAgoMs
        )
        store1.saveStructured(
            key = "project.lumen_sandbox",
            value = "Building Lumen offline workspace with BPE tokenizer and sandbox verifier.",
            tags = listOf("project", "kotlin"),
            category = MemoryCategory.PROJECT.wire,
            importance = 0.86f,
            source = "distilled_project",
            pinned = false,
            nowMs = threeMonthsAgoMs
        )

        // Simulate app restart months later with a fresh LocalMemoryStore reading from disk
        val store2 = LocalMemoryStore(storageDir)
        val recalled = store2.recallRelevant(
            query = "How should we structure tests in Kotlin for Lumen?",
            limit = 5,
            nowMs = nowMs
        )

        assertTrue("Expected persisted preferences/quirks/projects to survive reload", recalled.size >= 3)
        assertTrue(recalled.any { it.key == "pref.kotlin_concise" && it.category == MemoryCategory.PREFERENCE.wire })
        assertTrue(recalled.any { it.key == "quirk.tdd_first" && it.category == MemoryCategory.QUIRK.wire })
        assertTrue(recalled.any { it.key == "project.lumen_sandbox" && it.category == MemoryCategory.PROJECT.wire })

        val promptBlock = LunaLongTermMemoryEngine.buildPromptMemoryBlock(
            store = store2,
            query = "Kotlin tests for Lumen",
            activeSpace = "code",
            nowMs = nowMs
        )
        assertTrue(promptBlock.contains("LONG-TERM PERSISTENT MEMORY"))
        assertTrue(promptBlock.contains("concise Kotlin answers"))
        assertTrue(promptBlock.contains("Robolectric tests"))
    }

    @Test
    fun longTermMemoryEngine_distillsImplicitPreferencesQuirksProjectsAndForgetCommands() {
        val dir = File(tempDir, "luna_distill").apply { mkdirs() }
        val store = LocalMemoryStore(dir)

        val outcome = LunaLongTermMemoryEngine.distillAndPersist(
            store = store,
            userInput = "I prefer functional Kotlin over Java. I'm working on my LumenAgent project. My quirk is keeping functions under 40 lines.",
            assistantReply = "Got it, I'll keep that in mind.",
            activeSpace = "code",
            activeFileName = "Agent.kt",
            activeLanguage = "kotlin"
        )

        assertTrue(outcome.savedEntries.any { it.category == MemoryCategory.PREFERENCE.wire })
        assertTrue(outcome.savedEntries.any { it.category == MemoryCategory.PROJECT.wire })
        assertTrue(outcome.savedEntries.any { it.category == MemoryCategory.QUIRK.wire })
        assertTrue(store.list(categoryFilter = MemoryCategory.EPISODIC.wire).isNotEmpty())

        val forgetOutcome = LunaLongTermMemoryEngine.distillAndPersist(
            store = store,
            userInput = "forget pref.functional_kotlin_over_java"
        )
        assertTrue(forgetOutcome.forgottenKeys.isNotEmpty() || store.list(query = "functional kotlin").isEmpty())
    }

    @Test
    fun sandboxVerifier_executesRealCodeAndAutoIteratesOnSyntaxErrorBeforeAnswering() {
        val buggyJs = """
            function clampPositive(n) {
              if (n < 0 {
                return 0;
              }
              return n;
            }
            console.log(clampPositive(-4));
            console.log(clampPositive(9));
        """.trimIndent()

        val report = LunaSandboxVerifier.verifyAndIterate(
            source = buggyJs,
            languageHint = "js",
            maxIterations = 3
        )

        assertTrue(report.executedInSandbox)
        assertTrue("Expected sandbox auto-repair to converge to a passing run", report.passed)
        assertEquals(2, report.iterationsUsed)
        assertEquals(2, report.attempts.size)
        assertFalse(report.attempts[0].ok)
        assertNotNull(report.attempts[0].fixApplied)
        assertTrue(report.attempts[1].ok)
        assertEquals(listOf("0", "9"), report.finalStdout)
    }

    @Test
    fun sandboxCapability_registeredAndRepairsTargetWorkspaceFile(): Unit = runBlocking {
        val bridge = createBridge()
        bridge.writeFile(
            rawPath = "math_helper.js",
            contentText = "function dbl(x) { if (x < 0 { return 0; } return x * 2; }\nconsole.log(dbl(21));",
            createIfMissing = true,
            overwrite = true,
            append = false
        )

        val result = CapabilityRegistry.invoke(
            capabilityId = "code.verify_and_iterate",
            rawArgs = mapOf(
                "target_path" to "math_helper.js",
                "language" to "js",
                "tests_script" to "test('dbl 21', () => { assertEqual(dbl(21), 42); });",
                "apply_fix_to_file" to true
            ),
            context = CapabilityInvocationContext(
                channel = CapabilityChannel.INTERNAL_HARNESS,
                bridge = bridge
            )
        )

        assertTrue("Expected code.verify_and_iterate to succeed: ${result.errorMessage}", result.ok)
        assertEquals(true, result.data["passed"])
        assertEquals(true, result.data["executed_in_sandbox"])
        assertEquals(listOf("42"), result.data["final_stdout"])
        assertTrue("Expected repaired file written back", result.mutated)
    }

    @Test
    fun epistemicCalibrator_andLocalConversationalEngine_distinguishVerifiedVsUncertain() {
        val memDir = File(tempDir, "luna_cal_mem").apply { mkdirs() }
        val memStore = LocalMemoryStore(memDir)
        memStore.saveStructured(
            key = "pref.style",
            value = "I prefer bulleted architecture summaries.",
            category = MemoryCategory.PREFERENCE.wire,
            pinned = true
        )

        val runtime = LunaEmbeddedLmRuntime.fallbackForUnitTests()
        val intelligence = LunaLocalConversationalIntelligence(runtime, memStore)

        // 1. Live unobservable external info -> UNCERTAIN_NEEDS_CHECK with natural "don't know" / "let's check"
        val liveQueryReport = intelligence.generateDialogueTurn(
            systemPrompt = "You are Luna.",
            userPrompt = "What is the exact live stock price right now?",
            historyContents = emptyList()
        )
        assertEquals(CertaintyTier.UNCERTAIN_NEEDS_CHECK, liveQueryReport.certaintyTier)
        assertTrue(
            "Expected honest uncertainty disclosure in reply: ${liveQueryReport.reply}",
            liveQueryReport.reply.contains("don't know", ignoreCase = true) ||
                liveQueryReport.reply.contains("let's check", ignoreCase = true)
        )

        // 2. Inline runnable code -> executed live in sandbox -> VERIFIED_EXECUTED
        val codeReport = intelligence.generateDialogueTurn(
            systemPrompt = "You are Luna.",
            userPrompt = "Run this:\n```js\nfunction sum(a, b) { return a + b; }\nconsole.log(sum(8, 13));\n```",
            historyContents = listOf(LunaContextMessage("user", listOf(LunaTurnPart("Earlier I checked math"))))
        )
        assertEquals(CertaintyTier.VERIFIED_EXECUTED, codeReport.certaintyTier)
        assertEquals(true, codeReport.verificationPassed)
        assertTrue(codeReport.reply.contains("21"))

        // 3. Edge case without runnable code -> UNCERTAIN_NEEDS_CHECK
        val edgeAssessment = LunaEpistemicCalibrator.assess(
            query = "Will this trigger a race condition in my private production db?",
            forward = null,
            knowledgeMatches = emptyList(),
            hasActiveCodeContext = false
        )
        assertEquals(CertaintyTier.UNCERTAIN_NEEDS_CHECK, edgeAssessment.tier)
        assertTrue(edgeAssessment.honestGapPhrase?.contains("let's check", ignoreCase = true) == true)
    }
}
