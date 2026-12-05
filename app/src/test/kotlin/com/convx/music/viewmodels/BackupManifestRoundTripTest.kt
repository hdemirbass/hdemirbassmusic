/**
 * hdemirbassmusic Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.hdemirbassmusic.music.viewmodels

import com.hdemirbassmusic.music.extensions.zipInputStream
import com.hdemirbassmusic.music.extensions.zipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry

/**
 * End-to-end zip round trip for the backup format: write entries the way
 * [BackupRestoreViewModel.backup] streams them (digest on the fly), read them back the way
 * restore stages them, and verify the manifest integrity check catches corruption.
 */
class BackupManifestRoundTripTest {
    private val settingsBytes = "this-pretends-to-be-a-preferences-protobuf".toByteArray(Charsets.UTF_8)
    private val databaseBytes = ByteArray(64 * 1024) { (it % 251).toByte() }
    private val fontBytes = "font-bytes-\u00E4\u00F6\u00FC".toByteArray(Charsets.UTF_8)

    @Test
    fun zipRoundTripPreservesEveryByteAndTheManifestVerifies() {
        val files = linkedMapOf(
            "settings.preferences_pb" to settingsBytes,
            "song.db" to databaseBytes,
            "custom_fonts/MyFont.ttf" to fontBytes,
        )
        val manifest = BackupManifest(
            appVersionName = "9.9.9-test",
            appVersionCode = 99_000L,
            createdAtEpochMs = 1_760_000_000_000,
            entries = files.entries.map { (name, bytes) -> manifestEntry(name, ByteArrayInputStream(bytes)) },
        )

        val archive = ByteArrayOutputStream()
        archive.use { sink ->
            sink.zipOutputStream().use { output ->
                files.forEach { (name, bytes) ->
                    output.putNextEntry(ZipEntry(name))
                    output.write(bytes)
                    output.closeEntry()
                }
                output.putNextEntry(ZipEntry(BackupManifest.FILE_NAME))
                output.write(BackupManifest.encode(manifest).toByteArray(Charsets.UTF_8))
                output.closeEntry()
            }
        }

        // Read the archive back exactly the way restore stages entries.
        val readBack = linkedMapOf<String, ByteArray>()
        var manifestContent: String? = null
        ByteArrayInputStream(archive.toByteArray()).use { source ->
            source.zipInputStream().use { input ->
                var entry = input.nextEntry
                while (entry != null) {
                    if (entry.name == BackupManifest.FILE_NAME) {
                        manifestContent = input.readBytes().toString(Charsets.UTF_8)
                    } else {
                        readBack[entry.name] = input.readBytes()
                    }
                    input.closeEntry()
                    entry = input.nextEntry
                }
            }
        }

        assertEquals(files.keys, readBack.keys)
        files.forEach { (name, bytes) ->
            assertTrue("Entry $name must round-trip byte for byte", bytes.contentEquals(readBack.getValue(name)))
        }

        // The manifest must arrive intact and its integrity check must accept every entry.
        assertNotNull(manifestContent)
        val restoredManifest = BackupManifest.read(manifestContent!!)
        assertNotNull(restoredManifest)
        assertEquals(manifest, restoredManifest)
        readBack.forEach { (name, bytes) ->
            val expected = restoredManifest!!.entryFor(name)
            assertNotNull(expected)
            val actual = bytes.inputStream().use { manifestEntry(name, it) }
            assertEquals(expected, actual)
        }
    }

    @Test
    fun manifestIntegrityDetectsACorruptedEntry() {
        val original = "database-payload".toByteArray(Charsets.UTF_8)
        val manifest = BackupManifest(
            appVersionName = "9.9.9-test",
            appVersionCode = 1L,
            createdAtEpochMs = 1L,
            entries = listOf(manifestEntry("song.db", ByteArrayInputStream(original))),
        )

        val corrupted = "database-payl0ad".toByteArray(Charsets.UTF_8)
        val recorded = manifest.entryFor("song.db")!!
        val actual = corrupted.inputStream().use { manifestEntry("song.db", it) }
        assertTrue(recorded.sizeBytes != actual.sizeBytes || recorded.sha256 != actual.sha256)
    }

    @Test
    fun manifestReadRejectsGarbageAndToleratesUnknownFields() {
        assertNull(BackupManifest.read("not json at all"))
        assertNull(BackupManifest.read("{}"))

        val withUnknown = """
            {"formatVersion":1,"appVersionName":"x","appVersionCode":2,"createdAtEpochMs":3,
             "entries":[{"name":"song.db","sizeBytes":4,"sha256":"abc","futureField":true}],
             "futureTopLevel":false}
        """.trimIndent()
        val manifest = BackupManifest.read(withUnknown)
        assertNotNull(manifest)
        assertEquals("song.db", manifest!!.entries.single().name)
    }

    @Test
    fun digesterEntriesMatchForIdenticalContent() {
        val first = "same-bytes".toByteArray().inputStream().use { manifestEntry("a", it) }
        val second = "same-bytes".toByteArray().inputStream().use { manifestEntry("a", it) }
        assertEquals(first, second)
        assertTrue(first.sha256.length == 64)
    }

    private fun manifestEntry(name: String, source: java.io.InputStream): BackupManifest.Entry {
        val digester = EntryDigester()
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val read = source.read(buffer)
            if (read < 0) break
            digester.update(buffer, 0, read)
        }
        return digester.entryFor(name)
    }

    @Test
    fun stagingRecordsEntryNamesForIntegrityMatching() {
        val staged = StagedFileReplacement(
            stagedFile = File.createTempFile("staged-", ".staged"),
            destinationFile = File("/unused/song.db"),
            entryName = "song.db",
        )
        assertEquals("song.db", staged.entryName)
        staged.stagedFile.delete()
    }
}
