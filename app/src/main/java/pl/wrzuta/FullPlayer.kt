@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package pl.wrzuta

import android.view.ViewGroup
import android.view.Window
import androidx.activity.compose.BackHandler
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
    val ended: Boolean = false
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
        ended = player.playbackState == Player.STATE_ENDED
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

@Composable
internal fun FullPlayer(player: Player, playback: Playback, pip: Boolean, window: Window,
                        onClose: () -> Unit, onPip: () -> Unit, onBackground: () -> Unit, onRetry: () -> Unit) {
    var controls by remember { mutableStateOf(true) }
    var locked by remember { mutableStateOf(false) }
    var blackout by remember { mutableStateOf(false) }
    var brightness by remember { mutableFloatStateOf(.5f) }
    var brightnessChanged by remember { mutableStateOf(false) }
    var menu by remember { mutableIntStateOf(0) }
    val protected = (locked || blackout) && !pip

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
            factory = { context ->
                PlayerView(context).apply {
                    layoutParams = ViewGroup.LayoutParams(-1, -1)
                    this.player = player
                }
            },
            modifier = Modifier.fillMaxSize(),
            update = {
                it.player = player
                it.useController = !pip && !protected
                it.keepScreenOn = !pip
                it.setControllerVisibilityListener(PlayerView.ControllerVisibilityListener { visibility ->
                    controls = visibility == android.view.View.VISIBLE
                })
            },
            onRelease = { it.player = null }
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
                }, colors = ButtonDefaults.textButtonColors(contentColor = Color.White)) {
                    Text(stringResource(if (blackout) R.string.restore_screen else R.string.unlock))
                }
            }
        } else if (!pip && (controls || playback.error)) {
            Surface(Modifier.fillMaxWidth().align(Alignment.TopCenter), color = Color(0xE5232829), contentColor = Color.White) {
                Column(Modifier.padding(horizontal = 8.dp, vertical = 4.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClose, colors = whiteButtons()) { Text(stringResource(R.string.minimize)) }
                        Text(playback.title, Modifier.weight(1f), maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                        TextButton(onPip, colors = whiteButtons()) { Text(stringResource(R.string.pip)) }
                    }
                    Row(Modifier.horizontalScroll(rememberScrollState())) {
                        PlaybackSettingsButton(player, playback, colors = whiteButtons())
                        TextButton({ menu = R.string.brightness }, colors = whiteButtons()) {
                            Text(stringResource(R.string.brightness))
                        }
                        TextButton({ blackout = true }, colors = whiteButtons()) { Text(stringResource(R.string.amoled)) }
                        TextButton({ locked = true }, colors = whiteButtons()) { Text(stringResource(R.string.touch_lock)) }
                        TextButton(onBackground, colors = whiteButtons()) {
                            Text(stringResource(R.string.background_audio))
                        }
                    }
                    if (playback.error) Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.playback_error), Modifier.weight(1f))
                        TextButton(onRetry, colors = whiteButtons()) {
                            Text(stringResource(R.string.retry))
                        }
                    }
                }
            }
        }
    }
    if (!pip && menu == R.string.brightness) AlertDialog(
        onDismissRequest = { menu = 0 },
        title = { Text(stringResource(menu)) },
        text = {
            Slider(brightness, {
                brightness = it
                brightnessChanged = true
            }, valueRange = .05f..1f)
        },
        confirmButton = { TextButton({ menu = 0 }) { Text(stringResource(R.string.close)) } }
    )
}

@Composable
internal fun PlaybackSettingsButton(
    player: Player,
    playback: Playback = rememberPlayback(player),
    colors: ButtonColors = ButtonDefaults.textButtonColors()
) {
    var expanded by remember { mutableStateOf(false) }
    var selected by remember { mutableIntStateOf(0) }
    val resolution = playback.tracks.groups.firstOrNull { it.type == C.TRACK_TYPE_VIDEO && it.isSelected }
        ?.let { group -> (0 until group.length).firstOrNull(group::isTrackSelected)?.let(group::getTrackFormat) }
        ?.height?.takeIf { it > 0 }
    Box {
        TextButton({ expanded = true }, colors = colors) { Text(stringResource(R.string.playback_settings)) }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            listOf(R.string.quality, R.string.captions, R.string.speed, R.string.audio_track).forEach { option ->
                DropdownMenuItem(
                    text = { Text(stringResource(option)) },
                    trailingIcon = {
                        when (option) {
                            R.string.quality -> resolution?.let { Text("${it}p") }
                            R.string.speed -> Text("${playback.speed}×")
                        }
                    },
                    onClick = { expanded = false; selected = option }
                )
            }
        }
    }
    if (selected != 0) AlertDialog(
        onDismissRequest = { selected = 0 },
        title = { Text(stringResource(selected)) },
        text = {
            if (selected == R.string.speed) {
                Column {
                    listOf(.25f, .5f, .75f, 1f, 1.25f, 1.5f, 1.75f, 2f).forEach { rate ->
                        TextButton({ player.setPlaybackSpeed(rate); selected = 0 }) {
                            Text(if (playback.speed == rate) "✓ ${rate}×" else "${rate}×")
                        }
                    }
                }
            } else {
                val type = when (selected) {
                    R.string.quality -> C.TRACK_TYPE_VIDEO
                    R.string.captions -> C.TRACK_TYPE_TEXT
                    else -> C.TRACK_TYPE_AUDIO
                }
                TrackChoices(player, playback.tracks, type) { selected = 0 }
            }
        },
        confirmButton = { TextButton({ selected = 0 }) { Text(stringResource(R.string.close)) } }
    )
}

@Composable
private fun whiteButtons() = ButtonDefaults.textButtonColors(contentColor = Color.White)

@Composable
private fun TrackChoices(player: Player, tracks: Tracks, type: Int, done: () -> Unit) {
    val text = type == C.TRACK_TYPE_TEXT
    val choices = tracks.groups.filter { it.type == type }.flatMap { group ->
        (0 until group.length).filter(group::isTrackSupported).map { group to it }
    }
    fun setTrack(disabled: Boolean, override: TrackSelectionOverride? = null) {
        val builder = player.trackSelectionParameters.buildUpon()
            .clearOverridesOfType(type)
            .setTrackTypeDisabled(type, disabled)
        override?.let(builder::setOverrideForType)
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
            val label = if (type != C.TRACK_TYPE_VIDEO) format.label ?: format.language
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
