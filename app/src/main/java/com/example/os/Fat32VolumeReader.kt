package com.example.os

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.min

/**
 * Minimal synchronous sector block device abstraction used by [Fat32VolumeReader]
 * for USB Mass Storage (SCSI READ 10) devices and in-memory disk image verification.
 */
interface BlockDevice : AutoCloseable {
    val sectorSize: Int
    val totalSectors: Long
    val isConnected: Boolean get() = true
    fun readSectors(lba: Long, count: Int): ByteArray
    fun writeSectors(lba: Long, data: ByteArray) {
        throw UnsupportedOperationException("Block device does not support sector writes (lba=$lba, bytes=${data.size})")
    }
    override fun close() {}
}

class MemoryBlockDevice(
    private val image: ByteArray,
    override val sectorSize: Int = 512
) : BlockDevice {
    override val totalSectors: Long = (image.size / sectorSize).toLong()

    override fun readSectors(lba: Long, count: Int): ByteArray {
        val start = (lba * sectorSize).toInt()
        val len = count * sectorSize
        require(lba >= 0 && count > 0 && start >= 0 && start + len <= image.size) {
            "Out-of-bounds read lba=$lba count=$count total=$totalSectors"
        }
        return image.copyOfRange(start, start + len)
    }

    override fun writeSectors(lba: Long, data: ByteArray) {
        require(lba >= 0 && data.isNotEmpty() && data.size % sectorSize == 0) {
            "Invalid sector write lba=$lba size=${data.size} sectorSize=$sectorSize"
        }
        val start = (lba * sectorSize).toInt()
        require(start >= 0 && start + data.size <= image.size) {
            "Out-of-bounds write lba=$lba bytes=${data.size} total=${image.size}"
        }
        System.arraycopy(data, 0, image, start, data.size)
    }
}

data class FatDirEntry(
    val name: String,
    val isDirectory: Boolean,
    val sizeBytes: Long,
    val firstCluster: Long,
    val modifiedMs: Long
)

data class Fat32Geometry(
    val partitionStartLba: Long,
    val bytesPerSector: Int,
    val sectorsPerCluster: Int,
    val reservedSectors: Int,
    val numFats: Int,
    val fatSizeSectors: Long,
    val rootCluster: Long,
    val firstDataSector: Long,
    val fatStartSector: Long,
    val totalSectors: Long,
    val volumeLabel: String
) {
    val clusterSizeBytes: Int get() = bytesPerSector * sectorsPerCluster
    val totalBytes: Long get() = totalSectors * bytesPerSector.toLong()
    val totalDataClusters: Long
        get() {
            val dataSectorsInPart = (totalSectors - (firstDataSector - partitionStartLba)).coerceAtLeast(0L)
            return dataSectorsInPart / sectorsPerCluster.toLong()
        }
}

/**
 * Pure-Kotlin read/write MBR / GPT + FAT32 + VFAT Long-File-Name driver operating on a [BlockDevice].
 * Enables reading and writing USB-C flash drives directly over Android USB Host Bulk-Only Transport.
 */
class Fat32VolumeReader private constructor(
    private val device: BlockDevice,
    val geometry: Fat32Geometry
) {
    private data class RawDirSlot(
        val entry: FatDirEntry,
        val sfnCluster: Long,
        val sfnOffset: Int,
        val lfnPositions: List<Pair<Long, Int>>
    )

    fun listDirectory(path: String): List<FatDirEntry> {
        val dirCluster = resolveDirectoryCluster(path)
            ?: throw IllegalArgumentException("Directory not found: $path")
        return readDirectoryEntries(dirCluster)
            .sortedWith(compareByDescending<FatDirEntry> { it.isDirectory }.thenBy { it.name.lowercase() })
    }

    fun stat(path: String): FatDirEntry? {
        val clean = normalizePath(path)
        if (clean.isEmpty() || clean == "/") {
            return FatDirEntry(
                name = "/",
                isDirectory = true,
                sizeBytes = 0L,
                firstCluster = geometry.rootCluster,
                modifiedMs = System.currentTimeMillis()
            )
        }
        val parts = clean.trim('/').split('/').filter { it.isNotEmpty() }
        var curCluster = geometry.rootCluster
        for ((idx, part) in parts.withIndex()) {
            val entries = readDirectoryEntries(curCluster)
            val match = entries.firstOrNull { it.name.equals(part, ignoreCase = false) }
                ?: entries.firstOrNull { it.name.equals(part, ignoreCase = true) }
                ?: return null
            if (idx == parts.lastIndex) return match
            if (!match.isDirectory) return null
            curCluster = if (match.firstCluster >= 2L) match.firstCluster else geometry.rootCluster
        }
        return null
    }

    fun readFileBytes(path: String, maxBytes: Int = 2 * 1024 * 1024): ByteArray {
        val entry = stat(path) ?: throw IllegalArgumentException("File not found: $path")
        require(!entry.isDirectory) { "Path is a directory: $path" }
        if (entry.sizeBytes <= 0L || entry.firstCluster < 2L) return ByteArray(0)

        val targetBytes = min(entry.sizeBytes, maxBytes.toLong()).toInt()
        val out = ByteArray(targetBytes)
        var written = 0
        var cluster = entry.firstCluster
        var guard = 0
        while (written < targetBytes && cluster >= 2L && cluster < 0x0FFFFFF8L && guard++ < 65536) {
            val clusterBytes = readCluster(cluster)
            val toCopy = min(clusterBytes.size, targetBytes - written)
            System.arraycopy(clusterBytes, 0, out, written, toCopy)
            written += toCopy
            if (written >= targetBytes) break
            cluster = nextCluster(cluster)
        }
        return if (written == targetBytes) out else out.copyOf(written)
    }

    @Synchronized
    fun writeFile(
        path: String,
        data: ByteArray,
        append: Boolean = false,
        createDirs: Boolean = false
    ): FatDirEntry {
        val clean = normalizePath(path)
        require(clean != "/") { "Cannot write file over root directory '/'" }
        val parentPath = clean.substringBeforeLast('/', "").ifBlank { "/" }
        val fileName = clean.substringAfterLast('/')
        require(isValidFatName(fileName)) { "Invalid FAT32 filename: '$fileName'" }

        val parentCluster = if (createDirs) {
            ensureDirectoryChain(parentPath)
        } else {
            resolveDirectoryCluster(parentPath)
                ?: throw IllegalArgumentException("Parent directory not found: $parentPath")
        }

        val existingSlot = readRawDirectorySlots(parentCluster).firstOrNull {
            it.entry.name.equals(fileName, ignoreCase = true)
        }

        val finalBytes = if (append && existingSlot != null) {
            require(!existingSlot.entry.isDirectory) { "Cannot append to directory: $clean" }
            val prev = if (existingSlot.entry.sizeBytes > 0L && existingSlot.entry.firstCluster >= 2L) {
                readFileBytes(clean, maxBytes = Int.MAX_VALUE)
            } else ByteArray(0)
            prev + data
        } else {
            data
        }

        if (existingSlot != null) {
            require(!existingSlot.entry.isDirectory) { "Path is a directory: $clean" }
            val oldFirstCluster = existingSlot.entry.firstCluster
            // Copy-on-write: allocate & write new payload clusters BEFORE touching old cluster chain or SFN slot.
            // If writing fails mid-way (e.g., USB disconnect), old cluster chain and directory entry stay intact.
            val newFirstCluster = writePayloadClusters(finalBytes)
            val nowMs = System.currentTimeMillis()
            try {
                val secData = readCluster(existingSlot.sfnCluster)
                updateSfnMetadata(
                    buf = secData,
                    offset = existingSlot.sfnOffset,
                    firstCluster = newFirstCluster,
                    sizeBytes = finalBytes.size.toLong(),
                    modifiedMs = nowMs
                )
                writeCluster(existingSlot.sfnCluster, secData)
            } catch (t: Throwable) {
                if (newFirstCluster >= 2L) {
                    runCatching { freeClusterChain(newFirstCluster) }
                }
                throw t
            }
            if (oldFirstCluster >= 2L && oldFirstCluster != newFirstCluster) {
                runCatching { freeClusterChain(oldFirstCluster) }
            }
            return existingSlot.entry.copy(
                sizeBytes = finalBytes.size.toLong(),
                firstCluster = newFirstCluster,
                modifiedMs = nowMs
            )
        }

        val existingShortNames = readExistingShortNames(parentCluster)
        val firstCluster = writePayloadClusters(finalBytes)
        val nowMs = System.currentTimeMillis()
        try {
            insertDirectoryEntry(
                dirCluster = parentCluster,
                name = fileName,
                isDirectory = false,
                firstCluster = firstCluster,
                sizeBytes = finalBytes.size.toLong(),
                modifiedMs = nowMs,
                existingShortNames = existingShortNames
            )
        } catch (t: Throwable) {
            if (firstCluster >= 2L) {
                runCatching { freeClusterChain(firstCluster) }
            }
            throw t
        }
        return FatDirEntry(
            name = fileName,
            isDirectory = false,
            sizeBytes = finalBytes.size.toLong(),
            firstCluster = firstCluster,
            modifiedMs = nowMs
        )
    }

    @Synchronized
    fun createDirectory(path: String): FatDirEntry {
        val clean = normalizePath(path)
        require(clean != "/") { "Root directory already exists" }
        stat(clean)?.let { existing ->
            require(existing.isDirectory) { "A file already exists at '$clean'" }
            return existing
        }
        val parentPath = clean.substringBeforeLast('/', "").ifBlank { "/" }
        val dirName = clean.substringAfterLast('/')
        require(isValidFatName(dirName)) { "Invalid FAT32 directory name: '$dirName'" }
        val parentCluster = ensureDirectoryChain(parentPath)

        val newCluster = allocateCluster(zeroOut = true)
        val nowMs = System.currentTimeMillis()
        val (fatDate, fatTime) = encodeFatTimestamp(nowMs)

        // Initialize "." and ".." entries in new directory cluster
        val clusterBuf = ByteArray(geometry.clusterSizeBytes)
        writeShortEntry(
            buf = clusterBuf,
            offset = 0,
            sfn11 = ".          ".toByteArray(Charsets.US_ASCII),
            attr = 0x10,
            firstCluster = newCluster,
            sizeBytes = 0L,
            fatDate = fatDate,
            fatTime = fatTime
        )
        val dotDotParent = if (parentCluster == geometry.rootCluster) 0L else parentCluster
        writeShortEntry(
            buf = clusterBuf,
            offset = 32,
            sfn11 = "..         ".toByteArray(Charsets.US_ASCII),
            attr = 0x10,
            firstCluster = dotDotParent,
            sizeBytes = 0L,
            fatDate = fatDate,
            fatTime = fatTime
        )
        writeCluster(newCluster, clusterBuf)

        val existingShortNames = readExistingShortNames(parentCluster)
        insertDirectoryEntry(
            dirCluster = parentCluster,
            name = dirName,
            isDirectory = true,
            firstCluster = newCluster,
            sizeBytes = 0L,
            modifiedMs = nowMs,
            existingShortNames = existingShortNames
        )
        return FatDirEntry(
            name = dirName,
            isDirectory = true,
            sizeBytes = 0L,
            firstCluster = newCluster,
            modifiedMs = nowMs
        )
    }

    @Synchronized
    fun deleteEntry(path: String): Boolean {
        val clean = normalizePath(path)
        require(clean != "/") { "Cannot delete root directory '/'" }
        val parentPath = clean.substringBeforeLast('/', "").ifBlank { "/" }
        val targetName = clean.substringAfterLast('/')
        val parentCluster = resolveDirectoryCluster(parentPath)
            ?: throw IllegalArgumentException("Parent directory not found: $parentPath")

        val slot = readRawDirectorySlots(parentCluster).firstOrNull {
            it.entry.name.equals(targetName, ignoreCase = false)
        } ?: readRawDirectorySlots(parentCluster).firstOrNull {
            it.entry.name.equals(targetName, ignoreCase = true)
        } ?: throw IllegalArgumentException("Path not found: $clean")

        if (slot.entry.isDirectory) {
            val childCluster = if (slot.entry.firstCluster >= 2L) slot.entry.firstCluster else geometry.rootCluster
            val children = readDirectoryEntries(childCluster)
            require(children.isEmpty()) { "Directory is not empty: $clean" }
        }

        // Mark all LFN slots + SFN slot with 0xE5
        val touchedClusters = mutableMapOf<Long, ByteArray>()
        fun loadMut(c: Long): ByteArray = touchedClusters.getOrPut(c) { readCluster(c) }
        slot.lfnPositions.forEach { (c, off) ->
            loadMut(c)[off] = 0xE5.toByte()
        }
        loadMut(slot.sfnCluster)[slot.sfnOffset] = 0xE5.toByte()
        touchedClusters.forEach { (c, bytes) -> writeCluster(c, bytes) }

        if (slot.entry.firstCluster >= 2L) {
            freeClusterChain(slot.entry.firstCluster)
        }
        return true
    }

    private fun ensureDirectoryChain(path: String): Long {
        val clean = normalizePath(path)
        if (clean == "/") return geometry.rootCluster
        val parts = clean.trim('/').split('/').filter { it.isNotEmpty() }
        var curPath = ""
        for (part in parts) {
            curPath = "$curPath/$part"
            val existing = stat(curPath)
            if (existing == null) {
                createDirectory(curPath)
            } else {
                require(existing.isDirectory) { "Path segment '$curPath' is a file, not a directory" }
            }
        }
        return resolveDirectoryCluster(clean) ?: error("Failed to resolve created directory '$clean'")
    }

    private fun writePayloadClusters(bytes: ByteArray): Long {
        if (bytes.isEmpty()) return 0L
        val clusterSize = geometry.clusterSizeBytes
        val neededClusters = (bytes.size + clusterSize - 1) / clusterSize
        val allocated = mutableListOf<Long>()
        var offset = 0
        try {
            for (i in 0 until neededClusters) {
                val clus = allocateCluster(zeroOut = false)
                if (allocated.isNotEmpty()) {
                    writeFatEntry(allocated.last(), clus)
                }
                allocated += clus
                val chunk = ByteArray(clusterSize)
                val copyLen = min(clusterSize, bytes.size - offset)
                if (copyLen > 0) {
                    System.arraycopy(bytes, offset, chunk, 0, copyLen)
                }
                writeCluster(clus, chunk)
                offset += copyLen
            }
            return allocated.first()
        } catch (t: Throwable) {
            allocated.forEach { runCatching { writeFatEntry(it, FAT_FREE) } }
            throw t
        }
    }

    private fun allocateCluster(zeroOut: Boolean = true): Long {
        val maxClusterExclusive = 2L + geometry.totalDataClusters
        val entryLimit = min(maxClusterExclusive, (geometry.fatSizeSectors * geometry.bytesPerSector.toLong()) / 4L)
        var sectorIndex = -1L
        var sectorBuf = ByteArray(0)
        for (cluster in 2L until entryLimit) {
            val fatByteOffset = cluster * 4L
            val targetSec = geometry.fatStartSector + (fatByteOffset / geometry.bytesPerSector)
            val inSec = (fatByteOffset % geometry.bytesPerSector).toInt()
            if (targetSec != sectorIndex) {
                sectorBuf = device.readSectors(targetSec, 1)
                sectorIndex = targetSec
            }
            val value = u32(sectorBuf, inSec) and 0x0FFFFFFFL
            if (value == FAT_FREE) {
                writeFatEntry(cluster, FAT_EOC)
                if (zeroOut) {
                    writeCluster(cluster, ByteArray(geometry.clusterSizeBytes))
                }
                return cluster
            }
        }
        error("No free FAT32 clusters remaining on device")
    }

    private fun freeClusterChain(startCluster: Long) {
        var cur = startCluster
        var guard = 0
        while (cur >= 2L && cur < 0x0FFFFFF8L && guard++ < 65536) {
            val nxt = nextCluster(cur)
            writeFatEntry(cur, FAT_FREE)
            if (nxt == cur) break
            cur = nxt
        }
    }

    private fun writeFatEntry(cluster: Long, value: Long) {
        val fatByteOffset = cluster * 4L
        val relativeSec = fatByteOffset / geometry.bytesPerSector
        val inSec = (fatByteOffset % geometry.bytesPerSector).toInt()
        for (fatIdx in 0 until geometry.numFats) {
            val secLba = geometry.fatStartSector + fatIdx.toLong() * geometry.fatSizeSectors + relativeSec
            val sec = device.readSectors(secLba, 1)
            val existingTop = u32(sec, inSec) and 0xF0000000L
            putU32(sec, inSec, existingTop or (value and 0x0FFFFFFFL))
            device.writeSectors(secLba, sec)
        }
    }

    private fun insertDirectoryEntry(
        dirCluster: Long,
        name: String,
        isDirectory: Boolean,
        firstCluster: Long,
        sizeBytes: Long,
        modifiedMs: Long,
        existingShortNames: Set<String>
    ) {
        val sfnBytes = buildUniqueShortName(name, existingShortNames)
        val needsLfn = !isExactShortName(name, sfnBytes)
        val checksum = lfnChecksum(sfnBytes)
        val lfnCount = if (needsLfn) (name.length + 12) / 13 else 0
        val totalSlotsNeeded = lfnCount + 1

        val slotRecords = mutableListOf<ByteArray>()
        for (seq in lfnCount downTo 1) {
            val ordinal = if (seq == lfnCount) (seq or 0x40) else seq
            slotRecords += encodeLfnRecord(name, seq, ordinal, checksum)
        }
        val (fatDate, fatTime) = encodeFatTimestamp(modifiedMs)
        val sfnRec = ByteArray(32)
        writeShortEntry(
            buf = sfnRec,
            offset = 0,
            sfn11 = sfnBytes,
            attr = if (isDirectory) 0x10 else 0x20,
            firstCluster = firstCluster,
            sizeBytes = if (isDirectory) 0L else sizeBytes,
            fatDate = fatDate,
            fatTime = fatTime
        )
        slotRecords += sfnRec

        val targetLocations = findOrAllocateDirectorySlots(dirCluster, totalSlotsNeeded)
        val dirtyClusters = linkedMapOf<Long, ByteArray>()
        targetLocations.forEachIndexed { idx, (clus, off) ->
            val buf = dirtyClusters.getOrPut(clus) { readCluster(clus) }
            System.arraycopy(slotRecords[idx], 0, buf, off, 32)
        }
        dirtyClusters.forEach { (clus, buf) -> writeCluster(clus, buf) }
    }

    private fun findOrAllocateDirectorySlots(startCluster: Long, needed: Int): List<Pair<Long, Int>> {
        val slotsPerCluster = geometry.clusterSizeBytes / 32
        var cur = startCluster
        var lastCluster = startCluster
        val deletedRun = mutableListOf<Pair<Long, Int>>()
        var guard = 0

        while (cur >= 2L && cur < 0x0FFFFFF8L && guard++ < 4096) {
            val data = readCluster(cur)
            for (slotIdx in 0 until slotsPerCluster) {
                val off = slotIdx * 32
                val first = data[off].toInt() and 0xFF
                if (first == 0xE5) {
                    deletedRun += cur to off
                    if (deletedRun.size == needed) return deletedRun.toList()
                } else if (first == 0x00) {
                    // End-of-directory marker: allocate from here across remaining zero slots & new clusters if needed
                    val tailSlots = mutableListOf<Pair<Long, Int>>()
                    for (remIdx in slotIdx until slotsPerCluster) {
                        tailSlots += cur to (remIdx * 32)
                        if (tailSlots.size == needed) return tailSlots
                    }
                    var tailCluster = cur
                    while (tailSlots.size < needed) {
                        val nextInChain = nextCluster(tailCluster)
                        val nextClus = if (nextInChain >= 2L && nextInChain < 0x0FFFFFF8L) {
                            nextInChain
                        } else {
                            val allocated = allocateCluster(zeroOut = true)
                            writeFatEntry(tailCluster, allocated)
                            allocated
                        }
                        for (newIdx in 0 until slotsPerCluster) {
                            tailSlots += nextClus to (newIdx * 32)
                            if (tailSlots.size == needed) return tailSlots
                        }
                        tailCluster = nextClus
                    }
                    return tailSlots
                } else {
                    deletedRun.clear()
                }
            }
            lastCluster = cur
            cur = nextCluster(cur)
        }

        // Directory cluster chain full: allocate additional cluster(s)
        val allocatedSlots = mutableListOf<Pair<Long, Int>>()
        var tail = lastCluster
        while (allocatedSlots.size < needed) {
            val nextClus = allocateCluster(zeroOut = true)
            writeFatEntry(tail, nextClus)
            for (i in 0 until slotsPerCluster) {
                allocatedSlots += nextClus to (i * 32)
                if (allocatedSlots.size == needed) return allocatedSlots
            }
            tail = nextClus
        }
        return allocatedSlots
    }

    private fun resolveDirectoryCluster(path: String): Long? {
        val clean = normalizePath(path)
        if (clean.isEmpty() || clean == "/") return geometry.rootCluster
        val entry = stat(clean) ?: return null
        if (!entry.isDirectory) return null
        return if (entry.firstCluster >= 2L) entry.firstCluster else geometry.rootCluster
    }

    private fun readDirectoryEntries(startCluster: Long): List<FatDirEntry> =
        readRawDirectorySlots(startCluster).map { it.entry }

    private fun readExistingShortNames(startCluster: Long): Set<String> {
        val set = hashSetOf<String>()
        var cluster = startCluster
        var guard = 0
        while (cluster >= 2L && cluster < 0x0FFFFFF8L && guard++ < 4096) {
            val data = readCluster(cluster)
            var offset = 0
            while (offset + 32 <= data.size) {
                val first = data[offset].toInt() and 0xFF
                if (first == 0x00) return set
                if (first != 0xE5) {
                    val attr = data[offset + 11].toInt() and 0xFF
                    if (attr != 0x0F && (attr and 0x08) == 0) {
                        set += String(data, offset, 11, Charsets.US_ASCII)
                    }
                }
                offset += 32
            }
            cluster = nextCluster(cluster)
        }
        return set
    }

    private fun readRawDirectorySlots(startCluster: Long): List<RawDirSlot> {
        val out = mutableListOf<RawDirSlot>()
        val lfnFragments = mutableMapOf<Int, String>()
        val lfnPositions = mutableListOf<Pair<Long, Int>>()
        var cluster = startCluster
        var guard = 0
        while (cluster >= 2L && cluster < 0x0FFFFFF8L && guard++ < 4096) {
            val data = readCluster(cluster)
            var offset = 0
            while (offset + 32 <= data.size) {
                val first = data[offset].toInt() and 0xFF
                if (first == 0x00) {
                    return out
                }
                if (first == 0xE5) {
                    lfnFragments.clear()
                    lfnPositions.clear()
                    offset += 32
                    continue
                }
                val attr = data[offset + 11].toInt() and 0xFF
                if (attr == 0x0F) {
                    val seq = first and 0x1F
                    if (seq in 1..20) {
                        lfnFragments[seq] = parseLfnSlice(data, offset)
                        lfnPositions += cluster to offset
                    }
                    offset += 32
                    continue
                }
                val isVolLabel = (attr and 0x08) != 0
                if (isVolLabel) {
                    lfnFragments.clear()
                    lfnPositions.clear()
                    offset += 32
                    continue
                }

                val longName = if (lfnFragments.isNotEmpty()) {
                    val assembled = lfnFragments.keys.sorted().joinToString("") { lfnFragments[it].orEmpty() }
                    lfnFragments.clear()
                    assembled.trim().trimEnd('\u0000')
                } else ""
                val capturedLfn = lfnPositions.toList()
                lfnPositions.clear()

                val shortName = parseShortName(data, offset)
                val finalName = longName.ifBlank { shortName }
                if (finalName != "." && finalName != ".." && finalName.isNotBlank()) {
                    val highClus = u16(data, offset + 20).toLong()
                    val lowClus = u16(data, offset + 26).toLong()
                    val firstClus = (highClus shl 16) or lowClus
                    val fileSize = u32(data, offset + 28)
                    val isDir = (attr and 0x10) != 0
                    val wrtTime = u16(data, offset + 22)
                    val wrtDate = u16(data, offset + 24)
                    out += RawDirSlot(
                        entry = FatDirEntry(
                            name = finalName,
                            isDirectory = isDir,
                            sizeBytes = if (isDir) 0L else fileSize,
                            firstCluster = firstClus,
                            modifiedMs = decodeFatTimestamp(wrtDate, wrtTime)
                        ),
                        sfnCluster = cluster,
                        sfnOffset = offset,
                        lfnPositions = capturedLfn
                    )
                }
                offset += 32
            }
            cluster = nextCluster(cluster)
        }
        return out
    }

    private fun readCluster(cluster: Long): ByteArray {
        val lba = geometry.firstDataSector + (cluster - 2L) * geometry.sectorsPerCluster.toLong()
        return device.readSectors(lba, geometry.sectorsPerCluster)
    }

    private fun writeCluster(cluster: Long, data: ByteArray) {
        val lba = geometry.firstDataSector + (cluster - 2L) * geometry.sectorsPerCluster.toLong()
        val exact = if (data.size == geometry.clusterSizeBytes) data else data.copyOf(geometry.clusterSizeBytes)
        device.writeSectors(lba, exact)
    }

    private fun nextCluster(cluster: Long): Long {
        val fatByteOffset = cluster * 4L
        val fatSector = geometry.fatStartSector + (fatByteOffset / geometry.bytesPerSector)
        val inSectorOffset = (fatByteOffset % geometry.bytesPerSector).toInt()
        val sec = device.readSectors(fatSector, 1)
        return u32(sec, inSectorOffset) and 0x0FFFFFFFL
    }

    companion object {
        private const val FAT_FREE = 0x00000000L
        private const val FAT_EOC = 0x0FFFFFFFL

        fun mount(device: BlockDevice): Result<Fat32VolumeReader> = runCatching {
            val mbr = device.readSectors(0L, 1)
            require(mbr.size >= 512) { "Sector 0 smaller than 512 bytes" }
            val sig = u16(mbr, 510)
            require(sig == 0xAA55) { "Missing boot sector 0x55AA signature (found 0x${sig.toString(16)})" }

            val partStart = resolveFat32PartitionLba(device, mbr)
                ?: error("No FAT32 filesystem or MBR/GPT partition found on USB mass storage device")

            val vbr = if (partStart == 0L) mbr else device.readSectors(partStart, 1)
            val bytesPerSec = u16(vbr, 11)
            val secPerClus = vbr[13].toInt() and 0xFF
            val rsvd = u16(vbr, 14)
            val numFats = vbr[16].toInt() and 0xFF
            val fatSz16 = u16(vbr, 22)
            val fatSz32 = u32(vbr, 36)
            val rootEntCnt = u16(vbr, 17)
            val totSec16 = u16(vbr, 19).toLong()
            val totSec32 = u32(vbr, 32)
            val rootClus = u32(vbr, 44)
            val fsType = String(vbr, 82, 8, Charsets.US_ASCII).trim()

            require(bytesPerSec in setOf(512, 1024, 2048, 4096)) { "Unsupported sector size: $bytesPerSec" }
            require(secPerClus > 0 && (secPerClus and (secPerClus - 1)) == 0) { "Invalid cluster size: $secPerClus" }
            require(rootEntCnt == 0 && fatSz16 == 0 && fatSz32 > 0L) {
                "Drive partition is not FAT32 (fs='${fsType.ifBlank { "FAT12/16 or exFAT/NTFS" }}'); use Android SAF mount for exFAT/NTFS drives."
            }

            val label = String(vbr, 71, 11, Charsets.US_ASCII).trim().ifBlank { "USB_FAT32" }
            val totalSectors = if (totSec32 > 0L) totSec32 else totSec16
            val fatStart = partStart + rsvd.toLong()
            val firstData = fatStart + numFats.toLong() * fatSz32

            Fat32VolumeReader(
                device = device,
                geometry = Fat32Geometry(
                    partitionStartLba = partStart,
                    bytesPerSector = bytesPerSec,
                    sectorsPerCluster = secPerClus,
                    reservedSectors = rsvd,
                    numFats = numFats,
                    fatSizeSectors = fatSz32,
                    rootCluster = rootClus.coerceAtLeast(2L),
                    firstDataSector = firstData,
                    fatStartSector = fatStart,
                    totalSectors = totalSectors,
                    volumeLabel = label
                )
            )
        }

        private fun resolveFat32PartitionLba(device: BlockDevice, mbr: ByteArray): Long? {
            val fsSig32 = runCatching { String(mbr, 82, 5, Charsets.US_ASCII) }.getOrNull()
            if (fsSig32 == "FAT32") return 0L

            for (i in 0 until 4) {
                val base = 446 + i * 16
                val partType = mbr[base + 4].toInt() and 0xFF
                val startLba = u32(mbr, base + 8)
                val secCount = u32(mbr, base + 12)
                if (partType == 0xEE && startLba == 1L) {
                    val gptHdr = runCatching { device.readSectors(1L, 1) }.getOrNull() ?: continue
                    val sig = String(gptHdr, 0, 8, Charsets.US_ASCII)
                    if (sig == "EFI PART") {
                        val entryLba = u64(gptHdr, 72)
                        val entriesSec = runCatching { device.readSectors(entryLba, 1) }.getOrNull() ?: continue
                        val firstLba = u64(entriesSec, 32)
                        if (firstLba > 0L) return firstLba
                    }
                } else if (partType in setOf(0x0B, 0x0C, 0x0E, 0x01, 0x04, 0x06) && startLba > 0L && secCount > 0L) {
                    return startLba
                }
            }
            for (i in 0 until 4) {
                val base = 446 + i * 16
                val partType = mbr[base + 4].toInt() and 0xFF
                val startLba = u32(mbr, base + 8)
                if (partType != 0 && startLba > 0L) return startLba
            }
            return null
        }

        private fun normalizePath(path: String): String {
            val p = path.trim().replace('\\', '/')
            return if (p.isEmpty() || p == ".") "/" else if (p.startsWith("/")) p else "/$p"
        }

        private fun isValidFatName(name: String): Boolean {
            if (name.isBlank() || name == "." || name == ".." || name.length > 255) return false
            val illegal = setOf('<', '>', ':', '"', '/', '\\', '|', '?', '*')
            return name.none { it in illegal || it.code < 0x20 }
        }

        private fun buildUniqueShortName(longName: String, existingShortNames: Set<String>): ByteArray {
            val trimmed = longName.trim().trimEnd('.')
            val dotIdx = trimmed.lastIndexOf('.')
            val rawBase = (if (dotIdx > 0) trimmed.substring(0, dotIdx) else trimmed)
                .uppercase()
                .replace(Regex("[^A-Z0-9_\$~!#%&\\-{}()@'`^]"), "")
                .ifBlank { "FILE" }
            val rawExt = (if (dotIdx > 0 && dotIdx < trimmed.lastIndex) trimmed.substring(dotIdx + 1) else "")
                .uppercase()
                .replace(Regex("[^A-Z0-9_\$~!#%&\\-{}()@'`^]"), "")
                .take(3)

            fun pack(b: String, e: String): ByteArray {
                val out = ByteArray(11) { ' '.code.toByte() }
                b.take(8).forEachIndexed { idx, c -> out[idx] = c.code.toByte() }
                e.take(3).forEachIndexed { idx, c -> out[8 + idx] = c.code.toByte() }
                return out
            }

            if (rawBase.length <= 8 && trimmed.indexOf('.') == dotIdx && trimmed == trimmed.uppercase() &&
                !trimmed.contains(' ') && pack(rawBase, rawExt).let { String(it, Charsets.US_ASCII) !in existingShortNames }
            ) {
                return pack(rawBase, rawExt)
            }

            for (n in 1..9999) {
                val suffix = "~$n"
                val base = rawBase.take(8 - suffix.length) + suffix
                val cand = pack(base, rawExt)
                if (String(cand, Charsets.US_ASCII) !in existingShortNames) return cand
            }
            return pack("LUNA~999", rawExt)
        }

        private fun isExactShortName(name: String, sfn11: ByteArray): Boolean {
            val sfnRendered = parseShortName(sfn11, 0)
            return name == sfnRendered && !name.contains(' ')
        }

        private fun lfnChecksum(sfn11: ByteArray): Int {
            var sum = 0
            for (i in 0 until 11) {
                sum = (((sum and 1) shl 7) + (sum ushr 1) + (sfn11[i].toInt() and 0xFF)) and 0xFF
            }
            return sum
        }

        private fun encodeLfnRecord(name: String, seq: Int, ordinal: Int, checksum: Int): ByteArray {
            val rec = ByteArray(32)
            rec[0] = ordinal.toByte()
            rec[11] = 0x0F.toByte()
            rec[12] = 0x00.toByte()
            rec[13] = checksum.toByte()
            rec[26] = 0x00.toByte()
            rec[27] = 0x00.toByte()

            val startChar = (seq - 1) * 13
            val offsets = intArrayOf(1, 3, 5, 7, 9, 14, 16, 18, 20, 22, 24, 28, 30)
            for (i in 0 until 13) {
                val charIdx = startChar + i
                val codeUnit = when {
                    charIdx < name.length -> name[charIdx].code
                    charIdx == name.length -> 0x0000
                    else -> 0xFFFF
                }
                val off = offsets[i]
                rec[off] = (codeUnit and 0xFF).toByte()
                rec[off + 1] = ((codeUnit ushr 8) and 0xFF).toByte()
            }
            return rec
        }

        private fun writeShortEntry(
            buf: ByteArray,
            offset: Int,
            sfn11: ByteArray,
            attr: Int,
            firstCluster: Long,
            sizeBytes: Long,
            fatDate: Int,
            fatTime: Int
        ) {
            System.arraycopy(sfn11, 0, buf, offset, 11)
            buf[offset + 11] = attr.toByte()
            buf[offset + 12] = 0
            buf[offset + 13] = 0
            putU16(buf, offset + 14, fatTime)
            putU16(buf, offset + 16, fatDate)
            putU16(buf, offset + 18, fatDate)
            updateSfnMetadata(buf, offset, firstCluster, sizeBytes, fatDate, fatTime)
        }

        private fun updateSfnMetadata(
            buf: ByteArray,
            offset: Int,
            firstCluster: Long,
            sizeBytes: Long,
            modifiedMs: Long
        ) {
            val (fatDate, fatTime) = encodeFatTimestamp(modifiedMs)
            updateSfnMetadata(buf, offset, firstCluster, sizeBytes, fatDate, fatTime)
        }

        private fun updateSfnMetadata(
            buf: ByteArray,
            offset: Int,
            firstCluster: Long,
            sizeBytes: Long,
            fatDate: Int,
            fatTime: Int
        ) {
            val highClus = ((firstCluster ushr 16) and 0xFFFFL).toInt()
            val lowClus = (firstCluster and 0xFFFFL).toInt()
            putU16(buf, offset + 20, highClus)
            putU16(buf, offset + 22, fatTime)
            putU16(buf, offset + 24, fatDate)
            putU16(buf, offset + 26, lowClus)
            putU32(buf, offset + 28, sizeBytes)
        }

        private fun encodeFatTimestamp(ms: Long): Pair<Int, Int> {
            val cal = java.util.GregorianCalendar().apply { timeInMillis = ms }
            val year = (cal.get(java.util.Calendar.YEAR) - 1980).coerceIn(0, 127)
            val month = (cal.get(java.util.Calendar.MONTH) + 1).coerceIn(1, 12)
            val day = cal.get(java.util.Calendar.DAY_OF_MONTH).coerceIn(1, 31)
            val hour = cal.get(java.util.Calendar.HOUR_OF_DAY).coerceIn(0, 23)
            val min = cal.get(java.util.Calendar.MINUTE).coerceIn(0, 59)
            val sec2 = (cal.get(java.util.Calendar.SECOND) / 2).coerceIn(0, 29)
            val date = (year shl 9) or (month shl 5) or day
            val time = (hour shl 11) or (min shl 5) or sec2
            return date to time
        }

        private fun parseShortName(data: ByteArray, offset: Int): String {
            val rawBase = String(data, offset, 8, Charsets.US_ASCII).trimEnd(' ')
            val rawExt = String(data, offset + 8, 3, Charsets.US_ASCII).trimEnd(' ')
            return if (rawExt.isEmpty()) rawBase else "$rawBase.$rawExt"
        }

        private fun parseLfnSlice(data: ByteArray, offset: Int): String {
            val sb = StringBuilder()
            val ranges = listOf(1..10, 14..25, 28..31)
            for (r in ranges) {
                var i = r.first
                while (i <= r.last) {
                    val code = u16(data, offset + i)
                    if (code == 0x0000 || code == 0xFFFF) return sb.toString()
                    sb.append(code.toChar())
                    i += 2
                }
            }
            return sb.toString()
        }

        private fun decodeFatTimestamp(date: Int, time: Int): Long {
            val year = ((date shr 9) and 0x7F) + 1980
            val month = ((date shr 5) and 0x0F).coerceIn(1, 12)
            val day = (date and 0x1F).coerceIn(1, 31)
            val hour = ((time shr 11) and 0x1F).coerceIn(0, 23)
            val minute = ((time shr 5) and 0x3F).coerceIn(0, 59)
            val sec = ((time and 0x1F) * 2).coerceIn(0, 59)
            return runCatching {
                java.util.GregorianCalendar(year, month - 1, day, hour, minute, sec).timeInMillis
            }.getOrDefault(System.currentTimeMillis())
        }

        private fun u16(b: ByteArray, o: Int): Int =
            (b[o].toInt() and 0xFF) or ((b[o + 1].toInt() and 0xFF) shl 8)

        private fun putU16(b: ByteArray, o: Int, v: Int) {
            b[o] = (v and 0xFF).toByte()
            b[o + 1] = ((v ushr 8) and 0xFF).toByte()
        }

        private fun u32(b: ByteArray, o: Int): Long =
            ByteBuffer.wrap(b, o, 4).order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xFFFFFFFFL

        private fun putU32(b: ByteArray, o: Int, v: Long) {
            b[o] = (v and 0xFF).toByte()
            b[o + 1] = ((v ushr 8) and 0xFF).toByte()
            b[o + 2] = ((v ushr 16) and 0xFF).toByte()
            b[o + 3] = ((v ushr 24) and 0xFF).toByte()
        }

        private fun u64(b: ByteArray, o: Int): Long =
            ByteBuffer.wrap(b, o, 8).order(ByteOrder.LITTLE_ENDIAN).long
    }
}
