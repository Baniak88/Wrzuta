package pl.wrzuta

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RecentResultsTest {
    @Test fun staleStreamAddressesAreDiscarded() {
        var time = 10L
        val cache = RecentResults<String, String>(2, 90) { time }
        cache.put("video", "signed-address")
        time = 99
        assertEquals("signed-address", cache.get("video"))
        time = 100
        assertNull(cache.get("video"))
    }

    @Test fun leastRecentlyUsedSearchIsEvicted() {
        val cache = RecentResults<String, String>(2, 500) { 0 }
        cache.put("shorts", "first")
        cache.put("trailers", "second")
        assertEquals("first", cache.get("shorts"))
        cache.put("music", "third")
        assertNull(cache.get("trailers"))
        assertEquals("first", cache.get("shorts"))
    }
}
