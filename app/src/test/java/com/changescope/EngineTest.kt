package com.changescope

import com.changescope.analysis.Engine
import com.changescope.analysis.LineDiffer
import com.changescope.data.Fixtures
import com.changescope.data.Registration
import com.changescope.domain.AnalysisError
import com.changescope.domain.ChangeKind
import com.changescope.domain.CoverageState
import com.changescope.domain.Method
import com.changescope.domain.Outcome
import com.changescope.domain.Project
import com.changescope.evaluation.Evaluation
import com.changescope.execution.Worker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class EngineTest {
    private val shop = Fixtures.byPath("/repos/demo-shop")!!
    private val api = Fixtures.byPath("/repos/inventory-api")!!

    @Test fun lineDiffFindsChangedLines() {
        val d = LineDiffer.diff(listOf("a", "b", "c"), listOf("a", "x", "c", "d"))
        assertEquals(setOf(2), d.removed)
        assertEquals(setOf(2, 4), d.added)
    }

    @Test fun modifiedFunctionAndModuleLevelChange() {
        val r = Engine.analyze(shop, "a1b2c3d", "b7e4f10", Method.COMBINED)
        assertEquals(ChangeKind.MODIFIED, r.fnChanges.single { it.id == "shop/pricing.py::tax" }.kind)
        assertTrue("total is unchanged", r.fnChanges.none { it.id == "shop/pricing.py::total" })
        val mod = r.moduleChanges.single()
        assertEquals("shop/config.py", mod.file)
        assertEquals(listOf("TAX_RATE"), mod.names)
    }

    @Test fun deletedFunctionStaysVisible() {
        val r = Engine.analyze(shop, "b7e4f10", "c93d5e2", Method.COMBINED)
        assertEquals(ChangeKind.DELETED, r.fnChanges.single { it.id.endsWith("::legacy_discount") }.kind)
        assertEquals(ChangeKind.ADDED, r.fnChanges.single { it.id.endsWith("::apply_coupon") }.kind)
        assertNotNull("deleted function keeps its definition for display", r.functions["shop/pricing.py::legacy_discount"])
        assertEquals("tests/test_pricing.py::test_discount", r.ranking.first().test.id)
    }

    @Test fun renameIsDetectedAndCoverageRemapped() {
        val r = Engine.analyze(shop, "d4e5f60", "e5f6a71", Method.COMBINED)
        val f = r.fileChanges.single { it.kind == ChangeKind.RENAMED }
        assertEquals("shop/inventory.py", f.oldPath)
        assertEquals("shop/stock.py", f.path)
        assertEquals(ChangeKind.MODIFIED, r.fnChanges.single { it.id == "shop/stock.py::check_stock" }.kind)
        assertTrue(r.ranking.first { it.test.name == "test_reserve" }.overlap.contains("shop/stock.py::check_stock"))
    }

    @Test fun reverseTraversalReachesCallers() {
        val r = Engine.analyze(shop, "a1b2c3d", "b7e4f10", Method.COMBINED)
        assertEquals(0, r.dist["shop/pricing.py::tax"])
        assertEquals(1, r.dist["shop/pricing.py::total"])
        assertEquals(2, r.dist["shop/orders.py::checkout"])
        assertEquals(3, r.dist["shop/orders.py::receipt"])
        assertEquals(4, r.dist["shop/notify.py::order_email"])
        assertEquals("shop/pricing.py::tax", r.parent["shop/pricing.py::total"])
    }

    @Test fun unresolvedCallsAreMarked() {
        val r = Engine.analyze(shop, "c93d5e2", "d4e5f60", Method.COMBINED)
        assertTrue(r.unresolved.any { it.src == "shop/orders.py::receipt" && it.dst == "print_pdf" })
        assertTrue(r.unresolved.any { it.dst == "mailer.send" })
    }

    @Test fun classConstructorAndUniqueMethodResolve() {
        val r = Engine.analyze(api, "1f0a9b2", "2c7d3e4", Method.COMBINED)
        val creates = r.edges.filter { it.src == "api/handlers.py::create_item" && it.resolved }.map { it.dst }.toSet()
        assertTrue(creates.contains("api/models.py::Item.__init__"))
        assertTrue(creates.contains("api/models.py::Item.to_dict"))
        assertTrue(creates.contains("api/models.py::validate"))
    }

    @Test fun missingCoverageIsNotTreatedAsNoImpact() {
        val r = Engine.analyze(shop, "a1b2c3d", "b7e4f10", Method.COMBINED)
        val smoke = r.ranking.single { it.test.name == "test_app_boots" }
        assertEquals(CoverageState.MISSING, smoke.coverage)
        val unrelated = r.ranking.single { it.test.name == "test_fmt" }
        assertTrue("missing coverage ranks above a covered test with no evidence", smoke.rank < unrelated.rank)
    }

    @Test fun staleCoverageIsLabelled() {
        val fresh = Engine.analyze(shop, "a1b2c3d", "b7e4f10", Method.COMBINED)
        val stale = Engine.analyze(shop, "b7e4f10", "c93d5e2", Method.COMBINED)
        assertEquals(CoverageState.FRESH, fresh.ranking.first().coverage)
        assertEquals(CoverageState.STALE, stale.ranking.first().coverage)
    }

    @Test fun rankingIsDeterministic() {
        val a = Engine.analyze(shop, "a1b2c3d", "e5f6a71", Method.ALL).ranking.map { it.test.id to it.score }
        val b = Engine.analyze(shop, "a1b2c3d", "e5f6a71", Method.ALL).ranking.map { it.test.id to it.score }
        assertEquals(a, b)
    }

    @Test fun evidencePathRunsFromChangeToTest() {
        val r = Engine.analyze(shop, "a1b2c3d", "b7e4f10", Method.COMBINED)
        val path = r.ranking.single { it.test.name == "test_order_email" }.path
        assertTrue(path.first() in r.changedIds)
        assertEquals("tests/test_notify.py::test_order_email", path.last())
    }

    @Test fun historyUsesOnlyEarlierRevisions() {
        val r = Engine.analyze(shop, "a1b2c3d", "b7e4f10", Method.ALL)
        assertTrue("no history before the first change", r.ranking.all { it.priorFailures == 0 })
        val later = Engine.analyze(shop, "b7e4f10", "c93d5e2", Method.ALL)
        assertEquals(1, later.ranking.single { it.test.name == "test_tax" }.priorFailures)
    }

    @Test fun invalidRevisionOrderFailsWithActionableMessage() {
        try {
            Engine.analyze(shop, "e5f6a71", "a1b2c3d", Method.COMBINED)
            fail("expected an AnalysisError")
        } catch (e: AnalysisError) {
            assertEquals("ORDER", e.code)
            assertTrue(e.message!!.contains("Swap"))
        }
    }

    @Test fun workerSeparatesInfraErrorsAndTimeouts() {
        val r = Engine.analyze(shop, "c93d5e2", "d4e5f60", Method.COMBINED)
        val results = Worker.runAll(shop, r.faults, r.ranking.map { it.test }, budgetMs = 6000)
        assertEquals(Outcome.TIMEOUT, results.single { it.test.name == "test_order_email" }.outcome)
        assertEquals(Outcome.INFRA_ERROR, results.single { it.test.name == "test_app_boots" }.outcome)
        assertEquals(Outcome.FAILED, results.single { it.test.name == "test_receipt" }.outcome)
    }

    @Test fun registrationRejectsUnapprovedPaths() {
        val existing = listOf(Project(1, "demo-shop", "/repos/demo-shop", 0))
        assertEquals("This path is not on the approved repository list.", Registration.validate("x", "/home/me/code", existing).path)
        assertEquals("Paths with '..' are not allowed.", Registration.validate("x", "/repos/../etc", existing).path)
        assertEquals("This repository is already registered.", Registration.validate("x", "/repos/demo-shop", existing).path)
        assertNull(Registration.validate("api", "/repos/inventory-api", existing).path)
        assertFalse(Registration.validate("", "", existing).ok)
    }

    @Test fun evaluationCombinedBeatsExistingOrderOnFixtures() {
        val report = Evaluation.run(shop)
        assertEquals(4, report.evaluated)
        val existing = report.rows.single { it.name == Evaluation.EXISTING }.apfd!!
        val combined = report.rows.single { it.name == Method.COMBINED.label }.apfd!!
        assertTrue("combined $combined vs existing $existing", combined > existing)
    }
}
