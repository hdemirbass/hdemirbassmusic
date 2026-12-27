package com.hdemirbassmusic.music.core.updater

import kotlinx.serialization.Serializable
import java.util.Locale

@Serializable
data class ChangelogSection(val title: String, val items: List<String>)

@Serializable
data class UpdateAsset(
    val name: String,
    val url: String,
    val size: Long,
    val sha256: String,
    val versionCode: Long,
    val variant: String,
    val abis: List<String>,
    val minSdk: Int,
)

@Serializable
data class UpdateRelease(
    val id: String,
    val version: String,
    val publishedAt: String,
    val description: String,
    val imageUrl: String? = null,
    val changelog: List<ChangelogSection> = emptyList(),
    val asset: UpdateAsset,
    val releaseUrl: String = "",
)

enum class UpdatePhase { IDLE, CHECKING, AVAILABLE, QUEUED, DOWNLOADING, VERIFYING, READY, INSTALLING, AWAITING_APPROVAL, INSTALLED, FAILED }

data class UpdateUiState(
    val release: UpdateRelease? = null,
    val phase: UpdatePhase = UpdatePhase.IDLE,
    val progress: Float? = null,
    val error: UpdateFailure? = null,
    val floatingVisible: Boolean = false,
    val enabled: Boolean = true,
    /** HTTP status behind [error], when the failure came from GitHub (403, 404, …). */
    val errorHttpCode: Int? = null,
    /** Last successful check, so "up to date" is only claimed after one actually ran. */
    val lastCheckedAtMillis: Long? = null,
)

enum class UpdateFailure { NETWORK, RATE_LIMIT, NOT_FOUND, METADATA, STORAGE, VERIFICATION, INCOMPATIBLE, INSTALL_BLOCKED, INSTALL_CANCELLED, INSTALL_FAILED, UNAVAILABLE }

class UpdateException(val failure: UpdateFailure, cause: Throwable? = null, val httpCode: Int? = null) : Exception(failure.name, cause)

/**
 * Splits a GitHub release-notes body into changelog sections: `#`/`##` lines start a section,
 * bullet/numbered/plain lines become items. Mirrors the notes parsing in
 * tools/publish_updater_metadata.py so a release published without updater.json still renders.
 */
fun parseReleaseNotesMarkdown(body: String?): List<ChangelogSection> {
    if (body.isNullOrBlank()) return emptyList()
    val sections = mutableListOf<ChangelogSection>()
    var title = "What’s new"
    var items = mutableListOf<String>()
    fun flush() {
        if (items.isNotEmpty() && sections.size < 8) {
            sections += ChangelogSection(title.take(100), items.take(32).map { it.take(500) })
        }
    }
    for (rawLine in body.lineSequence()) {
        val line = rawLine.trim()
        when {
            line.startsWith("#") -> {
                flush()
                title = line.trimStart('#').trim().ifBlank { "What’s new" }
                items = mutableListOf()
            }
            line.isEmpty() -> Unit
            else -> {
                val item = line.removePrefix("- ").removePrefix("* ").removePrefix("+ ")
                    .replace(Regex("^\\d+[.)] "), "")
                if (item.isNotBlank()) items += item
            }
        }
    }
    flush()
    return sections
}

object UpdatePolicy {
    const val SNOOZE_MILLIS = 24 * 60 * 60 * 1000L
    const val CHECK_INTERVAL_MILLIS = 6 * 60 * 60 * 1000L

    fun shouldPrompt(releaseId: String, dismissedId: String?, snoozedId: String?, snoozedUntil: Long, now: Long): Boolean =
        releaseId != dismissedId && (releaseId != snoozedId || now >= snoozedUntil)

    fun selectAsset(assets: List<UpdateAsset>, variant: String, abis: List<String>, sdk: Int, installedCode: Long): UpdateAsset? =
        assets.filter { it.variant == variant && it.minSdk <= sdk && it.versionCode > installedCode && it.abis.any(abis::contains) }
            .sortedWith(compareBy<UpdateAsset> { asset -> abis.indexOfFirst { it in asset.abis } }.thenBy { it.abis.size })
            .firstOrNull()

    fun validDigest(value: String): Boolean = value.matches(Regex("[a-fA-F0-9]{64}"))

    fun releaseVersionCode(version: String, nightlyRun: Int = 0): Long? {
        val clean = version.trim().lowercase(Locale.ROOT).removePrefix("v").removePrefix("b")
        if (!clean.matches(Regex("\\d+\\.\\d+\\.\\d+")) || nightlyRun !in 0..9_998) return null
        val parts = clean.split('.').map { it.toLongOrNull() ?: return null }
        return (parts[0] * 10_000 + parts[1] * 100 + parts[2]) * 10_000 + if (nightlyRun == 0) 9_999 else nightlyRun
    }

    /** Numeric `MAJOR.MINOR.PATCH` core of a tag/version label, channel suffix (`-Shaly`, …) dropped. */
    fun versionCore(version: String): String? {
        val core = version.trim().lowercase(Locale.ROOT)
            .removePrefix("v").removePrefix("b")
            .substringBefore('-').substringBefore('+').trim()
        return core.takeIf { it.matches(Regex("\\d+\\.\\d+\\.\\d+")) }
    }

    /** Gradle versionCode for a release tag such as `v2.3.0` or `v2.2.0-Shaly`; null when unparsable. */
    fun versionCodeForTag(tag: String): Long? = versionCore(tag)?.let { releaseVersionCode(it) }

    /** Numeric (not lexicographic) comparison, so 2.10.0 > 2.9.0. Null when either side is unparsable. */
    fun compareVersions(first: String, second: String): Int? {
        val a = versionCore(first)?.split('.')?.map { it.toLong() } ?: return null
        val b = versionCore(second)?.split('.')?.map { it.toLong() } ?: return null
        for (i in 0 until maxOf(a.size, b.size)) {
            val delta = (a.getOrElse(i) { 0L } - b.getOrElse(i) { 0L }).toInt()
            if (delta != 0) return delta
        }
        return 0
    }

    fun isNewerVersion(candidate: String, installed: String): Boolean =
        (compareVersions(candidate, installed) ?: Int.MIN_VALUE) > 0

    /** Flavor variant encoded in an APK file name (`…-foss.apk`, `…shalyfoss…apk`); null when absent. */
    fun inferVariant(fileName: String): String? {
        val name = fileName.lowercase(Locale.ROOT)
        return when {
            "gms" in name -> "gms"
            "foss" in name -> "foss"
            else -> null
        }
    }

    /**
     * ABIs encoded in an APK file name, mirroring the flavor filters in app/build.gradle.kts.
     * Unknown names default to every shipped ABI; ApkVerifier still rejects a mismatch visibly.
     */
    fun inferAbis(fileName: String): List<String> {
        val name = fileName.lowercase(Locale.ROOT)
        return when {
            "universal" in name -> listOf("arm64-v8a", "x86_64")
            "arm64" in name -> listOf("arm64-v8a")
            "arm32" in name || "armeabi" in name -> listOf("armeabi-v7a")
            "x86_64" in name || "x86" in name -> listOf("x86_64")
            else -> listOf("arm64-v8a", "armeabi-v7a", "x86_64")
        }
    }

    fun isTransfer(phase: UpdatePhase): Boolean = phase in setOf(UpdatePhase.QUEUED, UpdatePhase.DOWNLOADING, UpdatePhase.VERIFYING, UpdatePhase.INSTALLING, UpdatePhase.AWAITING_APPROVAL)
}
