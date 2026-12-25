package com.changescope.cherrypick

/**
 * One changed region: lines [aStart, aEnd) of the old text were replaced by lines [bStart, bEnd) of the new text.
 * A pure insertion has aStart == aEnd; a pure deletion has bStart == bEnd. All indexes are 0-based.
 */
data class Hunk(val aStart: Int, val aEnd: Int, val bStart: Int, val bEnd: Int)

/**
 * Line diff with Myers' O(ND) algorithm (the default algorithm of git diff), after trimming the common prefix and
 * suffix. When the middle differs by more than [MAX_EDITS] edits the middle is reported as one replaced block, which
 * keeps memory bounded on a phone for files that were rewritten.
 */
object LineDiff {
    const val MAX_EDITS = 1500

    fun diff(a: List<String>, b: List<String>): List<Hunk> {
        var pre = 0
        while (pre < a.size && pre < b.size && a[pre] == b[pre]) pre++
        var suf = 0
        while (suf < a.size - pre && suf < b.size - pre && a[a.size - 1 - suf] == b[b.size - 1 - suf]) suf++
        val n = a.size - pre - suf
        val m = b.size - pre - suf
        if (n == 0 && m == 0) return emptyList()
        if (n == 0 || m == 0) return listOf(Hunk(pre, pre + n, pre, pre + m))
        val matches = myers(a, b, pre, n, m) ?: return listOf(Hunk(pre, pre + n, pre, pre + m))
        // Matched line pairs (absolute indexes) bracketed by sentinels; the gaps between them are the hunks.
        val out = mutableListOf<Hunk>()
        var px = -1
        var py = -1
        for ((x, y) in matches + (pre + n to pre + m)) {
            if (x > px + 1 || y > py + 1) out += Hunk(px + 1, x, py + 1, y)
            px = x; py = y
        }
        return out
    }

    /** Returns the matched (x, y) line pairs of a shortest edit script in absolute indexes, or null past [MAX_EDITS]. */
    private fun myers(a: List<String>, b: List<String>, off: Int, n: Int, m: Int): List<Pair<Int, Int>>? {
        val max = n + m
        val v = IntArray(2 * max + 2)
        val trace = ArrayList<IntArray>()
        var found = -1
        loop@ for (d in 0..minOf(max, MAX_EDITS)) {
            // Only the diagonals -d..d are needed for the backtrack, so each step stores 2d+1 values.
            val snap = IntArray(2 * d + 1)
            var k = -d
            while (k <= d) {
                var x = if (k == -d || (k != d && v[max + k - 1] < v[max + k + 1])) v[max + k + 1] else v[max + k - 1] + 1
                var y = x - k
                while (x < n && y < m && a[off + x] == b[off + y]) { x++; y++ }
                v[max + k] = x
                snap[k + d] = x
                if (x >= n && y >= m) { trace += snap; found = d; break@loop }
                k += 2
            }
            trace += snap
        }
        if (found < 0) return null
        val pairs = ArrayList<Pair<Int, Int>>()
        var x = n
        var y = m
        for (d in found downTo 1) {
            val prev = trace[d - 1]
            fun prevX(kk: Int) = prev[kk + d - 1]
            val k = x - y
            val down = k == -d || (k != d && prevX(k - 1) < prevX(k + 1))
            val pk = if (down) k + 1 else k - 1
            val sx = prevX(pk)
            val sy = sx - pk
            val mx = if (down) sx else sx + 1
            val my = mx - k
            var cx = x
            var cy = y
            while (cx > mx && cy > my) { cx--; cy--; pairs += (off + cx) to (off + cy) }
            x = sx; y = sy
        }
        while (x > 0 && y > 0) { x--; y--; pairs += (off + x) to (off + y) }
        pairs.reverse()
        // Prefix matches come first in absolute order.
        return (0 until off).map { it to it } + pairs
    }

    /** Lines added and removed by a list of hunks. */
    fun counts(hunks: List<Hunk>): Pair<Int, Int> = hunks.sumOf { it.bEnd - it.bStart } to hunks.sumOf { it.aEnd - it.aStart }
}

/** A region two sides changed differently: base lines [baseStart, baseEnd), with each side's text for that region. */
data class MergeConflict(val baseStart: Int, val baseEnd: Int, val ours: List<String>, val theirs: List<String>)

data class MergeResult(val lines: List<String>, val conflicts: List<MergeConflict>) {
    val clean get() = conflicts.isEmpty()
}

/**
 * Three-way merge of line lists, as git does when it cherry-picks: the changes base->theirs are applied onto ours.
 * Changes that overlap or touch (no unchanged base line between them) conflict unless both sides made the same edit.
 * In a conflict the result keeps our text, and the conflict records both sides.
 */
object Merge3 {
    fun merge(base: List<String>, ours: List<String>, theirs: List<String>): MergeResult {
        val a = LineDiff.diff(base, ours).map { it to true }
        val b = LineDiff.diff(base, theirs).map { it to false }
        val all = (a + b).sortedWith(compareBy({ it.first.aStart }, { it.first.aEnd }))
        val out = ArrayList<String>(ours.size + 8)
        val conflicts = mutableListOf<MergeConflict>()
        var basePos = 0
        var i = 0
        while (i < all.size) {
            // Grow a group while the next change starts at or before the group's end (overlapping or touching).
            var gs = all[i].first.aStart
            var ge = all[i].first.aEnd
            var j = i + 1
            while (j < all.size && all[j].first.aStart <= ge) { ge = maxOf(ge, all[j].first.aEnd); j++ }
            val group = all.subList(i, j)
            gs = minOf(gs, group.minOf { it.first.aStart })
            for (k in basePos until gs) out += base[k]
            val oursHunks = group.filter { it.second }.map { it.first }
            val theirsHunks = group.filter { !it.second }.map { it.first }
            val oursText = region(base, ours, gs, ge, oursHunks)
            val theirsText = region(base, theirs, gs, ge, theirsHunks)
            when {
                theirsHunks.isEmpty() -> out += oursText
                oursHunks.isEmpty() -> out += theirsText
                oursText == theirsText -> out += oursText
                else -> { conflicts += MergeConflict(gs, ge, oursText, theirsText); out += oursText }
            }
            basePos = ge
            i = j
        }
        for (k in basePos until base.size) out += base[k]
        return MergeResult(out, conflicts)
    }

    /** One side's text for base region [gs, ge), given that side's hunks inside it. */
    private fun region(base: List<String>, side: List<String>, gs: Int, ge: Int, hunks: List<Hunk>): List<String> {
        if (hunks.isEmpty()) return base.subList(gs, ge)
        val out = ArrayList<String>()
        var pos = gs
        for (h in hunks.sortedBy { it.aStart }) {
            for (k in pos until h.aStart) out += base[k]
            out += side.subList(h.bStart, h.bEnd)
            pos = h.aEnd
        }
        for (k in pos until ge) out += base[k]
        return out
    }
}
