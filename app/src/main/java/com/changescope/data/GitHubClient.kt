package com.changescope.data

import com.changescope.domain.CommitInfo
import com.changescope.domain.DeltaError
import com.changescope.domain.RepoRef
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.URLEncoder
import java.net.UnknownHostException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class RepoMeta(val fullName: String, val defaultBranch: String, val isPrivate: Boolean, val sizeKb: Long, val description: String?)

data class PullInfo(
    val number: Int, val title: String, val author: String, val state: String, val merged: Boolean,
    val baseRef: String, val baseSha: String, val headRef: String, val headSha: String, val updated: String
)

data class BranchInfo(val name: String, val sha: String, val isProtected: Boolean)

/** A commit as the compare API lists it, with its parents (a merge commit has two or more). */
data class BranchCommit(val sha: String, val message: String, val author: String, val date: String, val parents: List<String>) {
    val short get() = sha.take(7)
    val isMerge get() = parents.size > 1
}

/** How [head] relates to [base]: the merge base, how far each side moved, and the commits on head that base lacks (oldest first). */
data class Comparison(val mergeBase: String, val status: String, val aheadBy: Int, val behindBy: Int, val commits: List<BranchCommit>)

data class WorkflowRun(val id: Long, val name: String, val sha: String, val status: String, val conclusion: String?, val event: String, val path: String, val attempt: Int)

data class WorkflowJob(val id: Long, val runId: Long, val name: String, val conclusion: String?)

data class DeviceCode(val deviceCode: String, val userCode: String, val verificationUri: String, val interval: Int, val expiresIn: Int)

/**
 * GitHub access over HTTPS: repository metadata, commit history, zipballs, pull requests, Actions runs and logs, and
 * per-commit changed files. Without a token GitHub allows 60 requests per hour and public repositories only; with the
 * user's token (device flow or a personal access token) it allows 5000 and the repositories the token can read.
 */
class GitHubClient(private val apiBase: String = "https://api.github.com", private val token: () -> String? = { null }) {
    private val userAgent = "DELTA-Android"

    fun repo(ref: RepoRef): RepoMeta {
        val o = JSONObject(getText("$apiBase/repos/${ref.owner}/${ref.name}"))
        return RepoMeta(o.getString("full_name"), o.getString("default_branch"), o.optBoolean("private"), o.optLong("size"), o.optString("description").takeIf { it.isNotBlank() && it != "null" })
    }

    /** The signed-in user's login, used to confirm a token works. */
    fun viewer(): String = JSONObject(getText("$apiBase/user")).getString("login")

    /** Most recent commits on [branch], newest first (at most [limit], one page of 100). */
    fun commits(ref: RepoRef, branch: String, limit: Int = 100): List<CommitInfo> {
        val arr = JSONArray(getText("$apiBase/repos/${ref.owner}/${ref.name}/commits?sha=${enc(branch)}&per_page=${limit.coerceIn(1, 100)}"))
        return (0 until arr.length()).map { i -> commitInfo(arr.getJSONObject(i)) }
    }

    /** Paths changed by one commit (against its first parent). Used for co-change mining and churn. */
    fun commitFiles(ref: RepoRef, sha: String): List<String> {
        val o = JSONObject(getText("$apiBase/repos/${ref.owner}/${ref.name}/commits/$sha"))
        val files = o.optJSONArray("files") ?: return emptyList()
        return (0 until files.length()).map { files.getJSONObject(it).getString("filename") }
    }

    fun branches(ref: RepoRef): List<BranchInfo> {
        val arr = JSONArray(getText("$apiBase/repos/${ref.owner}/${ref.name}/branches?per_page=100"))
        return (0 until arr.length()).map { i ->
            val b = arr.getJSONObject(i)
            BranchInfo(b.getString("name"), b.getJSONObject("commit").getString("sha"), b.optBoolean("protected"))
        }
    }

    /** No paging parameters: with them GitHub lists the oldest commits first, without them the newest 250, ending at head. */
    internal fun compareUrl(ref: RepoRef, base: String, head: String) =
        "$apiBase/repos/${ref.owner}/${ref.name}/compare/${encRef(base)}...${encRef(head)}"

    /** Compares two branches or commits. GitHub lists the newest 250 commits of head that base lacks, oldest first. */
    fun compare(ref: RepoRef, base: String, head: String): Comparison {
        val o = JSONObject(getText(compareUrl(ref, base, head)))
        val arr = o.optJSONArray("commits") ?: JSONArray()
        val commits = (0 until arr.length()).map { i ->
            val c = arr.getJSONObject(i)
            val info = commitInfo(c)
            val parents = c.optJSONArray("parents")?.let { p -> (0 until p.length()).map { p.getJSONObject(it).getString("sha") } }.orEmpty()
            BranchCommit(info.sha, info.message, info.author, info.date, parents)
        }
        return Comparison(o.getJSONObject("merge_base_commit").getString("sha"), o.optString("status"), o.optInt("ahead_by"), o.optInt("behind_by"), commits)
    }

    fun pulls(ref: RepoRef, limit: Int = 30): List<PullInfo> {
        val arr = JSONArray(getText("$apiBase/repos/${ref.owner}/${ref.name}/pulls?state=all&sort=updated&direction=desc&per_page=${limit.coerceIn(1, 100)}"))
        return (0 until arr.length()).map { i ->
            val p = arr.getJSONObject(i)
            PullInfo(
                p.getInt("number"), p.optString("title"), p.optJSONObject("user")?.optString("login").orEmpty(), p.optString("state"),
                !p.isNull("merged_at"), p.getJSONObject("base").optString("ref"), p.getJSONObject("base").getString("sha"),
                p.getJSONObject("head").optString("ref"), p.getJSONObject("head").getString("sha"), p.optString("updated_at").take(10)
            )
        }
    }

    /** The commit a pull request branched from: the merge base of [base] and [head]. */
    fun mergeBase(ref: RepoRef, base: String, head: String): CommitInfo =
        commitInfo(JSONObject(getText("$apiBase/repos/${ref.owner}/${ref.name}/compare/$base...$head")).getJSONObject("merge_base_commit"))

    fun commit(ref: RepoRef, sha: String): CommitInfo = commitInfo(JSONObject(getText("$apiBase/repos/${ref.owner}/${ref.name}/commits/$sha")))

    fun runsFor(ref: RepoRef, sha: String): List<WorkflowRun> {
        val o = JSONObject(getText("$apiBase/repos/${ref.owner}/${ref.name}/actions/runs?head_sha=$sha&per_page=30"))
        val arr = o.optJSONArray("workflow_runs") ?: return emptyList()
        return (0 until arr.length()).map { i ->
            val r = arr.getJSONObject(i)
            WorkflowRun(r.getLong("id"), r.optString("name"), r.getString("head_sha"), r.optString("status"), r.optString("conclusion").takeIf { it.isNotEmpty() && it != "null" },
                r.optString("event"), r.optString("path"), r.optInt("run_attempt", 1))
        }
    }

    fun jobs(ref: RepoRef, runId: Long): List<WorkflowJob> {
        val o = JSONObject(getText("$apiBase/repos/${ref.owner}/${ref.name}/actions/runs/$runId/jobs?per_page=100"))
        val arr = o.optJSONArray("jobs") ?: return emptyList()
        return (0 until arr.length()).map { i ->
            val j = arr.getJSONObject(i)
            WorkflowJob(j.getLong("id"), runId, j.optString("name"), j.optString("conclusion").takeIf { it.isNotEmpty() && it != "null" })
        }
    }

    /** A job's plain-text log. GitHub requires a token for logs; the redirect target is fetched without it. */
    fun jobLog(ref: RepoRef, jobId: Long, maxBytes: Int = MAX_LOG_BYTES): String {
        if (token() == null) throw DeltaError("Reading GitHub Actions logs needs sign-in. Sign in with GitHub on the Account screen.", "NEEDS_TOKEN")
        val conn = open("$apiBase/repos/${ref.owner}/${ref.name}/actions/jobs/$jobId/logs").apply { instanceFollowRedirects = false }
        try {
            val code = try { conn.responseCode } catch (e: IOException) { throw networkError(e) }
            if (code in 300..399) {
                val location = conn.getHeaderField("Location") ?: throw DeltaError("GitHub did not return a log location.", "NO_LOG")
                return readCapped(open(location, auth = false), maxBytes)
            }
            check(conn)
            return readCapped(conn, maxBytes)
        } finally { conn.disconnect() }
    }

    /** Raw text of a file at a revision (workflow definitions, manifests). Null when the file does not exist. */
    fun fileText(ref: RepoRef, path: String, sha: String): String? = try {
        val conn = open("$apiBase/repos/${ref.owner}/${ref.name}/contents/${path.split('/').joinToString("/") { enc(it) }}?ref=$sha")
        conn.setRequestProperty("Accept", "application/vnd.github.raw")
        try { check(conn); conn.inputStream.bufferedReader().use { it.readText() } } finally { conn.disconnect() }
    } catch (e: DeltaError) { if (e.code == "NOT_FOUND") null else throw e }

    /** Downloads the zipball of [sha] to [dest] (via a temporary file), reporting bytes received. */
    fun downloadZip(ref: RepoRef, sha: String, dest: File, maxBytes: Long, onProgress: (Long) -> Unit) {
        val conn = open("$apiBase/repos/${ref.owner}/${ref.name}/zipball/$sha")
        try {
            check(conn)
            val part = File(dest.parentFile, dest.name + ".part")
            conn.inputStream.use { input ->
                part.outputStream().use { out ->
                    val buf = ByteArray(32_768)
                    var total = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        total += n
                        if (total > maxBytes) { part.delete(); throw DeltaError("The repository archive is larger than ${maxBytes / 1_000_000} MB, which is too large to analyse on a phone.", "TOO_LARGE") }
                        out.write(buf, 0, n)
                        onProgress(total)
                    }
                }
            }
            if (!part.renameTo(dest)) throw DeltaError("Could not save the downloaded snapshot. Check free storage and try again.", "STORAGE")
        } catch (e: IOException) {
            throw networkError(e)
        } finally {
            conn.disconnect()
        }
    }

    // ---------------------------------------------------------------- OAuth device flow (github.com, not the API host)

    fun startDeviceFlow(clientId: String): DeviceCode {
        val o = postForm("https://github.com/login/device/code", mapOf("client_id" to clientId, "scope" to "repo"))
        o.optString("error").takeIf { it.isNotEmpty() }?.let { throw DeltaError("GitHub refused the sign-in request ($it). Check the OAuth app's client ID and that device flow is enabled.", "DEVICE_FLOW") }
        return DeviceCode(o.getString("device_code"), o.getString("user_code"), o.getString("verification_uri"), o.optInt("interval", 5), o.optInt("expires_in", 900))
    }

    /** Returns the token once the user approves, null while pending, or throws when the code expired or was denied. */
    fun pollDeviceFlow(clientId: String, deviceCode: String): String? {
        val o = postForm("https://github.com/login/oauth/access_token", mapOf(
            "client_id" to clientId, "device_code" to deviceCode, "grant_type" to "urn:ietf:params:oauth:grant-type:device_code"
        ))
        o.optString("access_token").takeIf { it.isNotEmpty() }?.let { return it }
        return when (val err = o.optString("error")) {
            "authorization_pending", "slow_down" -> null
            "expired_token" -> throw DeltaError("The sign-in code expired. Start again.", "EXPIRED")
            "access_denied" -> throw DeltaError("Sign-in was cancelled on GitHub.", "DENIED")
            else -> throw DeltaError("GitHub sign-in failed ($err).", "DEVICE_FLOW")
        }
    }

    // ---------------------------------------------------------------- HTTP

    private fun commitInfo(c: JSONObject): CommitInfo {
        val commit = c.getJSONObject("commit")
        val author = commit.optJSONObject("author")
        return CommitInfo(c.getString("sha"), commit.optString("message").lineSequence().first().take(140), author?.optString("name").orEmpty(), author?.optString("date").orEmpty().take(10))
    }

    private fun postForm(url: String, form: Map<String, String>): JSONObject {
        val conn = open(url, auth = false)
        try {
            conn.requestMethod = "POST"
            conn.doOutput = true
            conn.setRequestProperty("Accept", "application/json")
            conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            conn.outputStream.use { it.write(form.entries.joinToString("&") { (k, v) -> "${enc(k)}=${enc(v)}" }.toByteArray()) }
            check(conn)
            return JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
        } catch (e: IOException) {
            throw networkError(e)
        } finally { conn.disconnect() }
    }

    private fun getText(url: String): String {
        val conn = open(url)
        try {
            check(conn)
            return conn.inputStream.bufferedReader().use { it.readText() }
        } catch (e: IOException) {
            throw networkError(e)
        } finally {
            conn.disconnect()
        }
    }

    private fun readCapped(conn: HttpURLConnection, maxBytes: Int): String = try {
        check(conn)
        conn.inputStream.use { input ->
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(32_768)
            while (out.size() < maxBytes) { val n = input.read(buf); if (n < 0) break; out.write(buf, 0, n) }
            String(out.toByteArray(), Charsets.UTF_8)
        }
    } catch (e: IOException) { throw networkError(e) } finally { conn.disconnect() }

    private fun open(url: String, auth: Boolean = true): HttpURLConnection {
        require(url.startsWith("https://")) { "Only HTTPS is allowed" }
        return (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 30_000
            instanceFollowRedirects = true
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
            setRequestProperty("User-Agent", userAgent)
            if (auth) token()?.let { setRequestProperty("Authorization", "Bearer $it") }
        }
    }

    private fun check(conn: HttpURLConnection) {
        val code = try { conn.responseCode } catch (e: IOException) { throw networkError(e) }
        if (code in 200..299) return
        val remaining = conn.getHeaderField("X-RateLimit-Remaining")
        val signedIn = token() != null
        when {
            code == 401 -> throw DeltaError("GitHub rejected the saved token. Sign in again on the Account screen.", "BAD_TOKEN")
            code == 404 -> throw DeltaError(if (signedIn) "Not found on GitHub. Check the name and that your token can read this repository." else "Repository not found. Check the name; without sign-in DELTA can only read public repositories.", "NOT_FOUND")
            (code == 403 || code == 429) && remaining == "0" -> {
                val reset = conn.getHeaderField("X-RateLimit-Reset")?.toLongOrNull()
                val at = reset?.let { SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(it * 1000)) } ?: "later"
                throw DeltaError(if (signedIn) "GitHub's limit of 5000 requests per hour was reached. Try again after $at."
                else "GitHub's limit of 60 requests per hour for apps without sign-in was reached. Sign in with GitHub for 5000 per hour, or try again after $at.", "RATE_LIMIT")
            }
            code == 403 -> throw DeltaError("GitHub refused access. The repository may be private, or this needs sign-in.", "FORBIDDEN")
            code == 409 -> throw DeltaError("This repository is empty.", "EMPTY")
            code == 410 -> throw DeltaError("GitHub no longer has this data (it may have expired).", "GONE")
            code >= 500 -> throw DeltaError("GitHub is having trouble right now (HTTP $code). Try again in a few minutes.", "SERVER")
            else -> throw DeltaError("GitHub returned HTTP $code.", "HTTP_$code")
        }
    }

    private fun networkError(e: IOException): Exception = when (e) {
        is UnknownHostException -> DeltaError("No internet connection, or github.com cannot be reached.", "OFFLINE")
        is SocketTimeoutException -> DeltaError("GitHub took too long to respond. Check the connection and try again.", "TIMEOUT")
        else -> DeltaError("Network error while talking to GitHub (${e.javaClass.simpleName}).", "NETWORK")
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    /** A branch name or sha in a URL path: slashes stay (feature/x), everything else is encoded. */
    private fun encRef(s: String) = s.split('/').joinToString("/") { enc(it) }

    companion object { const val MAX_LOG_BYTES = 6_000_000 }
}
