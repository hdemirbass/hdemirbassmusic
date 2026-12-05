package com.hdemirbassmusic.music.lyrics

import com.hdemirbassmusic.music.db.entities.LyricsEntity

/** User, imported and legacy unknown lyrics must not be replaced by automatic provider upgrades. */
internal object SavedLyricsPolicy {
    fun keep(existing: LyricsEntity, knownProvider: Boolean): Boolean =
        !knownProvider && existing.lyrics.isNotBlank() && existing.lyrics != LyricsEntity.LYRICS_NOT_FOUND
}
