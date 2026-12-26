package com.hdemirbassmusic.music.ui.component

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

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
        assertEquals(".._LP_1", safePlaylistCoverId("../LP/1"))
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
}
