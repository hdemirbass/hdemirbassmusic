/**
 * hdemirbassmusic Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.hdemirbassmusic.music.viewmodels

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.security.MessageDigest

/**
 * Self-describing metadata written as the `backup_manifest.json` zip entry.
 *
 * The manifest lets restore detect backups from a newer app, and verifies every entry
 * byte-for-byte (size + SHA-256) so a truncated or corrupted archive is rejected before
 * anything on the device is touched. Backups written before the manifest existed restore
 * through the same staging path with the manifest treated as absent — [read] returns null
 * and restore skips integrity checks for them.
 */
@Serializable
data class BackupManifest(
    val formatVersion: Int = CURRENT_FORMAT_VERSION,
    val appVersionName: String,
    val appVersionCode: Long,
    val createdAtEpochMs: Long,
    val entries: List<Entry>,
) {
    @Serializable
    data class Entry(
        val name: String,
        val sizeBytes: Long,
        val sha256: String,
    )

    fun entryFor(name: String): Entry? = entries.firstOrNull { it.name == name }

    companion object {
        const val CURRENT_FORMAT_VERSION = 1
        const val FILE_NAME = "backup_manifest.json"

        private val json = Json { ignoreUnknownKeys = true }

        fun encode(manifest: BackupManifest): String = json.encodeToString(manifest)

        /** Null for legacy backups without a manifest, or for a manifest that fails to parse. */
        fun read(content: String): BackupManifest? =
            runCatching { json.decodeFromString<BackupManifest>(content) }.getOrNull()
    }
}

/** Streaming SHA-256 so large entries (the database) never sit in memory as a whole. */
internal class EntryDigester {
    private val digest = MessageDigest.getInstance("SHA-256")
    var byteCount: Long = 0
        private set

    fun update(buffer: ByteArray, offset: Int, length: Int) {
        digest.update(buffer, offset, length)
        byteCount += length
    }

    fun entryFor(name: String): BackupManifest.Entry =
        BackupManifest.Entry(
            name = name,
            sizeBytes = byteCount,
            sha256 = digest.digest().joinToString("") { "%02x".format(it) },
        )
}

/** Recomputes size + SHA-256 of a staged file so restore can verify it against the manifest. */
internal fun File.computeManifestEntry(name: String): BackupManifest.Entry {
    val digester = EntryDigester()
    inputStream().buffered().use { input ->
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            digester.update(buffer, 0, read)
        }
    }
    return digester.entryFor(name)
}
