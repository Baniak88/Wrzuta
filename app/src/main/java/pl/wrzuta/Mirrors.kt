package pl.wrzuta

import java.io.IOException
import java.net.URI
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject

internal enum class MirrorKind { PIPED, INVIDIOUS }

internal data class Mirror(val kind: MirrorKind, val base: String)

/**
 * Public Piped and Invidious servers. They fetch the video from YouTube themselves and pass it on,
 * so a bot check on this phone's address does not matter. They are run by volunteers: each one asked
 * learns this phone's address and the video id, so they are used only after a bot check.
 */
internal object Mirrors {
    private const val WAVE = 6
    private const val WAVES = 2
    private const val WAVE_MS = 9_000L
    private const val REST_MS = 10 * 60_000L
    private const val MAX_BODY = 6L * 1024 * 1024

    /** Used when the projects' own live lists cannot be read. */
    private val bundled = listOf(
        "https://pipedapi.kavin.rocks", "https://pipedapi.leptons.xyz", "https://pipedapi.nosebs.ru",
        "https://pipedapi-libre.kavin.rocks", "https://pipedapi.adminforge.de", "https://api.piped.yt",
        "https://pipedapi.owo.si", "https://pipedapi.reallyaweso.me", "https://api.piped.private.coffee"
    ).map { Mirror(MirrorKind.PIPED, it) } + listOf(
        "https://inv.nadeko.net", "https://invidious.nerdvpn.de", "https://yt.chocolatemoo53.com",
        "https://invidious.tiekoetter.com"
    ).map { Mirror(MirrorKind.INVIDIOUS, it) }

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder().callTimeout(8, TimeUnit.SECONDS).followSslRedirects(false).build()
    }

    @Volatile private var known: List<Mirror> = emptyList()
    @Volatile private var last: Mirror? = null
    private val resting = ConcurrentHashMap<Mirror, Long>()

    /** Asks several servers at the same time; the first one whose stream really opens wins. */
    suspend fun find(id: String, avoidLast: Boolean): PlaybackSource? {
        if (avoidLast) last?.let(::rest)
        val now = System.currentTimeMillis()
        val order = mirrorOrder(mirrors().filter { (resting[it] ?: 0) < now }, last)
        for (wave in order.chunked(WAVE).take(WAVES)) {
            val won = withTimeoutOrNull(WAVE_MS) {
                firstSuccess(wave.map { mirror -> suspend { ask(mirror, id)?.let { mirror to it } } })
            }
            if (won != null) {
                last = won.first
                return won.second
            }
            wave.forEach(::rest)
        }
        return null
    }

    private fun rest(mirror: Mirror) {
        resting[mirror] = System.currentTimeMillis() + REST_MS
    }

    /** The network changed: servers that did not answer before may be reachable now. */
    fun networkChanged() = resting.clear()

    private suspend fun mirrors(): List<Mirror> {
        if (known.isNotEmpty()) return known
        val lists = withTimeoutOrNull(3_000) {
            coroutineScope {
                listOf(
                    async { read("https://piped-instances.kavin.rocks/", ::pipedInstances) },
                    async { read("https://api.invidious.io/instances.json", ::invidiousInstances) }
                ).awaitAll()
            }
        }
        val found = MirrorKind.entries.flatMapIndexed { index, kind ->
            lists?.get(index).orEmpty().ifEmpty { bundled.filter { it.kind == kind } }
        }
        if (lists != null) known = found
        return found
    }

    private suspend fun <T> read(url: String, parse: (String) -> T): T? = attempt { get(url)?.let(parse) }

    private suspend fun ask(mirror: Mirror, id: String): PlaybackSource? = attempt {
        val source = when (mirror.kind) {
            MirrorKind.PIPED -> get("${mirror.base}/streams/$id")?.let { pipedSource(it, mirror.base) }
            // local=true: the server passes the video on; direct links would only work from its own address.
            MirrorKind.INVIDIOUS -> get("${mirror.base}/api/v1/videos/$id?local=true")?.let { invidiousSource(it, mirror.base) }
        }
        source?.takeIf { opens(it.url) && (it.audioUrl == null || opens(it.audioUrl)) }
    }

    private suspend fun <T> attempt(block: suspend () -> T?): T? = try {
        block()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }

    private suspend fun get(url: String): String? =
        client.newCall(Request.Builder().url(url).header("Accept", "application/json").build()).await { response ->
            if (response.isSuccessful) response.peekBody(MAX_BODY).string() else null
        }

    private suspend fun opens(url: String): Boolean =
        client.newCall(Request.Builder().url(url).header("Range", "bytes=0-1").build()).await { response ->
            response.isSuccessful && response.header("Content-Type")?.startsWith("text/html") != true
        }

    private suspend fun <T> Call.await(read: (Response) -> T): T = suspendCancellableCoroutine { waiting ->
        waiting.invokeOnCancellation { cancel() }
        enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (waiting.isActive) waiting.resumeWithException(e)
            }

            override fun onResponse(call: Call, response: Response) {
                val result = runCatching { response.use(read) }
                if (waiting.isActive) result.fold({ waiting.resume(it) }, { waiting.resumeWithException(it) })
            }
        })
    }
}

/** Runs all [tasks] at once and returns the first non-null result, cancelling the rest. */
internal suspend fun <T : Any> firstSuccess(tasks: List<suspend () -> T?>): T? = coroutineScope {
    val results = Channel<T?>(Channel.UNLIMITED)
    tasks.forEach { task -> launch { results.send(task()) } }
    var winner: T? = null
    var left = tasks.size
    while (winner == null && left-- > 0) winner = results.receive()
    coroutineContext.cancelChildren()
    winner
}

/** The last working server first, then both kinds in turn, shuffled to spread the load. */
internal fun mirrorOrder(mirrors: List<Mirror>, last: Mirror?): List<Mirror> {
    val piped = mirrors.filter { it.kind == MirrorKind.PIPED }.shuffled()
    val invidious = mirrors.filter { it.kind == MirrorKind.INVIDIOUS }.shuffled()
    val mixed = (0 until maxOf(piped.size, invidious.size)).flatMap { listOfNotNull(piped.getOrNull(it), invidious.getOrNull(it)) }
    return listOfNotNull(last?.takeIf { it in mirrors }) + mixed.filter { it != last }
}

private fun serverAddress(url: String): String? = url.trim().trimEnd('/').takeIf {
    val uri = runCatching { URI(it) }.getOrNull()
    uri?.scheme == "https" && !uri.host.isNullOrBlank() && uri.rawUserInfo == null && !uri.host.endsWith(".onion")
}

internal fun pipedInstances(json: String): List<Mirror> = JSONArray(json).objects()
    .mapNotNull { serverAddress(it.optString("api_url")) }.distinct().map { Mirror(MirrorKind.PIPED, it) }

internal fun invidiousInstances(json: String): List<Mirror> {
    val list = JSONArray(json)
    return (0 until list.length()).mapNotNull { list.optJSONArray(it)?.optJSONObject(1) }
        // "api" is false when the owner turned the API off, null when unknown.
        .filter { it.optString("type") == "https" && it.opt("api") != false }
        .mapNotNull { serverAddress(it.optString("uri")) }.distinct().map { Mirror(MirrorKind.INVIDIOUS, it) }
}

private class MirrorStream(val url: String, val mime: String, val height: Int, val fps: Int, val bitrate: Long)

internal fun pipedSource(json: String, base: String): PlaybackSource? {
    val data = JSONObject(json)
    fun streams(name: String, keep: (JSONObject) -> Boolean) = data.objects(name).filter(keep).mapNotNull { item ->
        MirrorStream(absolute(base, item.text("url")) ?: return@mapNotNull null,
            item.text("mimeType") + " " + item.text("codec"), labelHeight(item.text("quality")),
            item.optInt("fps"), item.optLong("bitrate"))
    }
    return mirrorSource(
        muxed = streams("videoStreams") { !it.optBoolean("videoOnly") },
        videoOnly = streams("videoStreams") { it.optBoolean("videoOnly") },
        audio = streams("audioStreams") { it.text("audioTrackType").let { type -> type.isEmpty() || type == "ORIGINAL" } },
        hls = absolute(base, data.text("hls")).takeIf { data.optBoolean("livestream") },
        captions = data.objects("subtitles").filter { it.text("mimeType") == "text/vtt" }.mapNotNull {
            StreamCaption(absolute(base, it.text("url")) ?: return@mapNotNull null, it.text("code"), it.optBoolean("autoGenerated"))
        },
        details = VideoDetailsInfo(
            title = data.text("title"), views = data.optLong("views", -1), likes = data.optLong("likes", -1),
            avatar = data.text("uploaderAvatar"), subscribers = data.optLong("uploaderSubscriberCount", -1),
            related = data.objects("relatedStreams").mapNotNull {
                relatedVideo(it.text("url").substringAfter("v=", ""), it.text("title"), it.text("uploaderName"),
                    it.text("uploaderUrl"), it.optLong("duration"), it.optLong("views", -1), it.optBoolean("isShort"))
            }
        )
    )
}

internal fun invidiousSource(json: String, base: String): PlaybackSource? {
    val data = JSONObject(json)
    fun streams(name: String) = data.objects(name).filter { "dubbed" !in it.text("url") }.mapNotNull { item ->
        MirrorStream(absolute(base, item.text("url")) ?: return@mapNotNull null, item.text("type"),
            labelHeight(item.text("qualityLabel").ifEmpty { item.text("resolution") }),
            item.optInt("fps"), item.optLong("bitrate"))
    }
    val adaptive = streams("adaptiveFormats")
    return mirrorSource(
        muxed = streams("formatStreams"),
        videoOnly = adaptive.filter { it.mime.startsWith("video/") },
        audio = adaptive.filter { it.mime.startsWith("audio/") },
        hls = absolute(base, data.text("hlsUrl")).takeIf { data.optBoolean("liveNow") },
        captions = data.objects("captions").mapNotNull {
            StreamCaption(absolute(base, it.text("url")) ?: return@mapNotNull null, it.text("language_code"),
                "auto-generated" in it.text("label"))
        },
        details = VideoDetailsInfo(
            title = data.text("title"), views = data.optLong("viewCount", -1), likes = data.optLong("likeCount", -1),
            description = data.text("description"),
            avatar = data.objects("authorThumbnails").firstOrNull { it.optInt("width") >= 88 }?.text("url").orEmpty(),
            related = data.objects("recommendedVideos").mapNotNull {
                relatedVideo(it.text("videoId"), it.text("title"), it.text("author"), it.text("authorUrl"),
                    it.optLong("lengthSeconds"), -1, false)
            }
        )
    )
}

/** Same choices as for YouTube's own streams: H.264 up to 720p first, with the best Opus sound. */
private fun mirrorSource(
    muxed: List<MirrorStream>, videoOnly: List<MirrorStream>, audio: List<MirrorStream>, hls: String?,
    captions: List<StreamCaption>, details: VideoDetailsInfo
): PlaybackSource? {
    if (hls != null) return PlaybackSource(hls, MediaKind.HLS, captions = captions, details = details, mirror = true)
    val sound = audio.maxWithOrNull(compareBy({ "opus" in it.mime }, { it.bitrate }))
    val paired = if (sound == null) emptyList() else videoOnly
        .filter { it.height in 1..1440 && "av01" !in it.mime }
        .groupBy { it.height }.values
        .map { same -> same.maxWith(compareBy({ "avc1" in it.mime }, { it.fps }, { it.bitrate })) }
        .map { it.source(sound.url, captions, details) }
    val whole = muxed.filter { it.mime.startsWith("video/mp4") && it.height > 0 }.maxByOrNull { it.height }
        ?.source(null, captions, details)
    val options = (paired + listOfNotNull(whole?.takeIf { w -> paired.none { it.label == w.label } }))
        .sortedByDescending { labelHeight(it.label) }
    val best = options.firstOrNull { labelHeight(it.label) <= 720 } ?: options.lastOrNull() ?: return null
    return best.copy(qualities = options)
}

private fun MirrorStream.source(audio: String?, captions: List<StreamCaption>, details: VideoDetailsInfo) =
    PlaybackSource(url, audioUrl = audio, captions = captions, details = details,
        label = "${height}p" + if (fps > 30) "$fps" else "", mirror = true)

private fun relatedVideo(
    id: String, title: String, channel: String, channelPath: String, duration: Long, views: Long, shorts: Boolean
): Video? {
    val url = "https://www.youtube.com/watch?v=$id"
    if (youtubeVideoId(url) == null || title.isBlank()) return null
    return Video(url, title, channel,
        channelUrl = if (channelPath.startsWith("/channel/UC")) "https://www.youtube.com$channelPath" else "",
        image = "https://i.ytimg.com/vi/$id/hqdefault.jpg", duration = duration.coerceAtLeast(0), views = views, shorts = shorts)
}

private fun labelHeight(label: String) = label.takeWhile(Char::isDigit).toIntOrNull() ?: 0

private fun absolute(base: String, url: String): String? = when {
    url.startsWith("https://") -> url
    url.startsWith("/") && !url.startsWith("//") -> base + url
    else -> null
}

private fun JSONObject.text(name: String): String = if (isNull(name)) "" else optString(name)
private fun JSONObject.objects(name: String): List<JSONObject> = optJSONArray(name)?.objects().orEmpty()
private fun JSONArray.objects(): List<JSONObject> = (0 until length()).mapNotNull(::optJSONObject)
