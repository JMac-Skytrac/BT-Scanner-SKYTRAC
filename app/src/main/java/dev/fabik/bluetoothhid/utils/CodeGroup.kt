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
 * Decides when a group of codes is sent, and in what order.
 *
 * Each code is **locked** once it has been read in [minSightings] frames (not necessarily in a row), so moving the
 * phone, or a code dropping out of a few blurred frames, does not lose it. As soon as [minCodes] codes are locked
 * they are sent at once, in reading order. Locked codes are dropped if nothing at all is read for [holdMs] (the
 * label was taken away before it was complete), or if a frame shows 2+ codes that are all new (another label).
 *
 * Reading order: every frame that shows 2+ codes votes on which comes first (top to bottom along the label, see
 * [ReadingOrder]); codes never seen together fall back to their last positions on screen.
 *
 * After sending, nothing more is sent while that label is in view. It starts over when the label has been out of
 * view for [holdMs] (putting it back sends it again), or when a frame shows only codes of a different label.
 */
class CodeGroupTracker<T>(
    private val valueOf: (T) -> String?,
    private val cornersOf: (T) -> List<ReadingOrder.Pt>,
    var minCodes: Int = 2,
    var minSightings: Int = 2,
    var holdMs: Long = 1500,
) {
    private val sightings = HashMap<String, Int>()
    private val latest = LinkedHashMap<String, T>()
    private val votes = HashMap<Pair<String, String>, Int>()
    private var lastRead = 0L
    private var sent: Set<String> = emptySet()
    private var sentLastSeen = 0L

    private val need get() = minSightings.coerceAtLeast(1)

    /** Codes locked so far for the label being read (0 when idle, and right after sending). */
    val lockedCount: Int get() = sightings.values.count { it >= need }

    /** Feed one camera frame (all codes read in it, empty if none) at time [now] in ms; returns the group to send
     *  now, in reading order, or null. */
    fun onFrame(items: List<T>, now: Long): List<T>? {
        val seen = items.filter { !valueOf(it).isNullOrEmpty() }.distinctBy { valueOf(it) }
        val values = seen.map { valueOf(it)!! }

        if (sent.isNotEmpty()) {
            when {
                values.any { it in sent } -> {                   // the label just sent is still in view
                    sentLastSeen = now
                    return null
                }
                values.isEmpty() -> {
                    if (now - sentLastSeen >= holdMs) sent = emptySet()
                    return null
                }
                else -> sent = emptySet()                         // only codes of a different label
            }
        }

        if (values.isEmpty()) {
            if (sightings.isNotEmpty() && now - lastRead >= holdMs) clearLabel()
            return null
        }
        if (values.size >= 2 && sightings.isNotEmpty() && values.none { it in sightings }) clearLabel()
        lastRead = now

        for (item in seen) {
            val v = valueOf(item)!!
            sightings[v] = (sightings[v] ?: 0) + 1
            latest[v] = item
        }
        if (seen.size >= 2) {
            val ordered = ReadingOrder.sort(seen, cornersOf).map { valueOf(it)!! }
            for (i in ordered.indices) for (j in i + 1 until ordered.size) {
                val k = ordered[i] to ordered[j]
                votes[k] = (votes[k] ?: 0) + 1
            }
        }

        val locked = latest.filterKeys { (sightings[it] ?: 0) >= need }
        if (locked.size < minCodes.coerceAtLeast(1)) return null

        val group = order(locked)
        sent = sightings.keys.toSet()
        sentLastSeen = now
        clearLabel()
        return group
    }

    /** The codes locked so far, in reading order (to show on screen). */
    fun lockedInOrder(): List<T> = order(latest.filterKeys { (sightings[it] ?: 0) >= need })

    private fun order(locked: Map<String, T>): List<T> {
        val keys = locked.keys.toList()
        val n = keys.size
        val pos = ReadingOrder.sort(locked.values.toList(), cornersOf)
            .withIndex().associate { valueOf(it.value)!! to it.index }
        // first[i][j]: code i comes before code j, by the votes of frames that showed both...
        val first = Array(n) { i ->
            BooleanArray(n) { j ->
                i != j && (votes[keys[i] to keys[j]] ?: 0) > (votes[keys[j] to keys[i]] ?: 0)
            }
        }
        // ...or through others (A above B and B above C: A before C, even if never seen together).
        for (k in 0 until n) for (i in 0 until n) for (j in 0 until n) {
            if (first[i][k] && first[k][j]) first[i][j] = true
        }
        fun before(i: Int, j: Int): Boolean = when {
            first[i][j] && !first[j][i] -> true
            first[j][i] && !first[i][j] -> false
            else -> pos.getValue(keys[i]) < pos.getValue(keys[j])   // no say: last positions on screen
        }
        // Rank each code by how many of the others it comes before.
        return (0 until n).sortedWith(
            compareByDescending<Int> { i -> (0 until n).count { j -> j != i && before(i, j) } }
                .thenBy { pos.getValue(keys[it]) }
        ).map { locked.getValue(keys[it]) }
    }

    private fun clearLabel() {
        sightings.clear()
        latest.clear()
        votes.clear()
    }

    fun reset() {
        clearLabel()
        sent = emptySet()
        lastRead = 0L
        sentLastSeen = 0L
    }
}
