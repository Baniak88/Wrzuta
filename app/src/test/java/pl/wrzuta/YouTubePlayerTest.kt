package pl.wrzuta

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class YouTubePlayerTest {
    @Test fun parsesSupportedVideoLinks() {
        val id = "aqz-KE-bpKQ"
        assertEquals(id, youtubeVideoId("https://www.youtube.com/watch?v=$id&t=2"))
        assertEquals(id, youtubeVideoId("https://youtu.be/$id"))
        assertEquals(id, youtubeVideoId("https://www.youtube.com/shorts/$id"))
        assertEquals(id, youtubeVideoId("https://www.youtube.com/live/$id"))
    }

    @Test fun rejectsUnexpectedHostsAndMalformedIds() {
        assertNull(youtubeVideoId("https://www.youtube.com.evil.invalid/watch?v=aqz-KE-bpKQ"))
        assertNull(youtubeVideoId("https://youtu.be@evil.invalid/aqz-KE-bpKQ"))
        assertNull(youtubeVideoId("https://www.youtube.com/watch?v=aqz-KE-bpKQ&v=abcdefghijk"))
        assertNull(youtubeVideoId("https://youtu.be/too-short"))
        assertNull(youtubeVideoId("http://youtu.be/aqz-KE-bpKQ"))
    }
}
