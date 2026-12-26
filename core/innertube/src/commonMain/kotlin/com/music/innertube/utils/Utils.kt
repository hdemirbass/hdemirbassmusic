package com.music.innertube.utils

import com.music.innertube.YouTube
import com.music.innertube.pages.LibraryPage
import com.music.innertube.pages.PlaylistPage
import kotlinx.coroutines.CancellationException

/** Thrown when a paginated fetch stopped before the remote list was exhausted. */
class IncompletePaginationException(message: String) : IllegalStateException(message)

/**
 * Walks every continuation page. With [requireComplete] (sync callers that treat the
 * result as authoritative and prune local state absent from it) a failed continuation,
 * a repeated continuation, or hitting the page cap becomes a failure instead of a
 * silently truncated page masquerading as the full list. Browsing callers keep the
 * best-effort partial result.
 */
suspend fun Result<PlaylistPage>.completedPlaylist(
    requireComplete: Boolean = false,
): Result<PlaylistPage> {
    try {
        val page = getOrThrow()
        val songs = page.songs.toMutableList()
        var continuation = page.songsContinuation
        val seenContinuations = mutableSetOf<String>()
        var requestCount = 0
        val maxRequests = 50
        var consecutiveEmptyResponses = 0

        while (continuation != null && requestCount < maxRequests) {
            if (continuation in seenContinuations) {
                if (requireComplete) {
                    throw IncompletePaginationException("Playlist continuation looped at request $requestCount")
                }
                break
            }
            seenContinuations.add(continuation)
            requestCount++

            val continuationResult = YouTube.playlistContinuation(continuation)
            val continuationPage = continuationResult.getOrNull()
            if (continuationPage == null) {
                if (requireComplete) {
                    throw IncompletePaginationException(
                        "Playlist continuation failed at request $requestCount: ${continuationResult.exceptionOrNull()?.message}"
                    )
                }
                break
            }

            if (continuationPage.songs.isEmpty()) {
                consecutiveEmptyResponses++
                if (consecutiveEmptyResponses >= 2) break
            } else {
                consecutiveEmptyResponses = 0
                songs += continuationPage.songs
            }

            continuation = continuationPage.continuation
        }
        if (requireComplete && continuation != null && requestCount >= maxRequests) {
            throw IncompletePaginationException("Playlist pagination exceeded $maxRequests pages")
        }
        return Result.success(
            PlaylistPage(
                playlist = page.playlist,
                songs = songs,
                songsContinuation = null,
                continuation = page.continuation
            )
        )
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        return Result.failure(e)
    }
}

/** See [completedPlaylist] for the [requireComplete] contract. */
suspend fun Result<LibraryPage>.completedLibrary(
    requireComplete: Boolean = false,
): Result<LibraryPage> {
    try {
        val page = getOrThrow()
        val items = page.items.toMutableList()
        var continuation = page.continuation
        val seenContinuations = mutableSetOf<String>()
        var requestCount = 0
        val maxRequests = 50
        var consecutiveEmptyResponses = 0

        while (continuation != null && requestCount < maxRequests) {
            if (continuation in seenContinuations) {
                if (requireComplete) {
                    throw IncompletePaginationException("Library continuation looped at request $requestCount")
                }
                break
            }
            seenContinuations.add(continuation)
            requestCount++

            val continuationResult = YouTube.libraryContinuation(continuation)
            val continuationPage = continuationResult.getOrNull()
            if (continuationPage == null) {
                if (requireComplete) {
                    throw IncompletePaginationException(
                        "Library continuation failed at request $requestCount: ${continuationResult.exceptionOrNull()?.message}"
                    )
                }
                break
            }

            if (continuationPage.items.isEmpty()) {
                consecutiveEmptyResponses++
                if (consecutiveEmptyResponses >= 2) break
            } else {
                consecutiveEmptyResponses = 0
                items += continuationPage.items
            }

            continuation = continuationPage.continuation
        }
        if (requireComplete && continuation != null && requestCount >= maxRequests) {
            throw IncompletePaginationException("Library pagination exceeded $maxRequests pages")
        }
        return Result.success(
            LibraryPage(
                items = items,
                continuation = null
            )
        )
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        return Result.failure(e)
    }
}

fun ByteArray.toHex(): String = joinToString(separator = "") { byte ->
    (byte.toInt() and 0xff).toString(16).padStart(2, '0')
}

fun sha1(str: String): String {
    val input = str.encodeToByteArray()
    val paddedSize = ((input.size + 9 + 63) / 64) * 64
    val message = ByteArray(paddedSize)
    input.copyInto(message)
    message[input.size] = 0x80.toByte()
    val bitLength = input.size.toLong() * 8L
    for (index in 0 until 8) {
        message[paddedSize - 1 - index] = (bitLength ushr (index * 8)).toByte()
    }

    var h0 = 0x67452301
    var h1 = 0xEFCDAB89.toInt()
    var h2 = 0x98BADCFE.toInt()
    var h3 = 0x10325476
    var h4 = 0xC3D2E1F0.toInt()
    val words = IntArray(80)

    for (chunkStart in message.indices step 64) {
        for (index in 0 until 16) {
            val offset = chunkStart + index * 4
            words[index] =
                ((message[offset].toInt() and 0xff) shl 24) or
                    ((message[offset + 1].toInt() and 0xff) shl 16) or
                    ((message[offset + 2].toInt() and 0xff) shl 8) or
                    (message[offset + 3].toInt() and 0xff)
        }
        for (index in 16 until 80) {
            words[index] = (words[index - 3] xor words[index - 8] xor words[index - 14] xor words[index - 16]).rotateLeft(1)
        }

        var a = h0
        var b = h1
        var c = h2
        var d = h3
        var e = h4
        for (index in 0 until 80) {
            val (function, constant) = when (index) {
                in 0..19 -> ((b and c) or (b.inv() and d)) to 0x5A827999
                in 20..39 -> (b xor c xor d) to 0x6ED9EBA1
                in 40..59 -> ((b and c) or (b and d) or (c and d)) to 0x8F1BBCDC.toInt()
                else -> (b xor c xor d) to 0xCA62C1D6.toInt()
            }
            val temp = a.rotateLeft(5) + function + e + constant + words[index]
            e = d
            d = c
            c = b.rotateLeft(30)
            b = a
            a = temp
        }
        h0 += a
        h1 += b
        h2 += c
        h3 += d
        h4 += e
    }

    return listOf(h0, h1, h2, h3, h4).joinToString("") { it.toUInt().toString(16).padStart(8, '0') }
}

private fun Int.rotateLeft(distance: Int): Int = (this shl distance) or (this ushr (32 - distance))

fun parseCookieString(cookie: String): Map<String, String> =
    cookie.split(';')
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .mapNotNull { part ->
            val splitIndex = part.indexOf('=')
            if (splitIndex == -1) null
            else part.substring(0, splitIndex).trim().takeIf { it.isNotEmpty() }
                ?.let { it to part.substring(splitIndex + 1).trim() }
        }
        .toMap()

fun String.parseTime(): Int? {
    try {
        val parts = split(":").map { it.toInt() }
        if (parts.size == 2) {
            return parts[0] * 60 + parts[1]
        }
        if (parts.size == 3) {
            return parts[0] * 3600 + parts[1] * 60 + parts[2]
        }
    } catch (e: Exception) {
        return null
    }
    return null
}

fun isPrivateId(browseId: String): Boolean {
    return browseId.contains("privately")
}
