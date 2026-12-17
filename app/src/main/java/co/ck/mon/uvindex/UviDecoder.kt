package co.ck.mon.uvindex

import java.io.ByteArrayOutputStream
import java.util.zip.DataFormatException
import java.util.zip.Inflater
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt

/** UV categories, coloured as NIWA colours the reading text (WHO standard colours). */
enum class UvCategory(val label: String, val rgb: Int) {
    LOW("Low", 0x289500),
    MODERATE("Moderate", 0xF7E400),
    HIGH("High", 0xF85900),
    VERY_HIGH("Very high", 0xD8001D),
    EXTREME("Extreme", 0x6B49C8);

    companion object {
        /** WHO bands on a whole-number index: 0–2, 3–5, 6–7, 8–10, 11+. */
        fun forIndex(uvi: Int): UvCategory = when {
            uvi <= 2 -> LOW
            uvi <= 5 -> MODERATE
            uvi <= 7 -> HIGH
            uvi <= 10 -> VERY_HIGH
            else -> EXTREME
        }

        /** The category whose colour is close to [rgb], or null if none is. */
        fun nearest(rgb: Int): UvCategory? {
            val best = entries.minBy { colourDistance(it.rgb, rgb) }
            return best.takeIf { colourDistance(it.rgb, rgb) <= 60 * 60 * 3 }
        }

        private fun colourDistance(a: Int, b: Int): Int {
            var d = 0
            for (shift in intArrayOf(16, 8, 0)) {
                val x = (a shr shift and 0xFF) - (b shr shift and 0xFF)
                d += x * x
            }
            return d
        }
    }
}

sealed interface LineResult {
    data class Reading(val hour: Int, val minute: Int, val uvi: Double, val category: UvCategory) : LineResult
    /** The image has no "At hh:mm(NZDT) UVI = x.x" line. */
    data object NoReading : LineResult
    /** There is a line, but it could not be read safely. [detail] shows what was recognised. */
    data class Unreadable(val reason: String, val detail: String) : LineResult
}

class DecodeException(message: String) : Exception(message)

/** Decodes just the top rows of the NIWA UVI chart PNG. */
object UviImage {
    const val WIDTH = 490
    const val TEXT_TOP = 24
    const val TEXT_ROWS = 13
    const val ROWS_NEEDED = TEXT_TOP + TEXT_ROWS

    /** Where the first IDAT chunk starts, while the chunks before it keep their size. */
    const val IDAT_OFFSET = 2488L
    const val RANGE_END = 8191L

    private val SIGNATURE = byteArrayOf(-119, 80, 78, 71, 13, 10, 26, 10)

    fun isPng(data: ByteArray) = data.size >= 8 && data.copyOfRange(0, 8).contentEquals(SIGNATURE)

    /** True if [data] (a Range response from [IDAT_OFFSET]) begins with an IDAT chunk header. */
    fun startsWithIdat(data: ByteArray) = data.size >= 8 && chunkType(data, 4) == "IDAT"

    /**
     * Returns the first [rows] rows as 0xRRGGBB pixels. [data] is a whole PNG file, or a byte range that
     * starts at an IDAT chunk (then the verified format is assumed: 490 px wide, 8-bit RGBA, not interlaced).
     * The data may be cut short: only enough compressed bytes for [rows] rows are needed.
     */
    fun topRows(data: ByteArray, rows: Int = ROWS_NEEDED): Array<IntArray> {
        var width = WIDTH
        var bpp = 4
        var pos: Long
        if (isPng(data)) {
            if (data.size < 33 || chunkType(data, 12) != "IHDR") throw DecodeException("no IHDR chunk")
            width = int32(data, 16)
            val bitDepth = data[24].toInt() and 0xFF
            val colourType = data[25].toInt() and 0xFF
            val interlace = data[28].toInt() and 0xFF
            if (bitDepth != 8 || interlace != 0) throw DecodeException("unsupported PNG: depth $bitDepth, interlace $interlace")
            bpp = when (colourType) {
                6 -> 4
                2 -> 3
                else -> throw DecodeException("unsupported PNG colour type $colourType")
            }
            if (width < 100 || width > 4000) throw DecodeException("unexpected width $width")
            pos = 8
        } else {
            if (!startsWithIdat(data)) throw DecodeException("range does not start at an IDAT chunk")
            pos = 0
        }

        // Join the IDAT payloads; a truncated chunk contributes what is there.
        val payload = ByteArrayOutputStream()
        var seenIdat = false
        while (pos + 8 <= data.size) {
            val p = pos.toInt()
            val length = int32(data, p).toLong() and 0xFFFFFFFFL
            val type = chunkType(data, p + 4)
            if (type == "IDAT") {
                seenIdat = true
                val start = p + 8
                val end = minOf(data.size.toLong(), start + length).toInt()
                payload.write(data, start, end - start)
            } else if (seenIdat || type == "IEND") {
                break
            }
            pos += 12 + length
        }
        if (!seenIdat) throw DecodeException("no IDAT chunk")

        val stride = width * bpp
        val raw = ByteArray(rows * (stride + 1))
        val inflater = Inflater()
        try {
            inflater.setInput(payload.toByteArray())
            var off = 0
            while (off < raw.size) {
                val n = inflater.inflate(raw, off, raw.size - off)
                if (n == 0) break
                off += n
            }
            if (off < raw.size) throw DecodeException("only ${off / (stride + 1)} of $rows rows in the data")
        } catch (e: DataFormatException) {
            throw DecodeException("bad compressed data: ${e.message}")
        } finally {
            inflater.end()
        }

        val out = Array(rows) { IntArray(width) }
        var prev = IntArray(stride)
        for (r in 0 until rows) {
            val base = r * (stride + 1)
            val filter = raw[base].toInt() and 0xFF
            val cur = IntArray(stride)
            for (i in 0 until stride) {
                val x = raw[base + 1 + i].toInt() and 0xFF
                val a = if (i >= bpp) cur[i - bpp] else 0
                val b = prev[i]
                val c = if (i >= bpp) prev[i - bpp] else 0
                cur[i] = when (filter) {
                    0 -> x
                    1 -> x + a
                    2 -> x + b
                    3 -> x + (a + b) / 2
                    4 -> x + paeth(a, b, c)
                    else -> throw DecodeException("bad filter $filter in row $r")
                } and 0xFF
            }
            for (px in 0 until width) {
                val i = px * bpp
                out[r][px] = (cur[i] shl 16) or (cur[i + 1] shl 8) or cur[i + 2]
            }
            prev = cur
        }
        return out
    }

    private fun paeth(a: Int, b: Int, c: Int): Int {
        val p = a + b - c
        val pa = abs(p - a)
        val pb = abs(p - b)
        val pc = abs(p - c)
        return if (pa <= pb && pa <= pc) a else if (pb <= pc) b else c
    }

    private fun int32(d: ByteArray, i: Int) =
        (d[i].toInt() and 0xFF shl 24) or (d[i + 1].toInt() and 0xFF shl 16) or
            (d[i + 2].toInt() and 0xFF shl 8) or (d[i + 3].toInt() and 0xFF)

    private fun chunkType(d: ByteArray, i: Int) = String(d, i, 4, Charsets.US_ASCII)
}

/** Reads "At 17:30(NZDT) UVI = 1.8" from image rows 24–36 by matching glyph templates. */
object UviLineReader {
    private const val INK = 0.35f
    private const val MAX_SCORE = 12f
    private const val MIN_MARGIN = 3f
    private const val WINDOW = 12
    private const val ROWS = UviImage.TEXT_ROWS

    private class Template(val label: Char, val cov: Array<FloatArray>)
    private class Glyph(val cov: Array<FloatArray>)
    private class Match(val label: Char?, val score: Float, val second: Char?, val secondScore: Float)

    private val templates: List<Template> by lazy {
        val list = GLYPH_TEMPLATE_DATA.map { (label, w, csv) ->
            val v = csv.split(',').map { it.toFloat() }
            Template(label, Array(ROWS) { y -> FloatArray(w) { x -> v[y * w + x] } })
        }.toMutableList()
        if (list.none { it.label == '6' }) {
            // No real "6" captured yet: use a "9" turned 180° within the digit rows 0–10.
            list.filter { it.label == '9' }.forEach { nine ->
                val w = nine.cov[0].size
                list += Template('6', Array(ROWS) { y ->
                    if (y <= 10) FloatArray(w) { x -> nine.cov[10 - y][w - 1 - x] } else nine.cov[y].copyOf()
                })
            }
        }
        list
    }

    fun read(rows: Array<IntArray>): LineResult {
        val glyphs = segment(rows) ?: return LineResult.NoReading
        if (glyphs.second.size < 8) return LineResult.NoReading
        val matches = glyphs.second.map { classify(it) }
        val labels = matches.map { it.label }
        val detail = describe(matches)

        // Time: the first ":" with one or two digits before it and two after it.
        var timeEnd = -1
        var hour = -1
        var minute = -1
        for (j in labels.indices) {
            if (labels[j] != ':' || j < 1 || j + 2 >= labels.size) continue
            if (!labels[j - 1].isDigitLabel() || !labels[j + 1].isDigitLabel() || !labels[j + 2].isDigitLabel()) continue
            val h = (if (j >= 2 && labels[j - 2].isDigitLabel()) "${labels[j - 2]}" else "") + labels[j - 1]
            hour = h.toInt()
            minute = "${labels[j + 1]}${labels[j + 2]}".toInt()
            timeEnd = j + 2
            break
        }
        if (timeEnd < 0 || hour > 23 || minute > 59) return LineResult.Unreadable("time not found", detail)

        // Value: the line ends in d.d or dd.d.
        val n = labels.size
        if (n - 3 <= timeEnd || !labels[n - 1].isDigitLabel() || labels[n - 2] != '.' || !labels[n - 3].isDigitLabel()) {
            return LineResult.Unreadable("value not found", detail)
        }
        val tens = if (n - 4 > timeEnd && labels[n - 4].isDigitLabel()) "${labels[n - 4]}" else ""
        val uvi = "$tens${labels[n - 3]}.${labels[n - 1]}".toDouble()
        if (uvi > 25) return LineResult.Unreadable("value $uvi too high", detail)

        // The text colour must agree with the value (either rounding at a band edge is accepted).
        val allowed = setOf(UvCategory.forIndex(floor(uvi).toInt()), UvCategory.forIndex(uvi.roundToInt()))
        val byColour = UvCategory.nearest(glyphs.first)
        if (byColour != null && byColour !in allowed) {
            return LineResult.Unreadable("colour says ${byColour.label} but value is $uvi", detail)
        }
        return LineResult.Reading(hour, minute, uvi, byColour ?: UvCategory.forIndex(uvi.roundToInt()))
    }

    /** What each glyph of the line was read as ("?" = rejected), for logs and tests. */
    fun describe(rows: Array<IntArray>): String =
        segment(rows)?.second?.map { classify(it) }?.let { describe(it) } ?: ""

    private fun describe(matches: List<Match>) = matches.joinToString(" ") { m ->
        (m.label?.toString() ?: "?") + "(" + "%.1f".format(m.score) + ")"
    }

    private fun Char?.isDigitLabel() = this != null && this in '0'..'9'

    /** Text colour, and the glyphs of the line cropped with 1 px padding; null if there is no ink. */
    private fun segment(rows: Array<IntArray>): Pair<Int, List<Glyph>>? {
        val lines = (0 until ROWS).map { rows[UviImage.TEXT_TOP + it] }
        val width = lines[0].size

        // The fully inked pixel is the darkest one; anti-aliased edges blend it with white.
        var text = 0xFFFFFF
        var darkest = 0
        for (line in lines) for (p in line) {
            val dark = 765 - (p shr 16 and 0xFF) - (p shr 8 and 0xFF) - (p and 0xFF)
            if (dark > darkest) { darkest = dark; text = p }
        }
        if (darkest < 150) return null

        // Measure coverage on the channel where the text colour is darkest (blue for green to red, green for purple).
        val shift = intArrayOf(16, 8, 0).maxBy { 255 - (text shr it and 0xFF) }
        val range = (255 - (text shr shift and 0xFF)).toFloat()
        val cov = Array(ROWS) { y ->
            FloatArray(width) { x -> ((255 - (lines[y][x] shr shift and 0xFF)) / range).coerceIn(0f, 1f) }
        }

        val glyphs = mutableListOf<Glyph>()
        var x = 0
        while (x < width) {
            if (!isInk(cov, x)) { x++; continue }
            val start = x
            while (x < width && isInk(cov, x)) x++
            val a = maxOf(0, start - 1)
            val b = minOf(width - 1, x)
            glyphs += Glyph(Array(ROWS) { y -> cov[y].copyOfRange(a, b + 1) })
        }
        return text to glyphs
    }

    private fun isInk(cov: Array<FloatArray>, x: Int) = (0 until ROWS).any { cov[it][x] > INK }

    private fun classify(g: Glyph): Match {
        val best = HashMap<Char, Float>()
        for (t in templates) {
            val d = distance(t.cov, g.cov)
            if (d < (best[t.label] ?: Float.MAX_VALUE)) best[t.label] = d
        }
        val sorted = best.entries.sortedBy { it.value }
        val first = sorted[0]
        val second = sorted[1]
        var label: Char? = first.key
        if (first.value > MAX_SCORE) {
            label = null
        } else if (label == '3' || label == '8') {
            // 3 and 8 are close by shape; an 8 has a left stroke in rows 4–6, a 3 does not.
            label = if (leftInk(g.cov) > 0.5f) '8' else '3'
        } else if (label == ':' || label == '.') {
            label = dotOrColon(g.cov)
        } else if (second.value - first.value < MIN_MARGIN) {
            label = null
        }
        return Match(label, first.value, second.key, second.value)
    }

    /** Left-align both in a 12 px window, shift the candidate by −1/0/+1, sum of absolute differences. */
    private fun distance(t: Array<FloatArray>, c: Array<FloatArray>): Float {
        var best = Float.MAX_VALUE
        for (s in -1..1) {
            var d = 0f
            for (y in 0 until ROWS) for (x in 0 until WINDOW) {
                val tv = if (x < t[y].size) t[y][x] else 0f
                val cx = x - s
                val cv = if (cx >= 0 && cx < c[y].size) c[y][cx] else 0f
                d += abs(tv - cv)
            }
            if (d < best) best = d
        }
        return best
    }

    private fun leftInk(c: Array<FloatArray>): Float {
        val cols = c[0].indices.filter { x -> (0 until ROWS).any { c[it][x] > INK } }
        if (cols.isEmpty()) return 0f
        val a = cols.first()
        val limit = a + (cols.last() - a + 1) / 3
        var m = 0f
        for (y in 4..6) for (x in a until limit) m = maxOf(m, c[y][x])
        return m
    }

    /** A colon has ink in the upper rows and the lower rows with a gap between; a dot only low down. */
    private fun dotOrColon(c: Array<FloatArray>): Char? {
        val ink = BooleanArray(ROWS) { y -> c[y].any { it > INK } }
        val upper = (0..6).filter { ink[it] }
        val lower = (7..10).filter { ink[it] }
        if (lower.isEmpty()) return null
        if (upper.isEmpty()) return '.'
        val gap = (upper.last() + 1 until lower.first()).any { !ink[it] }
        return if (gap) ':' else null
    }
}
