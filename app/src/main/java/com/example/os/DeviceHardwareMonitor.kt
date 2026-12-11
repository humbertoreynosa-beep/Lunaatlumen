package com.example.os

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.display.DisplayManager
import android.hardware.input.InputManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.os.StatFs
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.Display
import android.view.InputDevice
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withTimeoutOrNull

data class SensorSummaryItem(
    val name: String,
    val type: Int,
    val typeLabel: String,
    val vendor: String,
    val maxRange: Float
)

data class HardwareTelemetrySnapshot(
    val batteryLevelPct: Int = -1,
    val isCharging: Boolean = false,
    val chargeSource: String = "unknown",
    val batteryTempC: Float = 0f,
    val powerSaveMode: Boolean = false,
    val thermalStatus: String = "nominal",
    val isNetworkOnline: Boolean = false,
    val networkTransport: String = "none",
    val isNetworkValidated: Boolean = false,
    val isNetworkMetered: Boolean = false,
    val downstreamKbps: Int = 0,
    val internalFreeMb: Long = 0L,
    val internalTotalMb: Long = 0L,
    val ramAvailMb: Long = 0L,
    val ramTotalMb: Long = 0L,
    val lowMemory: Boolean = false,
    val displayCount: Int = 1,
    val externalDisplayConnected: Boolean = false,
    val hardwareKeyboardAttached: Boolean = false,
    val pointerDeviceAttached: Boolean = false,
    val gameControllerAttached: Boolean = false,
    val attachedInputNames: List<String> = emptyList(),
    val sensorCount: Int = 0,
    val hasVibrator: Boolean = false,
    val sampledAtMs: Long = System.currentTimeMillis()
) {
    fun toCapabilityMap(): Map<String, Any?> = mapOf(
        "battery_pct" to batteryLevelPct,
        "charging" to isCharging,
        "charge_source" to chargeSource,
        "battery_temp_c" to batteryTempC,
        "power_save_mode" to powerSaveMode,
        "thermal_status" to thermalStatus,
        "network_online" to isNetworkOnline,
        "network_transport" to networkTransport,
        "network_validated" to isNetworkValidated,
        "network_metered" to isNetworkMetered,
        "downstream_kbps" to downstreamKbps,
        "storage_free_mb" to internalFreeMb,
        "storage_total_mb" to internalTotalMb,
        "ram_avail_mb" to ramAvailMb,
        "ram_total_mb" to ramTotalMb,
        "low_memory" to lowMemory,
        "display_count" to displayCount,
        "external_display_connected" to externalDisplayConnected,
        "hardware_keyboard" to hardwareKeyboardAttached,
        "pointer_device" to pointerDeviceAttached,
        "game_controller" to gameControllerAttached,
        "attached_inputs" to attachedInputNames,
        "sensor_count" to sensorCount,
        "has_vibrator" to hasVibrator,
        "sampled_at_ms" to sampledAtMs
    )
}

/**
 * Play-compliant real Android hardware & device monitor using only zero/install-time permissions
 * (`ACCESS_NETWORK_STATE`, `VIBRATE`) across Battery, Thermal/Power, Connectivity, Memory/Storage,
 * Displays, Input Devices, Sensors, and Haptics.
 */
class DeviceHardwareMonitor(
    context: Context
) {
    private val appContext = context.applicationContext
    private val _telemetry = MutableStateFlow(readSnapshot())
    val telemetry: StateFlow<HardwareTelemetrySnapshot> = _telemetry.asStateFlow()

    @Volatile
    private var networkCallbackRegistered = false
    private var activeCallback: ConnectivityManager.NetworkCallback? = null

    fun startMonitoring() {
        refresh()
        registerConnectivityObserver()
    }

    fun stopMonitoring() {
        val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val cb = activeCallback
        if (cm != null && cb != null && networkCallbackRegistered) {
            runCatching { cm.unregisterNetworkCallback(cb) }
        }
        networkCallbackRegistered = false
        activeCallback = null
    }

    fun refresh(): HardwareTelemetrySnapshot {
        return readSnapshot().also { _telemetry.value = it }
    }

    fun availableSensors(): List<SensorSummaryItem> {
        val sm = appContext.getSystemService(Context.SENSOR_SERVICE) as? SensorManager ?: return emptyList()
        return runCatching {
            sm.getSensorList(Sensor.TYPE_ALL).orEmpty().map { s ->
                SensorSummaryItem(
                    name = s.name ?: "Sensor",
                    type = s.type,
                    typeLabel = sensorTypeLabel(s.type),
                    vendor = s.vendor ?: "Android",
                    maxRange = s.maximumRange
                )
            }
        }.getOrDefault(emptyList())
    }

    suspend fun sampleLiveSensors(timeoutMs: Long = 350L): Map<String, List<Float>> {
        val sm = appContext.getSystemService(Context.SENSOR_SERVICE) as? SensorManager ?: return emptyMap()
        val targetTypes = listOf(
            Sensor.TYPE_ACCELEROMETER to "accelerometer",
            Sensor.TYPE_GYROSCOPE to "gyroscope",
            Sensor.TYPE_LIGHT to "ambient_light",
            Sensor.TYPE_MAGNETIC_FIELD to "magnetometer"
        )
        val readings = linkedMapOf<String, List<Float>>()
        val deferred = CompletableDeferred<Unit>()
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent?) {
                val ev = event ?: return
                val key = targetTypes.firstOrNull { it.first == ev.sensor.type }?.second ?: return
                if (!readings.containsKey(key)) {
                    readings[key] = ev.values.map { it }
                    if (readings.size >= 2 && !deferred.isCompleted) {
                        deferred.complete(Unit)
                    }
                }
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }
        var registeredAny = false
        targetTypes.forEach { (type, _) ->
            val sensor = runCatching { sm.getDefaultSensor(type) }.getOrNull()
            if (sensor != null) {
                val ok = runCatching { sm.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_UI) }.getOrDefault(false)
                if (ok) registeredAny = true
            }
        }
        if (registeredAny) {
            withTimeoutOrNull(timeoutMs.coerceIn(50L, 1_500L)) {
                deferred.await()
            }
            runCatching { sm.unregisterListener(listener) }
        }
        return readings
    }

    fun triggerHaptic(pattern: String = "tick"): Boolean {
        val vib = resolveVibrator() ?: return false
        val hasVib = runCatching { vib.hasVibrator() }.getOrDefault(false)
        if (!hasVib) return false
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val effect = when (pattern.lowercase()) {
                    "double" -> VibrationEffect.createWaveform(longArrayOf(0L, 28L, 45L, 36L), -1)
                    "confirm", "heavy" -> VibrationEffect.createOneShot(48L, VibrationEffect.DEFAULT_AMPLITUDE)
                    else -> VibrationEffect.createOneShot(20L, VibrationEffect.DEFAULT_AMPLITUDE)
                }
                vib.vibrate(effect)
            } else {
                @Suppress("DEPRECATION")
                vib.vibrate(if (pattern.lowercase() == "confirm") 48L else 22L)
            }
            true
        }.getOrDefault(false)
    }

    private fun registerConnectivityObserver() {
        if (networkCallbackRegistered) return
        val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                refresh()
            }

            override fun onLost(network: Network) {
                refresh()
            }

            override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                refresh()
            }
        }
        val req = NetworkRequest.Builder().build()
        val ok = runCatching { cm.registerNetworkCallback(req, cb) }.isSuccess
        if (ok) {
            activeCallback = cb
            networkCallbackRegistered = true
        }
    }

    private fun readSnapshot(): HardwareTelemetrySnapshot {
        val batteryIntent = runCatching {
            appContext.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        }.getOrNull()
        val bm = appContext.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager

        val rawLevel = batteryIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val rawScale = batteryIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val pctFromIntent = if (rawLevel >= 0 && rawScale > 0) (rawLevel * 100 / rawScale) else -1
        val pctFromProp = runCatching {
            bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: -1
        }.getOrDefault(-1)
        val batteryPct = when {
            pctFromIntent in 0..100 -> pctFromIntent
            pctFromProp in 0..100 -> pctFromProp
            else -> -1
        }
        val statusExtra = batteryIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val pluggedExtra = batteryIntent?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0
        val isCharging = statusExtra == BatteryManager.BATTERY_STATUS_CHARGING ||
            statusExtra == BatteryManager.BATTERY_STATUS_FULL ||
            pluggedExtra != 0
        val chargeSource = when {
            (pluggedExtra and BatteryManager.BATTERY_PLUGGED_AC) != 0 -> "ac"
            (pluggedExtra and BatteryManager.BATTERY_PLUGGED_USB) != 0 -> "usb"
            (pluggedExtra and BatteryManager.BATTERY_PLUGGED_WIRELESS) != 0 -> "wireless"
            isCharging -> "charging"
            else -> "battery"
        }
        val tempTenths = batteryIntent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0

        val pm = appContext.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val powerSave = runCatching { pm?.isPowerSaveMode ?: false }.getOrDefault(false)
        val thermalLabel = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && pm != null) {
            when (runCatching { pm.currentThermalStatus }.getOrDefault(PowerManager.THERMAL_STATUS_NONE)) {
                PowerManager.THERMAL_STATUS_NONE -> "nominal"
                PowerManager.THERMAL_STATUS_LIGHT -> "light"
                PowerManager.THERMAL_STATUS_MODERATE -> "moderate"
                PowerManager.THERMAL_STATUS_SEVERE -> "severe"
                PowerManager.THERMAL_STATUS_CRITICAL -> "critical"
                PowerManager.THERMAL_STATUS_EMERGENCY -> "emergency"
                PowerManager.THERMAL_STATUS_SHUTDOWN -> "shutdown"
                else -> "nominal"
            }
        } else "nominal"

        var netOnline = false
        var netTransport = "none"
        var netValidated = false
        var netMetered = false
        var downKbps = 0
        val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        if (cm != null) {
            runCatching {
                val active = cm.activeNetwork
                val caps = active?.let { cm.getNetworkCapabilities(it) }
                if (caps != null) {
                    netOnline = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    netValidated = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                    netMetered = !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
                    downKbps = caps.linkDownstreamBandwidthKbps
                    netTransport = when {
                        caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
                        caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "ethernet"
                        caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "cellular"
                        caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "vpn"
                        caps.hasTransport(NetworkCapabilities.TRANSPORT_BLUETOOTH) -> "bluetooth"
                        else -> "other"
                    }
                }
            }
        }

        val (freeMb, totalMb) = runCatching {
            val sf = StatFs(appContext.filesDir.absolutePath)
            (sf.availableBytes / (1024L * 1024L)) to (sf.totalBytes / (1024L * 1024L))
        }.getOrDefault(0L to 0L)

        val am = appContext.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val memInfo = ActivityManager.MemoryInfo()
        val hasMem = runCatching { am?.getMemoryInfo(memInfo); am != null }.getOrDefault(false)
        val ramAvail = if (hasMem) memInfo.availMem / (1024L * 1024L) else 0L
        val ramTotal = if (hasMem) memInfo.totalMem / (1024L * 1024L) else 0L

        val dm = appContext.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
        val displays = runCatching { dm?.displays?.toList().orEmpty() }.getOrDefault(emptyList())
        val extDisplay = displays.any { it.displayId != Display.DEFAULT_DISPLAY && it.isValid }

        val im = appContext.getSystemService(Context.INPUT_SERVICE) as? InputManager
        var hasHwKeyboard = false
        var hasPointer = false
        var hasGamepad = false
        val inputNames = mutableListOf<String>()
        if (im != null) {
            runCatching {
                for (id in im.inputDeviceIds) {
                    val dev = im.getInputDevice(id) ?: continue
                    val sources = dev.sources
                    val external = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) dev.isExternal else !dev.isVirtual
                    if (external && dev.name.isNotBlank()) {
                        inputNames += dev.name
                    }
                    if (!dev.isVirtual && dev.keyboardType == InputDevice.KEYBOARD_TYPE_ALPHABETIC) {
                        hasHwKeyboard = true
                    }
                    if ((sources and InputDevice.SOURCE_MOUSE) == InputDevice.SOURCE_MOUSE ||
                        (sources and InputDevice.SOURCE_TOUCHPAD) == InputDevice.SOURCE_TOUCHPAD
                    ) {
                        hasPointer = true
                    }
                    if ((sources and InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD ||
                        (sources and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK
                    ) {
                        hasGamepad = true
                    }
                }
            }
        }

        val sensorCount = availableSensors().size
        val hasVib = runCatching { resolveVibrator()?.hasVibrator() ?: false }.getOrDefault(false)

        return HardwareTelemetrySnapshot(
            batteryLevelPct = batteryPct,
            isCharging = isCharging,
            chargeSource = chargeSource,
            batteryTempC = tempTenths / 10f,
            powerSaveMode = powerSave,
            thermalStatus = thermalLabel,
            isNetworkOnline = netOnline,
            networkTransport = netTransport,
            isNetworkValidated = netValidated,
            isNetworkMetered = netMetered,
            downstreamKbps = downKbps,
            internalFreeMb = freeMb,
            internalTotalMb = totalMb,
            ramAvailMb = ramAvail,
            ramTotalMb = ramTotal,
            lowMemory = hasMem && memInfo.lowMemory,
            displayCount = displays.size.coerceAtLeast(1),
            externalDisplayConnected = extDisplay,
            hardwareKeyboardAttached = hasHwKeyboard,
            pointerDeviceAttached = hasPointer,
            gameControllerAttached = hasGamepad,
            attachedInputNames = inputNames.distinct().take(8),
            sensorCount = sensorCount,
            hasVibrator = hasVib,
            sampledAtMs = System.currentTimeMillis()
        )
    }

    private fun resolveVibrator(): Vibrator? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val vm = appContext.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
            vm?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            appContext.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }
    }

    private fun sensorTypeLabel(type: Int): String = when (type) {
        Sensor.TYPE_ACCELEROMETER -> "accelerometer"
        Sensor.TYPE_GYROSCOPE -> "gyroscope"
        Sensor.TYPE_LIGHT -> "light"
        Sensor.TYPE_MAGNETIC_FIELD -> "magnetometer"
        Sensor.TYPE_PROXIMITY -> "proximity"
        Sensor.TYPE_PRESSURE -> "barometer"
        Sensor.TYPE_GRAVITY -> "gravity"
        Sensor.TYPE_LINEAR_ACCELERATION -> "linear_accel"
        Sensor.TYPE_ROTATION_VECTOR -> "rotation_vector"
        Sensor.TYPE_STEP_COUNTER -> "step_counter"
        else -> "sensor_$type"
    }
}
