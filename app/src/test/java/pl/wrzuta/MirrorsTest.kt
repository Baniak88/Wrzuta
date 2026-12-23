package pl.wrzuta

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test

class MirrorsTest {
    @Test fun firstWorkingServerWinsAndTheRestAreCancelled() = runBlocking {
        var cancelled = false
        val won = withTimeout(5_000) {
            firstSuccess<String>(listOf(
                { null },
                { try { awaitCancellation() } catch (e: CancellationException) { cancelled = true; throw e } },
                { kotlinx.coroutines.delay(50); "ok" }
            ))
        }
        assertEquals("ok", won)
        assertTrue(cancelled)
        assertNull(firstSuccess<String>(listOf({ null }, { null })))
    }

    @Test fun mixesBothKindsWithTheLastWorkingServerFirst() {
        val piped = (1..4).map { Mirror(MirrorKind.PIPED, "https://p$it.example") }
        val invidious = (1..4).map { Mirror(MirrorKind.INVIDIOUS, "https://i$it.example") }
        val order = mirrorOrder(piped + invidious, invidious[2])
        assertEquals(invidious[2], order.first())
        assertEquals((piped + invidious).toSet(), order.toSet())
        assertEquals(8, order.size)
        assertEquals(2, order.take(6).map { it.kind }.toSet().size)
    }

    @Test fun readsServerLists() {
        assertEquals(listOf(Mirror(MirrorKind.PIPED, "https://api.example")),
            pipedInstances("""[{"api_url":"https://api.example/"},{"api_url":"http://plain.example"}]"""))
        assertEquals(listOf("https://a.example", "https://c.example"), invidiousInstances("""[
            ["a",{"type":"https","api":true,"uri":"https://a.example"}],
            ["b",{"type":"https","api":false,"uri":"https://b.example"}],
            ["c",{"type":"https","api":null,"uri":"https://c.example"}],
            ["d",{"type":"onion","api":true,"uri":"http://d.onion"}]]""").map { it.base })
    }

    @Test fun readsPipedVideo() {
        val source = pipedSource("""{"title":"T","livestream":false,"hls":"https://x.example/m.m3u8","views":5,
            "videoStreams":[
              {"url":"https://x.example/360","mimeType":"video/mp4","quality":"360p","videoOnly":false,"codec":null},
              {"url":"https://x.example/720v","mimeType":"video/webm","quality":"720p","videoOnly":true,"codec":"vp9","fps":30},
              {"url":"https://x.example/720a","mimeType":"video/mp4","quality":"720p","videoOnly":true,"codec":"avc1.4d401f","fps":30},
              {"url":"https://x.example/1080","mimeType":"video/mp4","quality":"1080p60","videoOnly":true,"codec":"avc1.64","fps":60}],
            "audioStreams":[
              {"url":"https://x.example/dub","mimeType":"audio/webm","codec":"opus","bitrate":999999,"audioTrackType":"DUBBED"},
              {"url":"https://x.example/opus","mimeType":"audio/webm","codec":"opus","bitrate":130000,"audioTrackType":null},
              {"url":"https://x.example/aac","mimeType":"audio/mp4","codec":"mp4a","bitrate":140000}],
            "relatedStreams":[{"url":"/watch?v=KLnnLXT9gNQ","title":"R","uploaderName":"U","uploaderUrl":"/channel/UCabc","duration":60}]}""",
            "https://x.example")!!
        assertEquals("https://x.example/720a", source.url)
        assertEquals("https://x.example/opus", source.audioUrl)
        assertEquals(MediaKind.PROGRESSIVE, source.kind)
        assertTrue(source.mirror)
        assertEquals(listOf("1080p60", "720p", "360p"), source.qualities.map { it.label })
        assertEquals("https://www.youtube.com/channel/UCabc", source.details.related.single().channelUrl)
    }

    @Test fun readsInvidiousVideoAndResolvesRelativeLinks() {
        val source = invidiousSource("""{"title":"T","liveNow":false,
            "adaptiveFormats":[
              {"url":"/videoplayback?itag=136","type":"video/mp4; codecs=\"avc1.4d401f\"","qualityLabel":"720p","fps":30,"bitrate":"1000"},
              {"url":"/videoplayback?itag=251","type":"audio/webm; codecs=\"opus\"","bitrate":"130000"}],
            "formatStreams":[{"url":"http://plain.example/18","type":"video/mp4","qualityLabel":"360p"}],
            "captions":[{"label":"Polish (auto-generated)","language_code":"pl","url":"/api/v1/captions/x?label=Polish"}]}""",
            "https://i.example")!!
        assertEquals("https://i.example/videoplayback?itag=136", source.url)
        assertEquals("https://i.example/videoplayback?itag=251", source.audioUrl)
        assertEquals(StreamCaption("https://i.example/api/v1/captions/x?label=Polish", "pl", true), source.captions.single())
        assertNull(invidiousSource("""{"error":"Sign in to confirm you're not a bot"}""", "https://i.example"))
    }

    @Test fun addressFamilyAppliesOnlyToYouTube() {
        assertTrue(youtubeHost("rr1.googlevideo.com"))
        assertTrue(youtubeHost("www.youtube.com"))
        assertFalse(youtubeHost("inv.nadeko.net"))
        assertFalse(youtubeHost("notyoutube.com"))
    }
}
