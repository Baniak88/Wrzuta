package pl.wrzuta

import java.net.URI
import java.util.Locale
import org.schabi.newpipe.extractor.MediaFormat
import org.schabi.newpipe.extractor.stream.AudioTrackType
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.Stream

private val videoIdPattern = Regex("[a-zA-Z0-9_-]{11}")

internal fun youtubeVideoId(url: String): String? {
    val uri = runCatching { URI(url) }.getOrNull() ?: return null
    if (uri.scheme != "https" || uri.rawUserInfo != null || uri.port !in listOf(-1, 443)) return null
    val segments = uri.path.orEmpty().split('/').filter(String::isNotEmpty)
    val id = when (uri.host?.lowercase(Locale.ROOT)) {
        "youtu.be" -> segments.singleOrNull()
        "youtube.com", "www.youtube.com", "m.youtube.com" -> when {
            segments == listOf("watch") -> uri.rawQuery.orEmpty().split('&')
                .singleOrNull { it.startsWith("v=") }?.substringAfter('=')
            segments.size == 2 && segments.first() in listOf("shorts", "live", "embed") -> segments.last()
            else -> null
        }
        else -> null
    }
    return id?.takeIf(videoIdPattern::matches)
}

internal const val SEPARATE_AUDIO_URL = "pl.wrzuta.SEPARATE_AUDIO_URL"

internal data class StreamCaption(val url: String, val language: String)

internal data class PlaybackSource(
    val url: String,
    val kind: MediaKind = MediaKind.PROGRESSIVE,
    val audioUrl: String? = null,
    val captions: List<StreamCaption> = emptyList()
)

internal fun youtubeStreams(url: String, attempt: Int = 0): PlaybackSource {
    val id = youtubeVideoId(url) ?: error("Invalid YouTube video")
    // Initialize NewPipe and the shared downloader before obtaining StreamInfo.
    val info = Catalog.streamInfo("https://www.youtube.com/watch?v=$id")
    val captions = info.subtitles.mapNotNull { track ->
        val captionUrl = track.httpsUrl() ?: return@mapNotNull null
        if (track.format != MediaFormat.VTT) return@mapNotNull null
        StreamCaption(captionUrl, track.languageTag)
    }
    val audio = info.audioStreams
        .filter { it.format == MediaFormat.M4A && it.progressiveUrl() != null }
        .maxWithOrNull(compareBy({ it.audioTrackType == AudioTrackType.ORIGINAL }, { it.averageBitrate }))
        ?.progressiveUrl()
    val pairedVideo = info.videoOnlyStreams
        .filter { it.format == MediaFormat.MPEG_4 && it.height in 1..1080 && it.progressiveUrl() != null }
        .maxByOrNull { it.height }
        ?.progressiveUrl()
    val muxedVideo = info.videoStreams
        .filter { it.format == MediaFormat.MPEG_4 && it.progressiveUrl() != null }
        .maxByOrNull { it.height }
        ?.progressiveUrl()

    val hls = info.hlsUrl?.takeIf { it.startsWith("https://") }
    val dash = info.dashMpdUrl?.takeIf { it.startsWith("https://") }
    val variants = listOfNotNull(
        hls?.let { PlaybackSource(it, MediaKind.HLS, captions = captions) },
        dash?.let { PlaybackSource(it, MediaKind.DASH, captions = captions) },
        pairedVideo?.let { video -> audio?.let { PlaybackSource(video, audioUrl = it, captions = captions) } },
        muxedVideo?.let { PlaybackSource(it, captions = captions) }
    )
    return chooseVariant(variants, attempt)
}

internal fun chooseVariant(variants: List<PlaybackSource>, attempt: Int): PlaybackSource {
    check(variants.isNotEmpty()) { "No playable YouTube video stream" }
    return variants[attempt.mod(variants.size)]
}

private fun Stream.httpsUrl(): String? = content.takeIf { isUrl && it.startsWith("https://") }
private fun Stream.progressiveUrl(): String? = httpsUrl().takeIf { deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP }
