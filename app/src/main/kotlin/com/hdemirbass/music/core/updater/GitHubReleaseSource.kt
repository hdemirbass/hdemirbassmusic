package com.hdemirbassmusic.music.core.updater

import android.os.Build
import com.hdemirbassmusic.music.BuildConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URI
import java.io.ByteArrayOutputStream
import java.util.Locale

class GitHubReleaseSource {
    private var cachedBody: String? = null
    private var etag: String? = null
    private var blockedUntil = 0L

    suspend fun latest(includePrerelease: Boolean): UpdateRelease? = withContext(Dispatchers.IO) {
        if (System.currentTimeMillis() < blockedUntil) throw UpdateException(UpdateFailure.RATE_LIMIT)
        selectRelease(read(RELEASES_URL, conditional = true), includePrerelease, UpdateTarget.current()) { url -> read(url) }
    }

    private fun read(url: String, conditional: Boolean = false): String {
        require(isTrustedUrl(url))
        var current = url
        repeat(6) {
            val connection = URI(current).toURL().openConnection() as HttpURLConnection
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 15_000
            connection.readTimeout = 15_000
            connection.setRequestProperty("Accept", "application/vnd.github+json")
            connection.setRequestProperty("User-Agent", "hdemirbassmusic-Updater")
            if (conditional) etag?.let { connection.setRequestProperty("If-None-Match", it) }
            try {
                when (connection.responseCode) {
                    301, 302, 303, 307, 308 -> {
                        current = URI(current).resolve(connection.getHeaderField("Location")).toString()
                        require(isTrustedUrl(current))
                    }
                    304 -> return cachedBody ?: throw UpdateException(UpdateFailure.METADATA)
                    403, 429 -> {
                        val retry = connection.getHeaderField("Retry-After")?.toLongOrNull()?.times(1000)?.plus(System.currentTimeMillis())
                        val reset = connection.getHeaderField("X-RateLimit-Reset")?.toLongOrNull()?.times(1000)
                        blockedUntil = maxOf(retry ?: 0L, reset ?: 0L, System.currentTimeMillis() + 60_000)
                        throw UpdateException(UpdateFailure.RATE_LIMIT, httpCode = connection.responseCode)
                    }
                    404 -> throw UpdateException(UpdateFailure.NOT_FOUND, httpCode = 404)
                    200 -> {
                        val body = connection.inputStream.use { input ->
                            val output = ByteArrayOutputStream()
                            val buffer = ByteArray(8192)
                            var total = 0
                            while (true) {
                                val read = input.read(buffer)
                                if (read == -1) break
                                total += read
                                if (total > 2 * 1024 * 1024) throw UpdateException(UpdateFailure.METADATA)
                                output.write(buffer, 0, read)
                            }
                            String(output.toByteArray(), Charsets.UTF_8)
                        }
                        if (conditional) { cachedBody = body; etag = connection.getHeaderField("ETag") }
                        return body
                    }
                    else -> throw UpdateException(UpdateFailure.NETWORK, httpCode = connection.responseCode)
                }
            } finally { connection.disconnect() }
        }
        throw UpdateException(UpdateFailure.NETWORK)
    }

    companion object {
        internal const val RELEASES_URL = "https://api.github.com/repos/hdemirbass/hdemirbassmusic/releases?per_page=30"

        /**
         * Picks the newest installable release from a GitHub releases API response. Pure apart from
         * [fetch], which downloads a release's updater.json, so the selection rules are unit-tested.
         *
         * Releases published with updater.json keep the strict verified path: a present-but-invalid
         * manifest (bad schema/package/digest/size) is a METADATA failure, never silently trusted.
         * Releases published manually without updater.json (e.g. v2.3.0) fall back to the APK assets
         * on the release itself: GitHub's own asset digest/size, a tag-derived versionCode, and the
         * variant/ABI encoded in the file name. ApkVerifier still checks the downloaded APK's hash,
         * package, versionCode and signing certificate before anything is installed.
         */
        internal fun selectRelease(
            releasesJson: String,
            includePrerelease: Boolean,
            target: UpdateTarget,
            fetch: (String) -> String,
        ): UpdateRelease? {
            val releases = JSONArray(releasesJson)
            val eligible = mutableListOf<UpdateRelease>()
            var examined = 0
            for (index in 0 until releases.length()) {
                val release = releases.optJSONObject(index) ?: continue
                if (release.optBoolean("draft") || (!includePrerelease && release.optBoolean("prerelease"))) continue
                val assets = release.optJSONArray("assets") ?: continue
                val manifest = (0 until assets.length()).mapNotNull { assets.optJSONObject(it) }
                    .firstOrNull { it.optString("name").equals("updater.json", ignoreCase = true) }
                if (manifest == null) {
                    // No updater metadata was published with this release; use its APK assets directly.
                    releaseFromAssets(release, assets, target)?.let { eligible += it }
                    continue
                }
                if (examined >= 3) break
                examined++
                val manifestUrl = manifest.optString("browser_download_url")
                requireTrusted(manifestUrl)
                val metadataJson = try {
                    fetch(manifestUrl)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: UpdateException) {
                    if (failure.failure == UpdateFailure.RATE_LIMIT) throw failure
                    // Stale metadata download (404/network): fall back to this release's APK assets.
                    null
                } catch (_: Exception) {
                    null
                }
                if (metadataJson == null) {
                    releaseFromAssets(release, assets, target)?.let { eligible += it }
                    continue
                }
                try {
                    val metadata = JSONObject(metadataJson)
                    require(metadata.getInt("schemaVersion") == 1)
                    require(metadata.getString("packageName") == target.packageName)
                    val assetArray = metadata.getJSONArray("assets")
                    val candidates = (0 until assetArray.length()).map { i ->
                        val item = assetArray.getJSONObject(i)
                        val name = item.getString("name")
                        val published = (0 until assets.length()).mapNotNull { assets.optJSONObject(it) }
                            .firstOrNull { it.optString("name") == name }
                            ?: throw IllegalArgumentException("Missing asset")
                        val checksum = item.getString("sha256")
                        require(UpdatePolicy.validDigest(checksum))
                        val assetUrl = published.getString("browser_download_url")
                        require(isTrustedUrl(assetUrl))
                        val apiDigest = published.optString("digest").removePrefix("sha256:")
                        require(apiDigest.isBlank() || apiDigest.equals(checksum, ignoreCase = true))
                        val size = item.getLong("size")
                        require(size > 0 && size == published.getLong("size"))
                        UpdateAsset(name, assetUrl, size, checksum,
                            item.getLong("versionCode"), item.getString("variant"),
                            item.getJSONArray("abis").let { a -> (0 until a.length()).map(a::getString) }, item.getInt("minSdk"))
                    }
                    val selected = UpdatePolicy.selectAsset(candidates, target.variant, target.abis, target.sdk, target.installedVersionCode) ?: continue
                    val changes = metadata.optJSONArray("changelog")
                    val sections = if (changes == null) emptyList() else (0 until minOf(changes.length(), 8)).map { i ->
                        val section = changes.getJSONObject(i)
                        val items = section.getJSONArray("items")
                        ChangelogSection(section.getString("title").take(100),
                            (0 until minOf(items.length(), 32)).map { items.getString(it).take(500) })
                    }
                    val image = metadata.optString("image").takeIf { it.isNotBlank() }?.takeIf { isTrustedUrl(it) }
                    eligible += UpdateRelease(
                        "${release.getLong("id")}:${selected.sha256}", metadata.getString("version"),
                        release.optString("published_at", ""), metadata.optString("description").ifBlank { release.optString("body", "") }.take(4_000),
                        image, sections, selected, release.optString("html_url").takeIf { isTrustedUrl(it) }.orEmpty(),
                    )
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: IllegalArgumentException) {
                    throw UpdateException(UpdateFailure.METADATA)
                } catch (_: org.json.JSONException) {
                    throw UpdateException(UpdateFailure.METADATA)
                }
            }
            return eligible.maxByOrNull { it.asset.versionCode }
        }

        private fun requireTrusted(url: String) {
            if (!isTrustedUrl(url)) throw UpdateException(UpdateFailure.METADATA)
        }

        /**
         * Builds an update purely from a release's API asset list (no updater.json). Returns null
         * when the tag, variant or digest cannot be established safely — such a release is skipped,
         * exactly as a release for another device is.
         */
        internal fun releaseFromAssets(release: JSONObject, assets: JSONArray, target: UpdateTarget): UpdateRelease? {
            val tag = release.optString("tag_name", "").trim()
            if (tag.isBlank() || tag.lowercase(Locale.ROOT).contains("nightly")) return null
            val versionCode = UpdatePolicy.versionCodeForTag(tag) ?: return null
            val version = tag.removePrefix("v").removePrefix("V")
            val candidates = (0 until assets.length()).mapNotNull { i ->
                val asset = assets.optJSONObject(i) ?: return@mapNotNull null
                val name = asset.optString("name", "")
                if (!name.lowercase(Locale.ROOT).endsWith(".apk")) return@mapNotNull null
                val url = asset.optString("browser_download_url", "")
                if (!isTrustedUrl(url)) return@mapNotNull null
                val size = asset.optLong("size", 0)
                if (size <= 0) return@mapNotNull null
                val checksum = asset.optString("digest", "").removePrefix("sha256:")
                if (!UpdatePolicy.validDigest(checksum)) return@mapNotNull null
                val variant = UpdatePolicy.inferVariant(name) ?: return@mapNotNull null
                // minSdk mirrors defaultConfig in app/build.gradle.kts.
                UpdateAsset(name, url, size, checksum, versionCode, variant, UpdatePolicy.inferAbis(name), 26)
            }
            val selected = UpdatePolicy.selectAsset(candidates, target.variant, target.abis, target.sdk, target.installedVersionCode)
                ?: return null
            return UpdateRelease(
                id = "${release.optLong("id", 0)}:${selected.sha256}",
                version = version,
                publishedAt = release.optString("published_at", ""),
                description = release.optString("body", "").take(4_000),
                imageUrl = null,
                changelog = parseReleaseNotesMarkdown(release.optString("body", "")),
                asset = selected,
                releaseUrl = release.optString("html_url", "").takeIf { isTrustedUrl(it) }.orEmpty(),
            )
        }

        fun isTrustedUrl(value: String): Boolean = runCatching {
            val uri = URI(value)
            uri.scheme == "https" && uri.userInfo == null && (uri.port == -1 || uri.port == 443) &&
                uri.host in setOf("api.github.com", "github.com", "raw.githubusercontent.com", "release-assets.githubusercontent.com", "objects.githubusercontent.com")
        }.getOrDefault(false)
    }
}

/** The installed build an update must match: package, flavor variant, ABIs, SDK level and versionCode. */
internal data class UpdateTarget(
    val packageName: String,
    val variant: String,
    val abis: List<String>,
    val sdk: Int,
    val installedVersionCode: Long,
) {
    companion object {
        fun current() = UpdateTarget(
            packageName = BuildConfig.APPLICATION_ID,
            variant = if (BuildConfig.CAST_AVAILABLE) "gms" else "foss",
            abis = Build.SUPPORTED_ABIS.toList(),
            sdk = Build.VERSION.SDK_INT,
            installedVersionCode = BuildConfig.VERSION_CODE.toLong(),
        )
    }
}
