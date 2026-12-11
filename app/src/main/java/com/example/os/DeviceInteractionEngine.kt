package com.example.os

import android.Manifest
import android.app.ActivityManager
import android.app.KeyguardManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.speech.tts.TextToSpeech
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger

data class DeviceStreamVolume(
    val stream: String,
    val level: Int,
    val max: Int,
    val pct: Int,
    val muted: Boolean
) {
    fun toMap(): Map<String, Any?> = mapOf(
        "stream" to stream,
        "level" to level,
        "max" to max,
        "pct" to pct,
        "muted" to muted
    )
}

data class DeviceStateSnapshot(
    val isInteractive: Boolean = true,
    val isKeyguardLocked: Boolean = false,
    val isAppInForeground: Boolean = false,
    val notificationsEnabled: Boolean = true,
    val ringerMode: String = "normal",
    val streams: List<DeviceStreamVolume> = emptyList(),
    val clipboardHasText: Boolean = false,
    val clipboardPreview: String = "",
    val clipboardCharCount: Int = 0,
    val ttsReady: Boolean = false,
    val notificationsPostedCount: Int = 0,
    val lastNotificationTitle: String? = null,
    val lastSpokenText: String? = null,
    val lastActionSummary: String = "Device bridge ready",
    val capturedAtMs: Long = System.currentTimeMillis()
) {
    fun toCapabilityMap(): Map<String, Any?> = mapOf(
        "is_interactive" to isInteractive,
        "is_keyguard_locked" to isKeyguardLocked,
        "is_app_in_foreground" to isAppInForeground,
        "notifications_enabled" to notificationsEnabled,
        "ringer_mode" to ringerMode,
        "streams" to streams.map { it.toMap() },
        "music_volume_pct" to (streams.firstOrNull { it.stream == "music" }?.pct ?: 0),
        "alarm_volume_pct" to (streams.firstOrNull { it.stream == "alarm" }?.pct ?: 0),
        "clipboard_has_text" to clipboardHasText,
        "clipboard_char_count" to clipboardCharCount,
        "clipboard_preview" to clipboardPreview,
        "tts_ready" to ttsReady,
        "notifications_posted_count" to notificationsPostedCount,
        "last_notification_title" to lastNotificationTitle,
        "last_spoken_text" to lastSpokenText,
        "last_action_summary" to lastActionSummary,
        "captured_at_ms" to capturedAtMs
    )
}

data class DeviceActionOutcome(
    val ok: Boolean,
    val summary: String,
    val data: Map<String, Any?> = emptyMap(),
    val errorCode: String? = null,
    val errorMessage: String? = null
)

/**
 * Play-compliant Android Host Device Interaction engine bridging:
 * - Screen & keyguard presence ([PowerManager], [KeyguardManager], [ActivityManager])
 * - Clipboard ([ClipboardManager] + [ClipData])
 * - Local user notifications & actionable intents ([NotificationManager], [NotificationCompat])
 * - Audio streams & Voice synthesis ([AudioManager], [TextToSpeech])
 * - Validated zero-permission Android [Intent] launching (with automatic notification handoff when backgrounded/locked)
 */
class DeviceInteractionEngine(context: Context) {

    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val notificationSeq = AtomicInteger(5200)

    @Volatile
    private var ttsEngine: TextToSpeech? = null
    @Volatile
    private var ttsInitialized = false
    @Volatile
    private var notificationsPosted = 0
    @Volatile
    private var lastNotificationTitle: String? = null
    @Volatile
    private var lastSpokenText: String? = null
    @Volatile
    private var lastActionSummary: String = "Device bridge ready"

    private val _stateFlow = MutableStateFlow(DeviceStateSnapshot())
    val stateFlow: StateFlow<DeviceStateSnapshot> = _stateFlow.asStateFlow()

    init {
        refreshState()
    }

    fun inspectDeviceState(): DeviceStateSnapshot = refreshState()

    fun refreshState(actionNote: String? = null): DeviceStateSnapshot {
        if (actionNote != null) lastActionSummary = actionNote

        val pm = appContext.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val km = appContext.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
        val am = appContext.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val au = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        val nm = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        val cm = appContext.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager

        val isInteractive = runCatching { pm?.isInteractive ?: true }.getOrDefault(true)
        val isKeyguardLocked = runCatching { km?.isKeyguardLocked ?: false }.getOrDefault(false)
        val inForeground = runCatching {
            val myPkg = appContext.packageName
            am?.runningAppProcesses?.any { proc ->
                proc.processName == myPkg &&
                    proc.importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND
            } ?: false
        }.getOrDefault(false)

        val notificationsEnabled = checkNotificationPermissionAndChannel(nm)

        val ringerMode = when (runCatching { au?.ringerMode }.getOrNull()) {
            AudioManager.RINGER_MODE_SILENT -> "silent"
            AudioManager.RINGER_MODE_VIBRATE -> "vibrate"
            else -> "normal"
        }

        val streams = buildStreamVolumes(au)

        val clipText = readClipboardTextSafe(cm)
        val snap = DeviceStateSnapshot(
            isInteractive = isInteractive,
            isKeyguardLocked = isKeyguardLocked,
            isAppInForeground = inForeground,
            notificationsEnabled = notificationsEnabled,
            ringerMode = ringerMode,
            streams = streams,
            clipboardHasText = !clipText.isNullOrEmpty(),
            clipboardPreview = clipText?.take(80).orEmpty(),
            clipboardCharCount = clipText?.length ?: 0,
            ttsReady = ttsInitialized,
            notificationsPostedCount = notificationsPosted,
            lastNotificationTitle = lastNotificationTitle,
            lastSpokenText = lastSpokenText,
            lastActionSummary = lastActionSummary,
            capturedAtMs = System.currentTimeMillis()
        )
        _stateFlow.value = snap
        return snap
    }

    fun readClipboard(): DeviceActionOutcome {
        val cm = appContext.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            ?: return DeviceActionOutcome(
                ok = false,
                summary = "Clipboard service unavailable",
                errorCode = "CLIPBOARD_UNAVAILABLE",
                errorMessage = "ClipboardManager is unavailable on this device."
            )
        val snapBefore = refreshState()
        val text = readClipboardTextSafe(cm)
        val blockedByBackgroundPolicy = text == null && !snapBefore.isAppInForeground && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
        return if (blockedByBackgroundPolicy) {
            refreshState("Clipboard read skipped while app backgrounded (Android 10+ privacy boundary)")
            DeviceActionOutcome(
                ok = true,
                summary = "Clipboard access restricted while app is in background (Android 10+ privacy policy); bring Luna.OsX to foreground or write clipboard directly.",
                data = mapOf(
                    "action" to "read",
                    "text" to "",
                    "char_count" to 0,
                    "background_restricted" to true
                )
            )
        } else {
            val resolved = text.orEmpty()
            refreshState("Read clipboard (${resolved.length} chars)")
            DeviceActionOutcome(
                ok = true,
                summary = if (resolved.isEmpty()) "Clipboard is empty" else "Read ${resolved.length} char(s) from clipboard",
                data = mapOf(
                    "action" to "read",
                    "text" to resolved,
                    "char_count" to resolved.length,
                    "background_restricted" to false
                )
            )
        }
    }

    fun writeClipboard(text: String, label: String = "Luna.OsX"): DeviceActionOutcome {
        val cm = appContext.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            ?: return DeviceActionOutcome(
                ok = false,
                summary = "Clipboard service unavailable",
                errorCode = "CLIPBOARD_UNAVAILABLE",
                errorMessage = "ClipboardManager is unavailable on this device."
            )
        val setResult = runCatching {
            val clip = ClipData.newPlainText(label.ifBlank { "Luna.OsX" }, text)
            if (Looper.myLooper() == Looper.getMainLooper()) {
                cm.setPrimaryClip(clip)
            } else {
                // ClipboardManager works from worker threads on modern Android, fallback to main handler if needed
                runCatching { cm.setPrimaryClip(clip) }.getOrElse {
                    mainHandler.post { runCatching { cm.setPrimaryClip(clip) } }
                }
            }
        }
        return if (setResult.isSuccess) {
            refreshState("Copied ${text.length} chars to device clipboard")
            DeviceActionOutcome(
                ok = true,
                summary = "Copied ${text.length} char(s) to device clipboard",
                data = mapOf(
                    "action" to "write",
                    "text" to text,
                    "char_count" to text.length,
                    "label" to label.ifBlank { "Luna.OsX" }
                )
            )
        } else {
            DeviceActionOutcome(
                ok = false,
                summary = "Failed to write clipboard",
                errorCode = "CLIPBOARD_WRITE_FAILED",
                errorMessage = setResult.exceptionOrNull()?.message ?: "Clipboard write failed"
            )
        }
    }

    fun postNotification(
        title: String,
        message: String,
        priority: String = "default",
        actionIntent: Intent? = null,
        actionLabel: String? = null
    ): DeviceActionOutcome {
        val nm = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            ?: return DeviceActionOutcome(
                ok = false,
                summary = "NotificationManager unavailable",
                errorCode = "NOTIFICATION_UNAVAILABLE",
                errorMessage = "Android NotificationManager unavailable."
            )
        ensureDeviceAlertChannel(nm)

        if (!hasPostNotificationsPermission()) {
            refreshState("Notification deferred (POST_NOTIFICATIONS not granted)")
            return DeviceActionOutcome(
                ok = false,
                summary = "Notification not posted: POST_NOTIFICATIONS permission not granted",
                errorCode = "NOTIFICATION_PERMISSION_DENIED",
                errorMessage = "Grant Notifications permission in Android Settings or Background toggle to display device alerts.",
                data = mapOf(
                    "posted" to false,
                    "title" to title,
                    "message" to message
                )
            )
        }

        val notifId = notificationSeq.incrementAndGet()
        val tapIntent = actionIntent ?: Intent(appContext, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val tapPending = PendingIntent.getActivity(
            appContext,
            notifId,
            tapIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val compatPriority = when (priority.lowercase()) {
            "high" -> NotificationCompat.PRIORITY_HIGH
            "low" -> NotificationCompat.PRIORITY_LOW
            else -> NotificationCompat.PRIORITY_DEFAULT
        }

        val builder = NotificationCompat.Builder(appContext, DEVICE_ALERT_CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title.ifBlank { "Luna.OsX" }.take(80))
            .setContentText(message.ifBlank { "Update ready" }.take(240))
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .setPriority(compatPriority)
            .setAutoCancel(true)
            .setContentIntent(tapPending)

        if (actionIntent != null && !actionLabel.isNullOrBlank()) {
            builder.addAction(0, actionLabel, tapPending)
        }

        val posted = runCatching {
            nm.notify(notifId, builder.build())
        }.isSuccess

        if (posted) {
            notificationsPosted++
            lastNotificationTitle = title.ifBlank { "Luna.OsX" }.take(80)
            refreshState("Posted alert: ${lastNotificationTitle}")
        }
        return DeviceActionOutcome(
            ok = posted,
            summary = if (posted) "Posted notification '$title' (#$notifId)" else "Failed to post notification",
            data = mapOf(
                "posted" to posted,
                "notification_id" to notifId,
                "channel" to DEVICE_ALERT_CHANNEL_ID,
                "title" to title,
                "message" to message
            ),
            errorCode = if (posted) null else "NOTIFICATION_POST_FAILED",
            errorMessage = if (posted) null else "NotificationManager.notify failed"
        )
    }

    fun getAudioStatus(): DeviceActionOutcome {
        val snap = refreshState("Inspected device audio state")
        return DeviceActionOutcome(
            ok = true,
            summary = "Audio: ringer=${snap.ringerMode}, media=${snap.streams.firstOrNull { it.stream == "music" }?.pct ?: 0}%, tts=${snap.ttsReady}",
            data = mapOf(
                "ringer_mode" to snap.ringerMode,
                "streams" to snap.streams.map { it.toMap() },
                "tts_ready" to snap.ttsReady
            )
        )
    }

    fun setStreamVolumePct(streamName: String, pct: Int): DeviceActionOutcome {
        val au = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            ?: return DeviceActionOutcome(
                ok = false,
                summary = "AudioManager unavailable",
                errorCode = "AUDIO_UNAVAILABLE",
                errorMessage = "AudioManager is unavailable."
            )
        val clampedPct = pct.coerceIn(0, 100)
        val (resolvedName, streamType) = resolveAudioStream(streamName)
        val maxVol = runCatching { au.getStreamMaxVolume(streamType) }.getOrDefault(15).coerceAtLeast(1)
        val targetIndex = kotlin.math.round((clampedPct / 100.0) * maxVol).toInt().coerceIn(0, maxVol)
        return try {
            au.setStreamVolume(streamType, targetIndex, 0)
            val snap = refreshState("Set $resolvedName volume to $clampedPct%")
            val actualPct = snap.streams.firstOrNull { it.stream == resolvedName }?.pct ?: clampedPct
            DeviceActionOutcome(
                ok = true,
                summary = "Set $resolvedName volume to $actualPct% ($targetIndex/$maxVol)",
                data = mapOf(
                    "stream" to resolvedName,
                    "requested_pct" to clampedPct,
                    "actual_pct" to actualPct,
                    "level" to targetIndex,
                    "max" to maxVol
                )
            )
        } catch (se: SecurityException) {
            DeviceActionOutcome(
                ok = false,
                summary = "Volume change blocked by Do Not Disturb policy",
                errorCode = "DND_POLICY_BLOCKED",
                errorMessage = se.message ?: "Device Do Not Disturb blocks modifying $resolvedName stream volume."
            )
        } catch (t: Throwable) {
            DeviceActionOutcome(
                ok = false,
                summary = "Audio adjustment failed",
                errorCode = "AUDIO_ERROR",
                errorMessage = t.message ?: t.javaClass.simpleName
            )
        }
    }

    fun speakText(text: String): DeviceActionOutcome {
        val clean = text.trim()
        if (clean.isEmpty()) {
            return DeviceActionOutcome(
                ok = false,
                summary = "Nothing to speak",
                errorCode = "EMPTY_SPEECH",
                errorMessage = "Speech text must not be blank."
            )
        }
        lastSpokenText = clean.take(240)
        val queued = runCatching {
            val existing = ttsEngine
            if (existing != null && ttsInitialized) {
                existing.speak(clean, TextToSpeech.QUEUE_ADD, null, "lumen_${System.currentTimeMillis()}")
            } else {
                mainHandler.post {
                    runCatching {
                        val engine = ttsEngine ?: TextToSpeech(appContext) { status ->
                            if (status == TextToSpeech.SUCCESS) {
                                ttsInitialized = true
                                ttsEngine?.language = Locale.getDefault()
                                ttsEngine?.speak(clean, TextToSpeech.QUEUE_ADD, null, "lumen_${System.currentTimeMillis()}")
                                refreshState("Spoke via Android TTS (${clean.length} chars)")
                            }
                        }.also { ttsEngine = it }
                        if (ttsInitialized) {
                            engine.speak(clean, TextToSpeech.QUEUE_ADD, null, "lumen_${System.currentTimeMillis()}")
                        }
                    }
                }
            }
            true
        }.getOrDefault(false)

        refreshState("Queued speech: \"${clean.take(40)}\"")
        return DeviceActionOutcome(
            ok = queued,
            summary = "Spoken prompt queued (${clean.length} chars): \"${clean.take(60)}\"",
            data = mapOf(
                "spoken" to queued,
                "text" to clean,
                "tts_ready" to ttsInitialized
            )
        )
    }

    /**
     * Lists user-launchable Android apps via Play-compliant `<queries>` `MAIN`/`LAUNCHER` filter
     * (never uses QUERY_ALL_PACKAGES). Returns pairs of `(displayLabel, packageName)`.
     */
    fun listLaunchableApps(limit: Int = 80): List<Pair<String, String>> {
        val pm = appContext.packageManager
        val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolved = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(launcherIntent, PackageManager.ResolveInfoFlags.of(0L))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(launcherIntent, 0)
        }
        return resolved
            .mapNotNull { info ->
                val pkg = info.activityInfo?.packageName ?: return@mapNotNull null
                val label = runCatching { info.loadLabel(pm).toString().trim() }.getOrDefault(pkg)
                label.ifBlank { pkg } to pkg
            }
            .distinctBy { it.second }
            .sortedBy { it.first.lowercase() }
            .take(limit)
    }

    /**
     * Validates and launches a safe zero-permission Android Intent (web browser / URL / search,
     * ACTION_DIAL, ACTION_SENDTO sms/mailto, camera, maps, clock, calculator, calendar, music,
     * share chooser, allowlisted System Settings panel, or any installed launcher app by name/package).
     * Automatically defers to a clickable notification when screen-locked or backgrounded.
     */
    fun openDeviceTarget(
        target: String,
        value: String = "",
        title: String = ""
    ): DeviceActionOutcome {
        val kind = target.trim().lowercase()
        val rawVal = value.trim()
        val intentRes = buildValidatedIntent(kind, rawVal, title.trim())
            ?: return DeviceActionOutcome(
                ok = false,
                summary = if (kind in setOf("app", "launch")) {
                    val sample = listLaunchableApps(8).joinToString(", ") { it.first }
                    "Could not find installed app '$rawVal'${if (sample.isNotBlank()) " (found: $sample)" else ""}."
                } else {
                    "Blocked unsafe or unsupported target '$target' ($rawVal)"
                },
                errorCode = if (kind in setOf("app", "launch")) "APP_NOT_FOUND" else "UNSAFE_INTENT_TARGET",
                errorMessage = if (kind in setOf("app", "launch")) {
                    "No launchable Android app matched '$rawVal'."
                } else {
                    "Target '$target' with value '$rawVal' violates the Play-compliant Intent allowlist."
                }
            )

        val snap = refreshState()
        val canLaunchDirectly = snap.isInteractive && !snap.isKeyguardLocked && snap.isAppInForeground

        if (!canLaunchDirectly) {
            val notifTitle = title.ifBlank { "Luna Ready: Open ${kind.replaceFirstChar { it.uppercase() }}" }
            val notifBody = rawVal.ifBlank { "Tap to open requested Android screen ($kind)." }
            val notifOutcome = postNotification(
                title = notifTitle,
                message = notifBody,
                priority = "high",
                actionIntent = intentRes,
                actionLabel = "Open"
            )
            refreshState("Deferred '$kind' launch to notification (screen locked or backgrounded)")
            return DeviceActionOutcome(
                ok = true,
                summary = "Deferred '$kind' action via notification (screen locked or app in background)",
                data = mapOf(
                    "target" to kind,
                    "value" to rawVal,
                    "launched" to false,
                    "deferred_via_notification" to true,
                    "notification_posted" to notifOutcome.ok
                )
            )
        }

        val launched = runCatching {
            appContext.startActivity(intentRes)
        }.isSuccess

        return if (launched) {
            refreshState("Launched Android $kind intent ($rawVal)")
            DeviceActionOutcome(
                ok = true,
                summary = "Opened Android $kind target${if (rawVal.isNotEmpty()) ": $rawVal" else ""}",
                data = mapOf(
                    "target" to kind,
                    "value" to rawVal,
                    "launched" to true,
                    "deferred_via_notification" to false
                )
            )
        } else {
            val fallback = postNotification(
                title = title.ifBlank { "Open $kind" },
                message = rawVal.ifBlank { "Tap to open Android $kind handler" },
                priority = "default",
                actionIntent = intentRes,
                actionLabel = "Open"
            )
            DeviceActionOutcome(
                ok = fallback.ok,
                summary = if (fallback.ok) "No foreground handler launched directly; delivered via notification" else "No Android activity could handle '$kind'",
                data = mapOf(
                    "target" to kind,
                    "value" to rawVal,
                    "launched" to false,
                    "deferred_via_notification" to fallback.ok
                ),
                errorCode = if (fallback.ok) null else "INTENT_NO_HANDLER",
                errorMessage = if (fallback.ok) null else "No installed Android activity handles '$kind' ($rawVal)."
            )
        }
    }

    internal fun buildValidatedIntent(kind: String, value: String, title: String): Intent? {
        val pm = appContext.packageManager
        fun Intent.withNewTask(): Intent = addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        fun resolves(intent: Intent): Boolean =
            runCatching { intent.resolveActivity(pm) != null }.getOrDefault(false)

        return when (kind) {
            "url", "browser", "web", "search" -> {
                val trimmed = value.trim()
                if (trimmed.isEmpty()) {
                    val catBrowser = Intent(Intent.ACTION_MAIN)
                        .addCategory(Intent.CATEGORY_APP_BROWSER)
                        .withNewTask()
                    if (resolves(catBrowser)) {
                        catBrowser
                    } else {
                        Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com")).withNewTask()
                    }
                } else {
                    val lowered = trimmed.lowercase()
                    if (lowered.startsWith("javascript:") || lowered.startsWith("file:") || lowered.startsWith("content:")) {
                        return null
                    }
                    val normalized = when {
                        kind == "search" -> "https://www.google.com/search?q=${Uri.encode(trimmed)}"
                        lowered.startsWith("http://") || lowered.startsWith("https://") -> trimmed
                        trimmed.contains("://") -> return null
                        trimmed.contains(":") && !trimmed.contains("/") -> return null
                        !trimmed.contains(" ") && trimmed.contains(".") -> "https://$trimmed"
                        else -> "https://www.google.com/search?q=${Uri.encode(trimmed)}"
                    }
                    val uri = runCatching { Uri.parse(normalized) }.getOrNull() ?: return null
                    val scheme = uri.scheme?.lowercase().orEmpty()
                    if (scheme != "https" && scheme != "http") return null
                    if (uri.host.isNullOrBlank()) return null
                    Intent(Intent.ACTION_VIEW, uri).withNewTask()
                }
            }
            "dial", "phone", "call", "dialer" -> {
                val cleanNum = value.filter { it.isDigit() || it in setOf('+', '-', '*', '#', ' ', ',') }.trim()
                if (cleanNum.isEmpty()) {
                    Intent(Intent.ACTION_DIAL).withNewTask()
                } else {
                    Intent(Intent.ACTION_DIAL, Uri.parse("tel:$cleanNum")).withNewTask()
                }
            }
            "sms", "message", "messages", "text" -> {
                val recipient = value.filter { it.isDigit() || it == '+' }.trim()
                if (recipient.isEmpty()) {
                    val catSms = Intent(Intent.ACTION_MAIN)
                        .addCategory(Intent.CATEGORY_APP_MESSAGING)
                        .withNewTask()
                    if (resolves(catSms)) {
                        catSms
                    } else {
                        Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:")).apply {
                            if (title.isNotBlank()) putExtra("sms_body", title)
                            withNewTask()
                        }
                    }
                } else {
                    Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:$recipient")).apply {
                        if (title.isNotBlank()) putExtra("sms_body", title)
                        withNewTask()
                    }
                }
            }
            "email", "mail_app" -> {
                if (value.contains("@")) {
                    Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:$value")).apply {
                        if (title.isNotBlank()) putExtra(Intent.EXTRA_SUBJECT, title)
                        withNewTask()
                    }
                } else {
                    val catMail = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_EMAIL).withNewTask()
                    if (resolves(catMail)) catMail else Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:")).withNewTask()
                }
            }
            "camera" -> {
                val still = Intent(android.provider.MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA).withNewTask()
                if (resolves(still)) still else Intent(android.provider.MediaStore.ACTION_IMAGE_CAPTURE).withNewTask()
            }
            "calculator" -> Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_CALCULATOR).withNewTask()
            "calendar" -> Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_CALENDAR).withNewTask()
            "contacts" -> Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_CONTACTS).withNewTask()
            "gallery", "photos" -> Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_GALLERY).withNewTask()
            "music" -> Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_MUSIC).withNewTask()
            "files" -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    Intent(Intent.ACTION_MAIN).addCategory("android.intent.category.APP_FILES").withNewTask()
                } else {
                    Intent(Intent.ACTION_GET_CONTENT).setType("*/*").withNewTask()
                }
            }
            "maps", "navigation" -> {
                if (value.isNotBlank()) {
                    Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=${Uri.encode(value)}")).withNewTask()
                } else {
                    val catMaps = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_MAPS).withNewTask()
                    if (resolves(catMaps)) catMaps else Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0")).withNewTask()
                }
            }
            "clock", "alarm" -> Intent(android.provider.AlarmClock.ACTION_SHOW_ALARMS).withNewTask()
            "share" -> {
                if (value.isBlank()) return null
                val sendIntent = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    if (title.isNotBlank()) putExtra(Intent.EXTRA_SUBJECT, title)
                    putExtra(Intent.EXTRA_TEXT, value)
                }
                Intent.createChooser(sendIntent, title.ifBlank { "Share from Luna.OsX" }).withNewTask()
            }
            "settings" -> {
                val panel = value.lowercase().ifBlank { "general" }
                val useAppNotifSettings = panel == "notifications" && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                val action = when (panel) {
                    "wifi", "wi-fi" -> Settings.ACTION_WIFI_SETTINGS
                    "bluetooth" -> Settings.ACTION_BLUETOOTH_SETTINGS
                    "sound", "audio", "volume" -> Settings.ACTION_SOUND_SETTINGS
                    "display", "brightness", "screen" -> Settings.ACTION_DISPLAY_SETTINGS
                    "battery", "power" -> Settings.ACTION_BATTERY_SAVER_SETTINGS
                    "location", "gps" -> Settings.ACTION_LOCATION_SOURCE_SETTINGS
                    "security" -> Settings.ACTION_SECURITY_SETTINGS
                    "privacy" -> Settings.ACTION_PRIVACY_SETTINGS
                    "apps", "applications" -> Settings.ACTION_APPLICATION_SETTINGS
                    "storage" -> Settings.ACTION_INTERNAL_STORAGE_SETTINGS
                    "date", "time" -> Settings.ACTION_DATE_SETTINGS
                    "network", "mobile", "cellular", "data" -> Settings.ACTION_WIRELESS_SETTINGS
                    "notifications" -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        Settings.ACTION_APP_NOTIFICATION_SETTINGS
                    } else {
                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS
                    }
                    "app_info" -> Settings.ACTION_APPLICATION_DETAILS_SETTINGS
                    "general", "all", "" -> Settings.ACTION_SETTINGS
                    else -> return null
                }
                Intent(action).apply {
                    if (useAppNotifSettings && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        putExtra(Settings.EXTRA_APP_PACKAGE, appContext.packageName)
                    } else if (action == Settings.ACTION_APPLICATION_DETAILS_SETTINGS) {
                        data = Uri.fromParts("package", appContext.packageName, null)
                    }
                    withNewTask()
                }
            }
            "app", "launch" -> resolveInstalledAppIntent(value, title)
            else -> null
        }
    }

    private fun resolveInstalledAppIntent(queryRaw: String, title: String): Intent? {
        val q = queryRaw.trim().lowercase()
        if (q.isEmpty()) return null
        val pm = appContext.packageManager

        // 1. Direct package name match if caller provided a package id
        if (q.contains('.')) {
            pm.getLaunchIntentForPackage(queryRaw.trim())?.let {
                return it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }

        // 2. Match installed launcher activities via Play-compliant <queries> MAIN/LAUNCHER filter
        val installed = listLaunchableApps(200)
        val matchedPkg = installed.firstOrNull { (label, pkg) ->
            label.equals(q, ignoreCase = true) || pkg.equals(q, ignoreCase = true)
        }?.second
            ?: installed.firstOrNull { (label, _) ->
                label.lowercase().startsWith(q) || q.startsWith(label.lowercase())
            }?.second
            ?: installed.firstOrNull { (label, pkg) ->
                label.lowercase().contains(q) || pkg.lowercase().contains(q)
            }?.second

        if (matchedPkg != null) {
            pm.getLaunchIntentForPackage(matchedPkg)?.let {
                return it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }

        // 3. System-category fallback for standard built-in phone apps
        return when {
            q in setOf("browser", "chrome", "web", "web browser", "internet", "firefox", "brave", "edge") ->
                buildValidatedIntent("browser", "", title)
            q in setOf("phone", "dialer", "phone dialer", "call") ->
                buildValidatedIntent("dial", "", title)
            q in setOf("messages", "messaging", "sms", "text") ->
                buildValidatedIntent("sms", "", title)
            q in setOf("camera", "cam") ->
                buildValidatedIntent("camera", "", title)
            q in setOf("calculator", "calc") ->
                buildValidatedIntent("calculator", "", title)
            q in setOf("calendar", "cal") ->
                buildValidatedIntent("calendar", "", title)
            q in setOf("contacts", "address book", "people") ->
                buildValidatedIntent("contacts", "", title)
            q in setOf("gallery", "photos", "google photos") ->
                buildValidatedIntent("gallery", "", title)
            q in setOf("maps", "google maps", "navigation", "gps") ->
                buildValidatedIntent("maps", "", title)
            q in setOf("music", "youtube music", "spotify", "audio") ->
                buildValidatedIntent("music", "", title)
            q in setOf("clock", "alarm", "alarms", "timer") ->
                buildValidatedIntent("clock", "", title)
            q in setOf("email", "gmail", "mail") ->
                buildValidatedIntent("email", "", title)
            q in setOf("files", "file manager", "downloads") ->
                buildValidatedIntent("files", "", title)
            q in setOf("settings", "system settings", "preferences") ->
                buildValidatedIntent("settings", "general", title)
            q in setOf("play store", "google play", "store") ->
                Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            else -> null
        }
    }

    fun shutdown() {
        runCatching {
            ttsEngine?.stop()
            ttsEngine?.shutdown()
            ttsEngine = null
            ttsInitialized = false
        }
    }

    private fun resolveAudioStream(raw: String): Pair<String, Int> = when (raw.trim().lowercase()) {
        "alarm" -> "alarm" to AudioManager.STREAM_ALARM
        "ring" -> "ring" to AudioManager.STREAM_RING
        "notification", "notif" -> "notification" to AudioManager.STREAM_NOTIFICATION
        else -> "music" to AudioManager.STREAM_MUSIC
    }

    private fun buildStreamVolumes(au: AudioManager?): List<DeviceStreamVolume> {
        if (au == null) return emptyList()
        val defs = listOf(
            "music" to AudioManager.STREAM_MUSIC,
            "alarm" to AudioManager.STREAM_ALARM,
            "ring" to AudioManager.STREAM_RING,
            "notification" to AudioManager.STREAM_NOTIFICATION
        )
        return defs.map { (name, type) ->
            val level = runCatching { au.getStreamVolume(type) }.getOrDefault(0)
            val max = runCatching { au.getStreamMaxVolume(type) }.getOrDefault(15).coerceAtLeast(1)
            val pct = kotlin.math.round((level.toDouble() / max.toDouble()) * 100.0).toInt().coerceIn(0, 100)
            val muted = runCatching { au.isStreamMute(type) }.getOrDefault(level == 0)
            DeviceStreamVolume(stream = name, level = level, max = max, pct = pct, muted = muted)
        }
    }

    private fun readClipboardTextSafe(cm: ClipboardManager?): String? {
        if (cm == null) return null
        return runCatching {
            val clip = cm.primaryClip ?: return@runCatching null
            if (clip.itemCount <= 0) return@runCatching null
            clip.getItemAt(0)?.coerceToText(appContext)?.toString()
        }.getOrNull()
    }

    private fun hasPostNotificationsPermission(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
    }

    private fun checkNotificationPermissionAndChannel(nm: NotificationManager?): Boolean {
        if (!hasPostNotificationsPermission()) return false
        return runCatching { nm?.areNotificationsEnabled() ?: true }.getOrDefault(true)
    }

    private fun ensureDeviceAlertChannel(nm: NotificationManager) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        if (nm.getNotificationChannel(DEVICE_ALERT_CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            DEVICE_ALERT_CHANNEL_ID,
            appContext.getString(R.string.device_alert_channel_name),
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = appContext.getString(R.string.device_alert_channel_desc)
            enableVibration(true)
        }
        nm.createNotificationChannel(channel)
    }

    companion object {
        const val DEVICE_ALERT_CHANNEL_ID = "luna_device_alerts"
    }
}
