package com.changescope

import com.changescope.analysis.Graphify
import com.changescope.analysis.Impact
import com.changescope.analysis.RadialLayout
import com.changescope.data.SnapshotReader
import com.changescope.domain.Method
import com.changescope.domain.NodeKind
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/** Manual check against a real repository zipball. Runs only when DELTA_REPO_ZIP (and optionally DELTA_BASE_ZIP) are set. */
class RealRepoCheck {
    @Test fun graphifyRealRepo() {
        val path = System.getenv("DELTA_REPO_ZIP")
        assumeTrue(path != null)
        val out = StringBuilder()
        val t0 = System.nanoTime()
        val snap = SnapshotReader.read("head", File(path!!).inputStream())
        val t1 = System.nanoTime()
        val g = Graphify.build("owner/repo", snap)
        val t2 = System.nanoTime()
        val layout = RadialLayout.layout(g)
        val t3 = System.nanoTime()
        out.appendLine("files=${snap.files.size} skipped=${snap.skipped} read=${(t1 - t0) / 1_000_000}ms graphify=${(t2 - t1) / 1_000_000}ms layout=${(t3 - t2) / 1_000_000}ms")
        out.appendLine("stats=${g.stats}")
        out.appendLine("entries=${g.entries}")
        out.appendLine("kinds=" + g.nodes.values.groupingBy { it.kind }.eachCount())
        out.appendLine("edgeTypes=" + g.edges.groupingBy { it.type }.eachCount())
        out.appendLine("layout nodes=${layout.nodes.size} rings=${layout.ringRadii.size} extent=${layout.extent} cross=${layout.crossEdges.size}")
        out.appendLine("depthCounts=" + layout.nodes.values.groupingBy { it.depth }.eachCount().toSortedMap())
        out.appendLine("unresolved sample=" + g.unresolved.take(25))
        val fnPerFile = g.modules.mapValues { it.value.functions.size }.toList().sortedByDescending { it.second }
        out.appendLine("top files by fn=" + fnPerFile.take(12))
        out.appendLine("files with 0 fns=" + fnPerFile.filter { it.second == 0 }.map { it.first }.take(40))
        val indeg = g.edges.groupingBy { it.dst }.eachCount().toList().sortedByDescending { it.second }.take(15)
        out.appendLine("top indegree=" + indeg)
        val noIn = g.nodes.values.filter { it.kind == NodeKind.FUNCTION && g.incoming[it.id].orEmpty().none { e -> e.type != com.changescope.domain.EdgeType.CONTAINS } }
        out.appendLine("functions never called/referenced=${noIn.size} sample=" + noIn.take(20).map { it.id })
        out.appendLine("tests=${g.tests.size} linked=${g.testLinks.count { it.value.isNotEmpty() }} sample=" + g.tests.take(5).map { it.id to g.testLinks[it.id]?.size })
        for (f in listOf("backend/src/app.ts", "backend/src/modules/auth/auth.router.ts", "frontend/src/main.tsx", "ai-service/app/main.py", "frontend/src/pages/account/Account.tsx")) {
            val m = g.modules[f] ?: continue
            out.appendLine("== $f fns=" + m.functions.map { "${it.qualName}@${it.start}-${it.end}" })
            out.appendLine("   imports=" + m.imports.map { "${it.local}->${it.targetFile ?: "ext"}" }.take(12))
            out.appendLine("   out=" + g.outgoing[Graphify.moduleId(f)].orEmpty().filter { it.type != com.changescope.domain.EdgeType.CONTAINS }.map { "${it.type}:${it.dst.substringAfterLast('/')}" }.take(20))
        }
        out.appendLine("routes=${g.routes.size} sample=" + g.routes.take(12).map { "${it.method} ${it.path}" })
        val matched = g.httpCalls.count { it.routes.isNotEmpty() }
        out.appendLine("httpCalls=${g.httpCalls.size} matched=$matched unmatched sample=" + g.httpCalls.filter { it.routes.isEmpty() }.take(12).map { "${it.method} ${it.path} @${it.file.substringAfterLast('/')}" })
        out.appendLine("cross-service edges=" + g.edges.count { it.type == com.changescope.domain.EdgeType.HTTP && it.dst.startsWith("route::") && g.nodes[it.src]?.file?.substringBefore('/') != g.nodes[it.dst]?.file?.substringBefore('/') })
        val noIn2 = g.nodes.values.filter { it.kind == NodeKind.FUNCTION && g.incoming[it.id].orEmpty().none { e -> e.type != com.changescope.domain.EdgeType.CONTAINS } }
        out.appendLine("functions never called after routes=${noIn2.size}")
        val basePath = System.getenv("DELTA_BASE_ZIP")
        if (basePath != null) {
            val bt = System.nanoTime()
            val base = Graphify.build("owner/repo", SnapshotReader.read("base", File(basePath).inputStream()))
            val r = Impact.analyze(base, g, Method.COMBINED)
            out.appendLine("impact ms=${(System.nanoTime() - bt) / 1_000_000} files=${r.fileChanges.size} changes=${r.changes.groupingBy { it.kind }.eachCount()} affected=${r.affectedIds.size} renames=${r.renames}")
            out.appendLine("changes sample=" + r.changes.take(15).map { "${it.kind}:${it.id}" })
            out.appendLine("top tests=" + r.ranking.take(8).map { "${it.test.name}=${"%.2f".format(it.score)}" })
        }
        File(System.getProperty("java.io.tmpdir"), "delta_real.txt").writeText(out.toString())
    }
}
