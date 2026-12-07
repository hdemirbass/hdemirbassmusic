package com.hdemirbassmusic.music.db.entities

import kotlin.random.Random

private const val ASCII_LETTERS = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz"

/** Generates a local entity suffix of [length] ASCII letters without pulling in commons-lang3. */
internal fun randomAsciiLetters(length: Int, random: Random = Random.Default): String {
    require(length >= 0) { "length must be non-negative" }
    return buildString(length) {
        repeat(length) {
            append(ASCII_LETTERS[random.nextInt(ASCII_LETTERS.length)])
        }
    }
}
