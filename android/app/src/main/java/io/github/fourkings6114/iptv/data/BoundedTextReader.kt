package io.github.fourkings6114.iptv.data

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream

/** Bounds actual received bytes even when Content-Length is absent or dishonest. */
object BoundedTextReader {
    const val METADATA_LIMIT = 16 * 1024 * 1024
    const val RELEASE_LIMIT = 2 * 1024 * 1024

    fun read(input: InputStream, maxBytes: Int): String {
        require(maxBytes > 0 && maxBytes < Int.MAX_VALUE)
        val output = ByteArrayOutputStream(minOf(maxBytes, 8192))
        val buffer = ByteArray(8192)
        while (true) {
            val count = input.read(buffer, 0, minOf(buffer.size, maxBytes - output.size() + 1))
            if (count < 0) break
            if (count == 0) throw IOException("Response stream made no progress")
            if (count > maxBytes - output.size()) throw IOException("Text response exceeds $maxBytes bytes")
            output.write(buffer, 0, count)
        }
        return output.toString(Charsets.UTF_8.name()).removePrefix("\uFEFF")
    }
}
