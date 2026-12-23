@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package pl.wrzuta

import android.app.PictureInPictureParams
import android.content.ComponentName
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.VerticalPager
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.ThumbUp
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import java.net.URI

class MainActivity : ComponentActivity() {
    private val model by viewModels<WrzutaModel>()
    private var controller by mutableStateOf<MediaController?>(null)
    private var pip by mutableStateOf(false)
    private var notice by mutableIntStateOf(0)
    private var backgroundAudio = false
    private var mirrorNoticed = false
    private lateinit var connection: ListenableFuture<MediaController>

    // In-app language choice (Settings); empty means follow the system or Android's per-app language.
    override fun attachBaseContext(base: android.content.Context) {
        val tag = base.getSharedPreferences("display", 0).getString("language", "").orEmpty()
        if (tag.isEmpty()) {
            java.util.Locale.setDefault(base.resources.configuration.locales[0])
            super.attachBaseContext(base)
            return
        }
        val locale = java.util.Locale.forLanguageTag(tag)
        java.util.Locale.setDefault(locale)
        val config = Configuration(base.resources.configuration).apply { setLocale(locale) }
        super.attachBaseContext(base.createConfigurationContext(config))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        model.syncLanguage(resources.configuration.locales[0].language)
        enableEdgeToEdge()
        pip = isInPictureInPictureMode
        connection = MediaController.Builder(
            this, SessionToken(this, ComponentName(this, PlaybackService::class.java))
        ).buildAsync()
        connection.addListener({
            try {
                controller = connection.get()
            } catch (_: Exception) {
                notice = R.string.player_unavailable
            }
        }, androidx.core.content.ContextCompat.getMainExecutor(this))
        setContent { App() }
    }

    override fun onDestroy() {
        MediaController.releaseFuture(connection)
        super.onDestroy()
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        pip = isInPictureInPictureMode
    }

    override fun onResume() {
        super.onResume()
        backgroundAudio = false
        // Back in the app after a while: show what is new, like YouTube's home does.
        model.refreshHomeIfStale()
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        // Leaving the app while a video plays: picture-in-picture where the phone allows it, otherwise the
        // sound simply continues, without a message the user did not ask for.
        if (!backgroundAudio && controller?.isPlaying == true) openPip(quiet = true)
    }

    /** Why a YouTube video cannot be opened, in the user's language; upcoming streams say when they start. */
    private fun failureText(error: Throwable): String {
        val message = error.message.orEmpty()
        if ("LIVE_STREAM_OFFLINE" in message || "will begin" in message || "Premieres" in message) {
            val match = Regex("""(?:begin|Premieres) in (\d+) (minute|hour|day|week)""", RegexOption.IGNORE_CASE).find(message)
            val count = match?.groupValues?.get(1)?.toIntOrNull()
            val unit = when (match?.groupValues?.get(2)?.lowercase()) {
                "minute" -> R.plurals.minutes
                "hour" -> R.plurals.hours
                "day" -> R.plurals.days
                "week" -> R.plurals.weeks
                else -> null
            }
            return if (count != null && unit != null)
                getString(R.string.error_upcoming_in, resources.getQuantityString(unit, count, count))
            else getString(R.string.error_upcoming)
        }
        if ("UNPLAYABLE" in message) return getString(R.string.error_unplayable)
        return getString(failureMessage(error))
    }

    private fun openExternally(url: String) {
        runCatching { startActivity(Intent(Intent.ACTION_VIEW, url.toUri())) }
            .onFailure { notice = R.string.player_unavailable }
    }

    private fun openPip(quiet: Boolean = false) {
        val entered = packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE) &&
            runCatching { enterPictureInPictureMode(PictureInPictureParams.Builder().build()) }.getOrDefault(false)
        if (!entered && !quiet) notice = R.string.pip_unavailable
    }

    private fun immersive(enabled: Boolean) {
        with(WindowCompat.getInsetsController(window, window.decorView)) {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            if (enabled) hide(WindowInsetsCompat.Type.systemBars())
            else show(WindowInsetsCompat.Type.systemBars())
        }
        if (enabled) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    private fun play(video: Video, source: PlaybackSource, player: Player, position: Long = 0L) {
        val localized = video.copy(title = source.details.title.ifBlank { video.title })
        val item = MediaItem.Builder()
            .setUri(source.url)
            .setMediaId(video.url)
            .setMediaMetadata(
                MediaMetadata.Builder().setTitle(localized.title).setArtist(video.channel)
                    .setArtworkUri(video.image.takeIf(String::isNotBlank)?.toUri())
                    .setExtras(source.audioUrl?.let { Bundle().apply { putString(SEPARATE_AUDIO_URL, it) } })
                    .build()
            )
        when (source.kind) {
            MediaKind.HLS -> item.setMimeType(MimeTypes.APPLICATION_M3U8)
            MediaKind.DASH -> item.setMimeType(MimeTypes.APPLICATION_MPD)
            MediaKind.PROGRESSIVE -> Unit
        }
        val subtitles = source.captions.map { caption ->
            MediaItem.SubtitleConfiguration.Builder(caption.url.toUri())
                .setMimeType(MimeTypes.TEXT_VTT)
                .setLanguage(caption.language.takeIf(String::isNotBlank))
                .setLabel(caption.language.takeIf(String::isNotBlank)?.let { tag ->
                    val locale = java.util.Locale.forLanguageTag(tag)
                    val name = locale.getDisplayName(locale).replaceFirstChar { it.titlecase(locale) }
                    if (caption.auto) "$name (${getString(R.string.auto_generated)})" else name
                })
                .setSelectionFlags(if (caption.language.isBlank()) androidx.media3.common.C.SELECTION_FLAG_DEFAULT else 0)
                .build()
        }
        item.setSubtitleConfigurations(subtitles)
        // A caption file added to a direct link is meant to be shown; YouTube captions start off.
        if (source.captions.any { it.language.isBlank() }) player.trackSelectionParameters =
            player.trackSelectionParameters.buildUpon().setTrackTypeDisabled(androidx.media3.common.C.TRACK_TYPE_TEXT, false).build()
        player.setMediaItem(item.build(), position)
        player.prepare()
        player.play()
        model.nowPlaying.value = localized
        model.watched(localized)
    }

    private fun directSource(video: Video): PlaybackSource {
        val uri = if (video.url == Catalog.sample.url) {
            "android.resource://$packageName/${R.raw.bunny_trailer}"
        } else video.url
        return PlaybackSource(
            uri, mediaKind(video.url) ?: error("Invalid media URL"),
            captions = listOfNotNull(video.captionUrl.takeIf(String::isNotBlank)?.let { StreamCaption(it, "") })
        )
    }

    private fun playInBackground() {
        controller?.play()
        backgroundAudio = true
        moveTaskToBack(true)
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun App() {
        val theme by model.theme.collectAsStateWithLifecycle()
        val dark = when (theme) {
            1 -> false
            2, 3 -> true
            else -> androidx.compose.foundation.isSystemInDarkTheme()
        }
        val options by model.options.collectAsStateWithLifecycle()
        val available = Tab.entries.filterNot { it.name in options.hidden }
        val base = if (dark) wrzutaDarkScheme() else wrzutaLightScheme()
        val accent = listOf(base.primary, Color(0xFF427AE4), Color(0xFF9862DB), Color(0xFFD85842))[options.accent]
        val tinted = base.copy(primary = accent, secondary = accent)
        val scheme = if (theme == 3) tinted.copy(surfaceContainer = Color.Black,
            surfaceContainerLow = Color.Black, surfaceContainerHigh = Color.Black,
            surfaceContainerHighest = Color.Black, surfaceVariant = Color.Black) else tinted
        SideEffect {
            val systemBars = WindowCompat.getInsetsController(window, window.decorView)
            systemBars.isAppearanceLightStatusBars = !dark
            systemBars.isAppearanceLightNavigationBars = !dark
        }
        androidx.compose.runtime.CompositionLocalProvider(LocalOptions provides options) {
        MaterialTheme(colorScheme = scheme) {
            val player = controller
            val playback = rememberPlayback(player)
            val startTab by model.startTab.collectAsStateWithLifecycle()
            var tab by rememberSaveableValue(available.firstOrNull { it.name == model.startTab.value }?.name ?: Tab.HOME.name)
            val current = if (tab == Tab.SEARCH.name) Tab.SEARCH else available.firstOrNull { it.name == tab } ?: Tab.HOME
            LaunchedEffect(options.hidden) {
                if (tab in options.hidden) tab = Tab.HOME.name
                if ("SHORTS" in options.hidden && model.shortsSession.value != null) closeShorts()
            }
            var fullscreen by rememberSaveableValue(false)
            var linkDialog by rememberSaveableValue(false)
            var settings by rememberSaveableValue(false)
            var libraryHistory by rememberSaveableValue(false)
            var channelUrl by rememberSaveableValue("")
            var channelName by rememberSaveableValue("")
            var channelAvatar by rememberSaveableValue("")
            var seeAll by rememberSaveableValue("")
            var shortLoaded by remember { mutableStateOf(false) }
            var shortsEntry by remember { mutableIntStateOf(0) }
            var preferredQuality by rememberSaveableValue("")
            val selected by model.selection.collectAsStateWithLifecycle()
            val rawDetails by model.details.collectAsStateWithLifecycle()
            val details = remember(rawDetails, options) {
                rawDetails?.let { it.copy(related = it.related.filter(options::allows)) }
            }
            val autoplay by model.autoplay.collectAsStateWithLifecycle()
            var retry by remember(selected?.url) { mutableIntStateOf(0) }
            var seekOnRetry by remember { mutableLongStateOf(0) }
            var resolving by remember { mutableStateOf(false) }
            var streamFailed by remember { mutableStateOf(false) }
            // Why the last video could not be opened: a message resource and the technical cause.
            var failure by remember { mutableStateOf<Pair<String, String>?>(null) }
            // Set when YouTube refuses this network a stream: its own embedded player takes over.
            var embedded by remember { mutableStateOf<EmbeddedVideo?>(null) }
            var embeddedSeconds by remember { mutableLongStateOf(0) }
            // The last video failed on a bot check: the next try is a first one, not a switch of variant.
            var refused by remember { mutableStateOf(false) }
            var homeReselect by remember { mutableIntStateOf(0) }
            var currentSource by remember { mutableStateOf<Pair<String, PlaybackSource>?>(null) }

            LaunchedEffect(selected?.url, player, retry) {
                streamFailed = false
                failure = null
                embedded = null
                val video = selected ?: return@LaunchedEffect
                val session = player ?: return@LaunchedEffect
                val position = seekOnRetry
                seekOnRetry = 0
                val attempt = if (refused) 0 else retry
                refused = false
                if (session.currentMediaItem?.mediaId == video.url && session.playerError == null &&
                    session.playbackState != Player.STATE_ENDED) {
                    if (details == null && !video.direct) {
                        model.details.value = runCatching {
                            withContext(Dispatchers.IO) { youtubeStreams(video.url).details }
                        }.getOrNull()
                    }
                    return@LaunchedEffect
                }
                resolving = true
                try {
                    val resolved = if (video.direct) directSource(video)
                    else playableSource(video.url, attempt, "mirrors" !in options.hidden)
                    if (resolved.mirror && !mirrorNoticed) {
                        mirrorNoticed = true
                        notice = R.string.mirror_used
                    }
                    // The quality picked last time carries over to the next videos (nearest one not above it).
                    val wanted = preferredQuality.substringBefore('p').toIntOrNull()
                    val source = if (attempt == 0 && wanted != null && !video.shorts) resolved.qualities
                        .filter { (it.label.substringBefore('p').toIntOrNull() ?: Int.MAX_VALUE) <= wanted }
                        .maxByOrNull { it.label.substringBefore('p').toIntOrNull() ?: 0 }
                        ?.copy(qualities = resolved.qualities) ?: resolved
                    else resolved
                    model.details.value = source.details
                    play(video, source, session, position)
                    currentSource = video.url to source
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    streamFailed = true
                    failure = failureText(error) to listOfNotNull(error::class.simpleName, error.message?.take(120))
                        .joinToString(": ")
                    fullscreen = false
                    refused = botCheck(error)
                    if (refused && !video.direct && model.shortsSession.value == null && "embed" !in options.hidden) {
                        // Whatever played before must not sound over the embedded player.
                        session.stop()
                        session.clearMediaItems()
                        embeddedSeconds = position / 1000
                        embedded = EmbeddedVideo(video.url, position / 1000)
                        model.watched(video)
                    }
                    // Keep somewhere to go next: similar videos found by the title.
                    if (details == null && !video.direct) model.details.value = runCatching {
                        withContext(Dispatchers.IO) {
                            VideoDetailsInfo(related = Catalog.searchPage(video.title).videos
                                .filter { it.url != video.url && !it.shorts }.take(20))
                        }
                    }.getOrNull()
                } finally {
                    resolving = false
                }
            }
            // A stream that fails in the player switches once by itself to another variant (Auto/adaptive or
            // a different quality) before the error card appears.
            var autoRetried by remember(selected?.url) { mutableStateOf(false) }
            LaunchedEffect(playback.error, playback.mediaId) {
                val video = selected ?: return@LaunchedEffect
                if (playback.error && playback.mediaId == video.url && !video.direct && !autoRetried) {
                    autoRetried = true
                    seekOnRetry = player?.currentPosition ?: 0L
                    retry++
                }
            }
            // Warm up the next video so autoplay and "Up next" taps start immediately.
            LaunchedEffect(details, autoplay) { if (autoplay) model.prefetch(details?.related?.firstOrNull()) }
            // YouTube-like autoplay of the first "Up next" item.
            LaunchedEffect(playback.ended, playback.mediaId, details, autoplay) {
                val video = selected ?: return@LaunchedEffect
                val next = details?.related?.firstOrNull()
                if (playback.ended && autoplay && playback.mediaId == video.url && next != null) {
                    openVideo(next)
                }
            }
            val retryPlayback = {
                if (selected != null && player != null) {
                    seekOnRetry = if (embedded?.url == selected?.url) embeddedSeconds * 1000 else if (playback.mediaId == selected?.url) player.currentPosition else 0L
                    retry++
                } else {
                    player?.prepare()
                    player?.play()
                }
                Unit
            }
            // A new address may not be blocked: go back to Wrzuta's own player by itself.
            val networkChanges by YouTubeRoute.changes.collectAsStateWithLifecycle()
            LaunchedEffect(networkChanges) {
                if (networkChanges > 0 && refused) {
                    kotlinx.coroutines.delay(1_500)
                    if (refused) retryPlayback()
                }
            }
            val favourites by model.favourites.collectAsStateWithLifecycle(emptyList())
            val history by model.history.collectAsStateWithLifecycle(emptyList())
            val subscriptions by model.subscriptions.collectAsStateWithLifecycle(emptyList())
            val snackbar = remember { SnackbarHostState() }
            val openChannel = { url: String, name: String, avatar: String ->
                if (url.isNotBlank()) {
                    channelUrl = url
                    channelName = name
                    channelAvatar = avatar
                    model.selection.value = null
                    model.openChannel(url)
                }
            }

            LaunchedEffect(notice) {
                if (notice != 0) {
                    snackbar.showSnackbar(getString(notice))
                    notice = 0
                }
            }
            LaunchedEffect(current) {
                if (current == Tab.SHORTS && !shortLoaded) {
                    shortLoaded = true
                    if (model.shorts.value.videos.isEmpty()) model.refreshShorts()
                }
            }
            DisposableEffect(fullscreen || pip) {
                immersive(fullscreen || pip)
                onDispose { immersive(false) }
            }
            val shortsSession by model.shortsSession.collectAsStateWithLifecycle()
            // Shorts loop like on YouTube while the vertical viewer is open.
            LaunchedEffect(shortsSession != null, player) {
                player?.repeatMode = if (shortsSession != null) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
            }
            // The Shorts tab is the vertical viewer itself, as in the YouTube app.
            val rawShorts by model.shorts.collectAsStateWithLifecycle()
            val shortsFeed = remember(rawShorts, options) { options.filter(rawShorts) }
            LaunchedEffect(current, shortsEntry, shortsFeed.videos.isNotEmpty(), settings) {
                if (current == Tab.SHORTS && !settings && model.shortsSession.value == null && shortsFeed.videos.isNotEmpty()) {
                    openShorts(shortsFeed.videos, 0, fromFeed = true)
                }
            }
            BackHandler(!pip && !fullscreen && (settings || shortsSession != null || selected != null || seeAll.isNotEmpty() ||
                channelUrl.isNotEmpty() || current.name != startTab)) {
                when {
                    settings -> settings = false
                    shortsSession != null -> {
                        // Leaving the Shorts tab's own viewer goes back like YouTube, not to an empty grid.
                        val inTab = current == Tab.SHORTS && shortsSession?.fromFeed == true
                        closeShorts()
                        if (inTab) tab = if (startTab == Tab.SHORTS.name) Tab.HOME.name else startTab
                    }
                    selected != null -> model.selection.value = null
                    seeAll.isNotEmpty() -> seeAll = ""
                    channelUrl.isNotEmpty() -> channelUrl = ""
                    else -> tab = startTab
                }
            }
            val quality = currentSource?.takeIf { (url, _) -> url == selected?.url && url == playback.mediaId }
                ?.second?.takeIf { it.qualities.size > 1 }?.let { source ->
                    QualityChoice(source.qualities.map { it.label.ifBlank { getString(R.string.automatic) } },
                        source.qualities.indexOfFirst { it.label == source.label }) { index ->
                        val video = selected
                        val session = player
                        if (video != null && session != null) {
                            val chosen = source.qualities[index].copy(qualities = source.qualities)
                            preferredQuality = chosen.label
                            play(video, chosen, session, session.currentPosition)
                            currentSource = video.url to chosen
                        }
                    }
                }
            val next = details?.related?.firstOrNull()
            val onNext = next?.let { item -> { openVideo(item) } }
            val onPrevious = if (previousVideos.isNotEmpty() && selected != null) ::openPrevious else null
            // Landscape full screen for wide videos, and full screen when the phone is turned sideways.
            DisposableEffect(fullscreen && !pip, playback.portrait) {
                if (fullscreen && !pip) {
                    requestedOrientation = if (playback.portrait) ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                    else ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                }
                onDispose { requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED }
            }
            val orientation = LocalConfiguration.current.orientation
            LaunchedEffect(orientation) {
                val video = selected
                if (orientation == Configuration.ORIENTATION_LANDSCAPE && video != null && !video.shorts &&
                    playback.mediaId == video.url && !pip) fullscreen = true
            }
            if ((fullscreen || pip) && player != null && !resolving) {
                FullPlayer(
                    player, playback, pip, window, quality, onNext, onPrevious,
                    onClose = { fullscreen = false },
                    onPip = { openPip() },
                    onBackground = {
                        fullscreen = false
                        playInBackground()
                    },
                    onRetry = retryPlayback
                )
                return@MaterialTheme
            }

            Scaffold(
                containerColor = MaterialTheme.colorScheme.background,
                contentWindowInsets = WindowInsets(0, 0, 0, 0),
                snackbarHost = { SnackbarHost(snackbar) },
                bottomBar = {
                    Column(Modifier.background(MaterialTheme.colorScheme.background)) {
                        if (player != null && shortsSession == null && playback.title.isNotBlank() &&
                            playback.mediaId != selected?.url) {
                            MiniPlayer(player, playback, onOpen = {
                                // Like YouTube: the mini player expands back to the watch page.
                                val playing = model.nowPlaying.value
                                if (playing != null && playing.url == playback.mediaId) {
                                    settings = false
                                    openVideo(playing)
                                } else fullscreen = true
                            })
                        }
                        // The watch page uses the whole screen, as in the YouTube app.
                        if (selected == null || shortsSession != null || settings) BottomNavigation(current) { item ->
                            if (shortsSession != null) closeShorts()
                            if (item == Tab.SHORTS) shortsEntry++
                            // Tapping the tab you are on scrolls home back to the top (and refreshes there), as on YouTube.
                            if (item == current && item == Tab.HOME && selected == null && !settings && channelUrl.isEmpty() && seeAll.isEmpty()) homeReselect++
                            tab = item.name
                            settings = false
                            channelUrl = ""
                            seeAll = ""
                            model.selection.value = null
                        }
                    }
                }
            ) { insets ->
                Box(Modifier.padding(bottom = insets.calculateBottomPadding()).fillMaxSize()) {
                    val video = selected
                    val open = { item: Video ->
                        if (item.shorts) {
                            // Shorts open in the vertical viewer, continuing with the rest of the Shorts feed.
                            val feed = shortsFeed.videos
                            val index = feed.indexOfFirst { it.url == item.url }
                            if (index >= 0) openShorts(feed, index, fromFeed = true)
                            else openShorts(listOf(item) + feed.filter { it.url != item.url }, 0)
                        } else openVideo(item)
                    }
                    when {
                        shortsSession != null && !settings -> ShortsViewer(
                            shortsSession!!.let { if (it.fromFeed) shortsFeed.videos.ifEmpty { it.videos } else it.videos },
                            shortsSession!!.start, inTab = shortsSession!!.fromFeed && current == Tab.SHORTS,
                            player = player, playback = playback,
                            loading = resolving || player == null || playback.buffering,
                            failed = streamFailed || (playback.mediaId == selected?.url && playback.error),
                            favourites = favourites,
                            onPage = { item ->
                                model.details.value = null
                                model.selection.value = item
                            },
                            onPrefetch = model::prefetch,
                            onNearEnd = { if (shortsSession?.fromFeed == true) model.loadMoreShorts() },
                            onClose = {
                                val inTab = current == Tab.SHORTS
                                closeShorts()
                                if (inTab) tab = if (startTab == Tab.SHORTS.name) Tab.HOME.name else startTab
                            },
                            onFavourite = { model.favourite(it) },
                            onShare = { item ->
                                startActivity(Intent.createChooser(
                                    Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, item.url), null))
                            },
                            onChannel = { item ->
                                closeShorts()
                                openChannel(item.channelUrl, item.channel, item.avatar)
                            },
                            onRetry = retryPlayback
                        )
                        settings -> SettingsScreen(
                            model = model,
                            theme, model::setTheme,
                            language = model.language.collectAsStateWithLifecycle().value,
                            onLanguage = { tag ->
                                if (tag != model.language.value) {
                                    model.setLanguage(tag)
                                    recreate()
                                }
                            },
                            region = model.region.collectAsStateWithLifecycle().value, onRegion = model::setRegion,
                            autoplay = autoplay, onAutoplay = model::setAutoplay,
                            startTab = startTab, tabs = available.map { it.name to it.label }, onStartTab = model::setStartTab,
                            sections = model.sections.collectAsStateWithLifecycle().value, onSections = model::setSections,
                            onLink = { settings = false; linkDialog = true },
                            onBack = { settings = false }
                        )
                        video != null -> VideoDetails(
                            video, details, favourites.any { it.url == video.url },
                            comments = model.comments.collectAsStateWithLifecycle().value,
                            onLoadComments = { model.loadComments(video) },
                            onMoreComments = model::loadMoreComments,
                            subscriptions.any { it.url == video.channelUrl },
                            player = player?.takeIf { playback.mediaId == video.url },
                            playback = playback,
                            quality = quality,
                            loading = resolving || player == null || (playback.mediaId == video.url && playback.buffering),
                            failed = streamFailed || (playback.mediaId == video.url && playback.error),
                            failure = failure,
                            embedded = embedded?.takeIf { it.url == video.url },
                            onOpenLink = ::openExternally,
                            onEmbedPosition = { embeddedSeconds = it },
                            onOpenExternally = { openExternally(video.url) },
                            autoplay = autoplay,
                            onAutoplay = model::setAutoplay,
                            onBack = { model.selection.value = null },
                            onRetry = retryPlayback,
                            onFullscreen = { fullscreen = true },
                            onBackground = ::playInBackground,
                            onShare = {
                                startActivity(Intent.createChooser(
                                    Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, video.url),
                                    null
                                ))
                            },
                            onFavourite = { model.favourite(video) },
                            onSubscribe = { model.subscribe(video, subscriptions.any { it.url == video.channelUrl }) },
                            onChannel = { openChannel(video.channelUrl, video.channel, details?.avatar ?: video.avatar) },
                            onNext = onNext,
                            onPrevious = onPrevious,
                            onOpen = open
                        )
                        seeAll.isNotEmpty() -> {
                            val feed by (if (seeAll == "shorts") model.shorts else model.home).collectAsStateWithLifecycle()
                            SeeAllScreen(
                                stringResource(if (seeAll == "shorts") R.string.shorts else R.string.popular),
                                options.filter(feed).videos.filterNot { it.direct }, portrait = seeAll == "shorts",
                                onBack = { seeAll = "" }, onOpen = open
                            )
                        }
                        channelUrl.isNotEmpty() -> {
                            val feed by model.uploads.collectAsStateWithLifecycle()
                            val followed = subscriptions.any { it.url == channelUrl }
                            ChannelScreen(
                                channelName, channelAvatar, options.filter(feed), followed,
                                onBlock = {
                                    model.customize(options.copy(blocked = options.blocked + channelUrl))
                                    channelUrl = ""
                                },
                                onBack = { channelUrl = "" },
                                onFollow = {
                                    if (followed) model.removeSubscription(channelUrl)
                                    else model.subscribe(Video(url = channelUrl, title = channelName,
                                        channel = channelName, channelUrl = channelUrl), false)
                                },
                                onRetry = { model.openChannel(channelUrl) },
                                onOpen = open
                            )
                        }
                        else -> when (current) {
                            Tab.HOME -> {
                                val feed by model.home.collectAsStateWithLifecycle()
                                val promoHidden by model.promoHidden.collectAsStateWithLifecycle()
                                HomeScreen(
                                    options.filter(feed), shortsFeed, history.filter(options::allows), favourites,
                                    model.sections.collectAsStateWithLifecycle().value, promoHidden,
                                    category = model.category.collectAsStateWithLifecycle().value,
                                    categoryFeed = options.filter(model.categoryFeed.collectAsStateWithLifecycle().value),
                                    onCategory = model::selectCategory,
                                    homeSort = model.homeSort.collectAsStateWithLifecycle().value,
                                    onHomeSort = model::setHomeSort,
                                    onRefresh = { model.refreshHome() },
                                    onOpen = open,
                                    onPlay = { item -> openVideo(item) },
                                    onFavourite = { model.favourite(it) },
                                    onSeeAll = { seeAll = it },
                                    onChannel = openChannel,
                                    onPromo = { linkDialog = true },
                                    onHidePromo = model::hidePromo,
                                    onSearch = { tab = Tab.SEARCH.name },
                                    reselect = homeReselect,
                                    onMenu = { settings = true }
                                )
                            }
                            Tab.SEARCH -> SearchScreen(
                                onOpen = open,
                                onChannel = { item -> openChannel(item.channelUrl, item.channel, item.avatar) }
                            )
                            Tab.SHORTS -> {
                                Column(Modifier.fillMaxSize().statusBarsPadding()) {
                                    ScreenTitle(stringResource(R.string.shorts))
                                    ShortsGrid(shortsFeed, { model.refreshShorts() }, open)
                                }
                            }
                            Tab.SUBSCRIPTIONS -> FollowingScreen(
                                subscriptions,
                                onOpen = { openChannel(it.url, it.name, "") },
                                onRemove = { model.removeSubscription(it.url) }
                            )
                            Tab.LIBRARY -> LibraryScreen(
                                favourites.filter(options::allows), history.filter(options::allows), libraryHistory,
                                onShowHistory = { libraryHistory = it },
                                onClear = { model.clearHistory() },
                                onOpen = open
                            )
                        }
                    }
                }
            }

            if (linkDialog) DirectLinkDialog({ linkDialog = false }) { url, caption ->
                val id = youtubeVideoId(url)
                val title = if (id == null) URI(url).path.substringAfterLast('/').ifBlank { getString(R.string.direct_stream) }
                else getString(R.string.youtube_video)
                player?.pause()
                openVideo(Video(url, title, direct = id == null, captionUrl = caption,
                    shorts = id != null && URI(url).path.startsWith("/shorts/")))
                linkDialog = false
            }
        }
        }
    }

    private fun openShorts(videos: List<Video>, index: Int, fromFeed: Boolean = false) {
        model.shortsSession.value = ShortsSession(videos, index, fromFeed)
        model.details.value = null
        model.selection.value = videos[index]
    }

    private fun closeShorts() {
        model.shortsSession.value = null
        model.selection.value = null
        controller?.run {
            stop()
            clearMediaItems()
        }
    }

    /** Videos watched before the current one in this session, for the ⏮ button. */
    private val previousVideos = mutableStateListOf<Video>()

    private fun openVideo(video: Video) {
        val current = model.selection.value
        if (current?.url != video.url) {
            model.details.value = null
            if (current != null) {
                previousVideos.remove(video)
                previousVideos.add(current)
                if (previousVideos.size > 50) previousVideos.removeAt(0)
            }
        }
        model.selection.value = video
    }

    private fun openPrevious() {
        val video = previousVideos.removeLastOrNull() ?: return
        model.details.value = null
        model.selection.value = video
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun SearchScreen(onOpen: (Video) -> Unit, onChannel: (Video) -> Unit) {
        val original by model.search.collectAsStateWithLifecycle()
        val options = LocalOptions.current
        val feed = remember(original, options) { options.filter(original) }
        val submittedQuery by model.query.collectAsStateWithLifecycle()
        val recent by model.recentSearches.collectAsStateWithLifecycle()
        val suggestions by model.suggestions.collectAsStateWithLifecycle()
        var searchText by rememberSaveableValue(submittedQuery)
        var filter by rememberSaveableValue(0)
        var sort by rememberSaveableValue(0)
        var sortMenu by remember { mutableStateOf(false) }
        var focused by remember { mutableStateOf(false) }
        val keyboard = LocalSoftwareKeyboardController.current
        val focus = LocalFocusManager.current
        val requester = remember { FocusRequester() }
        val submit = { term: String ->
            searchText = term
            filter = 0
            keyboard?.hide()
            focus.clearFocus()
            model.searchFor(term)
        }
        LaunchedEffect(Unit) { if (submittedQuery.isBlank()) runCatching { requester.requestFocus() } }

        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            TextField(
                searchText,
                {
                    searchText = it
                    model.suggest(it)
                },
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)
                    .focusRequester(requester).onFocusChanged { focused = it.isFocused },
                singleLine = true,
                shape = CircleShape,
                placeholder = { Text(stringResource(R.string.search_hint)) },
                leadingIcon = { Icon(Icons.Filled.Search, null) },
                trailingIcon = {
                    if (searchText.isNotEmpty()) IconButton({
                        searchText = ""
                        model.suggest("")
                        runCatching { requester.requestFocus() }
                    }) { Icon(Icons.Filled.Close, stringResource(R.string.clear)) }
                },
                colors = TextFieldDefaults.colors(
                    focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
                    focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    cursorColor = Green
                ),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { if (searchText.isNotBlank()) submit(searchText.trim()) })
            )
            val typing = focused && (searchText.trim() != submittedQuery || submittedQuery.isBlank())
            if (typing || submittedQuery.isBlank()) {
                val term = searchText.trim()
                val matchingRecent = recent.filter { term.isEmpty() || it.startsWith(term, ignoreCase = true) }.take(6)
                val remote = suggestions.filterNot { s -> matchingRecent.any { it.equals(s, ignoreCase = true) } }
                LazyColumn(Modifier.fillMaxSize()) {
                    if (term.isEmpty() && recent.isEmpty()) item { EmptyText(stringResource(R.string.search_empty)) }
                    if (term.isEmpty() && recent.isNotEmpty()) item {
                        Text(stringResource(R.string.recent_searches), Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                            style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    }
                    items(matchingRecent, key = { "r:$it" }) { item ->
                        SuggestionRow(item, recent = true, onClick = { submit(item) },
                            onRemove = { model.removeRecentSearch(item) }, onFill = { searchText = "$item "; model.suggest(item) })
                    }
                    items(remote, key = { "s:$it" }) { item ->
                        SuggestionRow(item, recent = false, onClick = { submit(item) }, onRemove = null,
                            onFill = { searchText = "$item "; model.suggest(item) })
                    }
                }
                return@Column
            }
            if (feed.videos.isNotEmpty()) {
                Row(
                    Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box {
                        GreenChip("${stringResource(R.string.sort)}: ${stringResource(sortLabels[sort])}", sort != 0) { sortMenu = true }
                        DropdownMenu(sortMenu, { sortMenu = false }) {
                            sortLabels.forEachIndexed { index, label ->
                                DropdownMenuItem({ Text(stringResource(label)) }, {
                                    sort = index
                                    sortMenu = false
                                }, trailingIcon = { if (index == sort) Icon(Icons.Filled.Check, null, tint = Green) })
                            }
                        }
                    }
                    listOf(R.string.all_results, R.string.videos_only, R.string.shorts).take(if ("SHORTS" in options.hidden) 2 else 3).forEachIndexed { index, label ->
                        GreenChip(stringResource(label), filter == index) { filter = index }
                    }
                }
            }
            // Sorting by date or views needs a larger pool than one page, so fetch a few more pages first.
            LaunchedEffect(sort, feed.videos.size, feed.hasMore, feed.loadingMore) {
                if (sort != 0 && feed.hasMore && !feed.loadingMore && feed.videos.size in 1 until 60) model.loadMoreSearch()
            }
            val shown = when (filter) {
                1 -> feed.videos.filterNot(Video::shorts)
                2 -> feed.videos.filter(Video::shorts)
                else -> feed.videos
            }.sortedBy(sort)
            val listState = rememberLazyListState()
            LaunchedEffect(submittedQuery, sort) { listState.scrollToItem(0) }
            // Endless scrolling: fetch the next page as the user approaches the end of the list.
            val nearEnd by remember {
                derivedStateOf {
                    val info = listState.layoutInfo
                    val last = info.visibleItemsInfo.lastOrNull()?.index ?: 0
                    info.totalItemsCount > 0 && last >= info.totalItemsCount - 4
                }
            }
            LaunchedEffect(nearEnd, feed.hasMore, feed.videos.size) {
                if (nearEnd && feed.hasMore) model.loadMoreSearch()
            }
            PullToRefreshBox(feed.loading && feed.videos.isNotEmpty(), { model.searchFor(submittedQuery) }) {
                LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = PaddingValues(bottom = 16.dp)) {
                    if (feed.loading && feed.videos.isEmpty()) item { SkeletonRows() }
                    if (feed.failed) item { ErrorRow { model.searchFor(submittedQuery) } }
                    if (!feed.loading && !feed.failed && shown.isEmpty()) item { EmptyText(stringResource(R.string.no_results)) }
                    items(shown, key = Video::url) { item -> VideoRow(item, { onOpen(item) }, { onChannel(item) }) }
                    if (feed.loadingMore || (feed.hasMore && shown.isNotEmpty())) item {
                        Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(Modifier.size(28.dp), color = Green, strokeWidth = 3.dp)
                        }
                    }
                }
            }
        }
    }
}

internal enum class Tab(val label: Int, val icon: ImageVector) {
    HOME(R.string.home, Icons.Filled.Home),
    SHORTS(R.string.shorts, Icons.Filled.PlayArrow),
    SUBSCRIPTIONS(R.string.subscriptions, Icons.Filled.Person),
    LIBRARY(R.string.library, Icons.Filled.Favorite),
    SEARCH(R.string.search, Icons.Filled.Search)
}

@Composable
private fun <T> rememberSaveableValue(value: T): MutableState<T> =
    androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(value) }

@Composable
private fun BottomNavigation(current: Tab, onSelect: (Tab) -> Unit) {
    Row(
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background).navigationBarsPadding()
            .padding(top = 8.dp, bottom = 6.dp),
        horizontalArrangement = Arrangement.SpaceEvenly
    ) {
        Tab.entries.filterNot { it.name in LocalOptions.current.hidden }.forEach { item ->
            val active = item == current
            val color = if (active) MaterialTheme.colorScheme.onBackground else Muted
            Column(
                Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).clickable { onSelect(item) }.padding(vertical = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Icon(item.icon, null, Modifier.size(24.dp), tint = color)
                Spacer(Modifier.height(4.dp))
                Text(stringResource(item.label), color = color, style = MaterialTheme.typography.labelSmall,
                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium, maxLines = 1,
                    overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun MiniPlayer(player: Player, playback: Playback, onOpen: () -> Unit) {
    var progress by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(player, playback.playing) {
        while (true) {
            val duration = player.duration
            progress = if (duration > 0) (player.currentPosition.toFloat() / duration).coerceIn(0f, 1f) else 0f
            if (!playback.playing) break
            kotlinx.coroutines.delay(500)
        }
    }
    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp), shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh, onClick = onOpen
    ) {
        Column {
            Row(Modifier.padding(6.dp), verticalAlignment = Alignment.CenterVertically) {
                // The picture keeps playing in the mini player, as in the YouTube app.
                AndroidView(
                    factory = { context ->
                        PlayerView(context).apply {
                            useController = false
                            subtitleView?.visibility = android.view.View.GONE
                            this.player = player
                        }
                    },
                    modifier = Modifier.width(96.dp).aspectRatio(16f / 9f).clip(RoundedCornerShape(10.dp)).background(Color.Black),
                    update = { if (it.player !== player) it.player = player },
                    onRelease = { it.player = null }
                )
                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    Text(playback.title, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                    val artist = player.currentMediaItem?.mediaMetadata?.artist?.toString().orEmpty()
                    if (artist.isNotBlank()) Text(artist, color = Muted, maxLines = 1, style = MaterialTheme.typography.bodySmall)
                }
                IconButton({
                    if (playback.playing) player.pause()
                    else {
                        if (playback.error || playback.ended) player.prepare()
                        if (playback.ended) player.seekTo(0)
                        player.play()
                    }
                }) {
                    if (playback.playing) PauseGlyph() else Icon(Icons.Filled.PlayArrow, stringResource(R.string.play))
                }
                IconButton({ player.stop(); player.clearMediaItems() }) {
                    Icon(Icons.Filled.Close, stringResource(R.string.close))
                }
            }
            LinearProgressIndicator({ progress }, Modifier.fillMaxWidth().height(2.dp), color = Green,
                trackColor = Color.Transparent, drawStopIndicator = {})
        }
    }
}

/** Two bars; the core icon set has no pause glyph. */
@Composable
private fun PauseGlyph() {
    val color = MaterialTheme.colorScheme.onSurface
    Row(Modifier.semanticsLabel(stringResource(R.string.pause)), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        repeat(2) { Box(Modifier.size(width = 5.dp, height = 16.dp).clip(RoundedCornerShape(1.dp)).background(color)) }
    }
}

private val sortLabels = listOf(R.string.sort_relevance, R.string.sort_newest, R.string.sort_popular)
private val homeSortLabels = listOf(R.string.sort_recommended, R.string.sort_newest, R.string.sort_popular)

internal val categoryLabels = listOf(
    R.string.chip_all, R.string.chip_music, R.string.chip_gaming, R.string.chip_live, R.string.chip_news,
    R.string.chip_sport, R.string.chip_podcasts, R.string.chip_movies, R.string.chip_cooking, R.string.chip_science
)

/** YouTube-style app bar: logo on the left, link, search and settings on the right. */
@Composable
private fun HomeTopBar(onLink: () -> Unit, onSearch: () -> Unit, onMenu: () -> Unit) {
    Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background).statusBarsPadding()
        .padding(start = 14.dp, end = 4.dp).height(52.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(width = 32.dp, height = 23.dp).clip(RoundedCornerShape(7.dp)).background(Green),
            contentAlignment = Alignment.Center) {
            Icon(Icons.Filled.PlayArrow, null, Modifier.size(18.dp), tint = Color.White)
        }
        Text(stringResource(R.string.app_name), Modifier.padding(start = 6.dp).weight(1f), fontSize = 21.sp,
            fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.6).sp)
        IconButton(onLink) { Icon(Icons.Filled.Add, stringResource(R.string.open_link)) }
        IconButton(onSearch) { Icon(Icons.Filled.Search, stringResource(R.string.search)) }
        IconButton(onMenu) { Icon(Icons.Filled.Settings, stringResource(R.string.settings)) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HomeScreen(
    feed: Feed,
    shorts: Feed,
    history: List<Video>,
    favourites: List<Video>,
    sections: List<HomeSection>,
    promoHidden: Boolean,
    category: String,
    categoryFeed: Feed,
    onCategory: (String) -> Unit,
    homeSort: Int,
    onHomeSort: (Int) -> Unit,
    onRefresh: () -> Unit,
    onOpen: (Video) -> Unit,
    onPlay: (Video) -> Unit,
    onFavourite: (Video) -> Unit,
    onSeeAll: (String) -> Unit,
    onChannel: (String, String, String) -> Unit,
    onPromo: () -> Unit,
    onHidePromo: () -> Unit,
    onSearch: () -> Unit,
    reselect: Int,
    onMenu: () -> Unit
) {
    val online = feed.videos.filterNot { it.direct }
    val visible = sections.filter { it.visible }.map { it.id }
    val heroes = (if (online.isEmpty()) feed.videos.ifEmpty { listOf(Catalog.sample) } else online.filterNot(Video::shorts))
        .take(if (HomeSection.HERO in visible && category.isEmpty()) 5 else 0)
    val videos = if (category.isNotEmpty()) categoryFeed.videos
    else online.filterNot { video -> heroes.any { it.url == video.url } }.ifEmpty { feed.videos }
    val popular = videos.take(12)
    val channels = online.filter { it.channelUrl.isNotBlank() }.groupBy(Video::channelUrl).values
        .sortedByDescending { it.size }.take(12)
    val active = if (category.isNotEmpty()) categoryFeed else feed
    val listState = rememberLazyListState()
    LaunchedEffect(category) { listState.scrollToItem(0) }
    LaunchedEffect(reselect) {
        if (reselect == 0) return@LaunchedEffect
        if (listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset == 0) {
            if (category.isEmpty()) onRefresh() else onCategory(category)
        } else listState.animateScrollToItem(0)
    }
    val hidden = LocalOptions.current.hidden
    val labels = categoryLabels.map { stringResource(it) }

    fun LazyListScope.video(video: Video, key: String) = item(key = key) {
        VideoRow(video, { onOpen(video) }, { onChannel(video.channelUrl, video.channel, video.avatar) }, edgeToEdge = true)
    }

    fun LazyListScope.shelf(id: String) {
        when (id) {
            HomeSection.HERO -> if (heroes.isNotEmpty()) item(key = id) {
                HeroPager(heroes, favourites, loading = feed.loading && online.isEmpty(),
                    onPlay = onPlay, onInfo = onOpen, onFavourite = onFavourite, onMenu = onMenu, header = false)
            }
            HomeSection.PROMO -> if (!promoHidden) item(key = id) { PromoCard(onPromo, onHidePromo) }
            HomeSection.POPULAR -> if (popular.isNotEmpty()) item(key = id) {
                SectionHeader(stringResource(R.string.popular), { onSeeAll("popular") }.takeIf { popular.size > 3 })
                LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    items(popular, key = Video::url) { PosterCard(it, { onOpen(it) }) }
                }
            }
            HomeSection.CONTINUE -> if (history.isNotEmpty()) item(key = id) {
                SectionHeader(stringResource(R.string.continue_watching))
                LazyRow(contentPadding = PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(history.take(12), key = Video::url) { RoundCard(it, it.channel, { onOpen(it) }) }
                }
                Spacer(Modifier.height(8.dp))
            }
            HomeSection.CHANNELS -> if (channels.size >= 2) item(key = id) {
                SectionHeader(stringResource(R.string.channels))
                LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(channels, key = { it.first().channelUrl }) { group ->
                        val first = group.first()
                        ChannelBubble(first.channel, group.firstNotNullOfOrNull { it.avatar.ifBlank { null } }.orEmpty(),
                            stringResource(R.string.videos_count, group.size)) {
                            onChannel(first.channelUrl, first.channel, first.avatar)
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
            }
            HomeSection.SHORTS -> if (shorts.videos.isNotEmpty()) item(key = id) {
                Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(24.dp).clip(RoundedCornerShape(6.dp)).background(Color(0xFFE53935)),
                        contentAlignment = Alignment.Center) {
                        Icon(Icons.Filled.PlayArrow, null, Modifier.size(16.dp), tint = Color.White)
                    }
                    Text(stringResource(R.string.shorts), Modifier.padding(start = 8.dp).weight(1f),
                        style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    TextButton({ onSeeAll("shorts") }) {
                        Text(stringResource(R.string.see_all), color = MaterialTheme.colorScheme.onBackground)
                    }
                }
                LazyRow(Modifier.padding(top = 4.dp, bottom = 12.dp), contentPadding = PaddingValues(horizontal = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(shorts.videos.take(12), key = Video::url) { ShortCard(it, { onOpen(it) }, Modifier.width(160.dp)) }
                }
            }
        }
    }

    Column(Modifier.fillMaxSize()) {
        HomeTopBar(onPromo, onSearch, onMenu)
        PullToRefreshBox(active.loading && active.videos.isNotEmpty(), {
            if (category.isEmpty()) onRefresh() else onCategory(category)
        }) {
            LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = PaddingValues(bottom = 16.dp)) {
                item(key = "chips") {
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        var sortMenu by remember { mutableStateOf(false) }
                        Box {
                            GreenChip(stringResource(homeSortLabels[homeSort]), homeSort != 0) { sortMenu = true }
                            DropdownMenu(sortMenu, { sortMenu = false }) {
                                homeSortLabels.forEachIndexed { index, label ->
                                    DropdownMenuItem({ Text(stringResource(label)) }, {
                                        sortMenu = false
                                        onHomeSort(index)
                                        if (category.isNotEmpty()) onCategory(category)
                                    }, trailingIcon = { if (index == homeSort) Icon(Icons.Filled.Check, null, tint = Green) })
                                }
                            }
                        }
                        labels.forEachIndexed { index, label ->
                            if ("category$index" in hidden) return@forEachIndexed
                            val query = if (index == 0) "" else label
                            GreenChip(label, category == query) { onCategory(query) }
                        }
                    }
                }
                if (active.failed) item(key = "error") { ErrorRow { if (category.isEmpty()) onRefresh() else onCategory(category) } }
                if (active.loading && videos.isEmpty()) item(key = "loading") { SkeletonRows(3) }
                if (category.isNotEmpty()) {
                    if (!active.loading && !active.failed && videos.isEmpty()) item(key = "empty") {
                        EmptyText(stringResource(R.string.no_results))
                    }
                    videos.forEach { video(it, "cat:" + it.url) }
                    return@LazyColumn
                }
                // Shelves above the feed stay on top; shelves after it are placed between its videos.
                val feedIndex = visible.indexOf(HomeSection.RECOMMENDED)
                val before = if (feedIndex < 0) visible else visible.take(feedIndex)
                val after = if (feedIndex < 0) emptyList() else visible.drop(feedIndex + 1)
                before.forEach { shelf(it) }
                if (feedIndex >= 0) {
                    val chunks = videos.chunked(4)
                    chunks.forEachIndexed { index, chunk ->
                        chunk.forEach { video(it, "feed:" + it.url) }
                        after.getOrNull(index)?.let { shelf(it) }
                    }
                    after.drop(chunks.size).forEach { shelf(it) }
                }
            }
        }
    }
}

@Composable
private fun greeting(): String {
    val hour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
    return stringResource(when (hour) {
        in 5..11 -> R.string.good_morning
        in 12..17 -> R.string.good_afternoon
        else -> R.string.good_evening
    })
}

@Composable
private fun HomeHeader(onMenu: () -> Unit, onImage: Boolean) {
    val text = if (onImage) Color.White else MaterialTheme.colorScheme.onBackground
    Row(Modifier.fillMaxWidth().statusBarsPadding().padding(start = 20.dp, end = 8.dp, top = 12.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(42.dp).clip(CircleShape).background(Green), contentAlignment = Alignment.Center) {
            Text("W", color = Color.White, fontWeight = FontWeight.ExtraBold, fontSize = 20.sp)
        }
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            Text(greeting(), color = text.copy(alpha = .85f), style = MaterialTheme.typography.bodySmall)
            Text(stringResource(R.string.welcome), color = text, style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold)
        }
        DotsButton(onMenu, stringResource(R.string.settings))
    }
}

/** Sharpest YouTube frame: maxres when the upload has one, otherwise the always-present hq frame. */
@Composable
private fun HeroArtwork(video: Video, modifier: Modifier) {
    val id = youtubeVideoId(video.url)
    if (id == null || video.shorts) {
        Artwork(video.artwork(large = true), modifier)
        return
    }
    var url by remember(id) { mutableStateOf("https://i.ytimg.com/vi/$id/maxresdefault.jpg") }
    Box(modifier.background(MaterialTheme.colorScheme.surfaceVariant)) {
        coil.compose.AsyncImage(
            model = coil.request.ImageRequest.Builder(androidx.compose.ui.platform.LocalContext.current)
                .data(url).crossfade(true).build(),
            contentDescription = null, modifier = Modifier.fillMaxSize(),
            contentScale = androidx.compose.ui.layout.ContentScale.Crop,
            onError = { url = "https://i.ytimg.com/vi/$id/hqdefault.jpg" }
        )
    }
}

@Composable
private fun HeroPager(
    videos: List<Video>,
    favourites: List<Video>,
    loading: Boolean,
    onPlay: (Video) -> Unit,
    onInfo: (Video) -> Unit,
    onFavourite: (Video) -> Unit,
    onMenu: () -> Unit,
    header: Boolean = true
) {
    val pager = rememberPagerState { videos.size }
    // Rotate the banner every few seconds unless the user is swiping it.
    if ("motion" !in LocalOptions.current.hidden) LaunchedEffect(pager.currentPage, videos.size, pager.isScrollInProgress) {
        if (videos.size > 1 && !pager.isScrollInProgress) {
            kotlinx.coroutines.delay(7000)
            pager.animateScrollToPage((pager.currentPage + 1) % videos.size)
        }
    }
    val background = MaterialTheme.colorScheme.background
    val video = videos[pager.currentPage.coerceIn(0, videos.lastIndex)]
    val favourite = favourites.any { it.url == video.url }
    Box(Modifier.fillMaxWidth().height(if (header) 540.dp else 420.dp)) {
        HorizontalPager(pager, Modifier.fillMaxSize()) { page ->
            if (loading) Skeleton(Modifier.fillMaxSize())
            else HeroArtwork(videos[page], Modifier.fillMaxSize().clickable { onInfo(videos[page]) })
        }
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(
            0f to Color.Black.copy(alpha = .6f), .22f to Color.Transparent, .5f to Color.Transparent,
            .78f to background.copy(alpha = .95f), 1f to background
        )))
        if (header) HomeHeader(onMenu, onImage = true)
        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally) {
            val meta = listOfNotNull(video.channel.ifBlank { null }, durationLabel(video.duration).ifBlank { null },
                viewsLabel(video.views).ifBlank { null }).joinToString(" • ")
            if (meta.isNotBlank()) Text(meta, color = MaterialTheme.colorScheme.onBackground.copy(alpha = .8f),
                style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(video.title, Modifier.padding(top = 6.dp), style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis,
                lineHeight = 28.sp)
            Row(Modifier.padding(top = 14.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TextButton({ onFavourite(video) }, colors = ButtonDefaults.textButtonColors(contentColor = Muted)) {
                    Icon(if (favourite) Icons.Filled.Check else Icons.Filled.Add, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(if (favourite) R.string.saved else R.string.add))
                }
                GreenPill(stringResource(R.string.play), Icons.Filled.PlayArrow, { onPlay(video) })
                TextButton({ onInfo(video) }, colors = ButtonDefaults.textButtonColors(contentColor = Muted)) {
                    Icon(Icons.Filled.Info, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(R.string.info))
                }
            }
            if (videos.size > 1) Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                videos.indices.forEach { index ->
                    val active = index == pager.currentPage
                    Box(Modifier.height(6.dp).width(if (active) 18.dp else 6.dp).clip(CircleShape)
                        .background(if (active) Green else Muted.copy(alpha = .5f)))
                }
            }
        }
    }
}

@Composable
private fun PromoCard(onOpen: () -> Unit, onHide: () -> Unit) {
    Surface(
        onClick = onOpen, modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
        shape = RoundedCornerShape(22.dp), color = Green, contentColor = Color.White
    ) {
        Row(Modifier.padding(start = 16.dp, top = 14.dp, bottom = 14.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(48.dp).clip(CircleShape).background(Color.White), contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.PlayArrow, null, tint = Green, modifier = Modifier.size(28.dp))
            }
            Column(Modifier.weight(1f).padding(start = 14.dp)) {
                Text(stringResource(R.string.promo_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(stringResource(R.string.promo_text), color = Color.White.copy(alpha = .85f),
                    style = MaterialTheme.typography.bodySmall)
            }
            IconButton(onHide, Modifier.size(32.dp)) {
                Icon(Icons.Filled.Close, stringResource(R.string.close), Modifier.size(18.dp))
            }
        }
    }
}

@Composable
private fun SuggestionRow(text: String, recent: Boolean, onClick: () -> Unit, onRemove: (() -> Unit)?, onFill: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(start = 20.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(if (recent) Icons.Filled.Refresh else Icons.Filled.Search, null, tint = Muted, modifier = Modifier.size(20.dp))
        Text(text, Modifier.weight(1f).padding(horizontal = 16.dp, vertical = 12.dp), maxLines = 1,
            overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge)
        if (onRemove != null) IconButton(onRemove) {
            Icon(Icons.Filled.Close, stringResource(R.string.remove), tint = Muted, modifier = Modifier.size(18.dp))
        }
        IconButton(onFill) {
            Icon(Icons.Filled.Edit, stringResource(R.string.edit_query), tint = Muted, modifier = Modifier.size(18.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ShortsGrid(feed: Feed, onRetry: () -> Unit, onOpen: (Video) -> Unit) {
    PullToRefreshBox(feed.loading && feed.videos.isNotEmpty(), onRetry) {
        LazyVerticalGrid(
            GridCells.Adaptive(150.dp), Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (feed.failed) item(span = { GridItemSpan(maxLineSpan) }) { ErrorRow(onRetry) }
            if (feed.loading && feed.videos.isEmpty()) items(6) {
                Skeleton(Modifier.aspectRatio(9f / 16f).clip(RoundedCornerShape(18.dp)))
            }
            if (!feed.loading && !feed.failed && feed.videos.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    EmptyText(stringResource(R.string.no_results))
                    PillAction(stringResource(R.string.retry), Icons.Filled.Refresh, onRetry)
                }
            }
            items(feed.videos, key = Video::url) { ShortCard(it, { onOpen(it) }) }
        }
    }
}

@Composable
private fun BackTitle(title: String, onBack: () -> Unit) {
    Row(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 4.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically) {
        IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back)) }
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun SeeAllScreen(title: String, videos: List<Video>, portrait: Boolean, onBack: () -> Unit, onOpen: (Video) -> Unit) {
    Column(Modifier.fillMaxSize()) {
        BackTitle(title, onBack)
        LazyVerticalGrid(
            GridCells.Adaptive(if (portrait) 150.dp else 160.dp), Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            items(videos, key = Video::url) { video ->
                if (portrait) ShortCard(video, { onOpen(video) })
                else PosterCard(video, { onOpen(video) }, width = Dp.Unspecified, height = 200.dp)
            }
        }
    }
}

@Composable
private fun ChannelScreen(
    name: String,
    avatar: String,
    feed: Feed,
    followed: Boolean,
    onBlock: () -> Unit,
    onBack: () -> Unit,
    onFollow: () -> Unit,
    onRetry: () -> Unit,
    onOpen: (Video) -> Unit
) {
    val image = avatar.ifBlank { feed.videos.firstNotNullOfOrNull { it.avatar.ifBlank { null } }.orEmpty() }
    Column(Modifier.fillMaxSize()) {
        BackTitle("", onBack)
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 16.dp)) {
            item {
                Column(Modifier.fillMaxWidth().padding(bottom = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Avatar(name, image, 96.dp)
                    Text(name, Modifier.padding(top = 12.dp, start = 20.dp, end = 20.dp),
                        style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                    if (feed.videos.isNotEmpty()) Text(stringResource(R.string.videos_count, feed.videos.size), color = Muted,
                        style = MaterialTheme.typography.bodyMedium)
                    Spacer(Modifier.height(12.dp))
                    TextButton(onBlock) { Text(stringResource(R.string.block_channel)) }
                    if (followed) PillAction(stringResource(R.string.unsubscribe), Icons.Filled.Check, onFollow, active = true)
                    else GreenPill(stringResource(R.string.subscribe), Icons.Filled.Add, onFollow)
                }
            }
            if (feed.loading) item { SkeletonRows(2) }
            if (feed.failed) item { ErrorRow(onRetry) }
            if (!feed.loading && !feed.failed && feed.videos.isEmpty()) item { EmptyText(stringResource(R.string.no_results)) }
            items(feed.videos, key = Video::url) { VideoRow(it, { onOpen(it) }) }
        }
    }
}

@Composable
private fun FollowingScreen(channels: List<Subscription>, onOpen: (Subscription) -> Unit, onRemove: (Subscription) -> Unit) {
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        ScreenTitle(stringResource(R.string.subscriptions))
        if (channels.isEmpty()) EmptyText(stringResource(R.string.subscriptions_empty))
        LazyColumn(contentPadding = PaddingValues(bottom = 16.dp)) {
            items(channels, key = Subscription::url) { channel ->
                Row(Modifier.fillMaxWidth().clickable { onOpen(channel) }.padding(horizontal = 20.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Avatar(channel.name, "", 52.dp)
                    Text(channel.name, Modifier.weight(1f).padding(horizontal = 16.dp), style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    PillAction(stringResource(R.string.unsubscribe), null, { onRemove(channel) })
                }
            }
        }
    }
}

@Composable
private fun LibraryScreen(
    favourites: List<Video>,
    history: List<Video>,
    showHistory: Boolean,
    onShowHistory: (Boolean) -> Unit,
    onClear: () -> Unit,
    onOpen: (Video) -> Unit
) {
    var confirmClear by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        ScreenTitle(stringResource(R.string.library))
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            GreenChip(stringResource(R.string.favourites), !showHistory) { onShowHistory(false) }
            GreenChip(stringResource(R.string.history), showHistory) { onShowHistory(true) }
            Spacer(Modifier.weight(1f))
            if (showHistory && history.isNotEmpty()) TextButton({ confirmClear = true }) {
                Text(stringResource(R.string.clear_history), color = Green)
            }
        }
        val videos = if (showHistory) history else favourites
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 16.dp)) {
            if (videos.isEmpty()) item { EmptyText(stringResource(R.string.library_empty)) }
            items(videos, key = Video::url) { CompactVideoRow(it, { onOpen(it) }) }
        }
    }
    if (confirmClear) AlertDialog(
        onDismissRequest = { confirmClear = false },
        title = { Text(stringResource(R.string.clear_history)) },
        text = { Text(stringResource(R.string.clear_confirm)) },
        confirmButton = {
            TextButton({ onClear(); confirmClear = false }) { Text(stringResource(R.string.clear_history)) }
        },
        dismissButton = { TextButton({ confirmClear = false }) { Text(stringResource(R.string.cancel)) } }
    )
}

@Composable
private fun VideoDetails(
    video: Video,
    info: VideoDetailsInfo?,
    favourite: Boolean,
    comments: CommentFeed,
    onLoadComments: () -> Unit,
    onMoreComments: () -> Unit,
    subscribed: Boolean,
    player: Player?,
    playback: Playback,
    quality: QualityChoice?,
    loading: Boolean,
    failed: Boolean,
    failure: Pair<String, String>?,
    embedded: EmbeddedVideo?,
    onOpenLink: (String) -> Unit,
    onEmbedPosition: (Long) -> Unit,
    onOpenExternally: () -> Unit,
    autoplay: Boolean,
    onAutoplay: (Boolean) -> Unit,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    onFullscreen: () -> Unit,
    onBackground: () -> Unit,
    onShare: () -> Unit,
    onFavourite: () -> Unit,
    onSubscribe: () -> Unit,
    onChannel: () -> Unit,
    onNext: (() -> Unit)?,
    onPrevious: (() -> Unit)?,
    onOpen: (Video) -> Unit
) {
    var expanded by remember(video.url) { mutableStateOf(false) }
    var hint by remember { mutableStateOf("") }
    var controls by remember { mutableStateOf(true) }
    var showComments by remember(video.url) { mutableStateOf(false) }
    var settingsSheet by remember { mutableStateOf(false) }
    if (settingsSheet && player != null) PlayerSettingsSheet(player, playback, quality) { settingsSheet = false }
    // Comments wait until the details (and so the stream) have arrived, so they never slow playback down.
    LaunchedEffect(video.url, info != null) { if (info != null || video.direct) onLoadComments() }
    if (showComments) CommentsSheet(comments.takeIf { it.url == video.url } ?: CommentFeed(), onMoreComments) { showComments = false }
    val seekLabel = stringResource(R.string.seek_seconds)
    val nextAction by rememberUpdatedState(onNext)
    val previousAction by rememberUpdatedState(onPrevious)
    val controlled = remember(player) { player?.let { navigationPlayer(it, { nextAction }, { previousAction }) } }
    LaunchedEffect(hint) {
        if (hint.isNotEmpty()) {
            kotlinx.coroutines.delay(700)
            hint = ""
        }
    }
    val ratio = if (video.shorts) .78f else 16f / 9f
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        // YouTube's player must stay uncovered, so its minimize button sits above it.
        if (embedded != null) IconButton(onBack, Modifier.padding(4.dp)) {
            Icon(Icons.Filled.KeyboardArrowDown, stringResource(R.string.minimize), Modifier.size(30.dp))
        }
        if (embedded != null) YouTubeEmbed(embedded, onOpenLink, onEmbedPosition, Modifier.fillMaxWidth().aspectRatio(ratio))
        else Box(Modifier.fillMaxWidth().aspectRatio(ratio).background(Color.Black)) {
            if (player == null || failed) Artwork(video.artwork(large = true), Modifier.fillMaxSize())
            else AndroidView(
                factory = { context ->
                    PlayerView(context).apply {
                        controllerShowTimeoutMs = 3000
                        fadeControllerBars()
                        styleSubtitles(14f)
                        scaleControls()
                        onSettingsButton { settingsSheet = true }
                        setControllerVisibilityListener(PlayerView.ControllerVisibilityListener { controls = it == android.view.View.VISIBLE })
                        setFullscreenButtonClickListener { onFullscreen() }
                        // YouTube watch page: swipe the video down to minimize, up for full screen.
                        installGestures(player, seekLabel, { hint = it }, onSwipeDown = onBack, onSwipeUp = onFullscreen)
                    }
                },
                modifier = Modifier.fillMaxSize(),
                onRelease = { it.player = null },
                update = {
                    if (it.player !== controlled) it.player = controlled
                    it.keepScreenOn = playback.playing
                }
            )
            if (loading && !failed) CircularProgressIndicator(Modifier.align(Alignment.Center), color = Green)
            if (hint.isNotEmpty()) Text(
                hint, Modifier.align(Alignment.Center).clip(RoundedCornerShape(20.dp)).background(Color.Black.copy(alpha = .65f))
                    .padding(horizontal = 16.dp, vertical = 8.dp), color = Color.White, fontWeight = FontWeight.Bold
            )
            // Like YouTube: a minimize chevron that comes and goes with the player controls.
            androidx.compose.animation.AnimatedVisibility(controls || player == null || failed,
                Modifier.align(Alignment.TopStart), enter = androidx.compose.animation.fadeIn(),
                exit = androidx.compose.animation.fadeOut()) {
                IconButton(onBack, Modifier.padding(4.dp)) {
                    Icon(Icons.Filled.KeyboardArrowDown, stringResource(R.string.minimize), Modifier.size(30.dp), tint = Color.White)
                }
            }
        }
        val glow = if (LocalOptions.current.ambient) {
            Modifier.background(Brush.verticalGradient(listOf(ambientTint(video).copy(alpha = .32f), Color.Transparent),
                endY = with(androidx.compose.ui.platform.LocalDensity.current) { 160.dp.toPx() }))
        } else Modifier
        LazyColumn(Modifier.fillMaxSize().then(glow), contentPadding = PaddingValues(bottom = 16.dp)) {
            if (failed) item {
                Surface(Modifier.fillMaxWidth().padding(16.dp), shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                    Column(Modifier.padding(16.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(if (embedded != null) Icons.Filled.Info else Icons.Filled.Warning, null, tint = Color(0xFFFF8A65))
                            Text(if (embedded != null) stringResource(R.string.embedded_player) else failure?.first ?: stringResource(if (video.direct) R.string.playback_error else R.string.error_playback_youtube),
                                Modifier.padding(start = 12.dp), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                        }
                        failure?.second?.takeIf { it.isNotBlank() && embedded == null }?.let {
                            Text(it, Modifier.padding(top = 6.dp, start = 36.dp), color = Muted,
                                style = MaterialTheme.typography.labelSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                        Row(Modifier.padding(top = 10.dp, start = 28.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            GreenPill(stringResource(R.string.retry), Icons.Filled.Refresh, onRetry)
                            if (!video.direct) PillAction(stringResource(R.string.open_in_youtube), null, onOpenExternally)
                        }
                    }
                }
            }
            item {
                Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp)) {
                    Text(info?.title?.ifBlank { null } ?: video.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    val meta = listOfNotNull(
                        viewsLabel(info?.views?.takeIf { it >= 0 } ?: video.views).ifBlank { null },
                        uploadedText(info?.uploaded?.ifBlank { null } ?: video.uploaded).ifBlank { null }
                    ).joinToString(" • ")
                    if (meta.isNotBlank()) Text(meta, Modifier.padding(top = 4.dp), color = Muted,
                        style = MaterialTheme.typography.bodySmall)
                }
            }
            if (video.channel.isNotBlank()) item {
                Row(Modifier.fillMaxWidth().clickable(enabled = video.channelUrl.isNotBlank(), onClick = onChannel)
                    .padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Avatar(video.channel, info?.avatar?.ifBlank { null } ?: video.avatar, 42.dp)
                    Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                        Text(video.channel, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val subscribers = info?.subscribers ?: -1
                        if (subscribers >= 0) Text(stringResource(R.string.subscribers_count, compactNumber(subscribers)),
                            color = Muted, style = MaterialTheme.typography.bodySmall)
                    }
                    if (video.channelUrl.isNotBlank()) {
                        if (subscribed) PillAction(stringResource(R.string.following), Icons.Filled.Check, onSubscribe, active = true)
                        else GreenPill(stringResource(R.string.subscribe), null, onSubscribe)
                    }
                }
            }
            item {
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val likes = info?.likes ?: -1
                    if (likes >= 0) PillAction(compactNumber(likes), Icons.Filled.ThumbUp, {})
                    PillAction(stringResource(if (favourite) R.string.saved else R.string.favourite),
                        if (favourite) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder, onFavourite, active = favourite)
                    PillAction(stringResource(R.string.share), Icons.Filled.Share, onShare)
                    if (player != null && !failed) {
                        PillAction(stringResource(R.string.fullscreen), null, onFullscreen)
                        PillAction(stringResource(R.string.background_audio), null, onBackground)
                        Surface(shape = CircleShape, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                            PlaybackSettingsButton(player, playback,
                                ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurface), quality)
                        }
                    }
                }
            }
            val description = info?.description?.ifBlank { null } ?: video.description
            if (description.isNotBlank()) item {
                Surface(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                    shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    onClick = { expanded = !expanded }) {
                    Column(Modifier.padding(14.dp)) {
                        val shown = if (expanded) description
                        else description.lines().map(String::trim).filter { it.isNotEmpty() && it.trim('.', '…').isNotEmpty() }
                            .joinToString("\n")
                        Text(shown, style = MaterialTheme.typography.bodyMedium,
                            maxLines = if (expanded) Int.MAX_VALUE else 3, overflow = TextOverflow.Ellipsis)
                        Text(stringResource(if (expanded) R.string.show_less else R.string.show_more),
                            Modifier.padding(top = 6.dp), fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
            // A video that could not be opened has no comments to show (YouTube reports them as "turned off").
            if (!video.direct && info != null && !failed) item(key = "comments") {
                CommentsTeaser(comments.takeIf { it.url == video.url } ?: CommentFeed(loading = true),
                    onOpen = { showComments = true }, onRetry = onLoadComments)
            }
            val related = info?.related.orEmpty()
            if (related.isNotEmpty()) {
                item {
                    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 16.dp, top = 12.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.up_next), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold)
                        Text(stringResource(R.string.autoplay), color = Muted, style = MaterialTheme.typography.bodySmall)
                        Spacer(Modifier.width(8.dp))
                        Switch(autoplay, onAutoplay, colors = SwitchDefaults.colors(checkedTrackColor = Green,
                            checkedThumbColor = Color.White))
                    }
                }
                items(related, key = { "rel:" + it.url }) { CompactVideoRow(it, { onOpen(it) }) }
            } else if (info == null && !video.direct && !failed) item { SkeletonRows(2) }
        }
    }
}

@Composable
private fun DirectLinkDialog(dismiss: () -> Unit, onOpen: (String, String) -> Unit) {
    var input by rememberSaveableValue("")
    var caption by rememberSaveableValue("")
    val captionUrl = caption.trim()
    val validCaption = captionUrl.isBlank() || runCatching {
        val uri = URI(captionUrl)
        uri.scheme == "https" && !uri.host.isNullOrBlank() && uri.rawUserInfo == null &&
            uri.path.endsWith(".vtt", ignoreCase = true)
    }.getOrDefault(false)
    val youtubeLink = youtubeVideoId(input.trim()) != null
    val valid = youtubeLink || (mediaKind(input.trim()) != null && validCaption)
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(stringResource(R.string.open_link)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.authorized_link))
                OutlinedTextField(input, { input = it }, singleLine = true,
                    label = { Text(stringResource(R.string.media_url)) })
                if (!youtubeLink) OutlinedTextField(caption, { caption = it }, singleLine = true,
                    label = { Text(stringResource(R.string.caption_url)) })
            }
        },
        confirmButton = { TextButton({ onOpen(input.trim(), if (youtubeLink) "" else captionUrl) }, enabled = valid) { Text(stringResource(R.string.play)) } },
        dismissButton = { TextButton(dismiss) { Text(stringResource(R.string.cancel)) } }
    )
}

/** YouTube-style Shorts: full-height vertical pages, swipe up for the next one, tap to pause. */
@Composable
private fun ShortsViewer(
    feed: List<Video>,
    start: Int,
    inTab: Boolean,
    player: Player?,
    playback: Playback,
    loading: Boolean,
    failed: Boolean,
    favourites: List<Video>,
    onPage: (Video) -> Unit,
    onPrefetch: (Video?) -> Unit,
    onNearEnd: () -> Unit,
    onClose: () -> Unit,
    onFavourite: (Video) -> Unit,
    onShare: (Video) -> Unit,
    onChannel: (Video) -> Unit,
    onRetry: () -> Unit
) {
    // The list can grow while scrolling (endless Shorts), so the pager always reads the latest one.
    val latest by rememberUpdatedState(feed)
    val pager = rememberPagerState(initialPage = start.coerceIn(0, feed.lastIndex.coerceAtLeast(0))) { latest.size }
    LaunchedEffect(pager) {
        snapshotFlow { pager.settledPage to latest.size }.collect { (page, size) ->
            latest.getOrNull(page)?.let(onPage)
            onPrefetch(latest.getOrNull(page + 1))
            if (page >= size - 4) onNearEnd()
        }
    }
    // Like YouTube: the screen stays on while Shorts play or load, and may dim once paused. It is set for the
    // whole viewer, not one page's player, so it also holds while swiping to the next Short.
    val view = androidx.compose.ui.platform.LocalView.current
    val awake = !failed && (playback.playing || loading)
    DisposableEffect(view, awake) {
        view.keepScreenOn = awake
        onDispose { view.keepScreenOn = false }
    }
    var progress by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(player, playback.playing, playback.mediaId) {
        while (player != null) {
            val duration = player.duration
            progress = if (duration > 0) (player.currentPosition.toFloat() / duration).coerceIn(0f, 1f) else 0f
            if (!playback.playing) break
            kotlinx.coroutines.delay(200)
        }
    }
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        VerticalPager(pager, Modifier.fillMaxSize(), beyondViewportPageCount = 1, key = { latest[it].url }) { page ->
            val video = latest.getOrNull(page) ?: return@VerticalPager
            val active = page == pager.settledPage
            val playing = active && player != null && playback.mediaId == video.url && !failed
            Box(Modifier.fillMaxSize()) {
                Artwork(video.artwork(), Modifier.fillMaxSize())
                if (playing) AndroidView(
                    factory = { context ->
                        PlayerView(context).apply {
                            useController = false
                            styleSubtitles(15f)
                            setShutterBackgroundColor(android.graphics.Color.TRANSPARENT)
                            this.player = player
                        }
                    },
                    modifier = Modifier.fillMaxSize(),
                    update = {
                        if (it.player !== player) it.player = player
                        it.resizeMode = if (playback.portrait) AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                        else AspectRatioFrameLayout.RESIZE_MODE_FIT
                    },
                    onRelease = { it.player = null }
                )
                // Tap anywhere to pause or resume, as in the YouTube app.
                Box(Modifier.fillMaxSize().clickable(
                    interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                    indication = null
                ) {
                    if (player != null && playing) {
                        if (playback.playing) player.pause() else player.play()
                    }
                })
                Box(Modifier.fillMaxSize().background(Brush.verticalGradient(
                    0f to Color.Black.copy(alpha = .35f), .18f to Color.Transparent, .62f to Color.Transparent,
                    1f to Color.Black.copy(alpha = .8f))))
                if (active && loading && !failed) CircularProgressIndicator(Modifier.align(Alignment.Center), color = Color.White)
                if (playing && !playback.playing && !loading) Icon(Icons.Filled.PlayArrow, null,
                    Modifier.align(Alignment.Center).size(72.dp).clip(CircleShape).background(Color.Black.copy(alpha = .4f))
                        .padding(12.dp), tint = Color.White)
                if (active && failed) Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(stringResource(R.string.playback_error), color = Color.White, textAlign = TextAlign.Center,
                        modifier = Modifier.padding(horizontal = 32.dp))
                    Spacer(Modifier.height(12.dp))
                    GreenPill(stringResource(R.string.retry), Icons.Filled.Refresh, onRetry)
                }
                Column(Modifier.align(Alignment.BottomEnd).padding(end = 10.dp, bottom = 28.dp),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(18.dp)) {
                    val saved = favourites.any { it.url == video.url }
                    ShortsAction(if (saved) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                        stringResource(if (saved) R.string.saved else R.string.favourite), if (saved) Green else Color.White) {
                        onFavourite(video)
                    }
                    ShortsAction(Icons.Filled.Share, stringResource(R.string.share), Color.White) { onShare(video) }
                }
                Column(Modifier.align(Alignment.BottomStart).fillMaxWidth(.8f).padding(start = 14.dp, bottom = 24.dp)) {
                    if (video.channel.isNotBlank()) Row(
                        Modifier.clip(CircleShape).clickable(enabled = video.channelUrl.isNotBlank()) { onChannel(video) }
                            .padding(end = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Avatar(video.channel, video.avatar, 32.dp)
                        Text(video.channel, Modifier.padding(start = 8.dp), color = Color.White, fontWeight = FontWeight.SemiBold,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Text(video.title, Modifier.padding(top = 8.dp), color = Color.White,
                        style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    val views = viewsLabel(video.views)
                    if (views.isNotBlank()) Text(views, color = Color.White.copy(alpha = .75f), style = MaterialTheme.typography.labelSmall)
                }
                if (playing) LinearProgressIndicator({ progress }, Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(2.dp),
                    color = Color.White, trackColor = Color.White.copy(alpha = .25f), drawStopIndicator = {})
            }
        }
        Row(Modifier.fillMaxWidth().statusBarsPadding().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
            if (!inTab) IconButton(onClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back), tint = Color.White) }
            Text(stringResource(R.string.shorts), Modifier.padding(start = if (inTab) 12.dp else 0.dp),
                color = Color.White, style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun ShortsAction(icon: ImageVector, label: String, tint: Color, onClick: () -> Unit) {
    Column(Modifier.clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick).padding(4.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(46.dp).clip(CircleShape).background(Color.Black.copy(alpha = .35f)), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = tint, modifier = Modifier.size(26.dp))
        }
        Text(label, color = Color.White, style = MaterialTheme.typography.labelSmall, maxLines = 1)
    }
}
