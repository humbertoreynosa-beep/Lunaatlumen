package com.example.domain

import com.example.data.model.LumenNode
import com.example.data.model.LumenNodeType
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class WorkspaceTerminalEngineTest {

    private class FakeVfsHarness {
        private var idSeq = 0
        val nodes = mutableListOf(
            LumenNode(
                id = "code_index",
                kind = "file",
                type = "code",
                name = "index.html",
                parent = "root",
                content = mapOf(
                    "text" to "<html><body><h1>Luna.OsX</h1><!-- TODO: add nav --></body></html>",
                    "lang" to "html"
                )
            ),
            LumenNode(
                id = "doc_notes",
                kind = "file",
                type = "doc",
                name = "Roadmap.doc",
                parent = "root",
                content = mapOf("html" to "<p>Ship terminal and TODO search</p>")
            )
        )
        var lastOpenedNode: LumenNode? = null
        var lastPreviewNode: LumenNode? = null
        var lastCorePrompt: String? = null

        fun snapshot(): TerminalWorkspaceSnapshot = TerminalWorkspaceSnapshot(
            userDisplayName = "Dev User",
            userEmail = "dev@luna.osx",
            activeSpaceLabel = "Code",
            activeCodeNode = nodes.firstOrNull { it.nodeType == LumenNodeType.CODE && !it.trashed },
            nodes = nodes.toList(),
            contentProvider = { it.content },
            isDarkTheme = true
        )

        val actions = object : TerminalWorkspaceActions {
            override suspend fun createFile(
                type: LumenNodeType,
                parentId: String,
                name: String,
                content: Map<String, Any?>
            ): LumenNode {
                val created = LumenNode(
                    id = "node_${++idSeq}",
                    kind = "file",
                    type = type.wire,
                    name = name,
                    parent = parentId,
                    content = content
                )
                nodes.add(created)
                return created
            }

            override suspend fun createFolder(parentId: String, name: String): LumenNode {
                val folder = LumenNode(
                    id = "folder_${++idSeq}",
                    kind = "folder",
                    type = LumenNodeType.FOLDER.wire,
                    name = name,
                    parent = parentId
                )
                nodes.add(folder)
                return folder
            }

            override suspend fun updateFileText(node: LumenNode, newText: String, langOverride: String?) {
                val idx = nodes.indexOfFirst { it.id == node.id }
                if (idx >= 0) {
                    val cur = nodes[idx].content.toMutableMap()
                    if (node.nodeType == LumenNodeType.DOC) {
                        cur["html"] = "<p>$newText</p>"
                    } else {
                        cur["text"] = newText
                        if (langOverride != null) cur["lang"] = langOverride
                    }
                    nodes[idx] = nodes[idx].copy(content = cur)
                }
            }

            override suspend fun renameOrMoveNode(node: LumenNode, targetParentId: String, newName: String) {
                val idx = nodes.indexOfFirst { it.id == node.id }
                if (idx >= 0) {
                    nodes[idx] = nodes[idx].copy(parent = targetParentId, name = newName)
                }
            }

            override suspend fun trashNode(node: LumenNode) {
                val idx = nodes.indexOfFirst { it.id == node.id }
                if (idx >= 0) {
                    nodes[idx] = nodes[idx].copy(trashed = true)
                }
            }

            override fun openNode(node: LumenNode) {
                lastOpenedNode = node
            }

            override fun openHtmlPreview(node: LumenNode) {
                lastPreviewNode = node
            }

            override fun runCorePrompt(prompt: String) {
                lastCorePrompt = prompt
            }
        }
    }

    private fun outputText(state: TerminalSessionState): String =
        state.lines.joinToString("\n") { it.text }

    @Test
    fun shellFilesystemPipesAndRedirectionWorkOnLiveVfs() = runBlocking {
        val harness = FakeVfsHarness()
        var state = TerminalSessionState()

        suspend fun run(cmd: String) {
            state = WorkspaceTerminalEngine.execute(cmd, state, harness.snapshot(), harness.actions)
        }

        run("mkdir src")
        run("cd src")
        assertEquals("~/src", WorkspaceTerminalEngine.cwdDisplayPath(state.cwdFolderId, harness.nodes))

        run("echo \"const answer = 42;\" > app.js")
        run("echo \"// TODO: verify\" >> app.js")
        run("cat app.js")
        assertTrue(outputText(state).contains("const answer = 42;"))
        assertTrue(outputText(state).contains("// TODO: verify"))

        run("clear")
        run("cat app.js | grep -n todo -i")
        assertTrue(outputText(state).contains("2:// TODO: verify"))

        run("clear")
        run("cat app.js | wc -l")
        assertTrue(outputText(state).lines().any { it.trim() == "2" })

        run("mv app.js main.js")
        assertNotNull(harness.nodes.firstOrNull { it.name == "main.js" && !it.trashed })

        run("cd ..")
        assertEquals("root", state.cwdFolderId)
    }

    @Test
    fun grepAndFindSearchAcrossWorkspace() = runBlocking {
        val harness = FakeVfsHarness()
        var state = TerminalSessionState(lines = emptyList())

        state = WorkspaceTerminalEngine.execute("grep -n TODO", state, harness.snapshot(), harness.actions)
        val grepOut = outputText(state)
        assertTrue(grepOut.contains("index.html"))
        assertTrue(grepOut.contains("Roadmap.doc"))

        state = TerminalSessionState(lines = emptyList())
        state = WorkspaceTerminalEngine.execute("find -name *.html", state, harness.snapshot(), harness.actions)
        assertTrue(outputText(state).contains("index.html"))
        assertFalse(outputText(state).contains("Roadmap.doc"))
    }

    @Test
    fun fullGitWorkflowStagesCommitsBranchesDiffsMergesAndStashes() = runBlocking {
        val harness = FakeVfsHarness()
        var state = TerminalSessionState(lines = emptyList())

        suspend fun run(cmd: String) {
            state = WorkspaceTerminalEngine.execute(cmd, state, harness.snapshot(), harness.actions)
        }

        run("git init")
        run("git add .")
        run("git commit -m \"initial workspace\"")
        assertEquals(1, state.gitState.commits.size)
        assertEquals("main", state.gitState.headBranch)

        // Create a feature branch and commit a new file
        run("git checkout -b feat/math")
        assertEquals("feat/math", state.gitState.headBranch)
        run("echo \"console.log(6 * 7);\" > calc.js")
        run("git add calc.js")
        run("git commit -m \"add calc\"")
        assertEquals(2, state.gitState.commits.size)

        // Check diff on modification
        run("echo \"console.log(6 * 8);\" > calc.js")
        run("clear")
        run("git diff")
        val diffText = outputText(state)
        assertTrue(diffText.contains("-console.log(6 * 7);"))
        assertTrue(diffText.contains("+console.log(6 * 8);"))

        // Stash modification and pop it back
        run("git stash push")
        val revertedContent = harness.nodes.first { it.name == "calc.js" && !it.trashed }.content["text"] as String
        assertTrue(revertedContent.contains("6 * 7"))
        run("git stash pop")
        val poppedContent = harness.nodes.first { it.name == "calc.js" && !it.trashed }.content["text"] as String
        assertTrue(poppedContent.contains("6 * 8"))

        // Commit modified file on feat/math then switch & fast-forward merge into main
        run("git commit -am \"update calc\"")
        run("git checkout main")
        assertEquals("main", state.gitState.headBranch)
        run("clear")
        run("git merge feat/math")
        assertTrue(outputText(state).contains("Fast-forward") || outputText(state).contains("Merged"))
        assertEquals(state.gitState.branches["main"], state.gitState.branches["feat/math"])

        run("clear")
        run("git log --oneline")
        assertTrue(outputText(state).contains("update calc"))
        assertTrue(outputText(state).contains("initial workspace"))
    }

    @Test
    fun interactiveReplAndEvalExecuteSafelyInKotlin() = runBlocking {
        val harness = FakeVfsHarness()
        var state = TerminalSessionState(lines = emptyList())

        suspend fun run(cmd: String) {
            state = WorkspaceTerminalEngine.execute(cmd, state, harness.snapshot(), harness.actions)
        }

        // Single-shot eval
        run("eval 2 ** 10")
        assertTrue(outputText(state).contains("1024"))

        // Enter interactive REPL
        run("repl")
        assertTrue(state.replActive)

        run("let x = 6; x * 7")
        assertTrue(outputText(state).contains("=> 42"))

        run("Math.sqrt(144)")
        assertTrue(outputText(state).contains("=> 12"))

        run("JSON.stringify({ok: true, count: 3})")
        assertTrue(outputText(state).contains("\"ok\":true"))

        run("console.log(\"hello\", x)")
        assertTrue(outputText(state).contains("hello 6"))

        run("clear")
        run(".vars")
        assertTrue(outputText(state).contains("x = 6"))

        run(".exit")
        assertFalse(state.replActive)
    }

    @Test
    fun tabAutocompleteSuggestsGitSubcommandsAndWorkspaceFiles() {
        val harness = FakeVfsHarness()
        val state = TerminalSessionState()

        val (_, gitCandidates) = WorkspaceTerminalEngine.complete("git st", state, harness.snapshot())
        assertTrue(gitCandidates.contains("status"))
        assertTrue(gitCandidates.contains("stash"))

        val (completedFile, _) = WorkspaceTerminalEngine.complete("cat ind", state, harness.snapshot())
        assertEquals("cat index.html", completedFile)
    }
}
