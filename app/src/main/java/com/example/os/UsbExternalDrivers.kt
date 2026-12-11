package com.example.os

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import android.mtp.MtpConstants
import android.mtp.MtpDevice
import android.mtp.MtpObjectInfo
import android.mtp.MtpStorageInfo
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.core.content.ContextCompat
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.concurrent.thread
import kotlin.math.min

class UsbDisconnectedException(message: String, cause: Throwable? = null) : IOException(message, cause)

class ExternalPermissionRevokedException(message: String) : SecurityException(message)

data class DiscoveredUsbDevice(
    val usbDeviceId: Int,
    val kind: UsbTransportKind,
    val label: String,
    val vendorId: Int,
    val productId: Int,
    val hasPermission: Boolean
)

interface UsbMtpSession {
    fun inspectCapacity(): Pair<Long, Long>
    fun listDirectory(path: String): List<ExternalFileEntry>
    fun readFileBytes(path: String, maxBytes: Int = 2 * 1024 * 1024): ByteArray
    fun writeFileBytes(
        path: String,
        data: ByteArray,
        append: Boolean = false,
        createDirs: Boolean = false
    ): ExternalFileEntry
    fun createDirectory(path: String): ExternalFileEntry
    fun deletePath(path: String): Boolean
}

interface UsbHostBackend {
    fun discoverDevices(): List<DiscoveredUsbDevice>
    fun hasPermission(usbDeviceId: Int): Boolean
    fun requestPermission(usbDeviceId: Int): Boolean
    fun openMassStorageBlockDevice(usbDeviceId: Int): BlockDevice
    fun openMtpSession(usbDeviceId: Int): UsbMtpSession
}

class AndroidUsbHostBackend(
    private val context: Context,
    private val usbManager: UsbManager? = runCatching {
        context.applicationContext.getSystemService(Context.USB_SERVICE) as? UsbManager
    }.getOrNull()
) : UsbHostBackend {
    override fun discoverDevices(): List<DiscoveredUsbDevice> {
        val mgr = usbManager ?: return emptyList()
        return mgr.deviceList.values.mapNotNull { dev ->
            val cand = UsbDeviceClassifier.classify(dev) ?: return@mapNotNull null
            val product = runCatching { dev.productName }.getOrNull()?.ifBlank { null }
            val mfr = runCatching { dev.manufacturerName }.getOrNull()?.ifBlank { null }
            val label = listOfNotNull(mfr, product).joinToString(" ").ifBlank {
                if (cand.kind == UsbTransportKind.MTP_ANDROID) "Android USB-C Device" else "USB-C Flash Drive"
            }
            DiscoveredUsbDevice(
                usbDeviceId = dev.deviceId,
                kind = cand.kind,
                label = label,
                vendorId = dev.vendorId,
                productId = dev.productId,
                hasPermission = mgr.hasPermission(dev)
            )
        }
    }

    override fun hasPermission(usbDeviceId: Int): Boolean {
        val mgr = usbManager ?: return false
        val dev = mgr.deviceList.values.firstOrNull { it.deviceId == usbDeviceId } ?: return false
        return mgr.hasPermission(dev)
    }

    override fun requestPermission(usbDeviceId: Int): Boolean {
        val mgr = usbManager ?: return false
        val dev = mgr.deviceList.values.firstOrNull { it.deviceId == usbDeviceId } ?: return false
        val pi = UsbPermissionHelper.buildPermissionPendingIntent(context.applicationContext)
        mgr.requestPermission(dev, pi)
        return true
    }

    override fun openMassStorageBlockDevice(usbDeviceId: Int): BlockDevice {
        val mgr = usbManager ?: throw UsbDisconnectedException("USB Manager unavailable")
        val dev = mgr.deviceList.values.firstOrNull { it.deviceId == usbDeviceId }
            ?: throw UsbDisconnectedException("USB device #$usbDeviceId disconnected")
        if (!mgr.hasPermission(dev)) {
            throw ExternalPermissionRevokedException("USB permission required for device #$usbDeviceId")
        }
        val cand = UsbDeviceClassifier.classify(dev)
            ?: throw UsbDisconnectedException("No USB Mass Storage interface on device #$usbDeviceId")
        return UsbScsiBlockDevice.open(mgr, dev, cand).getOrThrow()
    }

    override fun openMtpSession(usbDeviceId: Int): UsbMtpSession {
        val mgr = usbManager ?: throw UsbDisconnectedException("USB Manager unavailable")
        val dev = mgr.deviceList.values.firstOrNull { it.deviceId == usbDeviceId }
            ?: throw UsbDisconnectedException("Android MTP device #$usbDeviceId disconnected")
        if (!mgr.hasPermission(dev)) {
            throw ExternalPermissionRevokedException("USB permission revoked for connected Android MTP device #$usbDeviceId")
        }
        return UsbMtpReader(mgr, dev)
    }
}

enum class UsbTransportKind {
    MTP_ANDROID,
    MASS_STORAGE_FLASH,
    OTHER
}

data class UsbInterfaceCandidate(
    val kind: UsbTransportKind,
    val usbInterface: UsbInterface,
    val endpointIn: UsbEndpoint?,
    val endpointOut: UsbEndpoint?,
    val endpointInterrupt: UsbEndpoint? = null
)

object UsbDeviceClassifier {
    // Common Android OEM vendor IDs when exposing vendor-specific MTP / File Transfer descriptors
    private val ANDROID_USB_VENDORS = setOf(
        0x18D1, // Google / Pixel / Nexus
        0x04E8, // Samsung
        0x2717, // Xiaomi
        0x2A70, // OnePlus
        0x22B8, // Motorola
        0x12D1, // Huawei
        0x0FCE, // Sony
        0x0B05, // Asus
        0x2B0E, // Nothing
        0x1004, // LG
        0x0BB4, // HTC
        0x22D9, // OPPO / Realme
        0x2D95  // vivo
    )

    fun classify(device: UsbDevice): UsbInterfaceCandidate? {
        for (i in 0 until device.interfaceCount) {
            val intf = device.getInterface(i)
            val epIn = findBulkEndpoint(intf, UsbConstants.USB_DIR_IN)
            val epOut = findBulkEndpoint(intf, UsbConstants.USB_DIR_OUT)
            val epIntr = findInterruptInEndpoint(intf)

            // 1. Standard USB Mass Storage (Flash drives, card readers): Class 8, Subclass 6 (SCSI), Protocol 80 (BOT)
            if (intf.interfaceClass == UsbConstants.USB_CLASS_MASS_STORAGE &&
                epIn != null && epOut != null
            ) {
                return UsbInterfaceCandidate(
                    kind = UsbTransportKind.MASS_STORAGE_FLASH,
                    usbInterface = intf,
                    endpointIn = epIn,
                    endpointOut = epOut,
                    endpointInterrupt = epIntr
                )
            }

            // 2. Standard MTP / PTP still-image interface (Class 6, Subclass 1, Protocol 1)
            val intfName = runCatching { intf.name.orEmpty() }.getOrDefault("")
            val isStillImageMtp = intf.interfaceClass == UsbConstants.USB_CLASS_STILL_IMAGE &&
                intf.interfaceSubclass == 1 &&
                intf.interfaceProtocol == 1
            val isNamedMtp = intfName.contains("MTP", ignoreCase = true) ||
                intfName.contains("PTP", ignoreCase = true)
            val isAndroidVendorMtp = intf.interfaceClass == UsbConstants.USB_CLASS_VENDOR_SPEC &&
                device.vendorId in ANDROID_USB_VENDORS &&
                epIn != null && epOut != null && epIntr != null

            if (isStillImageMtp || isNamedMtp || isAndroidVendorMtp) {
                return UsbInterfaceCandidate(
                    kind = UsbTransportKind.MTP_ANDROID,
                    usbInterface = intf,
                    endpointIn = epIn,
                    endpointOut = epOut,
                    endpointInterrupt = epIntr
                )
            }
        }
        return null
    }

    private fun findBulkEndpoint(intf: UsbInterface, dir: Int): UsbEndpoint? {
        for (e in 0 until intf.endpointCount) {
            val ep = intf.getEndpoint(e)
            if (ep.type == UsbConstants.USB_ENDPOINT_XFER_BULK && ep.direction == dir) {
                return ep
            }
        }
        return null
    }

    private fun findInterruptInEndpoint(intf: UsbInterface): UsbEndpoint? {
        for (e in 0 until intf.endpointCount) {
            val ep = intf.getEndpoint(e)
            if (ep.type == UsbConstants.USB_ENDPOINT_XFER_INT && ep.direction == UsbConstants.USB_DIR_IN) {
                return ep
            }
        }
        return null
    }
}

/**
 * USB Mass Storage Bulk-Only Transport (BOT) SCSI block device implementing [BlockDevice].
 * Executes real SCSI INQUIRY, TEST UNIT READY, READ CAPACITY (10), and READ (10) over [UsbDeviceConnection].
 */
class UsbScsiBlockDevice private constructor(
    private val connection: UsbDeviceConnection,
    private val usbInterface: UsbInterface,
    private val bulkIn: UsbEndpoint,
    private val bulkOut: UsbEndpoint,
    override val sectorSize: Int,
    override val totalSectors: Long,
    val scsiVendor: String,
    val scsiProduct: String
) : BlockDevice {

    private var cbwTag = 1
    @Volatile
    private var closed = false

    override val isConnected: Boolean
        get() = !closed

    @Synchronized
    override fun readSectors(lba: Long, count: Int): ByteArray {
        if (closed) throw UsbDisconnectedException("USB Mass Storage device already closed/disconnected")
        require(lba >= 0 && count > 0) { "Invalid sector range lba=$lba count=$count" }
        val maxSectorsPerOp = 32
        if (count > maxSectorsPerOp) {
            val combined = ByteArray(count * sectorSize)
            var done = 0
            while (done < count) {
                val chunk = min(maxSectorsPerOp, count - done)
                val part = readSectors(lba + done, chunk)
                System.arraycopy(part, 0, combined, done * sectorSize, part.size)
                done += chunk
            }
            return combined
        }

        val transferBytes = count * sectorSize
        val cdb = ByteArray(16)
        cdb[0] = 0x28.toByte() // SCSI READ(10)
        cdb[2] = ((lba ushr 24) and 0xFF).toByte()
        cdb[3] = ((lba ushr 16) and 0xFF).toByte()
        cdb[4] = ((lba ushr 8) and 0xFF).toByte()
        cdb[5] = (lba and 0xFF).toByte()
        cdb[7] = ((count ushr 8) and 0xFF).toByte()
        cdb[8] = (count and 0xFF).toByte()

        val data = ByteArray(transferBytes)
        val status = executeScsiCommand(
            connection = connection,
            bulkOut = bulkOut,
            bulkIn = bulkIn,
            tag = cbwTag++,
            cdb = cdb,
            cdbLen = 10,
            dirIn = true,
            dataBuffer = data
        )
        if (status != 0) throw IOException("SCSI READ(10) failed at lba=$lba status=$status")
        return data
    }

    @Synchronized
    override fun writeSectors(lba: Long, data: ByteArray) {
        if (closed) throw UsbDisconnectedException("USB Mass Storage device already closed/disconnected")
        require(lba >= 0 && data.isNotEmpty() && data.size % sectorSize == 0) {
            "Invalid USB sector write lba=$lba bytes=${data.size} sectorSize=$sectorSize"
        }
        val count = data.size / sectorSize
        val maxSectorsPerOp = 32
        if (count > maxSectorsPerOp) {
            var done = 0
            while (done < count) {
                val chunk = min(maxSectorsPerOp, count - done)
                val part = data.copyOfRange(done * sectorSize, (done + chunk) * sectorSize)
                writeSectors(lba + done, part)
                done += chunk
            }
            return
        }

        val cdb = ByteArray(16)
        cdb[0] = 0x2A.toByte() // SCSI WRITE(10)
        cdb[2] = ((lba ushr 24) and 0xFF).toByte()
        cdb[3] = ((lba ushr 16) and 0xFF).toByte()
        cdb[4] = ((lba ushr 8) and 0xFF).toByte()
        cdb[5] = (lba and 0xFF).toByte()
        cdb[7] = ((count ushr 8) and 0xFF).toByte()
        cdb[8] = (count and 0xFF).toByte()

        val status = executeScsiCommand(
            connection = connection,
            bulkOut = bulkOut,
            bulkIn = bulkIn,
            tag = cbwTag++,
            cdb = cdb,
            cdbLen = 10,
            dirIn = false,
            dataBuffer = data
        )
        if (status != 0) throw IOException("SCSI WRITE(10) failed at lba=$lba status=$status")
    }

    override fun close() {
        closed = true
        runCatching { connection.releaseInterface(usbInterface) }
        runCatching { connection.close() }
    }

    companion object {
        private const val CBW_SIGNATURE = 0x43425355 // 'USBC'
        private const val CSW_SIGNATURE = 0x53425355 // 'USBS'
        private const val TRANSFER_TIMEOUT_MS = 5000

        fun open(usbManager: UsbManager, device: UsbDevice, candidate: UsbInterfaceCandidate): Result<UsbScsiBlockDevice> =
            runCatching {
                val epIn = candidate.endpointIn ?: error("Missing Bulk-IN endpoint")
                val epOut = candidate.endpointOut ?: error("Missing Bulk-OUT endpoint")
                val conn = usbManager.openDevice(device) ?: error("Failed to open USB connection")
                if (!conn.claimInterface(candidate.usbInterface, true)) {
                    conn.close()
                    error("Failed to claim Mass Storage USB interface")
                }

                try {
                    // 1. SCSI INQUIRY (0x12)
                    val inquiryBuf = ByteArray(36)
                    val inqCdb = ByteArray(16).apply {
                        this[0] = 0x12.toByte()
                        this[4] = 36.toByte()
                    }
                    executeScsiCommand(conn, epOut, epIn, 1, inqCdb, 6, dirIn = true, dataBuffer = inquiryBuf)
                    val vendor = String(inquiryBuf, 8, 8, Charsets.US_ASCII).trim().ifBlank { "USB" }
                    val product = String(inquiryBuf, 16, 16, Charsets.US_ASCII).trim().ifBlank { "Flash Drive" }

                    // 2. TEST UNIT READY (0x00)
                    val turCdb = ByteArray(16)
                    executeScsiCommand(conn, epOut, epIn, 2, turCdb, 6, dirIn = true, dataBuffer = ByteArray(0))

                    // 3. READ CAPACITY(10) (0x25)
                    val capBuf = ByteArray(8)
                    val capCdb = ByteArray(16).apply { this[0] = 0x25.toByte() }
                    val capStatus = executeScsiCommand(conn, epOut, epIn, 3, capCdb, 10, dirIn = true, dataBuffer = capBuf)
                    require(capStatus == 0) { "USB Mass Storage READ CAPACITY failed (status=$capStatus)" }
                    val bb = ByteBuffer.wrap(capBuf).order(ByteOrder.BIG_ENDIAN)
                    val lastLba = bb.int.toLong() and 0xFFFFFFFFL
                    val blockLen = bb.int.coerceIn(512, 4096)

                    UsbScsiBlockDevice(
                        connection = conn,
                        usbInterface = candidate.usbInterface,
                        bulkIn = epIn,
                        bulkOut = epOut,
                        sectorSize = blockLen,
                        totalSectors = lastLba + 1L,
                        scsiVendor = vendor,
                        scsiProduct = product
                    )
                } catch (t: Throwable) {
                    runCatching { conn.releaseInterface(candidate.usbInterface) }
                    runCatching { conn.close() }
                    throw t
                }
            }

        private fun executeScsiCommand(
            connection: UsbDeviceConnection,
            bulkOut: UsbEndpoint,
            bulkIn: UsbEndpoint,
            tag: Int,
            cdb: ByteArray,
            cdbLen: Int,
            dirIn: Boolean,
            dataBuffer: ByteArray
        ): Int {
            val cbw = ByteBuffer.allocate(31).order(ByteOrder.LITTLE_ENDIAN).apply {
                putInt(CBW_SIGNATURE)
                putInt(tag)
                putInt(dataBuffer.size)
                put(if (dirIn) 0x80.toByte() else 0x00.toByte())
                put(0.toByte()) // LUN 0
                put(cdbLen.toByte())
                put(cdb, 0, 16)
            }.array()

            val sent = connection.bulkTransfer(bulkOut, cbw, cbw.size, TRANSFER_TIMEOUT_MS)
            if (sent != 31) throw UsbDisconnectedException("USB CBW transfer interrupted ($sent bytes)")

            if (dataBuffer.isNotEmpty()) {
                var offset = 0
                while (offset < dataBuffer.size) {
                    val remaining = dataBuffer.size - offset
                    val chunk = ByteArray(min(remaining, 16384))
                    val read = if (dirIn) {
                        connection.bulkTransfer(bulkIn, chunk, chunk.size, TRANSFER_TIMEOUT_MS)
                    } else {
                        System.arraycopy(dataBuffer, offset, chunk, 0, chunk.size)
                        connection.bulkTransfer(bulkOut, chunk, chunk.size, TRANSFER_TIMEOUT_MS)
                    }
                    if (read < 0) throw UsbDisconnectedException("USB bulk transfer aborted (res=$read)")
                    if (read == 0) break
                    if (dirIn) System.arraycopy(chunk, 0, dataBuffer, offset, read)
                    offset += read
                    if (read < chunk.size) break
                }
            }

            val csw = ByteArray(13)
            val cswRead = connection.bulkTransfer(bulkIn, csw, csw.size, TRANSFER_TIMEOUT_MS)
            if (cswRead != 13) throw UsbDisconnectedException("USB CSW read interrupted ($cswRead bytes)")
            val cswBuf = ByteBuffer.wrap(csw).order(ByteOrder.LITTLE_ENDIAN)
            val sig = cswBuf.int
            val retTag = cswBuf.int
            cswBuf.int // residue
            val status = cswBuf.get().toInt() and 0xFF
            if (sig != CSW_SIGNATURE || retTag != tag) throw IOException("Invalid USB CSW header")
            return status
        }
    }
}

data class ExternalFileEntry(
    val path: String,
    val name: String,
    val isDirectory: Boolean,
    val sizeBytes: Long,
    val modifiedMs: Long,
    val mimeType: String? = null,
    val objectHandle: Int? = null
) {
    fun toMap(): Map<String, Any?> = mapOf(
        "path" to path,
        "name" to name,
        "is_directory" to isDirectory,
        "size_bytes" to sizeBytes,
        "modified_ms" to modifiedMs,
        "mime_type" to mimeType,
        "object_handle" to objectHandle
    )
}

/**
 * USB-C to USB-C Android-to-Android MTP reader wrapping Android's built-in [MtpDevice].
 */
class UsbMtpReader(
    private val usbManager: UsbManager,
    private val device: UsbDevice
) : UsbMtpSession {
    override fun inspectCapacity(): Pair<Long, Long> {
        if (!usbManager.deviceList.containsKey(device.deviceName) || !usbManager.hasPermission(device)) {
            return 0L to 0L
        }
        val conn = usbManager.openDevice(device) ?: return 0L to 0L
        val mtp = MtpDevice(device)
        return try {
            if (!mtp.open(conn)) return 0L to 0L
            val ids = mtp.storageIds ?: return 0L to 0L
            var total = 0L
            var free = 0L
            ids.forEach { sid ->
                val info: MtpStorageInfo? = mtp.getStorageInfo(sid)
                if (info != null) {
                    total += info.maxCapacity
                    free += info.freeSpace
                }
            }
            total to free
        } catch (_: Throwable) {
            0L to 0L
        } finally {
            runCatching { mtp.close() }
        }
    }

    override fun listDirectory(path: String): List<ExternalFileEntry> = withOpenedMtp { mtp ->
        val clean = path.trim().trimEnd('/').ifBlank { "/" }
        val storageIds = mtp.storageIds ?: return@withOpenedMtp emptyList()
        if (storageIds.isEmpty()) return@withOpenedMtp emptyList()

        // If device has multiple storages and path is "/", expose each storage root or direct children of single primary storage
        if (clean == "/" && storageIds.size > 1) {
            return@withOpenedMtp storageIds.toList().mapNotNull { sid ->
                val info = mtp.getStorageInfo(sid) ?: return@mapNotNull null
                val volName = info.description?.ifBlank { "Storage_$sid" } ?: "Storage_$sid"
                ExternalFileEntry(
                    path = "/$volName",
                    name = volName,
                    isDirectory = true,
                    sizeBytes = info.maxCapacity,
                    modifiedMs = System.currentTimeMillis(),
                    objectHandle = -1
                )
            }
        }

        val resolved = resolvePathToHandle(mtp, storageIds, clean) ?: return@withOpenedMtp emptyList()
        val (storageId, folderHandle, basePath) = resolved
        val childHandles = mtp.getObjectHandles(storageId, 0, folderHandle) ?: return@withOpenedMtp emptyList()
        childHandles.toList().mapNotNull { handle ->
            val info = mtp.getObjectInfo(handle) ?: return@mapNotNull null
            val name = info.name ?: return@mapNotNull null
            val isDir = info.format == MtpConstants.FORMAT_ASSOCIATION
            val fullPath = if (basePath == "/") "/$name" else "$basePath/$name"
            ExternalFileEntry(
                path = fullPath,
                name = name,
                isDirectory = isDir,
                sizeBytes = if (isDir) 0L else info.compressedSizeLong,
                modifiedMs = info.dateModified * 1000L,
                objectHandle = handle
            )
        }.sortedWith(compareByDescending<ExternalFileEntry> { it.isDirectory }.thenBy { it.name.lowercase() })
    }

    override fun readFileBytes(path: String, maxBytes: Int): ByteArray = withOpenedMtp { mtp ->
        val clean = path.trim().trimEnd('/')
        val parent = clean.substringBeforeLast('/', "").ifBlank { "/" }
        val targetName = clean.substringAfterLast('/')
        val storageIds = mtp.storageIds ?: error("No MTP storage accessible on connected Android device")
        val (storageId, folderHandle, _) = resolvePathToHandle(mtp, storageIds, parent)
            ?: error("MTP directory not found: $parent")
        val handles = mtp.getObjectHandles(storageId, 0, folderHandle) ?: error("Empty MTP folder")
        for (h in handles) {
            val info = mtp.getObjectInfo(h) ?: continue
            if (info.name == targetName && info.format != MtpConstants.FORMAT_ASSOCIATION) {
                val len = min(info.compressedSizeLong, maxBytes.toLong()).toInt().coerceAtLeast(0)
                return@withOpenedMtp mtp.getObject(h, len)
                    ?: throw UsbDisconnectedException("MTP object read interrupted for '$path'")
            }
        }
        error("File not found on connected Android MTP device: $path")
    }

    override fun writeFileBytes(
        path: String,
        data: ByteArray,
        append: Boolean,
        createDirs: Boolean
    ): ExternalFileEntry = withOpenedMtp { mtp ->
        val clean = path.trim().trimEnd('/')
        require(clean.isNotEmpty() && clean != "/") { "Invalid MTP file path: $path" }
        val parent = clean.substringBeforeLast('/', "").ifBlank { "/" }
        val targetName = clean.substringAfterLast('/')
        val storageIds = mtp.storageIds ?: error("No MTP storage accessible on connected Android device")
        val (storageId, folderHandle, resolvedBase) = resolveOrMaybeCreateFolder(
            mtp = mtp,
            storageIds = storageIds,
            path = parent,
            createMissing = createDirs
        ) ?: error("MTP directory not found: $parent")

        val existingHandles = mtp.getObjectHandles(storageId, 0, folderHandle) ?: IntArray(0)
        var existingHandle: Int? = null
        var backupBytes: ByteArray? = null
        for (h in existingHandles) {
            val info = mtp.getObjectInfo(h) ?: continue
            if (info.name == targetName) {
                require(info.format != MtpConstants.FORMAT_ASSOCIATION) { "MTP path is a directory: $clean" }
                existingHandle = h
                // Capture bounded backup before deleting so failed replacement can attempt rollback
                val len = min(info.compressedSizeLong, 2L * 1024L * 1024L).toInt().coerceAtLeast(0)
                backupBytes = if (len > 0) mtp.getObject(h, len) ?: ByteArray(0) else ByteArray(0)
                break
            }
        }

        val finalBytes = if (append && existingHandle != null) (backupBytes ?: ByteArray(0)) + data else data

        fun sendPayload(bytesToSend: ByteArray): Int {
            val objInfo = MtpObjectInfo.Builder()
                .setStorageId(storageId)
                .setParent(folderHandle)
                .setName(targetName)
                .setFormat(MtpConstants.FORMAT_UNDEFINED)
                .setCompressedSize(bytesToSend.size.toLong())
                .build()
            val createdInfo = mtp.sendObjectInfo(objInfo)
                ?: throw UsbDisconnectedException("MTP device rejected write metadata for '$targetName'")
            val pipe = ParcelFileDescriptor.createPipe()
            val readSide = pipe[0]
            val writeSide = pipe[1]
            var pipeErr: Throwable? = null
            val writerThread = thread(start = true, name = "mtp-send") {
                try {
                    ParcelFileDescriptor.AutoCloseOutputStream(writeSide).use { out ->
                        out.write(bytesToSend)
                        out.flush()
                    }
                } catch (t: Throwable) {
                    pipeErr = t
                }
            }
            val sentOk = readSide.use { pfd ->
                mtp.sendObject(createdInfo.objectHandle, bytesToSend.size.toLong(), pfd)
            }
            writerThread.join(10_000L)
            pipeErr?.let { throw it }
            if (!sentOk) throw UsbDisconnectedException("MTP sendObject failed for '$targetName'")
            return createdInfo.objectHandle
        }

        if (existingHandle != null) {
            check(mtp.deleteObject(existingHandle)) { "Failed to replace existing MTP object '$targetName'" }
        }

        val newHandle = try {
            sendPayload(finalBytes)
        } catch (t: Throwable) {
            // Attempt restoring previous object bytes if replacement failed after deletion
            if (existingHandle != null && backupBytes != null) {
                runCatching { sendPayload(backupBytes) }
            }
            throw t
        }

        val fullPath = if (resolvedBase == "/") "/$targetName" else "$resolvedBase/$targetName"
        ExternalFileEntry(
            path = fullPath,
            name = targetName,
            isDirectory = false,
            sizeBytes = finalBytes.size.toLong(),
            modifiedMs = System.currentTimeMillis(),
            objectHandle = newHandle
        )
    }

    override fun createDirectory(path: String): ExternalFileEntry = withOpenedMtp { mtp ->
        val clean = path.trim().trimEnd('/').ifBlank { "/" }
        val storageIds = mtp.storageIds ?: error("No MTP storage accessible on connected Android device")
        val (storageId, handle, built) = resolveOrMaybeCreateFolder(
            mtp = mtp,
            storageIds = storageIds,
            path = clean,
            createMissing = true
        ) ?: error("Unable to create MTP directory '$clean'")
        val name = built.substringAfterLast('/').ifBlank { "/" }
        ExternalFileEntry(
            path = built,
            name = name,
            isDirectory = true,
            sizeBytes = 0L,
            modifiedMs = System.currentTimeMillis(),
            objectHandle = handle
        )
    }

    override fun deletePath(path: String): Boolean = withOpenedMtp { mtp ->
        val clean = path.trim().trimEnd('/')
        require(clean.isNotEmpty() && clean != "/") { "Cannot delete MTP root" }
        val parent = clean.substringBeforeLast('/', "").ifBlank { "/" }
        val targetName = clean.substringAfterLast('/')
        val storageIds = mtp.storageIds ?: error("No MTP storage accessible on connected Android device")
        val (storageId, folderHandle, _) = resolvePathToHandle(mtp, storageIds, parent)
            ?: error("MTP directory not found: $parent")
        val handles = mtp.getObjectHandles(storageId, 0, folderHandle) ?: error("MTP folder empty")
        val matchHandle = handles.firstOrNull { mtp.getObjectInfo(it)?.name == targetName }
            ?: error("MTP entry not found: $clean")
        check(mtp.deleteObject(matchHandle)) { "Connected Android MTP device refused delete for '$clean'" }
        true
    }

    private fun resolveOrMaybeCreateFolder(
        mtp: MtpDevice,
        storageIds: IntArray,
        path: String,
        createMissing: Boolean
    ): Triple<Int, Int, String>? {
        val parts = path.trim('/').split('/').filter { it.isNotEmpty() }
        var targetStorage = storageIds.first()
        var partsIdx = 0
        if (storageIds.size > 1 && parts.isNotEmpty()) {
            val matchedStorage = storageIds.firstOrNull { sid ->
                val desc = mtp.getStorageInfo(sid)?.description ?: "Storage_$sid"
                desc.equals(parts.first(), ignoreCase = true)
            }
            if (matchedStorage != null) {
                targetStorage = matchedStorage
                partsIdx = 1
            }
        }
        var parentHandle = -1
        val builtPath = StringBuilder()
        if (storageIds.size > 1 && partsIdx == 1) {
            builtPath.append("/").append(parts.first())
        }
        for (i in partsIdx until parts.size) {
            val seg = parts[i]
            val handles = mtp.getObjectHandles(targetStorage, 0, parentHandle)
            var foundHandle: Int? = null
            if (handles != null) {
                for (h in handles) {
                    val info = mtp.getObjectInfo(h) ?: continue
                    if (info.name == seg && info.format == MtpConstants.FORMAT_ASSOCIATION) {
                        foundHandle = h
                        break
                    }
                }
            }
            if (foundHandle == null) {
                if (!createMissing) return null
                val dirInfo = MtpObjectInfo.Builder()
                    .setStorageId(targetStorage)
                    .setParent(parentHandle)
                    .setName(seg)
                    .setFormat(MtpConstants.FORMAT_ASSOCIATION)
                    .build()
                val created = mtp.sendObjectInfo(dirInfo) ?: return null
                foundHandle = created.objectHandle
            }
            parentHandle = foundHandle
            builtPath.append("/").append(seg)
        }
        return Triple(targetStorage, parentHandle, builtPath.toString().ifEmpty { "/" })
    }

    private fun <T> withOpenedMtp(block: (MtpDevice) -> T): T {
        if (!usbManager.deviceList.containsKey(device.deviceName)) {
            throw UsbDisconnectedException("Connected Android MTP device ${device.productName ?: device.deviceName} disappeared")
        }
        if (!usbManager.hasPermission(device)) {
            throw ExternalPermissionRevokedException("USB permission revoked for Android MTP device ${device.productName ?: device.deviceName}")
        }
        val conn = usbManager.openDevice(device)
            ?: throw UsbDisconnectedException("Cannot open USB-C connection to Android device ${device.productName ?: device.deviceName}")
        val mtp = MtpDevice(device)
        if (!mtp.open(conn)) {
            runCatching { conn.close() }
            throw UsbDisconnectedException("MTP session could not open — ensure connected Android device is set to 'File Transfer (MTP)' in USB settings.")
        }
        return try {
            block(mtp)
        } finally {
            runCatching { mtp.close() }
        }
    }

    private fun resolvePathToHandle(
        mtp: MtpDevice,
        storageIds: IntArray,
        path: String
    ): Triple<Int, Int, String>? {
        val parts = path.trim('/').split('/').filter { it.isNotEmpty() }
        var targetStorage = storageIds.first()
        var partsIdx = 0
        if (storageIds.size > 1 && parts.isNotEmpty()) {
            val matchedStorage = storageIds.firstOrNull { sid ->
                val desc = mtp.getStorageInfo(sid)?.description ?: "Storage_$sid"
                desc.equals(parts.first(), ignoreCase = true)
            }
            if (matchedStorage != null) {
                targetStorage = matchedStorage
                partsIdx = 1
            }
        }

        var parentHandle = -1 // MTP root
        val builtPath = StringBuilder()
        if (storageIds.size > 1 && partsIdx == 1) {
            builtPath.append("/").append(parts.first())
        }
        for (i in partsIdx until parts.size) {
            val seg = parts[i]
            val handles = mtp.getObjectHandles(targetStorage, 0, parentHandle) ?: return null
            var found: MtpObjectInfo? = null
            for (h in handles) {
                val info = mtp.getObjectInfo(h) ?: continue
                if (info.name == seg && info.format == MtpConstants.FORMAT_ASSOCIATION) {
                    found = info
                    parentHandle = h
                    break
                }
            }
            if (found == null) return null
            builtPath.append("/").append(seg)
        }
        return Triple(targetStorage, parentHandle, builtPath.toString().ifEmpty { "/" })
    }
}

object UsbPermissionHelper {
    const val ACTION_USB_PERMISSION = "com.example.os.USB_PERMISSION"

    fun buildPermissionPendingIntent(context: Context): PendingIntent {
        val intent = Intent(ACTION_USB_PERMISSION).setPackage(context.packageName)
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
        return PendingIntent.getBroadcast(context, 4901, intent, flags)
    }

    fun registerUsbReceiver(
        context: Context,
        onPermissionResult: (UsbDevice?, Boolean) -> Unit,
        onTopologyChanged: () -> Unit
    ): BroadcastReceiver {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                when (intent?.action) {
                    ACTION_USB_PERMISSION -> {
                        val dev = extractUsbDevice(intent)
                        val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
                        onPermissionResult(dev, granted)
                    }
                    UsbManager.ACTION_USB_DEVICE_ATTACHED,
                    UsbManager.ACTION_USB_DEVICE_DETACHED -> onTopologyChanged()
                }
            }
        }
        val filter = IntentFilter().apply {
            addAction(ACTION_USB_PERMISSION)
            addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
        }
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        return receiver
    }

    @Suppress("DEPRECATION")
    private fun extractUsbDevice(intent: Intent): UsbDevice? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
        } else {
            intent.getParcelableExtra(UsbManager.EXTRA_DEVICE)
        }
    }
}
