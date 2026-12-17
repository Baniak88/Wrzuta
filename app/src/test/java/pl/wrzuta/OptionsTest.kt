package pl.wrzuta

import org.junit.Assert.*
import org.junit.Test

class OptionsTest {
    private val a = Video("1", "First", channelUrl = "a", watchedAt = 10)
    private val b = Video("2", "Next", channelUrl = "b")
    private val c = a.copy(url = "3", watchedAt = 0)

    @Test fun recentChannelsComeFirstAndWatchedItemsAreSkipped() {
        assertEquals(listOf(c, b), Options().rank(listOf(b, a, c), listOf(a)))
    }

    @Test fun resetKeepsHistoryAndLearnsAgain() {
        val history = listOf(a)
        val options = Options(resetAt = 10)
        assertEquals(listOf(b, c), options.rank(listOf(b, c), history))
        assertEquals(10L, history.single().watchedAt)
        assertEquals(listOf(c, b), options.rank(listOf(b, c), listOf(a.copy(watchedAt = 11))))
    }

    @Test fun filtersAlsoApplyToCachedPages() {
        val options = Options(blocked = setOf("a")).toggle("SHORTS")
        val page = Feed(listOf(a, b, c, b.copy(shorts = true)), hasMore = true)
        assertEquals(Feed(listOf(b), hasMore = true), options.filter(page))
        assertTrue(options.toggle("SHORTS").allows(b.copy(shorts = true)))
        assertTrue(options.signals(listOf(a)).isEmpty())
    }
}
