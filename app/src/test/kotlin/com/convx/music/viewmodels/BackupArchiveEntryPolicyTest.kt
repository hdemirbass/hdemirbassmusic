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

}
