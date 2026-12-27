package com.hdemirbassmusic.music.core.commitscreen

import com.hdemirbassmusic.music.ui.component.sf
import com.hdemirbassmusic.music.ui.component.SymbolIcon
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import timber.log.Timber
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Error
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import com.hdemirbassmusic.music.ui.ios.compat.HorizontalDivider
import com.hdemirbassmusic.music.ui.ios.compat.Icon
import com.hdemirbassmusic.music.ui.ios.compat.IconButton
import com.hdemirbassmusic.music.ui.ios.compat.AppTheme
import com.hdemirbassmusic.music.ui.ios.compat.Button
import com.hdemirbassmusic.music.ui.ios.compat.Scaffold
import com.hdemirbassmusic.music.ui.ios.compat.Surface
import com.hdemirbassmusic.music.ui.ios.compat.Text
import com.hdemirbassmusic.music.ui.ios.compat.TopAppBar
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.pullToRefresh
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import com.composables.sfsymbols.SfSymbols
import com.composables.sfsymbols.monochrome.SFChevronLeft
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.navigation.NavController
import coil3.compose.AsyncImage
import com.hdemirbassmusic.music.LocalPlayerAwareWindowInsets
import com.hdemirbassmusic.music.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

data class CommitData(
    val sha: String,
    val message: String,
    val authorName: String,
    val authorAvatarUrl: String?,
    val authorLogin: String?,
    val date: String,
    val htmlUrl: String
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun CommitScreen(
    navController: NavController,
    scrollBehavior: TopAppBarScrollBehavior
) {
    val context = LocalContext.current
    var commits by remember { mutableStateOf<List<CommitData>>(emptyList()) }
    var isLoading by remember { mutableStateOf(true) }
    var hasError by remember { mutableStateOf(false) }
    var errorDetail by remember { mutableStateOf<String?>(null) }
    val coroutineScope = rememberCoroutineScope()

    val pullToRefreshState = rememberPullToRefreshState()

    val scaleFraction = {
        if (isLoading) 1f
        else LinearOutSlowInEasing.transform(pullToRefreshState.distanceFraction).coerceIn(0f, 1f)
    }

    fun fetchCommits() {
        isLoading = true
        hasError = false
        errorDetail = null
        coroutineScope.launch(Dispatchers.IO) {
            try {
                // The repository's default branch is master (see ls-remote HEAD).
                val connection = URL("https://api.github.com/repos/hdemirbass/hdemirbassmusic/commits?branch=master&per_page=50")
                    .openConnection() as HttpURLConnection
                connection.connectTimeout = 15_000
                connection.readTimeout = 15_000
                connection.setRequestProperty("User-Agent", "hdemirbassmusic-Commits-App")
                connection.setRequestProperty("Accept", "application/vnd.github+json")
                val json = try {
                    if (connection.responseCode != 200) throw HttpStatusException(connection.responseCode)
                    connection.inputStream.bufferedReader().use { it.readText() }
                } finally {
                    connection.disconnect()
                }
                val array = JSONArray(json)
                val outputFormatter = DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.getDefault())

                val list = mutableListOf<CommitData>()
                for (i in 0 until array.length()) {
                    // One malformed entry is skipped instead of failing the whole list.
                    val obj = array.optJSONObject(i) ?: continue
                    val sha = obj.optStringOrNull("sha") ?: continue
                    val htmlUrl = obj.optStringOrNull("html_url") ?: continue
                    val commitObj = obj.optJSONObject("commit") ?: continue
                    val fullMessage = commitObj.optStringOrNull("message") ?: continue
                    // Take only the first line (subject) of the commit message
                    val message = fullMessage.lines().firstOrNull { it.isNotBlank() } ?: fullMessage

                    val authorObj = commitObj.optJSONObject("author")
                    val authorName = authorObj?.optStringOrNull("name") ?: "Unknown"
                    val rawDate = authorObj?.optStringOrNull("date") ?: ""
                    val formattedDate = try {
                        ZonedDateTime.parse(rawDate).format(outputFormatter)
                    } catch (_: Exception) { rawDate }

                    // GitHub user info (null for non-GitHub accounts / deleted users)
                    val githubAuthor = obj.optJSONObject("author")
                    val authorLogin = githubAuthor?.optStringOrNull("login")
                    val authorAvatarUrl = githubAuthor?.optStringOrNull("avatar_url")

                    list.add(CommitData(sha, message, authorName, authorAvatarUrl, authorLogin, formattedDate, htmlUrl))
                }

                withContext(Dispatchers.Main) {
                    commits = list
                    isLoading = false
                    hasError = false
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: HttpStatusException) {
                Timber.tag("CommitScreen").e("HTTP ${failure.code} fetching commits")
                withContext(Dispatchers.Main) {
                    hasError = true
                    errorDetail = context.getString(R.string.changelog_http_error, failure.code, "commits")
                    isLoading = false
                }
            } catch (failure: Exception) {
                Timber.tag("CommitScreen").e("Error fetching commits: ${failure.message}")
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

    LaunchedEffect(Unit) {
        fetchCommits()
    }

    Scaffold(
        modifier = Modifier.pullToRefresh(
            state = pullToRefreshState,
            isRefreshing = isLoading,
            onRefresh = { fetchCommits() }
        ),
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = stringResource(R.string.commits_title),
                            style = AppTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold
                        )
                    }
                },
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
            when {
                hasError && !isLoading -> {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            SymbolIcon(symbol = sf("exclamationmark.circle.fill"), contentDescription = null, size = 48.dp, tint = AppTheme.colorScheme.error)
                            Spacer(Modifier.height(16.dp))
                            Text(
                                text = stringResource(R.string.error_loading_commits),
                                color = AppTheme.colorScheme.error
                            )
                            errorDetail?.let { detail ->
                                Spacer(Modifier.height(8.dp))
                                Text(
                                    text = detail,
                                    style = AppTheme.typography.bodyMedium,
                                    color = AppTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(horizontal = 24.dp)
                                )
                            }
                            Spacer(Modifier.height(16.dp))
                            Button(onClick = { fetchCommits() }) {
                                Text(stringResource(R.string.retry_button))
                            }
                        }
                    }
                }

                commits.isNotEmpty() -> {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                    ) {
                        commits.forEachIndexed { index, commit ->
                            CommitItem(
                                commit = commit,
                                onClick = {
                                    try {
                                        ContextCompat.startActivity(
                                            context,
                                            Intent(Intent.ACTION_VIEW, Uri.parse(commit.htmlUrl)),
                                            null
                                        )
                                    } catch (_: ActivityNotFoundException) {
                                        Toast.makeText(context, R.string.open_link_failed, Toast.LENGTH_SHORT).show()
                                    }
                                }
                            )
                            if (index < commits.lastIndex) {
                                HorizontalDivider(
                                    modifier = Modifier.padding(start = 72.dp),
                                    color = AppTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                                )
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                    }
                }
            }

            // Pull-to-refresh indicator
            Box(
                Modifier
                    .align(Alignment.TopCenter)
                    .graphicsLayer {
                        scaleX = scaleFraction()
                        scaleY = scaleFraction()
                    }
            ) {
                PullToRefreshDefaults.LoadingIndicator(state = pullToRefreshState, isRefreshing = isLoading)
            }
        }
    }
}

internal class HttpStatusException(val code: Int) : Exception("HTTP $code")

/** Null-safe string field: missing, JSON null and blank all become null. */
internal fun JSONObject.optStringOrNull(key: String): String? =
    if (isNull(key)) null else optString(key, "").takeIf { it.isNotBlank() && it != "null" }
