package com.changescope.ci

import com.changescope.data.GitHubClient
import com.changescope.domain.RepoRef

/**
 * Collects CI results for one commit from GitHub Actions: the latest run of each workflow for that commit, its jobs,
 * the workflow file (for each job's working directory) and the logs of jobs that need reading. Logs are read for failed
 * jobs, and for passed jobs only when no working directory says which tests they ran.
 */
class CiFetcher(private val github: GitHubClient) {

    fun fetch(ref: RepoRef, sha: String, signedIn: Boolean): List<JobResult> {
        val runs = github.runsFor(ref, sha).filter { it.status == "completed" }.groupBy { it.name }.values.map { rs -> rs.maxBy { it.id } }
        val out = mutableListOf<JobResult>()
        for (run in runs) {
            val dirs = run.path.takeIf { it.isNotEmpty() }?.let { github.fileText(ref, it, sha) }?.let { CiResults.workingDirs(it) }.orEmpty()
            for (job in github.jobs(ref, run.id)) {
                if (job.conclusion != "success" && job.conclusion != "failure") continue
                val dir = dirs[job.name]
                val needLog = signedIn && (job.conclusion == "failure" || dir == null)
                val log = if (needLog) CiResults.parseLog(github.jobLog(ref, job.id)) else null
                out += JobResult(job.name, job.conclusion, dir, log)
            }
        }
        return out
    }

    companion object {
        private fun clean(s: String) = s.replace('\t', ' ').replace('|', '/').replace('\n', ' ')

        /** One job per line: name, conclusion, working directory, ran tests, passed files, failed files, failures (file::name). */
        fun encode(jobs: List<JobResult>): String = jobs.joinToString("\n") { j ->
            listOf(
                clean(j.name), j.conclusion.orEmpty(), j.workingDir.orEmpty(),
                when (j.log) { null -> "-"; else -> if (j.log.ranTests) "1" else "0" },
                j.log?.passedFiles?.joinToString("|") { clean(it) }.orEmpty(),
                j.log?.failedFiles?.joinToString("|") { clean(it) }.orEmpty(),
                j.log?.failures?.joinToString("|") { "${clean(it.file.orEmpty())}::${clean(it.name)}" }.orEmpty()
            ).joinToString("\t")
        }

        fun decode(text: String): List<JobResult> = text.lineSequence().filter { it.isNotBlank() }.map { line ->
            val f = line.split('\t').let { it + List((7 - it.size).coerceAtLeast(0)) { "" } }
            fun list(s: String) = s.split('|').filter { it.isNotEmpty() }
            val log = if (f[3] == "-") null else LogSummary(
                list(f[6]).map { LogFailure(it.substringBefore("::").ifEmpty { null }, it.substringAfter("::")) },
                list(f[4]).toSet(), list(f[5]).toSet(), f[3] == "1"
            )
            JobResult(f[0], f[1].ifEmpty { null }, f[2].ifEmpty { null }, log)
        }.toList()
    }
}
