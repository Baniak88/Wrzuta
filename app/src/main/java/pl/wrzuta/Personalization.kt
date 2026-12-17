package pl.wrzuta

import androidx.core.content.edit
import android.content.SharedPreferences
import androidx.compose.runtime.compositionLocalOf

internal data class Options(
    val hidden: Set<String> = emptySet(),
    val blocked: Set<String> = emptySet(),
    val ambient: Boolean = false,
    val accent: Int = 0,
    val size: Int = 2,
    val resetAt: Long = 0
) {
    constructor(p: SharedPreferences) : this(
        p.getStringSet("hidden", null).orEmpty(),
        p.getStringSet("blocked", null).orEmpty(),
        p.getBoolean("ambient", false), p.getInt("accent", 0), p.getInt("thumbnail", 2), p.getLong("resetAt", 0)
    )

    fun save(p: SharedPreferences) {
        p.edit {
            putStringSet("hidden", hidden).putStringSet("blocked", blocked)
            .putBoolean("ambient", ambient).putInt("accent", accent).putInt("thumbnail", size).putLong("resetAt", resetAt)
        }
    }

    fun toggle(key: String) = copy(hidden = if (key in hidden) hidden - key else hidden + key)
    fun allows(video: Video) = video.channelUrl !in blocked && (!video.shorts || "SHORTS" !in hidden)
    fun filter(feed: Feed) = feed.copy(videos = feed.videos.filter(::allows))
    fun signals(history: List<Video>) = history.filter { it.watchedAt > resetAt && allows(it) }

    // Preserve the source order on ties. Repeated recent visits weigh more than a single view.
    fun rank(candidates: List<Video>, history: List<Video>): List<Video> {
        val recent = signals(history).take(50)
        val weights = recent.filter { it.channelUrl.isNotBlank() }.groupingBy(Video::channelUrl).eachCount()
        val seen = recent.mapTo(hashSetOf(), Video::url)
        return candidates.filter { allows(it) && it.url !in seen }
            .sortedByDescending { weights[it.channelUrl] ?: 0 }
    }
}

internal val LocalOptions = compositionLocalOf { Options() }
