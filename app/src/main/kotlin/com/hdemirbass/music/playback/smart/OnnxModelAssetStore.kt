/**
 * hdemirbassmusic Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.hdemirbassmusic.music.playback.smart

import android.content.Context
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

/**
 * Extracts and verifies ONNX model files in `noBackupFilesDir` so Android Auto Backup never
 * exceeds its 25 MB quota, and writes atomically via a `.tmp` sibling so interrupted copies
 * never wedge inference with a truncated file.
 *
 * Also supports externally provisioned/downloaded models residing at the same target path
 * (when verified against [expectedSizeBytes] and [expectedSha256]), preparing for future
 * on-demand delivery once hosted download URLs are configured.
 */
internal object OnnxModelAssetStore {
    const val SUBDIR = "onnx_models"

    /**
     * Ensures [fileName] exists intact under [targetDir]. If a valid verified file already exists
     * (matching [expectedSizeBytes] and its recorded `.sha256` marker, or verified directly),
     * returns it without re-copying. Otherwise extracts via [openSource] to a `.tmp` file,
     * validates exact byte count and SHA-256, and atomically moves it into place.
     */
    fun ensureVerifiedFile(
        targetDir: File,
        fileName: String,
        expectedSizeBytes: Long,
        expectedSha256: String,
        legacyDirs: List<File> = emptyList(),
        staleFileNames: List<String> = emptyList(),
        openSource: () -> InputStream,
    ): File {
        require(expectedSizeBytes > 0) { "expectedSizeBytes must be positive" }
        val normalizedExpected = expectedSha256.lowercase()
        targetDir.mkdirs()

        // Clean up retired model checkpoints and any legacy filesDir copies to avoid double disk usage.
        for (stale in staleFileNames) {
            File(targetDir, stale).delete()
            File(targetDir, "$stale.sha256").delete()
            for (legacyDir in legacyDirs) {
                File(legacyDir, stale).delete()
            }
        }

        val target = File(targetDir, fileName)
        val marker = File(targetDir, "$fileName.sha256")

        if (isFastVerified(target, marker, expectedSizeBytes, normalizedExpected)) {
            deleteLegacyCopies(legacyDirs, fileName)
            return target
        }

        // If target already exists (e.g. upgraded from a version without a marker, or pre-downloaded),
        // hash it once before re-extracting.
        if (target.isFile && target.length() == expectedSizeBytes && sha256(target) == normalizedExpected) {
            writeMarker(marker, normalizedExpected)
            deleteLegacyCopies(legacyDirs, fileName)
            return target
        }

        // Remove any truncated/corrupt leftover before writing.
        target.delete()
        marker.delete()

        // Try migrating a valid legacy filesDir copy before copying from APK assets again.
        for (legacyDir in legacyDirs) {
            val legacy = File(legacyDir, fileName)
            if (legacy.isFile && legacy.length() == expectedSizeBytes && sha256(legacy) == normalizedExpected) {
                if (moveAtomically(legacy, target)) {
                    writeMarker(marker, normalizedExpected)
                    deleteLegacyCopies(legacyDirs, fileName)
                    return target
                }
            }
            legacy.delete()
        }

        val tmp = File(targetDir, "$fileName.tmp.${System.nanoTime()}")
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            var written = 0L
            openSource().use { input ->
                tmp.outputStream().buffered().use { output ->
                    val buffer = ByteArray(128 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        written += read
                        check(written <= expectedSizeBytes) {
                            "ONNX model $fileName exceeded expected size ($expectedSizeBytes bytes)"
                        }
                        digest.update(buffer, 0, read)
                        output.write(buffer, 0, read)
                    }
                    output.flush()
                }
            }
            check(written == expectedSizeBytes) {
                "ONNX model $fileName truncated: expected $expectedSizeBytes bytes, got $written"
            }
            val actualSha = digest.digest().joinToString("") { "%02x".format(it) }
            check(actualSha == normalizedExpected) {
                "ONNX model $fileName checksum mismatch: expected $normalizedExpected, got $actualSha"
            }
            check(moveAtomically(tmp, target)) {
                "Could not atomically install ONNX model $fileName"
            }
            writeMarker(marker, normalizedExpected)
            return target
        } catch (error: Throwable) {
            tmp.delete()
            target.delete()
            marker.delete()
            throw error
        }
    }

    /** Convenience wrapper for bundled APK assets targeting `context.noBackupFilesDir/onnx_models`. */
    fun ensureBundledAsset(
        context: Context,
        assetName: String,
        expectedSizeBytes: Long,
        expectedSha256: String,
        staleAssetNames: List<String> = emptyList(),
    ): File = ensureVerifiedFile(
        targetDir = File(context.noBackupFilesDir, SUBDIR),
        fileName = assetName,
        expectedSizeBytes = expectedSizeBytes,
        expectedSha256 = expectedSha256,
        legacyDirs = listOf(context.filesDir),
        staleFileNames = staleAssetNames,
        openSource = { context.assets.open(assetName) },
    )

    internal fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buffer = ByteArray(256 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun isFastVerified(
        target: File,
        marker: File,
        expectedSizeBytes: Long,
        expectedSha256: String,
    ): Boolean {
        if (!target.isFile || target.length() != expectedSizeBytes) return false
        if (!marker.isFile) return false
        val recorded = runCatching { marker.readText().trim() }.getOrNull()
        return recorded == expectedSha256
    }

    private fun writeMarker(marker: File, sha256: String) {
        val tmp = File(marker.parentFile, "${marker.name}.tmp")
        runCatching {
            tmp.writeText(sha256)
            if (!moveAtomically(tmp, marker)) tmp.delete()
        }.onFailure { tmp.delete() }
    }

    private fun deleteLegacyCopies(legacyDirs: List<File>, fileName: String) {
        for (legacyDir in legacyDirs) {
            File(legacyDir, fileName).delete()
        }
    }

    internal fun moveAtomically(source: File, destination: File): Boolean {
        return runCatching {
            Files.move(
                source.toPath(),
                destination.toPath(),
                StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING,
            )
            true
        }.getOrElse {
            runCatching {
                Files.move(source.toPath(), destination.toPath(), StandardCopyOption.REPLACE_EXISTING)
                true
            }.getOrElse {
                if (destination.exists()) destination.delete()
                source.renameTo(destination)
            }
        }
    }
}
