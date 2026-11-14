package com.changescope.analysis

/** Result of a line diff. Line numbers are 1-based in their own revision. */
data class LineDiff(val removed: Set<Int>, val added: Set<Int>, val common: Int)

/** Longest-common-subsequence line diff. Fixture files are small, so O(n*m) is fine. */
object LineDiffer {
    fun diff(base: List<String>, target: List<String>): LineDiff {
        val n = base.size
        val m = target.size
        val lcs = Array(n + 1) { IntArray(m + 1) }
        for (i in n - 1 downTo 0) for (j in m - 1 downTo 0) {
            lcs[i][j] = if (base[i] == target[j]) lcs[i + 1][j + 1] + 1 else maxOf(lcs[i + 1][j], lcs[i][j + 1])
        }
        val removed = mutableSetOf<Int>()
        val added = mutableSetOf<Int>()
        var i = 0
        var j = 0
        while (i < n && j < m) {
            when {
                base[i] == target[j] -> { i++; j++ }
                lcs[i + 1][j] >= lcs[i][j + 1] -> { removed += i + 1; i++ }
                else -> { added += j + 1; j++ }
            }
        }
        while (i < n) { removed += i + 1; i++ }
        while (j < m) { added += j + 1; j++ }
        return LineDiff(removed, added, lcs[0][0])
    }

    /** Share of non-blank lines kept, used for rename detection. */
    fun similarity(base: List<String>, target: List<String>): Double {
        val b = base.filter { it.isNotBlank() }
        val t = target.filter { it.isNotBlank() }
        if (b.isEmpty() || t.isEmpty()) return 0.0
        return diff(b, t).common.toDouble() / maxOf(b.size, t.size)
    }
}
