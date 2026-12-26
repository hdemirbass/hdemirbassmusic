package com.music.innertube.utils

import com.music.innertube.pages.LibraryPage
import com.music.innertube.pages.PlaylistPage

/** Preserves the original Android source API while common callers use distinct names. */
@JvmName("completedPlaylist")
suspend fun Result<PlaylistPage>.completed(requireComplete: Boolean = false): Result<PlaylistPage> =
    completedPlaylist(requireComplete = requireComplete)

@JvmName("completedLibrary")
suspend fun Result<LibraryPage>.completed(requireComplete: Boolean = false): Result<LibraryPage> =
    completedLibrary(requireComplete = requireComplete)
