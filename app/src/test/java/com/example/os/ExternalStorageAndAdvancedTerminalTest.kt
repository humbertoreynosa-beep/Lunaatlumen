package com.example.os

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.background.BackgroundOperationManager
import com.example.background.HeadlessCapabilityBridge
import com.example.capabilities.CapabilityChannel
import com.example.capabilities.CapabilityCliAdapter
import com.example.capabilities.CapabilityInvocationContext
import com.example.capabilities.CapabilityRegistry
import com.example.capabilities.McpCapabilityServer
import com.example.capabilities.OsEnvironmentStore
import com.example.capabilities.SandboxedProcessManager
import com.example.capabilities.WorkspaceSnapshotStore
import com.example.data.ai.LumenAiRepository
import com.example.data.prefs.LumenPreferences
import com.example.data.repository.LocalWorkspaceRepository
import com.example.data.service.LocalUserProfileService
import com.example.domain.AutonomousJournalStore
import com.example.domain.DirectorJournalStore
import com.example.domain.TerminalLineTone
import com.example.domain.TerminalSessionState
import com.example.domain.TerminalWorkspaceSnapshot
import com.example.domain.WorkspaceTerminalEngine
import com.example.ui.LumenViewModel
import com.example.ui.UiState
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@LooperMode(LooperMode.Mode.INSTRUMENTATION_TEST)
class ExternalStorageAndAdvancedTerminalTest {

    private lateinit var context: Context
    private lateinit var tempDir: File

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        tempDir = File(System.getProperty("java.io.tmpdir"), "luna_ext_term_${UUID.randomUUID()}").apply {
            mkdirs()
        }
        CapabilityRegistry.clearEvents()
    }

    @After
    fun tearDown() {
        tempDir.deleteRecursively()
    }

    /**
     * Constructs a valid in-memory MBR + FAT32 disk image containing:
     * - VFAT Long-File-Name entry: "telemetry_report.json" -> "{\"usb\":true,\"count\":42}"
     * - Subfolder "DOCS" containing "NOTES.TXT" -> "Hello from FAT32 USB-C Flash Drive"
     */
    private fun buildSyntheticFat32DiskImage(): ByteArray {
        val sectorSize = 512
        val partStart = 1L
        val rsvdSectors = 2
        val numFats = 1
        val fatSectors = 2
        val totalVolumeSectors = 64
        val totalImageSectors = 1 + totalVolumeSectors
        val img = ByteArray(totalImageSectors * sectorSize)

        fun putU16(off: Int, v: Int) {
            img[off] = (v and 0xFF).toByte()
            img[off + 1] = ((v ushr 8) and 0xFF).toByte()
        }

        fun putU32(off: Int, v: Long) {
            ByteBuffer.wrap(img, off, 4).order(ByteOrder.LITTLE_ENDIAN).putInt(v.toInt())
        }

        // MBR Partition Entry 0 (FAT32 LBA type 0x0C) + 0xAA55 signature
        val partBase = 446
        img[partBase + 4] = 0x0C.toByte()
        putU32(partBase + 8, partStart)
        putU32(partBase + 12, totalVolumeSectors.toLong())
        putU16(510, 0xAA55)

        // FAT32 Volume Boot Record at LBA 1
        val vbr = partStart.toInt() * sectorSize
        img[vbr] = 0xEB.toByte()
        img[vbr + 1] = 0x58
        img[vbr + 2] = 0x90.toByte()
        putU16(vbr + 11, sectorSize)
        img[vbr + 13] = 1 // 1 sector per cluster
        putU16(vbr + 14, rsvdSectors)
        img[vbr + 16] = numFats.toByte()
        putU16(vbr + 17, 0) // FAT32 rootEntCnt = 0
        putU16(vbr + 19, 0) // totSec16 = 0
        putU16(vbr + 22, 0) // fatSz16 = 0
        putU32(vbr + 32, totalVolumeSectors.toLong())
        putU32(vbr + 36, fatSectors.toLong())
        putU32(vbr + 44, 2L) // rootCluster = 2
        "LUNA_USB   ".toByteArray(Charsets.US_ASCII).copyInto(img, vbr + 71)
        "FAT32   ".toByteArray(Charsets.US_ASCII).copyInto(img, vbr + 82)
        putU16(vbr + 510, 0xAA55)

        // FAT table at LBA (partStart + rsvdSectors)
        val fatOff = (partStart.toInt() + rsvdSectors) * sectorSize
        val eof = 0x0FFFFFFFL
        putU32(fatOff + 0 * 4, 0x0FFFFFF8L)
        putU32(fatOff + 1 * 4, eof)
        putU32(fatOff + 2 * 4, eof) // root dir cluster 2
        putU32(fatOff + 3 * 4, eof) // telemetry_report.json cluster 3
        putU32(fatOff + 4 * 4, eof) // DOCS dir cluster 4
        putU32(fatOff + 5 * 4, eof) // NOTES.TXT cluster 5

        val firstDataSector = partStart.toInt() + rsvdSectors + numFats * fatSectors
        fun clusterOffset(clus: Int): Int = (firstDataSector + (clus - 2)) * sectorSize

        fun writeLfnSlot(entryOff: Int, seqByte: Int, text: String) {
            img[entryOff] = seqByte.toByte()
            img[entryOff + 11] = 0x0F // LFN attr
            val padded = CharArray(13) { idx ->
                when {
                    idx < text.length -> text[idx]
                    idx == text.length -> '\u0000'
                    else -> '\uFFFF'
                }
            }
            val indices = listOf(1, 3, 5, 7, 9, 14, 16, 18, 20, 22, 24, 28, 30)
            indices.forEachIndexed { idx, bytePos ->
                putU16(entryOff + bytePos, padded[idx].code)
            }
        }

        // Root directory entries (Cluster 2): LFN (2 slots) + SFN for "telemetry_report.json", plus "DOCS" folder
        val rootOff = clusterOffset(2)
        writeLfnSlot(rootOff, 0x42, "ort.json") // seq 2 (last)
        writeLfnSlot(rootOff + 32, 0x01, "telemetry_rep") // seq 1
        val file1Off = rootOff + 64
        "TELEME~1JSO".toByteArray(Charsets.US_ASCII).copyInto(img, file1Off)
        img[file1Off + 11] = 0x20 // archive
        putU16(file1Off + 26, 3) // cluster 3
        val jsonPayload = """{"usb":true,"count":42,"device":"SanDisk USB-C"}"""
        val jsonBytes = jsonPayload.toByteArray(Charsets.UTF_8)
        putU32(file1Off + 28, jsonBytes.size.toLong())
        jsonBytes.copyInto(img, clusterOffset(3))

        val dirOff = rootOff + 96
        "DOCS       ".toByteArray(Charsets.US_ASCII).copyInto(img, dirOff)
        img[dirOff + 11] = 0x10 // directory
        putU16(dirOff + 26, 4) // cluster 4

        // DOCS directory (Cluster 4): NOTES.TXT -> cluster 5
        val docsOff = clusterOffset(4)
        "NOTES   TXT".toByteArray(Charsets.US_ASCII).copyInto(img, docsOff)
        img[docsOff + 11] = 0x20
        putU16(docsOff + 26, 5)
        val noteBytes = "Hello from FAT32 USB-C Flash Drive".toByteArray(Charsets.UTF_8)
        putU32(docsOff + 28, noteBytes.size.toLong())
        noteBytes.copyInto(img, clusterOffset(5))

        return img
    }

    @Test
    fun fat32UsbImageAndroidMtpAndLocalStorageWorkViaCapabilitiesCliAndMcp() = runBlocking {
        val extBridge = ExternalStorageBridge(context, storageDir = File(tempDir, "ext_mounts"))
        val fatImage = buildSyntheticFat32DiskImage()
        val mountUsbRes = extBridge.mountVirtualFat32Device(
            deviceId = "usb_flash_1",
            label = "USB-C Flash Drive",
            kind = ExternalDeviceKind.USB_FLASH_DRIVE,
            blockDevice = MemoryBlockDevice(fatImage)
        )
        assertTrue(mountUsbRes.isSuccess)

        // Mount simulated connected Android MTP device directory + put a file in Local Primary
        val mtpDir = File(tempDir, "pixel_mtp_dcim").apply { mkdirs() }
        File(mtpDir, "photo_manifest.txt").writeText("IMG_001.jpg\nIMG_002.jpg\n")
        extBridge.mountVirtualDirectory(
            deviceId = "mtp_android_1",
            label = "Pixel USB-C MTP",
            kind = ExternalDeviceKind.USB_MTP_ANDROID,
            directory = mtpDir
        )
        val localAppExt = context.getExternalFilesDir(null) ?: context.filesDir
        File(localAppExt, "phone_local_note.txt").writeText("Local phone storage ready\n")

        val repo = LocalWorkspaceRepository(storageDir = File(tempDir, "repo"))
        val userId = "ext_user_1"
        repo.ensureWorkspaceAndSeed(userId, "Ext Tester")

        val bridge = HeadlessCapabilityBridge(
            repository = repo,
            userId = userId,
            userDisplayName = "Ext Tester",
            userEmail = "ext@example.com",
            snapshotStore = WorkspaceSnapshotStore(File(tempDir, "snaps")),
            processManager = SandboxedProcessManager(File(tempDir, "proc")),
            osEnvStore = OsEnvironmentStore(File(tempDir, "env")),
            backgroundStore = com.example.background.BackgroundOperationStore(File(tempDir, "bg")),
            directorJournalStore = DirectorJournalStore(File(tempDir, "dir_journal")),
            autonomousJournalStore = AutonomousJournalStore(File(tempDir, "auto_journal")),
            sandboxRootDir = File(tempDir, "sandbox"),
            externalStorageBridge = extBridge
        )

        // 1. Unified capabilities: ext.devices
        val devRes = CapabilityRegistry.invoke(
            "ext.devices",
            emptyMap(),
            CapabilityInvocationContext(CapabilityChannel.INTERNAL_HARNESS, bridge)
        )
        assertTrue(devRes.ok)
        val devices = devRes.data["devices"] as List<*>
        assertTrue(devices.size >= 3)

        // 2. Unified capabilities: ext.ls & ext.read on FAT32 USB-C LFN and subfolder
        val lsUsb = CapabilityRegistry.invoke(
            "ext.ls",
            mapOf("device_id" to "usb_flash_1", "path" to "/"),
            CapabilityInvocationContext(CapabilityChannel.INTERNAL_HARNESS, bridge)
        )
        assertTrue(lsUsb.ok)
        val lsNames = (lsUsb.data["entries"] as List<*>).map { (it as Map<*, *>)["name"] }
        assertTrue(lsNames.contains("telemetry_report.json"))
        assertTrue(lsNames.contains("DOCS"))

        val readUsb = CapabilityRegistry.invoke(
            "ext.read",
            mapOf("device_id" to "usb_flash_1", "path" to "/DOCS/NOTES.TXT"),
            CapabilityInvocationContext(CapabilityChannel.INTERNAL_HARNESS, bridge)
        )
        assertTrue(readUsb.ok)
        assertTrue((readUsb.data["content"] as String).contains("Hello from FAT32 USB-C Flash Drive"))
        assertTrue((readUsb.data["sha256"] as String).length == 64)

        // 3. CLI & MCP access to connected Android MTP & ext.import into workspace
        val cliLsMtp = CapabilityCliAdapter.executeCli(
            listOf("cap", "ext.ls", "device_id=mtp_android_1", "path=/", "--json"),
            bridge
        )
        assertEquals(0, cliLsMtp.exitCode)
        assertTrue(cliLsMtp.stdout.joinToString("\n").contains("photo_manifest.txt"))

        val mcpResp = McpCapabilityServer.handleJsonRpc(
            JSONObject(
                mapOf(
                    "jsonrpc" to "2.0",
                    "id" to 77,
                    "method" to "tools/call",
                    "params" to mapOf(
                        "name" to "ext.import",
                        "arguments" to mapOf(
                            "device_id" to "usb_flash_1",
                            "source_path" to "/telemetry_report.json",
                            "dest_path" to "usb_telemetry.json"
                        )
                    )
                )
            ).toString(),
            bridge
        )
        assertTrue(mcpResp.contains("usb_telemetry.json"))
        val nodesAfterImport = repo.observeNodes(userId).first()
        val importedNode = nodesAfterImport.firstOrNull { it.name == "usb_telemetry.json" }
        assertNotNull(importedNode)

        // 4. Local storage device mounted cleanly at /mnt/local_primary
        val lsLocal = CapabilityRegistry.invoke(
            "ext.ls",
            mapOf("device_id" to "local_primary", "path" to "/"),
            CapabilityInvocationContext(CapabilityChannel.APP, bridge)
        )
        assertTrue(lsLocal.ok)
        val localListing = lsLocal.data["entries"].toString()
        assertTrue(localListing.contains("phone_local_note.txt") || localListing.contains("AppExternal"))
    }

    @Test
    fun advancedTerminalSupportsPowerToolsScriptingExternalMountsAndMultiTabSplit() = runBlocking {
        val repo = LocalWorkspaceRepository(storageDir = File(tempDir, "repo"))
        val profile = LocalUserProfileService()
        val prefs = LumenPreferences(context)
        val envStore = OsEnvironmentStore(storageDir = File(tempDir, "env"))
        val bgMgr = BackgroundOperationManager.getInstance(context)
        val userId = "adv_term_u1"
        bgMgr.syncSessionContext(userId, "Adv Tester", "adv@example.com", isLocalMode = true)
        profile.ensureProfileAndAssignLumenAddress(userId, "Adv Tester", "adv@example.com")
        repo.ensureWorkspaceAndSeed(userId, "Adv Tester")

        // Mount synthetic FAT32 flash drive on the active backgroundManager bridge
        val extBridge = bgMgr.externalStorageBridge
        val usbRes = extBridge.mountVirtualFat32Device(
            deviceId = "usb_test_drive",
            label = "Test USB-C Stick",
            kind = ExternalDeviceKind.USB_FLASH_DRIVE,
            blockDevice = MemoryBlockDevice(buildSyntheticFat32DiskImage())
        )
        assertTrue(usbRes.isSuccess)

        val vm = LumenViewModel(
            repository = repo,
            profileService = profile,
            aiRepository = LumenAiRepository(),
            preferences = prefs,
            currentUserId = userId,
            currentUserDisplayName = "Adv Tester",
            currentUserEmail = "adv@example.com",
            sandboxRootDir = File(tempDir, "sandbox"),
            directorJournalDir = File(tempDir, "director"),
            osEnvStore = envStore,
            backgroundManager = bgMgr
        )
        vm.nodesState.first { it is UiState.Success }

        val snapshotProvider: suspend () -> TerminalWorkspaceSnapshot = {
            val nodes = repo.observeNodes(userId).first()
            TerminalWorkspaceSnapshot(
                userDisplayName = "Adv Tester",
                userEmail = "adv@example.com",
                activeSpaceLabel = "Code",
                activeCodeNode = null,
                nodes = nodes,
                contentProvider = { it.content },
                isDarkTheme = true
            )
        }

        val bridge = HeadlessCapabilityBridge(
            repository = repo,
            userId = userId,
            userDisplayName = "Adv Tester",
            userEmail = "adv@example.com",
            snapshotStore = WorkspaceSnapshotStore(File(tempDir, "adv_snaps")),
            processManager = SandboxedProcessManager(File(tempDir, "adv_proc")),
            osEnvStore = envStore,
            backgroundStore = bgMgr.store,
            directorJournalStore = DirectorJournalStore(File(tempDir, "adv_dir")),
            autonomousJournalStore = AutonomousJournalStore(File(tempDir, "adv_auto")),
            sandboxRootDir = File(tempDir, "adv_sandbox"),
            externalStorageBridge = extBridge
        )

        // Run a sequence of advanced terminal commands on a session
        var st = TerminalSessionState()
        val commands = listOf(
            "ext devices",
            "ls /mnt/usb_test_drive",
            "cat /mnt/usb_test_drive/DOCS/NOTES.TXT",
            "cat /mnt/usb_test_drive/telemetry_report.json | jq .count",
            "cp /mnt/usb_test_drive/telemetry_report.json copied_usb.json",
            "sed -i 's/42/99/' copied_usb.json",
            "cat copied_usb.json | jq .count",
            "echo alpha:beta:gamma | cut -d : -f 2 | tr 'a-z' 'A-Z'",
            "echo -e \"a 10\\nb 25\" | awk '{print \$2}'",
            "echo hello | base64 | base64 -d",
            "cat copied_usb.json | sha256sum",
            "cat copied_usb.json | xxd",
            "diff /mnt/usb_test_drive/telemetry_report.json copied_usb.json",
            "alias gs='git status'",
            "macro save quick 'echo \$(ls -l | wc -l)'",
            "macro run quick",
            "for item in one two; do echo item=\$item; done",
            "if test -f copied_usb.json; then echo EXISTS; else echo MISSING; fi"
        )
        for (cmd in commands) {
            st = WorkspaceTerminalEngine.execute(
                rawInput = cmd,
                state = st,
                snapshot = snapshotProvider(),
                capabilityBridge = bridge
            )
        }
        val outputLines = st.lines.filter { it.tone != TerminalLineTone.PROMPT }.map { it.text }
        val log = outputLines.joinToString("\n")
        assertTrue("Expected usb_test_drive in output:\n$log", log.contains("usb_test_drive"))
        assertTrue("Expected telemetry_report.json in output:\n$log", log.contains("telemetry_report.json"))
        assertTrue("Expected FAT32 contents:\n$log", log.contains("Hello from FAT32 USB-C Flash Drive"))
        assertTrue(
            "Expected jq .count output 42 and sed -i updated 99:\n$log",
            outputLines.any { it.trim() == "42" } && outputLines.any { it.trim() == "99" }
        )
        assertTrue("Expected cut+tr BETA:\n$log", outputLines.any { it.trim() == "BETA" })
        assertTrue(
            "Expected awk fields 10 and 25:\n$log",
            outputLines.any { it.trim() == "10" } && outputLines.any { it.trim() == "25" }
        )
        assertTrue("Expected base64 roundtrip:\n$log", outputLines.any { it.trim() == "hello" })
        assertTrue(
            "Expected 64-char sha256 hash line:\n$log",
            outputLines.any { Regex("^[0-9a-f]{64}\\b").containsMatchIn(it.trim()) }
        )
        assertTrue("Expected xxd hex dump header:\n$log", log.contains("00000000  "))
        assertTrue(
            "Expected diff - and + lines:\n$log",
            outputLines.any { it.startsWith("-") && it.contains("42") } &&
                outputLines.any { it.startsWith("+") && it.contains("99") }
        )
        assertTrue(
            "Expected for-loop output:\n$log",
            outputLines.any { it.trim() == "item=one" } && outputLines.any { it.trim() == "item=two" }
        )
        assertTrue("Expected if/test EXISTS:\n$log", outputLines.any { it.trim() == "EXISTS" })

        // Verify Multi-Tab & Split Pane ViewModel state
        val tab2 = vm.addTerminalTab()
        assertEquals(2, vm.terminalSessions.value.size)
        assertEquals(tab2, vm.activeTerminalTabId.value)
        vm.runTerminalCommandInTab(tab2, "ext ls usb_test_drive /")
        delay(250)
        val tab2Log = vm.terminalSessions.value.first { it.sessionId == tab2 }.lines.joinToString("\n") { it.text }
        assertTrue(tab2Log.contains("telemetry_report.json"))

        vm.toggleSplitTerminal()
        assertNotNull(vm.splitTerminalTabId.value)
    }

    @Test
    fun externalDevicesSupportWriteAppendMkdirDeleteAndExportAcrossFat32UsbLocalStorageCliTerminalAndMcp() = runBlocking {
        val extBridge = ExternalStorageBridge(context, storageDir = File(tempDir, "ext_rw_mounts"))
        val fatImage = buildSyntheticFat32DiskImage()
        val mountUsb = extBridge.mountVirtualFat32Device(
            deviceId = "usb_rw_1",
            label = "USB-C RW Drive",
            kind = ExternalDeviceKind.USB_FLASH_DRIVE,
            blockDevice = MemoryBlockDevice(fatImage)
        )
        assertTrue(mountUsb.isSuccess)

        val mtpDir = File(tempDir, "mtp_rw_dir").apply { mkdirs() }
        extBridge.mountVirtualDirectory(
            deviceId = "mtp_rw_1",
            label = "Pixel MTP RW",
            kind = ExternalDeviceKind.USB_MTP_ANDROID,
            directory = mtpDir
        )

        val repo = LocalWorkspaceRepository(storageDir = File(tempDir, "rw_repo"))
        val userId = "ext_rw_user"
        repo.ensureWorkspaceAndSeed(userId, "RW Tester")

        val bridge = HeadlessCapabilityBridge(
            repository = repo,
            userId = userId,
            userDisplayName = "RW Tester",
            userEmail = "rw@example.com",
            snapshotStore = WorkspaceSnapshotStore(File(tempDir, "rw_snaps")),
            processManager = SandboxedProcessManager(File(tempDir, "rw_proc")),
            osEnvStore = OsEnvironmentStore(File(tempDir, "rw_env")),
            backgroundStore = com.example.background.BackgroundOperationStore(File(tempDir, "rw_bg")),
            directorJournalStore = DirectorJournalStore(File(tempDir, "rw_dir")),
            autonomousJournalStore = AutonomousJournalStore(File(tempDir, "rw_auto")),
            sandboxRootDir = File(tempDir, "rw_sandbox"),
            externalStorageBridge = extBridge
        )
        val ctx = CapabilityInvocationContext(CapabilityChannel.INTERNAL_HARNESS, bridge)

        // 1. FAT32 USB-C Flash Drive: mkdir, write, append, read back, and delete
        val usbMkdir = CapabilityRegistry.invoke(
            "ext.mkdir",
            mapOf("device_id" to "usb_rw_1", "path" to "/exports"),
            ctx
        )
        assertTrue(usbMkdir.summary, usbMkdir.ok)

        val usbWrite = CapabilityRegistry.invoke(
            "ext.write",
            mapOf("device_id" to "usb_rw_1", "path" to "/exports/log.txt", "content" to "line1\n", "create_dirs" to true),
            ctx
        )
        assertTrue(usbWrite.summary, usbWrite.ok)

        val usbAppend = CapabilityRegistry.invoke(
            "ext.write",
            mapOf("device_id" to "usb_rw_1", "path" to "/exports/log.txt", "content" to "line2\n", "append" to true),
            ctx
        )
        assertTrue(usbAppend.summary, usbAppend.ok)

        val usbRead = CapabilityRegistry.invoke(
            "ext.read",
            mapOf("device_id" to "usb_rw_1", "path" to "/exports/log.txt"),
            ctx
        )
        assertTrue(usbRead.summary, usbRead.ok)
        assertEquals("line1\nline2\n", usbRead.data["content"])

        // 2. Write a workspace file and export it onto USB-C & Phone Local Storage (/AppExternal)
        val wsWrite = CapabilityRegistry.invoke(
            "fs.write_file",
            mapOf("path" to "release_notes.txt", "content" to "Luna v3.0 ready", "create_if_missing" to true, "overwrite" to true),
            ctx
        )
        assertTrue(wsWrite.ok)

        val usbExport = CapabilityRegistry.invoke(
            "ext.export",
            mapOf("workspace_path" to "release_notes.txt", "device_id" to "usb_rw_1", "dest_path" to "/exports/release_notes.txt"),
            ctx
        )
        assertTrue(usbExport.summary, usbExport.ok)
        val usbExportRead = CapabilityRegistry.invoke(
            "ext.read",
            mapOf("device_id" to "usb_rw_1", "path" to "/exports/release_notes.txt"),
            ctx
        )
        assertEquals("Luna v3.0 ready", usbExportRead.data["content"])

        // 3. Delete on FAT32 USB-C
        val usbDel = CapabilityRegistry.invoke(
            "ext.delete",
            mapOf("device_id" to "usb_rw_1", "path" to "/exports/log.txt", "confirm" to true),
            ctx
        )
        assertTrue(usbDel.summary, usbDel.ok)
        val usbReadAfterDel = CapabilityRegistry.invoke(
            "ext.read",
            mapOf("device_id" to "usb_rw_1", "path" to "/exports/log.txt"),
            ctx
        )
        assertTrue(!usbReadAfterDel.ok)

        // 4. Phone local storage (/AppExternal) via CLI + MCP
        val cliLocalMkdir = CapabilityCliAdapter.executeCli(
            listOf("cap", "ext.mkdir", "device_id=local_primary", "path=/AppExternal/cli_out", "--json"),
            bridge
        )
        assertEquals(0, cliLocalMkdir.exitCode)

        val mcpWriteReq = JSONObject(
            mapOf(
                "jsonrpc" to "2.0",
                "id" to 88,
                "method" to "tools/call",
                "params" to mapOf(
                    "name" to "ext.write",
                    "arguments" to mapOf(
                        "device_id" to "local_primary",
                        "path" to "/AppExternal/cli_out/hello.txt",
                        "content" to "MCP local write OK"
                    )
                )
            )
        ).toString()
        val mcpWriteResp = McpCapabilityServer.handleJsonRpc(mcpWriteReq, bridge)
        assertTrue(mcpWriteResp.contains("hello.txt"))

        // 5. Terminal shell redirection (> / >>), mkdir, cp, rm targeting /mnt/...
        val nodes = repo.observeNodes(userId).first()
        val snap = TerminalWorkspaceSnapshot(
            userDisplayName = "RW Tester",
            userEmail = "rw@example.com",
            activeSpaceLabel = "Code",
            activeCodeNode = null,
            nodes = nodes,
            contentProvider = { it.content },
            isDarkTheme = true
        )
        var st = TerminalSessionState()
        val termCmds = listOf(
            "mkdir /mnt/mtp_rw_1/term_sub",
            "echo alpha > /mnt/mtp_rw_1/term_sub/out.txt",
            "echo beta >> /mnt/mtp_rw_1/term_sub/out.txt",
            "cat /mnt/mtp_rw_1/term_sub/out.txt",
            "cp release_notes.txt /mnt/mtp_rw_1/term_sub/exported.txt",
            "cat /mnt/mtp_rw_1/term_sub/exported.txt",
            "ext export release_notes.txt local_primary /AppExternal/cli_out/exported.txt",
            "rm /mnt/mtp_rw_1/term_sub/out.txt"
        )
        for (cmd in termCmds) {
            st = WorkspaceTerminalEngine.execute(cmd, st, snap, capabilityBridge = bridge)
        }
        val outText = st.lines.joinToString("\n") { it.text }
        assertTrue("Expected alpha & beta on MTP output:\n$outText", outText.contains("alpha") && outText.contains("beta"))
        assertTrue("Expected workspace export on MTP:\n$outText", outText.contains("Luna v3.0 ready"))
        assertTrue(!File(mtpDir, "term_sub/out.txt").exists())
        assertTrue(File(mtpDir, "term_sub/exported.txt").exists())
    }
}
