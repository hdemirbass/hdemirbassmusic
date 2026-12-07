package com.hdemirbassmusic.music.viewmodels

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.nio.file.Files

class BackupArchiveEntryPolicyTest {
    @Test
    fun acceptsOnlyFlatGeneratedBackgroundNames() {
        assertEquals(
            "home_background_123.jpg",
            BackupArchiveEntryPolicy.backgroundFileName("home_background_files/home_background_123.jpg"),
        )

        listOf(
            "home_background_files/../datastore/settings.preferences_pb",
            "home_background_files/nested/home_background_123.jpg",
            "home_background_files\\..\\datastore\\settings.preferences_pb",
            "home_background_files/other_file.txt",
            "home_background_123.jpg",
        ).forEach { entryName ->
            assertNull("Unexpectedly accepted $entryName", BackupArchiveEntryPolicy.backgroundFileName(entryName))
        }
    }
    @Test
    fun rejectsExistingBackgroundSymlinkOutsideFilesDir() {
        val root = Files.createTempDirectory("backup-path-test").toFile()
        try {
            val files = File(root, "files").apply { mkdir() }
            val outside = File(root, "outside").apply { writeText("keep") }
            Files.createSymbolicLink(File(files, "home_background_escape").toPath(), outside.toPath())
            try {
                BackupArchiveEntryPolicy.backgroundDestination(files, "home_background_files/home_background_escape")
                fail("A symlink must not escape the files directory")
            } catch (expected: IllegalArgumentException) {
                assertEquals("keep", outside.readText())
            }
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun rejectsBackgroundSymlinkToAnotherFileInsideFilesDir() {
        val files = Files.createTempDirectory("backup-path-test").toFile()
        try {
            val target = File(files, "persistent_queue.data").apply { writeText("keep") }
            Files.createSymbolicLink(File(files, "home_background_alias").toPath(), target.toPath())
            try {
                BackupArchiveEntryPolicy.backgroundDestination(files, "home_background_files/home_background_alias")
                fail("A background alias must not overwrite another app file")
            } catch (expected: IllegalArgumentException) {
                assertEquals("keep", target.readText())
            }
        } finally {
            files.deleteRecursively()
        }
    }

    @Test
    fun safeFileUnderAcceptsOnlyFlatNamesInsideTheDirectory() {
        val prefsDir = Files.createTempDirectory("backup-prefs-test").toFile()
        try {
            assertEquals(
                File(prefsDir, "jam.xml"),
                BackupArchiveEntryPolicy.safeFileUnder(prefsDir, "shared_prefs/jam.xml", "shared_prefs/"),
            )
            assertEquals(
                File(prefsDir, "eq_profiles.crc"),
                BackupArchiveEntryPolicy.safeFileUnder(prefsDir, "mmkv/eq_profiles.crc", "mmkv/"),
            )

            listOf(
                "shared_prefs/../../files/datastore/settings.preferences_pb",
                "shared_prefs/nested/jam.xml",
                "shared_prefs/jam.xml/extra.xml",
                "shared_prefs\\jam.xml",
                "shared_prefs/..",
                "shared_prefs/.",
                "shared_prefs/",
                "jam.xml",
                "other_dir/jam.xml",
            ).forEach { entryName ->
                assertNull(
                    "Unexpectedly accepted $entryName",
                    BackupArchiveEntryPolicy.safeFileUnder(prefsDir, entryName, "shared_prefs/"),
                )
            }
        } finally {
            prefsDir.deleteRecursively()
        }
    }

    @Test
    fun safeFileUnderRejectsSymlinksEscapingTheDirectory() {
        val root = Files.createTempDirectory("backup-prefs-link-test").toFile()
        try {
            val prefsDir = File(root, "shared_prefs").apply { mkdir() }
            val outside = File(root, "outside.xml").apply { writeText("keep") }
            Files.createSymbolicLink(File(prefsDir, "evil.xml").toPath(), outside.toPath())
            try {
                BackupArchiveEntryPolicy.safeFileUnder(prefsDir, "shared_prefs/evil.xml", "shared_prefs/")
                fail("A symlink must not escape the shared_prefs directory")
            } catch (expected: IllegalArgumentException) {
                assertEquals("keep", outside.readText())
            }
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun excludesDeviceBoundAndDefaultCredentialFiles() {
        // Keystore-encrypted SharedPreferences are always excluded from backup and restore.
        listOf("spotify_provider_credentials.xml", "network_music_sources.xml").forEach { name ->
            org.junit.Assert.assertFalse(BackupArchiveEntryPolicy.shouldBackupSharedPrefs(name, includeCredentials = false))
            org.junit.Assert.assertFalse(BackupArchiveEntryPolicy.shouldBackupSharedPrefs(name, includeCredentials = true))
            org.junit.Assert.assertFalse(BackupArchiveEntryPolicy.shouldRestoreSharedPrefs(name))
        }
        // Plaintext credentials are excluded unless explicitly opted in.
        org.junit.Assert.assertFalse(BackupArchiveEntryPolicy.shouldBackupSharedPrefs("lyrics_credentials.xml", includeCredentials = false))
        org.junit.Assert.assertTrue(BackupArchiveEntryPolicy.shouldBackupSharedPrefs("lyrics_credentials.xml", includeCredentials = true))
        org.junit.Assert.assertTrue(BackupArchiveEntryPolicy.shouldBackupSharedPrefs("jam.xml", includeCredentials = false))

        // MMKV auth_seed mirror is excluded on both backup and restore.
        org.junit.Assert.assertFalse(BackupArchiveEntryPolicy.shouldIncludeMmkvFile("auth_seed"))
        org.junit.Assert.assertFalse(BackupArchiveEntryPolicy.shouldIncludeMmkvFile("auth_seed.crc"))
        org.junit.Assert.assertTrue(BackupArchiveEntryPolicy.shouldIncludeMmkvFile("eq_profiles"))
    }

    @Test
    fun copyBoundedAndReadBoundedRejectOversizedPayloads() {
        val data = ByteArray(1024) { 'a'.code.toByte() }
        assertEquals(
            "aaaa",
            BackupArchiveEntryPolicy.readBoundedUtf8("aaaa".byteInputStream(), maxBytes = 4),
        )
        org.junit.Assert.assertThrows(IllegalStateException::class.java) {
            BackupArchiveEntryPolicy.readBoundedUtf8(data.inputStream(), maxBytes = 128)
        }
        org.junit.Assert.assertThrows(IllegalStateException::class.java) {
            BackupArchiveEntryPolicy.copyBounded(
                input = data.inputStream(),
                output = java.io.ByteArrayOutputStream(),
                maxEntryBytes = 2048,
                remainingTotalBytes = 512,
            )
        }
    }

    @Test
    fun verifyManifestEntriesRejectsUnmanifestedAndCorruptStagedFiles() {
        val dir = Files.createTempDirectory("backup-manifest-verify-test").toFile()
        try {
            val good = File(dir, "jam.staged").apply { writeText("ok") }
            val extra = File(dir, "sneaky.staged").apply { writeText("injected") }
            val goodEntry = good.computeManifestEntry("shared_prefs/jam.xml")
            val manifest = BackupManifest(
                formatVersion = BackupManifest.CURRENT_FORMAT_VERSION,
                appVersionName = "2.2.0",
                appVersionCode = 202_009_999L,
                createdAtEpochMs = 1L,
                entries = listOf(goodEntry),
            )

            // Valid staged entry passes (and extra manifest entry for un-restored file is allowed).
            BackupArchiveEntryPolicy.verifyManifestEntries(
                manifest = manifest.copy(
                    entries = listOf(goodEntry, BackupManifest.Entry("future/thing", 3L, "0".repeat(64))),
                ),
                stagedFiles = listOf(StagedFileReplacement(good, File(dir, "jam.xml"), "shared_prefs/jam.xml")),
            )

            // Unmanifested staged file MUST be rejected.
            org.junit.Assert.assertThrows(IllegalStateException::class.java) {
                BackupArchiveEntryPolicy.verifyManifestEntries(
                    manifest = manifest,
                    stagedFiles = listOf(
                        StagedFileReplacement(good, File(dir, "jam.xml"), "shared_prefs/jam.xml"),
                        StagedFileReplacement(extra, File(dir, "sneaky.xml"), "shared_prefs/sneaky.xml"),
                    ),
                )
            }

            // Duplicate manifest entry MUST be rejected.
            org.junit.Assert.assertThrows(IllegalStateException::class.java) {
                BackupArchiveEntryPolicy.verifyManifestEntries(
                    manifest = manifest.copy(entries = listOf(goodEntry, goodEntry)),
                    stagedFiles = listOf(StagedFileReplacement(good, File(dir, "jam.xml"), "shared_prefs/jam.xml")),
                )
            }

            // Tampered staged bytes MUST be rejected.
            good.writeText("no")
            org.junit.Assert.assertThrows(IllegalStateException::class.java) {
                BackupArchiveEntryPolicy.verifyManifestEntries(
                    manifest = manifest,
                    stagedFiles = listOf(StagedFileReplacement(good, File(dir, "jam.xml"), "shared_prefs/jam.xml")),
                )
            }
        } finally {
            dir.deleteRecursively()
        }
    }

}
