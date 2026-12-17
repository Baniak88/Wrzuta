package pl.wrzuta

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey
import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.Image
import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.extractor.search.SearchExtractor
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import java.net.URI
import java.util.Locale
import java.util.concurrent.TimeUnit

@Entity(tableName = "videos")
data class Video(
    @PrimaryKey val url: String,
    val title: String,
    val channel: String = "",
    val channelUrl: String = "",
    val image: String = "",
    val duration: Long = 0,
    val description: String = "",
    val shorts: Boolean = false,
    val direct: Boolean = false,
    val captionUrl: String = "",
    val favourite: Boolean = false,
    val watchedAt: Long = 0,
    @ColumnInfo(defaultValue = "-1") val views: Long = -1,
    @ColumnInfo(defaultValue = "''") val uploaded: String = "",
    @ColumnInfo(defaultValue = "''") val avatar: String = ""
)

/** One page of results plus the opaque token needed to fetch the next one. */
internal class ResultPage(val videos: List<Video>, val next: (() -> ResultPage)?)

@Entity(tableName = "subscriptions")
data class Subscription(@PrimaryKey val url: String, val name: String)

internal enum class MediaKind { PROGRESSIVE, HLS, DASH }

internal fun mediaKind(url: String): MediaKind? {
    val uri = runCatching { URI(url) }.getOrNull() ?: return null
    if (uri.scheme != "https" || uri.host.isNullOrBlank() ||
        uri.rawUserInfo != null
    ) return null
    return when (uri.path.orEmpty().substringAfterLast('.').lowercase(Locale.ROOT)) {
        "mp4", "m4v", "webm", "mkv", "mp3", "m4a", "aac", "ogg", "opus", "wav", "flac" ->
            MediaKind.PROGRESSIVE
        "m3u8" -> MediaKind.HLS
        "mpd" -> MediaKind.DASH
        else -> null
    }
}

internal fun durationLabel(seconds: Long): String {
    if (seconds <= 0) return ""
    val minutes = seconds / 60
    val remainder = seconds % 60
    return if (minutes >= 60) {
        "%d:%02d:%02d".format(Locale.ROOT, minutes / 60, minutes % 60, remainder)
    } else {
        "%d:%02d".format(Locale.ROOT, minutes, remainder)
    }
}

internal object Catalog {
    val sample = Video(
        url = "https://media.w3.org/2010/05/bunny/trailer.mp4",
        title = "Big Buck Bunny • Trailer",
        channel = "Blender Foundation",
        duration = 33,
        description = "© Blender Foundation • CC BY 3.0 • peach.blender.org",
        direct = true
    )

    private val service = ServiceList.YouTube

    init {
        NewPipe.init(object : Downloader() {
            private val client = OkHttpClient.Builder()
                .callTimeout(18, TimeUnit.SECONDS)
                .connectionPool(okhttp3.ConnectionPool(8, 5, TimeUnit.MINUTES))
                .retryOnConnectionFailure(true)
                .build()

            override fun execute(request: Request): Response {
                val method = request.httpMethod()
                val body = request.dataToSend()?.toRequestBody()
                    ?: if (method in listOf("POST", "PUT", "PATCH")) byteArrayOf().toRequestBody() else null
                val outgoing = okhttp3.Request.Builder().url(request.url()).method(method, body)
                request.headers().forEach { (name, values) ->
                    values.forEach { outgoing.addHeader(name, it) }
                }
                val host = outgoing.build().url.host
                if (host == "youtube.com" || host.endsWith(".youtube.com") || host == "youtubei.googleapis.com") {
                    outgoing.header("Accept-Language", metadataLanguage)
                }
                client.newCall(outgoing.build()).execute().use { response ->
                    return Response(
                        response.code, response.message, response.headers.toMultimap(),
                        response.body?.string().orEmpty(), response.request.url.toString()
                    )
                }
            }
        }, org.schabi.newpipe.extractor.localization.Localization.fromLocale(Locale.getDefault()))
    }

    // YouTubeService in NewPipe 0.27.1 advertises only en-GB. The global preference
    // alone therefore silently falls back to English, even on a Polish phone.
    @Volatile var metadataLanguage = "en-GB"
        private set
    val localeKey get() = "$metadataLanguage-$country"

    fun fetch(extractor: org.schabi.newpipe.extractor.Extractor) {
        localize(extractor)
        extractor.fetchPage()
    }

    internal fun localize(extractor: org.schabi.newpipe.extractor.Extractor) {
        if (metadataLanguage == "pl") {
            extractor.forceLocalization(org.schabi.newpipe.extractor.localization.Localization("pl"))
        }
    }

    fun streamExtractor(url: String) = service.getStreamExtractor(url).apply { fetch(this) }

    /** The two-letter region the catalogue currently follows, after resolving "automatic". */
    @Volatile var country: String = ""
        private set

    /** Content region for trending, search and categories; blank follows the phone's country. */
    fun configure(country: String, language: String) {
        metadataLanguage = youtubeLanguage(language)
        val locale = Locale.getDefault()
        // The app language may be overridden, so "automatic" uses the phone's own country.
        val device = runCatching { android.content.res.Resources.getSystem().configuration.locales[0].country }.getOrNull()
        val code = country.ifBlank { device?.ifBlank { null } ?: locale.country }.uppercase(Locale.ROOT)
        val localization = org.schabi.newpipe.extractor.localization.Localization.fromLocale(locale)
        this.country = code.takeIf { it.length == 2 }.orEmpty()
        if (code.length == 2) {
            NewPipe.setupLocalization(localization, org.schabi.newpipe.extractor.localization.ContentCountry(code))
        } else NewPipe.setupLocalization(localization)
    }

    /** Newest uploads of a channel from its lightweight feed, falling back to the channel page. */
    fun latest(url: String): List<Video> = try {
        val feed = service.getFeedExtractor(url) ?: error("No feed")
        fetch(feed)
        feed.initialPage.items.filterIsInstance<StreamInfoItem>().map { it.video() }
    } catch (error: InterruptedException) {
        throw error
    } catch (_: Exception) {
        uploads(url)
    }

    /**
     * Popular videos for the content region. YouTube has been retiring its trending page, so when the
     * default kiosk fails or comes back empty the other kiosks are tried, and finally a search.
     */
    fun home(): List<Video> {
        val kiosks = service.kioskList
        val ids = (listOf(kiosks.defaultKioskId) + kiosks.availableKiosks).distinct()
        val found = LinkedHashMap<String, Video>()
        var lastError: Exception? = null
        for (id in ids) {
            if (found.size >= 30) break
            try {
                val extractor = kiosks.getExtractorById(id, null)
                fetch(extractor)
                extractor.initialPage.items.filterIsInstance<StreamInfoItem>()
                    .forEach { item -> item.video().let { found.putIfAbsent(it.url, it) } }
            } catch (error: InterruptedException) {
                throw error
            } catch (error: Exception) {
                lastError = error
            }
        }
        if (found.size < 10) {
            val term = if (metadataLanguage == "pl") "nowości" else "new videos"
            try {
                searchPage(term).videos.forEach { found.putIfAbsent(it.url, it) }
            } catch (error: InterruptedException) {
                throw error
            } catch (error: Exception) {
                lastError = error
            }
        }
        if (found.isEmpty() && lastError != null) throw lastError
        return found.values.toList()
    }

    /** YouTube's own "up next" list for a video: what people who watch it also watch. */
    fun related(url: String): List<Video> = streamExtractor(url).relatedItems?.items.orEmpty()
        .filterIsInstance<StreamInfoItem>().map { it.video() }

    fun search(query: String, shorts: Boolean = false): List<Video> {
        if (!shorts) return searchPage(query).videos
        return shorts(listOf(query))
    }

    /**
     * Shorts from several searches. YouTube no longer marks every short in search results, so short
     * vertical-length uploads (up to 3 minutes) count too. Stops once enough are collected. Shorts in
     * [exclude] (already shown) are skipped, reading a few more pages to make up for them.
     */
    fun shorts(queries: List<String>, wanted: Int = 24, exclude: Set<String> = emptySet()): List<Video> {
        val maxPages = if (exclude.isEmpty()) 3 else 5
        val found = LinkedHashMap<String, Video>()
        var lastError: Exception? = null
        for (query in queries) {
            var page: ResultPage? = try {
                searchPage(query)
            } catch (error: InterruptedException) {
                throw error
            } catch (error: Exception) {
                lastError = error
                null
            }
            var pages = 0
            while (page != null && pages < maxPages && found.size < wanted) {
                page.videos.filter { (it.shorts || it.duration in 1..180) && it.url !in exclude }
                    .forEach { found.putIfAbsent(it.url, it.copy(shorts = true)) }
                pages++
                page = if (found.size < wanted) runCatching { page.next?.invoke() }.getOrNull() else null
            }
            if (found.size >= wanted) break
        }
        if (found.isEmpty() && lastError != null) throw lastError
        return found.values.toList()
    }

    /** Search returning a page with a continuation, so the UI can scroll endlessly like YouTube. */
    fun searchPage(query: String): ResultPage {
        val extractor = service.getSearchExtractor(query)
        fetch(extractor)
        val page = extractor.initialPage
        return ResultPage(page.items.filterIsInstance<StreamInfoItem>().map { it.video() },
            page.nextPage?.let { next -> { morePages(extractor, next) } })
    }

    private fun morePages(extractor: SearchExtractor, page: Page): ResultPage {
        val result = extractor.getPage(page)
        return ResultPage(result.items.filterIsInstance<StreamInfoItem>().map { it.video() },
            result.nextPage?.let { next -> { morePages(extractor, next) } })
    }

    /** YouTube sends suggestions with HTML entities ("mg&#322;a"), so they are decoded to plain text ("mgła"). */
    fun suggestions(query: String): List<String> =
        service.suggestionExtractor.suggestionList(query).orEmpty().map(::decodeEntities)
            .filter(String::isNotBlank).distinct().take(8)

    fun uploads(url: String): List<Video> {
        val channel = service.getChannelExtractor(url)
        fetch(channel)
        val avatar = runCatching { channel.avatars.bestImage(88) }.getOrDefault("")
        val videos = channel.tabs.firstOrNull { "videos" in it.contentFilters } ?: return emptyList()
        val extractor = service.getChannelTabExtractor(videos)
        fetch(extractor)
        return extractor.initialPage.items.filterIsInstance<StreamInfoItem>().map { it.video() }
            .map { if (it.avatar.isBlank()) it.copy(avatar = avatar) else it }
    }

    internal fun StreamInfoItem.video() = Video(
        url = url,
        title = plainText(name),
        channel = uploaderName.orEmpty(),
        channelUrl = uploaderUrl.orEmpty(),
        image = thumbnails.bestImage(320),
        duration = duration,
        description = plainText(shortDescription.orEmpty()),
        shorts = isShortFormContent,
        views = viewCount,
        uploaded = uploadedLabel(runCatching { uploadDate?.offsetDateTime()?.toInstant()?.toEpochMilli() }.getOrNull(),
            textualUploadDate),
        avatar = runCatching { uploaderAvatars.bestImage(68) }.getOrDefault("")
    )
}

/** "@<epoch ms>" when the date is known (shown as relative time in the user's language), else YouTube's text. */
internal fun uploadedLabel(epochMillis: Long?, text: String?): String =
    epochMillis?.takeIf { it > 0 }?.let { "@$it" } ?: text.orEmpty()

internal fun List<Image>.bestImage(minWidth: Int): String =
    (firstOrNull { it.width >= minWidth } ?: lastOrNull())?.url.orEmpty()

private val entityPattern = Regex("&(#[0-9]+|#[xX][0-9a-fA-F]+|amp|lt|gt|quot|apos|nbsp);")

/** Decodes the HTML character references that appear in YouTube's plain-text responses. */
internal fun decodeEntities(text: String): String = entityPattern.replace(text) { match ->
    when (val name = match.groupValues[1]) {
        "amp" -> "&"
        "lt" -> "<"
        "gt" -> ">"
        "quot" -> "\""
        "apos" -> "'"
        "nbsp" -> " "
        else -> {
            val code = if (name[1] == 'x' || name[1] == 'X') name.drop(2).toIntOrNull(16) else name.drop(1).toIntOrNull()
            code?.takeIf(Character::isValidCodePoint)?.let { String(Character.toChars(it)) } ?: match.value
        }
    }
}

internal fun youtubeLanguage(language: String) =
    if (language.substringBefore('-').equals("pl", ignoreCase = true)) "pl" else "en-GB"

internal fun plainText(value: String): String {
    val decoded = if ('&' in value) decodeEntities(value) else value
    return decoded.replace('\u00a0', ' ').trim()
}
