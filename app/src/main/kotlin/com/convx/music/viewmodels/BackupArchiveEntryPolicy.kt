package com.hdemirbassmusic.music.viewmodels

import java.io.File

/**
 * Resolves only generated background filenames from the Android backup format.
 */
internal object BackupArchiveEntryPolicy {
    private const val BACKGROUND_DIRECTORY = "home_background_files/"
    private const val BACKGROUND_FILE_PREFIX = "home_background_"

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
}
