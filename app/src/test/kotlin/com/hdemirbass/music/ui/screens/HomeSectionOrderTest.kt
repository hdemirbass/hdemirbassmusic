package com.hdemirbassmusic.music.ui.screens

import com.hdemirbassmusic.music.db.entities.Song
import com.hdemirbassmusic.music.db.entities.SongEntity
import com.hdemirbassmusic.music.models.SimilarRecommendation
import com.hdemirbassmusic.music.ui.screens.settings.ArrangeableRows
import com.hdemirbassmusic.music.viewmodels.CommunityPlaylistItem
import com.hdemirbassmusic.music.viewmodels.DailyDiscoverItem
import com.hdemirbassmusic.music.viewmodels.HomeUiState
import com.music.innertube.models.PlaylistItem
import com.music.innertube.pages.ExplorePage
import com.music.innertube.pages.HomePage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class HomeSectionOrderTest {
    @Test
    fun `default order keeps browse sections in source order`() {
        assertEquals(
            listOf("home_page_section_0", "home_page_section_1"),
            sectionIds(buildHomeSections(homeState(2), false, false, "", "", 7L)),
        )
    }

    @Test
    fun `saved order takes precedence`() {
        val sections = buildHomeSections(
            homeState(2),
            heroCardEnabled = false,
            randomizeHomeOrder = false,
            savedSectionOrder = "home_page_section_1\nhome_page_section_0",
            hiddenSectionIds = "",
            randomSeed = 7L,
        )

        assertEquals(listOf("home_page_section_1", "home_page_section_0"), sectionIds(sections))
    }

    @Test
    fun `hidden sections are removed`() {
        val sections = buildHomeSections(
            homeState(2),
            heroCardEnabled = false,
            randomizeHomeOrder = false,
            savedSectionOrder = "",
            hiddenSectionIds = "home_page_section_0",
            randomSeed = 7L,
        )

        assertEquals(listOf("home_page_section_1"), sectionIds(sections))
    }

    @Test
    fun `adding sections does not reshuffle existing seeded sections`() {
        fun existingSectionOrder(count: Int) = sectionIds(
            buildHomeSections(
                homeState(count),
                heroCardEnabled = false,
                randomizeHomeOrder = true,
                savedSectionOrder = "",
                hiddenSectionIds = "",
                randomSeed = 42L,
            ),
        ).filter { it == "home_page_section_0" || it == "home_page_section_1" }

        assertEquals(existingSectionOrder(2), existingSectionOrder(4))
    }

    @Test
    fun `default order of canonical sections matches the arrangeable defaults`() {
        val sections = buildHomeSections(
            fullHomeState(),
            heroCardEnabled = true,
            randomizeHomeOrder = false,
            savedSectionOrder = "",
            hiddenSectionIds = "",
            randomSeed = 7L,
        )

        assertEquals(
            listOf(
                "hero",
                "keep_listening",
                "quick_picks",
                "speed_dial",
                "from_the_community",
                "daily_discover",
                "account_playlists",
                "top_songs",
                "forgotten_favorites",
                "similar_recommendation_0",
                "home_page_section_0",
                "home_page_section_1",
                "mood_and_genres",
            ),
            sectionIds(sections),
        )
        // The Arrange screen's rows are the same ids in the same default order,
        // so Reset there and "no custom order" here describe the same Home.
        assertEquals(ArrangeableHomeSectionIds, ArrangeableRows.map { it.id })
    }

    @Test
    fun `saved custom order wins even when randomize is on`() {
        val sections = buildHomeSections(
            fullHomeState(),
            heroCardEnabled = true,
            randomizeHomeOrder = true,
            savedSectionOrder = "mood_and_genres\nhero",
            hiddenSectionIds = "",
            randomSeed = 7L,
        )
        val ids = sectionIds(sections)

        // Saved ids first in saved sequence; everything unlisted then follows in
        // default-weight order instead of being shuffled over the arrangement.
        assertEquals(listOf("mood_and_genres", "hero"), ids.take(2))
        assertEquals("keep_listening", ids[2])
        assertEquals("quick_picks", ids[3])
    }

    @Test
    fun `toggling one section never flips another`() {
        // Each step recomputes from the latest stored value, the way the atomic
        // DataStore edit does; a stale snapshot would lose the previous toggle.
        var stored = ""
        stored = nextHiddenHomeSectionIds(stored, "mood_and_genres", show = false)
        assertEquals(setOf("mood_and_genres"), parseHomeSectionIds(stored).toSet())

        stored = nextHiddenHomeSectionIds(stored, "quick_picks", show = false)
        assertEquals(setOf("mood_and_genres", "quick_picks"), parseHomeSectionIds(stored).toSet())

        stored = nextHiddenHomeSectionIds(stored, "mood_and_genres", show = true)
        assertEquals(setOf("quick_picks"), parseHomeSectionIds(stored).toSet())

        stored = nextHiddenHomeSectionIds(stored, "quick_picks", show = true)
        assertEquals("", stored)

        // And on Home itself: hiding sections removes exactly those, by canonical id.
        val ids = sectionIds(
            buildHomeSections(
                fullHomeState(),
                heroCardEnabled = true,
                randomizeHomeOrder = false,
                savedSectionOrder = "",
                hiddenSectionIds = "mood_and_genres\nquick_picks",
                randomSeed = 7L,
            ),
        )
        assertFalse("mood_and_genres" in ids)
        assertFalse("quick_picks" in ids)
        assertTrue("keep_listening" in ids)
        assertTrue("hero" in ids)
    }

    @Test
    fun `localized turkish listen again title canonicalizes to keep_listening`() {
        assertTrue(isListenAgainSectionTitle("Dinlemeye devam edin", "Keep listening"))
        assertTrue(isListenAgainSectionTitle("  Dinlemeye devam edin  ", "Keep listening"))
        assertTrue(isListenAgainSectionTitle("Dinlemeye devam edin", "Dinlemeye devam edin"))
        assertTrue(isListenAgainSectionTitle("Listen again", "Keep listening"))
        assertFalse(isListenAgainSectionTitle("Quick picks", "Dinlemeye devam edin"))

        // Regardless of the API title's language, the canonical id is what Home
        // sorts and hides by.
        val visible = sectionIds(
            buildHomeSections(
                fullHomeState(),
                heroCardEnabled = true,
                randomizeHomeOrder = false,
                savedSectionOrder = "",
                hiddenSectionIds = "",
                randomSeed = 7L,
            ),
        )
        assertTrue("keep_listening" in visible)

        val hidden = sectionIds(
            buildHomeSections(
                fullHomeState(),
                heroCardEnabled = true,
                randomizeHomeOrder = false,
                savedSectionOrder = "",
                hiddenSectionIds = "keep_listening",
                randomSeed = 7L,
            ),
        )
        assertFalse("keep_listening" in hidden)
    }

    @Test
    fun `reset restores the default order with nothing hidden`() {
        // The Arrange screen's Reset clears order/hidden and turns randomize off;
        // Home must then fall back to exactly the arrangeable defaults.
        assertEquals(
            ArrangeableHomeSectionIds,
            mergeHomeSectionOrder("", ArrangeableHomeSectionIds),
        )
        val sections = buildHomeSections(
            fullHomeState(),
            heroCardEnabled = true,
            randomizeHomeOrder = false,
            savedSectionOrder = "",
            hiddenSectionIds = "",
            randomSeed = 7L,
        )
        assertEquals(ArrangeableHomeSectionIds.toSet(), sections.map { it.arrangementId }.toSet())
        assertEquals(
            ArrangeableHomeSectionIds.dropLast(1),
            sections.filter { it.arrangementId != OtherRecommendationsId }.map { it.id },
        )
    }

    @Test
    fun `merge drops unknown and duplicate ids and keeps defaults after`() {
        val merged = mergeHomeSectionOrder(
            "bogus_id\nquick_picks\nHERO\n\nquick_picks",
            ArrangeableHomeSectionIds,
        )

        assertEquals(listOf("quick_picks", "hero"), merged.take(2))
        assertEquals(ArrangeableHomeSectionIds.size, merged.size)
        assertEquals(merged.size, merged.distinct().size)
    }

    @Test
    fun `parse trims and lowercases ids locale independently`() {
        assertEquals(listOf("hero", "quick_picks"), parseHomeSectionIds(" HERO \n\nQuick_Picks\nhero"))
        assertEquals("hero\nquick_picks", encodeHomeSectionIds(listOf("hero", "quick_picks")))
    }

    @Test
    fun `Turkish and English shelf titles use the same saved keys`() {
        val original = Locale.getDefault()
        try {
            Locale.setDefault(Locale.forLanguageTag("tr-TR"))
            val titles = mapOf(
                HomeSection.Hero to "Top Picks for You",
                HomeSection.AccountPlaylists to "YouTube çalma listeleriniz",
                HomeSection.ListenAgain to "Dinlemeye devam edin",
                HomeSection.SpeedDial to "HIZLI ARAMA",
                HomeSection.QuickPicks to "HIZLI SEÇİMLER",
                HomeSection.FromTheCommunity to "From the community",
                HomeSection.DailyDiscover to "Daily discover",
                HomeSection.ForgottenFavorites to "Forgotten favourites",
                HomeSection.MoodAndGenres to "Ruh Hali ve Türler",
            )
            for ((section, title) in titles) {
                assertEquals(section.id, homeSectionId(title))
                assertEquals(section.id, homeSectionId("Account", title))
                assertEquals(listOf(section.id), parseHomeSectionIds(section.id.uppercase(Locale.getDefault())))
            }
            assertEquals(HomeSection.AccountPlaylists.id, homeSectionId("Your YouTube playlists"))
            assertEquals(null, homeSectionId("My quick picks collection"))
        } finally {
            Locale.setDefault(original)
        }
    }

    @Test
    fun `featured rail without local picks and account playlists obey order and visibility`() {
        val state = HomeUiState(accountPlaylists = listOf(playlist("account")))
        val saved = encodeHomeSectionIds(listOf(HomeSection.AccountPlaylists.id, HomeSection.Hero.id))
        fun visible(hidden: String) = buildHomeSections(
            state, true, true, saved, hidden, 7L, hasFeaturedItems = true,
        )
        assertEquals(listOf(HomeSection.AccountPlaylists, HomeSection.Hero), visible(""))
        assertEquals(listOf(HomeSection.AccountPlaylists), visible("hero"))
        assertEquals(listOf(HomeSection.Hero), visible(HomeSection.AccountPlaylists.id))
        assertTrue(visible(saved).isEmpty())
    }

    @Test
    fun `remote sections inherit visibility and order from title or label without losing their keys`() {
        val state = homeState(3)
        val page = requireNotNull(state.homePage)
        val sections = listOf(
            page.sections[0].copy(title = "Top Picks for You"),
            page.sections[1].copy(title = "Account", label = "YouTube çalma listeleriniz"),
            page.sections[2],
        )
        val feed = state.copy(homePage = page.copy(sections = sections))
        val saved = encodeHomeSectionIds(listOf(HomeSection.AccountPlaylists.id, HomeSection.Hero.id))
        fun visible(hidden: String) = sectionIds(buildHomeSections(feed, true, false, saved, hidden, 0L))
        assertEquals(listOf("home_page_section_1", "home_page_section_0", "home_page_section_2"), visible(""))
        assertEquals(listOf("home_page_section_2"), visible(saved))
    }

    @Test
    fun `other recommendations hides arbitrary shelves without hiding mapped sections`() {
        val state = fullHomeState()
        val page = requireNotNull(state.homePage)
        val names = listOf("All hits", "Albums & singles", "Music videos", "Top Picks for You", "Quick picks")
        val feed = state.copy(homePage = page.copy(sections = names.map { page.sections.first().copy(title = it) }))
        fun visible(hidden: String) = buildHomeSections(
            feed, true, false, "", hidden, 1L, hasFeaturedItems = true, hasOtherRails = true,
        )
        val shown = visible("")
        assertTrue(HomeSection.OtherRails in shown)
        assertTrue(HomeSection.TopSongs in shown)
        assertTrue(shown.any { it is HomeSection.SimilarRecommendation })
        val filtered = visible(OtherRecommendationsId)
        assertFalse(HomeSection.OtherRails in filtered)
        assertFalse(HomeSection.TopSongs in filtered)
        assertFalse(filtered.any { it is HomeSection.SimilarRecommendation })
        assertEquals(listOf(4), filtered.filterIsInstance<HomeSection.HomePageSection>().map { it.index })
        assertTrue(HomeSection.QuickPicks in filtered)
        assertTrue(visible(encodeHomeSectionIds(ArrangeableHomeSectionIds)).isEmpty())
    }

    @Test
    fun `trending and albums stay independent of the hero even with no top picks`() {
        fun rails(topPicks: Boolean, hidden: String) = buildHomeSections(
            HomeUiState(), true, false, "", hidden, 0L, hasFeaturedItems = topPicks, hasOtherRails = true,
        )
        assertEquals(listOf(HomeSection.OtherRails), rails(false, ""))
        assertEquals(listOf(HomeSection.OtherRails), rails(true, "hero"))
        assertEquals(listOf(HomeSection.Hero, HomeSection.OtherRails), rails(true, ""))
        assertTrue(rails(true, OtherRecommendationsId).isEmpty())
        assertTrue(rails(false, OtherRecommendationsId).isEmpty())
    }

    @Test
    fun `other recommendations move together in a saved order`() {
        val sections = buildHomeSections(
            fullHomeState(), true, false, "$OtherRecommendationsId\nhero", "", 1L, hasOtherRails = true,
        )
        assertEquals(
            listOf(HomeSection.OtherRails, HomeSection.TopSongs, HomeSection.SimilarRecommendation(0),
                HomeSection.HomePageSection(0), HomeSection.HomePageSection(1), HomeSection.Hero),
            sections.take(6),
        )
    }

    private fun homeState(sectionCount: Int) = HomeUiState(
        homePage = HomePage(
            chips = null,
            sections = List(sectionCount) { index ->
                HomePage.Section(
                    title = "Section $index",
                    label = null,
                    thumbnail = null,
                    endpoint = null,
                    items = emptyList(),
                )
            },
        ),
    )

    private fun fullHomeState() = HomeUiState(
        quickPicks = listOf(song("quick")),
        forgottenFavorites = listOf(song("forgotten")),
        listenAgain = HomePage.Section(
            title = "Dinlemeye devam edin",
            label = null,
            thumbnail = null,
            endpoint = null,
            items = listOf(playlist("listen_again")),
        ),
        topSongs = listOf(song("top")),
        similarRecommendations = listOf(
            SimilarRecommendation(title = song("similar"), items = emptyList()),
        ),
        accountPlaylists = listOf(playlist("account")),
        homePage = homeState(2).homePage,
        explorePage = ExplorePage(newReleaseAlbums = emptyList(), moodAndGenres = emptyList()),
        dailyDiscover = listOf(
            DailyDiscoverItem(
                seed = song("daily_seed"),
                recommendation = playlist("daily"),
                relatedEndpoint = null,
            ),
        ),
        communityPlaylists = listOf(
            CommunityPlaylistItem(playlist = playlist("community"), songs = emptyList()),
        ),
        speedDialItems = listOf(playlist("speed_dial")),
    )

    private fun song(id: String) = Song(
        song = SongEntity(id = id, title = id),
        artists = emptyList(),
    )

    private fun playlist(id: String) = PlaylistItem(
        id = id,
        title = id,
        author = null,
        songCountText = null,
        thumbnail = null,
        playEndpoint = null,
        shuffleEndpoint = null,
        radioEndpoint = null,
    )

    private fun sectionIds(sections: List<HomeSection>) = sections.map(HomeSection::id)
}
