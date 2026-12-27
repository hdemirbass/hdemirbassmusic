package com.hdemirbassmusic.music.core.changelog



import com.hdemirbassmusic.music.ui.component.sf
import com.hdemirbassmusic.music.ui.component.SymbolIcon
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import timber.log.Timber
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.ClickableText
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Error
import androidx.compose.material3.ButtonGroupDefaults
import com.hdemirbassmusic.music.ui.ios.compat.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import com.hdemirbassmusic.music.ui.ios.compat.Icon
import com.hdemirbassmusic.music.ui.ios.compat.IconButton
import com.hdemirbassmusic.music.ui.ios.compat.AppTheme
import com.hdemirbassmusic.music.ui.ios.compat.Button
import androidx.compose.material3.OutlinedCard
import com.hdemirbassmusic.music.ui.ios.compat.Scaffold
import com.hdemirbassmusic.music.ui.ios.compat.SegmentedButton
import com.hdemirbassmusic.music.ui.ios.compat.SegmentedButtonDefaults
import com.hdemirbassmusic.music.ui.ios.compat.SingleChoiceSegmentedButtonRow
import com.hdemirbassmusic.music.ui.ios.compat.Surface
import com.hdemirbassmusic.music.ui.ios.compat.Text
import com.hdemirbassmusic.music.ui.ios.compat.ToggleButton
import com.hdemirbassmusic.music.ui.ios.compat.TopAppBar
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.pullToRefresh
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import com.composables.sfsymbols.SfSymbols
import com.composables.sfsymbols.monochrome.SFChevronLeft
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.style.TextAlign
import androidx.core.content.ContextCompat
import androidx.navigation.NavController
import coil3.compose.AsyncImage
import com.hdemirbassmusic.music.BuildConfig
import com.hdemirbassmusic.music.LocalPlayerAwareWindowInsets
import com.hdemirbassmusic.music.R
import com.hdemirbassmusic.music.core.updater.UpdatePolicy
import com.hdemirbassmusic.music.core.updater.extractUrls
import com.hdemirbassmusic.music.core.updater.parseReleaseNotesMarkdown
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun ChangelogScreen(
    navController: NavController,
    scrollBehavior: TopAppBarScrollBehavior,
    versionTag: String = "v${BuildConfig.VERSION_NAME}"
) {
    val context = LocalContext.current
    var changelogSections by remember { mutableStateOf<List<ChangelogSection>>(emptyList()) }
    var updateImage by remember { mutableStateOf<String?>(null) }
    var updateDescription by remember { mutableStateOf<String?>(null) }
    var updateWarning by remember { mutableStateOf<String?>(null) }
    var isLoading by remember { mutableStateOf(true) }
    var hasError by remember { mutableStateOf(false) }
    var errorDetail by remember { mutableStateOf<String?>(null) }
    var showingCached by remember { mutableStateOf(false) }
    val coroutineScope = rememberCoroutineScope()

    var currentVersionTag by remember { mutableStateOf(versionTag) }
    var availableReleases by remember { mutableStateOf<List<ReleaseMetadata>>(
        listOf(ReleaseMetadata(versionTag, versionTag, context.getString(R.string.current), null))
    ) }
    var isFetchingOldReleases by remember { mutableStateOf(false) }

    val pullToRefreshState = rememberPullToRefreshState()
    val isRefreshing = isLoading || isFetchingOldReleases

    val scaleFraction = {
        if (isRefreshing) 1f
        else LinearOutSlowInEasing.transform(pullToRefreshState.distanceFraction).coerceIn(0f, 1f)
    }

    fun fetchChangelog(tag: String) {
        isLoading = true
        hasError = false
        errorDetail = null
        coroutineScope.launch(Dispatchers.IO) {
            try {
                // Cache housekeeping stays off the main thread (was called from LaunchedEffect).
                cleanupOldChangelogCache(context, tag)
                val cachedData = loadChangelogFromCache(context, tag)
                var parsed: CachedChangelogData? = cachedData
                var fromNetwork = false
                var firstFailure: Exception? = null
                if (parsed == null) {
                    try {
                        val json = httpGetText(
                            "https://github.com/hdemirbass/hdemirbassmusic/releases/download/$tag/changelog.json",
                            accept = "application/json",
                        )
                        parsed = parseChangelogJson(json)
                        fromNetwork = true
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (failure: Exception) {
                        firstFailure = failure
                    }
                }
                if (parsed == null) {
                    // Manual publishes carry no changelog.json asset; fall back to the release body
                    // from the GitHub releases API (also matches e.g. v2.2.0 -> v2.2.0-Shaly style tags).
                    val body = findReleaseForTag(availableReleases, tag)?.body?.takeIf { it.isNotBlank() }
                        ?: try {
                            val fetched = parseGithubReleases(
                                httpGetText(GITHUB_RELEASES_API_URL, accept = "application/vnd.github+json"),
                                DateTimeFormatter.ofPattern("MMMM d, yyyy", Locale.getDefault()),
                            )
                            withContext(Dispatchers.Main) {
                                val currentVersion = ReleaseMetadata(versionTag, versionTag, context.getString(R.string.current), null)
                                availableReleases = (listOf(currentVersion) + fetched).distinctBy { it.tagName }
                            }
                            findReleaseForTag(fetched, tag)?.body
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            null
                        }
                    if (!body.isNullOrBlank()) {
                        val sections = parseReleaseNotesMarkdown(body).map { ChangelogSection(it.title, it.items) }
                        if (sections.isNotEmpty()) {
                            parsed = CachedChangelogData(sections, null, null, null)
                            fromNetwork = true
                        }
                    }
                }
                val result = parsed
                if (result != null) {
                    if (fromNetwork) {
                        saveChangelogToCache(context, tag, result.sections, result.image, result.description, result.warning)
                    }
                    withContext(Dispatchers.Main) {
                        changelogSections = result.sections
                        updateImage = result.image
                        updateDescription = result.description
                        updateWarning = result.warning
                        isLoading = false
                        hasError = false
                        errorDetail = null
                        showingCached = cachedData != null && !fromNetwork
                    }
                } else {
                    val detail = when (val failure = firstFailure) {
                        is HttpStatusException -> if (failure.code == 404) {
                            context.getString(R.string.changelog_not_found, tag)
                        } else {
                            context.getString(R.string.changelog_http_error, failure.code, tag)
                        }
                        else -> context.getString(
                            R.string.changelog_network_error,
                            failure?.message?.takeIf { it.isNotBlank() } ?: failure?.javaClass?.simpleName ?: "network",
                        )
                    }
                    Timber.tag("ChangelogScreen").e("No changelog for $tag: ${firstFailure?.message}")
                    withContext(Dispatchers.Main) {
                        hasError = true
                        errorDetail = detail
                        isLoading = false
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                Timber.tag("ChangelogScreen").e("Error fetching changelog: ${failure.message}")
                withContext(Dispatchers.Main) {
                    hasError = true
                    errorDetail = context.getString(
                        R.string.changelog_network_error,
                        failure.message?.takeIf { it.isNotBlank() } ?: failure.javaClass.simpleName,
                    )
                    isLoading = false
                }
            }
        }
    }

    fun fetchOldReleases() {
        if (isFetchingOldReleases) return
        isFetchingOldReleases = true
        coroutineScope.launch(Dispatchers.IO) {
            try {
                val releases = parseGithubReleases(
                    httpGetText(GITHUB_RELEASES_API_URL, accept = "application/vnd.github+json"),
                    DateTimeFormatter.ofPattern("MMMM d, yyyy", Locale.getDefault()),
                )
                withContext(Dispatchers.Main) {
                    val currentVersion = ReleaseMetadata(versionTag, versionTag, context.getString(R.string.current), null)
                    availableReleases = (listOf(currentVersion) + releases).distinctBy { it.tagName }
                    isFetchingOldReleases = false
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                Timber.tag("ChangelogScreen").e("GitHub releases fetch failed: ${failure.message}")
                withContext(Dispatchers.Main) { isFetchingOldReleases = false }
            }
        }
    }

    LaunchedEffect(Unit) {
        fetchOldReleases()
    }

    LaunchedEffect(currentVersionTag) {
        fetchChangelog(currentVersionTag)
    }

    Scaffold(
        modifier = Modifier.pullToRefresh(
            state = pullToRefreshState,
            isRefreshing = isRefreshing,
            onRefresh = { fetchChangelog(currentVersionTag) }
        ),
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.changelog_title)) },
                navigationIcon = {
                    IconButton(onClick = navController::navigateUp) {
                        SymbolIcon(symbol = sf("SFChevronLeft"), contentDescription = null)
                    }
                },
                scrollBehavior = scrollBehavior
            )
        }
    ) { paddingValues ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .background(AppTheme.colorScheme.background)
                .windowInsetsPadding(LocalPlayerAwareWindowInsets.current.only(WindowInsetsSides.Bottom))
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                if (availableReleases.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            availableReleases.forEachIndexed { index, release ->
                                ToggleButton(
                                    checked = currentVersionTag == release.tagName,
                                    onCheckedChange = {
                                        if (currentVersionTag != release.tagName) {
                                            currentVersionTag = release.tagName
                                        }
                                    },
                                    shapes = when {
                                        availableReleases.size == 1 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                                        index == 0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                                        index == availableReleases.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                                        else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                                    },
                                    modifier = Modifier.semantics { role = Role.RadioButton }
                                ) {
                                    Text(
                                        text = release.tagName,
                                        style = AppTheme.typography.labelLarge
                                    )
                                }
                            }
                        }
                        if (isFetchingOldReleases) {
                            CircularProgressIndicator(
                                modifier = Modifier
                                    .padding(start = 8.dp)
                                    .size(24.dp),
                                strokeWidth = 2.dp,
                                color = AppTheme.colorScheme.primary
                            )
                        }
                    }
                }

                if (hasError && !isLoading) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            SymbolIcon(symbol = sf("exclamationmark.circle.fill"), contentDescription = null, size = 48.dp, tint = AppTheme.colorScheme.error)
                            Spacer(Modifier.height(16.dp))
                            Text(stringResource(R.string.error_loading_changelog), color = AppTheme.colorScheme.error)
                            errorDetail?.let { detail ->
                                Spacer(Modifier.height(8.dp))
                                Text(detail, style = AppTheme.typography.bodyMedium, color = AppTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center, modifier = Modifier.padding(horizontal = 24.dp))
                            }
                            Spacer(Modifier.height(16.dp))
                            Button(onClick = { fetchChangelog(currentVersionTag) }) {
                                Text(stringResource(R.string.retry_button))
                            }
                        }
                    }
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                    ) {
                        if (!isLoading || availableReleases.isNotEmpty()) {
                            Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = currentVersionTag,
                                        style = AppTheme.typography.titleLarge,
                                        fontWeight = FontWeight.Bold,
                                        color = AppTheme.colorScheme.primary
                                    )
                                    if (showingCached) {
                                        Surface(color = AppTheme.colorScheme.primaryContainer, shape = RoundedCornerShape(8.dp)) {
                                            Text(stringResource(R.string.cached), style = AppTheme.typography.labelSmall, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
                                        }
                                    }
                                }
                                
                                updateImage?.let { imageUrl ->
                                    Spacer(modifier = Modifier.height(16.dp))
                                    AsyncImage(
                                        model = imageUrl,
                                        contentDescription = null,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(12.dp)),
                                        contentScale = ContentScale.FillWidth
                                    )
                                }

                                updateDescription?.let { desc ->
                                    Spacer(Modifier.height(16.dp))
                                    Text(desc, style = AppTheme.typography.bodyLarge)
                                }

                                if (changelogSections.isNotEmpty()) {
                                    changelogSections.forEach { section ->
                                        if (section.title.isNotBlank()) {
                                            Spacer(Modifier.height(16.dp))
                                            Text(
                                                text = section.title,
                                                style = AppTheme.typography.titleMedium,
                                                fontWeight = FontWeight.Bold,
                                                color = AppTheme.colorScheme.primary
                                            )
                                            Spacer(Modifier.height(8.dp))
                                        } else {
                                            Spacer(Modifier.height(16.dp))
                                        }
                                        
                                        section.items.forEach { item ->
                                            val urls = item.extractUrls()
                                            val annotatedText = buildAnnotatedString {
                                                append(item.trim())
                                                urls.forEach { (range, url) ->
                                                    addStringAnnotation("URL", url, range.first, range.last + 1)
                                                    addStyle(SpanStyle(color = AppTheme.colorScheme.primary, textDecoration = TextDecoration.Underline), range.first, range.last + 1)
                                                }
                                            }
                                            Row(modifier = Modifier.padding(vertical = 4.dp), verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                                Box(modifier = Modifier.padding(top = 8.dp).size(6.dp).background(AppTheme.colorScheme.primary, CircleShape))
                                                ClickableText(
                                                    text = annotatedText,
                                                    onClick = { offset ->
                                                        annotatedText.getStringAnnotations("URL", offset, offset).firstOrNull()?.let {
                                                            try {
                                                                ContextCompat.startActivity(context, Intent(Intent.ACTION_VIEW, Uri.parse(it.item)), null)
                                                            } catch (_: ActivityNotFoundException) {
                                                                Toast.makeText(context, R.string.open_link_failed, Toast.LENGTH_SHORT).show()
                                                            }
                                                        }
                                                    },
                                                    style = AppTheme.typography.bodyLarge.copy(color = AppTheme.colorScheme.onSurface)
                                                )
                                            }
                                        }
                                    }
                                }

                                updateWarning?.let { warning ->
                                    Spacer(Modifier.height(24.dp))
                                    Surface(color = AppTheme.colorScheme.errorContainer.copy(alpha = 0.2f), shape = RoundedCornerShape(12.dp)) {
                                        Row(modifier = Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                            SymbolIcon(symbol = sf("exclamationmark.circle.fill"), contentDescription = null, size = 20.dp, tint = AppTheme.colorScheme.error)
                                            Text(warning, style = AppTheme.typography.bodyMedium, color = AppTheme.colorScheme.onErrorContainer)
                                        }
                                    }
                                }
                                
                                Spacer(Modifier.height(32.dp))
                            }
                        }
                    }
                }
            }

            Box(
                Modifier
                    .align(Alignment.TopCenter)
                    .graphicsLayer {
                        scaleX = scaleFraction()
                        scaleY = scaleFraction()
                    }
            ) {
                PullToRefreshDefaults.LoadingIndicator(state = pullToRefreshState, isRefreshing = isRefreshing)
            }
        }
    }
}

data class ChangelogSection(val title: String, val items: List<String>)
data class ReleaseMetadata(val tagName: String, val name: String, val date: String, val imageUrl: String?, val body: String? = null)
data class CachedChangelogData(val sections: List<ChangelogSection>, val image: String?, val description: String?, val warning: String?)

internal const val GITHUB_RELEASES_API_URL = "https://api.github.com/repos/hdemirbass/hdemirbassmusic/releases?per_page=30"

internal class HttpStatusException(val code: Int) : Exception("HTTP $code")

/** Blocking HTTP GET for the changelog flows; callers run it on Dispatchers.IO. */
internal fun httpGetText(url: String, accept: String): String {
    val connection = URL(url).openConnection() as HttpURLConnection
    connection.connectTimeout = 15_000
    connection.readTimeout = 15_000
    connection.setRequestProperty("User-Agent", "hdemirbassmusic-Changelog-App")
    connection.setRequestProperty("Accept", accept)
    try {
        if (connection.responseCode != 200) throw HttpStatusException(connection.responseCode)
        return connection.inputStream.bufferedReader().use { it.readText() }
    } finally {
        connection.disconnect()
    }
}

/** Null-safe string field: missing, JSON null and blank all become null (never the literal "null"). */
internal fun JSONObject.optStringOrNull(key: String): String? =
    if (isNull(key)) null else optString(key, "").takeIf { it.isNotBlank() && it != "null" }

/** Parses a changelog.json payload; missing/null description/image/warning stay null. */
internal fun parseChangelogJson(json: String): CachedChangelogData {
    val changelogData = JSONObject(json)
    val sections = mutableListOf<ChangelogSection>()
    val changelogArray = changelogData.optJSONArray("changelog")
    if (changelogArray != null) {
        for (i in 0 until changelogArray.length()) {
            val sectionObj = changelogArray.optJSONObject(i)
            if (sectionObj != null) {
                val title = sectionObj.optString("title", "")
                val itemsArray = sectionObj.optJSONArray("items")
                val items = mutableListOf<String>()
                if (itemsArray != null) {
                    for (j in 0 until itemsArray.length()) {
                        itemsArray.optString(j, "").takeIf { it.isNotBlank() }?.let { items += it }
                    }
                }
                if (title.isNotBlank() || items.isNotEmpty()) {
                    sections.add(ChangelogSection(title, items))
                }
            } else {
                // Older entries store each item as a string.
                val item = changelogArray.optString(i, "")
                if (item.isNotBlank()) {
                    if (sections.isEmpty() || sections[0].title.isNotBlank()) {
                        sections.add(0, ChangelogSection("", mutableListOf()))
                    }
                    (sections[0].items as MutableList<String>).add(item)
                }
            }
        }
    }
    return CachedChangelogData(
        sections = sections,
        image = changelogData.optStringOrNull("image"),
        description = changelogData.optStringOrNull("description"),
        warning = changelogData.optStringOrNull("warning"),
    )
}

/**
 * Parses the GitHub releases API array. Every `v…` non-draft release is listed — with or without a
 * changelog.json asset — because the body fallback can render the rest. One malformed entry is
 * skipped instead of aborting the whole list.
 */
internal fun parseGithubReleases(json: String, dateFormatter: DateTimeFormatter): List<ReleaseMetadata> {
    val array = JSONArray(json)
    val list = mutableListOf<ReleaseMetadata>()
    for (i in 0 until array.length()) {
        val obj = array.optJSONObject(i) ?: continue
        if (obj.optBoolean("draft")) continue
        val tagName = obj.optStringOrNull("tag_name") ?: continue
        if (!tagName.startsWith("v", ignoreCase = true)) continue
        val name = obj.optStringOrNull("name") ?: tagName
        val publishedAt = obj.optStringOrNull("published_at") ?: ""
        val formattedDate = try {
            ZonedDateTime.parse(publishedAt).format(dateFormatter)
        } catch (_: Exception) {
            publishedAt
        }
        list.add(ReleaseMetadata(tagName, name, formattedDate, null, obj.optStringOrNull("body")))
    }
    return list
}

/** Exact tag first, then the same numeric version (v2.0 -> v2.0-Shaly). */
internal fun findReleaseForTag(releases: List<ReleaseMetadata>, tag: String): ReleaseMetadata? =
    releases.firstOrNull { it.tagName.equals(tag, ignoreCase = true) }
        ?: UpdatePolicy.versionCore(tag)?.let { core ->
            releases.firstOrNull { UpdatePolicy.versionCore(it.tagName) == core }
        }

private fun cleanupOldChangelogCache(context: Context, currentVersionTag: String) {
    try {
        context.filesDir.listFiles { file -> file.name.startsWith("changelog_cache_") && file.name.endsWith(".json") }?.forEach { file ->
            if (file.name != "changelog_cache_$currentVersionTag.json") file.delete()
        }
    } catch (e: Exception) { Timber.tag("ChangelogCache").e(e, "Error cleaning up cache") }
}

private fun saveChangelogToCache(context: Context, versionTag: String, sections: List<ChangelogSection>, image: String?, description: String?, warning: String?) {
    try {
        val cacheData = JSONObject().apply {
            val sectionsArray = JSONArray()
            sections.forEach { section ->
                val sectionObj = JSONObject().apply {
                    put("title", section.title)
                    val itemsArray = JSONArray()
                    section.items.forEach { itemsArray.put(it) }
                    put("items", itemsArray)
                }
                sectionsArray.put(sectionObj)
            }
            put("sections", sectionsArray)
            put("image", image ?: "")
            put("description", description ?: "")
            put("warning", warning ?: "")
        }
        context.openFileOutput("changelog_cache_$versionTag.json", Context.MODE_PRIVATE).use { it.write(cacheData.toString().toByteArray()) }
    } catch (e: Exception) { Timber.tag("ChangelogCache").e(e, "Error saving cache") }
}

private fun loadChangelogFromCache(context: Context, versionTag: String): CachedChangelogData? {
    return try {
        val cacheFile = File(context.filesDir, "changelog_cache_$versionTag.json")
        if (!cacheFile.exists()) return null
        val cacheData = JSONObject(context.openFileInput("changelog_cache_$versionTag.json").use { it.bufferedReader().readText() })
        
        val sectionsArray = cacheData.optJSONArray("sections")
        val sections = mutableListOf<ChangelogSection>()
        if (sectionsArray != null) {
            for (i in 0 until sectionsArray.length()) {
                val sectionObj = sectionsArray.optJSONObject(i) ?: continue
                val title = sectionObj.optString("title", "")
                val itemsArray = sectionObj.optJSONArray("items")
                val items = mutableListOf<String>()
                if (itemsArray != null) {
                    for (j in 0 until itemsArray.length()) {
                        itemsArray.optString(j, "").takeIf { it.isNotBlank() }?.let { items += it }
                    }
                }
                sections.add(ChangelogSection(title, items))
            }
        }
        
        CachedChangelogData(
            sections = sections,
            image = cacheData.optStringOrNull("image"),
            description = cacheData.optStringOrNull("description"),
            warning = cacheData.optStringOrNull("warning")
        )
    } catch (e: Exception) { null }
}
