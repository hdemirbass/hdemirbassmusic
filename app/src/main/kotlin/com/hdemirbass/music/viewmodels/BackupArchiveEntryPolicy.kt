package com.hdemirbassmusic.music.viewmodels

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream

/**
 * Resolves and validates entries inside the Android backup ZIP archive.
 */
internal object BackupArchiveEntryPolicy {
    private const val BACKGROUND_DIRECTORY = "home_background_files/"
    private const val BACKGROUND_FILE_PREFIX = "home_background_"

    const val MAX_ENTRIES = 512
    const val MAX_MANIFEST_BYTES = 2L * 1024 * 1024
    const val MAX_ENTRY_BYTES = 256L * 1024 * 1024
    const val MAX_TOTAL_UNCOMPRESSED_BYTES = 512L * 1024 * 1024

    /**
     * AndroidKeyStore-encrypted SharedPreferences files are bound to the originating device's
     * hardware/OS keystore and cannot be decrypted on another device.
     */
    val DEVICE_BOUND_SHARED_PREFS_FILES = setOf(
        "spotify_provider_credentials.xml",
        "network_music_sources.xml",
    )

    /** Plaintext credential SharedPreferences files excluded from unencrypted backups by default. */
    val CREDENTIAL_SHARED_PREFS_FILES = setOf(
        "lyrics_credentials.xml",
    )

    /** MMKV auth cache mirror files (re-seeded from DataStore on startup). */
    val EXCLUDED_MMKV_FILES = setOf(
        "auth_seed",
        "auth_seed.crc",
    )

    fun shouldBackupSharedPrefs(fileName: String, includeCredentials: Boolean = false): Boolean {
        if (!fileName.endsWith(".xml")) return false
        if (fileName in DEVICE_BOUND_SHARED_PREFS_FILES) return false
        if (!includeCredentials && fileName in CREDENTIAL_SHARED_PREFS_FILES) return false
        return true
    }

    fun shouldRestoreSharedPrefs(fileName: String): Boolean =
        fileName.endsWith(".xml") && fileName !in DEVICE_BOUND_SHARED_PREFS_FILES

    fun shouldIncludeMmkvFile(fileName: String): Boolean =
        fileName !in EXCLUDED_MMKV_FILES

    fun backgroundFileName(entryName: String): String? {
        if (!entryName.startsWith(BACKGROUND_DIRECTORY)) return null

        val fileName = entryName.removePrefix(BACKGROUND_DIRECTORY)
        if (fileName.isBlank() || fileName != fileName.substringAfterLast('/')) return null
        if ('\\' in fileName || fileName == "." || fileName == "..") return null
        if (!fileName.startsWith(BACKGROUND_FILE_PREFIX)) return null

        return fileName
    }

    fun backgroundDestination(filesDir: File, entryName: String): File? {
        val fileName = backgroundFileName(entryName) ?: return null
        val destination = filesDir.resolve(fileName)
        require(destination.canonicalFile == filesDir.canonicalFile.resolve(fileName)) {
            "Background restore destination escapes the app files directory"
        }
        return destination
    }

    /**
     * Resolves the flat file name of a directory-prefixed entry (`shared_prefs/jam.xml`,
     * `custom_fonts/Foo.ttf`, `mmkv/eq_profiles` + `.crc`) under [directory], rejecting
     * path traversal, separators and symlinks that would escape [directory].
     */
    fun safeFileUnder(directory: File, entryName: String, prefix: String): File? {
        if (!entryName.startsWith(prefix)) return null

        val fileName = entryName.removePrefix(prefix)
        if (fileName.isBlank() || fileName != fileName.substringAfterLast('/')) return null
        if ('\\' in fileName || fileName == "." || fileName == "..") return null

        val destination = directory.resolve(fileName)
        require(destination.canonicalFile == directory.canonicalFile.resolve(fileName)) {
            "Restore destination for $entryName escapes $directory"
        }
        return destination
    }

    /** Reads a UTF-8 zip entry while enforcing an upper bound in memory. */
    fun readBoundedUtf8(input: InputStream, maxBytes: Long = MAX_MANIFEST_BYTES): String {
        val output = ByteArrayOutputStream()
        copyBounded(input, output, maxEntryBytes = maxBytes, remainingTotalBytes = maxBytes)
        return output.toString(Charsets.UTF_8.name())
    }

    /**
     * Streams bytes from [input] to [output], failing immediately if the entry exceeds
     * [maxEntryBytes] or causes the archive total to exceed [remainingTotalBytes].
     */
    fun copyBounded(
        input: InputStream,
        output: OutputStream,
        maxEntryBytes: Long = MAX_ENTRY_BYTES,
        remainingTotalBytes: Long = MAX_TOTAL_UNCOMPRESSED_BYTES,
    ): Long {
        val limit = minOf(maxEntryBytes, remainingTotalBytes)
        val buffer = ByteArray(64 * 1024)
        var written = 0L
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            written += read
            check(written <= limit) {
                "Backup archive exceeds uncompressed size limit ($limit bytes)"
            }
            output.write(buffer, 0, read)
        }
        return written
    }

    /**
     * Verifies every staged entry against [manifest]:
     *  1. Every staged entry MUST be declared in [manifest.entries] (rejects unmanifested extras).
     *  2. Duplicate entry names in the manifest are rejected.
     *  3. Size and SHA-256 of each staged entry must match its manifest record.
     */
    fun verifyManifestEntries(
        manifest: BackupManifest,
        stagedFiles: Collection<StagedFileReplacement>,
    ) {
        val byName = LinkedHashMap<String, BackupManifest.Entry>(manifest.entries.size)
        for (entry in manifest.entries) {
            check(byName.put(entry.name, entry) == null) {
                "Duplicate backup manifest entry: ${entry.name}"
            }
        }
        for (staged in stagedFiles) {
            val entryName = staged.entryName
                ?: error("Backup archive contains staged entry without an archive name: ${staged.destinationFile.name}")
            val expected = byName[entryName]
                ?: error("Backup archive contains unmanifested entry: $entryName")
            val actual = staged.stagedFile.computeManifestEntry(expected.name)
            check(actual.sizeBytes == expected.sizeBytes && actual.sha256.equals(expected.sha256, ignoreCase = true)) {
                "Backup integrity check failed for ${expected.name}: " +
                    "expected ${expected.sizeBytes} bytes / ${expected.sha256}, " +
                    "found ${actual.sizeBytes} bytes / ${actual.sha256}"
            }
        }
    }
}
