package pl.wrzuta

import java.net.InetAddress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.schabi.newpipe.extractor.exceptions.ContentNotAvailableException
import org.schabi.newpipe.extractor.exceptions.SignInConfirmNotBotException

class YouTubeRouteTest {
    @Test fun recognisesEnglishAndPolishBotChecks() {
        assertTrue(botCheck(SignInConfirmNotBotException("blocked")))
        assertTrue(botCheck(ContentNotAvailableException(
            "Got error LOGIN_REQUIRED: \"Zaloguj się, by potwierdzić, że nie jesteś botem\"")))
        assertTrue(botCheck(RuntimeException(ContentNotAvailableException(
            "Got error LOGIN_REQUIRED: \"Sign in to confirm you're not a bot\""))))
        assertFalse(botCheck(ContentNotAvailableException("Got error ERROR: \"Video unavailable\"")))
        assertFalse(botCheck(ContentNotAvailableException("Got error LOGIN_REQUIRED: \"Robot video\"")))
    }

    @Test fun botChecksAreRetriedNotTreatedAsGone() {
        assertFalse(blocked(ContentNotAvailableException("LOGIN_REQUIRED: nie jesteś botem")))
        assertTrue(blocked(ContentNotAvailableException("Video unavailable")))
    }

    @Test fun filtersAddressFamilies() {
        val v4 = InetAddress.getByAddress("example.org", byteArrayOf(192.toByte(), 0, 2, 1))
        val v6 = InetAddress.getByAddress("example.org", ByteArray(16).also { it[0] = 0x20; it[1] = 0x01; it[15] = 1 })
        val both = listOf(v6, v4)
        assertEquals(both, filterFamily(both, IpFamily.ANY))
        assertEquals(listOf(v6), filterFamily(both, IpFamily.V6))
        assertEquals(listOf(v4), filterFamily(both, IpFamily.V4))
    }
}
