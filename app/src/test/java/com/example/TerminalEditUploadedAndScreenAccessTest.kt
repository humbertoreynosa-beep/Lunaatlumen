package com.example

import android.content.Context
import android.widget.FrameLayout
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import com.example.capabilities.CapabilityRegistry
import com.example.capabilities.OsEnvironmentStore
import com.example.data.ai.LumenAiRepository
import com.example.data.model.LumenNodeType
import com.example.data.model.LumenSpace
import com.example.data.prefs.LumenPreferences
import com.example.data.repository.LocalWorkspaceRepository
import com.example.data.service.LocalUserProfileService
import com.example.os.ScreenUiTarget
import com.example.os.UnifiedAuthorizationAuthority
import com.example.ui.LumenViewModel
import com.example.ui.UiState
import kotlinx.coroutines.flow.first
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
import org.robolectric.annotation.LooperMode
import java.io.File
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@LooperMode(LooperMode.Mode.INSTRUMENTATION_TEST)
class TerminalEditUploadedAndScreenAccessTest {

    private lateinit var context: Context
    private lateinit var tempDir: File

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        tempDir = File(System.getProperty("java.io.tmpdir"), "term_screen_test_${UUID.randomUUID()}").apply {
            mkdirs()
        }
        CapabilityRegistry.clearEvents()
        UnifiedAuthorizationAuthority.resetState()
    }

    @After
    fun tearDown() {
        UnifiedAuthorizationAuthority.resetState()
        tempDir.deleteRecursively()
    }

    private suspend fun createHarness(userId: String = "term_scr_u1"): Pair<LumenViewModel, LocalWorkspaceRepository> {
        val repo = LocalWorkspaceRepository(storageDir = File(tempDir, "repo"))
        val profile = LocalUserProfileService()
        val prefs = LumenPreferences(context)
        val envStore = OsEnvironmentStore(storageDir = File(tempDir, "env"))
        profile.ensureProfileAndAssignLumenAddress(userId, "Screen Tester", "screen@example.com")
        repo.ensureWorkspaceAndSeed(userId, "Screen Tester")
        val vm = LumenViewModel(
            repository = repo,
            profileService = profile,
            aiRepository = LumenAiRepository(),
            preferences = prefs,
            currentUserId = userId,
            currentUserDisplayName = "Screen Tester",
            currentUserEmail = "screen@example.com",
            sandboxRootDir = File(tempDir, "sandbox"),
            directorJournalDir = File(tempDir, "director"),
            osEnvStore = envStore,
            backgroundManager = null
        )
        vm.nodesState.first { it is UiState.Success }
        return vm to repo
    }

    @Test
    fun terminalExecAndTargetedEditWorkOnGeneratedAndUploadedFiles(): Unit = runBlocking {
        val (vm, _) = createHarness()

        // 1. Run terminal command via capability
        val echoRes = vm.invokeCapabilityForInspector(
            "terminal.exec",
            mapOf("command" to "echo LUNA_TERMINAL_OK")
        )
        assertTrue(echoRes.summary, echoRes.ok)
        @Suppress("UNCHECKED_CAST")
        val outLines = (echoRes.data["output"] as? List<String>).orEmpty()
        assertTrue(outLines.any { it.contains("LUNA_TERMINAL_OK") })

        // 2. Create a generated workspace file and an uploaded file under /Uploaded/
        val genRes = vm.invokeCapabilityForInspector(
            "fs.write_file",
            mapOf(
                "path" to "generated_helper.py",
                "content" to "def greet():\n    return 'old'\n",
                "create_if_missing" to true,
                "overwrite" to true
            )
        )
        assertTrue(genRes.summary, genRes.ok)

        vm.invokeCapabilityForInspector(
            "fs.write_file",
            mapOf(
                "path" to "Uploaded/user_notes.md",
                "content" to "Line 1: alpha\nLine 2: beta\nLine 3: gamma",
                "create_if_missing" to true,
                "overwrite" to true
            )
        )

        // 3. Targeted search-and-replace on generated file
        val editGen = vm.invokeCapabilityForInspector(
            "fs.edit_file",
            mapOf(
                "path" to "generated_helper.py",
                "mode" to "replace",
                "find" to "'old'",
                "replace_with" to "'new'"
            )
        )
        assertTrue(editGen.summary, editGen.ok)
        val genRead = vm.invokeCapabilityForInspector("fs.read_file", mapOf("path" to "generated_helper.py"))
        assertTrue((genRead.data["content"] as? String).orEmpty().contains("'new'"))

        // 4. Line-range + append edits on /Uploaded/ file
        val editLine = vm.invokeCapabilityForInspector(
            "fs.edit_file",
            mapOf(
                "path" to "Uploaded/user_notes.md",
                "mode" to "line_range",
                "start_line" to 2,
                "end_line" to 2,
                "replace_with" to "Line 2: BETA_UPDATED"
            )
        )
        assertTrue(editLine.summary, editLine.ok)

        val editAppend = vm.invokeCapabilityForInspector(
            "fs.edit_file",
            mapOf(
                "path" to "user_notes.md",
                "mode" to "append",
                "content" to "Line 4: delta"
            )
        )
        assertTrue(editAppend.summary, editAppend.ok)

        val uploadedRead = vm.invokeCapabilityForInspector("fs.read_file", mapOf("path" to "Uploaded/user_notes.md"))
        val uploadedText = (uploadedRead.data["content"] as? String).orEmpty()
        assertTrue(uploadedText.contains("Line 2: BETA_UPDATED"))
        assertTrue(uploadedText.contains("Line 4: delta"))
    }

    @Test
    fun screenVisionAndInteractionEnforceConsentAndOperateInsideApp(): Unit = runBlocking {
        val (vm, _) = createHarness()

        // Default OFF -> strictly denied
        assertFalse(vm.screenAccessState.value.allowed)
        val deniedCapture = vm.invokeCapabilityForInspector("screen.capture", emptyMap())
        assertFalse(deniedCapture.ok)
        assertEquals("PRECONDITION_FAILED", deniedCapture.errorCode)

        val deniedInspect = vm.invokeCapabilityForInspector("screen.inspect", emptyMap())
        assertFalse(deniedInspect.ok)

        val deniedInteract = vm.invokeCapabilityForInspector(
            "screen.interact",
            mapOf("action" to "tap_target", "target" to "sample_btn")
        )
        assertFalse(deniedInteract.ok)

        // Attach a laid-out Android View hierarchy for frame capture + typed input
        val container = FrameLayout(context)
        val label = TextView(context).apply { text = "Luna Screen Canvas" }
        container.addView(label)
        container.measure(
            android.view.View.MeasureSpec.makeMeasureSpec(200, android.view.View.MeasureSpec.EXACTLY),
            android.view.View.MeasureSpec.makeMeasureSpec(400, android.view.View.MeasureSpec.EXACTLY)
        )
        container.layout(0, 0, 200, 400)
        vm.attachScreenWindow(null, container)

        var clicked = false
        var typedText = ""
        vm.registerScreenTarget(
            ScreenUiTarget(
                tag = "demo_action_btn",
                label = "Demo Action",
                normX = 0.5f,
                normY = 0.5f,
                onActivate = { clicked = true }
            )
        )
        vm.registerScreenTarget(
            ScreenUiTarget(
                tag = "demo_input_field",
                label = "Demo Input",
                editable = true,
                normX = 0.5f,
                normY = 0.2f,
                onSetText = { typedText = it }
            )
        )

        // User grants consent
        vm.toggleScreenAccess(true)
        vm.screenAccessState.first { it.allowed }

        val capOk = vm.invokeCapabilityForInspector(
            "screen.capture",
            mapOf("include_base64" to true, "max_dimension" to 320)
        )
        assertTrue(capOk.summary, capOk.ok)
        assertEquals(true, capOk.data["frame_captured"])
        assertNotNull(capOk.data["jpeg_base64"])

        val inspectOk = vm.invokeCapabilityForInspector("screen.inspect", emptyMap())
        assertTrue(inspectOk.summary, inspectOk.ok)
        assertTrue(((inspectOk.data["targets_count"] as? Int) ?: 0) >= 2)

        val tapTargetRes = vm.invokeCapabilityForInspector(
            "screen.interact",
            mapOf("action" to "tap_target", "target" to "demo_action_btn")
        )
        assertTrue(tapTargetRes.summary, tapTargetRes.ok)
        assertTrue("Expected target callback to fire", clicked)

        val typeRes = vm.invokeCapabilityForInspector(
            "screen.interact",
            mapOf("action" to "type_text", "target" to "demo_input_field", "text" to "Hello from Luna")
        )
        assertTrue(typeRes.summary, typeRes.ok)
        assertEquals("Hello from Luna", typedText)

        val navRes = vm.invokeCapabilityForInspector(
            "screen.interact",
            mapOf("action" to "navigate_space", "target" to "code")
        )
        assertTrue(navRes.summary, navRes.ok)
        assertEquals(LumenSpace.CODE, vm.currentSpace.value)

        val tapXyRes = vm.invokeCapabilityForInspector(
            "screen.interact",
            mapOf("action" to "tap_xy", "norm_x" to 0.5, "norm_y" to 0.5)
        )
        assertTrue(tapXyRes.summary, tapXyRes.ok)
    }
}
