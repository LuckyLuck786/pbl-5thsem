package com.changescope.analysis

/**
 * Splits text into lines on '\n' (dropping a trailing '\r'). Kotlin's String.lines() handles three separators
 * through a generic sequence and is orders of magnitude slower on Android, which dominated parse time.
 */
fun String.fastLines(): List<String> {
    val out = ArrayList<String>(length / 32 + 1)
    var start = 0
    while (true) {
        val nl = indexOf('\n', start)
        if (nl < 0) { out += substring(start).removeSuffix("\r"); return out }
        val end = if (nl > start && this[nl - 1] == '\r') nl - 1 else nl
        out += substring(start, end)
        start = nl + 1
    }
}
