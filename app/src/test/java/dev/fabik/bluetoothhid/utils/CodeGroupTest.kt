package dev.fabik.bluetoothhid.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CodeGroupTest {

    private data class Code(val value: String, val corners: List<ReadingOrder.Pt>)

    // A 1D code centred at (cx, cy), reading along (rx, ry), 100 long and 20 tall.
    private fun code(value: String, cx: Float, cy: Float, rx: Float, ry: Float): Code {
        val hx = rx * 50f; val hy = ry * 50f            // half length along the reading direction
        val dx = -ry * 10f; val dy = rx * 10f           // half height, "down" the code
        return Code(
            value, listOf(
                ReadingOrder.Pt(cx - hx - dx, cy - hy - dy),  // top-left
                ReadingOrder.Pt(cx + hx - dx, cy + hy - dy),  // top-right
                ReadingOrder.Pt(cx + hx + dx, cy + hy + dy),  // bottom-right
                ReadingOrder.Pt(cx - hx + dx, cy - hy + dy)   // bottom-left
            )
        )
    }

    private fun order(codes: List<Code>) = ReadingOrder.sort(codes) { it.corners }.map { it.value }

    // A 9523N-style label (made-up values): IRIDN code, then S/N, then IMEI, top to bottom.
    private val label = listOf("IRIDN0000X01", "T00001", "300000000000001")

    @Test
    fun uprightLabelIsTopToBottom() {
        val codes = listOf(
            code("300000000000001", 200f, 300f, 1f, 0f),
            code("IRIDN0000X01", 200f, 100f, 1f, 0f),
            code("T00001", 200f, 200f, 1f, 0f)
        )
        assertEquals(label, order(codes))
    }

    @Test
    fun labelTurnedClockwiseLikeThePhotoIsStillTopToBottom() {
        // Like a real label photo: text reads downward on screen, the label's top is on the right.
        // Centres as decoded from such a photo: IRIDN x 1799, S/N x 1537, IMEI x 1277.
        val codes = listOf(
            code("T00001", 1537f, 1577f, 0f, 1f),
            code("300000000000001", 1277f, 1724f, 0f, 1f),
            code("IRIDN0000X01", 1799f, 1840f, 0f, 1f)
        )
        assertEquals(label, order(codes))
    }

    @Test
    fun labelTurnedAnticlockwiseAndUpsideDown() {
        val ccw = listOf(   // reads upward, label top on the left
            code("300000000000001", 300f, 200f, 0f, -1f),
            code("IRIDN0000X01", 100f, 200f, 0f, -1f),
            code("T00001", 200f, 200f, 0f, -1f)
        )
        assertEquals(label, order(ccw))
        val upsideDown = listOf(   // reads right to left, label top at the bottom of the screen
            code("IRIDN0000X01", 200f, 300f, -1f, 0f),
            code("300000000000001", 200f, 100f, -1f, 0f),
            code("T00001", 200f, 200f, -1f, 0f)
        )
        assertEquals(label, order(upsideDown))
    }

    @Test
    fun slightlyTiltedLabel() {
        val c = 0.966f; val s = 0.259f   // turned 15 degrees: reading (c, s), down the label (-s, c)
        fun at(k: Float) = Pair(200f - s * 100f * k, 200f + c * 100f * k)   // k codes down the label
        val codes = listOf(
            at(0f).let { code("T00001", it.first, it.second, c, s) },
            at(-1f).let { code("IRIDN0000X01", it.first, it.second, c, s) },
            at(1f).let { code("300000000000001", it.first, it.second, c, s) }
        )
        assertEquals(label, order(codes))
    }

    @Test
    fun groupSentOnceWhenSteady() {
        val t = CodeGroupTracker(minCodes = 3, stableFrames = 3)
        val all = listOf("A", "B", "C")
        assertFalse(t.onFrame(listOf("A")))            // too few
        assertFalse(t.onFrame(all))                    // 1st steady frame
        assertFalse(t.onFrame(all))                    // 2nd
        assertTrue(t.onFrame(all))                     // 3rd: send
        assertFalse(t.onFrame(all))                    // same label still in view: nothing more
        assertFalse(t.onFrame(listOf("A", "B")))       // part of it flickering: still nothing
        assertFalse(t.onFrame(emptyList()))            // label taken away
        assertFalse(t.onFrame(all)); assertFalse(t.onFrame(all))
        assertTrue(t.onFrame(all))                     // put back: sent again (the PC tool flags a rescan)
    }

    @Test
    fun changingSetRestartsTheCount() {
        val t = CodeGroupTracker(minCodes = 2, stableFrames = 3)
        assertFalse(t.onFrame(listOf("A", "B")))
        assertFalse(t.onFrame(listOf("A", "B")))
        assertFalse(t.onFrame(listOf("A", "B", "C")))  // a third code appears: count from 1
        assertFalse(t.onFrame(listOf("A", "B", "C")))
        assertTrue(t.onFrame(listOf("A", "B", "C")))
    }

    @Test
    fun nextLabelWithoutAnEmptyFrame() {
        val t = CodeGroupTracker(minCodes = 2, stableFrames = 2)
        t.onFrame(listOf("A", "B")); assertTrue(t.onFrame(listOf("A", "B")))
        assertFalse(t.onFrame(listOf("B", "X")))       // old and new label both partly in view: wait
        assertFalse(t.onFrame(listOf("X", "Y")))       // only the new label: count starts
        assertTrue(t.onFrame(listOf("X", "Y")))
    }

    @Test
    fun emptyValuesIgnored() {
        val t = CodeGroupTracker(minCodes = 2, stableFrames = 1)
        assertFalse(t.onFrame(listOf("A", "")))
        assertTrue(t.onFrame(listOf("A", "B", "")))
    }
}
