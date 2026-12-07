package com.hdemirbassmusic.music.db.entities

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EntityIdGeneratorTest {
    @Test
    fun generatesExpectedPrefixAndAsciiLetterSuffix() {
        val artistId = ArtistEntity.generateArtistId()
        assertTrue(artistId.startsWith("LA"))
        assertEquals(10, artistId.length)
        assertTrue(artistId.drop(2).all { it in 'A'..'Z' || it in 'a'..'z' })

        val playlistId = PlaylistEntity.generatePlaylistId()
        assertTrue(playlistId.startsWith("LP"))
        assertEquals(10, playlistId.length)
        assertTrue(playlistId.drop(2).all { it in 'A'..'Z' || it in 'a'..'z' })
    }

    @Test
    fun generatesDistinctIdsAcrossCalls() {
        val generated = (1..200).map { randomAsciiLetters(8) }.toSet()
        assertEquals(200, generated.size)
    }
}
