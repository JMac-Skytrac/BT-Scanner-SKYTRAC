package dev.fabik.bluetoothhid.utils

import kotlin.math.hypot

/**
 * "Send codes together": with multi-code detection and auto-send, the codes seen together (for example the three
 * barcodes on one product label) are sent as one group, in reading order, once per label.
 *
 * Reading order = top to bottom along the label, whatever angle the phone is held at: each code's corner points
 * (top-left, top-right, bottom-right, bottom-left, in the code's own orientation) give its reading direction, and
 * "down the label" is that direction turned 90 degrees clockwise on screen (screen y grows downward).
 */
object ReadingOrder {
    data class Pt(val x: Float, val y: Float)

    fun <T> sort(items: List<T>, corners: (T) -> List<Pt>): List<T> {
        if (items.size < 2) return items
        var dx = 0f
        var dy = 0f
        for (item in items) {
            val c = corners(item)
            if (c.size < 2) continue
            val vx = c[1].x - c[0].x
            val vy = c[1].y - c[0].y
            val len = hypot(vx, vy)
            if (len > 0f) {
                dx += vx / len
                dy += vy / len
            }
        }
        if (dx == 0f && dy == 0f) dx = 1f            // no usable direction: assume the label is upright
        val downX = -dy
        val downY = dx
        return items.sortedBy { item ->
            val c = corners(item)
            if (c.isEmpty()) 0f
            else (c.sumOf { it.x.toDouble() } / c.size * downX + c.sumOf { it.y.toDouble() } / c.size * downY).toFloat()
        }
    }
}

/**
 * Decides when a group of codes is sent: once at least [minCodes] codes have been seen together, unchanged, for
 * [stableFrames] frames in a row. After sending, nothing more is sent while any code of that group is still in view;
 * an empty frame, or a frame with none of the sent codes (another label), starts over.
 */
class CodeGroupTracker(var minCodes: Int = 2, var stableFrames: Int = 3) {
    private var lastKey: Set<String>? = null
    private var count = 0
    private var sent: Set<String> = emptySet()

    /** Feed the values seen in one frame; true = send this frame's codes now, as one group. */
    fun onFrame(values: Collection<String>): Boolean {
        val key = values.filter { it.isNotEmpty() }.toSet()
        if (key.isEmpty()) {
            reset()
            return false
        }
        if (sent.isNotEmpty()) {
            if (key.any { it in sent }) return false    // the label just sent is still in view
            sent = emptySet()                            // a different label: start over
        }
        if (key == lastKey) count++ else {
            lastKey = key
            count = 1
        }
        if (key.size >= minCodes.coerceAtLeast(1) && count >= stableFrames.coerceAtLeast(1)) {
            sent = key
            lastKey = null
            count = 0
            return true
        }
        return false
    }

    fun reset() {
        lastKey = null
        count = 0
        sent = emptySet()
    }
}
