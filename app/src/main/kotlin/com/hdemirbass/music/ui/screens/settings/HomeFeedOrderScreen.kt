/**
 * hdemirbassmusic Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */
package com.hdemirbassmusic.music.ui.screens.settings

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ExperimentalMaterial3Api
import com.hdemirbassmusic.music.ui.ios.compat.Icon
import com.hdemirbassmusic.music.ui.ios.compat.AppTheme
import com.hdemirbassmusic.music.ui.ios.compat.Surface
import com.hdemirbassmusic.music.ui.ios.compat.Switch
import com.hdemirbassmusic.music.ui.ios.compat.Text
import com.hdemirbassmusic.music.ui.ios.compat.TextButton
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import com.hdemirbassmusic.music.R
import com.hdemirbassmusic.music.constants.HomeSectionOrderKey
import com.hdemirbassmusic.music.constants.HomeSectionHiddenKey
import com.hdemirbassmusic.music.constants.RandomizeHomeOrderKey
import com.hdemirbassmusic.music.ui.component.shapes.ContinuousRoundedRectangle
import com.hdemirbassmusic.music.ui.theme.AppleTokens
import com.hdemirbassmusic.music.utils.rememberPreference
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState
import com.hdemirbassmusic.music.ui.component.topBarContentPadding
import com.hdemirbassmusic.music.ui.screens.ArrangeableHomeSectionIds
import com.hdemirbassmusic.music.ui.screens.encodeHomeSectionIds
import com.hdemirbassmusic.music.ui.screens.mergeHomeSectionOrder
import com.hdemirbassmusic.music.ui.screens.nextHiddenHomeSectionIds
import com.hdemirbassmusic.music.ui.screens.parseHomeSectionIds
import com.hdemirbassmusic.music.ui.screens.toggledHiddenSectionIds
import com.hdemirbassmusic.music.utils.dataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.edit
import kotlinx.coroutines.launch

/**
 * One arrangeable row on Home, as the user sees it.
 *
 * [id] must match the corresponding `HomeSection.id` — that string is the contract
 * between this screen and Home's sort, and is what makes a saved arrangement survive a
 * section being renamed in the UI.
 */
internal data class HomeFeedRow(val id: String, val labelRes: Int)

/**
 * The sections a user may arrange, in the order Home shows them by default.
 *
 * Only the fixed sections are listed. The API-driven ones (`similar_recommendation_N`,
 * `home_page_section_N`) are deliberately absent: their count and meaning change with
 * every refresh, so a saved position for "similar recommendation 3" would point at a
 * different thing tomorrow. They keep their default placement and settle after anything
 * arranged here.
 *
 * Row order and ids must match `ArrangeableHomeSectionIds` (unit-tested), so the
 * default rows here are exactly the default order Home falls back to.
 */
internal val ArrangeableRows = listOf(
    HomeFeedRow("hero", R.string.home_section_hero),
    HomeFeedRow("keep_listening", R.string.keep_listening),
    HomeFeedRow("quick_picks", R.string.quick_picks),
    HomeFeedRow("speed_dial", R.string.speed_dial),
    HomeFeedRow("from_the_community", R.string.home_section_community),
    HomeFeedRow("daily_discover", R.string.home_section_daily_discover),
    HomeFeedRow("account_playlists", R.string.home_section_account_playlists),
    HomeFeedRow("forgotten_favorites", R.string.home_section_forgotten_favorites),
    HomeFeedRow("mood_and_genres", R.string.mood_and_genres),
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeFeedOrderScreen(
    navController: NavController,
    scrollBehavior: TopAppBarScrollBehavior,
) {
    val (savedOrder) = rememberPreference(HomeSectionOrderKey, "")
    val (hiddenIds) = rememberPreference(HomeSectionHiddenKey, "")

    // Writes go through one atomic DataStore edit: the transform reads the latest
    // persisted values inside the edit, so rapid toggles/drags serialize instead of
    // overwriting each other from stale composition snapshots.
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    fun editSettings(transform: (MutablePreferences) -> Unit) {
        scope.launch { context.dataStore.edit { prefs -> transform(prefs) } }
    }

    // DataStore is the source of truth; the optimistic overlay only bridges the
    // round-trip so a switch reflects its own tap immediately, and is dropped as
    // soon as the persisted value echoes it back.
    val persistedHidden = remember(hiddenIds) { parseHomeSectionIds(hiddenIds).toSet() }
    var optimisticHidden by remember { mutableStateOf<Set<String>?>(null) }
    LaunchedEffect(persistedHidden, optimisticHidden) {
        val optimistic = optimisticHidden
        if (optimistic != null && optimistic == persistedHidden) optimisticHidden = null
    }
    val hidden = optimisticHidden ?: persistedHidden

    fun rowsForOrder(orderIds: List<String>): List<HomeFeedRow> =
        orderIds.mapNotNull { id -> ArrangeableRows.firstOrNull { it.id == id } }

    // Seeded from the saved arrangement, with anything it does not mention appended in
    // default order — so a section added by a later release shows up here rather than
    // being invisible and unarrangeable.
    val rows = remember {
        mutableStateListOf<HomeFeedRow>().apply {
            addAll(rowsForOrder(mergeHomeSectionOrder(savedOrder, ArrangeableHomeSectionIds)))
        }
    }

    val haptic = LocalHapticFeedback.current
    val lazyListState = rememberLazyListState()
    var hasDragged by remember { mutableStateOf(false) }
    val reorderableState = rememberReorderableLazyListState(lazyListState = lazyListState) { from, to ->
        rows.add(to.index, rows.removeAt(from.index))
        hasDragged = true
    }

    // If the preference snapshot was still cold at first composition, reseed once the
    // saved arrangement arrives — unless the user is mid-drag, whose rows win.
    LaunchedEffect(savedOrder) {
        if (hasDragged) return@LaunchedEffect
        val mergedIds = mergeHomeSectionOrder(savedOrder, ArrangeableHomeSectionIds)
        if (rows.map { it.id } != mergedIds) {
            rows.clear()
            rows.addAll(rowsForOrder(mergedIds))
        }
    }

    // Persist on drop rather than on every position change: a drag emits a move per row
    // crossed, and writing DataStore on each one would queue a write per frame.
    // Order and the randomize flag land in a single edit so Home can never observe a
    // new order still shadowed by a stale randomize=true.
    LaunchedEffect(reorderableState.isAnyItemDragging) {
        if (!reorderableState.isAnyItemDragging && hasDragged) {
            val orderedIds = rows.map { it.id }
            editSettings { prefs ->
                prefs[HomeSectionOrderKey] = encodeHomeSectionIds(orderedIds)
                prefs[RandomizeHomeOrderKey] = false
            }
            hasDragged = false
        }
    }

    // Explainer and reset sit outside the list on purpose. As LazyColumn items they
    // shifted every row's index by one against `rows`, so `from.index`/`to.index` moved
    // the wrong entry -- a drag appeared to grab one row and reorder another.
    SettingsScaffold(
        navController = navController,
        title = stringResource(R.string.home_feed_order),
        // The rows are drag-to-reorder, so they start below the bar instead of
        // scrolling under it — a row half-hidden behind glass is a row you
        // cannot aim a drag at.
        titleAlpha = 1f,
        pageColor = AppTheme.colorScheme.background,
    ) {
    Column(modifier = Modifier.fillMaxSize()) {
        Text(
            text = stringResource(R.string.home_feed_order_desc),
            style = AppTheme.typography.bodyMedium,
            color = AppTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(
                start = AppleTokens.Gutter,
                end = AppleTokens.Gutter,
                top = topBarContentPadding(),
                bottom = AppleTokens.ItemGap,
            ),
        )

        LazyColumn(
            state = lazyListState,
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(horizontal = AppleTokens.Gutter),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(rows, key = { it.id }) { row ->
                ReorderableItem(state = reorderableState, key = row.id) { dragging ->
                    // Lifts off the surface while held, the way a dragged row is expected
                    // to. animateFloatAsState rather than a raw boolean so the lift and
                    // the drop are both animated.
                    val elevation by animateDpAsState(if (dragging) 8.dp else 0.dp, label = "lift")
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = ContinuousRoundedRectangle(AppleTokens.Control),
                        color = AppTheme.colorScheme.surfaceContainer,
                        tonalElevation = elevation,
                        shadowElevation = elevation,
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 14.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            val isHidden = row.id in hidden
                            Text(
                                text = stringResource(row.labelRes),
                                style = AppTheme.typography.bodyLarge,
                                color = if (isHidden) {
                                    AppTheme.colorScheme.onSurfaceVariant
                                } else {
                                    AppTheme.colorScheme.onSurface
                                },
                                overflow = TextOverflow.Ellipsis,
                                maxLines = 1,
                                modifier = Modifier.weight(1f),
                            )
                            // A hidden section keeps its place in the arrangement, so
                            // switching it back on returns it where the user left it
                            // instead of at the end of the list.
                            Switch(
                                checked = !isHidden,
                                onCheckedChange = { show ->
                                    // Optimistic value for this switch's own animation;
                                    // the persisted value is recomputed inside the
                                    // DataStore edit from the latest stored set, so
                                    // toggling this row can never flip a neighbor.
                                    optimisticHidden = toggledHiddenSectionIds(hidden, row.id, show)
                                    editSettings { prefs ->
                                        prefs[HomeSectionHiddenKey] = nextHiddenHomeSectionIds(
                                            prefs[HomeSectionHiddenKey].orEmpty(),
                                            row.id,
                                            show,
                                        )
                                    }
                                },
                            )
                            Icon(
                                painter = painterResource(R.drawable.drag_handle),
                                contentDescription = null,
                                tint = AppTheme.colorScheme.onSurfaceVariant,
                                // The handle is the drag target, not a button wrapping it:
                                // an IconButton put its own 48dp ripple between the finger
                                // and the handle, which is what made the grab feel late.
                                modifier = Modifier.draggableHandle(
                                    onDragStarted = {
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    },
                                ),
                            )
                        }
                    }
                }
            }
        }

        TextButton(
            onClick = {
                // One atomic reset: clearing the saved order restores the default
                // weights (not writing the default order back), every section is
                // shown again, and randomize is off so Home shows that default
                // order deterministically instead of a fresh shuffle.
                optimisticHidden = emptySet()
                editSettings { prefs ->
                    prefs[HomeSectionOrderKey] = ""
                    prefs[HomeSectionHiddenKey] = ""
                    prefs[RandomizeHomeOrderKey] = false
                }
                rows.clear()
                rows.addAll(ArrangeableRows)
            },
            modifier = Modifier
                .padding(horizontal = AppleTokens.Gutter - 12.dp)
                .navigationBarsPadding(),
        ) {
            Text(stringResource(R.string.home_feed_order_reset))
        }
    }
    }
}
