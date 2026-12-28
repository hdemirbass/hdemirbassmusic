/**
 * hdemirbassmusic Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.hdemirbassmusic.music.ui.component

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.lerp

internal fun romanizationInk(color: Color, brightness: Float): Color =
    lerp(Color.Black, color.copy(alpha = 1f), brightness)

internal val RomanizationShadow = Shadow(color = Color.Black.copy(alpha = 0.8f), blurRadius = 5f)
