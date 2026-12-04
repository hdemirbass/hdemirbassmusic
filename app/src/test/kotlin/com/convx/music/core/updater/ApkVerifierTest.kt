package com.hdemirbassmusic.music.core.updater

import android.content.ContextWrapper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.MessageDigest

/**
 * JVM checks for the stages of [ApkVerifier] that run before the PackageManager is consulted.
 * Package name, versionCode and signing-certificate checks need a real PackageManager and are
 * covered on device; these tests pin down that the file checks fail closed.
 */
class ApkVerifierTest {

    @get:Rule
    val folder = TemporaryFolder()

    // A Context whose PackageManager is unavailable (android.jar stubs return null). Any code path
    // that gets past the size and SHA-256 checks therefore cannot finish successfully.
    private val verifier = ApkVerifier(ContextWrapper(null))

    private fun apk(bytes: ByteArray = ByteArray(2_048) { it.toByte() }): File =
        folder.newFile("update.apk").apply { writeBytes(bytes) }

    private fun sha256(file: File) =
        MessageDigest.getInstance("SHA-256").digest(file.readBytes()).joinToString("") { "%02x".format(it) }

    private fun asset(file: File, sha256: String = sha256(file), size: Long = file.length()) = UpdateAsset(
        name = "hdemirbassmusic-universal-foss.apk",
        url = "https://github.com/hdemirbass/hdemirbassmusic/releases/download/v2.0.7/hdemirbassmusic-universal-foss.apk",
        size = size,
        sha256 = sha256,
        versionCode = 200_079_999,
        variant = "foss",
        abis = listOf("arm64-v8a", "x86_64"),
        minSdk = 26,
    )

    private fun assertVerificationFailure(file: File, asset: UpdateAsset) {
        val failure = assertThrows(UpdateException::class.java) { verifier.verify(file, asset) }
        assertEquals(UpdateFailure.VERIFICATION, failure.failure)
    }

    @Test
    fun missingFileFailsVerification() {
        val file = apk()
        val asset = asset(file)
        file.delete()
        assertVerificationFailure(file, asset)
    }

    @Test
    fun directoryInsteadOfFileFailsVerification() {
        val dir = folder.newFolder("update-dir.apk")
        assertVerificationFailure(dir, asset(apk()).copy(size = 0))
    }

    @Test
    fun sizeMismatchFailsVerification() {
        val file = apk()
        assertVerificationFailure(file, asset(file, size = file.length() + 1))
        assertVerificationFailure(file, asset(file, size = file.length() - 1))
    }

    @Test
    fun digestMismatchFailsVerification() {
        val file = apk()
        assertVerificationFailure(file, asset(file, sha256 = "0".repeat(64)))
        val tampered = sha256(file).let { (if (it[0] == 'a') "b" else "a") + it.substring(1) }
        assertVerificationFailure(file, asset(file, sha256 = tampered))
    }

    @Test
    fun matchingDigestAloneIsNeverEnough() {
        val file = apk()
        listOf(sha256(file), sha256(file).uppercase()).forEach { digest ->
            // The hash check passes (case-insensitively), so verification must go on to the package and
            // signature checks instead of returning; without a PackageManager it cannot succeed.
            val error = runCatching { verifier.verify(file, asset(file, sha256 = digest)) }.exceptionOrNull()
            assertNotNull("verify() returned without checking the package signature", error)
            assertFalse(
                "a matching digest was reported as a digest failure",
                error is UpdateException && error.failure == UpdateFailure.VERIFICATION,
            )
        }
    }
}
