/**
 * hdemirbassmusic Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.hdemirbassmusic.music.ui.component

import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import com.hdemirbassmusic.music.ui.ios.compat.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.hdemirbassmusic.music.LocalPlayerAwareWindowInsets
import com.hdemirbassmusic.music.R
import com.hdemirbassmusic.music.ui.utils.isScrollingUp
import dev.chrisbanes.haze.HazeState

private val FabEaseOut = CubicBezierEasing(0f, 0f, 0.2f, 1f)
private const val FabEnterMillis = 250
private const val FabExitMillis = 200

/** Pass the screen's scrolling [HazeState] for a frosted blur; null uses a flat fallback to avoid backdrop self-capture. */
@Composable
fun BoxScope.HideOnScrollFAB(
    visible: Boolean = true,
    lazyListState: LazyListState,
    @DrawableRes icon: Int,
    onClick: () -> Unit,
    onRecognitionClick: (() -> Unit)? = null,
    hazeState: HazeState? = null,
) {
    AnimatedVisibility(
        visible = visible && lazyListState.isScrollingUp(),
        enter = slideInVertically(tween(FabEnterMillis, easing = FabEaseOut)) { it } + fadeIn(tween(FabEnterMillis, easing = FabEaseOut)),
        exit = slideOutVertically(tween(FabExitMillis, easing = FabEaseOut)) { it } + fadeOut(tween(FabExitMillis, easing = FabEaseOut)),
        modifier =
        Modifier
            .align(Alignment.BottomEnd)
            .windowInsetsPadding(
                LocalPlayerAwareWindowInsets.current
                    .only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal),
            ),
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.padding(16.dp)
        ) {
            if (onRecognitionClick != null) {
                GlassCircleButton(
                    onClick = onRecognitionClick,
                    hazeState = hazeState,
                    // Keep this frequently shown action flat to avoid backdrop sampling
                    // from inside its own capture.
                    forceFlat = true,
                ) {
                    SymbolIcon(symbol = sf("mic.fill"), contentDescription = stringResource(R.string.recognize_music), size = 20.dp)
                }
                Spacer(modifier = Modifier.height(12.dp))
            }
            GlassCircleButton(
                onClick = onClick,
                size = 56.dp,
                hazeState = hazeState,
                forceFlat = true,
            ) {
                Icon(
                    painter = painterResource(icon),
                    contentDescription = null,
                )
            }
        }
    }
}

@Composable
fun BoxScope.HideOnScrollFAB(
    visible: Boolean = true,
    lazyListState: LazyGridState,
    @DrawableRes icon: Int,
    onClick: () -> Unit,
    onRecognitionClick: (() -> Unit)? = null,
    hazeState: HazeState? = null,
) {
    AnimatedVisibility(
        visible = visible && lazyListState.isScrollingUp(),
        enter = slideInVertically(tween(FabEnterMillis, easing = FabEaseOut)) { it } + fadeIn(tween(FabEnterMillis, easing = FabEaseOut)),
        exit = slideOutVertically(tween(FabExitMillis, easing = FabEaseOut)) { it } + fadeOut(tween(FabExitMillis, easing = FabEaseOut)),
        modifier =
        Modifier
            .align(Alignment.BottomEnd)
            .windowInsetsPadding(
                LocalPlayerAwareWindowInsets.current
                    .only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal),
            ),
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.padding(16.dp)
        ) {
            if (onRecognitionClick != null) {
                GlassCircleButton(
                    onClick = onRecognitionClick,
                    hazeState = hazeState,
                    // Sacrifice: always flat — see LazyList overload comment.
                    forceFlat = true,
                ) {
                    SymbolIcon(symbol = sf("mic.fill"), contentDescription = stringResource(R.string.recognize_music), size = 20.dp)
                }
                Spacer(modifier = Modifier.height(12.dp))
            }
            GlassCircleButton(
                onClick = onClick,
                size = 56.dp,
                hazeState = hazeState,
                forceFlat = true,
            ) {
                Icon(
                    painter = painterResource(icon),
                    contentDescription = null,
                )
            }
        }
    }
}

@Composable
fun BoxScope.HideOnScrollFAB(
    visible: Boolean = true,
    scrollState: ScrollState,
    @DrawableRes icon: Int,
    onClick: () -> Unit,
    onRecognitionClick: (() -> Unit)? = null,
    hazeState: HazeState? = null,
) {
    AnimatedVisibility(
        visible = visible && scrollState.isScrollingUp(),
        enter = slideInVertically(tween(FabEnterMillis, easing = FabEaseOut)) { it } + fadeIn(tween(FabEnterMillis, easing = FabEaseOut)),
        exit = slideOutVertically(tween(FabExitMillis, easing = FabEaseOut)) { it } + fadeOut(tween(FabExitMillis, easing = FabEaseOut)),
        modifier =
        Modifier
            .align(Alignment.BottomEnd)
            .windowInsetsPadding(
                LocalPlayerAwareWindowInsets.current
                    .only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal),
            ),
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.padding(16.dp)
        ) {
            if (onRecognitionClick != null) {
                GlassCircleButton(
                    onClick = onRecognitionClick,
                    hazeState = hazeState,
                    // Sacrifice: always flat — see LazyList overload comment.
                    forceFlat = true,
                ) {
                    SymbolIcon(symbol = sf("mic.fill"), contentDescription = stringResource(R.string.recognize_music), size = 20.dp)
                }
                Spacer(modifier = Modifier.height(12.dp))
            }
            GlassCircleButton(
                onClick = onClick,
                size = 56.dp,
                hazeState = hazeState,
                forceFlat = true,
            ) {
                Icon(
                    painter = painterResource(icon),
                    contentDescription = null,
                )
            }
        }
    }
}
