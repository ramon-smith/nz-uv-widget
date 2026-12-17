package co.ck.mon.uvindex

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * Fetches only the start of the NIWA chart image: a Range request for the first IDAT bytes,
 * conditional on Last-Modified, falling back to the whole file if the layout has changed.
 */
class UviFetcher(site: String = "leigh") {
    private val url = URL("https://niwa.co.nz/static/uv-data/uvi_today/uvi_today_$site.png")

    sealed interface Outcome {
        data object NotModified : Outcome
        data class Updated(val lastModified: String?, val result: LineResult, val bytes: Int) : Outcome
    }

    fun fetch(ifModifiedSince: String?): Outcome {
        val c = open()
        c.setRequestProperty("Range", "bytes=${UviImage.IDAT_OFFSET}-${UviImage.RANGE_END}")
        if (ifModifiedSince != null) c.setRequestProperty("If-Modified-Since", ifModifiedSince)
        try {
            val code = c.responseCode
            val lastModified = c.getHeaderField("Last-Modified")
            return when (code) {
                HttpURLConnection.HTTP_NOT_MODIFIED -> Outcome.NotModified
                HttpURLConnection.HTTP_PARTIAL -> {
                    val body = c.inputStream.use { it.readBytes() }
                    val rows = try {
                        if (UviImage.startsWithIdat(body)) UviImage.topRows(body) else null
                    } catch (e: DecodeException) {
                        null
                    }
                    if (rows != null) {
                        Outcome.Updated(lastModified, UviLineReader.read(rows), body.size)
                    } else {
                        fetchWhole()
                    }
                }
                // The server ignored Range and sent the whole file.
                HttpURLConnection.HTTP_OK -> decodeWhole(lastModified, c.inputStream.use { it.readBytes() })
                else -> throw IOException("HTTP $code")
            }
        } finally {
            c.disconnect()
        }
    }

    private fun fetchWhole(): Outcome {
        val c = open()
        try {
            val code = c.responseCode
            if (code != HttpURLConnection.HTTP_OK) throw IOException("HTTP $code")
            return decodeWhole(c.getHeaderField("Last-Modified"), c.inputStream.use { it.readBytes() })
        } finally {
            c.disconnect()
        }
    }

    private fun decodeWhole(lastModified: String?, body: ByteArray): Outcome {
        if (body.size > 2_000_000) throw IOException("image too large: ${body.size} bytes")
        val result = try {
            UviLineReader.read(UviImage.topRows(body))
        } catch (e: DecodeException) {
            LineResult.Unreadable("image: ${e.message}", "")
        }
        return Outcome.Updated(lastModified, result, body.size)
    }

    private fun open(): HttpURLConnection = (url.openConnection() as HttpURLConnection).apply {
        connectTimeout = 15_000
        readTimeout = 15_000
        instanceFollowRedirects = true
        setRequestProperty("Accept-Encoding", "identity")
        setRequestProperty("User-Agent", "UVIndexWidget/1.0")
    }
}
