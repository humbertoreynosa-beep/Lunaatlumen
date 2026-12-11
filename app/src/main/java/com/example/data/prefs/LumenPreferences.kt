package com.example.data.prefs

import android.app.ActivityManager
import android.content.Context
import android.os.PowerManager
import android.provider.Settings
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.data.model.FilesSort
import com.example.data.service.GitHubTokenCipher
import com.example.data.service.MailCredentialCipher
import com.example.data.service.MailTransportConfig
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.lumenDataStore: DataStore<Preferences> by preferencesDataStore(name = "lumen_prefs")

interface MailTransportStore {
    val mailTransportConfigFlow: Flow<MailTransportConfig>
    suspend fun getMailTransportConfigOnce(): MailTransportConfig
    suspend fun saveMailTransportConfig(config: MailTransportConfig)
    suspend fun clearMailTransportConfig()
}

data class LumenUserPrefs(
    val darkTheme: Boolean = true,
    val liteModeOverride: Boolean? = null,
    val liteMode: Boolean = false,
    val filesGrid: Boolean = true,
    val filesSort: FilesSort = FilesSort.UPDATED,
    val customLumenAddress: String = "",
    val desktopPreviewEnabled: Boolean = false,
    val screenAccessAllowed: Boolean = false,
    val githubUsername: String = "",
    val githubHasToken: Boolean = false
)

class LumenPreferences(context: Context) : MailTransportStore {
    private val dataStore = context.applicationContext.lumenDataStore

    private object Keys {
        val DARK_THEME = booleanPreferencesKey("dark_theme")
        val LITE_MODE = booleanPreferencesKey("lite_mode")
        val LITE_MODE_OVERRIDE = stringPreferencesKey("lite_mode_override")
        val FILES_GRID = booleanPreferencesKey("files_grid")
        val FILES_SORT = stringPreferencesKey("files_sort")
        val CUSTOM_LUMEN_ADDRESS = stringPreferencesKey("custom_lumen_address")
        val DESKTOP_PREVIEW = booleanPreferencesKey("desktop_preview")
        val MAIL_TRANSPORT_META = stringPreferencesKey("mail_transport_meta")
        val MAIL_TRANSPORT_SECRET_ENC = stringPreferencesKey("mail_transport_secret_enc")
        val SCREEN_ACCESS_ALLOWED = booleanPreferencesKey("screen_access_allowed")
        val GITHUB_USERNAME = stringPreferencesKey("github_username")
        val GITHUB_TOKEN_ENC = stringPreferencesKey("github_token_enc")
        val GITHUB_CONNECTED = booleanPreferencesKey("github_connected")
    }

    override val mailTransportConfigFlow: Flow<MailTransportConfig> = dataStore.data.map { p ->
        val meta = p[Keys.MAIL_TRANSPORT_META]
        val encSecret = p[Keys.MAIL_TRANSPORT_SECRET_ENC]
        val secret = MailCredentialCipher.decryptFromStorage(encSecret)
        MailTransportConfig.fromMetadataJson(meta, secret)
    }

    override suspend fun getMailTransportConfigOnce(): MailTransportConfig =
        mailTransportConfigFlow.first()

    override suspend fun saveMailTransportConfig(config: MailTransportConfig) {
        val existingSecret = if (config.secret.isBlank()) getMailTransportConfigOnce().secret else config.secret
        val normalized = config.copy(secret = existingSecret)
        val encrypted = MailCredentialCipher.encryptForStorage(normalized.secret)
        val metaJson = MailTransportConfig.toMetadataJson(normalized)
        dataStore.edit { prefs ->
            prefs[Keys.MAIL_TRANSPORT_META] = metaJson
            if (encrypted.isNotBlank()) {
                prefs[Keys.MAIL_TRANSPORT_SECRET_ENC] = encrypted
            } else {
                prefs.remove(Keys.MAIL_TRANSPORT_SECRET_ENC)
            }
        }
    }

    override suspend fun clearMailTransportConfig() {
        MailCredentialCipher.encryptForStorage("")
        dataStore.edit { prefs ->
            prefs.remove(Keys.MAIL_TRANSPORT_META)
            prefs.remove(Keys.MAIL_TRANSPORT_SECRET_ENC)
        }
    }

    val prefsFlow: Flow<LumenUserPrefs> = dataStore.data.map { p ->
        val sortKey = p[Keys.FILES_SORT] ?: FilesSort.UPDATED.key
        val override: Boolean? = when (p[Keys.LITE_MODE_OVERRIDE]) {
            "on" -> true
            "off" -> false
            else -> p[Keys.LITE_MODE]
        }
        val hasEncryptedToken = !p[Keys.GITHUB_TOKEN_ENC].isNullOrBlank()
        val hasConnectedFlag = p[Keys.GITHUB_CONNECTED] ?: false
        LumenUserPrefs(
            darkTheme = p[Keys.DARK_THEME] ?: true,
            liteModeOverride = override,
            liteMode = override ?: false,
            filesGrid = p[Keys.FILES_GRID] ?: true,
            filesSort = FilesSort.entries.firstOrNull { it.key == sortKey } ?: FilesSort.UPDATED,
            customLumenAddress = p[Keys.CUSTOM_LUMEN_ADDRESS] ?: "",
            desktopPreviewEnabled = p[Keys.DESKTOP_PREVIEW] ?: false,
            screenAccessAllowed = p[Keys.SCREEN_ACCESS_ALLOWED] ?: false,
            githubUsername = p[Keys.GITHUB_USERNAME] ?: "",
            githubHasToken = hasEncryptedToken || hasConnectedFlag
        )
    }

    suspend fun setDarkTheme(dark: Boolean) {
        dataStore.edit { it[Keys.DARK_THEME] = dark }
    }

    suspend fun setLiteMode(lite: Boolean?) {
        dataStore.edit { prefs ->
            when (lite) {
                true -> {
                    prefs[Keys.LITE_MODE_OVERRIDE] = "on"
                    prefs.remove(Keys.LITE_MODE)
                }
                false -> {
                    prefs[Keys.LITE_MODE_OVERRIDE] = "off"
                    prefs.remove(Keys.LITE_MODE)
                }
                null -> {
                    prefs.remove(Keys.LITE_MODE_OVERRIDE)
                    prefs.remove(Keys.LITE_MODE)
                }
            }
        }
    }

    suspend fun clearLiteModeOverride() = setLiteMode(null)

    suspend fun setFilesGrid(grid: Boolean) {
        dataStore.edit { it[Keys.FILES_GRID] = grid }
    }

    suspend fun setFilesSort(sort: FilesSort) {
        dataStore.edit { it[Keys.FILES_SORT] = sort.key }
    }

    suspend fun setCustomLumenAddress(address: String) {
        dataStore.edit { it[Keys.CUSTOM_LUMEN_ADDRESS] = address }
    }

    suspend fun setDesktopPreviewEnabled(enabled: Boolean) {
        dataStore.edit { it[Keys.DESKTOP_PREVIEW] = enabled }
    }

    suspend fun setScreenAccessAllowed(allowed: Boolean) {
        dataStore.edit { it[Keys.SCREEN_ACCESS_ALLOWED] = allowed }
    }

    suspend fun getGitHubTokenOnce(): String? {
        val prefs = dataStore.data.first()
        val token = GitHubTokenCipher.decryptFromStorage(prefs[Keys.GITHUB_TOKEN_ENC])
        return token.takeIf { it.isNotBlank() }
    }

    suspend fun saveGitHubCredentials(token: String, username: String = "") {
        val clean = token.trim()
        if (clean.isEmpty()) {
            clearGitHubCredentials()
            return
        }
        val encrypted = GitHubTokenCipher.encryptForStorage(clean)
        dataStore.edit { prefs ->
            prefs[Keys.GITHUB_USERNAME] = username.trim()
            prefs[Keys.GITHUB_CONNECTED] = true
            if (encrypted.isNotBlank()) {
                prefs[Keys.GITHUB_TOKEN_ENC] = encrypted
            } else {
                prefs.remove(Keys.GITHUB_TOKEN_ENC)
            }
        }
    }

    suspend fun clearGitHubCredentials() {
        GitHubTokenCipher.encryptForStorage("")
        dataStore.edit { prefs ->
            prefs.remove(Keys.GITHUB_USERNAME)
            prefs.remove(Keys.GITHUB_TOKEN_ENC)
            prefs.remove(Keys.GITHUB_CONNECTED)
        }
    }

    companion object {
        fun detectSystemLiteMode(context: Context): Boolean {
            val isLowRam = try {
                val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
                am?.isLowRamDevice == true
            } catch (_: Exception) {
                false
            }
            if (isLowRam) return true

            val isPowerSave = try {
                val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
                pm?.isPowerSaveMode == true
            } catch (_: Exception) {
                false
            }
            if (isPowerSave) return true

            val animationsDisabled = try {
                Settings.Global.getFloat(
                    context.contentResolver,
                    Settings.Global.ANIMATOR_DURATION_SCALE,
                    1f
                ) == 0f
            } catch (_: Exception) {
                false
            }
            if (animationsDisabled) return true

            val lowCores = try {
                Runtime.getRuntime().availableProcessors() <= 2
            } catch (_: Exception) {
                false
            }
            return lowCores
        }
    }
}
