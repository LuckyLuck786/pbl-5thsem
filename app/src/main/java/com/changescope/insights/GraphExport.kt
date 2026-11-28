package com.changescope.insights

import com.changescope.analysis.MiniJson.quote
import com.changescope.domain.CodeGraph

/**
 * Graph export as node-link JSON, the format NetworkX and the graphify CLI read: {"directed", "graph", "nodes", "links"}.
 * Each node carries its kind, label, file, line range and language; each link its type.
 */
object GraphExport {
    const val FORMAT = "delta-node-link-v1"

    fun json(g: CodeGraph): String = buildString {
        append("{\"directed\":true,\"multigraph\":false,\"graph\":{")
        append("\"format\":").append(quote(FORMAT)).append(",\"repository\":").append(quote(g.repoName)).append(",\"commit\":").append(quote(g.sha))
        append(",\"files\":").append(g.stats.files).append(",\"functions\":").append(g.stats.functions).append(",\"tests\":").append(g.stats.tests)
        append(",\"routes\":").append(g.routes.size).append(",\"entries\":[").append(g.entries.joinToString(",") { quote(it) }).append("]},\"nodes\":[")
        g.nodes.values.forEachIndexed { i, n ->
            if (i > 0) append(',')
            append("{\"id\":").append(quote(n.id)).append(",\"kind\":").append(quote(n.kind.name.lowercase())).append(",\"label\":").append(quote(n.label))
            n.file?.let { append(",\"file\":").append(quote(it)).append(",\"start\":").append(n.start).append(",\"end\":").append(n.end) }
            n.lang?.let { append(",\"language\":").append(quote(it.label)) }
            append('}')
        }
        append("],\"links\":[")
        g.edges.forEachIndexed { i, e ->
            if (i > 0) append(',')
            append("{\"source\":").append(quote(e.src)).append(",\"target\":").append(quote(e.dst)).append(",\"type\":").append(quote(e.type.name.lowercase())).append('}')
        }
        append("]}")
    }
}

/** Which nodes exist at each commit of a time-lapse, oldest first. */
data class TimelapseFrame(val sha: String, val message: String, val nodes: Set<String>, val added: Set<String>, val removed: Int)

object Timelapse {
    fun frames(graphs: List<Pair<com.changescope.domain.CommitInfo, CodeGraph>>): List<TimelapseFrame> {
        var prev: Set<String> = emptySet()
        return graphs.map { (c, g) ->
            val ids = g.nodes.keys
            val f = TimelapseFrame(c.sha, c.message, ids, if (prev.isEmpty()) emptySet() else ids - prev, (prev - ids).size)
            prev = ids
            f
        }
    }
}
