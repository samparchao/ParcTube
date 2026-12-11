package com.parctube.app.player.sabr

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import java.io.IOException

/**
 * Serves `sabr://f/<format index>` byte ranges from a [SabrSession]; anything else goes to the
 * normal HTTP data source (captions, for example).
 */
@UnstableApi
class SabrDataSource(private val session: SabrSession, private val upstream: DataSource) : BaseDataSource(true) {

    class Factory(private val session: SabrSession, private val upstream: DataSource.Factory, private val listener: TransferListener?) :
        DataSource.Factory {
        override fun createDataSource(): DataSource =
            SabrDataSource(session, upstream.createDataSource()).also { ds -> listener?.let { ds.addTransferListener(it) } }
    }

    private var data: ByteArray? = null
    private var readPos = 0
    private var remaining = 0
    private var uri: Uri? = null
    private var usingUpstream = false

    override fun open(dataSpec: DataSpec): Long {
        uri = dataSpec.uri
        if (dataSpec.uri.scheme != "sabr") {
            usingUpstream = true
            return upstream.open(dataSpec)
        }
        usingUpstream = false
        transferInitializing(dataSpec)
        val format = session.format(dataSpec.uri.lastPathSegment?.toIntOrNull() ?: throw IOException("bad SABR uri ${dataSpec.uri}"))
        val position = dataSpec.position
        val bytes: ByteArray
        val base: Long
        if (position < format.headerLength) {
            bytes = session.header(format)
            base = 0
        } else {
            val index = session.index(format) ?: throw IOException("SABR: itag ${format.itag} has no segment index")
            val i = index.find(position)
            if (i < 0) throw IOException("SABR: no segment at byte $position of itag ${format.itag}")
            bytes = session.segment(format, i, index.offsets[i], index.startMs[i])
            base = index.offsets[i]
        }
        val start = (position - base).toInt()
        if (start < 0 || start > bytes.size) throw IOException("SABR: byte $position outside the segment (${bytes.size} B at $base)")
        val available = bytes.size - start
        val length = if (dataSpec.length == C.LENGTH_UNSET.toLong()) available else minOf(dataSpec.length, available.toLong()).toInt()
        data = bytes
        readPos = start
        remaining = length
        transferStarted(dataSpec)
        return length.toLong()
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (usingUpstream) return upstream.read(buffer, offset, length)
        if (length == 0) return 0
        if (remaining == 0) return C.RESULT_END_OF_INPUT
        val n = minOf(length, remaining)
        System.arraycopy(data!!, readPos, buffer, offset, n)
        readPos += n
        remaining -= n
        bytesTransferred(n)
        return n
    }

    override fun getUri(): Uri? = if (usingUpstream) upstream.uri else uri

    override fun getResponseHeaders(): Map<String, List<String>> = if (usingUpstream) upstream.responseHeaders else emptyMap()

    override fun close() {
        if (usingUpstream) {
            usingUpstream = false
            upstream.close()
            return
        }
        if (data != null) {
            data = null
            transferEnded()
        }
        uri = null
    }
}
