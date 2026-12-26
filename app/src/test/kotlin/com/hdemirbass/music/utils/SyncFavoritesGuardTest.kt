package com.hdemirbassmusic.music.utils

import com.hdemirbassmusic.music.db.entities.SongEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

/**
 * Favorites used to vanish between syncs: a failed/partial/empty remote list was
 * treated as authoritative and every local favorite absent from it was pruned.
 * These tests pin the guard that only a complete, non-empty remote list prunes.
 */
class SyncFavoritesGuardTest {

    @Test
    fun `complete non-empty remote list may prune stale favorites`() {
        assertTrue(
            shouldPruneStaleFavorites(
                remoteIds = setOf("a", "b"),
                localCount = 3,
                syncCompleted = true,
            )
        )
    }

    @Test
    fun `failed or partial sync never prunes favorites`() {
        assertFalse(
            shouldPruneStaleFavorites(
                remoteIds = setOf("a"),
                localCount = 3,
                syncCompleted = false,
            )
        )
    }

    @Test
    fun `unexpectedly empty remote list never prunes local favorites`() {
        // E.g. expired auth / API glitch returning a successful empty page while
        // the user locally likes songs: keeping them is the safe failure mode.
        assertFalse(
            shouldPruneStaleFavorites(
                remoteIds = emptySet(),
                localCount = 3,
                syncCompleted = true,
            )
        )
    }

    @Test
    fun `nothing to prune when nothing is liked locally`() {
        assertFalse(
            shouldPruneStaleFavorites(
                remoteIds = setOf("a"),
                localCount = 0,
                syncCompleted = true,
            )
        )
    }

    private fun likedSong() = SongEntity(
        id = "song1",
        title = "Song One",
        liked = true,
        likedDate = LocalDateTime.of(2026, 1, 2, 3, 4, 5),
        inLibrary = LocalDateTime.of(2026, 1, 1, 0, 0),
        totalPlayTime = 42_000L,
        isDownloaded = true,
    )

    @Test
    fun `library sync removal preserves the favorite`() {
        // The old library sweep called toggleLibrary(), which clears liked/likedDate
        // when removing library membership — a liked song absent from one remote
        // library page lost its favorite even though only its membership was stale.
        val cleared = likedSong().clearLibraryMembership()

        assertNull(cleared.inLibrary)
        assertTrue(cleared.liked)
        assertEquals(LocalDateTime.of(2026, 1, 2, 3, 4, 5), cleared.likedDate)
        assertEquals(42_000L, cleared.totalPlayTime)
        assertTrue(cleared.isDownloaded)
    }

    @Test
    fun `metadata update on a liked song keeps liked state`() {
        // DatabaseDao.update(song, metadata) copies the stored entity and only
        // overwrites metadata fields; pin that contract at the entity level.
        val song = likedSong()
        val updated = song.copy(
            title = "Song One (Remaster)",
            thumbnailUrl = "https://example.com/new.jpg",
        )

        assertTrue(updated.liked)
        assertEquals(song.likedDate, updated.likedDate)
        assertEquals(song.inLibrary, updated.inLibrary)
        assertEquals(42_000L, updated.totalPlayTime)
    }
}
