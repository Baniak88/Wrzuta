package pl.wrzuta

import org.junit.Assert.assertEquals
import org.junit.Test

class MetadataTest {
    @Test fun polishMetadataDoesNotDependOnRegion() {
        assertEquals("pl", youtubeLanguage("pl"))
        assertEquals("pl", youtubeLanguage("pl-US"))
        assertEquals("en-GB", youtubeLanguage("en-PL"))
    }

    @Test fun polishIsAppliedToActualExtractorsEvenWithForeignRegion() {
        Catalog.configure("DE", "pl")
        try {
            val service = org.schabi.newpipe.extractor.ServiceList.YouTube
            val url = "https://www.youtube.com/watch?v=abcdefghijk"
            for (extractor in listOf(service.getStreamExtractor(url), service.getSearchExtractor("test"),
                service.getCommentsExtractor(url))) {
                Catalog.localize(extractor)
                assertEquals("pl", extractor.extractorLocalization.languageCode)
                assertEquals("DE", extractor.extractorContentCountry.countryCode)
                org.junit.Assert.assertNotNull(extractor.timeAgoParser)
            }
        } finally {
            Catalog.configure("GB", "en")
        }
    }

    @Test fun commentsKeepLineBreaksAndDecodeSpaces() {
        assertEquals("Czyli karma\n Złotego Melona 😏",
            plainText("Czyli karma\n&nbsp;Złotego&#160;Melona &#x1F60F;"))
        assertEquals("A & B <3", plainText("A &amp; B &lt;3"))
    }
}
