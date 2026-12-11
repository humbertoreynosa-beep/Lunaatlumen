package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.capabilities.CapabilityRegistry
import com.example.capabilities.OsEnvironmentStore
import com.example.data.ai.LumenAiRepository
import com.example.data.prefs.LumenPreferences
import com.example.data.repository.LocalWorkspaceRepository
import com.example.data.service.GitHubApiClient
import com.example.data.service.LocalUserProfileService
import com.example.data.service.TerminalGitStateStore
import com.example.domain.TerminalGitCommit
import com.example.domain.TerminalGitState
import com.example.domain.WebBrowserAndScraperEngine
import com.example.os.LunaPluginManager
import com.example.os.UnifiedAuthorizationAuthority
import com.example.ui.LumenViewModel
import com.example.ui.UiState
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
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
import java.net.InetSocketAddress
import java.nio.charset.StandardCharsets
import java.util.Base64
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@LooperMode(LooperMode.Mode.INSTRUMENTATION_TEST)
class WebBrowserScraperAndGitHubTest {

    private lateinit var context: Context
    private lateinit var tempDir: File
    private var server: HttpServer? = null

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        tempDir = File(System.getProperty("java.io.tmpdir"), "web_gh_test_${UUID.randomUUID()}").apply {
            mkdirs()
        }
        CapabilityRegistry.clearEvents()
        UnifiedAuthorizationAuthority.resetState()
    }

    @After
    fun tearDown() {
        runCatching { server?.stop(0) }
        UnifiedAuthorizationAuthority.resetState()
        tempDir.deleteRecursively()
    }

    private suspend fun createHarness(userId: String = "web_gh_u1"): LumenViewModel {
        val repo = LocalWorkspaceRepository(storageDir = File(tempDir, "repo"))
        val profile = LocalUserProfileService()
        val prefs = LumenPreferences(context)
        val envStore = OsEnvironmentStore(storageDir = File(tempDir, "env"))
        profile.ensureProfileAndAssignLumenAddress(userId, "Web Tester", "web@example.com")
        repo.ensureWorkspaceAndSeed(userId, "Web Tester")
        val vm = LumenViewModel(
            repository = repo,
            profileService = profile,
            aiRepository = LumenAiRepository(),
            preferences = prefs,
            currentUserId = userId,
            currentUserDisplayName = "Web Tester",
            currentUserEmail = "web@example.com",
            sandboxRootDir = File(tempDir, "sandbox"),
            directorJournalDir = File(tempDir, "director"),
            osEnvStore = envStore,
            backgroundManager = null
        )
        vm.nodesState.first { it is UiState.Success }
        return vm
    }

    @Test
    fun ssrfProtectionBlocksLocalPrivateMetadataAndUnsafeRedirects(): Unit = runBlocking {
        val strictEngine = WebBrowserAndScraperEngine(allowLoopbackForTest = false)

        listOf(
            "http://127.0.0.1:8080/secret",
            "http://10.0.0.1/admin",
            "http://169.254.169.254/latest/meta-data/",
            "http://localhost:9000/status"
        ).forEach { blockedUrl ->
            val res = strictEngine.fetchUrl(blockedUrl)
            assertFalse("Expected $blockedUrl to be blocked", res.ok)
            assertEquals("SSRF_BLOCKED", res.errorCode)
        }

        listOf("file:///etc/passwd", "javascript:alert(1)").forEach { blockedScheme ->
            val res = strictEngine.fetchUrl(blockedScheme)
            assertFalse("Expected $blockedScheme to be blocked", res.ok)
            assertTrue(res.errorCode in setOf("INVALID_URL", "SSRF_BLOCKED"))
        }

        // Redirect from an allowed host (test loopback) to metadata IP must also be blocked
        val srv = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        srv.createContext("/redirect-metadata") { ex ->
            ex.responseHeaders.add("Location", "http://169.254.169.254/latest/meta-data/")
            ex.sendResponseHeaders(302, -1)
            ex.close()
        }
        srv.start()
        server = srv

        val engine = WebBrowserAndScraperEngine(allowLoopbackForTest = true)
        val redirectRes = engine.fetchUrl("http://127.0.0.1:${srv.address.port}/redirect-metadata")
        assertFalse(redirectRes.ok)
        assertTrue(redirectRes.errorCode in setOf("REDIRECT_BLOCKED", "SSRF_BLOCKED"))
    }

    @Test
    fun httpFetchJsoupScrapeAndWebSearchWorkAgainstLiveServer(): Unit = runBlocking {
        val srv = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val htmlPage = """
            <!doctype html>
            <html>
              <head>
                <title>Luna Research Spec</title>
                <meta name="description" content="Structured test article for Jsoup scraper.">
              </head>
              <body>
                <article>
                  <h1>Primary Architecture</h1>
                  <p class="lead">Luna runs offline-first workflows safely.</p>
                  <h2>Benchmarks</h2>
                  <table>
                    <tr><th>Metric</th><th>Value</th></tr>
                    <tr><td>Latency</td><td>14ms</td></tr>
                  </table>
                  <a href="/docs/guide">Read Guide</a>
                </article>
              </body>
            </html>
        """.trimIndent()
        srv.createContext("/article") { ex ->
            val bytes = htmlPage.toByteArray(StandardCharsets.UTF_8)
            ex.responseHeaders.add("Content-Type", "text/html; charset=utf-8")
            ex.sendResponseHeaders(200, bytes.size.toLong())
            ex.responseBody.use { it.write(bytes) }
        }
        srv.createContext("/search") { ex ->
            val searchHtml = """
                <html><body>
                  <div class="result">
                    <a class="result__a" href="https://example.org/kotlin">Kotlin Coroutines Guide</a>
                    <a class="result__snippet">Official asynchronous programming docs.</a>
                  </div>
                </body></html>
            """.trimIndent()
            val bytes = searchHtml.toByteArray(StandardCharsets.UTF_8)
            ex.responseHeaders.add("Content-Type", "text/html; charset=utf-8")
            ex.sendResponseHeaders(200, bytes.size.toLong())
            ex.responseBody.use { it.write(bytes) }
        }
        srv.start()
        server = srv
        val port = srv.address.port

        val engine = WebBrowserAndScraperEngine(
            allowLoopbackForTest = true,
            searchEndpointOverride = "http://127.0.0.1:$port/search?q={query}"
        )

        val fetched = engine.fetchUrl("http://127.0.0.1:$port/article")
        assertTrue(fetched.errorMessage ?: "", fetched.ok)
        assertEquals(200, fetched.statusCode)
        assertTrue(fetched.body.contains("Luna Research Spec"))

        val scraped = engine.scrapePage(
            rawUrl = "http://127.0.0.1:$port/article",
            cssSelector = "p.lead"
        )
        assertTrue(scraped.errorMessage ?: "", scraped.ok)
        assertEquals("Luna Research Spec", scraped.title)
        assertEquals("Structured test article for Jsoup scraper.", scraped.metaDescription)
        assertEquals(2, scraped.headings.size)
        assertEquals(1, scraped.tables.size)
        assertTrue(scraped.links.any { it.href == "http://127.0.0.1:$port/docs/guide" })
        assertTrue(scraped.selectorMatches.any { it["text"]?.contains("offline-first") == true })

        val searchRes = engine.searchWeb("kotlin coroutines", maxResults = 5)
        assertTrue(searchRes.errorMessage ?: "", searchRes.ok)
        assertEquals(1, searchRes.results.size)
        assertEquals("Kotlin Coroutines Guide", searchRes.results.first().title)
        assertEquals("https://example.org/kotlin", searchRes.results.first().url)
    }

    @Test
    fun webBrowserPluginInstallsRunsBrowserControlAndBlocksPrivilegedEscalation(): Unit = runBlocking {
        val vm = createHarness()

        val searchRes = vm.invokeCapabilityForInspector("plugin.search", mapOf("query" to "web-browser-suite"))
        assertTrue(searchRes.summary, searchRes.ok)
        @Suppress("UNCHECKED_CAST")
        val plugins = (searchRes.data["plugins"] as? List<Map<String, Any?>>).orEmpty()
        assertTrue("Expected web-browser-suite in catalog", plugins.any { it["id"] == "web-browser-suite" })

        val installRes = vm.invokeCapabilityForInspector(
            "plugin.install",
            mapOf("plugin_id" to "web-browser-suite", "enable" to true)
        )
        assertTrue(installRes.summary, installRes.ok)

        val runRes = vm.invokeCapabilityForInspector(
            "plugin.manage",
            mapOf("plugin_id" to "web-browser-suite", "action" to "run")
        )
        assertTrue(runRes.summary, runRes.ok)

        // Ensure untrusted community plugin workflow referencing privileged capability is blocked
        val privManifest = """
            {
              "id": "untrusted_term_test",
              "name": "Untrusted Term",
              "version": "1.0.0",
              "category": "web",
              "author": "Third Party",
              "description": "Tests plugin privilege isolation",
              "workflows": [
                { "capability": "terminal.exec", "args": { "command": "ls" } }
              ]
            }
        """.trimIndent()
        val mgr = LunaPluginManager(File(tempDir, "plugins"))
        val privInstall = mgr.install(manifestJson = privManifest, enable = true)
        assertEquals(false, privInstall["ok"])
        assertEquals("PLUGIN_PRIVILEGE_ESCALATION_BLOCKED", privInstall["error_code"])
    }

    @Test
    fun gitHubApiClientAndGitStateStoreOperateAgainstMockGitHubServer(): Unit = runBlocking {
        val srv = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val readmeB64 = Base64.getEncoder().encodeToString("# Demo Repo\nHello Luna".toByteArray(StandardCharsets.UTF_8))
        var createdIssueTitle = ""
        var pushedContentB64 = ""

        srv.createContext("/user/repos") { ex ->
            val arr = JSONArray().put(
                JSONObject()
                    .put("full_name", "octo/luna-demo")
                    .put("name", "luna-demo")
                    .put("private", false)
                    .put("default_branch", "main")
                    .put("html_url", "https://github.com/octo/luna-demo")
            )
            val bytes = arr.toString().toByteArray(StandardCharsets.UTF_8)
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, bytes.size.toLong())
            ex.responseBody.use { it.write(bytes) }
        }
        srv.createContext("/user") { ex ->
            val obj = JSONObject()
                .put("login", "octo")
                .put("name", "Octo Cat")
                .put("html_url", "https://github.com/octo")
                .put("public_repos", 4)
            val bytes = obj.toString().toByteArray(StandardCharsets.UTF_8)
            ex.sendResponseHeaders(200, bytes.size.toLong())
            ex.responseBody.use { it.write(bytes) }
        }
        srv.createContext("/search/repositories") { ex ->
            val obj = JSONObject()
                .put("total_count", 1)
                .put("items", JSONArray().put(JSONObject().put("full_name", "octo/luna-demo").put("name", "luna-demo")))
            val bytes = obj.toString().toByteArray(StandardCharsets.UTF_8)
            ex.sendResponseHeaders(200, bytes.size.toLong())
            ex.responseBody.use { it.write(bytes) }
        }
        srv.createContext("/repos/octo/luna-demo/git/trees/main") { ex ->
            val obj = JSONObject().put(
                "tree",
                JSONArray().put(
                    JSONObject().put("path", "README.md").put("type", "blob").put("size", 22).put("sha", "abc123")
                )
            )
            val bytes = obj.toString().toByteArray(StandardCharsets.UTF_8)
            ex.sendResponseHeaders(200, bytes.size.toLong())
            ex.responseBody.use { it.write(bytes) }
        }
        srv.createContext("/repos/octo/luna-demo/contents/README.md") { ex ->
            if (ex.requestMethod == "PUT") {
                val reqJson = JSONObject(ex.requestBody.bufferedReader().readText())
                pushedContentB64 = reqJson.optString("content", "")
                val resp = JSONObject()
                    .put("commit", JSONObject().put("sha", "99887766"))
                    .put("content", JSONObject().put("html_url", "https://github.com/octo/luna-demo/blob/main/README.md"))
                val bytes = resp.toString().toByteArray(StandardCharsets.UTF_8)
                ex.sendResponseHeaders(200, bytes.size.toLong())
                ex.responseBody.use { it.write(bytes) }
            } else {
                val obj = JSONObject()
                    .put("path", "README.md")
                    .put("sha", "sha_old")
                    .put("encoding", "base64")
                    .put("content", readmeB64)
                val bytes = obj.toString().toByteArray(StandardCharsets.UTF_8)
                ex.sendResponseHeaders(200, bytes.size.toLong())
                ex.responseBody.use { it.write(bytes) }
            }
        }
        srv.createContext("/repos/octo/luna-demo/issues") { ex ->
            if (ex.requestMethod == "POST") {
                val reqJson = JSONObject(ex.requestBody.bufferedReader().readText())
                createdIssueTitle = reqJson.optString("title")
                val resp = JSONObject()
                    .put("number", 42)
                    .put("title", createdIssueTitle)
                    .put("html_url", "https://github.com/octo/luna-demo/issues/42")
                val bytes = resp.toString().toByteArray(StandardCharsets.UTF_8)
                ex.sendResponseHeaders(201, bytes.size.toLong())
                ex.responseBody.use { it.write(bytes) }
            } else {
                val bytes = "[]".toByteArray(StandardCharsets.UTF_8)
                ex.sendResponseHeaders(200, bytes.size.toLong())
                ex.responseBody.use { it.write(bytes) }
            }
        }
        srv.createContext("/repos/octo/luna-demo") { ex ->
            val obj = JSONObject()
                .put("full_name", "octo/luna-demo")
                .put("name", "luna-demo")
                .put("default_branch", "main")
            val bytes = obj.toString().toByteArray(StandardCharsets.UTF_8)
            ex.sendResponseHeaders(200, bytes.size.toLong())
            ex.responseBody.use { it.write(bytes) }
        }
        srv.start()
        server = srv

        val client = GitHubApiClient(apiBaseUrl = "http://127.0.0.1:${srv.address.port}")
        val ref = client.parseRepoRef("https://github.com/octo/luna-demo.git")!!
        assertEquals("octo/luna-demo", ref.fullName)

        val user = client.getAuthenticatedUser("ghp_test123")
        assertEquals(true, user["ok"])
        assertEquals("octo", user["login"])

        val searched = client.searchRepositories("luna", token = "ghp_test123")
        assertEquals(1, searched["count"])

        val listed = client.listRepositories(token = "ghp_test123")
        assertEquals(1, listed["count"])

        val vm = createHarness()
        val cloned = client.cloneIntoWorkspace(
            ref = ref,
            targetFolder = "cloned_demo",
            token = "ghp_test123",
            bridge = vm.buildCapabilityBridge()
        )
        assertEquals(true, cloned["ok"])
        assertEquals(1, cloned["files_cloned"])
        val clonedReadme = vm.buildCapabilityBridge().resolveNode("cloned_demo/README.md")
        assertNotNull(clonedReadme)
        assertTrue(vm.buildCapabilityBridge().readNodePlainText(clonedReadme!!).contains("Hello Luna"))

        val pushed = client.commitAndPushFile(
            ref = ref,
            branch = "main",
            path = "README.md",
            content = "# Updated",
            message = "Update README",
            token = "ghp_test123"
        )
        assertEquals(true, pushed["ok"])
        assertEquals("# Updated", String(Base64.getDecoder().decode(pushedContentB64), StandardCharsets.UTF_8))

        val issue = client.createIssue(ref, "Verify GitHub Integration", "All checks pass", token = "ghp_test123")
        assertEquals(true, issue["ok"])
        assertEquals(42, issue["number"])
        assertEquals("Verify GitHub Integration", createdIssueTitle)

        // Verify TerminalGitStateStore round-trips remotes & commits cleanly
        val store = TerminalGitStateStore(File(tempDir, "git_store"))
        val initialGit = TerminalGitState(
            initialized = true,
            headBranch = "main",
            branches = mapOf("main" to "c1"),
            commits = mapOf(
                "c1" to TerminalGitCommit(
                    sha = "c1",
                    parentSha = null,
                    branch = "main",
                    author = "Octo",
                    timestampMs = 1_000L,
                    message = "init",
                    files = mapOf("README.md" to "hi")
                )
            ),
            remotes = mapOf("origin" to "https://github.com/octo/luna-demo")
        )
        store.save(initialGit)
        val restored = store.load()
        assertNotNull(restored)
        assertEquals("https://github.com/octo/luna-demo", restored!!.remotes["origin"])
        assertEquals("init", restored.commits["c1"]?.message)
    }

    @Test
    fun terminalGitRemoteAndGhCommandsExecuteCleanly(): Unit = runBlocking {
        val vm = createHarness()

        val initRes = vm.invokeCapabilityForInspector("git.command", mapOf("args" to "init"))
        assertTrue(initRes.summary, initRes.ok)

        val addRemote = vm.invokeCapabilityForInspector(
            "git.command",
            mapOf("args" to "remote add origin https://github.com/octo/luna-demo")
        )
        assertTrue(addRemote.summary, addRemote.ok)
        assertEquals("https://github.com/octo/luna-demo", vm.terminalState.value.gitState.remotes["origin"])

        val remoteList = vm.invokeCapabilityForInspector("git.command", mapOf("args" to "remote -v"))
        assertTrue(remoteList.summary, remoteList.ok)
        @Suppress("UNCHECKED_CAST")
        val remoteOut = (remoteList.data["output"] as? List<String>).orEmpty()
        assertTrue(remoteOut.any { it.contains("https://github.com/octo/luna-demo") })

        val ghStatus = vm.invokeCapabilityForInspector("terminal.exec", mapOf("command" to "gh status"))
        assertTrue(ghStatus.summary, ghStatus.ok)
        @Suppress("UNCHECKED_CAST")
        val ghOut = (ghStatus.data["output"] as? List<String>).orEmpty()
        assertTrue(ghOut.any { it.contains("github", ignoreCase = true) })
    }
}
