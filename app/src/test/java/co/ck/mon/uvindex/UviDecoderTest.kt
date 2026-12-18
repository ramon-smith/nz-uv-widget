package co.ck.mon.uvindex

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * The NIWA images these tests read are not in the repository (NIWA's data is for personal use only).
 * Without them the image tests are skipped; see README.md for how to add them.
 */
class UviDecoderTest {
    private fun bytes(name: String): ByteArray {
        val stream = javaClass.getResourceAsStream("/images/$name")
        assumeTrue("test image $name not present", stream != null)
        return stream!!.use { it.readBytes() }
    }
    private fun read(name: String) = UviLineReader.read(UviImage.topRows(bytes(name)))

    @Test fun leigh() = assertEquals(LineResult.Reading(17, 30, 1.8, UvCategory.LOW), read("leigh_20261217_1730.png"))
    @Test fun christchurch() = assertEquals(LineResult.Reading(17, 30, 3.3, UvCategory.MODERATE), read("christchurch_20261217_1730.png"))
    @Test fun lauder() = assertEquals(LineResult.Reading(17, 30, 4.0, UvCategory.MODERATE), read("lauder_20261217_1730.png"))
    @Test fun invercargill() = assertEquals(LineResult.Reading(17, 30, 3.5, UvCategory.MODERATE), read("invercargill_20261217_1730.png"))
    // 18 Dec 14:30: a red 8 (Very High) the Mac app first read as 3, and the first real 6.
    @Test fun leighVeryHigh() = assertEquals(LineResult.Reading(14, 30, 8.1, UvCategory.VERY_HIGH), read("leigh_20261218_1430.png"))
    @Test fun lauderSix() = assertEquals(LineResult.Reading(14, 30, 6.3, UvCategory.HIGH), read("lauder_20261218_1430.png"))
    @Test fun christchurch1430() = assertEquals(LineResult.Reading(14, 30, 4.0, UvCategory.MODERATE), read("christchurch_20261218_1430.png"))
    @Test fun invercargill1400() = assertEquals(LineResult.Reading(14, 0, 4.0, UvCategory.MODERATE), read("invercargill_20261218_1430.png"))
    @Test fun paraparaumuHasNoReading() = assertEquals(LineResult.NoReading, read("paraparaumu_20261217_1730.png"))

    @Test fun rangeResponseDecodesLikeWholeFile() {
        val range = bytes("leigh_range_2488-8191.bin")
        assertTrue(UviImage.startsWithIdat(range))
        assertEquals(read("leigh_20261217_1730.png"), UviLineReader.read(UviImage.topRows(range)))
    }

    @Test(expected = DecodeException::class)
    fun tooShortRangeFails() {
        UviImage.topRows(bytes("leigh_range_2488-8191.bin").copyOf(600))
    }

    /** Repaint the green text in another colour, blending with white the way the chart does. */
    private fun recolour(rows: Array<IntArray>, rgb: Int) = Array(rows.size) { y ->
        IntArray(rows[y].size) { x ->
            val p = rows[y][x]
            val a = (255 - (p and 0xFF)) / 255f // the green text has blue 0
            var out = 0
            for (shift in intArrayOf(16, 8, 0)) {
                val c = rgb shr shift and 0xFF
                out = out or ((255 - a * (255 - c)).toInt().coerceIn(0, 255) shl shift)
            }
            out
        }
    }

    @Test fun glyphsReadTheSameInEveryCategoryColour() {
        val rows = UviImage.topRows(bytes("leigh_20261217_1730.png"))
        val labels = { r: Array<IntArray> -> UviLineReader.describe(r).replace(Regex("\\([^)]*\\)"), "") }
        val green = labels(rows)
        assertTrue(green, green.endsWith("1 . 8"))
        for (cat in UvCategory.entries) {
            assertEquals(cat.label, green, labels(recolour(rows, cat.rgb)))
        }
    }

    @Test fun colourThatContradictsTheValueIsRejected() {
        val rows = UviImage.topRows(bytes("leigh_20261217_1730.png"))
        val result = UviLineReader.read(recolour(rows, UvCategory.EXTREME.rgb)) // purple text, value 1.8
        assertTrue(result.toString(), result is LineResult.Unreadable)
    }

    @Test fun categoryBands() {
        assertEquals(UvCategory.LOW, UvCategory.forIndex(2))
        assertEquals(UvCategory.MODERATE, UvCategory.forIndex(3))
        assertEquals(UvCategory.HIGH, UvCategory.forIndex(7))
        assertEquals(UvCategory.VERY_HIGH, UvCategory.forIndex(10))
        assertEquals(UvCategory.EXTREME, UvCategory.forIndex(11))
        assertEquals(UvCategory.LOW, UvCategory.nearest(0x279400))
    }
}
