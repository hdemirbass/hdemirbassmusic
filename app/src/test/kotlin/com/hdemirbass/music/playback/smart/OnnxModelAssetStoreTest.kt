package com.hdemirbassmusic.music.playback.smart

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest

class OnnxModelAssetStoreTest {
    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    @Test
    fun extractsVerifiesCachesMarkerAndCleansStaleFiles() {
        val root = Files.createTempDirectory("onnx-store-test").toFile()
        try {
            val targetDir = File(root, "nobackup/onnx_models")
            val legacyDir = File(root, "files").apply { mkdirs() }
            val staleLegacy = File(legacyDir, "old.onnx").apply { writeText("stale") }
            val payload = "onnx-model-payload-12345".toByteArray()
            val hash = sha256Hex(payload)

            var opens = 0
            val first = OnnxModelAssetStore.ensureVerifiedFile(
                targetDir = targetDir,
                fileName = "model.onnx",
                expectedSizeBytes = payload.size.toLong(),
                expectedSha256 = hash,
                legacyDirs = listOf(legacyDir),
                staleFileNames = listOf("old.onnx"),
                openSource = {
                    opens++
                    ByteArrayInputStream(payload)
                },
            )
            assertEquals(1, opens)
            assertArrayEquals(payload, first.readBytes())
            assertFalse(staleLegacy.exists())
            assertTrue(File(targetDir, "model.onnx.sha256").isFile)

            // Second call uses the fast-path size + marker check without re-opening the asset.
            val second = OnnxModelAssetStore.ensureVerifiedFile(
                targetDir = targetDir,
                fileName = "model.onnx",
                expectedSizeBytes = payload.size.toLong(),
                expectedSha256 = hash,
                legacyDirs = listOf(legacyDir),
                openSource = {
                    opens++
                    ByteArrayInputStream(payload)
                },
            )
            assertEquals(1, opens)
            assertEquals(first, second)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun migratesValidLegacyFileWithoutReextracting() {
        val root = Files.createTempDirectory("onnx-migrate-test").toFile()
        try {
            val targetDir = File(root, "nobackup/onnx_models")
            val legacyDir = File(root, "files").apply { mkdirs() }
            val payload = "valid-legacy-checkpoint".toByteArray()
            val legacyFile = File(legacyDir, "model.onnx").apply { writeBytes(payload) }

            var opens = 0
            val result = OnnxModelAssetStore.ensureVerifiedFile(
                targetDir = targetDir,
                fileName = "model.onnx",
                expectedSizeBytes = payload.size.toLong(),
                expectedSha256 = sha256Hex(payload),
                legacyDirs = listOf(legacyDir),
                openSource = {
                    opens++
                    ByteArrayInputStream(payload)
                },
            )
            assertEquals(0, opens)
            assertArrayEquals(payload, result.readBytes())
            assertFalse(legacyFile.exists())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun rejectsTruncatedOversizedAndCorruptPayloadsLeavingNoPartialTarget() {
        val root = Files.createTempDirectory("onnx-corrupt-test").toFile()
        try {
            val targetDir = File(root, "nobackup/onnx_models")
            val expected = "expected-bytes".toByteArray()
            val hash = sha256Hex(expected)

            assertThrows(IllegalStateException::class.java) {
                OnnxModelAssetStore.ensureVerifiedFile(
                    targetDir = targetDir,
                    fileName = "model.onnx",
                    expectedSizeBytes = expected.size.toLong(),
                    expectedSha256 = hash,
                    openSource = { ByteArrayInputStream("short".toByteArray()) },
                )
            }
            assertFalse(File(targetDir, "model.onnx").exists())

            assertThrows(IllegalStateException::class.java) {
                OnnxModelAssetStore.ensureVerifiedFile(
                    targetDir = targetDir,
                    fileName = "model.onnx",
                    expectedSizeBytes = expected.size.toLong(),
                    expectedSha256 = hash,
                    openSource = { ByteArrayInputStream("way-too-many-bytes-here".toByteArray()) },
                )
            }
            assertFalse(File(targetDir, "model.onnx").exists())

            assertThrows(IllegalStateException::class.java) {
                OnnxModelAssetStore.ensureVerifiedFile(
                    targetDir = targetDir,
                    fileName = "model.onnx",
                    expectedSizeBytes = expected.size.toLong(),
                    expectedSha256 = hash,
                    openSource = { ByteArrayInputStream("tampered-byte!".toByteArray()) },
                )
            }
            assertFalse(File(targetDir, "model.onnx").exists())
            assertTrue(targetDir.listFiles { _, name -> ".tmp." in name }.orEmpty().isEmpty())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun demucsDownloadUrlValidationRequiresPublicHttps() {
        assertTrue(DemucsModel.isValidDownloadUrl(DemucsModel.DEFAULT_URL))
        assertTrue(DemucsModel.isValidDownloadUrl("https://cdn.example.org/models/htdemucs.onnx?download=1"))
        listOf(
            "",
            "http://cdn.example.org/htdemucs.onnx",
            "file:///sdcard/htdemucs.onnx",
            "https://user:pass@cdn.example.org/htdemucs.onnx",
            "https://127.0.0.1/htdemucs.onnx",
            "https://192.168.1.10/htdemucs.onnx",
            "https://169.254.169.254/latest/meta-data",
            "https://localhost/htdemucs.onnx",
            "https://[::1]/htdemucs.onnx",
        ).forEach { url ->
            assertFalse("Expected rejection for $url", DemucsModel.isValidDownloadUrl(url))
        }
    }

    @Test
    fun openConfiguredRemoteModelRejectsBlankInsecureAndPrivateUrls() {
        listOf(
            "",
            "   ",
            "http://example.org/beat.onnx",
            "https://127.0.0.1/beat.onnx",
            "https://10.0.0.1/beat.onnx",
            "https://user:pw@example.org/beat.onnx",
        ).forEach { url ->
            assertThrows(IllegalStateException::class.java) {
                OnnxModelAssetStore.openConfiguredRemoteModel(url, "beat_this_u8.onnx")
            }
        }
    }

    @Test
    fun idleReleaserInvokesRegisteredHolder() {
        var observedMaxIdle: Long? = null
        val hook = OnnxSessionIdleReleaser.Releasable { maxIdle -> observedMaxIdle = maxIdle }
        OnnxSessionIdleReleaser.register(hook)
        OnnxSessionIdleReleaser.releaseIdle(maxIdleMs = 0L)
        assertEquals(0L, observedMaxIdle)
    }
}
