package com.changescope

import com.changescope.analysis.Graphify
import com.changescope.analysis.Impact
import com.changescope.analysis.MiniJson
import com.changescope.deps.Dependencies
import com.changescope.domain.Method
import com.changescope.domain.Snapshot
import com.changescope.insights.ArchRule
import com.changescope.insights.Architecture
import com.changescope.insights.CommitFiles
import com.changescope.insights.GraphExport
import com.changescope.insights.History
import com.changescope.insights.Risk
import com.changescope.insights.RiskLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InsightsTest {
    private val files = mapOf(
        "svc/a.py" to "from svc.b import helper\nimport requests\n\ndef run():\n    return helper() + requests.get('x').text\n",
        "svc/b.py" to "from svc.a import run\n\ndef helper():\n    return 1\n\ndef unused():\n    return run()\n",
        "svc/c.py" to "def solo():\n    return 3\n",
        "svc/tests/helpers.py" to "def fake():\n    return 0\n",
        "svc/tests/test_a.py" to "from svc.a import run\n\ndef test_run():\n    assert run() == 2\n",
        "svc/leak.py" to "from svc.tests.helpers import fake\n\ndef prod():\n    return fake()\n",
        "web/src/app.ts" to "import axios from 'axios';\nexport function load() { return axios.get('/x'); }\n"
    )
    private val extras = mapOf(
        "svc/requirements.txt" to "requests==2.19.0  # old\nfastapi>=0.100\n-r other.txt\n",
        "web/package.json" to """{"name":"web","dependencies":{"axios":"^0.21.0"},"devDependencies":{"vitest":"1.0.0"}}""",
        "web/package-lock.json" to """{"packages":{"node_modules/axios":{"version":"0.21.1"}}}"""
    )
    private val g by lazy { Graphify.build("acme/x", Snapshot("h", files, 0, extras)) }
    private val history = listOf(
        CommitFiles("1", "init", listOf("svc/a.py", "svc/b.py", "svc/c.py")),
        CommitFiles("2", "change a and c", listOf("svc/a.py", "svc/c.py")),
        CommitFiles("3", "again", listOf("svc/a.py", "svc/c.py", "README.md")),
        CommitFiles("4", "Fix crash in c", listOf("svc/c.py"))
    )

    @Test fun couplingFindsHiddenCoChange() {
        val c = History.coupling(history, g).first()
        assertEquals(setOf("svc/a.py", "svc/c.py"), setOf(c.a, c.b))
        assertEquals(3, c.support)
        assertFalse("a and c share no static edge", c.staticLink)
        val hot = History.hotspots(history, g)
        assertEquals("svc/a.py", hot.first().file)
        assertTrue(History.heat(hot, g).getValue("svc/a.py::run") > 0f)
    }

    @Test fun riskAndTestGapsExplainThemselves() {
        val changed = files + ("svc/b.py" to "from svc.a import run\n\ndef helper():\n    return 2\n\ndef unused():\n    return run()\n")
        val r = Impact.analyze(g, Graphify.build("acme/x", Snapshot("t", changed)), Method.COMBINED)
        val risk = Risk.score(r, g, History.churn(history, g))
        assertEquals(5, risk.factors.size)
        assertTrue(risk.value in 0.0..1.0)
        assertEquals(RiskLevel.LOW, Risk.score(Impact.analyze(g, g, Method.COMBINED), g).level)
        val gaps = Risk.gaps(r, g).map { it.id }
        assertTrue("unused is affected and untested: $gaps", "svc/b.py::unused" in gaps)
        assertFalse("helper is reached by test_run", "svc/b.py::helper" in gaps)
        assertTrue(Risk.laterFixed(history, 1))
        assertEquals(1.0, Risk.auc(listOf(0.9 to true, 0.1 to false))!!, 1e-9)
    }

    @Test fun minedHistoryChangesTheScoreThroughTheHotspotFactorOnly() {
        val r = Impact.analyze(g, Graphify.build("acme/x", Snapshot("t", files + ("svc/c.py" to "def solo():\n    return 4\n"))), Method.COMBINED)
        val without = Risk.score(r, g)
        val with = Risk.score(r, g, History.churn(history, g))
        assertEquals(0.0, without.factors.first { it.name == "Hotspot" }.value, 1e-9)
        assertEquals(1.0, with.factors.first { it.name == "Hotspot" }.value, 1e-9)
        assertEquals(0.10, with.value - without.value, 1e-9)
    }

    @Test fun cyclesAndRulesAreReported() {
        val rep = Architecture.check(g, Architecture.builtInRules(g) + ArchRule(1, "svc", "web"))
        assertEquals(listOf(listOf("svc/a.py", "svc/b.py")), rep.cycles)
        assertTrue("app code importing test helpers: ${rep.violations}", rep.violations.any { it.src == "svc/leak.py" && it.dst == "svc/tests/helpers.py" })
        assertFalse("tests may import tests", rep.violations.any { it.src.startsWith("svc/tests/") })
    }

    @Test fun manifestsAndReachAreRead() {
        val deps = Dependencies.parse(extras)
        val req = deps.first { it.name == "requests" }
        assertEquals("2.19.0", req.version); assertTrue(req.exact)
        assertEquals("0.21.1", deps.first { it.name == "axios" }.version)
        val (reqFiles, reqFns) = Dependencies.reach(req, g)
        assertEquals(listOf("svc/a.py"), reqFiles)
        assertEquals(listOf("svc/a.py::run"), reqFns)
        assertEquals(listOf("web/src/app.ts::load"), Dependencies.reach(deps.first { it.name == "axios" }, g).second)
        assertEquals("jwt", Dependencies.pyImportName("PyJWT"))
    }

    @Test fun exportIsValidNodeLinkJson() {
        @Suppress("UNCHECKED_CAST")
        val o = MiniJson.parse(GraphExport.json(g)) as Map<String, Any?>
        assertEquals(g.nodes.size, (o["nodes"] as List<*>).size)
        assertEquals(g.edges.size, (o["links"] as List<*>).size)
        assertEquals(true, o["directed"])
    }
}
