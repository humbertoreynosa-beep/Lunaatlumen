package com.example.os

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.background.BackgroundOperationStore
import com.example.background.HeadlessCapabilityBridge
import com.example.capabilities.CapabilityChannel
import com.example.capabilities.CapabilityInvocationContext
import com.example.capabilities.CapabilityRegistry
import com.example.capabilities.OsEnvironmentStore
import com.example.capabilities.SandboxedProcessManager
import com.example.capabilities.WorkspaceSnapshotStore
import com.example.data.persistence.AtomicFileStore
import com.example.data.repository.LocalWorkspaceRepository
import com.example.domain.AutonomousJournalStore
import com.example.domain.DirectorJournalStore
import com.example.domain.LunaExecutionLedgerStore
import com.example.domain.TerminalSessionState
import com.example.domain.TerminalWorkspaceSnapshot
import com.example.domain.WorkspaceTerminalEngine
import kotlinx.coroutines.runBlocking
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
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@LooperMode(LooperMode.Mode.INSTRUMENTATION_TEST)
class ReliabilityAndAccountabilityTest {

    private lateinit var context: Context
    private lateinit var tempDir: File

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        tempDir = File(System.getProperty("java.io.tmpdir"), "luna_reliability_${UUID.randomUUID()}").apply {
            mkdirs()
        }
        CapabilityRegistry.clearEvents()
    }

    @After
    fun tearDown() {
        tempDir.deleteRecursively()
    }

    private class FaultyBlockDevice(
        private val delegate: BlockDevice
    ) : BlockDevice {
        @Volatile
        var connected: Boolean = true

        @Volatile
        var failReads: Boolean = false

        @Volatile
        var failWrites: Boolean = false

        @Volatile
        var writeInterceptor: ((lba: Long, data: ByteArray) -> Unit)? = null

        override val sectorSize: Int get() = delegate.sectorSize
        override val totalSectors: Long get() = delegate.totalSectors
        override val isConnected: Boolean get() = connected

        override fun readSectors(lba: Long, count: Int): ByteArray {
            if (!connected || failReads) {
                throw UsbDisconnectedException("Simulated USB disconnect during read at LBA $lba")
            }
            return delegate.readSectors(lba, count)
        }

        override fun writeSectors(lba: Long, data: ByteArray) {
            if (!connected || failWrites) {
                throw UsbDisconnectedException("Simulated USB disconnect during write at LBA $lba")
            }
            writeInterceptor?.invoke(lba, data)
            delegate.writeSectors(lba, data)
        }

        override fun close() {
            delegate.close()
        }
    }

    private class FakeUsbMtpSession(
        private val host: FakeUsbHostBackend
    ) : UsbMtpSession {
        private val files = linkedMapOf("/DCIM/readme.txt" to "initial_mtp_data".toByteArray(Charsets.UTF_8))
        private val dirs = linkedSetOf("/", "/DCIM")

        @Volatile
        var failNextWrite: Boolean = false

        override fun inspectCapacity(): Pair<Long, Long> {
            host.requireMtpLiveAndPermitted()
            return 64_000_000L to 32_000_000L
        }

        override fun listDirectory(path: String): List<ExternalFileEntry> {
            host.requireMtpLiveAndPermitted()
            val norm = ExternalStorageBridge.normalizeExtPath(path)
            val entries = mutableListOf<ExternalFileEntry>()
            dirs.filter { it != "/" && it.substringBeforeLast('/').ifBlank { "/" } == norm }.forEach { d ->
                entries += ExternalFileEntry(d, d.substringAfterLast('/'), true, 0L, 1000L)
            }
            files.filter { (p, _) -> p.substringBeforeLast('/').ifBlank { "/" } == norm }.forEach { (p, b) ->
                entries += ExternalFileEntry(p, p.substringAfterLast('/'), false, b.size.toLong(), 1000L)
            }
            return entries
        }

        override fun readFileBytes(path: String, maxBytes: Int): ByteArray {
            host.requireMtpLiveAndPermitted()
            val norm = ExternalStorageBridge.normalizeExtPath(path)
            val bytes = files[norm] ?: throw IllegalArgumentException("MTP file not found: $norm")
            return if (bytes.size > maxBytes) bytes.copyOf(maxBytes) else bytes.copyOf()
        }

        override fun writeFileBytes(path: String, data: ByteArray, append: Boolean, createDirs: Boolean): ExternalFileEntry {
            host.requireMtpLiveAndPermitted()
            val norm = ExternalStorageBridge.normalizeExtPath(path)
            val prev = files[norm]
            val payload = if (append && prev != null) prev + data else data.copyOf()
            if (failNextWrite) {
                failNextWrite = false
                throw UsbDisconnectedException("Simulated MTP sendObject partial transfer failure (rolled back)")
            }
            val parent = norm.substringBeforeLast('/').ifBlank { "/" }
            if (createDirs && parent != "/") dirs += parent
            files[norm] = payload
            return ExternalFileEntry(norm, norm.substringAfterLast('/'), false, payload.size.toLong(), System.currentTimeMillis())
        }

        override fun createDirectory(path: String): ExternalFileEntry {
            host.requireMtpLiveAndPermitted()
            val norm = ExternalStorageBridge.normalizeExtPath(path)
            dirs += norm
            return ExternalFileEntry(norm, norm.substringAfterLast('/'), true, 0L, System.currentTimeMillis())
        }

        override fun deletePath(path: String): Boolean {
            host.requireMtpLiveAndPermitted()
            val norm = ExternalStorageBridge.normalizeExtPath(path)
            return files.remove(norm) != null || dirs.remove(norm)
        }
    }

    private class FakeUsbHostBackend(
        flashDiskImage: ByteArray
    ) : UsbHostBackend {
        @Volatile
        var flashAttached: Boolean = false

        @Volatile
        var flashPermitted: Boolean = true

        @Volatile
        var mtpAttached: Boolean = false

        @Volatile
        var mtpPermitted: Boolean = false

        val flashBlock = FaultyBlockDevice(MemoryBlockDevice(flashDiskImage))
        val mtpSession = FakeUsbMtpSession(this)

        fun requireMtpLiveAndPermitted() {
            if (!mtpAttached) throw UsbDisconnectedException("Android MTP device #202 disappeared")
            if (!mtpPermitted) throw ExternalPermissionRevokedException("MTP USB permission revoked by user/system")
        }

        override fun discoverDevices(): List<DiscoveredUsbDevice> {
            val out = mutableListOf<DiscoveredUsbDevice>()
            if (flashAttached) {
                out += DiscoveredUsbDevice(
                    usbDeviceId = 101,
                    kind = UsbTransportKind.MASS_STORAGE_FLASH,
                    label = "USB-C Flash 101",
                    vendorId = 0x0781,
                    productId = 0x5583,
                    hasPermission = flashPermitted
                )
            }
            if (mtpAttached) {
                out += DiscoveredUsbDevice(
                    usbDeviceId = 202,
                    kind = UsbTransportKind.MTP_ANDROID,
                    label = "Pixel USB-C MTP",
                    vendorId = 0x18D1,
                    productId = 0x4EE1,
                    hasPermission = mtpPermitted
                )
            }
            return out
        }

        override fun hasPermission(usbDeviceId: Int): Boolean = when (usbDeviceId) {
            101 -> flashAttached && flashPermitted
            202 -> mtpAttached && mtpPermitted
            else -> false
        }

        override fun requestPermission(usbDeviceId: Int): Boolean {
            return when (usbDeviceId) {
                101 -> if (flashAttached) { flashPermitted = true; true } else false
                202 -> if (mtpAttached) { mtpPermitted = true; true } else false
                else -> false
            }
        }

        override fun openMassStorageBlockDevice(usbDeviceId: Int): BlockDevice {
            if (usbDeviceId != 101 || !flashAttached) throw UsbDisconnectedException("USB Flash #101 disconnected")
            if (!flashPermitted) throw ExternalPermissionRevokedException("USB Flash #101 permission denied")
            return flashBlock
        }

        override fun openMtpSession(usbDeviceId: Int): UsbMtpSession {
            requireMtpLiveAndPermitted()
            return mtpSession
        }
    }

    private fun buildSyntheticFat32DiskImage(): ByteArray {
        val sectorSize = 512
        val partStart = 1L
        val rsvdSectors = 2
        val numFats = 1
        val fatSectors = 2
        val totalVolumeSectors = 64
        val img = ByteArray((1 + totalVolumeSectors) * sectorSize)

        fun putU16(off: Int, v: Int) {
            img[off] = (v and 0xFF).toByte()
            img[off + 1] = ((v ushr 8) and 0xFF).toByte()
        }

        fun putU32(off: Int, v: Long) {
            ByteBuffer.wrap(img, off, 4).order(ByteOrder.LITTLE_ENDIAN).putInt(v.toInt())
        }

        val partBase = 446
        img[partBase + 4] = 0x0C.toByte()
        putU32(partBase + 8, partStart)
        putU32(partBase + 12, totalVolumeSectors.toLong())
        putU16(510, 0xAA55)

        val vbr = partStart.toInt() * sectorSize
        img[vbr] = 0xEB.toByte()
        img[vbr + 1] = 0x58
        img[vbr + 2] = 0x90.toByte()
        putU16(vbr + 11, sectorSize)
        img[vbr + 13] = 1
        putU16(vbr + 14, rsvdSectors)
        img[vbr + 16] = numFats.toByte()
        putU32(vbr + 32, totalVolumeSectors.toLong())
        putU32(vbr + 36, fatSectors.toLong())
        putU32(vbr + 44, 2L)
        "LUNA_USB   ".toByteArray(Charsets.US_ASCII).copyInto(img, vbr + 71)
        "FAT32   ".toByteArray(Charsets.US_ASCII).copyInto(img, vbr + 82)
        putU16(vbr + 510, 0xAA55)

        val fatOff = (partStart.toInt() + rsvdSectors) * sectorSize
        val eof = 0x0FFFFFFFL
        putU32(fatOff + 0 * 4, 0x0FFFFFF8L)
        putU32(fatOff + 1 * 4, eof)
        putU32(fatOff + 2 * 4, eof)
        putU32(fatOff + 3 * 4, eof)
        putU32(fatOff + 4 * 4, eof)
        putU32(fatOff + 5 * 4, eof)

        val firstDataSector = partStart.toInt() + rsvdSectors + numFats * fatSectors
        fun clusterOffset(clus: Int): Int = (firstDataSector + (clus - 2)) * sectorSize

        fun writeLfnSlot(entryOff: Int, seqByte: Int, text: String) {
            img[entryOff] = seqByte.toByte()
            img[entryOff + 11] = 0x0F
            val padded = CharArray(13) { idx ->
                when {
                    idx < text.length -> text[idx]
                    idx == text.length -> '\u0000'
                    else -> '\uFFFF'
                }
            }
            val indices = listOf(1, 3, 5, 7, 9, 14, 16, 18, 20, 22, 24, 28, 30)
            indices.forEachIndexed { idx, bytePos -> putU16(entryOff + bytePos, padded[idx].code) }
        }

        val rootOff = clusterOffset(2)
        writeLfnSlot(rootOff, 0x42, "ort.json")
        writeLfnSlot(rootOff + 32, 0x01, "telemetry_rep")
        val file1Off = rootOff + 64
        "TELEME~1JSO".toByteArray(Charsets.US_ASCII).copyInto(img, file1Off)
        img[file1Off + 11] = 0x20
        putU16(file1Off + 26, 3)
        val jsonBytes = """{"usb":true,"count":42}""".toByteArray(Charsets.UTF_8)
        putU32(file1Off + 28, jsonBytes.size.toLong())
        jsonBytes.copyInto(img, clusterOffset(3))

        val dirOff = rootOff + 96
        "DOCS       ".toByteArray(Charsets.US_ASCII).copyInto(img, dirOff)
        img[dirOff + 11] = 0x10
        putU16(dirOff + 26, 4)

        val docsOff = clusterOffset(4)
        "NOTES   TXT".toByteArray(Charsets.US_ASCII).copyInto(img, docsOff)
        img[docsOff + 11] = 0x20
        putU16(docsOff + 26, 5)
        val noteBytes = "Hello from FAT32 USB-C Flash Drive".toByteArray(Charsets.UTF_8)
        putU32(docsOff + 28, noteBytes.size.toLong())
        noteBytes.copyInto(img, clusterOffset(5))

        return img
    }

    private fun createBridge(
        extBridge: ExternalStorageBridge,
        ledgerDir: File = File(tempDir, "ledger"),
        repoDir: File = File(tempDir, "repo")
    ): HeadlessCapabilityBridge {
        val repo = LocalWorkspaceRepository(storageDir = repoDir)
        runBlocking { repo.ensureWorkspaceAndSeed("rel_user", "Reliability Tester") }
        val snapDir = File(tempDir, "snap").apply { mkdirs() }
        val envStore = OsEnvironmentStore(File(tempDir, "env").apply { mkdirs() })
        val snapStore = WorkspaceSnapshotStore(snapDir)
        val procMgr = SandboxedProcessManager(snapDir, snapStore, envStore)
        return HeadlessCapabilityBridge(
            repository = repo,
            userId = "rel_user",
            userDisplayName = "Reliability Tester",
            userEmail = "rel@example.com",
            snapshotStore = snapStore,
            processManager = procMgr,
            osEnvStore = envStore,
            backgroundStore = BackgroundOperationStore(File(tempDir, "bg").apply { mkdirs() }),
            directorJournalStore = DirectorJournalStore(File(tempDir, "dir").apply { mkdirs() }),
            autonomousJournalStore = AutonomousJournalStore(File(tempDir, "dir").apply { mkdirs() }),
            sandboxRootDir = snapDir,
            externalStorageBridge = extBridge,
            executionLedgerStore = LunaExecutionLedgerStore(ledgerDir)
        )
    }

    @Test
    fun storageIntegrityInterruptedWritesNeverCorruptExistingFiles() {
        // 1. AtomicFileStore interrupted write leaves existing file untouched & cleans .tmp
        val atomicFile = File(tempDir, "atomic_state.json")
        AtomicFileStore.writeTextAtomic(atomicFile, """{"version":1,"safe":true}""")
        val thrownAtomic = runCatching {
            AtomicFileStore.writeBytesAtomic(
                target = atomicFile,
                bytes = """{"version":2,"corrupt":true}""".toByteArray(),
                afterStageHook = { throw IllegalStateException("Simulated crash before swap") }
            )
        }
        assertTrue(thrownAtomic.isFailure)
        assertEquals("""{"version":1,"safe":true}""", AtomicFileStore.readTextOrNull(atomicFile))
        assertFalse(File(tempDir, "atomic_state.json.tmp").exists())

        // Also prove .bak recovery if target gets corrupted externally
        AtomicFileStore.writeTextAtomic(atomicFile, """{"version":2,"healthy":true}""")
        atomicFile.writeText("{BROKEN_JSON")
        val recovered = AtomicFileStore.readTextWithRecovery(atomicFile, validateJson = true)
        assertTrue(recovered.recoveredFromBackup)
        assertEquals("""{"version":1,"safe":true}""", recovered.text)

        // 2. External local storage (/AppExternal) interrupted write preserves original bytes
        val extBridge = ExternalStorageBridge(context, storageDir = File(tempDir, "ext_storage"))
        val initialWrite = extBridge.writeFile(
            deviceId = "local_primary",
            path = "/AppExternal/guarded_file.txt",
            contentBytes = "ORIGINAL_SAFE_CONTENT".toByteArray(),
            append = false,
            createDirs = true
        )
        assertTrue(initialWrite.isSuccess)

        extBridge.externalWriteStageHook = { _, _ ->
            throw IOException("Simulated power drop during external staging")
        }
        val interruptedExt = extBridge.writeFile(
            deviceId = "local_primary",
            path = "/AppExternal/guarded_file.txt",
            contentBytes = "PARTIAL_OVERWRITE_NEVER_VISIBLE".toByteArray(),
            append = false,
            createDirs = true
        )
        assertTrue(interruptedExt.isFailure)
        extBridge.externalWriteStageHook = null

        val readBackLocal = extBridge.readFile("local_primary", "/AppExternal/guarded_file.txt")
        assertEquals("ORIGINAL_SAFE_CONTENT", readBackLocal.getOrThrow().textContent)

        // Ensure listing hides temp staging files
        val lsLocal = extBridge.listFiles("local_primary", "/AppExternal").getOrThrow()
        assertFalse(lsLocal.any { it.name.contains(".luna_tmp") || it.name.contains(".luna_swap_bak") })

        // 3. FAT32 USB-C volume Copy-on-Write interrupted payload / directory writes preserve existing file
        val faultyFatDev = FaultyBlockDevice(MemoryBlockDevice(buildSyntheticFat32DiskImage()))
        val reader = Fat32VolumeReader.mount(faultyFatDev).getOrThrow()

        // First interrupt when writing data cluster (after FAT allocation, payload sector write throws)
        faultyFatDev.writeInterceptor = { lba, _ ->
            // Cluster 6+ in synthetic image starts at sector 1 + 2 + 2 + (6 - 2) = 9
            if (lba >= 9L) {
                throw UsbDisconnectedException("Mid-payload USB write drop at LBA $lba")
            }
        }
        val interruptedFat1 = runCatching {
            reader.writeFile("/DOCS/NOTES.TXT", "NEW_TRUNCATED_CONTENT".toByteArray())
        }
        assertTrue(interruptedFat1.isFailure)
        faultyFatDev.writeInterceptor = null
        assertEquals(
            "Hello from FAT32 USB-C Flash Drive",
            reader.readFileBytes("/DOCS/NOTES.TXT").toString(Charsets.UTF_8)
        )

        // Second interrupt specifically on DOCS directory entry sector (cluster 4 -> LBA 7) AFTER new payload clusters succeeded
        faultyFatDev.writeInterceptor = { lba, _ ->
            if (lba == 7L) {
                throw UsbDisconnectedException("Mid-directory SFN update drop at LBA 7")
            }
        }
        val interruptedFat2 = runCatching {
            reader.writeFile("/DOCS/NOTES.TXT", "REPLACED_SHOULD_ROLLBACK".toByteArray())
        }
        assertTrue(interruptedFat2.isFailure)
        faultyFatDev.writeInterceptor = null
        assertEquals(
            "Hello from FAT32 USB-C Flash Drive",
            reader.readFileBytes("/DOCS/NOTES.TXT").toString(Charsets.UTF_8)
        )
    }

    @Test
    fun usbDisconnectDuringReadsAndWritesRecoversSafelyOnReconnect(): Unit = runBlocking {
        val backend = FakeUsbHostBackend(buildSyntheticFat32DiskImage())
        backend.flashAttached = true
        backend.flashPermitted = true

        val extBridge = ExternalStorageBridge(
            context = context,
            storageDir = File(tempDir, "ext_usb_rel"),
            usbBackend = backend
        )
        val capBridge = createBridge(extBridge)
        val ctx = CapabilityInvocationContext(CapabilityChannel.INTERNAL_HARNESS, capBridge)

        // Mount virtual faulty FAT32 block device as well to verify mid-transfer handle state & flow updates
        val faultyDev = FaultyBlockDevice(MemoryBlockDevice(buildSyntheticFat32DiskImage()))
        val mountedVirtual = extBridge.mountVirtualFat32Device(
            deviceId = "usb_virtual_1",
            label = "Faulty USB-C Flash",
            kind = ExternalDeviceKind.USB_FLASH_DRIVE,
            blockDevice = faultyDev
        )
        assertTrue(mountedVirtual.isSuccess)

        // Baseline read & write succeed
        val initWrite = CapabilityRegistry.invoke(
            "ext.write",
            mapOf("device_id" to "usb_virtual_1", "path" to "/DOCS/NOTES.TXT", "content" to "STABLE_V1"),
            ctx
        )
        assertTrue(initWrite.summary, initWrite.ok)

        // Simulate disconnect during write and read on virtual block device
        faultyDev.connected = false
        val failedWrite = CapabilityRegistry.invoke(
            "ext.write",
            mapOf("device_id" to "usb_virtual_1", "path" to "/DOCS/NOTES.TXT", "content" to "LOST_WRITE"),
            ctx
        )
        assertFalse(failedWrite.ok)
        assertEquals("USB_DISCONNECTED", failedWrite.errorCode)

        val failedRead = CapabilityRegistry.invoke(
            "ext.read",
            mapOf("device_id" to "usb_virtual_1", "path" to "/DOCS/NOTES.TXT"),
            ctx
        )
        assertFalse(failedRead.ok)
        assertEquals("USB_DISCONNECTED", failedRead.errorCode)

        val devOffline = extBridge.devicesFlow.value.first { it.deviceId == "usb_virtual_1" }
        assertFalse(devOffline.readable)
        assertFalse(devOffline.writable)

        // Reconnect and verify original data preserved + future operations succeed
        faultyDev.connected = true
        extBridge.refreshDevices()
        val recoveredRead = CapabilityRegistry.invoke(
            "ext.read",
            mapOf("device_id" to "usb_virtual_1", "path" to "/DOCS/NOTES.TXT"),
            ctx
        )
        assertTrue(recoveredRead.summary, recoveredRead.ok)
        assertEquals("STABLE_V1", recoveredRead.data["content"])

        val recoveredWrite = CapabilityRegistry.invoke(
            "ext.write",
            mapOf("device_id" to "usb_virtual_1", "path" to "/DOCS/NOTES.TXT", "content" to "RECOVERED_V2"),
            ctx
        )
        assertTrue(recoveredWrite.summary, recoveredWrite.ok)
        assertEquals(
            "RECOVERED_V2",
            CapabilityRegistry.invoke("ext.read", mapOf("device_id" to "usb_virtual_1", "path" to "/DOCS/NOTES.TXT"), ctx).data["content"]
        )

        // Also test live UsbHostBackend usb_101 physical unplug & replug
        val usbRead1 = CapabilityRegistry.invoke(
            "ext.read",
            mapOf("device_id" to "usb_101", "path" to "/telemetry_report.json"),
            ctx
        )
        assertTrue(usbRead1.summary, usbRead1.ok)

        backend.flashAttached = false
        val usbReadDisconn = CapabilityRegistry.invoke(
            "ext.read",
            mapOf("device_id" to "usb_101", "path" to "/telemetry_report.json"),
            ctx
        )
        assertFalse(usbReadDisconn.ok)
        assertEquals("USB_DISCONNECTED", usbReadDisconn.errorCode)
        assertFalse(extBridge.devicesFlow.value.any { it.deviceId == "usb_101" })

        backend.flashAttached = true
        extBridge.refreshDevices()
        val usbReadReconn = CapabilityRegistry.invoke(
            "ext.read",
            mapOf("device_id" to "usb_101", "path" to "/telemetry_report.json"),
            ctx
        )
        assertTrue(usbReadReconn.summary, usbReadReconn.ok)
    }

    @Test
    fun mtpDeviceDisappearanceAndPermissionChangesAreHandledCleanly(): Unit = runBlocking {
        val backend = FakeUsbHostBackend(buildSyntheticFat32DiskImage())
        backend.mtpAttached = true
        backend.mtpPermitted = true

        val extBridge = ExternalStorageBridge(
            context = context,
            storageDir = File(tempDir, "ext_mtp_rel"),
            usbBackend = backend
        )
        val capBridge = createBridge(extBridge)
        val ctx = CapabilityInvocationContext(CapabilityChannel.INTERNAL_HARNESS, capBridge)

        // Connected + permitted read works
        val initialRead = CapabilityRegistry.invoke(
            "ext.read",
            mapOf("device_id" to "mtp_202", "path" to "/DCIM/readme.txt"),
            ctx
        )
        assertTrue(initialRead.summary, initialRead.ok)
        assertEquals("initial_mtp_data", initialRead.data["content"])

        // 1. Permission revoked at runtime -> structured EXT_PERMISSION_REVOKED & grant prompt metadata
        backend.mtpPermitted = false
        val revokedRead = CapabilityRegistry.invoke(
            "ext.read",
            mapOf("device_id" to "mtp_202", "path" to "/DCIM/readme.txt"),
            ctx
        )
        assertFalse(revokedRead.ok)
        assertEquals("EXT_PERMISSION_REVOKED", revokedRead.errorCode)

        val mtpStateRevoked = extBridge.devicesFlow.value.first { it.deviceId == "mtp_202" }
        assertFalse(mtpStateRevoked.readable)
        assertTrue(mtpStateRevoked.requiresGrant)
        assertEquals("usb_permission", mtpStateRevoked.grantAction)

        // 2. Re-grant permission via ext.mount grant -> recovers cleanly
        val regrant = CapabilityRegistry.invoke(
            "ext.mount",
            mapOf("action" to "grant", "target" to "mtp_202"),
            ctx
        )
        assertTrue(regrant.summary, regrant.ok)
        val mtpStateGranted = extBridge.devicesFlow.value.first { it.deviceId == "mtp_202" }
        assertTrue(mtpStateGranted.readable)
        assertTrue(mtpStateGranted.writable)
        assertFalse(mtpStateGranted.requiresGrant)

        // 3. Partial MTP transfer failure preserves prior object bytes
        backend.mtpSession.failNextWrite = true
        val failedMtpWrite = CapabilityRegistry.invoke(
            "ext.write",
            mapOf("device_id" to "mtp_202", "path" to "/DCIM/readme.txt", "content" to "CORRUPTED_PARTIAL"),
            ctx
        )
        assertFalse(failedMtpWrite.ok)
        assertEquals("USB_DISCONNECTED", failedMtpWrite.errorCode)
        val intactRead = CapabilityRegistry.invoke(
            "ext.read",
            mapOf("device_id" to "mtp_202", "path" to "/DCIM/readme.txt"),
            ctx
        )
        assertTrue(intactRead.ok)
        assertEquals("initial_mtp_data", intactRead.data["content"])

        // 4. Connected Android MTP device disappears completely
        backend.mtpAttached = false
        val disappearedWrite = CapabilityRegistry.invoke(
            "ext.write",
            mapOf("device_id" to "mtp_202", "path" to "/DCIM/readme.txt", "content" to "AFTER_UNPLUG"),
            ctx
        )
        assertFalse(disappearedWrite.ok)
        assertEquals("USB_DISCONNECTED", disappearedWrite.errorCode)
        assertFalse(extBridge.devicesFlow.value.any { it.deviceId == "mtp_202" })
    }

    @Test
    fun agentDelegationCannotCreateDuplicateSideEffectsAcrossRetriesOrRestarts(): Unit = runBlocking {
        val extBridge = ExternalStorageBridge(context, storageDir = File(tempDir, "ext_dedup"))
        val ledgerDir = File(tempDir, "dedup_ledger").apply { mkdirs() }
        val repoDir = File(tempDir, "dedup_repo").apply { mkdirs() }

        val bridge1 = createBridge(extBridge, ledgerDir = ledgerDir, repoDir = repoDir)
        val ctx1 = CapabilityInvocationContext(CapabilityChannel.INTERNAL_HARNESS, bridge1)

        // Workspace append with idempotency_key
        val ws1 = CapabilityRegistry.invoke(
            "core.delegate_agent",
            mapOf(
                "role" to "coder_engineer",
                "task" to "Append audit line once",
                "capability_id" to "fs.write_file",
                "capability_args" to mapOf(
                    "path" to "dedup_log.txt",
                    "content" to "LINE_ONE",
                    "append" to true,
                    "create_if_missing" to true
                ),
                "idempotency_key" to "ws_append_once_42"
            ),
            ctx1
        )
        assertTrue(ws1.summary, ws1.ok)
        assertTrue(ws1.mutated)
        assertEquals(false, ws1.data["deduplicated"])

        // Instantiate fresh bridge backed by same repo + ledger (simulating restart/retry)
        val bridge2 = createBridge(extBridge, ledgerDir = ledgerDir, repoDir = repoDir)
        val ctx2 = CapabilityInvocationContext(CapabilityChannel.INTERNAL_HARNESS, bridge2)
        val ws2 = CapabilityRegistry.invoke(
            "core.delegate_agent",
            mapOf(
                "role" to "coder_engineer",
                "task" to "Append audit line once",
                "capability_id" to "fs.write_file",
                "capability_args" to mapOf(
                    "path" to "dedup_log.txt",
                    "content" to "LINE_ONE",
                    "append" to true,
                    "create_if_missing" to true
                ),
                "idempotency_key" to "ws_append_once_42"
            ),
            ctx2
        )
        assertTrue(ws2.summary, ws2.ok)
        assertFalse("Deduplicated retry must report mutated=false", ws2.mutated)
        assertEquals(true, ws2.data["deduplicated"])

        val wsContent = bridge2.readNodePlainText(bridge2.resolveNode("dedup_log.txt")!!)
        assertEquals(1, wsContent.split("LINE_ONE").size - 1)

        // External append with idempotency_key
        val ext1 = CapabilityRegistry.invoke(
            "core.delegate_agent",
            mapOf(
                "role" to "external_bridge",
                "task" to "Append external entry once",
                "capability_id" to "ext.write",
                "capability_args" to mapOf(
                    "device_id" to "local_primary",
                    "path" to "/AppExternal/dedup_ext.txt",
                    "content" to "EXT_EVENT",
                    "append" to true,
                    "create_dirs" to true
                ),
                "idempotency_key" to "ext_append_once_99"
            ),
            ctx1
        )
        assertTrue(ext1.summary, ext1.ok)

        val ext2 = CapabilityRegistry.invoke(
            "core.delegate_agent",
            mapOf(
                "role" to "external_bridge",
                "task" to "Append external entry once",
                "capability_id" to "ext.write",
                "capability_args" to mapOf(
                    "device_id" to "local_primary",
                    "path" to "/AppExternal/dedup_ext.txt",
                    "content" to "EXT_EVENT",
                    "append" to true,
                    "create_dirs" to true
                ),
                "idempotency_key" to "ext_append_once_99"
            ),
            ctx2
        )
        assertTrue(ext2.summary, ext2.ok)
        assertEquals(true, ext2.data["deduplicated"])

        val extContent = extBridge.readFile("local_primary", "/AppExternal/dedup_ext.txt").getOrThrow().textContent
        assertEquals(1, extContent.split("EXT_EVENT").size - 1)
    }

    @Test
    fun interruptedObjectivesResumeWithoutRepeatingCompletedActionsAndAccountForAll7Dimensions(): Unit = runBlocking {
        val faultyUsb = FaultyBlockDevice(MemoryBlockDevice(buildSyntheticFat32DiskImage()))
        faultyUsb.connected = true

        val extBridge = ExternalStorageBridge(context, storageDir = File(tempDir, "ext_resume"))
        val ledgerDir = File(tempDir, "resume_ledger").apply { mkdirs() }
        val repoDir = File(tempDir, "resume_repo").apply { mkdirs() }
        val mountRes = extBridge.mountVirtualFat32Device(
            deviceId = "usb_flash_res",
            label = "Resume USB Flash",
            kind = ExternalDeviceKind.USB_FLASH_DRIVE,
            blockDevice = faultyUsb
        )
        assertTrue(mountRes.isSuccess)

        // Simulate USB disconnect right before objective execution -> external steps remain unfinished while workspace steps finish cleanly
        faultyUsb.connected = false
        extBridge.refreshDevices()

        val bridge1 = createBridge(extBridge, ledgerDir = ledgerDir, repoDir = repoDir)
        val ctx1 = CapabilityInvocationContext(CapabilityChannel.INTERNAL_HARNESS, bridge1)

        val objId = "obj_resume_verify_01"
        val objectiveText = "Audit workspace files, list /mnt/usb_flash_res, write resume_report.md, and write /mnt/usb_flash_res/synced.txt content='RESUMED_OK'"

        val firstRun = CapabilityRegistry.invoke(
            "core.execute_objective",
            mapOf(
                "objective" to objectiveText,
                "objective_id" to objId,
                "max_rounds" to 1
            ),
            ctx1
        )
        // Expected partial failure because usb_flash_res is disconnected during external steps
        assertFalse(firstRun.ok)

        val explainMid = CapabilityRegistry.invoke("core.explain", mapOf("objective_id" to objId), ctx1)
        assertTrue(explainMid.ok)
        assertEquals("partial", explainMid.data["status"])
        val unfinishedMid = (explainMid.data["unfinished_steps"] as? List<*>).orEmpty()
        assertTrue("Expected unfinished external steps while disconnected", unfinishedMid.isNotEmpty())
        assertTrue(
            (explainMid.data["accountability_text"] as String).contains("Remaining Unfinished Work:")
        )

        // Verify workspace deliverable was written once already
        val createdDeliverable = bridge1.resolveNode("resume_report.md")
        assertNotNull(createdDeliverable)

        // Clear event bus to track exact capabilities invoked on RESUME across a fresh bridge
        CapabilityRegistry.clearEvents()
        faultyUsb.connected = true
        extBridge.refreshDevices()

        val bridge2 = createBridge(extBridge, ledgerDir = ledgerDir, repoDir = repoDir)
        val ctx2 = CapabilityInvocationContext(CapabilityChannel.INTERNAL_HARNESS, bridge2)

        val resumedRun = CapabilityRegistry.invoke(
            "core.resume_objective",
            mapOf("objective_id" to objId),
            ctx2
        )
        assertTrue(resumedRun.summary, resumedRun.ok)
        assertEquals(true, resumedRun.data["resumed"])
        assertEquals("completed", resumedRun.data["status"])
        assertEquals(0, resumedRun.data["unfinished_count"])

        val skippedSteps = (resumedRun.data["skipped_completed_steps"] as? List<*>).orEmpty().map { (it as Number).toInt() }
        assertTrue("Already completed steps should be skipped cleanly: $skippedSteps", skippedSteps.isNotEmpty())

        // Prove already-completed fs.write_file and fs.read_tree did NOT execute again on resume
        val invokedOnResume = CapabilityRegistry.eventsFlow.value.map { it.capabilityId }
        assertFalse("Completed fs.write_file must NOT repeat on resume", "fs.write_file" in invokedOnResume)
        assertFalse("Completed fs.read_tree must NOT repeat on resume", "fs.read_tree" in invokedOnResume)
        assertTrue("Unfinished ext.write MUST execute on resume", "ext.write" in invokedOnResume)

        // Verify the external file written during resume exists with exact content
        val extReadBack = extBridge.readFile("usb_flash_res", "/synced.txt").getOrThrow()
        assertEquals("RESUMED_OK", extReadBack.textContent)

        // Verify ALL 7 Accountability Dimensions via core.explain and `luna explain` CLI
        val explainFinal = CapabilityRegistry.invoke("core.explain", mapOf("objective_id" to objId), ctx2)
        assertTrue(explainFinal.ok)
        assertEquals(objId, explainFinal.data["objective_id"])
        assertEquals(objectiveText, explainFinal.data["objective"])
        assertEquals("completed", explainFinal.data["status"])
        assertEquals(0, explainFinal.data["unfinished_count"])

        @Suppress("UNCHECKED_CAST")
        val actions = explainFinal.data["actions"] as List<Map<String, Any?>>
        assertTrue(actions.size >= 3)

        val extWriteRecord = actions.first { it["capability_id"] == "ext.write" }
        // 1. Objective
        assertEquals(objId, extWriteRecord["initiating_objective_id"])
        assertEquals(objectiveText, extWriteRecord["initiating_objective"])
        // 2. Specialist
        assertEquals("external_bridge", extWriteRecord["specialist_role"])
        assertEquals("ext.write", extWriteRecord["capability_id"])
        // 3. Resources accessed
        val resources = extWriteRecord["resources_accessed"] as List<*>
        assertTrue("Expected /mnt/usb_flash_res/synced.txt in $resources", resources.any { it.toString().contains("/mnt/usb_flash_res/synced.txt") })
        // 4. Authorization
        @Suppress("UNCHECKED_CAST")
        val auth = extWriteRecord["authorization"] as Map<String, Any?>
        assertEquals(true, auth["permitted"])
        assertTrue((auth["basis"] as String).isNotBlank())
        assertEquals("internal_harness", auth["channel"])
        // 5. What changed
        assertEquals(true, extWriteRecord["mutated"])
        assertTrue((extWriteRecord["changes_summary"] as String).isNotBlank())
        assertTrue((extWriteRecord["sha256"] as? String).orEmpty().isNotBlank())
        // 6. Verified
        assertEquals(true, extWriteRecord["verified"])
        assertTrue((extWriteRecord["verification_detail"] as String).contains("Verified read-back"))
        // 7. Unfinished remaining
        assertEquals(emptyList<String>(), extWriteRecord["unfinished_at_record"])

        // CLI check: `luna explain obj_resume_verify_01`
        val snap = TerminalWorkspaceSnapshot(
            userDisplayName = "Reliability Tester",
            userEmail = "rel@example.com",
            activeSpaceLabel = "Code",
            activeCodeNode = null,
            nodes = emptyList(),
            contentProvider = { it.content },
            isDarkTheme = true
        )
        val termState = WorkspaceTerminalEngine.execute(
            rawInput = "luna explain $objId",
            state = TerminalSessionState(),
            snapshot = snap,
            actions = null,
            capabilityBridge = bridge2
        )
        val joined = termState.lines.joinToString("\n") { it.text }
        assertTrue(joined.contains("1) Objective:"))
        assertTrue(joined.contains("2) Specialist:"))
        assertTrue(joined.contains("3) Resources Accessed:"))
        assertTrue(joined.contains("4) Authorization:"))
        assertTrue(joined.contains("5) Changed:"))
        assertTrue(joined.contains("6) Verified:"))
        assertTrue(joined.contains("7) Unfinished After Step:"))
    }
}
