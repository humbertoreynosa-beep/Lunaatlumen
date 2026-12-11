package com.example.data.persistence

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

data class FileReadRecoveryResult(
    val text: String?,
    val recoveredFromBackup: Boolean = false,
    val quarantinedCorruptFile: String? = null
)

data class StorageIntegrityReport(
    val directoryPath: String,
    val checkedFiles: Int,
    val healthyFiles: Int,
    val recoveredFromBackup: Int,
    val corruptFiles: Int,
    val orphanTempFiles: Int,
    val quarantinedFiles: Int = 0,
    val issues: List<String> = emptyList()
)

/**
 * Unified crash-safe persistence layer for Luna.OsX JSON stores.
 *
 * Guarantees:
 * - Temp-file write + FileDescriptor sync + atomic rename
 * - Automatic `.bak` shadow rotation of last known-good state
 * - SHA-256 sidecar verification (`.sha256`) on read
 * - Corrupt payload quarantine (`.corrupt.<ts>`) + automatic `.bak` recovery
 */
object AtomicFileStore {

    private val locks = ConcurrentHashMap<String, Any>()

    private fun lockFor(file: File): Any = locks.computeIfAbsent(file.absolutePath) { Any() }

    fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        val sb = StringBuilder(digest.size * 2)
        for (b in digest) {
            sb.append(String.format("%02x", b.toInt() and 0xff))
        }
        return sb.toString()
    }

    fun writeTextAtomic(
        target: File,
        text: String,
        writeBackup: Boolean = true,
        writeChecksum: Boolean = true
    ) {
        writeBytesAtomic(
            target = target,
            bytes = text.toByteArray(Charsets.UTF_8),
            writeBackup = writeBackup,
            writeChecksum = writeChecksum
        )
    }

    fun writeBytesAtomic(
        target: File,
        bytes: ByteArray,
        writeBackup: Boolean = true,
        writeChecksum: Boolean = true,
        afterStageHook: (() -> Unit)? = null
    ) {
        synchronized(lockFor(target)) {
            target.parentFile?.mkdirs()
            val tmp = File(target.parentFile, "${target.name}.tmp")
            try {
                FileOutputStream(tmp).use { fos ->
                    fos.write(bytes)
                    fos.flush()
                    runCatching { fos.fd.sync() }
                }

                afterStageHook?.invoke()

                if (writeBackup && target.exists() && target.length() > 0L) {
                    val bak = File(target.parentFile, "${target.name}.bak")
                    val existingBytes = runCatching { target.readBytes() }.getOrNull()
                    if (existingBytes != null && existingBytes.isNotEmpty()) {
                        val bakTmp = File(target.parentFile, "${target.name}.bak.tmp")
                        runCatching {
                            FileOutputStream(bakTmp).use { bfos ->
                                bfos.write(existingBytes)
                                bfos.flush()
                                runCatching { bfos.fd.sync() }
                            }
                            if (!bakTmp.renameTo(bak)) {
                                bakTmp.copyTo(bak, overwrite = true)
                                bakTmp.delete()
                            }
                        }
                    }
                }

                if (!tmp.renameTo(target)) {
                    val bakFallback = File(target.parentFile, "${target.name}.swap_bak")
                    val hadTarget = target.exists()
                    if (hadTarget) {
                        runCatching { target.copyTo(bakFallback, overwrite = true) }
                    }
                    try {
                        tmp.copyTo(target, overwrite = true)
                    } catch (t: Throwable) {
                        if (hadTarget && bakFallback.exists()) {
                            runCatching { bakFallback.copyTo(target, overwrite = true) }
                        }
                        throw t
                    } finally {
                        bakFallback.delete()
                        tmp.delete()
                    }
                }

                if (writeChecksum) {
                    val sumFile = File(target.parentFile, "${target.name}.sha256")
                    val sumTmp = File(target.parentFile, "${target.name}.sha256.tmp")
                    val hex = sha256Hex(bytes)
                    runCatching {
                        sumTmp.writeText(hex, Charsets.UTF_8)
                        if (!sumTmp.renameTo(sumFile)) {
                            sumTmp.copyTo(sumFile, overwrite = true)
                            sumTmp.delete()
                        }
                    }
                }
            } catch (t: Throwable) {
                tmp.delete()
                throw t
            }
        }
    }

    fun deleteAll(target: File) {
        synchronized(lockFor(target)) {
            target.delete()
            File(target.parentFile, "${target.name}.tmp").delete()
            File(target.parentFile, "${target.name}.bak").delete()
            File(target.parentFile, "${target.name}.bak.tmp").delete()
            File(target.parentFile, "${target.name}.sha256").delete()
            File(target.parentFile, "${target.name}.sha256.tmp").delete()
        }
    }

    fun readTextWithRecovery(
        target: File,
        validateJson: Boolean = true
    ): FileReadRecoveryResult {
        synchronized(lockFor(target)) {
            val bak = File(target.parentFile, "${target.name}.bak")
            val sumFile = File(target.parentFile, "${target.name}.sha256")

            if (target.exists()) {
                val primaryBytes = runCatching { target.readBytes() }.getOrNull()
                if (primaryBytes != null && primaryBytes.isNotEmpty()) {
                    val primaryText = String(primaryBytes, Charsets.UTF_8)
                    val checksumValid = verifyChecksumIfPresent(primaryBytes, sumFile)
                    val jsonValid = !validateJson || isValidJsonPayload(primaryText)
                    if (checksumValid && jsonValid) {
                        return FileReadRecoveryResult(text = primaryText)
                    }
                }
                // Primary exists but failed checksum or JSON parse -> quarantine and attempt .bak recovery
                val quarantined = quarantineCorruptFile(target)
                if (bak.exists()) {
                    val bakBytes = runCatching { bak.readBytes() }.getOrNull()
                    if (bakBytes != null && bakBytes.isNotEmpty()) {
                        val bakText = String(bakBytes, Charsets.UTF_8)
                        if (!validateJson || isValidJsonPayload(bakText)) {
                            // Promote recovered backup back to primary
                            writeTextAtomic(target, bakText, writeBackup = false, writeChecksum = true)
                            return FileReadRecoveryResult(
                                text = bakText,
                                recoveredFromBackup = true,
                                quarantinedCorruptFile = quarantined?.name
                            )
                        }
                    }
                }
                return FileReadRecoveryResult(
                    text = null,
                    recoveredFromBackup = false,
                    quarantinedCorruptFile = quarantined?.name
                )
            }

            // Primary missing (e.g. crash mid-rename) -> recover from .bak if valid
            if (bak.exists()) {
                val bakBytes = runCatching { bak.readBytes() }.getOrNull()
                if (bakBytes != null && bakBytes.isNotEmpty()) {
                    val bakText = String(bakBytes, Charsets.UTF_8)
                    if (!validateJson || isValidJsonPayload(bakText)) {
                        writeTextAtomic(target, bakText, writeBackup = false, writeChecksum = true)
                        return FileReadRecoveryResult(
                            text = bakText,
                            recoveredFromBackup = true
                        )
                    }
                }
            }
            return FileReadRecoveryResult(text = null)
        }
    }

    fun readTextOrNull(target: File, validateJson: Boolean = true): String? =
        readTextWithRecovery(target, validateJson).text

    fun auditDirectory(dir: File, repairIfPossible: Boolean = false): StorageIntegrityReport {
        if (!dir.exists() || !dir.isDirectory) {
            return StorageIntegrityReport(
                directoryPath = dir.absolutePath,
                checkedFiles = 0,
                healthyFiles = 0,
                recoveredFromBackup = 0,
                corruptFiles = 0,
                orphanTempFiles = 0
            )
        }
        val children = dir.listFiles()?.toList().orEmpty()
        val tempFiles = children.filter { it.name.endsWith(".tmp") }
        val jsonTargets = children.filter { it.isFile && it.name.endsWith(".json") }
        // Also check orphaned .bak files whose primary .json was lost
        val bakOrphans = children.filter { f ->
            f.isFile && f.name.endsWith(".json.bak") &&
                !File(dir, f.name.removeSuffix(".bak")).exists()
        }.map { File(dir, it.name.removeSuffix(".bak")) }

        val targets = (jsonTargets + bakOrphans).distinctBy { it.name }
        var healthy = 0
        var recovered = 0
        var corrupt = 0
        var cleanedTmp = 0
        val issues = mutableListOf<String>()

        if (repairIfPossible) {
            for (tmp in tempFiles) {
                if (runCatching { tmp.delete() }.getOrDefault(false)) cleanedTmp++
            }
        } else if (tempFiles.isNotEmpty()) {
            issues += "${tempFiles.size} orphan .tmp file(s) in ${dir.name}"
        }

        for (target in targets) {
            synchronized(lockFor(target)) {
                val bak = File(dir, "${target.name}.bak")
                val sumFile = File(dir, "${target.name}.sha256")
                val bytes = if (target.exists()) runCatching { target.readBytes() }.getOrNull() else null
                val okPrimary = bytes != null && bytes.isNotEmpty() &&
                    verifyChecksumIfPresent(bytes, sumFile) &&
                    isValidJsonPayload(String(bytes, Charsets.UTF_8))

                if (okPrimary) {
                    healthy++
                } else if (repairIfPossible) {
                    val outcome = readTextWithRecovery(target, validateJson = true)
                    if (outcome.recoveredFromBackup) {
                        recovered++
                        issues += "Recovered ${target.name} from .bak"
                    } else if (outcome.quarantinedCorruptFile != null) {
                        corrupt++
                        issues += "Quarantined corrupt ${target.name} -> ${outcome.quarantinedCorruptFile}"
                    }
                } else {
                    corrupt++
                    val reason = if (!target.exists()) "missing primary with .bak present" else "checksum or JSON invalid"
                    issues += "${target.name} ($reason)"
                }
            }
        }

        val existingCorruptCount = dir.listFiles()?.count { ".corrupt." in it.name } ?: 0
        return StorageIntegrityReport(
            directoryPath = dir.absolutePath,
            checkedFiles = targets.size,
            healthyFiles = healthy,
            recoveredFromBackup = recovered,
            corruptFiles = corrupt,
            orphanTempFiles = if (repairIfPossible) 0 else tempFiles.size,
            quarantinedFiles = existingCorruptCount,
            issues = issues
        )
    }

    fun cleanupOrphanTempFiles(dir: File): Int {
        if (!dir.exists() || !dir.isDirectory) return 0
        var deleted = 0
        dir.listFiles()?.forEach { f ->
            if (f.isFile && f.name.endsWith(".tmp")) {
                if (runCatching { f.delete() }.getOrDefault(false)) deleted++
            }
        }
        return deleted
    }

    private fun verifyChecksumIfPresent(bytes: ByteArray, sumFile: File): Boolean {
        if (!sumFile.exists()) return true
        val expected = runCatching { sumFile.readText(Charsets.UTF_8).trim() }.getOrNull()
        if (expected.isNullOrEmpty() || expected.length < 32) return true
        return sha256Hex(bytes).equals(expected, ignoreCase = true)
    }

    private fun isValidJsonPayload(text: String): Boolean {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return false
        return when {
            trimmed.startsWith("{") -> runCatching { JSONObject(trimmed) }.isSuccess
            trimmed.startsWith("[") -> runCatching { JSONArray(trimmed) }.isSuccess
            else -> false
        }
    }

    private fun quarantineCorruptFile(target: File): File? {
        if (!target.exists()) return null
        val quarantined = File(target.parentFile, "${target.name}.corrupt.${System.currentTimeMillis()}")
        return if (target.renameTo(quarantined)) quarantined else {
            runCatching {
                target.copyTo(quarantined, overwrite = true)
                target.delete()
                quarantined
            }.getOrNull()
        }
    }
}
