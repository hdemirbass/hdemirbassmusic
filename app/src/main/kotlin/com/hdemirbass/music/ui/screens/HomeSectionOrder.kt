/**
 * hdemirbassmusic Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.hdemirbassmusic.music.ui.screens

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import java.util.Locale
import kotlin.random.Random

internal const val OtherRecommendationsId = "other_recommendations"

/**
 * The fixed sections the user can arrange, in the order Home shows them by default.
 *
 * These stable ids are the contract between the Arrange screen, the saved
 * preferences, and [buildHomeSections] — they never depend on the device or
 * YouTube Music language, so a saved arrangement survives locale changes.
 * The recommendations group has no fixed position until the user moves it.
 */
internal val ArrangeableHomeSectionIds = listOf(
    "hero",
    "keep_listening",
    "quick_picks",
    "speed_dial",
    "from_the_community",
    "daily_discover",
    "account_playlists",
    "forgotten_favorites",
    "mood_and_genres",
    OtherRecommendationsId,
)

/**
 * Parses a newline-separated section-id preference: trims, drops blanks and
 * duplicates (keeping first occurrence), and lowercases with [Locale.ROOT] so
 * Turkish locale casing (İ/I) can never corrupt a canonical id.
 */
internal fun parseHomeSectionIds(raw: String): List<String> =
    raw.lineSequence()
        .map { it.normalizedHomeKey() }
        .filter(String::isNotEmpty)
        .distinct()
        .toList()

/** Encodes section ids for a newline-separated preference value. */
internal fun encodeHomeSectionIds(ids: Collection<String>): String =
    ids.joinToString("\n") { it.normalizedHomeKey() }

/** The hidden set that results from showing or hiding one section. */
internal fun toggledHiddenSectionIds(
    hidden: Set<String>,
    sectionId: String,
    show: Boolean,
): Set<String> = if (show) hidden - sectionId else hidden + sectionId

/**
 * Computes the next hidden-ids preference from the latest stored value.
 * Call inside a DataStore `edit` transform so rapid toggles serialize against
 * the persisted state instead of overwriting each other from a stale snapshot.
 */
internal fun nextHiddenHomeSectionIds(
    storedHiddenIds: String,
    sectionId: String,
    show: Boolean,
): String = encodeHomeSectionIds(
    toggledHiddenSectionIds(parseHomeSectionIds(storedHiddenIds).toSet(), sectionId, show),
)

/**
 * Merges a saved arrangement with the defaults: saved ids first (unknown ids
 * dropped, duplicates removed), then every arrangeable section the saved
 * arrangement does not mention, in default order.
 */
internal fun mergeHomeSectionOrder(savedOrder: String, defaultIds: List<String>): List<String> {
    val saved = parseHomeSectionIds(savedOrder)
    return saved.filter { it in defaultIds } + defaultIds.filterNot { it in saved }
}

/** Default placement weight: the single source used by every ordering branch. */
private fun defaultSectionWeight(section: HomeSection): Int = when (section) {
    is HomeSection.SimilarRecommendation -> 30 - section.index
    is HomeSection.HomePageSection -> 20 - section.index
    else -> section.baseWeight
}

/**
 * Whether an API section title denotes the ListenAgain section. YouTube Music
 * localizes the title, so match the known variants — the app's localized
 * "keep listening" label plus the English titles — with [Locale.ROOT] casing,
 * never the device default locale.
 */
internal fun isListenAgainSectionTitle(title: String, keepListeningLabel: String): Boolean =
    title.isNotBlank() && (homeSectionId(title) == HomeSection.ListenAgain.id ||
        title.normalizedHomeKey() == keepListeningLabel.normalizedHomeKey())

private fun String.normalizedHomeKey() =
    trim().lowercase(Locale.ROOT).replace("i\u0307", "i").replace('ı', 'i')

internal fun homeSectionId(title: String, label: String? = null): String? =
    shelfId(title.normalizedHomeKey()) ?: label?.let { shelfId(it.normalizedHomeKey()) }

private fun shelfId(name: String): String? = when (name) {
    "top picks for you", "featured card", "senin için en iyi seçimler",
    "sizin için en iyi seçimler" -> HomeSection.Hero.id
    "your playlists", "your youtube playlists", "youtube playlists", "youtube çalma listeleriniz",
    "çalma listeleriniz" -> HomeSection.AccountPlaylists.id
    "listen again", "keep listening", "dinlemeye devam edin", "tekrar dinleyin" -> HomeSection.ListenAgain.id
    "speed dial", "hizli arama" -> HomeSection.SpeedDial.id
    "quick picks", "hizli seçimler", "hizli seçim" -> HomeSection.QuickPicks.id
    "from the community", "topluluktan", "topluluktan gelenler" -> HomeSection.FromTheCommunity.id
    "daily discover", "günlük keşif", "günlük keşifler" -> HomeSection.DailyDiscover.id
    "forgotten favorites", "forgotten favourites", "unutulan favoriler",
    "unutulmuş favoriler" -> HomeSection.ForgottenFavorites.id
    "moods and genres", "mood and genres", "ruh hali ve türler", "ruh halleri ve türler" -> HomeSection.MoodAndGenres.id
    else -> null
}

internal val HomeSection.arrangementId: String
    get() = when (this) {
        is HomeSection.HomePageSection -> groupId ?: OtherRecommendationsId
        is HomeSection.SimilarRecommendation, HomeSection.TopSongs -> OtherRecommendationsId
        else -> id
    }

internal fun HomeSection.isVisibleOnHome(hidden: Set<String>): Boolean {
    if (id in hidden || arrangementId in hidden) return false
    // The remote Top Picks shelf also belongs to recommendations. The local hero does not.
    return this !is HomeSection.HomePageSection || groupId != HomeSection.Hero.id || OtherRecommendationsId !in hidden
}

/** Builds Home's ordered section list: default weights, a saved custom order, or a seeded shuffle. */
internal fun buildHomeSections(
    homeState: com.hdemirbassmusic.music.viewmodels.HomeUiState,
    heroCardEnabled: Boolean,
    randomizeHomeOrder: Boolean,
    savedSectionOrder: String,
    hiddenSectionIds: String,
    randomSeed: Long,
    hasFeaturedItems: Boolean = false,
    hasOtherRails: Boolean = false,
): List<HomeSection> {
    val quickPicks = homeState.quickPicks
    val communityPlaylists = homeState.communityPlaylists
    val dailyDiscover = homeState.dailyDiscover
    val listenAgain = homeState.listenAgain
    val topSongs = homeState.topSongs
    val accountPlaylists = homeState.accountPlaylists
    val forgottenFavorites = homeState.forgottenFavorites
    val similarRecommendations = homeState.similarRecommendations
    val homePage = homeState.homePage
    val explorePage = homeState.explorePage
    val hidden = parseHomeSectionIds(hiddenSectionIds).toSet()
    val list = mutableListOf<HomeSection>()

    val showOther = OtherRecommendationsId !in hidden
    if (heroCardEnabled && ((showOther && hasFeaturedItems) || !quickPicks.isNullOrEmpty())) {
        list.add(HomeSection.Hero)
    }
    if (hasOtherRails) list.add(HomeSection.OtherRails)
    // Speed Dial: pinned items (long-press menu > Pin), same compact shelf as Top Songs.
    if (homeState.speedDialItems.isNotEmpty()) list.add(HomeSection.SpeedDial)
    if (quickPicks?.isNotEmpty() == true) list.add(HomeSection.QuickPicks)
    if (communityPlaylists?.isNotEmpty() == true) list.add(HomeSection.FromTheCommunity)
    if (dailyDiscover?.isNotEmpty() == true) list.add(HomeSection.DailyDiscover)
    if (listenAgain?.items?.isNotEmpty() == true) list.add(HomeSection.ListenAgain)
    if (topSongs?.isNotEmpty() == true) list.add(HomeSection.TopSongs)
    if (accountPlaylists?.isNotEmpty() == true) list.add(HomeSection.AccountPlaylists)
    if (forgottenFavorites?.isNotEmpty() == true) list.add(HomeSection.ForgottenFavorites)

    // Capped. The survey's most concrete complaint was "I have to see 4 to 6
    // similar-to sections that I don't want", and each extra section is ~12 more
    // simultaneously composed rows — the single largest driver of Home's frame cost
    // (content alone measured 14ms/frame against an 8.33ms budget).
    similarRecommendations?.indices?.take(MaxSimilarSections)?.forEach { i ->
        list.add(HomeSection.SimilarRecommendation(i))
    }

    homePage?.sections?.take(MaxHomePageSections)?.forEachIndexed { index, section ->
        list.add(HomeSection.HomePageSection(index, homeSectionId(section.title, section.label)))
    }

    if (explorePage?.moodAndGenres != null) list.add(HomeSection.MoodAndGenres)

    // Apply hidden-section filtering once after building the available sections.
    list.retainAll { it.isVisibleOnHome(hidden) }

    val customOrder = parseHomeSectionIds(savedSectionOrder)

    // A saved arrangement always wins. The randomize preference is the default
    // for users who never arranged anything; letting it outrank a saved order
    // made every drag in the Arrange screen silently do nothing on Home.
    return if (customOrder.isNotEmpty()) {
        val customOrderRank = customOrder
            .withIndex()
            .associate { (index, id) -> id to index }

        // Keep unlisted sections after the saved ones, ordered by their default weight.
        list.sortedWith(
            compareBy(
                { section -> customOrderRank[section.arrangementId] ?: customOrderRank[section.id] ?: Int.MAX_VALUE },
                { section -> -defaultSectionWeight(section) },
            ),
        )
    } else if (randomizeHomeOrder) {
        list.map { section -> section to randomizedSectionWeight(section, randomSeed) }
            .sortedByDescending { it.second }
            .map { it.first }
    } else {
        list.sortedByDescending { section -> defaultSectionWeight(section) }
    }
}

private fun randomizedSectionWeight(section: HomeSection, seed: Long): Int {
    // Seed each section independently so other sections appearing or disappearing won't reshuffle it.
    val sectionRandom = Random(seed + section.id.hashCode())

    // Keep main sections close enough to overlap after applying the random modifier.
    val base = when (section) {
        // Pinned above everything, even with shuffling on.
        HomeSection.Hero -> 10_000

        HomeSection.SpeedDial,
        HomeSection.QuickPicks,
        HomeSection.DailyDiscover -> 500

        HomeSection.ListenAgain,
        HomeSection.AccountPlaylists,
        HomeSection.ForgottenFavorites,
        HomeSection.FromTheCommunity -> 300

        else -> 100
    }

    val modifier = when (section) {
        HomeSection.SpeedDial,
        HomeSection.QuickPicks,
        HomeSection.DailyDiscover -> sectionRandom.nextInt(-200, 400)

        HomeSection.ListenAgain,
        HomeSection.AccountPlaylists,
        HomeSection.ForgottenFavorites,
        HomeSection.FromTheCommunity -> sectionRandom.nextInt(-100, 400)

        else -> sectionRandom.nextInt(-50, 50)
    }

    return base + modifier
}
