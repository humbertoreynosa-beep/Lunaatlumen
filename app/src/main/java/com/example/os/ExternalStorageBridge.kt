package com.example.os

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.os.storage.StorageManager
import android.provider.DocumentsContract
import com.example.capabilities.CapabilityRuntimeBridge
import com.example.data.persistence.AtomicFileStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.Locale
import kotlin.math.min

enum class ExternalDeviceKind(val wire: String, val displayLabel: String) {
    LOCAL_STORAGE("local_storage", "Phone Local Storage"),
    SAF_TREE("saf_tree", "SAF Volume / Folder"),
    USB_FLASH_DRIVE("usb_flash_drive", "USB-C Flash Drive"),
    USB_MTP_ANDROID("usb_mtp_android", "USB-C Android (MTP)")
}

data class MountedExternalDevice(
    val deviceId: String,
    val kind: ExternalDeviceKind,
    val label: String,
    val mountPath: String,
    val transport: String,
    val filesystem: String,
    val totalBytes: Long,
    val freeBytes: Long,
    val readable: Boolean,
    val writable: Boolean = false,
    val requiresGrant: Boolean = false,
    val grantAction: String = "none", // none | usb_permission | saf_local | saf_removable | saf_tree
    val detail: String = "",
    val usbDeviceId: Int? = null,
    val usbVendorId: Int? = null,
    val usbProductId: Int? = null,
    val treeUriString: String? = null
) {
    fun toCapabilityMap(): Map<String, Any?> = mapOf(
        "device_id" to deviceId,
        "kind" to kind.wire,
        "label" to label,
        "mount_path" to mountPath,
        "transport" to transport,
        "filesystem" to filesystem,
        "total_bytes" to totalBytes,
        "free_bytes" to freeBytes,
        "readable" to readable,
        "writable" to writable,
        "requires_grant" to requiresGrant,
        "grant_action" to grantAction,
        "detail" to detail,
        "usb_vendor_id" to usbVendorId,
        "usb_product_id" to usbProductId,
        "tree_uri" to treeUriString
    )
}

sealed class ExternalGrantRequest {
    data class OpenSafTree(
        val deviceId: String,
        val label: String,
        val initialIntent: Intent?
    ) : ExternalGrantRequest()

    data class UsbDevicePermission(
        val deviceId: String,
        val label: String
    ) : ExternalGrantRequest()
}

data class ExternalReadOutcome(
    val deviceId: String,
    val path: String,
    val sizeBytes: Long,
    val sha256: String,
    val isBinary: Boolean,
    val textContent: String,
    val hexPreview: String
)

data class ExternalWriteOutcome(
    val deviceId: String,
    val path: String,
    val bytesWritten: Long,
    val sha256: String,
    val appended: Boolean,
    val created: Boolean
)

private data class PersistedSafMount(
    val deviceId: String,
    val label: String,
    val uriString: String,
    val isLocalPrimary: Boolean
)

/**
 * Unified External Device & Local-Storage Mount Bridge for Luna.OsX.
 *
 * Play Creator Program Compliant (zero MANAGE_EXTERNAL_STORAGE / READ_EXTERNAL_STORAGE):
 * - USB-C Flash Drives: Direct USB Host Bulk-Only SCSI + FAT32/LFN OR Android SAF removable volumes.
 * - USB-C Android-to-Android: Live [UsbManager] + [android.mtp.MtpDevice] File Transfer reader.
 * - Phone Local Storage as External Device: Primary [android.os.storage.StorageVolume] + [StatFs] +
 *   persisted SAF DocumentTree mount (`/mnt/local`) + app external storage directory.
 */
class ExternalStorageBridge(
    context: Context,
    private val storageDir: File = File(context.applicationContext.filesDir, "luna_external_mounts"),
    private val usbBackend: UsbHostBackend = AndroidUsbHostBackend(context.applicationContext)
) {
    private val appContext = context.applicationContext
    private val storeFile = File(storageDir.apply { mkdirs() }, "saf_mounts.json")
    private val storageManager: StorageManager? = runCatching {
        appContext.getSystemService(Context.STORAGE_SERVICE) as? StorageManager
    }.getOrNull()

    private val safMounts = linkedMapOf<String, PersistedSafMount>()
    private val blockMounts = linkedMapOf<String, Pair<MountedExternalDevice, Fat32VolumeReader>>()
    private val blockDevices = linkedMapOf<String, BlockDevice>()
    private val dirMounts = linkedMapOf<String, Pair<MountedExternalDevice, File>>()

    @Volatile
    var externalWriteStageHook: ((File, ByteArray) -> Unit)? = null

    private val _devicesFlow = MutableStateFlow<List<MountedExternalDevice>>(emptyList())
    val devicesFlow: StateFlow<List<MountedExternalDevice>> = _devicesFlow.asStateFlow()

    private val _pendingGrantFlow = MutableStateFlow<ExternalGrantRequest?>(null)
    val pendingGrantFlow: StateFlow<ExternalGrantRequest?> = _pendingGrantFlow.asStateFlow()

    @Volatile
    private var usbReceiver: BroadcastReceiver? = null

    init {
        loadSafMounts()
        registerUsbBroadcastReceiver()
        refreshDevices()
    }

    fun shutdown() {
        usbReceiver?.let { recv ->
            runCatching { appContext.unregisterReceiver(recv) }
            usbReceiver = null
        }
    }

    fun consumePendingGrant() {
        _pendingGrantFlow.value = null
    }

    fun refreshDevices(): List<MountedExternalDevice> {
        val list = mutableListOf<MountedExternalDevice>()

        // 1. Phone's Local Storage mounted as External Device (/mnt/local)
        list += buildLocalStorageDevice()

        // 2. Additional persisted SAF mounts (folders, SD cards, exFAT/NTFS USB drives mounted via Android SAF)
        safMounts.values.filterNot { it.isLocalPrimary }.forEach { m ->
            val uri = runCatching { Uri.parse(m.uriString) }.getOrNull()
            val accessible = uri != null && hasPersistedTreeGrant(uri)
            val writableGrant = uri != null && hasPersistedWriteGrant(uri)
            list += MountedExternalDevice(
                deviceId = m.deviceId,
                kind = ExternalDeviceKind.SAF_TREE,
                label = m.label,
                mountPath = "/mnt/${m.deviceId}",
                transport = "Android SAF DocumentTree",
                filesystem = "SAF/VFS",
                totalBytes = 0L,
                freeBytes = 0L,
                readable = accessible,
                writable = writableGrant,
                requiresGrant = !accessible,
                grantAction = if (accessible) "none" else "saf_tree",
                detail = if (accessible) {
                    if (writableGrant) "Persisted SAF RW grant active" else "Persisted SAF read-only grant active"
                } else {
                    "Re-grant folder access via SAF picker"
                },
                treeUriString = m.uriString
            )
        }

        // 3. Removable Android StorageVolumes (OS-mounted USB flash drives / SD cards)
        runCatching {
            storageManager?.storageVolumes?.forEach { vol ->
                if (vol.isRemovable) {
                    val uuid = vol.uuid ?: vol.hashCode().toString()
                    val devId = "vol_${sanitizeId(uuid)}"
                    if (!list.any { it.deviceId == devId } && !safMounts.containsKey(devId)) {
                        val dir = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) vol.directory else null
                        val (tot, free) = statPath(dir)
                        val desc = runCatching { vol.getDescription(appContext) }.getOrNull()
                            ?: "Removable USB/SD"
                        list += MountedExternalDevice(
                            deviceId = devId,
                            kind = ExternalDeviceKind.USB_FLASH_DRIVE,
                            label = desc,
                            mountPath = "/mnt/$devId",
                            transport = "OS StorageVolume (Removable)",
                            filesystem = "OS-Mounted",
                            totalBytes = tot,
                            freeBytes = free,
                            readable = dir?.canRead() == true,
                            writable = dir?.canWrite() == true,
                            requiresGrant = dir?.canRead() != true,
                            grantAction = if (dir?.canRead() == true) "none" else "saf_removable",
                            detail = if (dir?.canRead() == true) "Direct volume access" else "Grant SAF tree access to read/write files"
                        )
                    }
                }
            }
        }

        // 4. Live USB-C Host Devices (USB Flash Drives + Android-to-Android MTP)
        runCatching {
            usbBackend.discoverDevices().forEach { dev ->
                val permitted = dev.hasPermission && usbBackend.hasPermission(dev.usbDeviceId)
                when (dev.kind) {
                    UsbTransportKind.MTP_ANDROID -> {
                        val id = "mtp_${dev.usbDeviceId}"
                        var capTotal = 0L
                        var capFree = 0L
                        var sessionLive = permitted
                        var sessionErrorDetail: String? = null
                        if (permitted) {
                            runCatching {
                                usbBackend.openMtpSession(dev.usbDeviceId).inspectCapacity()
                            }.onSuccess { caps ->
                                capTotal = caps.first
                                capFree = caps.second
                            }.onFailure { err ->
                                if (err is ExternalPermissionRevokedException) {
                                    sessionLive = false
                                    sessionErrorDetail = err.message
                                }
                            }
                        }
                        list += MountedExternalDevice(
                            deviceId = id,
                            kind = ExternalDeviceKind.USB_MTP_ANDROID,
                            label = dev.label,
                            mountPath = "/mnt/$id",
                            transport = "USB-C to USB-C MTP",
                            filesystem = "MTP/Android",
                            totalBytes = capTotal,
                            freeBytes = capFree,
                            readable = sessionLive,
                            writable = sessionLive,
                            requiresGrant = !sessionLive,
                            grantAction = if (sessionLive) "none" else "usb_permission",
                            detail = sessionErrorDetail ?: if (sessionLive) {
                                "MTP RW connected (VID:0x${dev.vendorId.toString(16)} PID:0x${dev.productId.toString(16)})"
                            } else {
                                "Grant USB permission to access connected Android phone"
                            },
                            usbDeviceId = dev.usbDeviceId,
                            usbVendorId = dev.vendorId,
                            usbProductId = dev.productId
                        )
                    }
                    UsbTransportKind.MASS_STORAGE_FLASH -> {
                        val id = "usb_${dev.usbDeviceId}"
                        list += MountedExternalDevice(
                            deviceId = id,
                            kind = ExternalDeviceKind.USB_FLASH_DRIVE,
                            label = dev.label,
                            mountPath = "/mnt/$id",
                            transport = "USB-C Mass Storage (SCSI/FAT32)",
                            filesystem = if (permitted) "FAT32/USB-BOT" else "USB Mass Storage",
                            totalBytes = 0L,
                            freeBytes = 0L,
                            readable = permitted,
                            writable = permitted,
                            requiresGrant = !permitted,
                            grantAction = if (permitted) "none" else "usb_permission",
                            detail = if (permitted) {
                                "USB Mass Storage RW ready (VID:0x${dev.vendorId.toString(16)} PID:0x${dev.productId.toString(16)})"
                            } else {
                                "Grant USB permission to mount flash drive"
                            },
                            usbDeviceId = dev.usbDeviceId,
                            usbVendorId = dev.vendorId,
                            usbProductId = dev.productId
                        )
                    }
                    else -> Unit
                }
            }
        }

        // 5. Mounted Virtual / Diagnostic Block or Directory Mounts
        blockMounts.values.forEach { (meta, _) ->
            if (list.none { it.deviceId == meta.deviceId }) {
                val connected = blockDevices[meta.deviceId]?.isConnected ?: true
                list += if (connected) {
                    meta
                } else {
                    meta.copy(
                        readable = false,
                        writable = false,
                        detail = "USB block device disconnected"
                    )
                }
            }
        }
        dirMounts.values.forEach { (meta, _) ->
            if (list.none { it.deviceId == meta.deviceId }) list += meta
        }

        _devicesFlow.value = list
        return list
    }

    private fun buildLocalStorageDevice(): MountedExternalDevice {
        val safLocal = safMounts.values.firstOrNull { it.isLocalPrimary }
        val safUri = safLocal?.let { runCatching { Uri.parse(it.uriString) }.getOrNull() }
        val safActive = safUri != null && hasPersistedTreeGrant(safUri)
        val safWritable = safUri != null && hasPersistedWriteGrant(safUri)
        val appExtWritable = runCatching { appContext.getExternalFilesDir(null)?.let { it.mkdirs(); it.canWrite() } == true }.getOrDefault(false)

        val primaryVolDir = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching { storageManager?.primaryStorageVolume?.directory }.getOrNull()
        } else null
        val statDir = primaryVolDir
            ?: runCatching { appContext.getExternalFilesDir(null) }.getOrNull()
            ?: runCatching { Environment.getExternalStorageDirectory() }.getOrNull()
            ?: appContext.filesDir
        val (total, free) = statPath(statDir)

        val detail = when {
            safActive -> "Full SAF tree mounted (${if (safWritable) "RW" else "RO"}) + AppExternal + Internal StatFs (${formatBytes(free)} free)"
            primaryVolDir?.canRead() == true -> "Direct primary storage accessible (${formatBytes(free)} free)"
            else -> "App external storage RW live (/AppExternal); mount SAF root to unlock shared Downloads/Documents RW"
        }
        return MountedExternalDevice(
            deviceId = LOCAL_DEVICE_ID,
            kind = ExternalDeviceKind.LOCAL_STORAGE,
            label = "Phone Local Storage",
            mountPath = "/mnt/$LOCAL_DEVICE_ID",
            transport = if (safActive) "Android StorageVolume + SAF" else "Android Local Storage",
            filesystem = "ext4/FUSE",
            totalBytes = total,
            freeBytes = free,
            readable = true,
            writable = safWritable || appExtWritable,
            requiresGrant = !safActive,
            grantAction = if (safActive) "none" else "saf_local",
            detail = detail,
            treeUriString = safLocal?.uriString
        )
    }

    fun registerSafTreeMount(uri: Uri, preferredId: String? = null, isLocalPrimary: Boolean = false): MountedExternalDevice {
        val rwFlags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        val rwTook = runCatching {
            appContext.contentResolver.takePersistableUriPermission(uri, rwFlags)
        }
        if (rwTook.isFailure) {
            runCatching {
                appContext.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
        }
        val docId = runCatching { DocumentsContract.getTreeDocumentId(uri) }.getOrNull() ?: uri.lastPathSegment ?: "tree"
        val cleanName = docId.substringAfterLast(':').substringAfterLast('/').ifBlank {
            if (isLocalPrimary) "Phone Local Storage" else "External Volume"
        }
        val devId = preferredId ?: if (isLocalPrimary) LOCAL_DEVICE_ID else "saf_${sanitizeId(docId).take(12)}"
        safMounts[devId] = PersistedSafMount(
            deviceId = devId,
            label = cleanName,
            uriString = uri.toString(),
            isLocalPrimary = isLocalPrimary
        )
        saveSafMounts()
        refreshDevices()
        return _devicesFlow.value.firstOrNull { it.deviceId == devId } ?: buildLocalStorageDevice()
    }

    fun unmountSafDevice(deviceId: String): Boolean {
        val removed = safMounts.remove(deviceId) ?: return false
        saveSafMounts()
        refreshDevices()
        return removed.deviceId == deviceId
    }

    fun mountVirtualFat32Device(
        deviceId: String,
        label: String,
        kind: ExternalDeviceKind,
        blockDevice: BlockDevice
    ): Result<MountedExternalDevice> = Fat32VolumeReader.mount(blockDevice).map { reader ->
        val meta = MountedExternalDevice(
            deviceId = deviceId,
            kind = kind,
            label = label,
            mountPath = "/mnt/$deviceId",
            transport = "USB-C Mass Storage (FAT32)",
            filesystem = "FAT32 (${reader.geometry.volumeLabel})",
            totalBytes = reader.geometry.totalBytes,
            freeBytes = 0L,
            readable = blockDevice.isConnected,
            writable = blockDevice.isConnected,
            detail = "FAT32 RW clusterSize=${reader.geometry.clusterSizeBytes}B"
        )
        blockDevices[deviceId] = blockDevice
        blockMounts[deviceId] = meta to reader
        refreshDevices()
        meta
    }

    fun mountVirtualDirectory(
        deviceId: String,
        label: String,
        kind: ExternalDeviceKind,
        directory: File
    ): MountedExternalDevice {
        directory.mkdirs()
        val (tot, free) = statPath(directory)
        val meta = MountedExternalDevice(
            deviceId = deviceId,
            kind = kind,
            label = label,
            mountPath = "/mnt/$deviceId",
            transport = kind.displayLabel,
            filesystem = "VFS/Dir",
            totalBytes = tot,
            freeBytes = free,
            readable = true,
            writable = directory.canWrite(),
            detail = directory.absolutePath
        )
        dirMounts[deviceId] = meta to directory
        refreshDevices()
        return meta
    }

    fun requestDeviceAccess(target: String = LOCAL_DEVICE_ID): Result<String> {
        val clean = target.trim().lowercase()
        refreshDevices()

        if (clean == "local" || clean == LOCAL_DEVICE_ID || clean == "saf_local") {
            val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                runCatching { storageManager?.primaryStorageVolume?.createOpenDocumentTreeIntent() }.getOrNull()
            } else null
            _pendingGrantFlow.value = ExternalGrantRequest.OpenSafTree(
                deviceId = LOCAL_DEVICE_ID,
                label = "Phone Local Storage",
                initialIntent = intent
            )
            return Result.success("Prompting Android Storage Access picker to mount Phone Local Storage cleanly (zero storage permissions needed).")
        }

        if (clean == "saf" || clean == "tree" || clean == "usb_saf") {
            _pendingGrantFlow.value = ExternalGrantRequest.OpenSafTree(
                deviceId = "saf_custom",
                label = "External Folder / USB Volume",
                initialIntent = null
            )
            return Result.success("Prompting Android Document Tree picker for USB/SD/Folder mount.")
        }

        val matchingDev = _devicesFlow.value.firstOrNull {
            it.deviceId.equals(clean, ignoreCase = true) ||
                (clean == "usb" && (it.kind == ExternalDeviceKind.USB_FLASH_DRIVE || it.kind == ExternalDeviceKind.USB_MTP_ANDROID)) ||
                (clean == "mtp" && it.kind == ExternalDeviceKind.USB_MTP_ANDROID)
        }
        if (matchingDev != null && matchingDev.usbDeviceId != null) {
            if (usbBackend.requestPermission(matchingDev.usbDeviceId)) {
                refreshDevices()
                _pendingGrantFlow.value = ExternalGrantRequest.UsbDevicePermission(matchingDev.deviceId, matchingDev.label)
                return Result.success("Requested Android USB Host permission for ${matchingDev.label}.")
            }
        }
        if (matchingDev != null && matchingDev.grantAction.startsWith("saf")) {
            _pendingGrantFlow.value = ExternalGrantRequest.OpenSafTree(
                deviceId = matchingDev.deviceId,
                label = matchingDev.label,
                initialIntent = null
            )
            return Result.success("Prompting SAF folder grant for ${matchingDev.label}.")
        }
        return Result.failure(IllegalArgumentException("No mountable external device matched '$target'."))
    }

    fun listFiles(deviceId: String, path: String = "/"): Result<List<ExternalFileEntry>> = runCatching {
        val cleanId = resolveDeviceId(deviceId)
        val normPath = normalizeExtPath(path)

        blockMounts[cleanId]?.let { (_, reader) ->
            return@runCatching withBlockDeviceGuard(cleanId) {
                reader.listDirectory(normPath).map { e ->
                    ExternalFileEntry(
                        path = if (normPath == "/") "/${e.name}" else "${normPath.trimEnd('/')}/${e.name}",
                        name = e.name,
                        isDirectory = e.isDirectory,
                        sizeBytes = e.sizeBytes,
                        modifiedMs = e.modifiedMs
                    )
                }
            }
        }
        dirMounts[cleanId]?.let { (_, rootDir) ->
            return@runCatching listJavaDirectory(rootDir, normPath)
        }

        if (cleanId == LOCAL_DEVICE_ID) {
            return@runCatching listLocalStorageEntries(normPath)
        }

        safMounts[cleanId]?.let { m ->
            val uri = Uri.parse(m.uriString)
            return@runCatching listSafDirectory(uri, normPath)
        }

        val liveUsb = requireLiveUsbDevice(cleanId)
        withUsbGuard {
            when (liveUsb.kind) {
                UsbTransportKind.MTP_ANDROID -> {
                    usbBackend.openMtpSession(liveUsb.usbDeviceId).listDirectory(normPath)
                }
                UsbTransportKind.MASS_STORAGE_FLASH -> {
                    usbBackend.openMassStorageBlockDevice(liveUsb.usbDeviceId).use { scsi ->
                        val fat = Fat32VolumeReader.mount(scsi).getOrThrow()
                        fat.listDirectory(normPath).map { e ->
                            ExternalFileEntry(
                                path = if (normPath == "/") "/${e.name}" else "${normPath.trimEnd('/')}/${e.name}",
                                name = e.name,
                                isDirectory = e.isDirectory,
                                sizeBytes = e.sizeBytes,
                                modifiedMs = e.modifiedMs
                            )
                        }
                    }
                }
                else -> emptyList()
            }
        }
    }

    fun readFile(
        deviceId: String,
        path: String,
        maxBytes: Int = 512 * 1024
    ): Result<ExternalReadOutcome> = runCatching {
        val cleanId = resolveDeviceId(deviceId)
        val normPath = normalizeExtPath(path)
        val bytes = readRawBytes(cleanId, normPath, maxBytes)
        val sha = sha256Hex(bytes)
        val binary = looksBinary(bytes)
        val text = if (binary) "" else String(bytes, Charsets.UTF_8)
        val hexPreview = formatHexDump(bytes, maxLines = 16)
        ExternalReadOutcome(
            deviceId = cleanId,
            path = normPath,
            sizeBytes = bytes.size.toLong(),
            sha256 = sha,
            isBinary = binary,
            textContent = text,
            hexPreview = hexPreview
        )
    }

    fun findFiles(deviceId: String, glob: String = "*", startPath: String = "/", maxResults: Int = 80): Result<List<ExternalFileEntry>> =
        runCatching {
            val regex = globToRegex(glob.ifBlank { "*" })
            val out = mutableListOf<ExternalFileEntry>()
            val queue = ArrayDeque<String>()
            queue.add(normalizeExtPath(startPath))
            var visitedDirs = 0
            while (queue.isNotEmpty() && out.size < maxResults && visitedDirs++ < 64) {
                val dir = queue.removeFirst()
                val entries = listFiles(deviceId, dir).getOrElse { continue }
                for (e in entries) {
                    if (regex.matches(e.name)) {
                        out += e
                        if (out.size >= maxResults) break
                    }
                    if (e.isDirectory) queue.add(e.path)
                }
            }
            out
        }

    suspend fun importFileToWorkspace(
        deviceId: String,
        extPath: String,
        workspaceDest: String?,
        bridge: CapabilityRuntimeBridge
    ): Result<Map<String, Any?>> {
        val readRes = readFile(deviceId, extPath, maxBytes = 1024 * 1024).getOrElse {
            return Result.failure(it)
        }
        if (readRes.isBinary) {
            val summary = "Binary file imported metadata from $deviceId:$extPath\n" +
                "size=${readRes.sizeBytes}B\nsha256=${readRes.sha256}\n\n${readRes.hexPreview}"
            val name = extPath.substringAfterLast('/').ifBlank { "binary_dump.txt" } + ".hexdump.txt"
            val dest = workspaceDest?.trim()?.ifBlank { null } ?: name
            val outcome = bridge.writeFile(dest, summary, createIfMissing = true, overwrite = true, append = false)
            return Result.success(
                mapOf(
                    "device_id" to readRes.deviceId,
                    "source_path" to readRes.path,
                    "workspace_path" to outcome.path,
                    "bytes_written" to outcome.bytesWritten,
                    "binary_hexdump" to true,
                    "sha256" to readRes.sha256
                )
            )
        }
        val fileName = extPath.substringAfterLast('/').ifBlank { "imported.txt" }
        val dest = workspaceDest?.trim()?.ifBlank { null } ?: fileName
        val outcome = bridge.writeFile(dest, readRes.textContent, createIfMissing = true, overwrite = true, append = false)
        return Result.success(
            mapOf(
                "device_id" to readRes.deviceId,
                "source_path" to readRes.path,
                "workspace_path" to outcome.path,
                "bytes_written" to outcome.bytesWritten,
                "binary_hexdump" to false,
                "sha256" to readRes.sha256
            )
        )
    }

    fun writeFile(
        deviceId: String,
        path: String,
        contentBytes: ByteArray,
        append: Boolean = false,
        createDirs: Boolean = false
    ): Result<ExternalWriteOutcome> = runCatching {
        require(contentBytes.size <= MAX_WRITE_BYTES) {
            "Write exceeds bounded external transfer cap (${contentBytes.size}B > ${MAX_WRITE_BYTES}B)"
        }
        val cleanId = resolveDeviceId(deviceId)
        val normPath = normalizeExtPath(path)
        require(normPath != "/") { "Cannot write directly to device root '/'" }

        val sha = sha256Hex(contentBytes)
        var createdNew = false

        blockMounts[cleanId]?.let { (_, reader) ->
            withBlockDeviceGuard(cleanId) {
                val existed = reader.stat(normPath) != null
                reader.writeFile(normPath, contentBytes, append = append, createDirs = createDirs)
                createdNew = !existed
            }
            return@runCatching ExternalWriteOutcome(
                deviceId = cleanId,
                path = normPath,
                bytesWritten = contentBytes.size.toLong(),
                sha256 = sha,
                appended = append,
                created = createdNew
            )
        }

        dirMounts[cleanId]?.let { (_, rootDir) ->
            createdNew = writeJavaFile(rootDir, normPath, contentBytes, append = append, createDirs = createDirs)
            return@runCatching ExternalWriteOutcome(
                deviceId = cleanId,
                path = normPath,
                bytesWritten = contentBytes.size.toLong(),
                sha256 = sha,
                appended = append,
                created = createdNew
            )
        }

        if (cleanId == LOCAL_DEVICE_ID) {
            createdNew = writeLocalStorageBytes(normPath, contentBytes, append = append, createDirs = createDirs)
            return@runCatching ExternalWriteOutcome(
                deviceId = cleanId,
                path = normPath,
                bytesWritten = contentBytes.size.toLong(),
                sha256 = sha,
                appended = append,
                created = createdNew
            )
        }

        safMounts[cleanId]?.let { m ->
            val uri = Uri.parse(m.uriString)
            require(hasPersistedWriteGrant(uri)) { "SAF mount '$cleanId' does not have write permission. Re-grant via 'ext mount $cleanId'." }
            createdNew = writeSafFileBytes(uri, normPath, contentBytes, append = append, createDirs = createDirs)
            return@runCatching ExternalWriteOutcome(
                deviceId = cleanId,
                path = normPath,
                bytesWritten = contentBytes.size.toLong(),
                sha256 = sha,
                appended = append,
                created = createdNew
            )
        }

        val liveUsb = requireLiveUsbDevice(cleanId)
        withUsbGuard {
            when (liveUsb.kind) {
                UsbTransportKind.MTP_ANDROID -> {
                    usbBackend.openMtpSession(liveUsb.usbDeviceId).writeFileBytes(normPath, contentBytes, append = append, createDirs = createDirs)
                    createdNew = !append
                }
                UsbTransportKind.MASS_STORAGE_FLASH -> {
                    usbBackend.openMassStorageBlockDevice(liveUsb.usbDeviceId).use { scsi ->
                        val fat = Fat32VolumeReader.mount(scsi).getOrThrow()
                        val existed = fat.stat(normPath) != null
                        fat.writeFile(normPath, contentBytes, append = append, createDirs = createDirs)
                        createdNew = !existed
                    }
                }
                else -> error("Unsupported external device '$cleanId' for writing")
            }
        }

        ExternalWriteOutcome(
            deviceId = cleanId,
            path = normPath,
            bytesWritten = contentBytes.size.toLong(),
            sha256 = sha,
            appended = append,
            created = createdNew
        )
    }

    fun makeDirectory(deviceId: String, path: String): Result<ExternalFileEntry> = runCatching {
        val cleanId = resolveDeviceId(deviceId)
        val normPath = normalizeExtPath(path)
        require(normPath != "/") { "Root directory already exists" }

        blockMounts[cleanId]?.let { (_, reader) ->
            return@runCatching withBlockDeviceGuard(cleanId) {
                val created = reader.createDirectory(normPath)
                ExternalFileEntry(
                    path = normPath,
                    name = created.name,
                    isDirectory = true,
                    sizeBytes = 0L,
                    modifiedMs = created.modifiedMs
                )
            }
        }

        dirMounts[cleanId]?.let { (_, rootDir) ->
            return@runCatching mkdirJavaDirectory(rootDir, normPath)
        }

        if (cleanId == LOCAL_DEVICE_ID) {
            return@runCatching mkdirLocalStorage(normPath)
        }

        safMounts[cleanId]?.let { m ->
            val uri = Uri.parse(m.uriString)
            require(hasPersistedWriteGrant(uri)) { "SAF mount '$cleanId' lacks write permission." }
            return@runCatching mkdirSafDirectory(uri, normPath)
        }

        val liveUsb = requireLiveUsbDevice(cleanId)
        withUsbGuard {
            when (liveUsb.kind) {
                UsbTransportKind.MTP_ANDROID -> usbBackend.openMtpSession(liveUsb.usbDeviceId).createDirectory(normPath)
                UsbTransportKind.MASS_STORAGE_FLASH -> {
                    usbBackend.openMassStorageBlockDevice(liveUsb.usbDeviceId).use { scsi ->
                        val created = Fat32VolumeReader.mount(scsi).getOrThrow().createDirectory(normPath)
                        ExternalFileEntry(normPath, created.name, true, 0L, created.modifiedMs)
                    }
                }
                else -> error("Unsupported external device '$cleanId'")
            }
        }
    }

    fun deleteEntry(deviceId: String, path: String): Result<Boolean> = runCatching {
        val cleanId = resolveDeviceId(deviceId)
        val normPath = normalizeExtPath(path)
        require(normPath != "/") { "Refusing to delete external device root '/'" }

        blockMounts[cleanId]?.let { (_, reader) ->
            return@runCatching withBlockDeviceGuard(cleanId) {
                reader.deleteEntry(normPath)
            }
        }

        dirMounts[cleanId]?.let { (_, rootDir) ->
            return@runCatching deleteJavaEntry(rootDir, normPath)
        }

        if (cleanId == LOCAL_DEVICE_ID) {
            return@runCatching deleteLocalStorageEntry(normPath)
        }

        safMounts[cleanId]?.let { m ->
            val uri = Uri.parse(m.uriString)
            require(hasPersistedWriteGrant(uri)) { "SAF mount '$cleanId' lacks write permission." }
            return@runCatching deleteSafEntry(uri, normPath)
        }

        val liveUsb = requireLiveUsbDevice(cleanId)
        withUsbGuard {
            when (liveUsb.kind) {
                UsbTransportKind.MTP_ANDROID -> usbBackend.openMtpSession(liveUsb.usbDeviceId).deletePath(normPath)
                UsbTransportKind.MASS_STORAGE_FLASH -> {
                    usbBackend.openMassStorageBlockDevice(liveUsb.usbDeviceId).use { scsi ->
                        Fat32VolumeReader.mount(scsi).getOrThrow().deleteEntry(normPath)
                    }
                }
                else -> error("Unsupported external device '$cleanId'")
            }
        }
    }

    suspend fun exportWorkspaceFileToExternal(
        workspacePath: String,
        deviceId: String,
        destPath: String?,
        bridge: CapabilityRuntimeBridge
    ): Result<Map<String, Any?>> {
        val wsNode = bridge.resolveNode(workspacePath)
            ?: return Result.failure(IllegalArgumentException("Workspace file not found: $workspacePath"))
        if (wsNode.isFolder) {
            return Result.failure(IllegalArgumentException("Cannot export a workspace folder directly: ${wsNode.name}"))
        }
        val rawContent = bridge.readNodePlainText(wsNode)
        val bytes = rawContent.toByteArray(Charsets.UTF_8)
        val resolvedDest = destPath?.trim()?.ifBlank { null }
            ?.let { d ->
                val norm = normalizeExtPath(d)
                if (d.endsWith("/")) "${norm.trimEnd('/')}/${wsNode.name}" else norm
            }
            ?: if (resolveDeviceId(deviceId) == LOCAL_DEVICE_ID &&
                !hasSafLocalRootWriteGrant()
            ) {
                "/AppExternal/${wsNode.name}"
            } else {
                "/${wsNode.name}"
            }
        val writeRes = writeFile(deviceId, resolvedDest, bytes, append = false, createDirs = true)
        return writeRes.map { out ->
            mapOf(
                "workspace_path" to bridge.nodePath(wsNode),
                "device_id" to out.deviceId,
                "dest_path" to out.path,
                "bytes_written" to out.bytesWritten,
                "sha256" to out.sha256,
                "created" to out.created
            )
        }
    }

    private fun readRawBytes(cleanId: String, normPath: String, maxBytes: Int): ByteArray {
        blockMounts[cleanId]?.let { (_, reader) ->
            return withBlockDeviceGuard(cleanId) {
                reader.readFileBytes(normPath, maxBytes)
            }
        }
        dirMounts[cleanId]?.let { (_, rootDir) ->
            return readJavaFile(rootDir, normPath, maxBytes)
        }
        if (cleanId == LOCAL_DEVICE_ID) {
            return readLocalStorageBytes(normPath, maxBytes)
        }
        safMounts[cleanId]?.let { m ->
            return readSafFileBytes(Uri.parse(m.uriString), normPath, maxBytes)
        }
        val liveUsb = requireLiveUsbDevice(cleanId)
        return withUsbGuard {
            when (liveUsb.kind) {
                UsbTransportKind.MTP_ANDROID -> usbBackend.openMtpSession(liveUsb.usbDeviceId).readFileBytes(normPath, maxBytes)
                UsbTransportKind.MASS_STORAGE_FLASH -> {
                    usbBackend.openMassStorageBlockDevice(liveUsb.usbDeviceId).use { scsi ->
                        Fat32VolumeReader.mount(scsi).getOrThrow().readFileBytes(normPath, maxBytes)
                    }
                }
                else -> error("Unsupported external device '$cleanId'")
            }
        }
    }

    private fun requireLiveUsbDevice(cleanId: String): DiscoveredUsbDevice {
        val liveList = usbBackend.discoverDevices()
        val matched = liveList.firstOrNull { d ->
            val expectedId = if (d.kind == UsbTransportKind.MTP_ANDROID) "mtp_${d.usbDeviceId}" else "usb_${d.usbDeviceId}"
            expectedId.equals(cleanId, ignoreCase = true)
        }
        if (matched == null) {
            refreshDevices()
            if (cleanId.startsWith("usb_") || cleanId.startsWith("mtp_")) {
                throw UsbDisconnectedException("USB device '$cleanId' disconnected")
            }
            error("External device '$cleanId' not found")
        }
        if (!matched.hasPermission || !usbBackend.hasPermission(matched.usbDeviceId)) {
            refreshDevices()
            throw ExternalPermissionRevokedException("USB permission revoked or missing for '${matched.label}' ($cleanId)")
        }
        return matched
    }

    private inline fun <T> withUsbGuard(block: () -> T): T {
        return try {
            block()
        } catch (e: UsbDisconnectedException) {
            refreshDevices()
            throw e
        } catch (e: ExternalPermissionRevokedException) {
            refreshDevices()
            throw e
        } catch (e: IOException) {
            refreshDevices()
            throw UsbDisconnectedException(e.message ?: "USB I/O interrupted", e)
        }
    }

    private inline fun <T> withBlockDeviceGuard(deviceId: String, block: () -> T): T {
        val dev = blockDevices[deviceId]
        if (dev != null && !dev.isConnected) {
            refreshDevices()
            throw UsbDisconnectedException("External block device '$deviceId' disconnected")
        }
        return try {
            block()
        } catch (e: UsbDisconnectedException) {
            refreshDevices()
            throw e
        } catch (e: IOException) {
            refreshDevices()
            throw UsbDisconnectedException(e.message ?: "Block device I/O interrupted", e)
        }
    }

    private fun listLocalStorageEntries(normPath: String): List<ExternalFileEntry> {
        val safLocal = safMounts.values.firstOrNull { it.isLocalPrimary }
        if (safLocal != null) {
            val uri = Uri.parse(safLocal.uriString)
            if (hasPersistedTreeGrant(uri)) {
                return listSafDirectory(uri, normPath)
            }
        }
        // Fallback: expose AppExternal + readable Primary Volume root if OS allows
        val appExtDir = runCatching { appContext.getExternalFilesDir(null) }.getOrNull()
        val appWorkspaceDir = File(appContext.filesDir, "luna_local_workspace")
        if (normPath == "/") {
            val roots = mutableListOf<ExternalFileEntry>()
            appExtDir?.let { d ->
                d.mkdirs()
                roots += ExternalFileEntry("/AppExternal", "AppExternal", true, 0L, d.lastModified())
            }
            if (appWorkspaceDir.exists()) {
                roots += ExternalFileEntry("/LumenStore", "LumenStore", true, 0L, appWorkspaceDir.lastModified())
            }
            return roots
        }
        return when {
            normPath.startsWith("/AppExternal") && appExtDir != null -> {
                val sub = normPath.removePrefix("/AppExternal").ifBlank { "/" }
                listJavaDirectory(appExtDir, sub).map { it.copy(path = "/AppExternal${it.path}") }
            }
            normPath.startsWith("/LumenStore") -> {
                val sub = normPath.removePrefix("/LumenStore").ifBlank { "/" }
                listJavaDirectory(appWorkspaceDir, sub).map { it.copy(path = "/LumenStore${it.path}") }
            }
            else -> error("Mount Phone Local Storage root via SAF ('ext mount local') to browse '$normPath'.")
        }
    }

    private fun writeLocalStorageBytes(
        normPath: String,
        contentBytes: ByteArray,
        append: Boolean,
        createDirs: Boolean
    ): Boolean {
        val safLocal = safMounts.values.firstOrNull { it.isLocalPrimary }
        if (safLocal != null) {
            val uri = Uri.parse(safLocal.uriString)
            if (hasPersistedWriteGrant(uri)) {
                return writeSafFileBytes(uri, normPath, contentBytes, append, createDirs)
            }
        }
        val appExtDir = runCatching { appContext.getExternalFilesDir(null) }.getOrNull()
        if (normPath.startsWith("/AppExternal/") && appExtDir != null) {
            appExtDir.mkdirs()
            val sub = normPath.removePrefix("/AppExternal")
            return writeJavaFile(appExtDir, sub, contentBytes, append, createDirs)
        }
        error("Write under /AppExternal/... or mount Phone Local Storage RW via SAF ('ext mount local') to write '$normPath'.")
    }

    private fun mkdirLocalStorage(normPath: String): ExternalFileEntry {
        val safLocal = safMounts.values.firstOrNull { it.isLocalPrimary }
        if (safLocal != null) {
            val uri = Uri.parse(safLocal.uriString)
            if (hasPersistedWriteGrant(uri)) {
                return mkdirSafDirectory(uri, normPath)
            }
        }
        val appExtDir = runCatching { appContext.getExternalFilesDir(null) }.getOrNull()
        if ((normPath == "/AppExternal" || normPath.startsWith("/AppExternal/")) && appExtDir != null) {
            appExtDir.mkdirs()
            val sub = normPath.removePrefix("/AppExternal").ifBlank { "/" }
            if (sub == "/") {
                return ExternalFileEntry("/AppExternal", "AppExternal", true, 0L, appExtDir.lastModified())
            }
            return mkdirJavaDirectory(appExtDir, sub).let { it.copy(path = "/AppExternal${it.path}") }
        }
        error("Create folder under /AppExternal/... or mount Phone Local Storage RW via SAF ('ext mount local').")
    }

    private fun deleteLocalStorageEntry(normPath: String): Boolean {
        val safLocal = safMounts.values.firstOrNull { it.isLocalPrimary }
        if (safLocal != null) {
            val uri = Uri.parse(safLocal.uriString)
            if (hasPersistedWriteGrant(uri)) {
                return deleteSafEntry(uri, normPath)
            }
        }
        val appExtDir = runCatching { appContext.getExternalFilesDir(null) }.getOrNull()
        if (normPath.startsWith("/AppExternal/") && appExtDir != null) {
            return deleteJavaEntry(appExtDir, normPath.removePrefix("/AppExternal"))
        }
        error("Delete entries under /AppExternal/... or mount Phone Local Storage RW via SAF ('ext mount local').")
    }

    private fun hasSafLocalRootWriteGrant(): Boolean {
        val safLocal = safMounts.values.firstOrNull { it.isLocalPrimary } ?: return false
        val uri = runCatching { Uri.parse(safLocal.uriString) }.getOrNull() ?: return false
        return hasPersistedWriteGrant(uri)
    }

    private fun readLocalStorageBytes(normPath: String, maxBytes: Int): ByteArray {
        val safLocal = safMounts.values.firstOrNull { it.isLocalPrimary }
        if (safLocal != null) {
            val uri = Uri.parse(safLocal.uriString)
            if (hasPersistedTreeGrant(uri)) {
                return readSafFileBytes(uri, normPath, maxBytes)
            }
        }
        val appExtDir = runCatching { appContext.getExternalFilesDir(null) }.getOrNull()
        val appWorkspaceDir = File(appContext.filesDir, "luna_local_workspace")
        return when {
            normPath.startsWith("/AppExternal") && appExtDir != null -> {
                readJavaFile(appExtDir, normPath.removePrefix("/AppExternal"), maxBytes)
            }
            normPath.startsWith("/LumenStore") -> {
                readJavaFile(appWorkspaceDir, normPath.removePrefix("/LumenStore"), maxBytes)
            }
            else -> error("Mount Phone Local Storage root via SAF ('ext mount local') to read '$normPath'.")
        }
    }

    private fun listSafDirectory(treeUri: Uri, normPath: String): List<ExternalFileEntry> {
        val docId = resolveSafDocId(treeUri, normPath) ?: error("SAF path not found: $normPath")
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, docId)
        val out = mutableListOf<ExternalFileEntry>()
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED
        )
        appContext.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
            val nameIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            val mimeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
            val sizeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
            val modIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
            while (cursor.moveToNext()) {
                val name = if (nameIdx >= 0) cursor.getString(nameIdx) else continue
                val mime = if (mimeIdx >= 0) cursor.getString(mimeIdx) else null
                val isDir = mime == DocumentsContract.Document.MIME_TYPE_DIR
                val size = if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) cursor.getLong(sizeIdx) else 0L
                val mod = if (modIdx >= 0 && !cursor.isNull(modIdx)) cursor.getLong(modIdx) else 0L
                val childPath = if (normPath == "/") "/$name" else "${normPath.trimEnd('/')}/$name"
                out += ExternalFileEntry(childPath, name, isDir, size, mod, mime)
            }
        }
        return out.sortedWith(compareByDescending<ExternalFileEntry> { it.isDirectory }.thenBy { it.name.lowercase() })
    }

    private fun readSafFileBytes(treeUri: Uri, normPath: String, maxBytes: Int): ByteArray {
        val docId = resolveSafDocId(treeUri, normPath) ?: error("SAF file not found: $normPath")
        val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
        val stream = appContext.contentResolver.openInputStream(docUri)
            ?: error("Cannot open stream for $normPath")
        return stream.use { input ->
            val buf = ByteArray(maxBytes)
            var total = 0
            while (total < maxBytes) {
                val n = input.read(buf, total, maxBytes - total)
                if (n <= 0) break
                total += n
            }
            if (total == maxBytes) buf else buf.copyOf(total)
        }
    }

    private fun resolveSafDocId(treeUri: Uri, normPath: String): String? {
        var curDocId = DocumentsContract.getTreeDocumentId(treeUri)
        val parts = normPath.trim('/').split('/').filter { it.isNotEmpty() }
        for (seg in parts) {
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, curDocId)
            val projection = arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME
            )
            var foundId: String? = null
            appContext.contentResolver.query(childrenUri, projection, null, null, null)?.use { c ->
                val idIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val nameIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                while (c.moveToNext()) {
                    val name = if (nameIdx >= 0) c.getString(nameIdx) else null
                    if (name == seg) {
                        foundId = if (idIdx >= 0) c.getString(idIdx) else null
                        break
                    }
                }
            }
            curDocId = foundId ?: return null
        }
        return curDocId
    }

    private fun listJavaDirectory(rootDir: File, normPath: String): List<ExternalFileEntry> {
        val target = resolveSafeFile(rootDir, normPath)
        require(target.exists() && target.isDirectory) { "Directory not found: $normPath" }
        val basePrefix = if (normPath == "/") "" else normPath.trimEnd('/')
        return (target.listFiles()?.toList() ?: emptyList())
            .filter { !it.name.endsWith(".luna_tmp") && !it.name.endsWith(".luna_swap_bak") }
            .map { f ->
                ExternalFileEntry(
                    path = "$basePrefix/${f.name}",
                    name = f.name,
                    isDirectory = f.isDirectory,
                    sizeBytes = if (f.isDirectory) 0L else f.length(),
                    modifiedMs = f.lastModified()
                )
            }
            .sortedWith(compareByDescending<ExternalFileEntry> { it.isDirectory }.thenBy { it.name.lowercase() })
    }

    private fun readJavaFile(rootDir: File, normPath: String, maxBytes: Int): ByteArray {
        val f = resolveSafeFile(rootDir, normPath)
        require(f.exists() && f.isFile) { "File not found: $normPath" }
        return f.inputStream().use { input ->
            val len = min(f.length(), maxBytes.toLong()).toInt().coerceAtLeast(0)
            val buf = ByteArray(len)
            var read = 0
            while (read < len) {
                val n = input.read(buf, read, len - read)
                if (n <= 0) break
                read += n
            }
            if (read == len) buf else buf.copyOf(read)
        }
    }

    private fun writeSafFileBytes(
        treeUri: Uri,
        normPath: String,
        contentBytes: ByteArray,
        append: Boolean,
        createDirs: Boolean
    ): Boolean {
        val parentPath = normPath.substringBeforeLast('/', "").ifBlank { "/" }
        val fileName = normPath.substringAfterLast('/')
        val parentDocId = if (createDirs) {
            ensureSafDirectoryChain(treeUri, parentPath)
        } else {
            resolveSafDocId(treeUri, parentPath) ?: error("SAF parent directory not found: $parentPath")
        }
        val existingDocId = findChildSafDocId(treeUri, parentDocId, fileName)
        var created = false
        val targetDocUri = if (existingDocId != null) {
            DocumentsContract.buildDocumentUriUsingTree(treeUri, existingDocId)
        } else {
            created = true
            val parentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, parentDocId)
            val mime = guessMimeForName(fileName)
            DocumentsContract.createDocument(appContext.contentResolver, parentUri, mime, fileName)
                ?: error("Failed to create SAF document '$normPath'")
        }
        val backupBytes = if (existingDocId != null) {
            runCatching {
                appContext.contentResolver.openInputStream(targetDocUri)?.use { it.readBytes() }
            }.getOrNull()
        } else null
        val finalBytes = if (append && existingDocId != null) {
            (backupBytes ?: ByteArray(0)) + contentBytes
        } else {
            contentBytes
        }
        val stream = appContext.contentResolver.openOutputStream(targetDocUri, "wt")
            ?: appContext.contentResolver.openOutputStream(targetDocUri, "w")
            ?: error("Cannot open SAF output stream for '$normPath'")
        try {
            stream.use { out ->
                out.write(finalBytes)
                out.flush()
            }
        } catch (t: Throwable) {
            if (created) {
                runCatching { DocumentsContract.deleteDocument(appContext.contentResolver, targetDocUri) }
            } else if (backupBytes != null) {
                runCatching {
                    (appContext.contentResolver.openOutputStream(targetDocUri, "wt")
                        ?: appContext.contentResolver.openOutputStream(targetDocUri, "w"))
                        ?.use { restore ->
                            restore.write(backupBytes)
                            restore.flush()
                        }
                }
            }
            throw t
        }
        return created
    }

    private fun mkdirSafDirectory(treeUri: Uri, normPath: String): ExternalFileEntry {
        val docId = ensureSafDirectoryChain(treeUri, normPath)
        val name = normPath.substringAfterLast('/').ifBlank { "/" }
        return ExternalFileEntry(normPath, name, true, 0L, System.currentTimeMillis(), DocumentsContract.Document.MIME_TYPE_DIR)
    }

    private fun deleteSafEntry(treeUri: Uri, normPath: String): Boolean {
        val docId = resolveSafDocId(treeUri, normPath) ?: error("SAF path not found: $normPath")
        val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
        check(DocumentsContract.deleteDocument(appContext.contentResolver, docUri)) {
            "SAF provider refused to delete '$normPath'"
        }
        return true
    }

    private fun ensureSafDirectoryChain(treeUri: Uri, normPath: String): String {
        var curDocId = DocumentsContract.getTreeDocumentId(treeUri)
        val parts = normPath.trim('/').split('/').filter { it.isNotEmpty() }
        for (seg in parts) {
            val childId = findChildSafDocId(treeUri, curDocId, seg)
            if (childId != null) {
                curDocId = childId
            } else {
                val parentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, curDocId)
                val createdUri = DocumentsContract.createDocument(
                    appContext.contentResolver,
                    parentUri,
                    DocumentsContract.Document.MIME_TYPE_DIR,
                    seg
                ) ?: error("Unable to create SAF folder '$seg'")
                curDocId = DocumentsContract.getDocumentId(createdUri)
            }
        }
        return curDocId
    }

    private fun findChildSafDocId(treeUri: Uri, parentDocId: String, displayName: String): String? {
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME
        )
        appContext.contentResolver.query(childrenUri, projection, null, null, null)?.use { c ->
            val idIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
            val nameIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            while (c.moveToNext()) {
                val name = if (nameIdx >= 0) c.getString(nameIdx) else null
                if (name == displayName && idIdx >= 0) return c.getString(idIdx)
            }
        }
        return null
    }

    private fun writeJavaFile(
        rootDir: File,
        normPath: String,
        contentBytes: ByteArray,
        append: Boolean,
        createDirs: Boolean
    ): Boolean {
        val f = resolveSafeFile(rootDir, normPath)
        val parent = f.parentFile
        if (parent != null && !parent.exists()) {
            require(createDirs) { "Parent directory not found: ${normPath.substringBeforeLast('/', "/")}" }
            check(parent.mkdirs()) { "Unable to create directory '${parent.name}'" }
        }
        require(!f.isDirectory) { "Path is a directory: $normPath" }
        val existed = f.exists()
        val finalBytes = if (append && existed) {
            f.readBytes() + contentBytes
        } else {
            contentBytes
        }
        val tmp = File(parent ?: rootDir, ".${f.name}.luna_tmp")
        val swapBak = File(parent ?: rootDir, ".${f.name}.luna_swap_bak")
        try {
            FileOutputStream(tmp).use { fos ->
                fos.write(finalBytes)
                fos.flush()
                runCatching { fos.fd.sync() }
            }
            externalWriteStageHook?.invoke(f, finalBytes)
            if (!tmp.renameTo(f)) {
                if (existed) {
                    runCatching { f.copyTo(swapBak, overwrite = true) }
                }
                try {
                    tmp.copyTo(f, overwrite = true)
                } catch (t: Throwable) {
                    if (existed && swapBak.exists()) {
                        runCatching { swapBak.copyTo(f, overwrite = true) }
                    }
                    throw t
                } finally {
                    swapBak.delete()
                    tmp.delete()
                }
            }
        } catch (t: Throwable) {
            tmp.delete()
            swapBak.delete()
            throw t
        }
        return !existed
    }

    private fun mkdirJavaDirectory(rootDir: File, normPath: String): ExternalFileEntry {
        val dir = resolveSafeFile(rootDir, normPath)
        if (dir.exists()) {
            require(dir.isDirectory) { "A file already exists at '$normPath'" }
        } else {
            check(dir.mkdirs()) { "Unable to create directory '$normPath'" }
        }
        return ExternalFileEntry(
            path = normPath,
            name = dir.name,
            isDirectory = true,
            sizeBytes = 0L,
            modifiedMs = dir.lastModified()
        )
    }

    private fun deleteJavaEntry(rootDir: File, normPath: String): Boolean {
        val target = resolveSafeFile(rootDir, normPath)
        require(target.exists()) { "Path not found: $normPath" }
        if (target.isDirectory) {
            val children = target.listFiles()
            require(children == null || children.isEmpty()) { "Directory is not empty: $normPath" }
        }
        check(target.delete()) { "Failed to delete '$normPath'" }
        return true
    }

    private fun resolveSafeFile(root: File, normPath: String): File {
        val rel = normPath.trim('/').replace("..", "")
        val target = if (rel.isEmpty()) root else File(root, rel)
        val canonRoot = root.canonicalPath
        val canonTarget = target.canonicalPath
        require(canonTarget == canonRoot || canonTarget.startsWith(canonRoot + File.separator)) {
            "Path escapes device root"
        }
        return target
    }

    private fun resolveDeviceId(raw: String): String {
        val clean = raw.trim().lowercase()
        if (clean == "local" || clean == "phone") return LOCAL_DEVICE_ID
        return _devicesFlow.value.firstOrNull { it.deviceId.equals(clean, ignoreCase = true) }?.deviceId ?: raw.trim()
    }

    private fun hasPersistedTreeGrant(uri: Uri): Boolean = runCatching {
        appContext.contentResolver.persistedUriPermissions.any { it.uri == uri && it.isReadPermission }
    }.getOrDefault(false)

    private fun hasPersistedWriteGrant(uri: Uri): Boolean = runCatching {
        appContext.contentResolver.persistedUriPermissions.any { it.uri == uri && it.isWritePermission }
    }.getOrDefault(false)

    private fun guessMimeForName(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
        "txt", "md", "log", "kt", "py", "js", "html", "css", "csv" -> "text/plain"
        "json" -> "application/json"
        else -> "application/octet-stream"
    }

    private fun registerUsbBroadcastReceiver() {
        runCatching {
            usbReceiver = UsbPermissionHelper.registerUsbReceiver(
                context = appContext,
                onPermissionResult = { _, _ -> refreshDevices() },
                onTopologyChanged = { refreshDevices() }
            )
        }
    }

    private fun loadSafMounts() {
        val raw = AtomicFileStore.readTextOrNull(storeFile) ?: return
        runCatching {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val rec = PersistedSafMount(
                    deviceId = obj.getString("deviceId"),
                    label = obj.optString("label", "External"),
                    uriString = obj.getString("uriString"),
                    isLocalPrimary = obj.optBoolean("isLocalPrimary", false)
                )
                safMounts[rec.deviceId] = rec
            }
        }
    }

    private fun saveSafMounts() {
        val arr = JSONArray().apply {
            safMounts.values.forEach { m ->
                put(
                    JSONObject()
                        .put("deviceId", m.deviceId)
                        .put("label", m.label)
                        .put("uriString", m.uriString)
                        .put("isLocalPrimary", m.isLocalPrimary)
                )
            }
        }
        AtomicFileStore.writeTextAtomic(storeFile, arr.toString(2))
    }

    private fun statPath(dir: File?): Pair<Long, Long> {
        if (dir == null || !dir.exists()) return 0L to 0L
        return runCatching {
            val sf = StatFs(dir.absolutePath)
            sf.totalBytes to sf.availableBytes
        }.getOrDefault(0L to 0L)
    }

    companion object {
        const val LOCAL_DEVICE_ID = "local_primary"
        const val MAX_WRITE_BYTES = 2 * 1024 * 1024

        fun normalizeExtPath(path: String): String {
            val clean = path.trim().replace('\\', '/')
            return if (clean.isEmpty() || clean == ".") "/" else if (clean.startsWith("/")) clean else "/$clean"
        }

        fun parseVirtualPath(raw: String): Pair<String, String>? {
            val clean = raw.trim()
            val body = when {
                clean.startsWith("/mnt/") -> clean.removePrefix("/mnt/")
                clean.startsWith("ext://") -> clean.removePrefix("ext://")
                else -> return null
            }
            val slash = body.indexOf('/')
            return if (slash < 0) {
                body to "/"
            } else {
                body.substring(0, slash) to normalizeExtPath(body.substring(slash))
            }
        }

        fun formatBytes(bytes: Long): String {
            if (bytes <= 0L) return "0 B"
            val kb = bytes / 1024.0
            val mb = kb / 1024.0
            val gb = mb / 1024.0
            return when {
                gb >= 1.0 -> String.format(Locale.US, "%.1f GB", gb)
                mb >= 1.0 -> String.format(Locale.US, "%.1f MB", mb)
                kb >= 1.0 -> String.format(Locale.US, "%.1f KB", kb)
                else -> "$bytes B"
            }
        }

        fun formatHexDump(bytes: ByteArray, maxLines: Int = 32): String {
            if (bytes.isEmpty()) return "(empty 0 bytes)"
            val sb = StringBuilder()
            val totalLines = min((bytes.size + 15) / 16, maxLines)
            for (row in 0 until totalLines) {
                val base = row * 16
                sb.append(String.format(Locale.US, "%08x  ", base))
                val ascii = StringBuilder()
                for (col in 0 until 16) {
                    if (base + col < bytes.size) {
                        val b = bytes[base + col].toInt() and 0xFF
                        sb.append(String.format(Locale.US, "%02x ", b))
                        ascii.append(if (b in 32..126) b.toChar() else '.')
                    } else {
                        sb.append("   ")
                    }
                    if (col == 7) sb.append(' ')
                }
                sb.append(" |").append(ascii).append('|')
                if (row < totalLines - 1) sb.append('\n')
            }
            if ((bytes.size + 15) / 16 > maxLines) {
                sb.append("\n... (${bytes.size} bytes total)")
            }
            return sb.toString()
        }

        private fun sha256Hex(bytes: ByteArray): String =
            MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

        private fun looksBinary(bytes: ByteArray): Boolean {
            if (bytes.isEmpty()) return false
            val sampleLen = min(bytes.size, 1024)
            var ctrl = 0
            for (i in 0 until sampleLen) {
                val b = bytes[i].toInt() and 0xFF
                if (b == 0) return true
                if (b < 0x09 || (b in 0x0E..0x1F && b != 0x1B)) ctrl++
            }
            return ctrl * 10 > sampleLen
        }

        private fun sanitizeId(raw: String): String =
            raw.lowercase().replace(Regex("""[^a-z0-9_]+"""), "_").trim('_').ifBlank { "vol" }

        private fun globToRegex(glob: String): Regex {
            val s = buildString {
                append("^")
                glob.forEach { c ->
                    when (c) {
                        '*' -> append(".*")
                        '?' -> append(".")
                        '.', '+', '(', ')', '[', ']', '{', '}', '^', '$', '|', '\\' -> append("\\$c")
                        else -> append(c)
                    }
                }
                append("$")
            }
            return Regex(s, RegexOption.IGNORE_CASE)
        }
    }
}
