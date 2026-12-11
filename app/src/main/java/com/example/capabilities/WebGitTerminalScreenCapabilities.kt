package com.example.capabilities

import com.example.data.model.LumenSpace
import com.example.domain.TerminalGitCommit
import com.example.domain.WebBrowserAndScraperEngine

/**
 * Capabilities for web fetching/scraping/search, in-app WebView browser control,
 * Git & GitHub integration, workspace terminal execution, surgical editing of
 * generated/uploaded files, and explicit-consent screen vision & interaction.
 */
object WebGitTerminalScreenCapabilities {

    fun createAll(): List<CapabilityDefinition> = listOf(
        webFetch(),
        webScrape(),
        webSearch(),
        browserControl(),
        gitCommand(),
        githubStatus(),
        githubConnect(),
        githubRepos(),
        githubClone(),
        githubFile(),
        githubIssuesPrs(),
        terminalExec(),
        fsEditFile(),
        screenCapture(),
        screenInspect(),
        screenInteract()
    )

    private fun webFetch(): CapabilityDefinition = CapabilityDefinition(
        id = "web.fetch",
        summary = "Fetch a web page or HTTP(S) resource directly with SSRF protection",
        description = "Performs an SSRF-hardened HTTP(S) GET/HEAD/POST request and returns status, headers, title, and bounded body text.",
        category = "Web",
        params = listOf(
            ParamSpec("url", ParamType.STRING, "Target http:// or https:// URL", required = true),
            ParamSpec("method", ParamType.STRING, "HTTP method", required = false, defaultValue = "GET", enumValues = listOf("GET", "HEAD", "POST")),
            ParamSpec("max_bytes", ParamType.INTEGER, "Max response bytes to read", required = false, defaultValue = 262_144),
            ParamSpec("body", ParamType.STRING, "Optional POST body", required = false)
        ),
        annotations = CapabilityAnnotations(
            title = "Fetch Web URL",
            readOnlyHint = true,
            destructiveHint = false,
            idempotentHint = true,
            openWorldHint = true,
            riskLevel = CapabilityRiskLevel.PERMISSION_REQUIRED,
            requiresApproval = true,
            permissionReasonTemplate = "Will fetch URL '{url}' over HTTP(S)",
            toolLabel = "Web Fetch"
        ),
        returns = ReturnSchema(
            description = "HTTP response metadata and body",
            fields = listOf(
                ReturnFieldSpec("ok", ParamType.BOOLEAN, "Whether HTTP status was 2xx"),
                ReturnFieldSpec("url", ParamType.STRING, "Requested URL"),
                ReturnFieldSpec("final_url", ParamType.STRING, "Final URL after safe redirects"),
                ReturnFieldSpec("status_code", ParamType.INTEGER, "HTTP status code"),
                ReturnFieldSpec("title", ParamType.STRING, "HTML document title if present"),
                ReturnFieldSpec("body", ParamType.STRING, "Response text payload")
            )
        ),
        preconditions = listOf(
            PreconditionRule("safe_public_url", "URL must be valid public http(s) target.") { _, args ->
                val url = (args["url"] as? String).orEmpty()
                WebBrowserAndScraperEngine.validateUrlSyntax(url).exceptionOrNull()?.message
            }
        ),
        executor = { ctx, args ->
            val res = ctx.bridge.webEngine().fetchUrl(
                rawUrl = (args["url"] as String).trim(),
                method = (args["method"] as? String) ?: "GET",
                maxBytes = (args["max_bytes"] as? Int) ?: 262_144,
                body = args["body"] as? String
            )
            mapToOutcome(res.toMap(), successDefault = "Fetched ${res.finalUrl} (HTTP ${res.statusCode})")
        }
    )

    private fun webScrape(): CapabilityDefinition = CapabilityDefinition(
        id = "web.scrape",
        summary = "Scrape structured text, headings, tables, links, and CSS-selected elements from a web page",
        description = "Headlessly fetches and parses a web page using Jsoup with optional CSS selector filtering.",
        category = "Web",
        params = listOf(
            ParamSpec("url", ParamType.STRING, "Target http:// or https:// URL", required = true),
            ParamSpec("css_selector", ParamType.STRING, "Optional CSS selector to extract", required = false),
            ParamSpec("include_links", ParamType.BOOLEAN, "Include extracted hyperlinks", required = false, defaultValue = true),
            ParamSpec("max_links", ParamType.INTEGER, "Max links to return", required = false, defaultValue = 40),
            ParamSpec("max_text_chars", ParamType.INTEGER, "Max plain text characters", required = false, defaultValue = 24_000)
        ),
        annotations = CapabilityAnnotations(
            title = "Scrape Web Page",
            readOnlyHint = true,
            destructiveHint = false,
            idempotentHint = true,
            openWorldHint = true,
            riskLevel = CapabilityRiskLevel.PERMISSION_REQUIRED,
            requiresApproval = true,
            permissionReasonTemplate = "Will scrape content and links from '{url}'",
            toolLabel = "Web Scraper"
        ),
        returns = ReturnSchema(
            description = "Structured scraped page payload",
            fields = listOf(
                ReturnFieldSpec("title", ParamType.STRING, "Document title"),
                ReturnFieldSpec("meta_description", ParamType.STRING, "Meta description"),
                ReturnFieldSpec("text", ParamType.STRING, "Extracted visible text"),
                ReturnFieldSpec("headings", ParamType.ARRAY, "Page headings", itemType = ParamType.STRING),
                ReturnFieldSpec("links", ParamType.ARRAY, "Extracted links", itemType = ParamType.OBJECT),
                ReturnFieldSpec("selector_matches", ParamType.ARRAY, "CSS selector matches", itemType = ParamType.OBJECT)
            )
        ),
        preconditions = listOf(
            PreconditionRule("safe_public_url", "URL must be valid public http(s) target.") { _, args ->
                val url = (args["url"] as? String).orEmpty()
                WebBrowserAndScraperEngine.validateUrlSyntax(url).exceptionOrNull()?.message
            }
        ),
        executor = { ctx, args ->
            val res = ctx.bridge.webEngine().scrapePage(
                rawUrl = (args["url"] as String).trim(),
                cssSelector = (args["css_selector"] as? String)?.trim()?.ifBlank { null },
                includeLinks = (args["include_links"] as? Boolean) ?: true,
                maxLinks = (args["max_links"] as? Int) ?: 40,
                maxTextChars = (args["max_text_chars"] as? Int) ?: 24_000
            )
            mapToOutcome(res.toMap(), successDefault = "Scraped '${res.title.ifBlank { res.finalUrl }}'")
        }
    )

    private fun webSearch(): CapabilityDefinition = CapabilityDefinition(
        id = "web.search",
        summary = "Search the web headlessly and return structured titles, URLs, and snippets",
        description = "Queries public web search results via DuckDuckGo HTML without leaving the workspace.",
        category = "Web",
        params = listOf(
            ParamSpec("query", ParamType.STRING, "Web search query", required = true),
            ParamSpec("max_results", ParamType.INTEGER, "Max results to return (1..20)", required = false, defaultValue = 8)
        ),
        annotations = CapabilityAnnotations(
            title = "Search the Web",
            readOnlyHint = true,
            destructiveHint = false,
            idempotentHint = true,
            openWorldHint = true,
            riskLevel = CapabilityRiskLevel.SAFE_LOCAL,
            requiresApproval = false,
            toolLabel = "Web Search"
        ),
        returns = ReturnSchema(
            description = "Structured search results list",
            fields = listOf(
                ReturnFieldSpec("query", ParamType.STRING, "Search query"),
                ReturnFieldSpec("count", ParamType.INTEGER, "Result count"),
                ReturnFieldSpec("results", ParamType.ARRAY, "Search hits", itemType = ParamType.OBJECT)
            )
        ),
        preconditions = listOf(
            PreconditionRule("query_non_blank", "Parameter 'query' must not be blank.") { _, args ->
                if ((args["query"] as? String).isNullOrBlank()) "Parameter 'query' cannot be blank." else null
            }
        ),
        executor = { ctx, args ->
            val res = ctx.bridge.webEngine().searchWeb(
                query = (args["query"] as String).trim(),
                maxResults = (args["max_results"] as? Int) ?: 8
            )
            mapToOutcome(res.toMap(), successDefault = "Found ${res.results.size} web result(s)")
        }
    )

    private fun browserControl(): CapabilityDefinition = CapabilityDefinition(
        id = "browser.control",
        summary = "Open, navigate, inspect DOM, click, fill forms, and scroll the in-app WebView browser",
        description = "Controls Luna.OsX's hardened in-app WebView browser modal programmatically.",
        category = "Web",
        params = listOf(
            ParamSpec(
                name = "action",
                type = ParamType.STRING,
                description = "Browser action",
                required = true,
                enumValues = listOf("status", "open", "close", "navigate", "back", "forward", "reload", "extract_dom", "click", "fill", "scroll")
            ),
            ParamSpec("url", ParamType.STRING, "Target http(s) URL for open/navigate", required = false),
            ParamSpec("target", ParamType.STRING, "CSS selector or visible label for click/fill", required = false),
            ParamSpec("value", ParamType.STRING, "Input value for action=fill", required = false),
            ParamSpec("scroll_y", ParamType.INTEGER, "Vertical scroll pixels for action=scroll", required = false)
        ),
        annotations = CapabilityAnnotations(
            title = "In-App Web Browser",
            readOnlyHint = false,
            destructiveHint = false,
            idempotentHint = false,
            openWorldHint = true,
            riskLevel = CapabilityRiskLevel.SAFE_LOCAL,
            requiresApproval = false,
            toolLabel = "Browser"
        ),
        returns = ReturnSchema(
            description = "Browser session state and optional DOM payload",
            fields = listOf(
                ReturnFieldSpec("is_open", ParamType.BOOLEAN, "Whether browser sheet is visible"),
                ReturnFieldSpec("url", ParamType.STRING, "Current browser URL"),
                ReturnFieldSpec("title", ParamType.STRING, "Current page title")
            )
        ),
        preconditions = listOf(
            PreconditionRule("browser_url_valid_if_provided", "URL must be public http(s) when navigating.") { _, args ->
                val url = (args["url"] as? String)?.trim()
                val act = (args["action"] as? String)?.lowercase().orEmpty()
                if ((act == "navigate" || act == "open" || act == "goto") && !url.isNullOrBlank()) {
                    val normalized = WebBrowserAndScraperEngine.normalizeBrowserInputUrl(url)
                    WebBrowserAndScraperEngine.validateUrlSyntax(normalized).exceptionOrNull()?.message
                } else null
            }
        ),
        executor = { ctx, args ->
            val act = (args["action"] as String).trim().lowercase()
            val res = ctx.bridge.browserControl(
                action = act,
                url = (args["url"] as? String)?.trim()?.ifBlank { null },
                target = (args["target"] as? String)?.trim()?.ifBlank { null },
                value = args["value"] as? String,
                scrollY = (args["scroll_y"] as? Number)?.toInt()
            )
            mapToOutcome(res, mutated = act != "status" && act != "extract_dom", successDefault = "Browser '$act' completed")
        }
    )

    private fun gitCommand(): CapabilityDefinition = CapabilityDefinition(
        id = "git.command",
        summary = "Run Git version control commands in the workspace repository",
        description = "Supports init, status, add, commit, log, diff, show, branch, checkout, switch, merge, stash, reset, tag, remote, clone, fetch, pull, and push.",
        category = "Git & GitHub",
        params = listOf(
            ParamSpec("args", ParamType.STRING, "Git subcommand and arguments (e.g. 'status', 'remote add origin owner/repo')", required = false),
            ParamSpec("subcommand", ParamType.STRING, "Optional explicit subcommand if args omitted", required = false),
            ParamSpec("args_line", ParamType.STRING, "Optional extra argument line", required = false)
        ),
        annotations = CapabilityAnnotations(
            title = "Git Command",
            readOnlyHint = false,
            destructiveHint = false,
            idempotentHint = false,
            openWorldHint = false,
            riskLevel = CapabilityRiskLevel.PERMISSION_REQUIRED,
            requiresApproval = true,
            permissionReasonTemplate = "Will run 'git {args}' on workspace repository",
            spaceHint = LumenSpace.CODE,
            toolLabel = "Git"
        ),
        returns = ReturnSchema(
            description = "Git output lines and repository state",
            fields = listOf(
                ReturnFieldSpec("branch", ParamType.STRING, "Current HEAD branch"),
                ReturnFieldSpec("output", ParamType.ARRAY, "Output lines", itemType = ParamType.STRING)
            )
        ),
        preconditions = emptyList(),
        executor = { ctx, args ->
            val rawArgs = (args["args"] as? String)?.trim().orEmpty()
            val sub = (args["subcommand"] as? String)?.trim().orEmpty()
            val extraLine = (args["args_line"] as? String)?.trim().orEmpty()
            val fullLine = when {
                rawArgs.isNotEmpty() -> if (sub.isNotEmpty() && !rawArgs.startsWith(sub)) "$sub $rawArgs" else rawArgs
                sub.isNotEmpty() -> listOf(sub, extraLine).filter { it.isNotBlank() }.joinToString(" ")
                else -> "status"
            }
            val cmd = if (fullLine.startsWith("git ")) fullLine else "git $fullLine"
            val res = ctx.bridge.executeTerminalCommand(cmd)
            mapToOutcome(res, mutated = !fullLine.startsWith("status") && !fullLine.startsWith("log"), successDefault = "$cmd completed")
        }
    )

    private fun githubStatus(): CapabilityDefinition = CapabilityDefinition(
        id = "github.status",
        summary = "Inspect GitHub authentication state and connected account metadata",
        description = "Reports whether a GitHub Personal Access Token is stored and shows the authenticated username without revealing secrets.",
        category = "Git & GitHub",
        params = emptyList(),
        annotations = CapabilityAnnotations(
            title = "GitHub Connection Status",
            readOnlyHint = true,
            destructiveHint = false,
            idempotentHint = true,
            openWorldHint = false,
            riskLevel = CapabilityRiskLevel.SAFE_LOCAL,
            requiresApproval = false,
            spaceHint = LumenSpace.CODE,
            toolLabel = "GitHub"
        ),
        returns = ReturnSchema(
            description = "Connected GitHub metadata",
            fields = listOf(
                ReturnFieldSpec("connected", ParamType.BOOLEAN, "Whether PAT is configured"),
                ReturnFieldSpec("username", ParamType.STRING, "GitHub handle")
            )
        ),
        preconditions = emptyList(),
        executor = { ctx, _ ->
            val token = ctx.bridge.getGitHubToken().orEmpty()
            if (token.isBlank()) {
                CapabilityExecutionOutcome.Success(
                    summary = "GitHub not connected (public repos still readable)",
                    data = mapOf("ok" to true, "connected" to false, "username" to "")
                )
            } else {
                val res = ctx.bridge.gitHubClient().getAuthenticatedUser(token)
                mapToOutcome(res + ("connected" to (res["ok"] == true)), successDefault = "GitHub connected")
            }
        }
    )

    private fun githubConnect(): CapabilityDefinition = CapabilityDefinition(
        id = "github.connect",
        summary = "Authenticate or disconnect a GitHub Personal Access Token (PAT)",
        description = "Verifies a GitHub PAT against GitHub's /user API and encrypts it in AndroidKeyStore, or clears saved credentials.",
        category = "Git & GitHub",
        params = listOf(
            ParamSpec("action", ParamType.STRING, "Connect or disconnect", required = false, defaultValue = "connect", enumValues = listOf("connect", "disconnect")),
            ParamSpec("token", ParamType.STRING, "GitHub PAT when action=connect", required = false)
        ),
        annotations = CapabilityAnnotations(
            title = "Connect GitHub PAT",
            readOnlyHint = false,
            destructiveHint = false,
            idempotentHint = false,
            openWorldHint = true,
            riskLevel = CapabilityRiskLevel.PERMISSION_REQUIRED,
            requiresApproval = true,
            permissionReasonTemplate = "Will {action} GitHub Personal Access Token",
            spaceHint = LumenSpace.CODE,
            toolLabel = "GitHub"
        ),
        returns = ReturnSchema(
            description = "GitHub connection result",
            fields = listOf(
                ReturnFieldSpec("connected", ParamType.BOOLEAN, "Connection flag"),
                ReturnFieldSpec("login", ParamType.STRING, "Verified login")
            )
        ),
        preconditions = listOf(
            PreconditionRule("token_required_for_connect", "Parameter 'token' is required when connecting.") { _, args ->
                val act = (args["action"] as? String ?: "connect").lowercase()
                if (act == "connect" && (args["token"] as? String).isNullOrBlank()) {
                    "Parameter 'token' is required when action=connect"
                } else null
            }
        ),
        executor = { ctx, args ->
            val act = (args["action"] as? String ?: "connect").trim().lowercase()
            if (act == "disconnect") {
                ctx.bridge.clearGitHubToken()
                CapabilityExecutionOutcome.Success(
                    summary = "Disconnected GitHub credentials",
                    data = mapOf("ok" to true, "connected" to false),
                    mutated = true
                )
            } else {
                val token = (args["token"] as String).trim()
                val verified = ctx.bridge.gitHubClient().getAuthenticatedUser(token)
                if (verified["ok"] == true) {
                    val login = (verified["login"] as? String).orEmpty()
                    ctx.bridge.saveGitHubToken(token, login)
                    mapToOutcome(verified + ("connected" to true), mutated = true, successDefault = "Connected GitHub as @$login")
                } else {
                    mapToOutcome(verified, successDefault = "GitHub auth failed")
                }
            }
        }
    )

    private fun githubRepos(): CapabilityDefinition = CapabilityDefinition(
        id = "github.repos",
        summary = "List or search GitHub repositories",
        description = "Queries GitHub REST API v3 to list user repositories or search public repositories.",
        category = "Git & GitHub",
        params = listOf(
            ParamSpec("owner", ParamType.STRING, "Optional GitHub user or org", required = false),
            ParamSpec("query", ParamType.STRING, "Optional search query", required = false),
            ParamSpec("per_page", ParamType.INTEGER, "Max repositories (1..50)", required = false, defaultValue = 20)
        ),
        annotations = CapabilityAnnotations(
            title = "List GitHub Repositories",
            readOnlyHint = true,
            destructiveHint = false,
            idempotentHint = true,
            openWorldHint = true,
            riskLevel = CapabilityRiskLevel.SAFE_LOCAL,
            requiresApproval = false,
            spaceHint = LumenSpace.CODE,
            toolLabel = "GitHub"
        ),
        returns = ReturnSchema(
            description = "List of repositories",
            fields = listOf(
                ReturnFieldSpec("count", ParamType.INTEGER, "Repo count"),
                ReturnFieldSpec("repositories", ParamType.ARRAY, "Repository summaries", itemType = ParamType.OBJECT)
            )
        ),
        preconditions = emptyList(),
        executor = { ctx, args ->
            val token = ctx.bridge.getGitHubToken()
            val query = (args["query"] as? String)?.trim().orEmpty()
            val owner = (args["owner"] as? String)?.trim()?.ifBlank { null }
            val limit = (args["per_page"] as? Int) ?: 20
            val res = if (query.isNotEmpty()) {
                ctx.bridge.gitHubClient().searchRepositories(query = query, limit = limit, token = token)
            } else {
                ctx.bridge.gitHubClient().listRepositories(owner = owner, limit = limit, token = token)
            }
            mapToOutcome(res, successDefault = "Listed ${res["count"] ?: 0} GitHub repository(ies)")
        }
    )

    private fun githubClone(): CapabilityDefinition = CapabilityDefinition(
        id = "github.clone",
        summary = "Clone a GitHub repository into the Luna.OsX workspace VFS",
        description = "Fetches repository files from GitHub into a workspace folder, sets the git origin remote, and seeds commit state.",
        category = "Git & GitHub",
        params = listOf(
            ParamSpec("repo", ParamType.STRING, "owner/repo or https://github.com/owner/repo", required = true),
            ParamSpec("branch", ParamType.STRING, "Optional branch/ref", required = false),
            ParamSpec("target_dir", ParamType.STRING, "Optional destination folder path", required = false),
            ParamSpec("max_files", ParamType.INTEGER, "Max files to materialize (1..80)", required = false, defaultValue = 40)
        ),
        annotations = CapabilityAnnotations(
            title = "Clone GitHub Repository",
            readOnlyHint = false,
            destructiveHint = false,
            idempotentHint = false,
            openWorldHint = true,
            riskLevel = CapabilityRiskLevel.PERMISSION_REQUIRED,
            requiresApproval = true,
            permissionReasonTemplate = "Will clone GitHub repository '{repo}' into workspace files",
            spaceHint = LumenSpace.CODE,
            toolLabel = "GitHub"
        ),
        returns = ReturnSchema(
            description = "Clone outcome with imported paths",
            fields = listOf(
                ReturnFieldSpec("repo", ParamType.STRING, "Repository slug"),
                ReturnFieldSpec("branch", ParamType.STRING, "Checked-out branch"),
                ReturnFieldSpec("files_cloned", ParamType.INTEGER, "Number of files written")
            )
        ),
        preconditions = listOf(
            PreconditionRule("repo_non_blank", "Parameter 'repo' cannot be blank.") { _, args ->
                if ((args["repo"] as? String).isNullOrBlank()) "Parameter 'repo' cannot be blank." else null
            }
        ),
        executor = { ctx, args ->
            val client = ctx.bridge.gitHubClient()
            val ref = client.parseRepoRef((args["repo"] as String).trim())
                ?: return@CapabilityDefinition CapabilityExecutionOutcome.Failure("INVALID_REPO", "Provide owner/repo or a GitHub URL")
            val token = ctx.bridge.getGitHubToken()
            val res = client.cloneIntoWorkspace(
                ref = ref,
                branch = (args["branch"] as? String)?.trim()?.ifBlank { null },
                targetFolder = (args["target_dir"] as? String)?.trim()?.ifBlank { null },
                maxFiles = (args["max_files"] as? Int) ?: 40,
                token = token,
                bridge = ctx.bridge
            )
            if (res["ok"] == true) {
                @Suppress("UNCHECKED_CAST")
                val tree = (res["committed_tree"] as? Map<String, String>).orEmpty()
                val branchName = (res["branch"] as? String) ?: "main"
                val curGit = ctx.bridge.currentGitState()
                val sha = com.example.data.service.GitHubApiClient.computeCommitSha("clone:${ref.fullName}:$branchName:${System.nanoTime()}")
                val commit = TerminalGitCommit(
                    sha = sha,
                    parentSha = curGit.headSha,
                    branch = branchName,
                    author = "GitHub <noreply@github.com>",
                    timestampMs = System.currentTimeMillis(),
                    message = "Clone ${ref.fullName}@$branchName",
                    files = tree
                )
                ctx.bridge.updateGitState(
                    curGit.copy(
                        initialized = true,
                        headBranch = branchName,
                        branches = curGit.branches + (branchName to sha),
                        commits = curGit.commits + (sha to commit),
                        remotes = curGit.remotes + ("origin" to ref.cloneUrl)
                    )
                )
            }
            mapToOutcome(res, mutated = true, successDefault = "Cloned ${ref.fullName}")
        }
    )

    private fun githubFile(): CapabilityDefinition = CapabilityDefinition(
        id = "github.file",
        summary = "Read tree/files or commit file updates to a GitHub repository",
        description = "Inspects repository trees/files or pushes a file commit using GitHub's Contents API.",
        category = "Git & GitHub",
        params = listOf(
            ParamSpec("action", ParamType.STRING, "Operation", required = true, enumValues = listOf("read", "commit", "tree")),
            ParamSpec("repo", ParamType.STRING, "owner/repo or GitHub URL", required = true),
            ParamSpec("path", ParamType.STRING, "File path in repo", required = false, defaultValue = ""),
            ParamSpec("branch", ParamType.STRING, "Optional branch name", required = false),
            ParamSpec("content", ParamType.STRING, "File content (or @workspace_path) when action=commit", required = false),
            ParamSpec("message", ParamType.STRING, "Commit message when action=commit", required = false)
        ),
        annotations = CapabilityAnnotations(
            title = "GitHub File Operations",
            readOnlyHint = false,
            destructiveHint = false,
            idempotentHint = false,
            openWorldHint = true,
            riskLevel = CapabilityRiskLevel.PERMISSION_REQUIRED,
            requiresApproval = true,
            permissionReasonTemplate = "Will {action} '{path}' in GitHub repo '{repo}'",
            spaceHint = LumenSpace.CODE,
            toolLabel = "GitHub"
        ),
        returns = ReturnSchema(
            description = "GitHub file or commit payload",
            fields = listOf(
                ReturnFieldSpec("repo", ParamType.STRING, "Repository slug"),
                ReturnFieldSpec("path", ParamType.STRING, "File path")
            )
        ),
        preconditions = emptyList(),
        executor = { ctx, args ->
            val act = (args["action"] as String).trim().lowercase()
            val client = ctx.bridge.gitHubClient()
            val ref = client.parseRepoRef((args["repo"] as String).trim())
                ?: return@CapabilityDefinition CapabilityExecutionOutcome.Failure("INVALID_REPO", "Invalid repository reference")
            val path = (args["path"] as? String)?.trim().orEmpty()
            val branch = (args["branch"] as? String)?.trim()?.ifBlank { null }
            val token = ctx.bridge.getGitHubToken()
            val res = when (act) {
                "tree" -> client.listRepoTree(ref, branch = branch, token = token)
                "commit" -> {
                    val rawContent = args["content"] as? String ?: ""
                    val resolvedContent = if (rawContent.startsWith("@")) {
                        val node = ctx.bridge.resolveNode(rawContent.drop(1).trim())
                        if (node != null) ctx.bridge.readNodePlainText(node) else rawContent
                    } else rawContent
                    client.commitAndPushFile(
                        ref = ref,
                        branch = branch ?: "main",
                        path = path,
                        content = resolvedContent,
                        message = (args["message"] as? String) ?: "Update $path from Luna.OsX",
                        token = token.orEmpty()
                    )
                }
                else -> client.readFile(ref, path = path, branch = branch, token = token)
            }
            mapToOutcome(res, mutated = act == "commit", successDefault = "GitHub $act on ${ref.fullName}")
        }
    )

    private fun githubIssuesPrs(): CapabilityDefinition = CapabilityDefinition(
        id = "github.issues_prs",
        summary = "List or create GitHub Issues and Pull Requests",
        description = "Interacts with GitHub Issues and Pull Requests on a repository.",
        category = "Git & GitHub",
        params = listOf(
            ParamSpec("action", ParamType.STRING, "Operation", required = true, enumValues = listOf("list_issues", "create_issue", "list_prs", "create_pr")),
            ParamSpec("repo", ParamType.STRING, "owner/repo", required = true),
            ParamSpec("state", ParamType.STRING, "Issue/PR filter state", required = false, defaultValue = "open", enumValues = listOf("open", "closed", "all")),
            ParamSpec("title", ParamType.STRING, "Title when creating issue or PR", required = false),
            ParamSpec("body", ParamType.STRING, "Body text when creating issue or PR", required = false),
            ParamSpec("head", ParamType.STRING, "Head branch when create_pr", required = false),
            ParamSpec("base", ParamType.STRING, "Base branch when create_pr", required = false, defaultValue = "main"),
            ParamSpec("per_page", ParamType.INTEGER, "Max items", required = false, defaultValue = 20)
        ),
        annotations = CapabilityAnnotations(
            title = "GitHub Issues & Pull Requests",
            readOnlyHint = false,
            destructiveHint = false,
            idempotentHint = false,
            openWorldHint = true,
            riskLevel = CapabilityRiskLevel.PERMISSION_REQUIRED,
            requiresApproval = true,
            permissionReasonTemplate = "Will {action} on GitHub repository '{repo}'",
            spaceHint = LumenSpace.CODE,
            toolLabel = "GitHub"
        ),
        returns = ReturnSchema(
            description = "Issues or pull requests result",
            fields = listOf(
                ReturnFieldSpec("repo", ParamType.STRING, "Repository slug"),
                ReturnFieldSpec("count", ParamType.INTEGER, "Returned item count")
            )
        ),
        preconditions = emptyList(),
        executor = { ctx, args ->
            val act = (args["action"] as String).trim().lowercase()
            val client = ctx.bridge.gitHubClient()
            val ref = client.parseRepoRef((args["repo"] as String).trim())
                ?: return@CapabilityDefinition CapabilityExecutionOutcome.Failure("INVALID_REPO", "Invalid repository reference")
            val state = (args["state"] as? String) ?: "open"
            val perPage = (args["per_page"] as? Int) ?: 20
            val token = ctx.bridge.getGitHubToken()
            val res = when (act) {
                "create_issue" -> client.createIssue(ref, (args["title"] as? String).orEmpty(), (args["body"] as? String).orEmpty(), token.orEmpty())
                "list_prs" -> client.listPullRequests(ref, state = state, limit = perPage, token = token)
                "create_pr" -> client.createPullRequest(
                    ref = ref,
                    title = (args["title"] as? String).orEmpty(),
                    head = (args["head"] as? String).orEmpty(),
                    base = (args["base"] as? String) ?: "main",
                    body = (args["body"] as? String).orEmpty(),
                    token = token.orEmpty()
                )
                else -> client.listIssues(ref, state = state, limit = perPage, token = token)
            }
            mapToOutcome(res, mutated = act == "create_issue" || act == "create_pr", successDefault = "GitHub $act on ${ref.fullName}")
        }
    )

    private fun terminalExec(): CapabilityDefinition = CapabilityDefinition(
        id = "terminal.exec",
        summary = "Execute a Luna.OsX terminal (lsh) command line directly",
        description = "Runs any Luna.OsX terminal command/pipeline (files, git, gh, fetch, scrape, websearch, browser, grep, edit, sandbox, js/repl) and returns exit code and output lines.",
        category = "Terminal",
        params = listOf(
            ParamSpec("command", ParamType.STRING, "Terminal command line to run", required = true)
        ),
        annotations = CapabilityAnnotations(
            title = "Run Terminal Command",
            readOnlyHint = false,
            destructiveHint = false,
            idempotentHint = false,
            openWorldHint = false,
            riskLevel = CapabilityRiskLevel.PERMISSION_REQUIRED,
            requiresApproval = true,
            permissionReasonTemplate = "Will execute terminal command '{command}'",
            spaceHint = LumenSpace.CODE,
            toolLabel = "Terminal"
        ),
        returns = ReturnSchema(
            description = "Terminal exit code and captured lines",
            fields = listOf(
                ReturnFieldSpec("exit_code", ParamType.INTEGER, "Command exit code (0 = success)"),
                ReturnFieldSpec("output", ParamType.ARRAY, "Terminal output lines", itemType = ParamType.STRING),
                ReturnFieldSpec("text", ParamType.STRING, "Combined output text")
            )
        ),
        preconditions = listOf(
            PreconditionRule("command_non_blank", "Parameter 'command' cannot be empty.") { _, args ->
                if ((args["command"] as? String).isNullOrBlank()) "Parameter 'command' cannot be empty." else null
            }
        ),
        executor = { ctx, args ->
            val cmd = (args["command"] as String).trim()
            val res = ctx.bridge.executeTerminalCommand(cmd)
            val exitCode = (res["exit_code"] as? Number)?.toInt() ?: if (res["ok"] == true) 0 else 1
            if (res["ok"] == true && exitCode == 0) {
                CapabilityExecutionOutcome.Success(
                    summary = res["summary"]?.toString() ?: "Executed terminal: ${cmd.take(48)}",
                    data = res,
                    mutated = true
                )
            } else {
                CapabilityExecutionOutcome.Failure(
                    errorCode = res["error_code"]?.toString() ?: "TERMINAL_NONZERO_EXIT",
                    message = (res["text"] as? String)?.takeIf { it.isNotBlank() }
                        ?: "Command '$cmd' failed with exit code $exitCode"
                )
            }
        }
    )

    private fun fsEditFile(): CapabilityDefinition = CapabilityDefinition(
        id = "fs.edit_file",
        summary = "Surgically edit generated or uploaded workspace files",
        description = "Modifies existing generated or /Uploaded/ workspace files via find-and-replace, line range replacement, prepend, append, or full overwrite.",
        category = "Filesystem",
        params = listOf(
            ParamSpec("path", ParamType.STRING, "Target workspace path (e.g. Uploaded/notes.md or app.kt)", required = true),
            ParamSpec("mode", ParamType.STRING, "Edit mode", required = false, defaultValue = "replace", enumValues = listOf("replace", "line_range", "prepend", "append", "overwrite")),
            ParamSpec("find", ParamType.STRING, "Text to find when mode=replace", required = false),
            ParamSpec("replace_with", ParamType.STRING, "Replacement text for replace or line_range mode", required = false),
            ParamSpec("find_text", ParamType.STRING, "Alias for 'find'", required = false),
            ParamSpec("replace_text", ParamType.STRING, "Alias for 'replace_with'", required = false),
            ParamSpec("replace_all", ParamType.BOOLEAN, "Replace all occurrences in replace mode", required = false, defaultValue = false),
            ParamSpec("start_line", ParamType.INTEGER, "1-based start line for mode=line_range", required = false),
            ParamSpec("end_line", ParamType.INTEGER, "1-based inclusive end line for mode=line_range", required = false),
            ParamSpec("content", ParamType.STRING, "New content for line_range, prepend, append, or overwrite", required = false)
        ),
        annotations = CapabilityAnnotations(
            title = "Edit Workspace File",
            readOnlyHint = false,
            destructiveHint = false,
            idempotentHint = false,
            openWorldHint = false,
            riskLevel = CapabilityRiskLevel.PERMISSION_REQUIRED,
            requiresApproval = true,
            permissionReasonTemplate = "Will edit workspace file '{path}' ({mode})",
            spaceHint = LumenSpace.CODE,
            toolLabel = "File Editor"
        ),
        returns = ReturnSchema(
            description = "Edited file metadata and byte count",
            fields = listOf(
                ReturnFieldSpec("id", ParamType.STRING, "Node ID"),
                ReturnFieldSpec("path", ParamType.STRING, "Resolved workspace path"),
                ReturnFieldSpec("bytes_written", ParamType.INTEGER, "Updated length in chars"),
                ReturnFieldSpec("mode", ParamType.STRING, "Applied edit mode")
            )
        ),
        preconditions = listOf(
            PreconditionRule("target_file_exists", "Target file must exist and not be a folder.") { ctx, args ->
                val p = (args["path"] as? String).orEmpty()
                val node = ctx.bridge.resolveNode(p)
                when {
                    node == null -> "File not found: $p"
                    node.isFolder -> "'$p' is a directory, not an editable file."
                    else -> null
                }
            }
        ),
        executor = { ctx, args ->
            val path = (args["path"] as String).trim()
            val mode = (args["mode"] as? String ?: "replace").trim().lowercase()
            val node = ctx.bridge.resolveNode(path)
                ?: return@CapabilityDefinition CapabilityExecutionOutcome.Failure("NOT_FOUND", "File not found: $path")
            val currentText = ctx.bridge.readNodePlainText(node)
            val updatedText: String = when (mode) {
                "replace" -> {
                    val find = (args["find"] as? String) ?: (args["find_text"] as? String)
                        ?: return@CapabilityDefinition CapabilityExecutionOutcome.Failure("INVALID_PARAMS", "Parameter 'find' is required for mode=replace")
                    val repl = (args["replace_with"] as? String) ?: (args["replace_text"] as? String) ?: (args["content"] as? String).orEmpty()
                    val all = (args["replace_all"] as? Boolean) ?: false
                    if (find.isEmpty() || !currentText.contains(find)) {
                        return@CapabilityDefinition CapabilityExecutionOutcome.Failure("TEXT_NOT_FOUND", "Target snippet was not found in '$path'")
                    }
                    if (all) currentText.replace(find, repl) else currentText.replaceFirst(find, repl)
                }
                "line_range" -> {
                    val lines = currentText.lines().toMutableList()
                    val startLine = (args["start_line"] as? Int) ?: 1
                    val endLine = (args["end_line"] as? Int) ?: startLine
                    if (startLine < 1 || endLine < startLine || startLine > (lines.size + 1)) {
                        return@CapabilityDefinition CapabilityExecutionOutcome.Failure("INVALID_LINE_RANGE", "Line range $startLine..$endLine out of bounds (file has ${lines.size} lines)")
                    }
                    val replStr = (args["replace_with"] as? String) ?: (args["content"] as? String) ?: (args["replace_text"] as? String).orEmpty()
                    val replacementLines = replStr.lines()
                    val zeroStart = (startLine - 1).coerceIn(0, lines.size)
                    val zeroEndExcl = endLine.coerceIn(zeroStart, lines.size)
                    val nextLines = lines.subList(0, zeroStart) + replacementLines + lines.subList(zeroEndExcl, lines.size)
                    nextLines.joinToString("\n")
                }
                "prepend" -> {
                    val chunk = (args["content"] as? String) ?: (args["replace_with"] as? String) ?: (args["replace_text"] as? String).orEmpty()
                    if (currentText.isEmpty()) chunk else "$chunk\n$currentText"
                }
                "append" -> {
                    val chunk = (args["content"] as? String) ?: (args["replace_with"] as? String) ?: (args["replace_text"] as? String).orEmpty()
                    if (currentText.isEmpty()) chunk else "$currentText\n$chunk"
                }
                "overwrite" -> {
                    (args["content"] as? String) ?: (args["replace_with"] as? String) ?: (args["replace_text"] as? String)
                        ?: return@CapabilityDefinition CapabilityExecutionOutcome.Failure("INVALID_PARAMS", "Parameter 'content' is required for mode=overwrite")
                }
                else -> return@CapabilityDefinition CapabilityExecutionOutcome.Failure("INVALID_PARAMS", "Unsupported edit mode '$mode'")
            }

            val writeRes = ctx.bridge.writeFile(
                rawPath = ctx.bridge.nodePath(node),
                contentText = updatedText,
                createIfMissing = false,
                overwrite = true,
                append = false
            )
            CapabilityExecutionOutcome.Success(
                summary = "Edited ${writeRes.path} ($mode, ${writeRes.bytesWritten} chars)",
                data = mapOf(
                    "id" to writeRes.node.id,
                    "path" to writeRes.path,
                    "mode" to mode,
                    "bytes_written" to writeRes.bytesWritten,
                    "previous_bytes" to currentText.length
                ),
                mutated = true
            )
        }
    )

    private fun screenCapture(): CapabilityDefinition = CapabilityDefinition(
        id = "screen.capture",
        summary = "Capture a visual frame and DOM/UI hierarchy snapshot of Luna.OsX when screen access is granted",
        description = "Requires explicit user consent (Screen Vision & Control enabled). Captures current window frame JPEG + UI targets + active WebView DOM.",
        category = "Screen",
        params = listOf(
            ParamSpec("include_base64", ParamType.BOOLEAN, "Include scaled JPEG base64", required = false, defaultValue = true),
            ParamSpec("max_dimension", ParamType.INTEGER, "Max scaled image dimension px", required = false, defaultValue = 720)
        ),
        annotations = CapabilityAnnotations(
            title = "Capture Screen Frame",
            readOnlyHint = true,
            destructiveHint = false,
            idempotentHint = true,
            openWorldHint = false,
            riskLevel = CapabilityRiskLevel.SAFE_LOCAL,
            requiresApproval = false,
            toolLabel = "Screen Vision"
        ),
        returns = ReturnSchema(
            description = "Captured screen telemetry and optional base64 frame",
            fields = listOf(
                ReturnFieldSpec("frame_captured", ParamType.BOOLEAN, "Whether frame bitmap was captured"),
                ReturnFieldSpec("summary", ParamType.STRING, "Screen capture summary"),
                ReturnFieldSpec("capture_width", ParamType.INTEGER, "Frame width px"),
                ReturnFieldSpec("capture_height", ParamType.INTEGER, "Frame height px")
            )
        ),
        preconditions = listOf(
            PreconditionRule("screen_access_enabled", "Explicit Screen Vision & Control consent must be enabled.") { ctx, _ ->
                if (!ctx.bridge.isScreenAccessAllowed()) {
                    "Screen access is turned off. Enable 'Screen Vision & Control' first."
                } else null
            }
        ),
        executor = { ctx, args ->
            val ctrl = ctx.bridge.screenAccessController()
                ?: return@CapabilityDefinition CapabilityExecutionOutcome.Failure("SCREEN_UNAVAILABLE", "Screen access controller not attached")
            val res = ctrl.captureScreenSnapshot(
                maxDimension = (args["max_dimension"] as? Int) ?: 720,
                includeBitmap = (args["include_base64"] as? Boolean) ?: true
            )
            mapToOutcome(res.toMap(), successDefault = res.summary.ifBlank { "Captured active screen" })
        }
    )

    private fun screenInspect(): CapabilityDefinition = CapabilityDefinition(
        id = "screen.inspect",
        summary = "Inspect live in-app UI target bounds, active space, and WebView DOM when allowed",
        description = "Requires explicit user consent. Lists registered interactive UI nodes and their bounds inside Luna.OsX.",
        category = "Screen",
        params = emptyList(),
        annotations = CapabilityAnnotations(
            title = "Inspect Screen UI",
            readOnlyHint = true,
            destructiveHint = false,
            idempotentHint = true,
            openWorldHint = false,
            riskLevel = CapabilityRiskLevel.SAFE_LOCAL,
            requiresApproval = false,
            toolLabel = "Screen Vision"
        ),
        returns = ReturnSchema(
            description = "Structured UI target list and active state",
            fields = listOf(
                ReturnFieldSpec("targets_count", ParamType.INTEGER, "Interactive target count"),
                ReturnFieldSpec("targets", ParamType.ARRAY, "Target node descriptors", itemType = ParamType.OBJECT),
                ReturnFieldSpec("summary", ParamType.STRING, "Inspection summary")
            )
        ),
        preconditions = listOf(
            PreconditionRule("screen_access_enabled", "Explicit Screen Vision & Control consent must be enabled.") { ctx, _ ->
                if (!ctx.bridge.isScreenAccessAllowed()) {
                    "Screen access is turned off. Enable 'Screen Vision & Control' first."
                } else null
            }
        ),
        executor = { ctx, _ ->
            val ctrl = ctx.bridge.screenAccessController()
                ?: return@CapabilityDefinition CapabilityExecutionOutcome.Failure("SCREEN_UNAVAILABLE", "Screen access controller not attached")
            val res = ctrl.inspectScreen()
            mapToOutcome(res, successDefault = res["summary"]?.toString() ?: "Inspected active screen")
        }
    )

    private fun screenInteract(): CapabilityDefinition = CapabilityDefinition(
        id = "screen.interact",
        summary = "Interact with live in-app UI controls, coordinates, inputs, and scroll containers when allowed",
        description = "Requires explicit Screen Vision & Control consent. Dispatches tap_target, tap_xy, type_text, scroll, or navigate_space within Luna.OsX.",
        category = "Screen",
        params = listOf(
            ParamSpec(
                name = "action",
                type = ParamType.STRING,
                description = "UI interaction action",
                required = true,
                enumValues = listOf("tap_target", "tap_xy", "type_text", "scroll", "navigate_space")
            ),
            ParamSpec("target", ParamType.STRING, "Target tag/label or space key", required = false),
            ParamSpec("target_id", ParamType.STRING, "Alias for target", required = false),
            ParamSpec("text", ParamType.STRING, "Text to enter when action=type_text", required = false),
            ParamSpec("norm_x", ParamType.NUMBER, "Normalized X coordinate (0..1) or px for tap_xy", required = false),
            ParamSpec("norm_y", ParamType.NUMBER, "Normalized Y coordinate (0..1) or px for tap_xy", required = false),
            ParamSpec("x", ParamType.NUMBER, "Alias for norm_x", required = false),
            ParamSpec("y", ParamType.NUMBER, "Alias for norm_y", required = false),
            ParamSpec("scroll_dy", ParamType.NUMBER, "Scroll offset px when action=scroll", required = false),
            ParamSpec("delta_y", ParamType.NUMBER, "Alias for scroll_dy", required = false),
            ParamSpec("space", ParamType.STRING, "Target space key when action=navigate_space", required = false)
        ),
        annotations = CapabilityAnnotations(
            title = "Interact with Screen",
            readOnlyHint = false,
            destructiveHint = false,
            idempotentHint = false,
            openWorldHint = false,
            riskLevel = CapabilityRiskLevel.PERMISSION_REQUIRED,
            requiresApproval = true,
            permissionReasonTemplate = "Will perform screen interaction '{action}' inside Luna.OsX",
            toolLabel = "Screen Control"
        ),
        returns = ReturnSchema(
            description = "Screen interaction result",
            fields = listOf(
                ReturnFieldSpec("action", ParamType.STRING, "Executed interaction"),
                ReturnFieldSpec("summary", ParamType.STRING, "Interaction summary")
            )
        ),
        preconditions = listOf(
            PreconditionRule("screen_access_enabled", "Explicit Screen Vision & Control consent must be enabled.") { ctx, _ ->
                if (!ctx.bridge.isScreenAccessAllowed()) {
                    "Screen access is turned off. Enable 'Screen Vision & Control' first."
                } else null
            }
        ),
        executor = { ctx, args ->
            val ctrl = ctx.bridge.screenAccessController()
                ?: return@CapabilityDefinition CapabilityExecutionOutcome.Failure("SCREEN_UNAVAILABLE", "Screen access controller not attached")
            val act = (args["action"] as String).trim()
            val resolvedTarget = ((args["target"] as? String)
                ?: (args["target_id"] as? String)
                ?: (args["space"] as? String))?.trim()?.ifBlank { null }
            val res = ctrl.interact(
                action = act,
                target = resolvedTarget,
                text = args["text"] as? String,
                normX = ((args["norm_x"] as? Number) ?: (args["x"] as? Number))?.toFloat(),
                normY = ((args["norm_y"] as? Number) ?: (args["y"] as? Number))?.toFloat(),
                scrollDy = ((args["scroll_dy"] as? Number) ?: (args["delta_y"] as? Number))?.toFloat()
            )
            mapToOutcome(res, mutated = true, successDefault = res["summary"]?.toString() ?: "Performed '$act'")
        }
    )

    private fun mapToOutcome(
        res: Map<String, Any?>,
        mutated: Boolean = false,
        successDefault: String
    ): CapabilityExecutionOutcome {
        return if (res["ok"] == true) {
            CapabilityExecutionOutcome.Success(
                summary = res["summary"]?.toString()?.takeIf { it.isNotBlank() } ?: successDefault,
                data = res,
                mutated = mutated
            )
        } else {
            CapabilityExecutionOutcome.Failure(
                errorCode = res["error_code"]?.toString() ?: "CAPABILITY_FAILED",
                message = res["error_message"]?.toString() ?: res["summary"]?.toString() ?: "Operation failed"
            )
        }
    }
}
