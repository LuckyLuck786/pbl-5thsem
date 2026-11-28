package com.changescope.ci

import com.changescope.domain.TestDef

enum class Outcome { PASSED, FAILED, UNKNOWN }

/** A failing test named in a CI log: [file] relative to the job's working directory when the runner prints it. */
data class LogFailure(val file: String?, val name: String)

/** What one job's log says: failing tests, test files that passed, and whether a test runner printed a summary. */
data class LogSummary(val failures: List<LogFailure>, val passedFiles: Set<String>, val failedFiles: Set<String>, val ranTests: Boolean)

/** One CI job's result as read by DELTA. */
data class JobResult(val name: String, val conclusion: String?, val workingDir: String?, val log: LogSummary?)

/** CI ground truth for one commit: per-test outcomes for the tests DELTA found statically. */
data class CommitOutcomes(val sha: String, val jobs: List<JobResult>, val outcomes: Map<String, Outcome>) {
    val failed get() = outcomes.filterValues { it == Outcome.FAILED }.keys
    val passed get() = outcomes.filterValues { it == Outcome.PASSED }.keys
}

/**
 * Reads GitHub Actions job logs for pytest, vitest, jest and Playwright results and maps them to DELTA's static tests.
 * pytest's -q mode prints only failures, so a passing test is inferred from a successful job whose working directory
 * contains the test file; anything that cannot be decided is UNKNOWN, never guessed.
 */
object CiResults {
    private val TIMESTAMP = Regex("""^\d{4}-\d\d-\d\dT[\d:.]+Z ?""")
    private val ANSI = Regex("""\u001B\[[0-9;]*[A-Za-z]""")
    private val PYTEST_FAIL = Regex("""^(?:FAILED|ERROR)\s+(\S+?\.py)(?:::(\S+?))?(?:\s+-\s.*)?$""")
    private val PYTEST_SUMMARY = Regex("""\b\d+ (?:passed|failed|errors?)\b.* in [\d.]+s""")
    private val JS_FAIL = Regex("""^(?:FAIL|×|✗|✕)\s+(\S+\.(?:test|spec)\.[cm]?[jt]sx?)\s+>\s+(.+?)(?:\s+\d+\s*ms)?$""")
    private val JS_PASS_FILE = Regex("""^(?:✓|√|PASS)\s+(\S+\.(?:test|spec)\.[cm]?[jt]sx?)""")
    private val JS_FAIL_FILE = Regex("""^(?:❯|FAIL)\s+(\S+\.(?:test|spec)\.[cm]?[jt]sx?)""")
    private val JS_SUMMARY = Regex("""^Tests\s+.*\b(?:passed|failed)\b|^Test Files\s""")
    private val PW_FAIL = Regex("""^\d+\)\s+\[[\w -]+]\s+›\s+(\S+?):\d+:\d+\s+›\s+(.+?)\s*─*$""")
    private val PW_SUMMARY = Regex("""^\d+ (?:passed|failed|flaky)\b""")
    private val JOB_KEY = Regex("""^ {2}([\w-]+):\s*$""")
    private val JOB_NAME = Regex("""^ {4}name:\s*(.+?)\s*$""")
    private val WORKDIR = Regex("""working-directory:\s*(\S+)""")

    private fun priority(o: Outcome) = when (o) { Outcome.FAILED -> 2; Outcome.PASSED -> 1; Outcome.UNKNOWN -> 0 }

    fun clean(line: String) = ANSI.replace(TIMESTAMP.replace(line, ""), "").trim()

    fun parseLog(text: String): LogSummary {
        val failures = mutableListOf<LogFailure>()
        val passed = mutableSetOf<String>()
        val failedFiles = mutableSetOf<String>()
        var ran = false
        for (raw in text.lineSequence()) {
            val line = clean(raw).removePrefix("##[error]").trim()
            if (line.isEmpty()) continue
            PYTEST_FAIL.find(line)?.let { m ->
                val test = m.groupValues[2]
                if (test.isEmpty()) failedFiles += m.groupValues[1] else failures += LogFailure(m.groupValues[1], test.replace("::", "."))
            }
            JS_FAIL.find(line)?.let { m -> failures += LogFailure(m.groupValues[1], m.groupValues[2].split(" > ").last().trim()) }
            PW_FAIL.find(line)?.let { m -> failures += LogFailure(m.groupValues[1], m.groupValues[2].split(" › ").last().trim()) }
            JS_PASS_FILE.find(line)?.let { passed += it.groupValues[1] }
            JS_FAIL_FILE.find(line)?.let { failedFiles += it.groupValues[1] }
            if (PYTEST_SUMMARY.containsMatchIn(line) || JS_SUMMARY.containsMatchIn(line) || PW_SUMMARY.containsMatchIn(line)) ran = true
        }
        // A file listed as failed only counts as a whole-file failure (for example a collection error) when no test in it is named.
        val wholeFile = failedFiles.filter { ff -> failures.none { it.file == ff } }.toSet()
        return LogSummary(failures.distinct(), passed - failedFiles, wholeFile, ran)
    }

    /** Job display name (and key) to its default working directory (`defaults: run: working-directory`), from a workflow file. */
    fun workingDirs(workflowYaml: String): Map<String, String> {
        val out = mutableMapOf<String, String>()
        var inJobs = false
        var key: String? = null
        var name: String? = null
        var dir: String? = null
        var inDefaults = false
        fun flush() {
            val k = key ?: return
            val d = dir?.trim('"', '\'')?.trimEnd('/') ?: return
            out[k] = d
            name?.let { out[it] = d }
        }
        for (line in workflowYaml.lineSequence()) {
            if (line.startsWith("jobs:")) { inJobs = true; continue }
            if (!inJobs) continue
            if (line.isNotEmpty() && !line.startsWith(" ") && !line.startsWith("#")) { flush(); inJobs = false; continue }
            val job = JOB_KEY.find(line)
            if (job != null) { flush(); key = job.groupValues[1]; name = null; dir = null; inDefaults = false; continue }
            if (line.startsWith("    ") && !line.startsWith("     ")) inDefaults = line.trim().startsWith("defaults:")
            JOB_NAME.find(line)?.let { name = it.groupValues[1].trim('"', '\'') }
            if (inDefaults && dir == null) WORKDIR.find(line)?.let { dir = it.groupValues[1] }
        }
        flush()
        return out
    }

    /** Combines the jobs of one commit into per-test outcomes for DELTA's tests. */
    fun outcomes(sha: String, jobs: List<JobResult>, tests: List<TestDef>): CommitOutcomes {
        val result = mutableMapOf<String, Outcome>()
        for (t in tests) result[t.id] = Outcome.UNKNOWN
        for (job in jobs) {
            val log = job.log
            val prefix = job.workingDir?.let { "$it/" }
            fun inScope(t: TestDef): Boolean = when {
                prefix != null -> t.file.startsWith(prefix)
                log != null -> log.passedFiles.any { t.file.endsWith(it) } || log.failedFiles.any { t.file.endsWith(it) } || log.failures.any { f -> f.file != null && t.file.endsWith(f.file) }
                else -> false
            }
            val scoped = tests.filter(::inScope)
            if (scoped.isEmpty()) continue
            val failedIds = mutableSetOf<String>()
            if (log != null) {
                for (t in scoped) {
                    val fileFailed = log.failedFiles.any { t.file.endsWith(it) }
                    val named = log.failures.any { f -> (f.file == null || t.file.endsWith(f.file)) && (f.name == t.name || t.name.endsWith(".${f.name}") || f.name.endsWith(".${t.name}")) }
                    if (named || (fileFailed && log.failures.none { f -> f.file != null && t.file.endsWith(f.file) })) failedIds += t.id
                }
            }
            for (t in scoped) {
                val o = when {
                    t.id in failedIds -> Outcome.FAILED
                    job.conclusion == "success" -> Outcome.PASSED
                    // The runner finished and named its failures, so every other test it covered passed.
                    job.conclusion == "failure" && log != null && log.ranTests && log.failures.isNotEmpty() && log.failedFiles.isEmpty() -> Outcome.PASSED
                    log != null && log.passedFiles.any { t.file.endsWith(it) } -> Outcome.PASSED
                    else -> Outcome.UNKNOWN
                }
                // Several jobs may cover a test: FAILED wins over PASSED, PASSED over UNKNOWN.
                if (priority(o) > priority(result.getValue(t.id))) result[t.id] = o
            }
        }
        return CommitOutcomes(sha, jobs, result)
    }
}
