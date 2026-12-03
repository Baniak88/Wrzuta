@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package pl.wrzuta

import android.app.PictureInPictureParams
import android.content.ComponentName
import android.content.Intent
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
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
import coil.compose.AsyncImage
import com.google.common.util.concurrent.ListenableFuture
import java.net.URI

private enum class Tab(val label: Int) {
    HOME(R.string.home), SEARCH(R.string.search), SHORTS(R.string.shorts),
    SUBSCRIPTIONS(R.string.subscriptions), LIBRARY(R.string.library)
}

class MainActivity : ComponentActivity() {
    private val model by viewModels<WrzutaModel>()
    private var controller by mutableStateOf<MediaController?>(null)
    private var pip by mutableStateOf(false)
    private var notice by mutableIntStateOf(0)
    private var backgroundAudio = false
    private lateinit var connection: ListenableFuture<MediaController>

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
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
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (!backgroundAudio && controller?.isPlaying == true) openPip()
    }

    private fun openPip() {
        if (!packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE) ||
            !enterPictureInPictureMode(PictureInPictureParams.Builder().build())
        ) notice = R.string.pip_unavailable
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
        val item = MediaItem.Builder()
            .setUri(source.url)
            .setMediaId(video.url)
            .setMediaMetadata(
                MediaMetadata.Builder().setTitle(video.title).setArtist(video.channel)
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
                .setSelectionFlags(if (caption.language.isBlank()) androidx.media3.common.C.SELECTION_FLAG_DEFAULT else 0)
                .build()
        }
        item.setSubtitleConfigurations(subtitles)
        player.setMediaItem(item.build(), position)
        player.prepare()
        player.play()
        model.watched(video)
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
            2 -> true
            else -> androidx.compose.foundation.isSystemInDarkTheme()
        }
        val scheme = if (dark) darkColorScheme(
            primary = Color(0xFF8AF3CF), surface = Color(0xFF131A1B), background = Color(0xFF0E1415),
            surfaceVariant = Color(0xFF243434)
        ) else lightColorScheme(
            primary = Color(0xFF006C55), surface = Color(0xFFF6FAF7), background = Color(0xFFF6FAF7),
            surfaceVariant = Color(0xFFDCECE5)
        )
        SideEffect {
            val systemBars = WindowCompat.getInsetsController(window, window.decorView)
            systemBars.isAppearanceLightStatusBars = !dark
            systemBars.isAppearanceLightNavigationBars = !dark
        }
        MaterialTheme(colorScheme = scheme) {
            val player = controller
            val playback = rememberPlayback(player)
            var tab by rememberSaveableValue(Tab.HOME.name)
            val current = Tab.valueOf(tab)
            var fullscreen by rememberSaveableValue(false)
            var linkDialog by rememberSaveableValue(false)
            var settings by rememberSaveableValue(false)
            var libraryHistory by rememberSaveableValue(false)
            var channelUrl by rememberSaveableValue("")
            var channelName by rememberSaveableValue("")
            var shortLoaded by remember { mutableStateOf(false) }
            val selected by model.selection.collectAsStateWithLifecycle()
            var retry by remember(selected?.url) { mutableIntStateOf(0) }
            var seekOnRetry by remember { mutableLongStateOf(0) }
            var resolving by remember { mutableStateOf(false) }
            var streamFailed by remember { mutableStateOf(false) }

            LaunchedEffect(selected?.url, player, retry) {
                streamFailed = false
                val video = selected ?: return@LaunchedEffect
                val session = player ?: return@LaunchedEffect
                val position = seekOnRetry
                seekOnRetry = 0
                val attempt = retry
                if (session.currentMediaItem?.mediaId == video.url && session.playerError == null &&
                    session.playbackState != Player.STATE_ENDED) return@LaunchedEffect
                resolving = true
                try {
                    val source = if (video.direct) directSource(video)
                    else withContext(Dispatchers.IO) { youtubeStreams(video.url, attempt) }
                    play(video, source, session, position)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    streamFailed = true
                    fullscreen = false
                } finally {
                    resolving = false
                }
            }
            val retryPlayback = {
                if (selected != null && player != null) {
                    seekOnRetry = if (playback.mediaId == selected?.url) player.currentPosition else 0L
                    retry++
                } else {
                    player?.prepare()
                    player?.play()
                }
                Unit
            }
            val favourites by model.favourites.collectAsStateWithLifecycle(emptyList())
            val history by model.history.collectAsStateWithLifecycle(emptyList())
            val subscriptions by model.subscriptions.collectAsStateWithLifecycle(emptyList())
            val snackbar = remember { SnackbarHostState() }

            LaunchedEffect(notice) {
                if (notice != 0) {
                    snackbar.showSnackbar(getString(notice))
                    notice = 0
                }
            }
            LaunchedEffect(current) {
                if (current == Tab.SHORTS && !shortLoaded) {
                    shortLoaded = true
                    model.refreshShorts()
                }
            }
            DisposableEffect(fullscreen || pip) {
                immersive(fullscreen || pip)
                onDispose { immersive(false) }
            }
            BackHandler(!pip && !fullscreen && (selected != null || channelUrl.isNotEmpty() || current != Tab.HOME)) {
                when {
                    selected != null -> model.selection.value = null
                    channelUrl.isNotEmpty() -> channelUrl = ""
                    else -> tab = Tab.HOME.name
                }
            }
            if ((fullscreen || pip) && player != null && !resolving) {
                FullPlayer(
                    player, playback, pip, window,
                    onClose = { fullscreen = false },
                    onPip = ::openPip,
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
                snackbarHost = { SnackbarHost(snackbar) },
                topBar = {
                    TopAppBar(
                        title = { Text("Wrzuta", fontWeight = FontWeight.ExtraBold) },
                        actions = {
                            TextButton({ linkDialog = true }) { Text(stringResource(R.string.open_link)) }
                            TextButton({ settings = true }) { Text(stringResource(R.string.settings)) }
                        }
                    )
                },
                bottomBar = {
                    Column {
                        if (player != null && playback.title.isNotBlank() && playback.mediaId != selected?.url) {
                            Row(
                                Modifier.fillMaxWidth().background(scheme.surfaceVariant)
                                    .clickable { fullscreen = true }.padding(horizontal = 12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(playback.title, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                TextButton({
                                    if (playback.playing) player.pause()
                                    else {
                                        if (playback.error) player.prepare()
                                        player.play()
                                    }
                                }) { Text(stringResource(if (playback.playing) R.string.pause else R.string.play)) }
                                TextButton({ player.stop(); player.clearMediaItems() }) { Text(stringResource(R.string.close)) }
                            }
                        }
                        NavigationBar {
                            Tab.entries.forEach { item ->
                                NavigationBarItem(
                                    selected = item == current,
                                    onClick = {
                                        tab = item.name
                                        channelUrl = ""
                                        model.selection.value = null
                                    },
                                    icon = {
                                        Text(when (item) {
                                            Tab.HOME -> "⌂"
                                            Tab.SEARCH -> "⌕"
                                            Tab.SHORTS -> "▹"
                                            Tab.SUBSCRIPTIONS -> "◎"
                                            Tab.LIBRARY -> "▣"
                                        }, style = MaterialTheme.typography.titleLarge)
                                    },
                                    label = { Text(stringResource(item.label), maxLines = 1, overflow = TextOverflow.Ellipsis) }
                                )
                            }
                        }
                    }
                }
            ) { insets ->
                Column(Modifier.padding(insets).fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val video = selected
                    when {
                        video != null -> VideoDetails(
                            video, favourites.any { it.url == video.url },
                            subscriptions.any { it.url == video.channelUrl },
                            player = player?.takeIf { playback.mediaId == video.url },
                            loading = resolving || player == null || (playback.mediaId == video.url && playback.buffering),
                            failed = streamFailed || (playback.mediaId == video.url && playback.error),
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
                            onSubscribe = { model.subscribe(video, subscriptions.any { it.url == video.channelUrl }) }
                        )
                        channelUrl.isNotEmpty() -> {
                            val feed by model.uploads.collectAsStateWithLifecycle()
                            TextButton({ channelUrl = "" }) { Text(stringResource(R.string.back)) }
                            Text(channelName, Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.headlineSmall)
                            FeedList(feed, R.string.no_results, { model.openChannel(channelUrl) }) { model.selection.value = it }
                        }
                        else -> when (current) {
                            Tab.HOME -> {
                                val feed by model.home.collectAsStateWithLifecycle()
                                SectionTitle(R.string.home_title)
                                FeedList(feed, R.string.no_results, { model.refreshHome() }) { model.selection.value = it }
                            }
                            Tab.SEARCH -> {
                                val feed by model.search.collectAsStateWithLifecycle()
                                val submittedQuery by model.query.collectAsStateWithLifecycle()
                                val recent by model.recentSearches.collectAsStateWithLifecycle()
                                var searchText by rememberSaveableValue(submittedQuery)
                                var filter by rememberSaveableValue(0)
                                val keyboard = LocalSoftwareKeyboardController.current
                                val submit = { keyboard?.hide(); model.searchFor(searchText); Unit }
                                OutlinedTextField(
                                    searchText, { searchText = it },
                                    Modifier.fillMaxWidth().padding(horizontal = 16.dp), singleLine = true,
                                    label = { Text(stringResource(R.string.search_hint)) },
                                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                    keyboardActions = KeyboardActions(onSearch = { submit() }),
                                    trailingIcon = { TextButton(submit) { Text(stringResource(R.string.search)) } }
                                )
                                if (recent.isNotEmpty() && (searchText.isBlank() || submittedQuery.isBlank())) {
                                    Row(
                                        Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        recent.forEach { term ->
                                            SuggestionChip(
                                                onClick = { searchText = term; keyboard?.hide(); model.searchFor(term) },
                                                label = { Text(term, maxLines = 1) }
                                            )
                                        }
                                    }
                                }
                                if (feed.videos.isNotEmpty()) {
                                    Row(
                                        Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        listOf(R.string.all_results, R.string.videos_only, R.string.shorts).forEachIndexed { index, label ->
                                            FilterChip(
                                                selected = filter == index,
                                                onClick = { filter = index },
                                                label = { Text(stringResource(label)) }
                                            )
                                        }
                                    }
                                }
                                val shown = when (filter) {
                                    1 -> feed.copy(videos = feed.videos.filterNot(Video::shorts))
                                    2 -> feed.copy(videos = feed.videos.filter(Video::shorts))
                                    else -> feed
                                }
                                FeedList(
                                    shown,
                                    if (submittedQuery.isBlank()) R.string.search_empty else R.string.no_results,
                                    { model.searchFor(searchText) }
                                ) { model.selection.value = it }
                            }
                            Tab.SHORTS -> {
                                val feed by model.shorts.collectAsStateWithLifecycle()
                                SectionTitle(R.string.shorts)
                                FeedList(feed, R.string.no_results, { model.refreshShorts() }, portrait = true) {
                                    model.selection.value = it
                                }
                            }
                            Tab.SUBSCRIPTIONS -> {
                                SectionTitle(R.string.subscriptions)
                                if (subscriptions.isEmpty()) {
                                    Text(stringResource(R.string.subscriptions_empty), Modifier.padding(16.dp))
                                }
                                LazyColumn(contentPadding = PaddingValues(horizontal = 16.dp)) {
                                    items(subscriptions, key = Subscription::url) { channel ->
                                        ListItem(
                                            headlineContent = { Text(channel.name) },
                                            modifier = Modifier.clickable {
                                                channelUrl = channel.url
                                                channelName = channel.name
                                                model.openChannel(channel.url)
                                            },
                                            trailingContent = {
                                                TextButton({ model.removeSubscription(channel.url) }) {
                                                    Text(stringResource(R.string.unsubscribe))
                                                }
                                            }
                                        )
                                    }
                                }
                            }
                            Tab.LIBRARY -> {
                                var confirmClear by remember { mutableStateOf(false) }
                                SectionTitle(R.string.library)
                                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    FilterChip(!libraryHistory, { libraryHistory = false }, { Text(stringResource(R.string.favourites)) })
                                    FilterChip(libraryHistory, { libraryHistory = true }, { Text(stringResource(R.string.history)) })
                                    if (libraryHistory && history.isNotEmpty()) {
                                        TextButton({ confirmClear = true }) { Text(stringResource(R.string.clear_history)) }
                                    }
                                }
                                FeedList(Feed(if (libraryHistory) history else favourites), R.string.library_empty, {}) {
                                    model.selection.value = it
                                }
                                if (confirmClear) AlertDialog(
                                    onDismissRequest = { confirmClear = false },
                                    title = { Text(stringResource(R.string.clear_history)) },
                                    text = { Text(stringResource(R.string.clear_confirm)) },
                                    confirmButton = {
                                        TextButton({ model.clearHistory(); confirmClear = false }) {
                                            Text(stringResource(R.string.clear_history))
                                        }
                                    },
                                    dismissButton = { TextButton({ confirmClear = false }) { Text(stringResource(R.string.cancel)) } }
                                )
                            }
                        }
                    }
                }
            }

            if (settings) ThemeDialog(theme, model::setTheme) { settings = false }
            if (linkDialog) DirectLinkDialog({ linkDialog = false }) { url, caption ->
                val id = youtubeVideoId(url)
                val title = if (id == null) URI(url).path.substringAfterLast('/').ifBlank { getString(R.string.direct_stream) }
                else getString(R.string.youtube_video)
                player?.pause()
                model.selection.value = Video(url, title, direct = id == null, captionUrl = caption,
                    shorts = id != null && URI(url).path.startsWith("/shorts/"))
                linkDialog = false
            }
        }
    }
}

@Composable
private fun <T> rememberSaveableValue(value: T): MutableState<T> =
    androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(value) }

@Composable
private fun SectionTitle(label: Int) {
    Text(stringResource(label), Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.headlineMedium,
        fontWeight = FontWeight.Bold)
}

@Composable
private fun FeedList(feed: Feed, empty: Int, onRetry: () -> Unit, portrait: Boolean = false, onOpen: (Video) -> Unit) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (feed.loading) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        if (feed.failed) item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.catalog_error), Modifier.weight(1f))
                TextButton(onRetry) { Text(stringResource(R.string.retry)) }
            }
        }
        if (feed.videos.isEmpty() && !feed.loading && !feed.failed) item { Text(stringResource(empty)) }
        items(feed.videos, key = Video::url) { video ->
            ElevatedCard(onClick = { onOpen(video) }, modifier = Modifier.fillMaxWidth()) {
                VideoArtwork(video, if (portrait) 1.25f else 16f / 9f, playBadge = true)
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(video.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (video.channel.isNotBlank()) Text(video.channel, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

@Composable
private fun VideoArtwork(video: Video, ratio: Float, playBadge: Boolean = false) {
    Box(Modifier.fillMaxWidth().aspectRatio(ratio).background(MaterialTheme.colorScheme.surfaceVariant)) {
        if (video.url == Catalog.sample.url || video.image.isNotBlank()) AsyncImage(
            model = if (video.url == Catalog.sample.url) R.drawable.bunny_frame else video.image, contentDescription = null,
            modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop
        )
        if (playBadge) Surface(
            Modifier.align(Alignment.Center), shape = androidx.compose.foundation.shape.CircleShape,
            color = Color.Black.copy(alpha = .62f), contentColor = Color.White
        ) {
            Text("▶", Modifier.padding(horizontal = 14.dp, vertical = 8.dp))
        }
        val duration = durationLabel(video.duration)
        if (duration.isNotBlank()) Text(
            duration, Modifier.align(Alignment.BottomEnd).padding(8.dp)
                .background(Color.Black.copy(alpha = .8f)).padding(horizontal = 6.dp, vertical = 2.dp),
            color = Color.White, style = MaterialTheme.typography.labelMedium
        )
    }
}

@Composable
private fun VideoDetails(
    video: Video,
    favourite: Boolean,
    subscribed: Boolean,
    player: Player?,
    loading: Boolean,
    failed: Boolean,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    onFullscreen: () -> Unit,
    onBackground: () -> Unit,
    onShare: () -> Unit,
    onFavourite: () -> Unit,
    onSubscribe: () -> Unit
) {
    LazyColumn(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            TextButton(onBack) { Text(stringResource(R.string.back)) }
            val ratio = if (video.shorts) .78f else 16f / 9f
            Surface(shape = MaterialTheme.shapes.large) {
                Box {
                    if (player == null || failed) VideoArtwork(video, ratio)
                    else AndroidView(
                        factory = { context -> PlayerView(context) },
                        modifier = Modifier.fillMaxWidth().aspectRatio(ratio),
                        onRelease = { it.player = null },
                        update = { if (it.player !== player) it.player = player }
                    )
                    if (loading && !failed) CircularProgressIndicator(
                        Modifier.align(Alignment.Center), color = Color.White
                    )
                }
            }
        }
        if (failed) item {
            Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.errorContainer) {
                Row(Modifier.fillMaxWidth().padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.playback_error), Modifier.weight(1f))
                    TextButton(onRetry) { Text(stringResource(R.string.retry)) }
                }
            }
        }
        item {
            Text(video.title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            if (video.channel.isNotBlank()) Text(video.channel, style = MaterialTheme.typography.titleSmall)
        }
        if (player != null && !failed) item {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onFullscreen) { Text(stringResource(R.string.fullscreen)) }
                FilledTonalButton(onBackground) { Text(stringResource(R.string.background_audio)) }
                PlaybackSettingsButton(player)
            }
        }
        item {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onFavourite) { Text(stringResource(if (favourite) R.string.unfavourite else R.string.favourite)) }
                OutlinedButton(onShare) { Text(stringResource(R.string.share)) }
                if (video.channelUrl.isNotBlank()) OutlinedButton(onSubscribe) {
                    Text(stringResource(if (subscribed) R.string.unsubscribe else R.string.subscribe))
                }
            }
        }
        if (video.description.isNotBlank()) item { Text(video.description) }
    }
}

@Composable
private fun ThemeDialog(theme: Int, onTheme: (Int) -> Unit, dismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(stringResource(R.string.theme)) },
        text = {
            Column {
                listOf(R.string.system, R.string.light, R.string.dark).forEachIndexed { index, label ->
                    Row(Modifier.fillMaxWidth().clickable { onTheme(index) }, verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(theme == index, onClick = null, modifier = Modifier.padding(12.dp))
                        Text(stringResource(label))
                    }
                }
            }
        },
        confirmButton = { TextButton(dismiss) { Text(stringResource(R.string.close)) } }
    )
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
