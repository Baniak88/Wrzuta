package pl.wrzuta

import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class YouTubeEmbedTest {
    @Test fun buildsOfficialEmbedWithStartAndOrigin() {
        val page = embedPage(EmbeddedVideo("https://youtu.be/KLnnLXT9gNQ", 75), "pl")!!
        assertTrue("https://www.youtube.com/embed/KLnnLXT9gNQ?autoplay=1" in page)
        assertTrue("hl=pl" in page)
        assertTrue("start=75" in page)
        assertTrue("enablejsapi=1" in page)
        assertTrue("origin=https://pl.wrzuta" in page)
    }

    @Test fun rejectsOtherAddressesAndUnsafeLanguage() {
        assertNull(embedPage(EmbeddedVideo("https://example.org/watch?v=KLnnLXT9gNQ"), "pl"))
        assertTrue("hl=en" in embedPage(EmbeddedVideo("https://youtu.be/KLnnLXT9gNQ"), "\"><script>")!!)
    }
}
