package pl.wrzuta

import java.net.URI
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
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

internal data class StreamCaption(val url: String, val language: String, val auto: Boolean = false)

internal data class PlaybackSource(
    val url: String,
    val kind: MediaKind = MediaKind.PROGRESSIVE,
    val audioUrl: String? = null,
    val captions: List<StreamCaption> = emptyList(),
    val details: VideoDetailsInfo = VideoDetailsInfo(),
    val label: String = "",
    /** Selectable progressive qualities; adaptive (HLS/DASH) sources switch tracks in the player instead. */
    val qualities: List<PlaybackSource> = emptyList(),
    /** Served by a public Piped or Invidious server instead of YouTube. */
    val mirror: Boolean = false
)

/** Extra metadata shown under the player, read from the same request that resolves the stream. */
data class VideoDetailsInfo(
    val title: String = "",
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
    val key = "${Catalog.localeKey}:$id"
    if (recentStreams.get(key) != null || !inFlight.add(key)) return
    prefetchSlots.acquire()
    try {
        youtubeStreams(url)
    } catch (error: InterruptedException) {
        throw error
    } catch (_: Exception) {
    } finally {
        prefetchSlots.release()
        inFlight.remove(key)
    }
}

private val pending = java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.CompletableFuture<PlaybackSource>>()

/**
 * Resolves a YouTube video for playback. A tap on a video that is already being resolved in the
 * background (prefetch) waits for that work instead of starting a second, slower extraction.
 */
internal fun youtubeStreams(url: String, attempt: Int = 0): PlaybackSource {
    val id = youtubeVideoId(url) ?: error("Invalid YouTube video")
    val key = "${Catalog.localeKey}:$id"
    if (attempt != 0) return resolveStreams(id, attempt, key)
    recentStreams.get(key)?.let { return it }
    val mine = java.util.concurrent.CompletableFuture<PlaybackSource>()
    val running = pending.putIfAbsent(key, mine)
    if (running != null) {
        return try {
            running.get(30, java.util.concurrent.TimeUnit.SECONDS)
        } catch (error: InterruptedException) {
            throw error
        } catch (_: Exception) {
            resolveStreams(id, 0, key)
        }
    }
    try {
        return resolveStreams(id, 0, key).also(mine::complete)
    } catch (error: Throwable) {
        mine.completeExceptionally(error)
        throw error
    } finally {
        pending.remove(key, mine)
    }
}

/**
 * Opens the video page. When YouTube refuses this network's address with a bot check (common on
 * mobile data, where one IPv4 address is shared by many users), tries IPv6 and IPv4 on their own.
 */
private fun openStream(id: String): StreamExtractor {
    val url = "https://www.youtube.com/watch?v=$id"
    try {
        return Catalog.streamExtractor(url).also { YouTubeRoute.accepted() }
    } catch (error: Exception) {
        if (error is InterruptedException || !botCheck(error)) throw error
        for (family in YouTubeRoute.alternatives()) {
            try {
                return YouTubeRoute.using(family) { Catalog.streamExtractor(url) }.also { YouTubeRoute.accepted() }
            } catch (interrupted: InterruptedException) {
                throw interrupted
            } catch (_: Exception) {
            }
        }
        YouTubeRoute.blocked()
        throw error
    }
}

/**
 * What the player opens: YouTube's own stream, or, when YouTube refuses this network and [mirrors]
 * are allowed, the same video from the fastest public Piped or Invidious server.
 */
internal suspend fun playableSource(url: String, attempt: Int, mirrors: Boolean): PlaybackSource {
    val id = youtubeVideoId(url) ?: error("Invalid YouTube video")
    val mirrorsFirst = mirrors && YouTubeRoute.recentlyBlocked
    if (mirrorsFirst) Mirrors.find(id, avoidLast = attempt > 0)?.let { return it }
    return try {
        withContext(Dispatchers.IO) {
            // One quiet second try with a fresh request before an error is shown.
            try {
                youtubeStreams(url, attempt)
            } catch (error: Exception) {
                // After a bot check every address was already tried; more requests only prolong the block.
                if (error is CancellationException || blocked(error) || botCheck(error)) throw error
                delay(450)
                youtubeStreams(url, attempt + 1)
            }
        }
    } catch (error: Exception) {
        if (error is CancellationException || !mirrors || mirrorsFirst || !botCheck(error)) throw error
        Mirrors.find(id, avoidLast = attempt > 0) ?: throw error
    }
}

private fun resolveStreams(id: String, attempt: Int, key: String): PlaybackSource {

    // Only request the fields needed to start playback.
    val extractor = openStream(id)
    val info = details(extractor)
    val captions = optional { extractor.getSubtitles(MediaFormat.VTT) }.orEmpty().mapNotNull { track ->
        val captionUrl = track.httpsUrl() ?: return@mapNotNull null
        StreamCaption(captionUrl, track.languageTag, track.isAutoGenerated)
    }
    val hls = optional { extractor.hlsUrl }?.takeIf { it.startsWith("https://") }
    val dash = optional { extractor.dashMpdUrl }?.takeIf { it.startsWith("https://") }
    val adaptive = listOfNotNull(
        hls?.let { PlaybackSource(it, MediaKind.HLS, captions = captions, details = info) },
        dash?.let { PlaybackSource(it, MediaKind.DASH, captions = captions, details = info) }
    )
    // Best sound YouTube offers: Opus (about 160 kbps, the format YouTube's own apps use) before AAC 128 kbps,
    // always from the original-language track.
    val audio = optional { extractor.audioStreams }.orEmpty()
        .filter { it.format in listOf(MediaFormat.WEBMA_OPUS, MediaFormat.M4A) && it.progressiveUrl() != null }
        .maxWithOrNull(compareBy({ it.audioTrackType == null || it.audioTrackType == AudioTrackType.ORIGINAL },
            { it.format == MediaFormat.WEBMA_OPUS }, { it.averageBitrate }))
        ?.progressiveUrl()
    // Every resolution YouTube offers, not only what the adaptive manifest exposes (often capped at 480p):
    // H.264 where available, VP9 for the heights that only exist as WebM.
    val videoOnly = optional { extractor.videoOnlyStreams }.orEmpty()
        .filter { it.height in 1..1440 && it.progressiveUrl() != null && it.format in listOf(MediaFormat.MPEG_4, MediaFormat.WEBM) }
    val paired = if (audio == null) emptyList() else videoOnly
        .groupBy { it.height }.map { (_, streams) ->
            streams.maxWith(compareBy({ it.format == MediaFormat.MPEG_4 }, { it.fps }))
        }
        .sortedByDescending { it.height }
        .map { PlaybackSource(it.progressiveUrl()!!, audioUrl = audio, captions = captions, details = info,
            label = "${it.height}p" + if (it.fps > 30) it.fps.toString() else "") }
    val muxed = optional { extractor.videoStreams }.orEmpty()
        .filter { it.format == MediaFormat.MPEG_4 && it.progressiveUrl() != null }
        .maxByOrNull { it.height }
        ?.let { PlaybackSource(it.progressiveUrl()!!, captions = captions, details = info, label = "${it.height}p") }
    val options = (paired + listOfNotNull(muxed?.takeIf { m -> paired.none { it.label == m.label } }))
        .sortedByDescending { it.label.substringBefore('p').toIntOrNull() ?: 0 }
    // "Auto" (blank label) is the adaptive stream, which starts fastest and adapts to the connection.
    val choices = adaptive.take(1) + options
    // Separate video + Opus audio sounds and looks better than the adaptive stream (AAC, often capped at
    // 480p), so it is the default; Auto stays one tap away and is the fallback.
    if (attempt == 0 && adaptive.isNotEmpty() && options.none { it.audioUrl != null }) {
        return adaptive.first().copy(qualities = choices).also { recentStreams.put(key, it) }
    }
    // Start like YouTube on a phone: 720p H.264 when available, otherwise the best lower quality.
    val preferred = options.firstOrNull { (it.label.substringBefore('p').toIntOrNull() ?: 0) <= 720 } ?: muxed
    val progressive = listOfNotNull(preferred, muxed?.takeIf { it !== preferred }) +
        options.filter { it !== preferred && it !== muxed }
    val variants = if (progressive.firstOrNull()?.audioUrl != null)
        listOf(progressive.first()) + adaptive + progressive.drop(1)
    else adaptive + progressive
    val labelled = variants.map { it.copy(qualities = choices) }
    return chooseVariant(labelled, attempt).also { recentStreams.put(key, it) }
}

private fun details(extractor: StreamExtractor): VideoDetailsInfo {
    val description = optional { extractor.description.plain() }.orEmpty()
    val related = optional { extractor.relatedItems?.items }.orEmpty()
        .filterIsInstance<StreamInfoItem>()
        .map { with(Catalog) { it.video() } }
        .filter { youtubeVideoId(it.url) != null }
    return VideoDetailsInfo(
        title = optional { plainText(extractor.name) }.orEmpty(),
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

/** Errors that another request will not fix: the video itself is restricted or gone. */
internal fun blocked(error: Throwable): Boolean =
    error is org.schabi.newpipe.extractor.exceptions.ContentNotAvailableException && !botCheck(error)

/** A message that says why a YouTube video cannot be played, instead of a generic failure. */
internal fun failureMessage(error: Throwable): Int = if (botCheck(error)) R.string.error_bot_check else when (error) {
    is org.schabi.newpipe.extractor.exceptions.AgeRestrictedContentException -> R.string.error_age_restricted
    is org.schabi.newpipe.extractor.exceptions.GeographicRestrictionException -> R.string.error_region
    is org.schabi.newpipe.extractor.exceptions.PrivateContentException -> R.string.error_private
    is org.schabi.newpipe.extractor.exceptions.ContentNotAvailableException -> R.string.error_unavailable
    is java.io.IOException -> R.string.error_network
    else -> R.string.error_playback_youtube
}
