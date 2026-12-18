@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package pl.wrzuta

import android.app.PendingIntent
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService

class PlaybackService : MediaSessionService() {
    private var session: MediaSession? = null

    override fun onCreate() {
        super.onCreate()
        val audio = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
            .build()
        watchNetwork()
        // Short range requests keep YouTube downloads at full speed (see ChunkedDataSource). The player
        // shares the extractor's address family: stream URLs only work from the address that got them.
        val data = ChunkedDataSource.Factory(
            androidx.media3.datasource.DefaultDataSource.Factory(
                this,
                androidx.media3.datasource.okhttp.OkHttpDataSource.Factory(YouTubeRoute.playerClient)
            )
        )
        val sources = DefaultMediaSourceFactory(data)
        val player = ExoPlayer.Builder(this)
            .setLoadControl(DefaultLoadControl.Builder()
                .setBufferDurationsMs(18_000, 40_000, 1_000, 3_000)
                .setBackBuffer(10_000, false)
                .build())
            .setSeekBackIncrementMs(10_000)
            .setSeekForwardIncrementMs(10_000)
            .setMediaSourceFactory(object : MediaSource.Factory by sources {
                override fun createMediaSource(mediaItem: MediaItem): MediaSource {
                    val video = sources.createMediaSource(mediaItem)
                    val audioUri = mediaItem.mediaMetadata.extras?.getString(SEPARATE_AUDIO_URL)
                        ?: return video
                    val audio = sources.createMediaSource(MediaItem.fromUri(audioUri))
                    return MergingMediaSource(true, true, video, audio)
                }
            })
            .setAudioAttributes(audio, true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .build()
        val controls = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        session = MediaSession.Builder(this, player).setSessionActivity(controls).build()
    }

    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    /** Forgets the IPv6/IPv4 fallback when the phone switches network, e.g. from mobile data to Wi-Fi. */
    private fun watchNetwork() {
        val connectivity = getSystemService(ConnectivityManager::class.java) ?: return
        val callback = object : ConnectivityManager.NetworkCallback() {
            private var current: Network? = null

            override fun onAvailable(network: Network) {
                if (current != null && current != network) YouTubeRoute.networkChanged()
                current = network
            }
        }
        if (runCatching { connectivity.registerDefaultNetworkCallback(callback) }.isSuccess) networkCallback = callback
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    override fun onDestroy() {
        networkCallback?.let { callback ->
            runCatching { getSystemService(ConnectivityManager::class.java)?.unregisterNetworkCallback(callback) }
        }
        networkCallback = null
        session?.run {
            player.release()
            release()
        }
        session = null
        super.onDestroy()
    }
}
