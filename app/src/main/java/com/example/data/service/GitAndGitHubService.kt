package com.example.data.service

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.example.capabilities.CapabilityRuntimeBridge
import com.example.data.persistence.AtomicFileStore
import com.example.domain.TerminalGitCommit
import com.example.domain.TerminalGitStash
import com.example.domain.TerminalGitState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Encrypts user-supplied GitHub Personal Access Tokens with Android Keystore AES/GCM
 * so tokens are never written in plaintext or exposed to logs.
 */
object GitHubTokenCipher {
    private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
    private const val KEY_ALIAS = "lumen_github_token_key_v1"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val PREFIX = "ghv1:"
    private const val TAG_LENGTH_BITS = 128

    @Volatile
    private var inMemoryFallbackToken: String = ""

    fun encryptForStorage(plaintext: String): String {
        val clean = plaintext.trim()
        if (clean.isEmpty()) {
            inMemoryFallbackToken = ""
            return ""
        }
        return try {
            val key = getOrCreateKey()
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, key)
            val iv = cipher.iv
            val encrypted = cipher.doFinal(clean.toByteArray(StandardCharsets.UTF_8))
            "$PREFIX${Base64Compat.encode(iv)}:${Base64Compat.encode(encrypted)}"
        } catch (_: Exception) {
            inMemoryFallbackToken = clean
            ""
        }
    }

    fun decryptFromStorage(stored: String?): String {
        if (stored.isNullOrBlank()) return inMemoryFallbackToken
        if (!stored.startsWith(PREFIX)) return ""
        val parts = stored.removePrefix(PREFIX).split(':', limit = 2)
        if (parts.size != 2) return ""
        return try {
            val iv = Base64Compat.decode(parts[0])
            val payload = Base64Compat.decode(parts[1])
            val key = getExistingKey() ?: return ""
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_LENGTH_BITS, iv))
            String(cipher.doFinal(payload), StandardCharsets.UTF_8)
        } catch (_: Exception) {
            ""
        }
    }

    private fun getExistingKey(): SecretKey? {
        val ks = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        return ks.getKey(KEY_ALIAS, null) as? SecretKey
    }

    private fun getOrCreateKey(): SecretKey {
        getExistingKey()?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setRandomizedEncryptionRequired(true)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }
}

/**
 * Atomic persistence for workspace Git branches, commits, remotes, tags, and stashes.
 */
class TerminalGitStateStore(private val storageDir: File) {
    private val file: File
        get() = File(storageDir.apply { mkdirs() }, "git_state.json")

    fun load(): TerminalGitState? {
        val recovered = AtomicFileStore.readTextWithRecovery(file, validateJson = true)
        val raw = recovered.text ?: return null
        return runCatching { fromJson(JSONObject(raw)) }.getOrNull()
    }

    fun save(state: TerminalGitState) {
        AtomicFileStore.writeTextAtomic(file, toJson(state).toString())
    }

    companion object {
        fun toJson(state: TerminalGitState): JSONObject = JSONObject().apply {
            put("initialized", state.initialized)
            put("headBranch", state.headBranch)
            put("branches", JSONObject().apply {
                state.branches.forEach { (k, v) -> put(k, v ?: JSONObject.NULL) }
            })
            put("remotes", JSONObject().apply {
                state.remotes.forEach { (k, v) -> put(k, v) }
            })
            put("tags", JSONObject().apply {
                state.tags.forEach { (k, v) -> put(k, v) }
            })
            put("commits", JSONObject().apply {
                state.commits.forEach { (sha, c) ->
                    put(sha, JSONObject().apply {
                        put("sha", c.sha)
                        put("parentSha", c.parentSha ?: JSONObject.NULL)
                        put("secondParentSha", c.secondParentSha ?: JSONObject.NULL)
                        put("branch", c.branch)
                        put("author", c.author)
                        put("timestampMs", c.timestampMs)
                        put("message", c.message)
                        put("files", JSONObject().apply {
                            c.files.forEach { (p, txt) -> put(p, txt) }
                        })
                    })
                }
            })
            put("stashes", JSONArray().apply {
                state.stashes.forEach { s ->
                    put(JSONObject().apply {
                        put("message", s.message)
                        put("branch", s.branch)
                        put("timestampMs", s.timestampMs)
                        put("files", JSONObject().apply {
                            s.files.forEach { (p, txt) -> put(p, txt) }
                        })
                    })
                }
            })
        }

        fun fromJson(obj: JSONObject): TerminalGitState {
            val branches = linkedMapOf<String, String?>()
            obj.optJSONObject("branches")?.let { bObj ->
                bObj.keys().forEach { k ->
                    val v = bObj.optString(k, "").takeIf { !bObj.isNull(k) && it.isNotBlank() }
                    branches[k] = v
                }
            }
            if (branches.isEmpty()) branches["main"] = null

            val remotes = linkedMapOf<String, String>()
            obj.optJSONObject("remotes")?.let { rObj ->
                rObj.keys().forEach { k -> remotes[k] = rObj.optString(k, "") }
            }

            val tags = linkedMapOf<String, String>()
            obj.optJSONObject("tags")?.let { tObj ->
                tObj.keys().forEach { k -> tags[k] = tObj.optString(k, "") }
            }

            val commits = linkedMapOf<String, TerminalGitCommit>()
            obj.optJSONObject("commits")?.let { cObj ->
                cObj.keys().forEach { sha ->
                    val o = cObj.optJSONObject(sha) ?: return@forEach
                    val files = linkedMapOf<String, String>()
                    o.optJSONObject("files")?.let { fObj ->
                        fObj.keys().forEach { p -> files[p] = fObj.optString(p, "") }
                    }
                    commits[sha] = TerminalGitCommit(
                        sha = o.optString("sha", sha),
                        parentSha = o.optString("parentSha", "").takeIf { !o.isNull("parentSha") && it.isNotBlank() },
                        secondParentSha = o.optString("secondParentSha", "").takeIf { !o.isNull("secondParentSha") && it.isNotBlank() },
                        branch = o.optString("branch", "main"),
                        author = o.optString("author", "Lumen User"),
                        timestampMs = o.optLong("timestampMs", System.currentTimeMillis()),
                        message = o.optString("message", ""),
                        files = files
                    )
                }
            }

            val stashes = mutableListOf<TerminalGitStash>()
            obj.optJSONArray("stashes")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val files = linkedMapOf<String, String>()
                    o.optJSONObject("files")?.let { fObj ->
                        fObj.keys().forEach { p -> files[p] = fObj.optString(p, "") }
                    }
                    stashes += TerminalGitStash(
                        message = o.optString("message", "WIP"),
                        branch = o.optString("branch", "main"),
                        files = files,
                        timestampMs = o.optLong("timestampMs", System.currentTimeMillis())
                    )
                }
            }

            return TerminalGitState(
                initialized = obj.optBoolean("initialized", true),
                headBranch = obj.optString("headBranch", "main").ifBlank { "main" },
                branches = branches,
                commits = commits,
                staged = emptyMap(),
                stashes = stashes,
                tags = tags,
                remotes = remotes
            )
        }
    }
}

data class GitHubRepoRef(
    val owner: String,
    val repo: String
) {
    val fullName: String get() = "$owner/$repo"
    val cloneUrl: String get() = "https://github.com/$owner/$repo"
}

data class GitHubApiResponse(
    val ok: Boolean,
    val statusCode: Int,
    val body: String,
    val errorCode: String? = null,
    val errorMessage: String? = null
)

/**
 * Real GitHub REST API v3 client (`https://api.github.com`) supporting authenticated
 * and public repository exploration, cloning into the Luna workspace, file commits/pushes,
 * repo creation, issues, and pull requests.
 */
class GitHubApiClient(
    private val apiBaseUrl: String = "https://api.github.com",
    private val timeoutMs: Int = 15_000
) {

    fun parseRepoRef(raw: String): GitHubRepoRef? {
        var clean = raw.trim().removeSuffix("/")
        if (clean.isEmpty()) return null
        if (clean.startsWith("git@github.com:", ignoreCase = true)) {
            clean = clean.removePrefix("git@github.com:")
        } else if ("://" in clean) {
            val uri = runCatching { java.net.URI(clean) }.getOrNull() ?: return null
            val host = uri.host?.lowercase().orEmpty()
            if (host != "github.com" && host != "www.github.com" && host != "api.github.com") {
                // Allow localhost test endpoints cleanly only when parsing full path
                if (!clean.contains("127.0.0.1") && !clean.contains("localhost")) return null
            }
            clean = uri.path?.trim('/').orEmpty()
            if (clean.startsWith("repos/")) clean = clean.removePrefix("repos/")
        }
        clean = clean.removeSuffix(".git")
        val parts = clean.split('/').filter { it.isNotBlank() }
        if (parts.size < 2) return null
        val owner = parts[0].trim()
        val repo = parts[1].trim()
        val slugRe = Regex("""^[A-Za-z0-9._-]+$""")
        if (!slugRe.matches(owner) || !slugRe.matches(repo)) return null
        return GitHubRepoRef(owner = owner, repo = repo)
    }

    suspend fun getAuthenticatedUser(token: String): Map<String, Any?> {
        val clean = token.trim()
        if (clean.isEmpty()) {
            return mapOf(
                "ok" to false,
                "error_code" to "GITHUB_TOKEN_REQUIRED",
                "error_message" to "A GitHub Personal Access Token is required for authenticated account access."
            )
        }
        val res = request("GET", "/user", token = clean)
        if (!res.ok) return failureMap(res)
        val obj = JSONObject(res.body)
        return mapOf(
            "ok" to true,
            "login" to obj.optString("login"),
            "name" to obj.optString("name"),
            "html_url" to obj.optString("html_url"),
            "public_repos" to obj.optInt("public_repos", 0),
            "private_repos" to obj.optInt("total_private_repos", 0),
            "summary" to "Connected to GitHub as @${obj.optString("login")}"
        )
    }

    suspend fun searchRepositories(
        query: String,
        limit: Int = 10,
        token: String? = null
    ): Map<String, Any?> {
        val clean = query.trim()
        if (clean.isEmpty()) {
            return mapOf("ok" to false, "error_code" to "INVALID_QUERY", "error_message" to "Search query cannot be empty.")
        }
        val enc = URLEncoder.encode(clean, "UTF-8")
        val perPage = limit.coerceIn(1, 30)
        val res = request("GET", "/search/repositories?q=$enc&per_page=$perPage", token = token)
        if (!res.ok) return failureMap(res)
        val root = JSONObject(res.body)
        val items = root.optJSONArray("items") ?: JSONArray()
        val repos = (0 until items.length()).mapNotNull { i ->
            items.optJSONObject(i)?.let { repoToMap(it) }
        }
        return mapOf(
            "ok" to true,
            "query" to clean,
            "total_count" to root.optInt("total_count", repos.size),
            "count" to repos.size,
            "repositories" to repos,
            "summary" to "Found ${repos.size} GitHub repository match(es) for '$clean'"
        )
    }

    suspend fun listRepositories(
        owner: String? = null,
        limit: Int = 20,
        token: String? = null
    ): Map<String, Any?> {
        val perPage = limit.coerceIn(1, 50)
        val cleanOwner = owner?.trim().orEmpty()
        val path = when {
            cleanOwner.isNotEmpty() -> "/users/${URLEncoder.encode(cleanOwner, "UTF-8")}/repos?sort=updated&per_page=$perPage"
            !token.isNullOrBlank() -> "/user/repos?sort=updated&per_page=$perPage"
            else -> return mapOf(
                "ok" to false,
                "error_code" to "OWNER_OR_TOKEN_REQUIRED",
                "error_message" to "Provide an owner/username or connect your GitHub PAT to list your private & public repositories."
            )
        }
        val res = request("GET", path, token = token)
        if (!res.ok) return failureMap(res)
        val arr = JSONArray(res.body)
        val repos = (0 until arr.length()).mapNotNull { i ->
            arr.optJSONObject(i)?.let { repoToMap(it) }
        }
        return mapOf(
            "ok" to true,
            "count" to repos.size,
            "repositories" to repos,
            "summary" to "Listed ${repos.size} repository(ies)"
        )
    }

    suspend fun getRepository(ref: GitHubRepoRef, token: String? = null): Map<String, Any?> {
        val res = request("GET", "/repos/${ref.owner}/${ref.repo}", token = token)
        if (!res.ok) return failureMap(res)
        val obj = JSONObject(res.body)
        return repoToMap(obj) + mapOf(
            "ok" to true,
            "summary" to "Fetched metadata for ${obj.optString("full_name", ref.fullName)}"
        )
    }

    suspend fun readFile(
        ref: GitHubRepoRef,
        path: String,
        branch: String? = null,
        token: String? = null
    ): Map<String, Any?> {
        val cleanPath = path.trim().trimStart('/')
        if (cleanPath.isEmpty()) {
            return mapOf("ok" to false, "error_code" to "INVALID_PATH", "error_message" to "File path is required.")
        }
        val suffix = branch?.trim()?.takeIf { it.isNotEmpty() }?.let { "?ref=${URLEncoder.encode(it, "UTF-8")}" }.orEmpty()
        val res = request("GET", "/repos/${ref.owner}/${ref.repo}/contents/$cleanPath$suffix", token = token)
        if (!res.ok) return failureMap(res)
        val obj = JSONObject(res.body)
        val encoding = obj.optString("encoding", "")
        val contentRaw = obj.optString("content", "")
        val decoded = if (encoding.equals("base64", ignoreCase = true) && contentRaw.isNotBlank()) {
            String(Base64Compat.decode(contentRaw), StandardCharsets.UTF_8)
        } else {
            contentRaw
        }
        return mapOf(
            "ok" to true,
            "repo" to ref.fullName,
            "path" to obj.optString("path", cleanPath),
            "sha" to obj.optString("sha", ""),
            "size" to obj.optInt("size", decoded.length),
            "html_url" to obj.optString("html_url", ""),
            "content" to decoded,
            "summary" to "Read ${ref.fullName}/$cleanPath (${decoded.length} chars)"
        )
    }

    suspend fun listRepoTree(
        ref: GitHubRepoRef,
        branch: String? = null,
        limit: Int = 80,
        token: String? = null
    ): Map<String, Any?> {
        val targetBranch = branch?.trim()?.takeIf { it.isNotEmpty() }
            ?: run {
                val repoRes = request("GET", "/repos/${ref.owner}/${ref.repo}", token = token)
                if (!repoRes.ok) return failureMap(repoRes)
                JSONObject(repoRes.body).optString("default_branch", "main").ifBlank { "main" }
            }
        val treeRes = request(
            "GET",
            "/repos/${ref.owner}/${ref.repo}/git/trees/${URLEncoder.encode(targetBranch, "UTF-8")}?recursive=1",
            token = token
        )
        if (!treeRes.ok) return failureMap(treeRes)
        val root = JSONObject(treeRes.body)
        val tree = root.optJSONArray("tree") ?: JSONArray()
        val cap = limit.coerceIn(1, 250)
        val entries = mutableListOf<Map<String, Any?>>()
        for (i in 0 until minOf(tree.length(), cap)) {
            val o = tree.optJSONObject(i) ?: continue
            entries += mapOf(
                "path" to o.optString("path"),
                "type" to o.optString("type"),
                "size" to o.optLong("size", 0L),
                "sha" to o.optString("sha")
            )
        }
        return mapOf(
            "ok" to true,
            "repo" to ref.fullName,
            "branch" to targetBranch,
            "truncated" to (root.optBoolean("truncated", false) || tree.length() > cap),
            "count" to entries.size,
            "entries" to entries,
            "summary" to "Listed ${entries.size} tree entries in ${ref.fullName}@$targetBranch"
        )
    }

    suspend fun cloneIntoWorkspace(
        ref: GitHubRepoRef,
        branch: String? = null,
        targetFolder: String? = null,
        maxFiles: Int = 40,
        token: String? = null,
        bridge: CapabilityRuntimeBridge
    ): Map<String, Any?> {
        val repoMeta = request("GET", "/repos/${ref.owner}/${ref.repo}", token = token)
        if (!repoMeta.ok) return failureMap(repoMeta)
        val metaObj = JSONObject(repoMeta.body)
        val resolvedBranch = branch?.trim()?.takeIf { it.isNotEmpty() }
            ?: metaObj.optString("default_branch", "main").ifBlank { "main" }

        val treeMap = listRepoTree(ref, resolvedBranch, limit = 150, token = token)
        if (treeMap["ok"] != true) return treeMap

        @Suppress("UNCHECKED_CAST")
        val entries = (treeMap["entries"] as? List<Map<String, Any?>>).orEmpty()
        val blobs = entries.filter { e ->
            val type = e["type"] as? String ?: ""
            val path = e["path"] as? String ?: ""
            val size = (e["size"] as? Number)?.toLong() ?: 0L
            type == "blob" && size <= 200_000L && !isLikelyBinaryPath(path)
        }.take(maxFiles.coerceIn(1, 80))

        val folderName = targetFolder?.trim()?.trim('/')?.takeIf { it.isNotEmpty() } ?: ref.repo
        bridge.createDirectory(folderName)

        val importedPaths = mutableListOf<String>()
        val committedFiles = linkedMapOf<String, String>()
        for (blob in blobs) {
            val relPath = blob["path"] as? String ?: continue
            val fileData = readFile(ref, relPath, resolvedBranch, token)
            if (fileData["ok"] != true) continue
            val text = fileData["content"] as? String ?: continue
            val parentDir = relPath.substringBeforeLast('/', "")
            if (parentDir.isNotEmpty()) {
                val segs = parentDir.split('/').filter { it.isNotBlank() }
                var cur = folderName
                for (seg in segs) {
                    cur = "$cur/$seg"
                    bridge.createDirectory(cur)
                }
            }
            val destPath = "$folderName/$relPath"
            val written = bridge.writeFile(
                rawPath = destPath,
                contentText = text,
                createIfMissing = true,
                overwrite = true,
                append = false
            )
            importedPaths += written.path
            committedFiles[written.path] = text
        }

        return mapOf(
            "ok" to true,
            "repo" to ref.fullName,
            "branch" to resolvedBranch,
            "target_folder" to folderName,
            "clone_url" to ref.cloneUrl,
            "files_cloned" to importedPaths.size,
            "files" to importedPaths,
            "committed_tree" to committedFiles,
            "summary" to "Cloned ${ref.fullName}@$resolvedBranch (${importedPaths.size} files) into /$folderName"
        )
    }

    suspend fun commitAndPushFile(
        ref: GitHubRepoRef,
        branch: String = "main",
        path: String,
        content: String,
        message: String,
        token: String
    ): Map<String, Any?> {
        val cleanToken = token.trim()
        if (cleanToken.isEmpty()) {
            return mapOf(
                "ok" to false,
                "error_code" to "GITHUB_TOKEN_REQUIRED",
                "error_message" to "Connect a GitHub Personal Access Token before pushing commits."
            )
        }
        val cleanPath = path.trim().trimStart('/')
        if (cleanPath.isEmpty()) {
            return mapOf("ok" to false, "error_code" to "INVALID_PATH", "error_message" to "Target path is required.")
        }
        // Check whether the file already exists on the branch to supply its blob SHA
        val existing = request(
            "GET",
            "/repos/${ref.owner}/${ref.repo}/contents/$cleanPath?ref=${URLEncoder.encode(branch, "UTF-8")}",
            token = cleanToken
        )
        val existingSha = if (existing.ok) {
            runCatching { JSONObject(existing.body).optString("sha", "") }.getOrDefault("")
        } else ""

        val payload = JSONObject().apply {
            put("message", message.ifBlank { "Update $cleanPath from Luna.OsX" })
            put("content", Base64Compat.encode(content.toByteArray(StandardCharsets.UTF_8)))
            put("branch", branch)
            if (existingSha.isNotBlank()) put("sha", existingSha)
        }
        val putRes = request(
            "PUT",
            "/repos/${ref.owner}/${ref.repo}/contents/$cleanPath",
            bodyJson = payload.toString(),
            token = cleanToken
        )
        if (!putRes.ok) return failureMap(putRes)
        val out = JSONObject(putRes.body)
        val commitSha = out.optJSONObject("commit")?.optString("sha", "").orEmpty()
        val htmlUrl = out.optJSONObject("content")?.optString("html_url", "").orEmpty()
        return mapOf(
            "ok" to true,
            "repo" to ref.fullName,
            "branch" to branch,
            "path" to cleanPath,
            "commit_sha" to commitSha,
            "html_url" to htmlUrl,
            "summary" to "Committed & pushed $cleanPath to ${ref.fullName}@$branch (${commitSha.take(7)})"
        )
    }

    suspend fun createRepository(
        name: String,
        description: String = "",
        isPrivate: Boolean = false,
        token: String
    ): Map<String, Any?> {
        val cleanToken = token.trim()
        if (cleanToken.isEmpty()) {
            return mapOf(
                "ok" to false,
                "error_code" to "GITHUB_TOKEN_REQUIRED",
                "error_message" to "Connect a GitHub Personal Access Token to create a repository."
            )
        }
        val payload = JSONObject().apply {
            put("name", name.trim())
            if (description.isNotBlank()) put("description", description.trim())
            put("private", isPrivate)
            put("auto_init", true)
        }
        val res = request("POST", "/user/repos", bodyJson = payload.toString(), token = cleanToken)
        if (!res.ok) return failureMap(res)
        val obj = JSONObject(res.body)
        return repoToMap(obj) + mapOf(
            "ok" to true,
            "summary" to "Created GitHub repository ${obj.optString("full_name")}"
        )
    }

    suspend fun listIssues(
        ref: GitHubRepoRef,
        state: String = "open",
        limit: Int = 20,
        token: String? = null
    ): Map<String, Any?> {
        val perPage = limit.coerceIn(1, 50)
        val res = request(
            "GET",
            "/repos/${ref.owner}/${ref.repo}/issues?state=${URLEncoder.encode(state, "UTF-8")}&per_page=$perPage",
            token = token
        )
        if (!res.ok) return failureMap(res)
        val arr = JSONArray(res.body)
        val issues = (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            if (o.has("pull_request")) return@mapNotNull null
            mapOf(
                "number" to o.optInt("number"),
                "title" to o.optString("title"),
                "state" to o.optString("state"),
                "author" to (o.optJSONObject("user")?.optString("login") ?: ""),
                "html_url" to o.optString("html_url"),
                "body" to o.optString("body").take(500)
            )
        }
        return mapOf(
            "ok" to true,
            "repo" to ref.fullName,
            "count" to issues.size,
            "issues" to issues,
            "summary" to "Loaded ${issues.size} issue(s) from ${ref.fullName}"
        )
    }

    suspend fun createIssue(
        ref: GitHubRepoRef,
        title: String,
        body: String = "",
        token: String
    ): Map<String, Any?> {
        val cleanToken = token.trim()
        if (cleanToken.isEmpty()) {
            return mapOf("ok" to false, "error_code" to "GITHUB_TOKEN_REQUIRED", "error_message" to "Connect a GitHub PAT to create issues.")
        }
        val payload = JSONObject().apply {
            put("title", title.trim())
            if (body.isNotBlank()) put("body", body)
        }
        val res = request("POST", "/repos/${ref.owner}/${ref.repo}/issues", bodyJson = payload.toString(), token = cleanToken)
        if (!res.ok) return failureMap(res)
        val o = JSONObject(res.body)
        return mapOf(
            "ok" to true,
            "repo" to ref.fullName,
            "number" to o.optInt("number"),
            "title" to o.optString("title"),
            "html_url" to o.optString("html_url"),
            "summary" to "Created issue #${o.optInt("number")} in ${ref.fullName}"
        )
    }

    suspend fun listPullRequests(
        ref: GitHubRepoRef,
        state: String = "open",
        limit: Int = 20,
        token: String? = null
    ): Map<String, Any?> {
        val perPage = limit.coerceIn(1, 50)
        val res = request(
            "GET",
            "/repos/${ref.owner}/${ref.repo}/pulls?state=${URLEncoder.encode(state, "UTF-8")}&per_page=$perPage",
            token = token
        )
        if (!res.ok) return failureMap(res)
        val arr = JSONArray(res.body)
        val prs = (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            mapOf(
                "number" to o.optInt("number"),
                "title" to o.optString("title"),
                "state" to o.optString("state"),
                "head" to (o.optJSONObject("head")?.optString("ref") ?: ""),
                "base" to (o.optJSONObject("base")?.optString("ref") ?: ""),
                "author" to (o.optJSONObject("user")?.optString("login") ?: ""),
                "html_url" to o.optString("html_url")
            )
        }
        return mapOf(
            "ok" to true,
            "repo" to ref.fullName,
            "count" to prs.size,
            "pull_requests" to prs,
            "summary" to "Loaded ${prs.size} pull request(s) from ${ref.fullName}"
        )
    }

    suspend fun createPullRequest(
        ref: GitHubRepoRef,
        title: String,
        head: String,
        base: String = "main",
        body: String = "",
        token: String
    ): Map<String, Any?> {
        val cleanToken = token.trim()
        if (cleanToken.isEmpty()) {
            return mapOf("ok" to false, "error_code" to "GITHUB_TOKEN_REQUIRED", "error_message" to "Connect a GitHub PAT to create pull requests.")
        }
        val payload = JSONObject().apply {
            put("title", title.trim())
            put("head", head.trim())
            put("base", base.trim().ifBlank { "main" })
            if (body.isNotBlank()) put("body", body)
        }
        val res = request("POST", "/repos/${ref.owner}/${ref.repo}/pulls", bodyJson = payload.toString(), token = cleanToken)
        if (!res.ok) return failureMap(res)
        val o = JSONObject(res.body)
        return mapOf(
            "ok" to true,
            "repo" to ref.fullName,
            "number" to o.optInt("number"),
            "title" to o.optString("title"),
            "html_url" to o.optString("html_url"),
            "summary" to "Opened PR #${o.optInt("number")} in ${ref.fullName}"
        )
    }

    private suspend fun request(
        method: String,
        path: String,
        bodyJson: String? = null,
        token: String? = null
    ): GitHubApiResponse = withContext(Dispatchers.IO) {
        var conn: HttpURLConnection? = null
        try {
            val base = apiBaseUrl.trimEnd('/')
            val full = if (path.startsWith("http")) path else "$base$path"
            conn = (URL(full).openConnection() as HttpURLConnection).apply {
                requestMethod = method
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
                setRequestProperty("User-Agent", "Luna-OsX-Android/5.0")
                val cleanToken = token?.trim().orEmpty()
                if (cleanToken.isNotEmpty()) {
                    setRequestProperty("Authorization", "Bearer $cleanToken")
                }
                if (bodyJson != null) {
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json; charset=utf-8")
                }
            }
            if (bodyJson != null) {
                conn.outputStream.use { it.write(bodyJson.toByteArray(StandardCharsets.UTF_8)) }
            }
            val code = conn.responseCode
            val stream = if (code >= 400) (conn.errorStream ?: conn.inputStream) else conn.inputStream
            val body = stream?.use { input ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(8192)
                var total = 0
                while (total < 2 * 1024 * 1024) {
                    val r = input.read(buf)
                    if (r <= 0) break
                    out.write(buf, 0, r)
                    total += r
                }
                String(out.toByteArray(), StandardCharsets.UTF_8)
            }.orEmpty()
            val msg = if (code !in 200..299) {
                runCatching { JSONObject(body).optString("message") }.getOrNull().orEmpty()
                    .ifBlank { "GitHub API returned HTTP $code" }
            } else null
            GitHubApiResponse(
                ok = code in 200..299,
                statusCode = code,
                body = body,
                errorCode = if (code in 200..299) null else "GITHUB_HTTP_$code",
                errorMessage = msg
            )
        } catch (e: Exception) {
            GitHubApiResponse(
                ok = false,
                statusCode = 0,
                body = "",
                errorCode = "GITHUB_NETWORK_ERROR",
                errorMessage = e.localizedMessage ?: e.javaClass.simpleName
            )
        } finally {
            runCatching { conn?.disconnect() }
        }
    }

    private fun repoToMap(o: JSONObject): Map<String, Any?> = mapOf(
        "full_name" to o.optString("full_name"),
        "name" to o.optString("name"),
        "private" to o.optBoolean("private", false),
        "description" to o.optString("description", ""),
        "language" to o.optString("language", ""),
        "default_branch" to o.optString("default_branch", "main"),
        "stargazers_count" to o.optInt("stargazers_count", 0),
        "open_issues_count" to o.optInt("open_issues_count", 0),
        "html_url" to o.optString("html_url", ""),
        "updated_at" to o.optString("updated_at", "")
    )

    private fun failureMap(res: GitHubApiResponse): Map<String, Any?> = mapOf(
        "ok" to false,
        "status_code" to res.statusCode,
        "error_code" to (res.errorCode ?: "GITHUB_ERROR"),
        "error_message" to (res.errorMessage ?: "GitHub request failed")
    )

    private fun isLikelyBinaryPath(path: String): Boolean {
        val ext = path.substringAfterLast('.', "").lowercase()
        return ext in setOf("png", "jpg", "jpeg", "gif", "webp", "ico", "pdf", "zip", "jar", "aar", "apk", "so", "bin", "task", "mp4", "mp3", "ttf", "otf", "woff", "woff2")
    }

    companion object {
        fun computeCommitSha(seed: String): String =
            MessageDigest.getInstance("SHA-1")
                .digest(seed.toByteArray(StandardCharsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
    }
}
