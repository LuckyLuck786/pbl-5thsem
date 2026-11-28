package com.changescope.deps

import com.changescope.domain.DeltaError
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.UnknownHostException

/**
 * OSV.dev vulnerability lookups over HTTPS (free, no key). Only package names and versions are sent; never source code.
 * Dependencies without a known version are skipped, because OSV would report every vulnerability ever published for them.
 */
class OsvClient(private val base: String = "https://api.osv.dev/v1") {

    /** Vulnerability ids per dependency (same order as [deps]); dependencies without a version get an empty list. */
    fun query(deps: List<Dependency>): List<List<String>> {
        val versioned = deps.withIndex().filter { it.value.version != null }
        val out = MutableList(deps.size) { emptyList<String>() }
        for (chunk in versioned.chunked(BATCH)) {
            val queries = JSONArray()
            chunk.forEach { (_, d) -> queries.put(JSONObject().put("version", d.version).put("package", JSONObject().put("name", d.name).put("ecosystem", d.ecosystem))) }
            val res = post("$base/querybatch", JSONObject().put("queries", queries))
            val results = res.optJSONArray("results") ?: JSONArray()
            chunk.forEachIndexed { k, (i, _) ->
                val vulns = results.optJSONObject(k)?.optJSONArray("vulns") ?: JSONArray()
                out[i] = (0 until vulns.length()).map { vulns.getJSONObject(it).getString("id") }
            }
        }
        return out
    }

    fun details(id: String): Vuln {
        val o = JSONObject(get("$base/vulns/$id"))
        val fixed = mutableListOf<String>()
        o.optJSONArray("affected")?.let { aff ->
            for (i in 0 until aff.length()) aff.getJSONObject(i).optJSONArray("ranges")?.let { rs ->
                for (j in 0 until rs.length()) rs.getJSONObject(j).optJSONArray("events")?.let { ev ->
                    for (k in 0 until ev.length()) ev.getJSONObject(k).optString("fixed").takeIf { it.isNotEmpty() }?.let { fixed += it }
                }
            }
        }
        val severity = o.optJSONObject("database_specific")?.optString("severity")?.takeIf { it.isNotEmpty() }
            ?: o.optJSONArray("severity")?.optJSONObject(0)?.optString("type")
        val aliases = o.optJSONArray("aliases")?.let { a -> (0 until a.length()).map { a.getString(it) } }.orEmpty()
        return Vuln(id, o.optString("summary").ifEmpty { o.optString("details").take(160) }, severity, fixed.distinct(), aliases)
    }

    private fun post(url: String, body: JSONObject): JSONObject {
        val c = open(url)
        try {
            c.requestMethod = "POST"; c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json")
            c.outputStream.use { it.write(body.toString().toByteArray()) }
            return JSONObject(read(c))
        } finally { c.disconnect() }
    }

    private fun get(url: String): String { val c = open(url); try { return read(c) } finally { c.disconnect() } }

    private fun read(c: HttpURLConnection): String = try {
        val code = c.responseCode
        if (code !in 200..299) throw DeltaError("The vulnerability database returned HTTP $code. Try again later.", "OSV_$code")
        c.inputStream.bufferedReader().use { it.readText() }
    } catch (e: UnknownHostException) {
        throw DeltaError("No internet connection, or osv.dev cannot be reached.", "OFFLINE")
    } catch (e: IOException) {
        throw DeltaError("Network error while checking vulnerabilities (${e.javaClass.simpleName}).", "NETWORK")
    }

    private fun open(url: String) = (URL(url).openConnection() as HttpURLConnection).apply {
        require(url.startsWith("https://"))
        connectTimeout = 15_000; readTimeout = 30_000
        setRequestProperty("Accept", "application/json")
        setRequestProperty("User-Agent", "DELTA-Android")
    }

    companion object { private const val BATCH = 100 }
}
