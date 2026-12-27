package com.hdemirbassmusic.music.core.updater

import com.hdemirbassmusic.music.BuildConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class UpdatePolicyTest {

    private fun asset(
        name: String,
        variant: String = "foss",
        abis: List<String> = listOf("arm64-v8a", "x86_64"),
        versionCode: Long = 200_079_999,
        minSdk: Int = 26,
    ) = UpdateAsset(
        name = name,
        url = "https://github.com/hdemirbass/hdemirbassmusic/releases/download/v2.0.7/$name",
        size = 1,
        sha256 = "a".repeat(64),
        versionCode = versionCode,
        variant = variant,
        abis = abis,
        minSdk = minSdk,
    )

    @Test
    fun releaseVersionCodeMatchesTheGradleFormula() {
        // app/build.gradle.kts: (major * 10_000 + minor * 100 + patch) * 10_000 + (9_999 | nightlyRun)
        assertEquals(200_079_999L, UpdatePolicy.releaseVersionCode("2.0.7"))
        assertEquals(200_079_999L, UpdatePolicy.releaseVersionCode("v2.0.7"))
        assertEquals(200_070_042L, UpdatePolicy.releaseVersionCode("2.0.7", nightlyRun = 42))
        assertEquals(312_150_001L, UpdatePolicy.releaseVersionCode("3.12.15", nightlyRun = 1))
    }

    @Test
    fun stableBuildsRankAboveEveryNightlyOfTheSameVersion() {
        val stable = UpdatePolicy.releaseVersionCode("2.0.7")!!
        val lastNightly = UpdatePolicy.releaseVersionCode("2.0.7", nightlyRun = 9_998)!!
        val nextPatch = UpdatePolicy.releaseVersionCode("2.0.8", nightlyRun = 1)!!
        assertTrue(stable > lastNightly)
        assertTrue(nextPatch > stable)
    }

    @Test
    fun releaseVersionCodeRejectsChannelSuffixesAndBadInput() {
        // Shaly tags (v2.0.7-shaly) must have the channel suffix stripped first, as release.yml does.
        assertNull(UpdatePolicy.releaseVersionCode("2.0.7-shaly"))
        assertNull(UpdatePolicy.releaseVersionCode("2.0.7-Shaly"))
        assertNull(UpdatePolicy.releaseVersionCode("2.0"))
        assertNull(UpdatePolicy.releaseVersionCode("2.0.x"))
        assertNull(UpdatePolicy.releaseVersionCode("2.0.7", nightlyRun = 9_999))
        assertNull(UpdatePolicy.releaseVersionCode("2.0.7", nightlyRun = -1))
    }

    @Test
    fun versionComparisonIsNumericNotLexicographic() {
        assertTrue(UpdatePolicy.compareVersions("2.2.0", "2.3.0")!! < 0)
        assertTrue(UpdatePolicy.compareVersions("v2.3.0", "2.2.0")!! > 0)
        assertTrue(UpdatePolicy.compareVersions("2.10.0", "2.9.0")!! > 0)
        assertEquals(0, UpdatePolicy.compareVersions("v2.3.0", "2.3.0"))
        assertEquals(0, UpdatePolicy.compareVersions("2.2.0-Shaly", "2.2.0"))
        assertTrue(UpdatePolicy.isNewerVersion("v2.3.0", "2.2.0"))
        assertFalse(UpdatePolicy.isNewerVersion("2.2.0", "2.2.0"))
        assertFalse(UpdatePolicy.isNewerVersion("2.9.0", "2.10.0"))
        assertNull(UpdatePolicy.compareVersions("nightly", "2.2.0"))
        assertNull(UpdatePolicy.compareVersions("2.2", "2.2.0"))
    }

    @Test
    fun versionCodeForTagHandlesPrefixesAndChannelSuffixes() {
        assertEquals(203_009_999L, UpdatePolicy.versionCodeForTag("v2.3.0"))
        assertEquals(203_009_999L, UpdatePolicy.versionCodeForTag("2.3.0"))
        assertEquals(203_009_999L, UpdatePolicy.versionCodeForTag(" V2.3.0 "))
        assertEquals(202_009_999L, UpdatePolicy.versionCodeForTag("v2.2.0-Shaly"))
        assertNull(UpdatePolicy.versionCodeForTag("v2.30-Shaly-prerelease"))
        assertNull(UpdatePolicy.versionCodeForTag("nightly"))
        assertEquals(200_079_999L, UpdatePolicy.releaseVersionCode("V2.0.7"))
    }

    @Test
    fun assetNameInferenceCoversCanonicalAndManualNames() {
        assertEquals("foss", UpdatePolicy.inferVariant("hdemirbassmusic-universal-foss.apk"))
        assertEquals("gms", UpdatePolicy.inferVariant("hdemirbassmusic-arm32-gms.apk"))
        assertEquals("foss", UpdatePolicy.inferVariant("hdemirbassmusicv2.3.0arm64fossgit.apk"))
        assertEquals("gms", UpdatePolicy.inferVariant("hdemirbassv2.0.7musicshalygmsrelease.apk"))
        assertNull(UpdatePolicy.inferVariant("hdemirbassmusic-arm64.apk"))
        assertEquals(listOf("arm64-v8a", "x86_64"), UpdatePolicy.inferAbis("hdemirbassmusic-universal-foss.apk"))
        assertEquals(listOf("arm64-v8a"), UpdatePolicy.inferAbis("hdemirbassmusicv2.3.0arm64fossgit.apk"))
        assertEquals(listOf("armeabi-v7a"), UpdatePolicy.inferAbis("hdemirbassmusic-arm32-foss.apk"))
        assertEquals(listOf("x86_64"), UpdatePolicy.inferAbis("hdemirbassmusic-x86_64-gms.apk"))
        // Unknown ABI token: assume every shipped ABI; ApkVerifier rejects a mismatch visibly.
        assertEquals(listOf("arm64-v8a", "armeabi-v7a", "x86_64"), UpdatePolicy.inferAbis("hdemirbassmusicv2.3.0shalyfossprerelease.apk"))
    }

    @Test
    fun versionAndAssetNameParsingIsTurkishLocaleSafe() {
        val previous = Locale.getDefault()
        try {
            // tr_TR lowercases "I" to dotless "ı"; UNIVERSAL must not become "unıversal".
            Locale.setDefault(Locale.forLanguageTag("tr-TR"))
            assertEquals(listOf("arm64-v8a", "x86_64"), UpdatePolicy.inferAbis("hdemirbassmusic-UNIVERSAL-FOSS.apk"))
            assertEquals("gms", UpdatePolicy.inferVariant("hdemirbassmusic-UNIVERSAL-GMS.apk"))
            assertEquals(203_009_999L, UpdatePolicy.versionCodeForTag("V2.3.0"))
            assertTrue(UpdatePolicy.isNewerVersion("v2.3.0", "2.2.0"))
        } finally {
            Locale.setDefault(previous)
        }
    }

    @Test
    fun releaseNotesMarkdownBecomesChangelogSections() {
        val sections = parseReleaseNotesMarkdown(
            """
            ## What's New

            - **Smoother navigation:** Improved fluidity.
            1. Replay fix
            Plain line

            ## Fixes
            - Reliable favorites
            """.trimIndent(),
        )
        assertEquals(2, sections.size)
        assertEquals("What's New", sections[0].title)
        assertEquals(listOf("**Smoother navigation:** Improved fluidity.", "Replay fix", "Plain line"), sections[0].items)
        assertEquals("Fixes", sections[1].title)
        assertEquals(listOf("Reliable favorites"), sections[1].items)
        assertTrue(parseReleaseNotesMarkdown("").isEmpty())
        assertTrue(parseReleaseNotesMarkdown(null).isEmpty())
    }

    @Test
    fun buildConfigVersionCodeIsDerivedFromVersionName() {
        // Guards the contract between app/build.gradle.kts, the updater and publish_updater_metadata.py.
        assertEquals(
            BuildConfig.VERSION_CODE.toLong(),
            UpdatePolicy.releaseVersionCode(BuildConfig.VERSION_NAME, BuildConfig.NIGHTLY_RUN),
        )
    }

    @Test
    fun selectAssetFiltersByVariantSdkAbiAndVersion() {
        val foss = asset("foss.apk")
        val gms = asset("gms.apk", variant = "gms")
        val newSdk = asset("sdk.apk", minSdk = 99)
        val old = asset("old.apk", versionCode = 200_059_999)
        val candidates = listOf(gms, newSdk, old, foss)

        assertEquals(foss, UpdatePolicy.selectAsset(candidates, "foss", listOf("arm64-v8a"), 34, 200_059_999))
        assertEquals(gms, UpdatePolicy.selectAsset(candidates, "gms", listOf("arm64-v8a"), 34, 200_059_999))
        assertNull(UpdatePolicy.selectAsset(candidates, "foss", listOf("arm64-v8a"), 34, 200_079_999))
        assertNull(UpdatePolicy.selectAsset(candidates, "foss", listOf("armeabi-v7a"), 34, 0))
    }

    @Test
    fun selectAssetPrefersThePrimaryAbiAndTheNarrowestApk() {
        val universal = asset("universal.apk", abis = listOf("arm64-v8a", "x86_64"))
        val arm64 = asset("arm64.apk", abis = listOf("arm64-v8a"))
        val arm32 = asset("arm32.apk", abis = listOf("armeabi-v7a"))
        val all = listOf(universal, arm32, arm64)

        assertEquals(arm64, UpdatePolicy.selectAsset(all, "foss", listOf("arm64-v8a", "armeabi-v7a"), 34, 0))
        assertEquals(arm32, UpdatePolicy.selectAsset(all, "foss", listOf("armeabi-v7a"), 34, 0))
        assertEquals(universal, UpdatePolicy.selectAsset(listOf(universal, arm32), "foss", listOf("x86_64"), 34, 0))
    }

    @Test
    fun validDigestAcceptsOnlySha256Hex() {
        assertTrue(UpdatePolicy.validDigest("0123456789abcdef".repeat(4)))
        assertTrue(UpdatePolicy.validDigest("0123456789ABCDEF".repeat(4)))
        assertFalse(UpdatePolicy.validDigest("a".repeat(63)))
        assertFalse(UpdatePolicy.validDigest("a".repeat(65)))
        assertFalse(UpdatePolicy.validDigest("g".repeat(64)))
        assertFalse(UpdatePolicy.validDigest("sha256:" + "a".repeat(64)))
        assertFalse(UpdatePolicy.validDigest(""))
    }

    @Test
    fun shouldPromptHonoursDismissAndSnooze() {
        val now = 1_000_000L
        assertTrue(UpdatePolicy.shouldPrompt("r2", dismissedId = null, snoozedId = null, snoozedUntil = 0, now = now))
        assertFalse(UpdatePolicy.shouldPrompt("r2", dismissedId = "r2", snoozedId = null, snoozedUntil = 0, now = now))
        assertTrue(UpdatePolicy.shouldPrompt("r3", dismissedId = "r2", snoozedId = null, snoozedUntil = 0, now = now))
        assertFalse(UpdatePolicy.shouldPrompt("r2", dismissedId = null, snoozedId = "r2", snoozedUntil = now + 1, now = now))
        assertTrue(UpdatePolicy.shouldPrompt("r2", dismissedId = null, snoozedId = "r2", snoozedUntil = now, now = now))
        assertTrue(UpdatePolicy.shouldPrompt("r3", dismissedId = null, snoozedId = "r2", snoozedUntil = now + 1, now = now))
    }

    @Test
    fun onlyInFlightPhasesCountAsTransfers() {
        val transfers = setOf(
            UpdatePhase.QUEUED, UpdatePhase.DOWNLOADING, UpdatePhase.VERIFYING,
            UpdatePhase.INSTALLING, UpdatePhase.AWAITING_APPROVAL,
        )
        UpdatePhase.entries.forEach { phase ->
            assertEquals(phase.name, phase in transfers, UpdatePolicy.isTransfer(phase))
        }
    }
}
