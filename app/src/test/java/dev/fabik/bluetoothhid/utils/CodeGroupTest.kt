package dev.fabik.bluetoothhid.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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

    // Tracker tests: codes upright, one above the other; y = position down the screen.
    private fun at(value: String, y: Float) = code(value, 200f, y, 1f, 0f)

    private fun tracker(minCodes: Int, minSightings: Int = 2, holdMs: Long = 1000) =
        CodeGroupTracker<Code>({ it.value }, { it.corners }, minCodes, minSightings, holdMs)

    private fun List<Code>?.values() = this?.map { it.value }

    @Test
    fun codesStayLockedWhileThePhoneMoves() {
        val t = tracker(minCodes = 3)
        val (a, b, c) = label
        assertNull(t.onFrame(listOf(at(a, 100f), at(b, 200f)), 0))      // A and B read once
        assertNull(t.onFrame(emptyList(), 30))                           // blurred frame: nothing lost
        assertNull(t.onFrame(listOf(at(a, 150f)), 60))                   // A read again: locked
        assertEquals(1, t.lockedCount)
        assertNull(t.onFrame(listOf(at(c, 50f)), 90))                    // phone moved: only C, far up the screen
        // B and C together (B above C): B and C locked, three locked -> send, in label order.
        // A and C were never in view together: A comes first because A was above B, and B above C.
        assertEquals(label, t.onFrame(listOf(at(b, 20f), at(c, 120f)), 120).values())
        assertEquals(0, t.lockedCount)
    }

    @Test
    fun oneReadIsNotEnoughToLock() {
        val t = tracker(minCodes = 2)
        assertNull(t.onFrame(listOf(at("A", 100f)), 0))
        assertNull(t.onFrame(listOf(at("B", 200f)), 30))
        assertEquals(0, t.lockedCount)                                    // each seen once: none locked
        assertNull(t.onFrame(listOf(at("A", 100f)), 60))
        assertEquals(listOf("A", "B"), t.onFrame(listOf(at("B", 200f)), 90).values())
    }

    @Test
    fun aPauseDropsAnIncompleteLabel() {
        val t = tracker(minCodes = 3, holdMs = 1000)
        t.onFrame(listOf(at("A", 100f), at("B", 200f)), 0)
        t.onFrame(listOf(at("A", 100f), at("B", 200f)), 30)
        assertEquals(2, t.lockedCount)
        assertNull(t.onFrame(emptyList(), 500))
        assertEquals(2, t.lockedCount)                                    // short gap: still locked
        assertNull(t.onFrame(emptyList(), 1030))
        assertEquals(0, t.lockedCount)                                    // label taken away: dropped
    }

    @Test
    fun sentOncePerLabelAndAgainAfterItLeaves() {
        val t = tracker(minCodes = 2, holdMs = 1000)
        val ab = listOf(at("A", 100f), at("B", 200f))
        assertNull(t.onFrame(ab, 0))
        assertEquals(listOf("A", "B"), t.onFrame(ab, 30).values())       // sent
        assertNull(t.onFrame(ab, 60)); assertNull(t.onFrame(ab, 90))     // still in view: nothing more
        assertNull(t.onFrame(emptyList(), 500))                          // briefly out of view
        assertNull(t.onFrame(ab, 530)); assertNull(t.onFrame(ab, 560))   // back within the hold time: still the same label
        assertNull(t.onFrame(emptyList(), 600))
        assertNull(t.onFrame(emptyList(), 1600))                         // gone for the hold time
        assertNull(t.onFrame(ab, 1630))
        assertEquals(listOf("A", "B"), t.onFrame(ab, 1660).values())     // put back: sent again (the PC tool flags a rescan)
    }

    @Test
    fun nextLabelStartsOver() {
        val t = tracker(minCodes = 3)
        t.onFrame(listOf(at("A", 100f), at("B", 200f)), 0)
        t.onFrame(listOf(at("A", 100f), at("B", 200f)), 30)
        assertEquals(2, t.lockedCount)
        // Two new codes and none of the old ones: a different label. A and B are dropped, not mixed in.
        assertNull(t.onFrame(listOf(at("X", 100f), at("Y", 200f)), 60))
        assertEquals(0, t.lockedCount)
        assertNull(t.onFrame(listOf(at("X", 100f), at("Y", 200f), at("Z", 300f)), 90))
        assertEquals(listOf("X", "Y", "Z"), t.onFrame(listOf(at("Y", 200f), at("Z", 300f)), 120).values())
    }

    @Test
    fun nextLabelRightAfterSending() {
        val t = tracker(minCodes = 2, minSightings = 1)
        assertEquals(listOf("A", "B"), t.onFrame(listOf(at("A", 100f), at("B", 200f)), 0).values())
        assertNull(t.onFrame(listOf(at("B", 100f), at("X", 200f)), 30))  // old and new label both partly in view: wait
        assertEquals(listOf("X", "Y"), t.onFrame(listOf(at("X", 100f), at("Y", 200f)), 60).values())
    }

    @Test
    fun emptyValuesIgnored() {
        val t = tracker(minCodes = 2, minSightings = 1)
        assertNull(t.onFrame(listOf(at("A", 100f), at("", 150f)), 0))
        assertEquals(listOf("A", "B"), t.onFrame(listOf(at("A", 100f), at("B", 200f), at("", 300f)), 30).values())
    }
}
