@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package pl.wrzuta

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener

/**
 * Reads YouTube progressive files (googlevideo URLs carrying `clen`) as a series of short
 * `&range=` requests instead of one long download. YouTube slows long single requests to about
 * real-time speed; short chunks fill the buffer at full connection speed, like NewPipe and yt-dlp do.
 */
internal class ChunkedDataSource(private val upstream: DataSource) : DataSource {
    private var spec: DataSpec? = null
    private var position = 0L
    private var end = 0L
    private var chunkStart = 0L
    private var chunkSize = FIRST_CHUNK

    override fun addTransferListener(transferListener: TransferListener) = upstream.addTransferListener(transferListener)

    override fun open(dataSpec: DataSpec): Long {
        val total = chunkableLength(dataSpec.uri)
        if (total == null || dataSpec.httpMethod != DataSpec.HTTP_METHOD_GET) {
            spec = null
            return upstream.open(dataSpec)
        }
        spec = dataSpec
        position = dataSpec.position
        if (position > total) throw androidx.media3.datasource.DataSourceException(
            androidx.media3.common.PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE)
        end = if (dataSpec.length != C.LENGTH_UNSET.toLong()) minOf(total, dataSpec.position + dataSpec.length) else total
        chunkSize = FIRST_CHUNK
        if (position < end) openChunk()
        return end - position
    }

    private fun openChunk() {
        val current = spec ?: return
        chunkStart = position
        val last = minOf(end, position + chunkSize) - 1
        chunkSize = minOf(chunkSize * 2, MAX_CHUNK)
        val uri = current.uri.buildUpon().appendQueryParameter("range", "$position-$last").build()
        upstream.open(current.buildUpon().setUri(uri).setPosition(0).setLength(C.LENGTH_UNSET.toLong()).build())
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (spec == null) return upstream.read(buffer, offset, length)
        if (length == 0) return 0
        while (true) {
            if (position >= end) return C.RESULT_END_OF_INPUT
            val read = upstream.read(buffer, offset, minOf(length.toLong(), end - position).toInt())
            if (read != C.RESULT_END_OF_INPUT) {
                position += read
                return read
            }
            // An empty response must go through Media3 retry limits instead of reopening forever.
            if (position == chunkStart) throw java.io.EOFException("Empty media range at $position")
            upstream.close()
            if (position >= end) return C.RESULT_END_OF_INPUT
            openChunk()
        }
    }

    override fun getUri(): Uri? = spec?.uri ?: upstream.uri

    override fun getResponseHeaders(): Map<String, List<String>> = upstream.responseHeaders

    override fun close() {
        spec = null
        upstream.close()
    }

    class Factory(private val upstream: DataSource.Factory) : DataSource.Factory {
        override fun createDataSource(): DataSource = ChunkedDataSource(upstream.createDataSource())
    }

    companion object {
        private const val FIRST_CHUNK = 512L * 1024
        private const val MAX_CHUNK = 4L * 1024 * 1024

        /** Content length of a chunkable YouTube progressive URL, or null for every other source. */
        internal fun chunkableLength(uri: Uri): Long? {
            if (uri.scheme != "https" || uri.host?.endsWith(".googlevideo.com") != true) return null
            if (uri.getQueryParameter("range") != null) return null
            return uri.getQueryParameter("clen")?.toLongOrNull()?.takeIf { it > 0 }
        }
    }
}
