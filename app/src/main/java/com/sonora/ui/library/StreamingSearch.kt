package com.sonora.ui.library

import android.annotation.SuppressLint
import android.webkit.*
import android.content.Context
import android.content.Intent
import androidx.browser.customtabs.CustomTabsClient
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.core.net.toUri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.sonora.addon.AddonSong
import com.sonora.player.AddonSearchUiState
import com.sonora.player.YtmSearchUiState
import com.sonora.ui.Symbol
import com.sonora.ui.SymbolButton
import com.sonora.ui.time
import com.sonora.ytm.YtmSong
import java.net.URLEncoder

internal enum class StreamingSite(val title: String, val host: String) {
    Youtube("YouTube Music", "music.youtube.com"),
    Spotify("Spotify", "open.spotify.com"),
    Qobuz("Qobuz", "widget.qobuz.com");

    fun accountPage(input: String): String = destination(input).replace("/embed/track/", "/track/")

    fun signInPage(): String = when (this) {
        Youtube -> "https://accounts.google.com/ServiceLogin?service=youtube&continue=https%3A%2F%2Fmusic.youtube.com%2F"
        Spotify -> "https://accounts.spotify.com/login?continue=https%3A%2F%2Fopen.spotify.com%2F"
        Qobuz -> "https://play.qobuz.com/"
    }

    fun destination(input: String): String {
        val query = input.trim()
        val term = URLEncoder.encode(query, "UTF-8").replace("+", "%20")
        val path = when (this) {
            Youtube -> {
                val video = Regex("https://(?:(?:music[.]|www[.])?youtube[.]com/watch[?]v=|youtu[.]be/)([a-zA-Z0-9_-]{11})(?:[?&].*)?").matchEntire(query)
                if (video != null) "/watch?v=" + video.groupValues[1] else "/search?q=$term"
            }
            Spotify -> {
                val track = Regex("https://open[.]spotify[.]com/track/([A-Za-z0-9]{22})(?:[?].*)?").matchEntire(query)
                if (track != null) "/embed/track/" + track.groupValues[1] else "/search/$term"
            }
            Qobuz -> {
                val match = Regex("https://(?:open|play|widget)[.]qobuz[.]com/(album|track|playlist)/([A-Za-z0-9]+)(?:[?].*)?").matchEntire(query)
                requireNotNull(match) { "Paste a Qobuz album, track or playlist link" }
                "/" + match.groupValues[1] + "/" + match.groupValues[2]
            }
        }
        return "https://$host" + if (query.isEmpty()) "/" else path
    }
}

internal const val YOUTUBE_MUSIC = "com.google.android.apps.youtube.music"

internal fun openMusicTab(context: Context, site: StreamingSite, query: String? = null): String? {
    if (site == StreamingSite.Youtube) {
        val intent = if (query.isNullOrBlank()) context.packageManager.getLaunchIntentForPackage(YOUTUBE_MUSIC)
            else Intent(Intent.ACTION_VIEW, site.destination(query).toUri()).setPackage(YOUTUBE_MUSIC)
        if (intent != null && runCatching { context.startActivity(intent) }.isSuccess) return null
    }
    val browser = CustomTabsClient.getPackageName(context, emptyList())
        ?: return "A browser supporting Custom Tabs is required."
    val tab = CustomTabsIntent.Builder().setColorScheme(CustomTabsIntent.COLOR_SCHEME_DARK)
        .setShowTitle(true).build()
    tab.intent.setPackage(browser)
    return try {
        tab.launchUrl(context, (if (query == null) site.signInPage() else site.accountPage(query)).toUri())
        null
    } catch (_: android.content.ActivityNotFoundException) {
        "Browser unavailable. Try the guest player."
    }
}

@Composable
internal fun StreamingSearch(
    query: String,
    pauseLocal: () -> Unit,
    ytmState: YtmSearchUiState = YtmSearchUiState(),
    onPlayYtmSong: (YtmSong) -> Unit = {},
    addonState: AddonSearchUiState = AddonSearchUiState(),
    onPlayAddonSong: (AddonSong) -> Unit = {},
) {
    val context = LocalContext.current
    var guest by rememberSaveable { mutableStateOf(false) }
    var selection by remember { mutableStateOf<Pair<StreamingSite, String>?>(null) }
    var hint by remember(query, guest) { mutableStateOf<String?>(null) }
    Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("Streaming", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
        TextButton({ guest = !guest }) { Text(if (guest) "Use provider account" else "Use guest player") }
    }
    LazyRow(contentPadding = PaddingValues(horizontal = 24.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(StreamingSite.entries) { provider ->
            FilledTonalButton({
                try {
                    // YouTube Music always opens in-app: the WebView player
                    // here, and native signed-in results in the preview
                    // below. It never hands off to the external YT Music app.
                    if (guest || provider == StreamingSite.Qobuz || provider == StreamingSite.Youtube) {
                        selection = provider to provider.destination(query)
                        hint = null
                    } else hint = openMusicTab(context, provider, query)
                    if (hint == null) pauseLocal()
                } catch (e: IllegalArgumentException) {
                    hint = e.message
                }
            }, colors = ButtonDefaults.filledTonalButtonColors(containerColor = MaterialTheme.colorScheme.surfaceVariant,
                contentColor = MaterialTheme.colorScheme.onSurface)) { Text(provider.title) }
        }
    }
    hint?.let { Text(it, Modifier.padding(horizontal = 24.dp), style = MaterialTheme.typography.bodySmall) }
    // Catalogue results from the signed-in (or guest) YouTube Music search,
    // driven by the same query as the library search above. Tapping a row
    // plays it in SONORA's own player; the web player buttons stay as the
    // full-browse fallback. Preview only — the rest of the page is the
    // local results list.
    if (query.isNotBlank()) {
        Text("YouTube Music", Modifier.padding(horizontal = 24.dp, vertical = 6.dp), style = MaterialTheme.typography.titleMedium)
        when {
            ytmState.loading -> LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 24.dp))
            ytmState.error != null -> Text(ytmState.error, Modifier.padding(horizontal = 24.dp), style = MaterialTheme.typography.bodySmall)
            ytmState.songs.isNotEmpty() -> Column(Modifier.padding(horizontal = 24.dp)) {
                ytmState.songs.take(6).forEach { song ->
                    val track = song.toTrack()
                    Row(
                        Modifier.fillMaxWidth().clickable { pauseLocal(); onPlayYtmSong(song) }.padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CompactCover(track, false)
                        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                            Text(song.title, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                            Text(
                                song.artist + if (song.isVideo) " · Video" else "",
                                maxLines = 1,
                                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        SourcePill("YTM")
                        if (song.durationMs > 0) {
                            Spacer(Modifier.width(6.dp))
                            Text(time(song.durationMs), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
    // Addon catalogue results (FLAC/AAC from user-configured addon servers),
    // under the same query. Tapping a row plays it in SONORA's engine.
    if (query.isNotBlank() && (addonState.loading || addonState.songs.isNotEmpty() || addonState.error != null)) {
        Text("Addons", Modifier.padding(horizontal = 24.dp, vertical = 6.dp), style = MaterialTheme.typography.titleMedium)
        when {
            addonState.loading -> LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 24.dp))
            addonState.error != null -> Text(addonState.error, Modifier.padding(horizontal = 24.dp), style = MaterialTheme.typography.bodySmall)
            else -> Column(Modifier.padding(horizontal = 24.dp)) {
                addonState.songs.take(6).forEach { song ->
                    Row(
                        Modifier.fillMaxWidth().clickable { pauseLocal(); onPlayAddonSong(song) }.padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CompactCover(song.toTrack(), false)
                        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                            Text(song.title, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                            Text(
                                song.artist + " · " + song.formatLabel,
                                maxLines = 1,
                                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        SourcePill("ADDON")
                        if (song.durationMs > 0) {
                            Spacer(Modifier.width(6.dp))
                            Text(time(song.durationMs), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
    selection?.let { (site, url) -> ProviderPlayer(site, url) { selection = null } }
}

@SuppressLint("SetJavaScriptEnabled") // Provider players require JS. No native bridge or file access.
@Composable
private fun ProviderPlayer(site: StreamingSite, destination: String, close: () -> Unit) {
    var player by remember { mutableStateOf<WebView?>(null) }
    var failed by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(true) }
    fun back() { player?.takeIf { it.canGoBack() }?.goBack() ?: close() }
    Dialog(::back, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Column(Modifier.fillMaxSize().background(Color.Black).safeDrawingPadding().padding(top = 10.dp)) {
            CompositionLocalProvider(LocalContentColor provides Color.White) {
            Row(Modifier.fillMaxWidth().height(48.dp), verticalAlignment = Alignment.CenterVertically) {
                SymbolButton(Symbol.Back, "Go back", ::back)
                Text(site.title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                SymbolButton(Symbol.Refresh, "Reload player", { player?.reload() })
                SymbolButton(Symbol.Close, "Close web player", close)
            }
            }
            if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (failed) Text("Could not load this page. Check your connection or retry.", Modifier.padding(12.dp), color = Color.White)
            AndroidView(modifier = Modifier.fillMaxWidth().weight(1f), factory = { context ->
                WebView(context).apply {
                    settings.allowFileAccess = false
                    settings.allowContentAccess = false
                    if (site == StreamingSite.Qobuz) {
                        settings.useWideViewPort = true
                        settings.loadWithOverviewMode = true
                    }
                    settings.domStorageEnabled = true
                    settings.javaScriptEnabled = true
                    settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                    webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                            val url = request.url
                            return url.scheme != "https" || request.isForMainFrame && url.host != site.host
                        }
                        override fun onPageStarted(view: WebView, url: String, favicon: android.graphics.Bitmap?) {
                            loading = true
                            failed = false
                        }
                        override fun onPageFinished(view: WebView, url: String) { loading = false }
                        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                            if (request.isForMainFrame) failed = true
                        }
                    }
                    player = this
                    loadUrl(destination)
                }
            }, onRelease = { it.stopLoading(); it.destroy(); player = null })
        }
    }
}
