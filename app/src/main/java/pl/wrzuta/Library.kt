package pl.wrzuta

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Dao
abstract class LibraryDao {
    @Query("SELECT * FROM videos WHERE favourite = 1 ORDER BY title")
    abstract fun favourites(): kotlinx.coroutines.flow.Flow<List<Video>>

    @Query("SELECT * FROM videos WHERE watchedAt > 0 ORDER BY watchedAt DESC")
    abstract fun history(): kotlinx.coroutines.flow.Flow<List<Video>>

    @Query("SELECT * FROM subscriptions ORDER BY name")
    abstract fun subscriptions(): kotlinx.coroutines.flow.Flow<List<Subscription>>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    abstract suspend fun insertVideo(video: Video)

    @Query("UPDATE videos SET favourite = NOT favourite WHERE url = :url")
    abstract suspend fun flipFavourite(url: String)

    @Query("UPDATE videos SET watchedAt = :timestamp WHERE url = :url")
    abstract suspend fun updateHistory(url: String, timestamp: Long)

    @Transaction
    open suspend fun favourite(video: Video) {
        insertVideo(video.copy(favourite = false, watchedAt = 0))
        flipFavourite(video.url)
    }

    @Transaction
    open suspend fun watched(video: Video) {
        insertVideo(video.copy(favourite = false, watchedAt = 0))
        updateHistory(video.url, System.currentTimeMillis())
    }

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun subscribe(channel: Subscription)

    @Query("DELETE FROM subscriptions WHERE url = :url")
    abstract suspend fun unsubscribe(url: String)

    @Query("UPDATE videos SET watchedAt = 0")
    abstract suspend fun clearHistory()
}

@Database(entities = [Video::class, Subscription::class], version = 2, exportSchema = false)
abstract class LibraryDatabase : RoomDatabase() {
    abstract fun library(): LibraryDao
}

internal val MIGRATION_1_2 = object : androidx.room.migration.Migration(1, 2) {
    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE videos ADD COLUMN views INTEGER NOT NULL DEFAULT -1")
        db.execSQL("ALTER TABLE videos ADD COLUMN uploaded TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE videos ADD COLUMN avatar TEXT NOT NULL DEFAULT ''")
    }
}

data class HomeSection(val id: String, val visible: Boolean = true) {
    companion object {
        const val HERO = "hero"
        const val PROMO = "promo"
        const val POPULAR = "popular"
        const val CONTINUE = "continue"
        const val CHANNELS = "channels"
        const val SHORTS = "shorts"
        const val RECOMMENDED = "recommended"
        /** YouTube-like default: the video feed, with shelves placed between its videos; banner and card off. */
        val defaults = listOf(RECOMMENDED, SHORTS, CONTINUE, CHANNELS).map { HomeSection(it) } +
            listOf(POPULAR, HERO, PROMO).map { HomeSection(it, visible = false) }

        /** Reads "id:1,id:0" keeping unknown ids out and appending sections added in newer versions. */
        fun parse(text: String?): List<HomeSection> {
            val saved = text.orEmpty().split(',').mapNotNull { entry ->
                val id = entry.substringBefore(':')
                if (defaults.none { it.id == id }) null else HomeSection(id, entry.substringAfter(':', "1") != "0")
            }.distinctBy(HomeSection::id)
            if (saved.isEmpty()) return defaults
            return saved + defaults.filter { default -> saved.none { it.id == default.id } }
        }

        fun format(sections: List<HomeSection>) = sections.joinToString(",") { "${it.id}:${if (it.visible) 1 else 0}" }
    }
}

/** Shorts opened in the vertical viewer: the list being swiped and the first one shown. */
/** An open Shorts viewer; [fromFeed] sessions follow the live Shorts feed so it can grow while scrolling. */
data class ShortsSession(val videos: List<Video>, val start: Int, val fromFeed: Boolean = false)

data class Feed(
    val videos: List<Video> = emptyList(),
    val loading: Boolean = false,
    val failed: Boolean = false,
    val loadingMore: Boolean = false,
    val hasMore: Boolean = false
)

/** Small JSON snapshot of a feed so the next launch shows content immediately. */
internal object FeedCache {
    fun write(file: java.io.File, videos: List<Video>) = runCatching {
        val array = org.json.JSONArray()
        videos.take(60).forEach { video ->
            array.put(org.json.JSONObject()
                .put("url", video.url).put("title", video.title).put("channel", video.channel)
                .put("channelUrl", video.channelUrl).put("image", video.image).put("duration", video.duration)
                .put("shorts", video.shorts).put("views", video.views).put("uploaded", video.uploaded)
                .put("avatar", video.avatar))
        }
        val temporary = java.io.File(file.parentFile, file.name + ".tmp")
        temporary.writeText(array.toString())
        temporary.renameTo(file)
    }

    fun read(file: java.io.File): List<Video> = runCatching {
        if (!file.exists()) return emptyList()
        val array = org.json.JSONArray(file.readText())
        (0 until array.length()).map { index ->
            val item = array.getJSONObject(index)
            Video(
                url = item.getString("url"), title = item.getString("title"),
                channel = item.optString("channel"), channelUrl = item.optString("channelUrl"),
                image = item.optString("image"), duration = item.optLong("duration"),
                shorts = item.optBoolean("shorts"), views = item.optLong("views", -1),
                uploaded = item.optString("uploaded"), avatar = item.optString("avatar")
            )
        }
    }.getOrDefault(emptyList())
}

class WrzutaModel(app: Application) : AndroidViewModel(app) {
    private val database = Room.databaseBuilder(app, LibraryDatabase::class.java, "library.db")
        .addMigrations(MIGRATION_1_2).build()
    private val library = database.library()
    val favourites = library.favourites()
    val history = library.history()
    val subscriptions = library.subscriptions()
    private val preferences = app.getSharedPreferences("display", 0)
    val theme = MutableStateFlow(preferences.getInt("theme", 2))
    val promoHidden = MutableStateFlow(preferences.getBoolean("promo_hidden", false))
    val autoplay = MutableStateFlow(preferences.getBoolean("autoplay", true))
    val details = MutableStateFlow<VideoDetailsInfo?>(null)
    val sections = MutableStateFlow(HomeSection.parse(preferences.getString("home_sections_v2", null)))
    val language = MutableStateFlow(preferences.getString("language", "").orEmpty())
    val startTab = MutableStateFlow(preferences.getString("start_tab", "HOME").orEmpty())
    /** The video loaded in the player, so the mini player can reopen its watch page. */
    val nowPlaying = MutableStateFlow<Video?>(null)
    val shortsSession = MutableStateFlow<ShortsSession?>(null)
    private var warming: Pair<String, kotlinx.coroutines.Deferred<ResultPage>>? = null
    val suggestions = MutableStateFlow<List<String>>(emptyList())
    private val homeCache = java.io.File(app.cacheDir, "home-feed.json")
    private var nextSearch: (() -> ResultPage)? = null
    private var shortsRequested = false
    private var suggestJob: kotlinx.coroutines.Job? = null
    private var moreJob: kotlinx.coroutines.Job? = null
    private val suggestionCache = RecentResults<String, List<String>>(64, 600_000)
    val home = MutableStateFlow(Feed(loading = true))
    val search = MutableStateFlow(Feed())
    val shorts = MutableStateFlow(Feed(loading = true))
    val uploads = MutableStateFlow(Feed())
    val selection = MutableStateFlow<Video?>(null)
    val query = MutableStateFlow("")
    private val searchResults = RecentResults<String, ResultPage>(24, 300_000)
    val recentSearches = MutableStateFlow(
        preferences.getString("recent_searches", "").orEmpty().split('\n').filter(String::isNotBlank)
    )
    private var searchJob: kotlinx.coroutines.Job? = null
    private var uploadsJob: kotlinx.coroutines.Job? = null

    val region = MutableStateFlow(preferences.getString("region", "").orEmpty())
    /** Home order: 0 recommended (followed channels' new videos first), 1 newest, 2 most viewed. */
    val homeSort = MutableStateFlow(preferences.getInt("home_sort", 0))

    init {
        Catalog.configure(region.value)
        viewModelScope.launch {
            val cached = withContext(Dispatchers.IO) { FeedCache.read(homeCache) }
            if (cached.isNotEmpty() && home.value.videos.size <= 1) {
                home.value = home.value.copy(videos = (listOf(Catalog.sample) + cached).distinctBy(Video::url))
            }
            // Warm up YouTube extraction (player code, client keys) before the first tap.
            prefetch(cached.firstOrNull { !it.direct })
        }
        refreshHome()
    }

    /** Comments of the video on the watch page, loaded after the stream so playback starts first. */
    val comments = MutableStateFlow(CommentFeed())
    private var nextComments: (() -> CommentPage)? = null
    private var commentsJob: kotlinx.coroutines.Job? = null

    fun loadComments(video: Video?) {
        if (video == null || video.direct) {
            commentsJob?.cancel()
            comments.value = CommentFeed()
            return
        }
        val current = comments.value
        if (current.url == video.url && !current.failed) return
        commentsJob?.cancel()
        nextComments = null
        comments.value = CommentFeed(video.url, loading = true)
        commentsJob = viewModelScope.launch {
            comments.value = try {
                val page = withContext(Dispatchers.IO) { YouTubeComments.first(video.url) }
                nextComments = page.next
                CommentFeed(video.url, page.comments, disabled = page.disabled, hasMore = page.next != null)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                CommentFeed(video.url, failed = true)
            }
        }
    }

    fun loadMoreComments() {
        val next = nextComments ?: return
        val current = comments.value
        if (current.loadingMore || commentsJob?.isActive == true) return
        comments.value = current.copy(loadingMore = true)
        commentsJob = viewModelScope.launch {
            comments.value = try {
                val page = withContext(Dispatchers.IO) { next() }
                nextComments = page.next
                comments.value.copy(comments = comments.value.comments + page.comments, loadingMore = false,
                    hasMore = page.next != null)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                comments.value.copy(loadingMore = false)
            }
        }
    }

    fun setRegion(code: String) {
        preferences.edit().putString("region", code).apply()
        region.value = code
        Catalog.configure(code)
        searchResults.clear()
        categoryResults.clear()
        suggestionCache.clear()
        if (category.value.isNotEmpty()) selectCategory(category.value)
        refreshHome()
        refreshShorts()
    }

    fun setHomeSort(order: Int) {
        preferences.edit().putInt("home_sort", order).apply()
        homeSort.value = order
        refreshHome()
    }

    fun setSections(value: List<HomeSection>) {
        preferences.edit().putString("home_sections_v2", HomeSection.format(value)).apply()
        sections.value = value
        if (value.any { it.id == HomeSection.PROMO && it.visible }) {
            preferences.edit().putBoolean("promo_hidden", false).apply()
            promoHidden.value = false
        }
    }

    fun setLanguage(tag: String) {
        preferences.edit().putString("language", tag).commit()
        language.value = tag
    }

    fun setStartTab(tab: String) {
        preferences.edit().putString("start_tab", tab).apply()
        startTab.value = tab
    }

    /** Selected home chip ("" = all) and its feed, cached per chip for the session. */
    val category = MutableStateFlow("")
    val categoryFeed = MutableStateFlow(Feed())
    private val categoryResults = RecentResults<String, List<Video>>(16, 600_000)
    private var categoryJob: kotlinx.coroutines.Job? = null

    fun selectCategory(query: String) {
        category.value = query
        categoryJob?.cancel()
        if (query.isEmpty()) return
        categoryResults.get(query)?.let {
            categoryFeed.value = Feed(it.sortedBy(homeSort.value))
            return
        }
        categoryJob = viewModelScope.launch {
            categoryFeed.value = Feed(loading = true)
            categoryFeed.value = try {
                val found = withContext(Dispatchers.IO) { Catalog.searchPage(query).videos }
                categoryResults.put(query, found)
                val videos = found.sortedBy(homeSort.value)
                prefetch(videos.firstOrNull())
                Feed(videos)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                Feed(failed = true)
            }
        }
    }

    fun hidePromo() {
        preferences.edit().putBoolean("promo_hidden", true).apply()
        promoHidden.value = true
    }

    fun setAutoplay(value: Boolean) {
        preferences.edit().putBoolean("autoplay", value).apply()
        autoplay.value = value
    }

    /** Resolve a stream in the background so that tapping it, or autoplay, starts at once. */
    fun prefetch(video: Video?) {
        if (video == null || video.direct) return
        viewModelScope.launch(Dispatchers.IO) { prefetchStream(video.url) }
    }

    fun suggest(text: String) {
        suggestJob?.cancel()
        val term = text.trim()
        if (term.isEmpty()) {
            suggestions.value = emptyList()
            return
        }
        val key = term.lowercase(java.util.Locale.ROOT)
        suggestionCache.get(key)?.let {
            suggestions.value = it
            return
        }
        suggestJob = viewModelScope.launch {
            kotlinx.coroutines.delay(180)
            val found = try {
                withContext(Dispatchers.IO) { Catalog.suggestions(term) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                return@launch
            }
            suggestionCache.put(key, found)
            suggestions.value = found
            warmSearch(term, key)
        }
    }

    /** Runs the search for the typed text while the user still reads suggestions, so Enter is instant. */
    private fun warmSearch(term: String, key: String) {
        if (searchResults.get(key) != null || warming?.first == key) return
        val job = viewModelScope.async(Dispatchers.IO) { Catalog.searchPage(term) }
        warming = key to job
        viewModelScope.launch {
            runCatching { job.await() }.getOrNull()?.let { searchResults.put(key, it) }
        }
    }

    fun removeRecentSearch(term: String) {
        recentSearches.value = recentSearches.value - term
        preferences.edit().putString("recent_searches", recentSearches.value.joinToString("\n")).apply()
    }

    fun loadMoreSearch() {
        val next = nextSearch ?: return
        val current = search.value
        if (current.loading || current.loadingMore || moreJob?.isActive == true) return
        search.value = current.copy(loadingMore = true)
        moreJob = viewModelScope.launch {
            try {
                val page = withContext(Dispatchers.IO) { next() }
                nextSearch = page.next
                search.value = search.value.copy(
                    videos = (search.value.videos + page.videos).distinctBy(Video::url),
                    loadingMore = false, hasMore = page.next != null
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                search.value = search.value.copy(loadingMore = false)
            }
        }
    }

    fun setTheme(value: Int) {
        preferences.edit().putInt("theme", value).apply()
        theme.value = value
    }

    private var homeRefreshedAt = 0L

    fun refreshHomeIfStale() {
        if (System.currentTimeMillis() - homeRefreshedAt > 10 * 60_000 && !home.value.loading) refreshHome()
    }

    fun refreshHome() = viewModelScope.launch {
        homeRefreshedAt = System.currentTimeMillis()
        val shown = home.value.videos.ifEmpty { listOf(Catalog.sample) }
        home.value = Feed(shown, loading = true)
        home.value = try {
            val fresh = withContext(Dispatchers.IO) {
                // Trending for the region plus the newest uploads of followed channels, fetched together.
                val channels = library.subscriptions().first().take(24)
                val followed = async { followedUploads(channels.map(Subscription::url)) }
                val trending = runCatching { Catalog.home() }
                val newest = followed.await()
                if (trending.isFailure && newest.isEmpty()) throw trending.exceptionOrNull()!!
                homeOrder(newest, trending.getOrDefault(emptyList())).also { FeedCache.write(homeCache, it) }
            }
            Feed((listOf(Catalog.sample) + fresh).distinctBy(Video::url))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            Feed(home.value.videos.ifEmpty { shown }, failed = true)
        }
        // Warm up the hero video and the Shorts tab while the user is looking at the home screen.
        home.value.videos.filterNot { it.direct }.take(3).forEach(::prefetch)
        if (shorts.value.videos.isEmpty() && !shortsRequested) refreshShorts()
    }
    private suspend fun followedUploads(urls: List<String>): List<Video> = kotlinx.coroutines.coroutineScope {
        val weekAgo = System.currentTimeMillis() - 14L * 24 * 3600 * 1000
        urls.chunked(6).flatMap { group ->
            group.map { url -> async(Dispatchers.IO) { runCatching { Catalog.latest(url).take(6) }.getOrDefault(emptyList()) } }
                .awaitAll().flatten()
        }.filter { (it.uploadedMillis() ?: 0) > weekAgo && !it.shorts }
            .sortedByDescending { it.uploadedMillis() }
    }

    private fun homeOrder(followed: List<Video>, trending: List<Video>): List<Video> = when (homeSort.value) {
        1 -> (followed + trending).distinctBy(Video::url).sortedBy(1)
        2 -> (followed + trending).distinctBy(Video::url).sortedBy(2)
        // Like YouTube's home: the newest videos from channels you follow first, then what is popular.
        else -> (followed.take(8) + trending + followed.drop(8)).distinctBy(Video::url)
    }

    fun refreshShorts(): kotlinx.coroutines.Job {
        shortsRequested = true
        val local = java.util.Locale.getDefault().language
        val queries = listOfNotNull("#shorts", if (local == "pl") "#shorts polska" else null, "shorts", "#short")
        moreShorts.clear()
        moreShorts.addAll(listOf("#shorts viral", "#shorts funny", "#shorts music", "#shorts gaming", "#shorts sport",
            "#shorts food", "#shorts dance", "#shorts animals", "#shorts comedy", "#shorts life hacks").shuffled())
        return load(shorts) { Catalog.shorts(queries).shuffled() }
    }

    private val moreShorts = ArrayDeque<String>()
    private var moreShortsJob: kotlinx.coroutines.Job? = null

    /** Endless Shorts: when the viewer nears the end, fetch another batch from a new topic. */
    fun loadMoreShorts() {
        if (moreShortsJob?.isActive == true || shorts.value.loading) return
        val query = moreShorts.removeFirstOrNull() ?: return
        moreShortsJob = viewModelScope.launch {
            shorts.value = shorts.value.copy(loadingMore = true)
            val found = withContext(Dispatchers.IO) {
                runCatching { Catalog.shorts(listOf(query), wanted = 16) }.getOrDefault(emptyList())
            }
            shorts.value = shorts.value.copy(
                videos = (shorts.value.videos + found.shuffled()).distinctBy(Video::url),
                loadingMore = false, hasMore = moreShorts.isNotEmpty()
            )
        }
    }

    fun searchFor(text: String) {
        val term = text.trim()
        if (term.isEmpty()) return
        if (query.value == term && search.value.loading) return
        val key = term.lowercase(java.util.Locale.ROOT)
        query.value = term
        val recent = recentSearches.value.filterNot { it.equals(term, ignoreCase = true) }
        recentSearches.value = (listOf(term) + recent).take(12)
        preferences.edit().putString("recent_searches", recentSearches.value.joinToString("\n")).apply()
        suggestJob?.cancel()
        suggestions.value = emptyList()
        searchJob?.cancel()
        moreJob?.cancel()
        val cached = searchResults.get(key)
        if (cached != null) {
            nextSearch = cached.next
            search.value = Feed(cached.videos, hasMore = cached.next != null)
            return
        }
        nextSearch = null
        searchJob = viewModelScope.launch {
            search.value = Feed(loading = true)
            search.value = try {
                val warm = warming?.takeIf { it.first == key }?.second
                val page = warm?.let { runCatching { it.await() }.getOrNull() }
                    ?: withContext(Dispatchers.IO) { Catalog.searchPage(term) }
                searchResults.put(key, page)
                nextSearch = page.next
                page.videos.take(2).forEach(::prefetch)
                Feed(page.videos, hasMore = page.next != null)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                Feed(failed = true)
            }
        }
    }

    fun openChannel(url: String) {
        uploadsJob?.cancel()
        uploadsJob = load(uploads) { Catalog.uploads(url) }
    }

    private fun load(
        state: MutableStateFlow<Feed>,
        fallback: List<Video> = emptyList(),
        fetch: () -> List<Video>
    ) = viewModelScope.launch {
        state.value = Feed(fallback, loading = true)
        state.value = try {
            Feed((fallback + withContext(Dispatchers.IO) { fetch() }).distinctBy(Video::url))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            Feed(fallback, failed = true)
        }
    }

    fun favourite(video: Video) = viewModelScope.launch { library.favourite(video) }
    fun watched(video: Video) = viewModelScope.launch { library.watched(video) }
    fun subscribe(video: Video, remove: Boolean) = viewModelScope.launch {
        if (remove) library.unsubscribe(video.channelUrl)
        else library.subscribe(Subscription(video.channelUrl, video.channel))
    }
    fun removeSubscription(url: String) = viewModelScope.launch { library.unsubscribe(url) }
    fun clearHistory() = viewModelScope.launch { library.clearHistory() }

    override fun onCleared() {
        database.close()
        super.onCleared()
    }
}
