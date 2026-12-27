package com.hdemirbassmusic.music.ui.component

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Playlist cover persistence helpers: the stored thumbnailUrl must change on every
 * pick (new timestamped filename) or Coil serves the old cover from its uri-keyed
 * cache, and the playlist id must never escape the covers directory.
 */
class PlaylistCoverPickerTest {

    @Test
    fun `cover filename carries a fresh timestamp so the cache key changes`() {
        val first = playlistCoverFileName("LPabc", timestampMillis = 1_000L)
        val second = playlistCoverFileName("LPabc", timestampMillis = 2_000L)

        assertEquals("LPabc_1000.jpg", first)
        assertEquals("LPabc_2000.jpg", second)
        assertFalse(first == second)
    }

    @Test
    fun `playlist id is sanitized against path traversal`() {
        assertEquals("___LP_1", safePlaylistCoverId("../LP/1"))
        assertEquals("playlist", safePlaylistCoverId(""))
        assertEquals("LPabc-1_2", safePlaylistCoverId("LPabc-1_2"))
    }

    @Test
    fun `only files of the same playlist match the cleanup prefix`() {
        val safeId = safePlaylistCoverId("LP1")

        assertTrue(isPlaylistCoverFileFor("LP1_1000.jpg", safeId))
        assertFalse(isPlaylistCoverFileFor("LP12_1000.jpg", safeId))
        assertFalse(isPlaylistCoverFileFor("LP2_1000.jpg", safeId))
        assertFalse(isPlaylistCoverFileFor(".LP1_1000.jpg.tmp", safeId))
    }

    @Test
    fun `crop filename is attributed to its playlist so a leftover can be recovered`() {
        val safeId = safePlaylistCoverId("LPcNIuzJLM")

        assertEquals("playlist_cover_crop_LPcNIuzJLM_1798301609564.jpg", coverCropFileName("LPcNIuzJLM", 1_798_301_609_564L))
        assertTrue(isCoverCropFileFor("playlist_cover_crop_LPcNIuzJLM_1798301609564.jpg", safeId))
        // A different playlist's crop must never be picked up, and a persisted cover in
        // filesDir must never be swept by the cache cleanup.
        assertFalse(isCoverCropFileFor("playlist_cover_crop_LPcNIuzJLMx_1.jpg", safeId))
        assertFalse(isCoverCropFileFor("playlist_cover_crop_LPcNI_1.jpg", safeId))
        assertFalse(isCoverCropFileFor("LPcNIuzJLM_1798301609564.jpg", safeId))
        assertFalse(isCoverCropFileFor(".playlist_cover_crop_LPcNIuzJLM_1.jpg.tmp", safeId))
    }

    @Test
    fun `only a non-empty crop file counts as a finished crop`() {
        val file = File.createTempFile("cover_crop", ".jpg")
        try {
            // The destination file name is reserved before the cropper opens, so it does not
            // exist (or is empty) until UCrop actually writes the crop.
            assertFalse(isWrittenCoverCrop(file))

            file.writeBytes(byteArrayOf(1, 2, 3))
            assertTrue(isWrittenCoverCrop(file))

            file.delete()
            assertFalse(isWrittenCoverCrop(file))
        } finally {
            file.delete()
        }
    }
}
