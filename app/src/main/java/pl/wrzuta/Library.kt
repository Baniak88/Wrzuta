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

@Database(entities = [Video::class, Subscription::class], version = 1, exportSchema = false)
abstract class LibraryDatabase : RoomDatabase() {
    abstract fun library(): LibraryDao
}

data class Feed(val videos: List<Video> = emptyList(), val loading: Boolean = false, val failed: Boolean = false)

class WrzutaModel(app: Application) : AndroidViewModel(app) {
    private val database = Room.databaseBuilder(app, LibraryDatabase::class.java, "library.db").build()
    private val library = database.library()
    val favourites = library.favourites()
    val history = library.history()
    val subscriptions = library.subscriptions()
    private val preferences = app.getSharedPreferences("display", 0)
    val theme = MutableStateFlow(preferences.getInt("theme", 0))
    val home = MutableStateFlow(Feed(loading = true))
    val search = MutableStateFlow(Feed())
    val shorts = MutableStateFlow(Feed(loading = true))
    val uploads = MutableStateFlow(Feed())
    val selection = MutableStateFlow<Video?>(null)
    val query = MutableStateFlow("")
    private val searchResults = RecentResults<String, List<Video>>(24, 300_000)
    val recentSearches = MutableStateFlow<List<String>>(emptyList())
    private var searchJob: kotlinx.coroutines.Job? = null
    private var uploadsJob: kotlinx.coroutines.Job? = null

    init { refreshHome() }

    fun setTheme(value: Int) {
        preferences.edit().putInt("theme", value).apply()
        theme.value = value
    }

    fun refreshHome() = load(home, listOf(Catalog.sample)) { Catalog.home() }
    fun refreshShorts() = load(shorts) { Catalog.search("#shorts", shorts = true) }

    fun searchFor(text: String) {
        val term = text.trim()
        if (term.isEmpty()) return
        if (query.value == term && search.value.loading) return
        val key = term.lowercase(java.util.Locale.ROOT)
        query.value = term
        val recent = recentSearches.value.filterNot { it.equals(term, ignoreCase = true) }
        recentSearches.value = (listOf(term) + recent).take(6)
        searchJob?.cancel()
        val cached = searchResults.get(key)
        if (cached != null) {
            search.value = Feed(cached)
            return
        }
        searchJob = load(search) {
            Catalog.search(term).also { searchResults.put(key, it) }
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
