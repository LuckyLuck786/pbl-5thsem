package com.changescope

import com.changescope.ci.CiResults
import com.changescope.ci.JobResult
import com.changescope.ci.Outcome
import com.changescope.domain.Lang
import com.changescope.domain.TestDef
import com.changescope.research.Evaluation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** CI log parsing and APFD, using lines copied from real GitHub Actions logs of the demonstration repository. */
class CiTest {
    private val pytestFail = """
2026-10-03T10:25:01.6413228Z ==================================== ERRORS ====================================
2026-10-03T10:25:01.6425693Z ERROR tests/test_chunking.py
2026-10-03T10:25:01.6426766Z 2 errors in 0.12s
2026-10-03T10:25:02.1Z FAILED tests/test_llm.py::TestEmbeddingPadding::test_pads - AssertionError: x
""".trimIndent()
    private val vitestPass = "2026-10-29T18:53:55.9047495Z  \u001B[32m✓\u001B[39m tests/hardening.test.ts \u001B[2m(\u001B[22m\u001B[2m27 tests\u001B[22m\u001B[2m)\u001B[22m\n" +
        "2026-10-29T18:53:57Z  Tests  98 passed (98)\n"
    private val vitestFail = " FAIL  tests/payments.test.ts > POST /courses/:id/payment/order > rejects a price below 100 paise\n Tests  1 failed | 97 passed (98)\n"
    private val playwright = """
2026-10-23T18:22:00.0672844Z ##[error]  1) [chromium] › tests/core.spec.ts:24:5 › admin is routed to the admin panel ─────────────────────
2026-10-23T18:22:19.2060837Z   1 failed
2026-10-23T18:22:19.2061799Z     [chromium] › tests/core.spec.ts:24:5 › admin is routed to the admin panel ──────────────────────
2026-10-23T18:22:19.2062610Z   29 passed (36.2s)
""".trimIndent()
    private val workflow = """
name: CI
on: [push]
jobs:
  backend:
    name: Backend (lint, typecheck, test)
    defaults:
      run:
        working-directory: backend
    steps:
      - run: npm test
  e2e:
    name: End-to-end (Playwright, full stack)
    steps:
      - name: Start backend
        working-directory: backend
        run: npm ci
  ai-service:
    name: AI service (lint, test)
    defaults:
      run:
        working-directory: ai-service
""".trimIndent()

    @Test fun pytestFailuresAndCollectionErrorsAreRead() {
        val s = CiResults.parseLog(pytestFail)
        assertEquals(setOf("tests/test_chunking.py"), s.failedFiles)
        assertEquals("TestEmbeddingPadding.test_pads", s.failures.single().name)
        assertTrue(s.ranTests)
    }

    @Test fun vitestAndPlaywrightLinesAreRead() {
        val pass = CiResults.parseLog(vitestPass)
        assertEquals(setOf("tests/hardening.test.ts"), pass.passedFiles)
        assertTrue(pass.ranTests)
        val fail = CiResults.parseLog(vitestFail)
        assertEquals("rejects a price below 100 paise", fail.failures.single().name)
        val pw = CiResults.parseLog(playwright)
        assertEquals(listOf("admin is routed to the admin panel"), pw.failures.map { it.name })
        assertEquals("tests/core.spec.ts", pw.failures.single().file)
    }

    @Test fun workingDirectoriesComeFromJobDefaultsOnly() {
        val dirs = CiResults.workingDirs(workflow)
        assertEquals("backend", dirs["Backend (lint, typecheck, test)"])
        assertEquals("ai-service", dirs["ai-service"])
        assertNull("step-level directories do not scope a job", dirs["End-to-end (Playwright, full stack)"])
    }

    @Test fun outcomesCombineJobsAndNeverGuess() {
        fun t(file: String, name: String) = TestDef("$file::$name", file, name, 1, 2, Lang.TYPESCRIPT)
        val tests = listOf(
            t("backend/tests/payments.test.ts", "rejects a price below 100 paise"),
            t("backend/tests/payments.test.ts", "accepts a valid price"),
            t("e2e/tests/core.spec.ts", "admin is routed to the admin panel"),
            t("e2e/tests/core.spec.ts", "student sees the catalog"),
            t("frontend/src/x.test.ts", "renders")
        )
        val jobs = listOf(
            JobResult("Backend", "failure", "backend", CiResults.parseLog(vitestFail)),
            JobResult("E2E", "failure", null, CiResults.parseLog(playwright))
        )
        val o = CiResults.outcomes("abc", jobs, tests).outcomes
        assertEquals(Outcome.FAILED, o["backend/tests/payments.test.ts::rejects a price below 100 paise"])
        assertEquals(Outcome.PASSED, o["backend/tests/payments.test.ts::accepts a valid price"])
        assertEquals(Outcome.FAILED, o["e2e/tests/core.spec.ts::admin is routed to the admin panel"])
        assertEquals(Outcome.PASSED, o["e2e/tests/core.spec.ts::student sees the catalog"])
        assertEquals("no job covers it", Outcome.UNKNOWN, o["frontend/src/x.test.ts::renders"])
    }

    @Test fun apfdMatchesTheTextbookFormula() {
        // 5 tests, faults found by tests at positions 1 and 3: 1 - (1+3)/(5*2) + 1/10 = 0.7
        val s = Evaluation.score(listOf("a", "b", "c", "d", "e"), setOf("a", "c"))!!
        assertEquals(0.7, s.apfd, 1e-9)
        assertEquals(1, s.firstFail)
        assertNull(Evaluation.score(listOf("a"), setOf("z")))
        val e = Evaluation.evaluate("b", "t", mapOf("DELTA" to listOf("c", "a", "b")), listOf("a", "b", "c"), setOf("a", "b", "c"), setOf("c"))!!
        assertEquals(1, e.scores.getValue("DELTA").firstFail)
        assertTrue(e.scores.containsKey(Evaluation.RANDOM))
        assertFalse(Evaluation.csv(listOf(e)).isBlank())
    }
}
