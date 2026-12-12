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

class HomeSectionTest {
    @Test fun keepsOrderAndVisibilityAndAddsNewSections() {
        val parsed = HomeSection.parse("shorts:0,hero:1,unknown:1")
        assertEquals(listOf("shorts", "hero"), parsed.take(2).map { it.id })
        assertEquals(false, parsed.first().visible)
        assertEquals(HomeSection.defaults.size, parsed.size)
        assertEquals(HomeSection.defaults.filter { it.id !in listOf("shorts", "hero") }.map { it.id },
            parsed.drop(2).map { it.id })
        assertEquals(parsed, HomeSection.parse(HomeSection.format(parsed)))
    }

    @Test fun usesDefaultsWhenNothingIsSaved() {
        assertEquals(HomeSection.defaults, HomeSection.parse(null))
    }

    @org.junit.Test
    fun decodesHtmlEntitiesInSuggestions() {
        org.junit.Assert.assertEquals("mgła live", decodeEntities("mg&#322;a live"))
        org.junit.Assert.assertEquals("Żółć & \"x\" ś", decodeEntities("&#379;&#xF3;&#322;&#263; &amp; &quot;x&quot; &#x15b;"))
        org.junit.Assert.assertEquals("a &unknown; b", decodeEntities("a &unknown; b"))
    }
}

class DiscoveryTest {
    @Test fun shortsFollowTheRegionLanguage() {
        val poland = Discovery.shortsPlan("PL")
        assertEquals(listOf("#shorts Polska", "#shorts polski", "shorts Polska", "#shorts"), poland.opening)
        assertEquals("#shorts śmieszne", poland.topics.first())
        val germany = Discovery.shortsPlan("de")
        assertEquals("#shorts Deutschland", germany.opening.first())
        assertEquals("#shorts lustig", germany.topics.first())
    }

    @Test fun englishTopicsOutsideTheUsNameTheCountry() {
        assertEquals("#shorts funny", Discovery.shortsPlan("US").topics.first())
        assertEquals("#shorts funny Nederland", Discovery.shortsPlan("NL").topics.first())
        assertEquals("#shorts funny", Discovery.shortsPlan("").topics.first())
    }

    @Test fun interleavesWithoutRepeats() {
        assertEquals(listOf(1, 4, 2, 3, 6), Discovery.interleave(listOf(listOf(1, 2, 3), listOf(4, 2, 6)), key = { it }))
    }

    @Test fun sprinklesExtraItemsEvenly() {
        assertEquals(listOf(1, 2, 9, 3, 4, 8, 7), Discovery.sprinkle(listOf(1, 2, 3, 4), listOf(9, 8, 7)))
        assertEquals(listOf(1, 2), Discovery.sprinkle(listOf(1, 2), emptyList()))
    }
}
