/**
 * hdemirbassmusic Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.hdemirbassmusic.music.lyrics

internal const val DEFAULT_ROMANIZATION_OPACITY = 90f
internal const val DEFAULT_ROMANIZATION_BRIGHTNESS = 100f

internal fun romanizationPercent(value: Float, default: Float): Float =
    if (value.isFinite()) value.coerceIn(0f, 100f) else default
