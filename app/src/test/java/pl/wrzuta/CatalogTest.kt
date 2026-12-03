package pl.wrzuta

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CatalogTest {
    @Test fun identifiesMediaFromPathWithoutInspectingQuery() {
        assertEquals(MediaKind.HLS, mediaKind("https://example.org/live.M3U8?token=abc"))
        assertEquals(MediaKind.DASH, mediaKind("https://example.org/stream.mpd"))
        assertEquals(MediaKind.PROGRESSIVE, mediaKind("https://example.org/video.mp4"))
        assertNull(mediaKind("https://example.org/watch?title=video.mp4"))
    }

    @Test fun rejectsInsecureOrMalformedLinks() {
        assertNull(mediaKind("http://example.org/video.mp4"))
        assertNull(mediaKind("https://user:password@example.org/video.mp4"))
        assertNull(mediaKind("https:///video.mp4"))
        assertNull(mediaKind("not a URL"))
    }

    @Test fun formatsKnownDurations() {
        assertEquals("", durationLabel(-1))
        assertEquals("1:01", durationLabel(61))
        assertEquals("1:01:01", durationLabel(3661))
    }
}
