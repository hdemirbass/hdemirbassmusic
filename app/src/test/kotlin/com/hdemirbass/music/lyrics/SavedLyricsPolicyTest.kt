package com.hdemirbassmusic.music.lyrics

import com.hdemirbassmusic.music.db.entities.LyricsEntity
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SavedLyricsPolicyTest {
    @Test
    fun preservesManualImportedAndLegacyUnknownLyrics() {
        for (provider in listOf("Manual", "Local LRC", "Embedded", "Unknown")) {
            assertTrue(SavedLyricsPolicy.keep(LyricsEntity("song", "my lyrics", provider), knownProvider = false))
        }
    }

    @Test
    fun allowsRetryingNotFoundAndUpgradingKnownProviders() {
        assertFalse(SavedLyricsPolicy.keep(LyricsEntity("song", LyricsEntity.LYRICS_NOT_FOUND), knownProvider = false))
        assertFalse(SavedLyricsPolicy.keep(LyricsEntity("song", "provider lyrics", "LrcLib"), knownProvider = true))
    }
}
