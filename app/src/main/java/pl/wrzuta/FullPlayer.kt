@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package pl.wrzuta

import android.view.ViewGroup
import android.view.Window
import androidx.activity.compose.BackHandler
import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioManager
import android.view.GestureDetector
import android.view.MotionEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Settings
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.media3.ui.AspectRatioFrameLayout
import kotlinx.coroutines.delay
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.ui.PlayerView

internal data class Playback(
    val mediaId: String = "",
    val buffering: Boolean = false,
    val title: String = "",
    val playing: Boolean = false,
    val error: Boolean = false,
    val tracks: Tracks = Tracks.EMPTY,
    val speed: Float = 1f,
    val ended: Boolean = false,
    val portrait: Boolean = false
)

@Composable
internal fun rememberPlayback(player: Player?): Playback {
    fun current() = if (player == null) Playback() else Playback(
        mediaId = player.currentMediaItem?.mediaId.orEmpty(),
        buffering = player.playbackState == Player.STATE_BUFFERING,
        title = player.currentMediaItem?.mediaMetadata?.title?.toString().orEmpty(),
        playing = player.playWhenReady && player.playbackState != Player.STATE_ENDED && player.playerError == null,
        error = player.playerError != null,
        tracks = player.currentTracks,
        speed = player.playbackParameters.speed,
        ended = player.playbackState == Player.STATE_ENDED,
        portrait = player.videoSize.height > player.videoSize.width
    )
    var playback by remember(player) { mutableStateOf(current()) }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) {
                playback = current()
            }
        }
        player?.addListener(listener)
        playback = current()
        onDispose { player?.removeListener(listener) }
    }
    return playback
}

/**
 * YouTube-style touch handling on a PlayerView: single tap toggles the controls, double tap on the
 * left/right half seeks 10 s, vertical flings call [onSwipeDown]/[onSwipeUp] and, when
 * [onEdgeScroll] is given, vertical drags on the outer thirds report (left side, fraction of height).
 */
@SuppressLint("ClickableViewAccessibility")
internal fun PlayerView.installGestures(
    player: Player,
    seekLabel: String,
    onHint: (String) -> Unit,
    onSwipeDown: (() -> Unit)?,
    onSwipeUp: (() -> Unit)?,
    onEdgeScroll: ((Boolean, Float) -> Unit)? = null
) {
    val view = this
    val detector = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent) = true

        override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
            if (!view.useController) return false
            if (view.isControllerFullyVisible) view.hideController() else view.showController()
            return true
        }

        override fun onDoubleTap(e: MotionEvent): Boolean {
            val forward = e.x > view.width / 2f
            val target = (player.currentPosition + if (forward) 10_000 else -10_000)
                .coerceIn(0, player.duration.takeIf { it > 0 } ?: Long.MAX_VALUE)
            player.seekTo(target)
            onHint((if (forward) "+" else "−") + seekLabel)
            return true
        }

        private fun edge(x: Float) = onEdgeScroll != null && (x < view.width * .35f || x > view.width * .65f)

        override fun onScroll(first: MotionEvent?, e: MotionEvent, dx: Float, dy: Float): Boolean {
            val start = first ?: return false
            if (!edge(start.x) || kotlin.math.abs(e.y - start.y) < kotlin.math.abs(e.x - start.x)) return false
            onEdgeScroll?.invoke(start.x < view.width / 2f, dy / view.height)
            return true
        }

        override fun onFling(first: MotionEvent?, e: MotionEvent, vx: Float, vy: Float): Boolean {
            val start = first ?: return false
            if (edge(start.x) || kotlin.math.abs(vy) < kotlin.math.abs(vx) * 1.5f || kotlin.math.abs(vy) < 900) return false
            val distance = e.y - start.y
            when {
                distance > view.height * .12f && onSwipeDown != null -> onSwipeDown()
                distance < -view.height * .12f && onSwipeUp != null -> onSwipeUp()
                else -> return false
            }
            return true
        }
    })
    setOnTouchListener { _, event -> detector.onTouchEvent(event) }
}

/**
 * Wraps the session player so the controller shows working ⏮ ⏭ buttons: next plays the first
 * "Up next" video; previous restarts the video, or after the first 3 s… returns to the previous one.
 * Callbacks are read on every press, so they can change without rebuilding the wrapper.
 */
internal fun navigationPlayer(player: Player, next: () -> (() -> Unit)?, previous: () -> (() -> Unit)?): Player =
    object : androidx.media3.common.ForwardingPlayer(player) {
        override fun getAvailableCommands(): Player.Commands = super.getAvailableCommands().buildUpon()
            .addIf(Player.COMMAND_SEEK_TO_NEXT, next() != null)
            .addIf(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM, next() != null)
            .add(Player.COMMAND_SEEK_TO_PREVIOUS)
            .addIf(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM, previous() != null)
            .build()

        override fun isCommandAvailable(command: Int) = availableCommands.contains(command)
        override fun hasNextMediaItem() = next() != null || super.hasNextMediaItem()
        override fun hasPreviousMediaItem() = previous() != null || super.hasPreviousMediaItem()
        override fun seekToNext() = next()?.invoke() ?: super.seekToNext()
        override fun seekToNextMediaItem() = next()?.invoke() ?: super.seekToNextMediaItem()

        override fun seekToPrevious() {
            val back = previous()
            if (back == null || currentPosition > 3_000) seekTo(0) else back()
        }

        override fun seekToPreviousMediaItem() = previous()?.invoke() ?: seekTo(0)
    }

/** Replaces the controller's solid bottom band with a gradient that fades into the picture. */
internal fun PlayerView.fadeControllerBars() {
    findViewById<android.view.View>(androidx.media3.ui.R.id.exo_bottom_bar)?.background =
        android.graphics.drawable.GradientDrawable(
            android.graphics.drawable.GradientDrawable.Orientation.BOTTOM_TOP,
            intArrayOf(0x99000000.toInt(), 0x40000000, 0x00000000)
        )
}

/** Quality choices for progressive YouTube sources; empty when the player picks adaptive tracks itself. */
internal class QualityChoice(val labels: List<String>, val selected: Int, val onSelect: (Int) -> Unit)

@SuppressLint("ClickableViewAccessibility")
@Composable
internal fun FullPlayer(
    player: Player,
    playback: Playback,
    pip: Boolean,
    window: Window,
    quality: QualityChoice?,
    onNext: (() -> Unit)?,
    onPrevious: (() -> Unit)?,
    onClose: () -> Unit,
    onPip: () -> Unit,
    onBackground: () -> Unit,
    onRetry: () -> Unit
) {
    var controls by remember { mutableStateOf(true) }
    var locked by remember { mutableStateOf(false) }
    var blackout by remember { mutableStateOf(false) }
    var zoom by remember { mutableStateOf(false) }
    var brightness by remember { mutableFloatStateOf(window.attributes.screenBrightness.takeIf { it >= 0 } ?: .5f) }
    var brightnessChanged by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var dialog by remember { mutableIntStateOf(0) }
    var hint by remember { mutableStateOf("") }
    var playerView by remember { mutableStateOf<PlayerView?>(null) }
    val nextAction by rememberUpdatedState(onNext)
    val previousAction by rememberUpdatedState(onPrevious)
    val controlled = remember(player) { navigationPlayer(player, { nextAction }, { previousAction }) }
    var volumeSwipe by remember { mutableFloatStateOf(0f) }
    var hintVersion by remember { mutableIntStateOf(0) }
    val protected = (locked || blackout) && !pip
    val context = androidx.compose.ui.platform.LocalContext.current
    val audio = remember { context.getSystemService(Context.AUDIO_SERVICE) as AudioManager }
    val seekLabel = stringResource(R.string.seek_seconds)
    val brightnessLabel = stringResource(R.string.brightness)
    val volumeLabel = stringResource(R.string.volume)
    fun showHint(text: String) {
        hint = text
        hintVersion++
    }
    LaunchedEffect(hintVersion) {
        if (hint.isNotEmpty()) {
            delay(800)
            hint = ""
        }
    }

    // Like YouTube: the title bar and controls fade away 3 s after the last touch while playing.
    LaunchedEffect(controls, menu, dialog, playback.playing, playback.error) {
        if (controls && !menu && dialog == 0 && playback.playing && !playback.error) {
            delay(3000)
            playerView?.hideController()
            controls = false
        }
    }

    DisposableEffect(window, pip) {
        val previous = window.attributes.screenBrightness
        onDispose { window.attributes = window.attributes.apply { screenBrightness = previous } }
    }
    SideEffect {
        if (!pip && brightnessChanged) {
            window.attributes = window.attributes.apply { screenBrightness = brightness }
        }
    }
    BackHandler(!pip) {
        when {
            blackout -> blackout = false
            locked -> locked = false
            else -> onClose()
        }
    }
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(
            factory = { viewContext ->
                PlayerView(viewContext).apply {
                    layoutParams = ViewGroup.LayoutParams(-1, -1)
                    this.player = controlled
                    setFullscreenButtonState(true)
                    setFullscreenButtonClickListener { onClose() }
                    controllerShowTimeoutMs = 3000
                    playerView = this
                    fadeControllerBars()
                    styleSubtitles(18f)
                    // Double tap seeks, swipes on the left/right edge set brightness/volume,
                    // a swipe down in the middle leaves full screen as in the YouTube app.
                    installGestures(player, seekLabel, ::showHint, onSwipeDown = onClose, onSwipeUp = null) { left, delta ->
                        if (left) {
                            brightness = (brightness + delta * 1.4f).coerceIn(.02f, 1f)
                            brightnessChanged = true
                            showHint("$brightnessLabel ${(brightness * 100).toInt()}%")
                        } else {
                            volumeSwipe += delta
                            if (kotlin.math.abs(volumeSwipe) > .06f) {
                                val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                                val volume = (audio.getStreamVolume(AudioManager.STREAM_MUSIC) + if (volumeSwipe > 0) 1 else -1)
                                    .coerceIn(0, max)
                                audio.setStreamVolume(AudioManager.STREAM_MUSIC, volume, 0)
                                volumeSwipe = 0f
                                showHint("$volumeLabel $volume/$max")
                            }
                        }
                    }
                }
            },
            modifier = Modifier.fillMaxSize(),
            update = {
                if (it.player !== controlled) it.player = controlled
                it.useController = !pip && !protected
                it.keepScreenOn = !pip
                it.resizeMode = if (zoom) AspectRatioFrameLayout.RESIZE_MODE_ZOOM else AspectRatioFrameLayout.RESIZE_MODE_FIT
                it.setControllerVisibilityListener(PlayerView.ControllerVisibilityListener { visibility ->
                    controls = visibility == android.view.View.VISIBLE
                })
            },
            onRelease = { it.player = null }
        )
        if (hint.isNotEmpty() && !pip) Text(
            hint, Modifier.align(Alignment.Center).clip(RoundedCornerShape(20.dp)).background(Color.Black.copy(alpha = .65f))
                .padding(horizontal = 18.dp, vertical = 10.dp),
            color = Color.White, fontWeight = FontWeight.Bold
        )
        if (protected) {
            Box(
                Modifier.fillMaxSize().background(if (blackout) Color.Black else Color.Transparent)
                    .clickable(interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                        indication = null, onClick = {}),
                contentAlignment = Alignment.Center
            ) {
                TextButton({
                    if (blackout) blackout = false else locked = false
                }, colors = whiteButtons()) {
                    Text(stringResource(if (blackout) R.string.restore_screen else R.string.unlock))
                }
            }
        } else if (!pip && (controls || playback.error)) {
            Column(Modifier.fillMaxWidth().align(Alignment.TopCenter)
                .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = .75f), Color.Transparent)))
                .statusBarsPadding().padding(horizontal = 4.dp, vertical = 4.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.minimize), tint = Color.White) }
                    Text(playback.title, Modifier.weight(1f), color = Color.White, maxLines = 1,
                        overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
                    TextButton(onPip, colors = whiteButtons()) { Text(stringResource(R.string.pip)) }
                    Box {
                        IconButton({ menu = true }) { Icon(Icons.Filled.Settings, stringResource(R.string.playback_settings), tint = Color.White) }
                        DropdownMenu(menu, { menu = false }) {
                            val options = listOf(R.string.quality, R.string.captions, R.string.speed, R.string.audio_track)
                            options.forEach { option ->
                                DropdownMenuItem(
                                    text = { Text(stringResource(option)) },
                                    trailingIcon = {
                                        when (option) {
                                            R.string.quality -> qualityLabel(playback, quality)?.let { Text(it) }
                                            R.string.speed -> Text("${playback.speed}×")
                                        }
                                    },
                                    onClick = { menu = false; dialog = option }
                                )
                            }
                            HorizontalDivider()
                            DropdownMenuItem(text = { Text(stringResource(if (zoom) R.string.fit_screen else R.string.fill_screen)) },
                                onClick = { menu = false; zoom = !zoom })
                            DropdownMenuItem(text = { Text(stringResource(R.string.brightness)) },
                                onClick = { menu = false; dialog = R.string.brightness })
                            DropdownMenuItem(text = { Text(stringResource(R.string.amoled)) },
                                onClick = { menu = false; blackout = true })
                            DropdownMenuItem(text = { Text(stringResource(R.string.touch_lock)) },
                                onClick = { menu = false; locked = true })
                            DropdownMenuItem(text = { Text(stringResource(R.string.background_audio)) },
                                onClick = { menu = false; onBackground() })
                        }
                    }
                }
                if (playback.error) Row(Modifier.padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.playback_error), Modifier.weight(1f), color = Color.White)
                    TextButton(onRetry, colors = whiteButtons()) { Text(stringResource(R.string.retry)) }
                }
            }
        }
    }
    if (!pip && dialog == R.string.brightness) AlertDialog(
        onDismissRequest = { dialog = 0 },
        title = { Text(stringResource(R.string.brightness)) },
        text = {
            Slider(brightness, {
                brightness = it
                brightnessChanged = true
            }, valueRange = .02f..1f)
        },
        confirmButton = { TextButton({ dialog = 0 }) { Text(stringResource(R.string.close)) } }
    )
    if (!pip && dialog != 0 && dialog != R.string.brightness) PlaybackChoiceDialog(player, playback, dialog, quality) { dialog = 0 }
}

private fun qualityLabel(playback: Playback, quality: QualityChoice?): String? =
    quality?.labels?.getOrNull(quality.selected)
        ?: playback.tracks.groups.firstOrNull { it.type == C.TRACK_TYPE_VIDEO && it.isSelected }
            ?.let { group -> (0 until group.length).firstOrNull(group::isTrackSelected)?.let(group::getTrackFormat) }
            ?.height?.takeIf { it > 0 }?.let { "${it}p" }

@Composable
internal fun PlaybackSettingsButton(
    player: Player,
    playback: Playback = rememberPlayback(player),
    colors: ButtonColors = ButtonDefaults.textButtonColors(),
    quality: QualityChoice? = null
) {
    var expanded by remember { mutableStateOf(false) }
    var selected by remember { mutableIntStateOf(0) }
    Box {
        TextButton({ expanded = true }, colors = colors) { Text(stringResource(R.string.playback_settings)) }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            listOf(R.string.quality, R.string.captions, R.string.speed, R.string.audio_track).forEach { option ->
                DropdownMenuItem(
                    text = { Text(stringResource(option)) },
                    trailingIcon = {
                        when (option) {
                            R.string.quality -> qualityLabel(playback, quality)?.let { Text(it) }
                            R.string.speed -> Text("${playback.speed}×")
                        }
                    },
                    onClick = { expanded = false; selected = option }
                )
            }
        }
    }
    if (selected != 0) PlaybackChoiceDialog(player, playback, selected, quality) { selected = 0 }
}

@Composable
private fun PlaybackChoiceDialog(player: Player, playback: Playback, selected: Int, quality: QualityChoice?, done: () -> Unit) {
    AlertDialog(
        onDismissRequest = done,
        title = { Text(stringResource(selected)) },
        text = {
            when {
                selected == R.string.speed -> Column {
                    listOf(.25f, .5f, .75f, 1f, 1.25f, 1.5f, 1.75f, 2f).forEach { rate ->
                        TextButton({ player.setPlaybackSpeed(rate); done() }) {
                            Text(if (playback.speed == rate) "✓ ${rate}×" else "${rate}×")
                        }
                    }
                }
                selected == R.string.quality && quality != null && quality.labels.size > 1 -> Column {
                    quality.labels.forEachIndexed { index, label ->
                        TextButton({ quality.onSelect(index); done() }) {
                            Text(if (index == quality.selected) "✓ $label" else label)
                        }
                    }
                }
                else -> {
                    val type = when (selected) {
                        R.string.quality -> C.TRACK_TYPE_VIDEO
                        R.string.captions -> C.TRACK_TYPE_TEXT
                        else -> C.TRACK_TYPE_AUDIO
                    }
                    TrackChoices(player, playback.tracks, type, done)
                }
            }
        },
        confirmButton = { TextButton(done) { Text(stringResource(R.string.close)) } }
    )
}

@Composable
private fun whiteButtons() = ButtonDefaults.textButtonColors(contentColor = Color.White)

/** "Polski", "English (automatyczne)" instead of raw codes such as "en". */
private fun trackName(format: androidx.media3.common.Format): String? {
    format.label?.takeIf(String::isNotBlank)?.let { return it }
    val tag = format.language?.takeIf { it.isNotBlank() && it != "und" } ?: return null
    val locale = java.util.Locale.forLanguageTag(tag)
    return locale.getDisplayName(locale).replaceFirstChar { it.titlecase(locale) }
}

@Composable
private fun TrackChoices(player: Player, tracks: Tracks, type: Int, done: () -> Unit) {
    val text = type == C.TRACK_TYPE_TEXT
    val choices = tracks.groups.filter { it.type == type }.flatMap { group ->
        (0 until group.length).filter(group::isTrackSupported).map { group to it }
    }.distinctBy { (group, index) -> if (type == C.TRACK_TYPE_VIDEO) "$group$index" else trackName(group.getTrackFormat(index)) }
    fun setTrack(disabled: Boolean, override: TrackSelectionOverride? = null) {
        val builder = player.trackSelectionParameters.buildUpon()
            .clearOverridesOfType(type)
            .setTrackTypeDisabled(type, disabled)
        override?.let(builder::setOverrideForType)
        // The chosen caption language carries over to the next videos, as on YouTube.
        if (text && !disabled) builder.setPreferredTextLanguage(
            override?.let { it.mediaTrackGroup.getFormat(it.trackIndices.first()).language }
                ?: java.util.Locale.getDefault().language)
        player.trackSelectionParameters = builder.build()
        done()
    }
    androidx.compose.foundation.lazy.LazyColumn(Modifier.heightIn(max = 360.dp)) {
        item { TextButton({ setTrack(false) }) { Text(stringResource(R.string.automatic)) } }
        if (text) item { TextButton({ setTrack(true) }) { Text(stringResource(R.string.off)) } }
        if (choices.isEmpty() || (choices.size == 1 && !text)) item {
            Text(stringResource(R.string.no_other_tracks))
        }
        items(choices.size) { position ->
            val (group, index) = choices[position]
            val format = group.getTrackFormat(index)
            val label = if (type != C.TRACK_TYPE_VIDEO) trackName(format)
            else listOfNotNull(
                format.height.takeIf { it > 0 }?.let { "${it}p" },
                format.bitrate.takeIf { it > 0 }?.let { "${it / 1000} kbps" }
            ).joinToString(" · ").ifBlank { null }
            TextButton({ setTrack(false, TrackSelectionOverride(group.mediaTrackGroup, index)) }) {
                val name = label ?: stringResource(R.string.track_number, position + 1)
                Text(if (group.isTrackSelected(index)) "✓ $name" else name)
            }
        }
    }
}

/**
 * Readable captions like YouTube's: white text with a shadow on a soft translucent box, at a fixed
 * size. The default size grows with the view's height, which made them huge in portrait full screen.
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal fun PlayerView.styleSubtitles(sizeSp: Float) {
    subtitleView?.apply {
        setApplyEmbeddedStyles(false)
        setApplyEmbeddedFontSizes(false)
        setStyle(androidx.media3.ui.CaptionStyleCompat(
            android.graphics.Color.WHITE, 0xA6000000.toInt(), android.graphics.Color.TRANSPARENT,
            androidx.media3.ui.CaptionStyleCompat.EDGE_TYPE_DROP_SHADOW, android.graphics.Color.BLACK, null))
        setFixedTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, sizeSp)
        setBottomPaddingFraction(.06f)
    }
}
