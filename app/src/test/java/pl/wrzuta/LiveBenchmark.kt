package pl.wrzuta

import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Test
import org.schabi.newpipe.extractor.MediaFormat
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import java.util.concurrent.TimeUnit

/** Network timing probe. Runs only with -Plive (see app/build.gradle.kts), never in the normal suite. */
class LiveBenchmark {
    private fun <T> timed(label: String, block: () -> T): T {
        val start = System.nanoTime()
        val result = runCatching(block)
        println("BENCH $label: ${(System.nanoTime() - start) / 1_000_000} ms" +
            (result.exceptionOrNull()?.let { " FAILED ${it.javaClass.simpleName}: ${it.message?.take(200)}" } ?: ""))
        return result.getOrThrow()
    }

    private val http = OkHttpClient.Builder().readTimeout(20, TimeUnit.SECONDS).build()

    private fun throughput(label: String, url: String, range: String?) {
        runCatching {
            val request = Request.Builder().url(url).apply { if (range != null) header("Range", range) }.build()
            val start = System.nanoTime()
            http.newCall(request).execute().use { response ->
                val firstByte = (System.nanoTime() - start) / 1_000_000
                val source = response.body!!.byteStream()
                val buffer = ByteArray(64 * 1024)
                var total = 0L
                val until = System.nanoTime() + 4_000_000_000L
                while (System.nanoTime() < until) {
                    val read = source.read(buffer)
                    if (read < 0) break
                    total += read
                }
                val seconds = (System.nanoTime() - start) / 1e9
                println("BENCH $label: HTTP ${response.code} firstByte=${firstByte}ms ${total / 1024} KiB in " +
                    "%.1fs = %.0f KiB/s".format(seconds, total / 1024 / seconds))
            }
        }.onFailure { println("BENCH $label FAILED ${it.message}") }
    }

    @Test fun measure() {
        val results = timed("search") { Catalog.search("lofi music") }
        println("BENCH results=${results.size}")
        results.filterNot(Video::shorts).take(3).forEachIndexed { index, video ->
            val extractor = timed("[$index] fetchPage") { Catalog.streamExtractor(video.url) }
            val hls = timed("[$index] hls") { runCatching { extractor.hlsUrl }.getOrNull().orEmpty() }
            val dash = timed("[$index] dash") { runCatching { extractor.dashMpdUrl }.getOrNull().orEmpty() }
            val muxed = timed("[$index] videoStreams") { extractor.videoStreams }
            val videoOnly = timed("[$index] videoOnlyStreams") { extractor.videoOnlyStreams }
            val audio = timed("[$index] audioStreams") { extractor.audioStreams }
            timed("[$index] related") { extractor.relatedItems?.items?.size }
            println("BENCH [$index] hls=${hls.isNotBlank()} dash=${dash.isNotBlank()} " +
                "muxed=${muxed.map { "${it.format?.name}:${it.height}:${it.deliveryMethod}" }} " +
                "videoOnly=${videoOnly.map { "${it.format?.name}:${it.height}:${it.deliveryMethod}" }} " +
                "audio=${audio.map { "${it.format?.name}:${it.averageBitrate}:${it.deliveryMethod}" }}")
            if (index == 0) {
                muxed.firstOrNull { it.format == MediaFormat.MPEG_4 && it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP }
                    ?.let { throughput("[0] muxed ${it.height}p open range", it.content, "bytes=0-") }
                val v720 = videoOnly.filter { it.format == MediaFormat.MPEG_4 && it.height <= 720 &&
                    it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP }.maxByOrNull { it.height }
                v720?.let {
                    throughput("[0] video ${it.height}p open range", it.content, "bytes=0-")
                    throughput("[0] video ${it.height}p 1MiB range", it.content, "bytes=0-1048575")
                    throughput("[0] video ${it.height}p &range param", it.content + "&range=0-1048575", null)
                }
            }
        }
    }
}
