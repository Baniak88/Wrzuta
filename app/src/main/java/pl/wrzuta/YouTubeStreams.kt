package pl.wrzuta

import java.net.URI
import java.util.Locale
import org.schabi.newpipe.extractor.MediaFormat
import org.schabi.newpipe.extractor.stream.AudioTrackType
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.Stream
import org.schabi.newpipe.extractor.stream.StreamExtractor
import org.schabi.newpipe.extractor.stream.StreamInfoItem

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
    val captions: List<StreamCaption> = emptyList(),
    val details: VideoDetailsInfo = VideoDetailsInfo(),
    val label: String = "",
    /** Selectable progressive qualities; adaptive (HLS/DASH) sources switch tracks in the player instead. */
    val qualities: List<PlaybackSource> = emptyList()
)

/** Extra metadata shown under the player, read from the same request that resolves the stream. */
data class VideoDetailsInfo(
    val views: Long = -1,
    val likes: Long = -1,
    val uploaded: String = "",
    val description: String = "",
    val avatar: String = "",
    val subscribers: Long = -1,
    val related: List<Video> = emptyList()
)

// Stream URLs stay valid for hours; keeping them a few minutes makes reopening and autoplay instant.
private val recentStreams = RecentResults<String, PlaybackSource>(24, 15 * 60_000L)
private val prefetchSlots = java.util.concurrent.Semaphore(2)
private val inFlight = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

/** Resolve a video ahead of time (e.g. the next autoplay item) so that it starts without waiting. */
internal fun prefetchStream(url: String) {
    val id = youtubeVideoId(url) ?: return
    if (recentStreams.get(id) != null || !inFlight.add(id)) return
    prefetchSlots.acquire()
    try {
        youtubeStreams(url)
    } catch (error: InterruptedException) {
        throw error
    } catch (_: Exception) {
    } finally {
        prefetchSlots.release()
        inFlight.remove(id)
    }
}

private val pending = java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.CompletableFuture<PlaybackSource>>()

/**
 * Resolves a YouTube video for playback. A tap on a video that is already being resolved in the
 * background (prefetch) waits for that work instead of starting a second, slower extraction.
 */
internal fun youtubeStreams(url: String, attempt: Int = 0): PlaybackSource {
    val id = youtubeVideoId(url) ?: error("Invalid YouTube video")
    if (attempt != 0) return resolveStreams(id, attempt)
    recentStreams.get(id)?.let { return it }
    val mine = java.util.concurrent.CompletableFuture<PlaybackSource>()
    val running = pending.putIfAbsent(id, mine)
    if (running != null) {
        return try {
            running.get(30, java.util.concurrent.TimeUnit.SECONDS)
        } catch (error: InterruptedException) {
            throw error
        } catch (_: Exception) {
            resolveStreams(id, 0)
        }
    }
    try {
        return resolveStreams(id, 0).also(mine::complete)
    } catch (error: Throwable) {
        mine.completeExceptionally(error)
        throw error
    } finally {
        pending.remove(id, mine)
    }
}

private fun resolveStreams(id: String, attempt: Int): PlaybackSource {

    // Only request the fields needed to start playback.
    val extractor = Catalog.streamExtractor("https://www.youtube.com/watch?v=$id")
    val info = details(extractor)
    val captions = optional { extractor.getSubtitles(MediaFormat.VTT) }.orEmpty().mapNotNull { track ->
        val captionUrl = track.httpsUrl() ?: return@mapNotNull null
        StreamCaption(captionUrl, track.languageTag)
    }
    val hls = optional { extractor.hlsUrl }?.takeIf { it.startsWith("https://") }
    val dash = optional { extractor.dashMpdUrl }?.takeIf { it.startsWith("https://") }
    val adaptive = listOfNotNull(
        hls?.let { PlaybackSource(it, MediaKind.HLS, captions = captions, details = info) },
        dash?.let { PlaybackSource(it, MediaKind.DASH, captions = captions, details = info) }
    )
    if (attempt == 0 && adaptive.isNotEmpty()) {
        return adaptive.first().also { recentStreams.put(id, it) }
    }

    val audio = optional { extractor.audioStreams }.orEmpty()
        .filter { it.format == MediaFormat.M4A && it.progressiveUrl() != null }
        .maxWithOrNull(compareBy({ it.audioTrackType == AudioTrackType.ORIGINAL }, { it.averageBitrate }))
        ?.progressiveUrl()
    val paired = if (audio == null) emptyList() else optional { extractor.videoOnlyStreams }.orEmpty()
        .filter { it.format == MediaFormat.MPEG_4 && it.height in 1..1080 && it.progressiveUrl() != null }
        .groupBy { it.height }.map { (_, streams) -> streams.maxBy { it.fps } }
        .sortedByDescending { it.height }
        .map { PlaybackSource(it.progressiveUrl()!!, audioUrl = audio, captions = captions, details = info,
            label = "${it.height}p" + if (it.fps > 30) it.fps.toString() else "") }
    val muxed = optional { extractor.videoStreams }.orEmpty()
        .filter { it.format == MediaFormat.MPEG_4 && it.progressiveUrl() != null }
        .maxByOrNull { it.height }
        ?.let { PlaybackSource(it.progressiveUrl()!!, captions = captions, details = info, label = "${it.height}p") }
    val options = (paired + listOfNotNull(muxed?.takeIf { m -> paired.none { it.label == m.label } }))
        .sortedByDescending { it.label.substringBefore('p').toIntOrNull() ?: 0 }
    // Start like YouTube on a phone: 720p when available, otherwise the best lower quality.
    val preferred = paired.firstOrNull { (it.label.substringBefore('p').toIntOrNull() ?: 0) <= 720 } ?: muxed
    val progressive = listOfNotNull(preferred, muxed?.takeIf { it !== preferred }) +
        options.filter { it !== preferred && it !== muxed }
    val variants = adaptive + progressive.map { it.copy(qualities = options) }
    return chooseVariant(variants, attempt).also { recentStreams.put(id, it) }
}

private fun details(extractor: StreamExtractor): VideoDetailsInfo {
    val description = optional { extractor.description }?.let { text ->
        if (Regex("</?(a|br|b|i|p|span)\\b", RegexOption.IGNORE_CASE).containsMatchIn(text.content)) {
            androidx.core.text.HtmlCompat.fromHtml(text.content, androidx.core.text.HtmlCompat.FROM_HTML_MODE_LEGACY).toString()
        } else text.content
    }.orEmpty().trim()
    val related = optional { extractor.relatedItems?.items }.orEmpty()
        .filterIsInstance<StreamInfoItem>()
        .map { with(Catalog) { it.video() } }
        .filter { youtubeVideoId(it.url) != null }
    return VideoDetailsInfo(
        views = optional { extractor.viewCount } ?: -1,
        likes = optional { extractor.likeCount } ?: -1,
        uploaded = uploadedLabel(optional { extractor.uploadDate?.offsetDateTime()?.toInstant()?.toEpochMilli() },
            optional { extractor.textualUploadDate }),
        description = description,
        avatar = optional { extractor.uploaderAvatars.bestImage(88) }.orEmpty(),
        subscribers = optional { extractor.uploaderSubscriberCount } ?: -1,
        related = related
    )
}

private inline fun <T> optional(value: () -> T): T? = try {
    value()
} catch (error: InterruptedException) {
    throw error
} catch (_: Exception) {
    null
}

internal fun chooseVariant(variants: List<PlaybackSource>, attempt: Int): PlaybackSource {
    check(variants.isNotEmpty()) { "No playable YouTube video stream" }
    return variants[attempt.mod(variants.size)]
}

private fun Stream.httpsUrl(): String? = content.takeIf { isUrl && it.startsWith("https://") }
private fun Stream.progressiveUrl(): String? = httpsUrl().takeIf { deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP }
