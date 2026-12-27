package com.hdemirbassmusic.music.core.changelog

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.format.DateTimeFormatter
import java.util.Locale

class ChangelogParsingTest {
    private val isoDate = DateTimeFormatter.ofPattern("yyyy-MM-dd", Locale.ROOT)

    private fun releaseJson(
        tag: String,
        name: Any? = "Release $tag",
        publishedAt: Any? = "2026-12-26T20:45:54Z",
        body: Any? = "## What's New\n- One fix",
        draft: Boolean = false,
        withChangelogAsset: Boolean = false,
    ): JSONObject = JSONObject().apply {
        put("tag_name", tag)
        put("name", name ?: JSONObject.NULL)
        put("published_at", publishedAt ?: JSONObject.NULL)
        put("body", body ?: JSONObject.NULL)
        put("draft", draft)
        put("prerelease", false)
        put("assets", JSONArray().apply {
            if (withChangelogAsset) {
                put(JSONObject().apply {
                    put("name", "changelog.json")
                    put("browser_download_url", "https://github.com/hdemirbass/hdemirbassmusic/releases/download/$tag/changelog.json")
                })
            }
        })
    }

    @Test
    fun releasesWithoutChangelogAssetAreStillListedWithTheirBody() {
        // Real manual releases (no changelog.json asset) must reach the fallback body path.
        val json = JSONArray()
            .put(releaseJson("v2.3.0"))
            .put(releaseJson("v2.2.0-Shaly", withChangelogAsset = true))
            .toString()

        val releases = parseGithubReleases(json, isoDate)

        assertEquals(listOf("v2.3.0", "v2.2.0-Shaly"), releases.map { it.tagName })
        assertEquals("2026-12-26", releases[0].date)
        assertEquals("## What's New\n- One fix", releases[0].body)
    }

    @Test
    fun nullableAndMalformedReleaseFieldsDoNotAbortTheList() {
        val json = JSONArray()
            .put(releaseJson("v2.3.0", name = null, publishedAt = null, body = null))
            .put(JSONObject().put("tag_name", "not-a-version"))
            .put(releaseJson("v2.2.0-Shaly", draft = true))
            .put(releaseJson("v2.1.0", publishedAt = "not-a-date"))
            .toString()

        val releases = parseGithubReleases(json, isoDate)

        assertEquals(listOf("v2.3.0", "v2.1.0"), releases.map { it.tagName })
        assertEquals("v2.3.0", releases[0].name)
        assertEquals("", releases[0].date)
        assertNull(releases[0].body)
        assertEquals("not-a-date", releases[1].date)
    }

    @Test
    fun findReleaseForTagMatchesExactThenNumericVersion() {
        val releases = listOf(
            ReleaseMetadata("v2.3.0", "v2.3.0", "2026-12-26", null, "new"),
            ReleaseMetadata("v2.2.0-Shaly", "v2.2.0-Shaly", "2026-12-07", null, "old"),
        )
        assertEquals("new", findReleaseForTag(releases, "v2.3.0")!!.body)
        assertEquals("old", findReleaseForTag(releases, "v2.2.0")!!.body)
        assertEquals("old", findReleaseForTag(releases, "V2.2.0-SHALY")!!.body)
        assertNull(findReleaseForTag(releases, "v9.9.9"))
    }

    @Test
    fun changelogJsonParsingToleratesMissingAndNullFields() {
        val parsed = parseChangelogJson(
            JSONObject().apply {
                put("description", JSONObject.NULL)
                put("image", "https://example.com/banner.png")
                put("changelog", JSONArray().put(JSONObject().apply {
                    put("title", "What's new")
                    put("items", JSONArray().put("One").put("Two"))
                }))
            }.toString(),
        )
        assertEquals(listOf("One", "Two"), parsed.sections.single().items)
        assertEquals("https://example.com/banner.png", parsed.image)
        assertNull(parsed.description)
        assertNull(parsed.warning)
    }

    @Test
    fun olderStringOnlyChangelogEntriesStillParse() {
        val parsed = parseChangelogJson(
            JSONObject().apply {
                put("changelog", JSONArray().put("First change").put("Second change"))
            }.toString(),
        )
        assertEquals(listOf("First change", "Second change"), parsed.sections.single().items)
        assertTrue(parsed.sections.single().title.isEmpty())
    }

    @Test
    fun optStringOrNullNormalizesMissingNullBlankAndLiteralNull() {
        val obj = JSONObject().apply {
            put("present", "value")
            put("jsonNull", JSONObject.NULL)
            put("blank", "  ")
            put("literalNull", "null")
        }
        assertEquals("value", obj.optStringOrNull("present"))
        assertNull(obj.optStringOrNull("jsonNull"))
        assertNull(obj.optStringOrNull("missing"))
        assertNull(obj.optStringOrNull("blank"))
        assertNull(obj.optStringOrNull("literalNull"))
    }
}
