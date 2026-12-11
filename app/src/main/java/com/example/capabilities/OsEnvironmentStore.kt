package com.example.capabilities

import com.example.data.persistence.AtomicFileStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Shared Operating System environment store for Luna.OsX.
 *
 * Bridges Terminal (`env` / `export` / `unset`), `SandboxedProcessManager`,
 * `sys.status`, and persistent background workers so environment variables
 * persist across sessions and execution channels.
 */
class OsEnvironmentStore(
    private val storageDir: File? = null
) {
    private val vars = ConcurrentHashMap<String, String>(DEFAULT_ENV)
    private val _envFlow = MutableStateFlow<Map<String, String>>(DEFAULT_ENV)
    val envFlow: StateFlow<Map<String, String>> = _envFlow.asStateFlow()

    init {
        loadFromDisk()
    }

    fun snapshot(): Map<String, String> = vars.toMap().toSortedMap()

    operator fun get(key: String): String? = vars[key.trim()]

    fun set(key: String, value: String): Map<String, String> {
        val cleanKey = key.trim()
        require(cleanKey.isNotEmpty() && KEY_REGEX.matches(cleanKey)) {
            "Invalid environment variable name '$key'. Use A-Z, 0-9, and _."
        }
        vars[cleanKey] = value
        return publishAndPersist()
    }

    fun setAll(entries: Map<String, String>): Map<String, String> {
        entries.forEach { (k, v) ->
            val cleanKey = k.trim()
            if (cleanKey.isNotEmpty() && KEY_REGEX.matches(cleanKey)) {
                vars[cleanKey] = v
            }
        }
        return publishAndPersist()
    }

    fun unset(key: String): Map<String, String> {
        val cleanKey = key.trim()
        if (cleanKey !in PROTECTED_KEYS) {
            vars.remove(cleanKey)
        }
        return publishAndPersist()
    }

    /**
     * Returns environment entries safe to pass into sandboxed OS subprocesses.
     * Reserved jail variables (`HOME`, `PWD`, `TMPDIR`, `PATH`, `LD_*`, etc.) are stripped
     * so callers cannot override sandbox isolation.
     */
    fun safeSubprocessEnv(): Map<String, String> = vars.filterKeys { k ->
        k !in RESERVED_SUBPROCESS_KEYS && !k.startsWith("LD_")
    }

    private fun publishAndPersist(): Map<String, String> {
        val snap = snapshot()
        _envFlow.value = snap
        persistToDisk(snap)
        return snap
    }

    private fun loadFromDisk() {
        val dir = storageDir ?: return
        val file = File(dir, ENV_FILE)
        val raw = AtomicFileStore.readTextOrNull(file) ?: return
        runCatching {
            val obj = JSONObject(raw)
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                if (KEY_REGEX.matches(k)) {
                    vars[k] = obj.optString(k, "")
                }
            }
            _envFlow.value = snapshot()
        }
    }

    private fun persistToDisk(snap: Map<String, String>) {
        val dir = storageDir ?: return
        runCatching {
            val obj = JSONObject()
            snap.forEach { (k, v) -> obj.put(k, v) }
            AtomicFileStore.writeTextAtomic(File(dir, ENV_FILE), obj.toString(2))
        }
    }

    companion object {
        private const val ENV_FILE = "os_env.json"
        private val KEY_REGEX = Regex("""^[A-Za-z_][A-Za-z0-9_]{0,63}$""")

        val DEFAULT_ENV: Map<String, String> = linkedMapOf(
            "OS" to "Luna.OsX 3.0",
            "SHELL" to "/bin/lsh",
            "TERM" to "xterm-256color",
            "EDITOR" to "luna-code",
            "HOME" to "/",
            "RUNTIME" to "workmanager+sandbox"
        )

        private val PROTECTED_KEYS = setOf("OS", "SHELL", "HOME")

        private val RESERVED_SUBPROCESS_KEYS = setOf(
            "HOME", "PWD", "TMPDIR", "PATH", "LANG", "LC_ALL",
            "LUNA_SANDBOX", "LUNA_PID", "LUNA_SNAPSHOT_ID"
        )
    }
}
