package com.hdemirbassmusic.music.library

import com.hdemirbassmusic.music.db.entities.Playlist
import com.hdemirbassmusic.music.db.entities.PlaylistEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The playlist screen renders `PlaylistDetail.artworkUrls`, so a picked cover only shows up if
 * the playlist row's `thumbnailUrl` reaches it. These cases pin that mapping down.
 */
class PlaylistDetailArtworkTest {

    @Test
    fun `a picked cover replaces the song thumbnails on the playlist screen`() {
        val cover = "file:///data/user/0/com.hdemirbass.musicc.debug/files/playlist_covers/LPcNIuzJLM_1798301609564.jpg"
        val detail = playlist(thumbnailUrl = cover, songThumbnails = listOf("https://lh3.googleusercontent.com/song.jpg"))
            .toPlaylistDetail()

        assertEquals(listOf(cover), detail.artworkUrls)
        assertEquals(cover, detail.sourceThumbnailUrl)
    }

    @Test
    fun `without a picked cover the playlist falls back to its song thumbnails`() {
        val detail = playlist(
            thumbnailUrl = null,
            songThumbnails = listOf("https://lh3.googleusercontent.com/first.jpg", "https://lh3.googleusercontent.com/second.jpg"),
        ).toPlaylistDetail()

        assertEquals(
            listOf("https://lh3.googleusercontent.com/first.jpg", "https://lh3.googleusercontent.com/second.jpg"),
            detail.artworkUrls,
        )
        assertNull(detail.sourceThumbnailUrl)
    }

    private fun playlist(thumbnailUrl: String?, songThumbnails: List<String?>) = Playlist(
        playlist = PlaylistEntity(
            id = "LPcNIuzJLM",
            name = "Late night",
            thumbnailUrl = thumbnailUrl,
            isLocal = true,
        ),
        songCount = 0,
        songThumbnails = songThumbnails,
    )
}
