package com.hdemirbassmusic.music.core.updater

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class GitHubReleaseSourceTest {

    private val packageName = "com.hdemirbass.musicc"
    private val download = "https://github.com/hdemirbass/hdemirbassmusic/releases/download"
    private val target = UpdateTarget(
        packageName = packageName,
        variant = "foss",
        abis = listOf("arm64-v8a", "armeabi-v7a"),
        sdk = 34,
        installedVersionCode = 200_059_999,
    )

    private data class Apk(
        val name: String,
        val variant: String = "foss",
        val abis: List<String> = listOf("arm64-v8a", "x86_64"),
        val sha256: String = "ab".repeat(32),
        val size: Long = 4_096,
    )

    /** One GitHub release plus the updater.json served for it. */
    private data class Release(
        val id: Long,
        val tag: String,
        val version: String,
        val versionCode: Long,
        val apks: List<Apk>,
        val packageName: String,
        val draft: Boolean = false,
        val prerelease: Boolean = false,
        val withManifest: Boolean = true,
        val channel: String = "stable",
        val manifestUrl: String? = null,
        val publishedApks: List<Apk> = apks,
        val assetUrl: (Apk) -> String,
        val apiDigest: (Apk) -> String? = { "sha256:${it.sha256}" },
    )

    private fun release(
        id: Long,
        version: String,
        versionCode: Long,
        apks: List<Apk> = listOf(Apk("hdemirbassmusic-universal-foss.apk"), Apk("hdemirbassmusic-universal-gms.apk", variant = "gms")),
        tag: String = "v$version",
        packageName: String = this.packageName,
        draft: Boolean = false,
        prerelease: Boolean = false,
        withManifest: Boolean = true,
        channel: String = "stable",
        manifestUrl: String? = null,
        publishedApks: List<Apk> = apks,
        assetUrl: (Apk) -> String = { "$download/$tag/${it.name}" },
        apiDigest: (Apk) -> String? = { "sha256:${it.sha256}" },
    ) = Release(id, tag, version, versionCode, apks, packageName, draft, prerelease, withManifest, channel,
        manifestUrl, publishedApks, assetUrl, apiDigest)

    private fun manifestUrlOf(release: Release) = release.manifestUrl ?: "$download/${release.tag}/updater.json"

    private fun releasesJson(vararg releases: Release): String = JSONArray().apply {
        releases.forEach { release ->
            val assets = JSONArray()
            release.publishedApks.forEach { apk ->
                assets.put(JSONObject().apply {
                    put("name", apk.name)
                    put("size", apk.size)
                    put("browser_download_url", release.assetUrl(apk))
                    release.apiDigest(apk)?.let { put("digest", it) }
                })
            }
            if (release.withManifest) {
                assets.put(JSONObject().apply {
                    put("name", "updater.json")
                    put("size", 512)
                    put("browser_download_url", manifestUrlOf(release))
                })
            }
            put(JSONObject().apply {
                put("id", release.id)
                put("tag_name", release.tag)
                put("draft", release.draft)
                put("prerelease", release.prerelease)
                put("published_at", "2026-12-01T10:00:00Z")
                put("body", "Release body")
                put("html_url", "https://github.com/hdemirbass/hdemirbassmusic/releases/tag/${release.tag}")
                put("assets", assets)
            })
        }
    }.toString()

    private fun manifestJson(release: Release): String = JSONObject().apply {
        put("schemaVersion", 1)
        put("packageName", release.packageName)
        put("version", release.version)
        put("channel", release.channel)
        put("versionCode", release.versionCode)
        put("description", "hdemirbassmusic ${release.version}")
        put("changelog", JSONArray().put(JSONObject().apply {
            put("title", "What’s new")
            put("items", JSONArray().put("Bug fixes and improvements"))
        }))
        put("assets", JSONArray().apply {
            release.apks.forEach { apk ->
                put(JSONObject().apply {
                    put("name", apk.name)
                    put("size", apk.size)
                    put("sha256", apk.sha256)
                    put("versionCode", release.versionCode)
                    put("variant", apk.variant)
                    put("abis", JSONArray(apk.abis))
                    put("minSdk", 26)
                })
            }
        })
    }.toString()

    private class Fetcher(private val manifests: Map<String, String>) : (String) -> String {
        val requested = mutableListOf<String>()
        override fun invoke(url: String): String {
            requested += url
            return manifests[url] ?: error("Unexpected fetch: $url")
        }
    }

    private fun fetcherFor(vararg releases: Release) =
        Fetcher(releases.filter { it.withManifest }.associate { manifestUrlOf(it) to manifestJson(it) })

    private fun select(vararg releases: Release, includePrerelease: Boolean = false, target: UpdateTarget = this.target) =
        GitHubReleaseSource.selectRelease(releasesJson(*releases), includePrerelease, target, fetcherFor(*releases))

    private fun assertMetadataFailure(vararg releases: Release, target: UpdateTarget = this.target) {
        val failure = assertThrows(UpdateException::class.java) { select(*releases, target = target) }
        assertEquals(UpdateFailure.METADATA, failure.failure)
    }

    @Test
    fun releasesAreReadFromThisRepository() {
        assertTrue(GitHubReleaseSource.RELEASES_URL.startsWith("https://api.github.com/repos/hdemirbass/hdemirbassmusic/releases"))
        assertTrue(GitHubReleaseSource.isTrustedUrl(GitHubReleaseSource.RELEASES_URL))
    }

    @Test
    fun shalyReleaseWithTheReleasePackageIsOffered() {
        val shalyApk = Apk("hdemirbassv2.0.7musicshalyfossrelease.apk")
        val shaly = release(
            id = 7, version = "2.0.7-Shaly", versionCode = 200_079_999, tag = "v2.0.7-shaly",
            channel = "shaly", apks = listOf(shalyApk, Apk("hdemirbassv2.0.7musicshalygmsrelease.apk", variant = "gms")),
        )

        val selected = select(shaly)!!

        assertEquals("2.0.7-Shaly", selected.version)
        assertEquals(shalyApk.name, selected.asset.name)
        assertEquals("foss", selected.asset.variant)
        assertEquals(200_079_999L, selected.asset.versionCode)
        assertEquals("7:${shalyApk.sha256}", selected.id)
        assertEquals("$download/v2.0.7-shaly/${shalyApk.name}", selected.asset.url)
        assertEquals("https://github.com/hdemirbass/hdemirbassmusic/releases/tag/v2.0.7-shaly", selected.releaseUrl)
    }

    @Test
    fun metadataForAnotherPackageIsRejected() {
        assertMetadataFailure(release(1, "2.0.7", 200_079_999, packageName = "com.hdemirbassmusic.music"))
        assertMetadataFailure(release(1, "2.0.7", 200_079_999, packageName = "com.hdemirbass.musicc.debug"))
    }

    @Test
    fun debugBuildsNeverAcceptReleaseMetadata() {
        assertMetadataFailure(
            release(1, "2.0.7", 200_079_999),
            target = target.copy(packageName = "com.hdemirbass.musicc.debug"),
        )
    }

    @Test
    fun draftsAreIgnoredAndPrereleasesNeedOptIn() {
        val stable = release(1, "2.0.6", 200_069_999)
        val draft = release(2, "2.0.9", 200_099_999, draft = true)
        val pre = release(3, "2.0.8", 200_080_042, prerelease = true)

        assertEquals("2.0.6", select(draft, pre, stable)!!.version)
        assertEquals("2.0.8", select(draft, pre, stable, includePrerelease = true)!!.version)
    }

    @Test
    fun newestVersionCodeWinsRegardlessOfApiOrder() {
        val older = release(1, "2.0.6", 200_069_999)
        val newer = release(2, "2.0.7", 200_079_999)
        assertEquals("2.0.7", select(older, newer)!!.version)
        assertEquals("2.0.7", select(newer, older)!!.version)
    }

    @Test
    fun releasesThatAreNotNewerOrNotForThisDeviceAreSkipped() {
        assertNull(select(release(1, "2.0.5", 200_059_999)))
        assertNull(select(release(1, "2.0.7", 200_079_999, apks = listOf(Apk("hdemirbassmusic-universal-gms.apk", variant = "gms")))))
        assertNull(select(release(1, "2.0.7", 200_079_999, apks = listOf(Apk("hdemirbassmusic-x86_64-foss.apk", abis = listOf("x86_64"))))))
    }

    @Test
    fun manualReleaseWithoutUpdaterMetadataIsOfferedFromApiAssets() {
        // v2.3.0 was published manually: one APK asset, no updater.json. It must still be offered,
        // built from the API digest/size and the tag-derived versionCode, without any manifest fetch.
        val bare = release(1, "2.3.0", 203_009_999, withManifest = false)
        val fetcher = fetcherFor(bare)
        val selected = GitHubReleaseSource.selectRelease(releasesJson(bare), false, target, fetcher)
        assertEquals("2.3.0", selected!!.version)
        assertEquals("hdemirbassmusic-universal-foss.apk", selected.asset.name)
        assertEquals("foss", selected.asset.variant)
        assertEquals(203_009_999L, selected.asset.versionCode)
        assertEquals("ab".repeat(32), selected.asset.sha256)
        assertTrue(fetcher.requested.isEmpty())
        // The release body becomes the changelog fallback.
        assertEquals(1, selected.changelog.size)
        assertEquals("Release body", selected.changelog[0].items.single())
    }

    @Test
    fun manualAssetNamesAndShalyTagsAreUnderstoodByTheFallback() {
        val manual = release(
            2, "2.3.0", 203_009_999, withManifest = false,
            apks = listOf(Apk("hdemirbassmusicv2.3.0arm64fossgit.apk")),
        )
        val selected = select(manual)!!
        assertEquals("hdemirbassmusicv2.3.0arm64fossgit.apk", selected.asset.name)
        assertEquals(listOf("arm64-v8a"), selected.asset.abis)

        val shaly = release(
            3, "2.2.0", 202_009_999, withManifest = false, tag = "v2.2.0-Shaly",
            apks = listOf(Apk("arm64hdemirbassmusicv2.2.0shalyfoss.apk")),
        )
        val shalySelected = select(shaly, target = target.copy(installedVersionCode = 0))!!
        assertEquals("2.2.0-Shaly", shalySelected.version)
        assertEquals(202_009_999L, shalySelected.asset.versionCode)
    }

    @Test
    fun manualReleaseNotNewerOrWithoutVariantIsSkipped() {
        // Same versionCode as installed (2.0.5): not an update.
        assertNull(select(release(1, "2.0.5", 200_059_999, withManifest = false)))
        // No foss/gms marker in the file name: variant cannot be established safely.
        assertNull(select(release(1, "2.3.0", 203_009_999, withManifest = false,
            apks = listOf(Apk("hdemirbassmusic-arm64.apk")))))
        // Nightly tags need updater.json (their run number is in the manifest), never the fallback.
        val nightly = release(1, "2.3.0", 203_009_999, withManifest = false, tag = "v2.3.0-nightly", prerelease = true)
        assertNull(select(nightly, includePrerelease = true))
    }

    @Test
    fun fallbackToleratesNullableReleaseFields() {
        val apk = Apk("hdemirbassmusic-universal-foss.apk")
        val json = JSONArray().put(JSONObject().apply {
            put("id", 9)
            put("tag_name", "v2.3.0")
            put("draft", false)
            put("prerelease", false)
            put("published_at", JSONObject.NULL)
            put("name", JSONObject.NULL)
            put("body", JSONObject.NULL)
            put("html_url", JSONObject.NULL)
            put("assets", JSONArray().put(JSONObject().apply {
                put("name", apk.name)
                put("size", apk.size)
                put("browser_download_url", "$download/v2.3.0/${apk.name}")
                put("digest", "sha256:${apk.sha256}")
            }))
        }).toString()
        val selected = GitHubReleaseSource.selectRelease(json, false, target, Fetcher(emptyMap()))!!
        assertEquals("", selected.publishedAt)
        assertEquals("", selected.description)
        assertEquals("", selected.releaseUrl)
        assertTrue(selected.changelog.isEmpty())
    }

    @Test
    fun onlyTheThreeNewestReleasesWithMetadataAreExamined() {
        val releases = arrayOf(
            release(4, "2.0.4", 200_049_999),
            release(3, "2.0.3", 200_039_999),
            release(2, "2.0.2", 200_029_999),
            release(1, "2.0.9", 200_099_999),
        )
        val fetcher = fetcherFor(*releases)
        val selected = GitHubReleaseSource.selectRelease(releasesJson(*releases), false, target.copy(installedVersionCode = 0), fetcher)
        // The fourth (older-listed) release is never fetched, even though its versionCode is higher.
        assertEquals("2.0.4", selected!!.version)
        assertEquals(3, fetcher.requested.size)
    }

    @Test
    fun untrustedManifestUrlIsRejectedBeforeFetching() {
        val evil = release(1, "2.0.7", 200_079_999, manifestUrl = "https://example.com/updater.json")
        val fetcher = Fetcher(emptyMap())
        val failure = assertThrows(UpdateException::class.java) {
            GitHubReleaseSource.selectRelease(releasesJson(evil), false, target, fetcher)
        }
        assertEquals(UpdateFailure.METADATA, failure.failure)
        assertTrue(fetcher.requested.isEmpty())
    }

    @Test
    fun untrustedAssetUrlIsRejected() {
        assertMetadataFailure(release(1, "2.0.7", 200_079_999, assetUrl = { "http://github.com/x/${it.name}" }))
        assertMetadataFailure(release(1, "2.0.7", 200_079_999, assetUrl = { "https://evil.example/${it.name}" }))
    }

    @Test
    fun checksumAndSizeMustAgreeWithTheGitHubAsset() {
        val apk = Apk("hdemirbassmusic-universal-foss.apk")
        assertMetadataFailure(release(1, "2.0.7", 200_079_999, apks = listOf(apk), apiDigest = { "sha256:" + "cd".repeat(32) }))
        assertMetadataFailure(release(1, "2.0.7", 200_079_999, apks = listOf(apk), publishedApks = listOf(apk.copy(size = 1))))
        assertMetadataFailure(release(1, "2.0.7", 200_079_999, apks = listOf(apk.copy(sha256 = "not-a-digest"))))
        assertMetadataFailure(release(1, "2.0.7", 200_079_999, apks = listOf(apk.copy(size = 0)), publishedApks = listOf(apk.copy(size = 0))))
        // A missing API digest is tolerated (older releases); the downloaded file is still hashed by ApkVerifier.
        assertEquals(apk.name, select(release(1, "2.0.7", 200_079_999, apks = listOf(apk), apiDigest = { null }))!!.asset.name)
    }

    @Test
    fun metadataAssetMissingFromTheReleaseIsRejected() {
        val apk = Apk("hdemirbassmusic-universal-foss.apk")
        assertMetadataFailure(release(1, "2.0.7", 200_079_999, apks = listOf(apk), publishedApks = emptyList()))
    }

    @Test
    fun malformedMetadataIsAMetadataFailure() {
        val broken = release(1, "2.0.7", 200_079_999)
        val failure = assertThrows(UpdateException::class.java) {
            GitHubReleaseSource.selectRelease(releasesJson(broken), false, target, Fetcher(mapOf(manifestUrlOf(broken) to "{not json")))
        }
        assertEquals(UpdateFailure.METADATA, failure.failure)
    }

    @Test
    fun trustedUrlsAreHttpsGitHubHostsOnly() {
        listOf(
            "https://api.github.com/repos/hdemirbass/hdemirbassmusic/releases",
            "https://github.com/hdemirbass/hdemirbassmusic/releases/download/v2.0.7/a.apk",
            "https://objects.githubusercontent.com/x",
            "https://release-assets.githubusercontent.com/x",
            "https://raw.githubusercontent.com/x",
            "https://github.com:443/x",
        ).forEach { assertTrue(it, GitHubReleaseSource.isTrustedUrl(it)) }
        listOf(
            "http://github.com/x",
            "https://github.com.evil.example/x",
            "https://evil.example/github.com",
            "https://user@github.com/x",
            "https://github.com:8443/x",
            "ftp://github.com/x",
            "not a url",
            "",
        ).forEach { assertFalse(it, GitHubReleaseSource.isTrustedUrl(it)) }
    }
}
