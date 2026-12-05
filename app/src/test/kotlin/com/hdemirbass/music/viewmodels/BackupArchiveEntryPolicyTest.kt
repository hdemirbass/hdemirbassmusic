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

}
