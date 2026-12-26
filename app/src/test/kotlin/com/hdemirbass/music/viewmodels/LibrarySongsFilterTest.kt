/**
 * hdemirbassmusic Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.hdemirbassmusic.music.viewmodels

import com.hdemirbassmusic.music.constants.ShowYouTubeMusicInLibrarySongsKey
import com.hdemirbassmusic.music.constants.SongFilter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Tests the production helpers in [LibrarySongsQueryLogic] that drive the
 * Library → Songs query selection and Local-only / toggle precedence.
 */
class LibrarySongsFilterTest {

    // ---- effectiveShowYouTubeMusic ----

    @Test
    fun `default preference value is true`() {
        // Production code: storedPreference ?: true
        assertTrue(LibrarySongsQueryLogic.effectiveShowYouTubeMusic(localOnly = false, storedPreference = null))
    }

    @Test
    fun `preference key name is stable for DataStore compatibility`() {
        assertEquals("showYouTubeMusicInLibrarySongs", ShowYouTubeMusicInLibrarySongsKey.name)
    }

    @Test
    fun `local-only mode overrides toggle ON`() {
        assertFalse(LibrarySongsQueryLogic.effectiveShowYouTubeMusic(localOnly = true, storedPreference = true))
    }

    @Test
    fun `local-only mode overrides toggle OFF`() {
        assertFalse(LibrarySongsQueryLogic.effectiveShowYouTubeMusic(localOnly = true, storedPreference = false))
    }

    @Test
    fun `toggle ON without local-only shows YouTube Music`() {
        assertTrue(LibrarySongsQueryLogic.effectiveShowYouTubeMusic(localOnly = false, storedPreference = true))
    }

    @Test
    fun `toggle OFF without local-only hides YouTube Music`() {
        assertFalse(LibrarySongsQueryLogic.effectiveShowYouTubeMusic(localOnly = false, storedPreference = false))
    }

    // ---- usesLikedOrLibraryQuery ----

    @Test
    fun `LIKED filter uses likedOrLibrarySongs when showYouTubeMusic is true`() {
        assertTrue(LibrarySongsQueryLogic.usesLikedOrLibraryQuery(SongFilter.LIKED, showYouTubeMusic = true))
    }

    @Test
    fun `LIKED filter uses plain likedSongs when showYouTubeMusic is false`() {
        assertFalse(LibrarySongsQueryLogic.usesLikedOrLibraryQuery(SongFilter.LIKED, showYouTubeMusic = false))
    }

    @Test
    fun `non-LIKED filters never use likedOrLibrarySongs`() {
        for (filter in listOf(SongFilter.LIBRARY, SongFilter.LOCAL, SongFilter.DOWNLOADED, SongFilter.UPLOADED)) {
            assertFalse(LibrarySongsQueryLogic.usesLikedOrLibraryQuery(filter, showYouTubeMusic = true))
            assertFalse(LibrarySongsQueryLogic.usesLikedOrLibraryQuery(filter, showYouTubeMusic = false))
        }
    }

    // ---- shouldFilterLibraryToLocalOnly ----

    @Test
    fun `LIBRARY filter with toggle OFF requires post-filter to local-only`() {
        assertTrue(LibrarySongsQueryLogic.shouldFilterLibraryToLocalOnly(SongFilter.LIBRARY, showYouTubeMusic = false))
    }

    @Test
    fun `LIBRARY filter with toggle ON does not post-filter`() {
        assertFalse(LibrarySongsQueryLogic.shouldFilterLibraryToLocalOnly(SongFilter.LIBRARY, showYouTubeMusic = true))
    }

    @Test
    fun `non-LIBRARY filters never trigger local-only post-filter`() {
        for (filter in listOf(SongFilter.LIKED, SongFilter.LOCAL, SongFilter.DOWNLOADED, SongFilter.UPLOADED)) {
            assertFalse(LibrarySongsQueryLogic.shouldFilterLibraryToLocalOnly(filter, showYouTubeMusic = false))
            assertFalse(LibrarySongsQueryLogic.shouldFilterLibraryToLocalOnly(filter, showYouTubeMusic = true))
        }
    }
}
