package com.changescope.ai

import com.changescope.analysis.Graphify
import com.changescope.domain.AnalysisResult
import com.changescope.domain.ChangeKind
import com.changescope.domain.CodeGraph
import com.changescope.domain.DeltaError
import com.changescope.insights.Risk
import com.changescope.insights.RiskScore
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException

enum class AiProvider(val label: String, val defaultModel: String, val host: String) {
    GROK("Grok (xAI)", "grok-4.7", "api.x.ai"),
    GROQ("Groq", "openai/gpt-oss-120b", "api.groq.com"),
    GEMINI("Gemini", "gemini-3.8-flash", "generativelanguage.googleapis.com")
}

/**
 * Builds the prompt for an AI explanation of one analysis. Only the changed code (both revisions), the dependency path
 * of affected code, the untested gaps and the test ranking are sent; the prompt is shown to the user before sending.
 */
object ExplainPrompt {
    const val MAX_CHARS = 14_000
    private const val MAX_FUNCTIONS = 12
    private const val MAX_BODY_LINES = 40

    fun build(repo: String, base: CodeGraph, target: CodeGraph, r: AnalysisResult, risk: RiskScore): String = buildString {
        appendLine("You are reviewing a code change in the GitHub repository $repo, from commit ${r.baseSha.take(7)} to ${r.targetSha.take(7)}.")
        appendLine("A static analysis tool (DELTA) produced the facts below. Use only these facts; say so when something cannot be known from them.")
        appendLine()
        appendLine("Answer in plain English with these headings: Summary (2-3 sentences), What could break (bullets naming functions), " +
            "Tests to run first (bullets), Tests to add (bullets with a one-line test idea each). Keep it under 300 words.")
        appendLine()
        appendLine("## Changed files")
        r.fileChanges.forEach { appendLine("- ${it.kind.name.lowercase()} ${it.path} (+${it.added} -${it.removed})") }
        appendLine()
        appendLine("## Changed code")
        for (c in r.changes.filter { it.kind != ChangeKind.MODULE }.take(MAX_FUNCTIONS)) {
            val file = c.id.substringBefore("::")
            val name = c.id.substringAfter("::")
            appendLine("### ${c.kind.name.lowercase()} $name in $file")
            body(base, c.id)?.let { appendLine("Before:\n```\n$it\n```") }
            body(target, c.id)?.let { appendLine("After:\n```\n$it\n```") }
        }
        r.changes.filter { it.kind == ChangeKind.MODULE }.forEach { appendLine("- module-level change in ${it.id.substringBefore("::")}: ${it.names.joinToString()}") }
        appendLine()
        appendLine("## Affected code (reverse call path to the change)")
        r.affectedIds.take(25).forEach { id ->
            appendLine("- " + generateSequence(id) { r.parent[it] }.take(8).joinToString(" -> ") { it.substringAfter("::").ifEmpty { it } })
        }
        appendLine()
        appendLine("## Change risk (${Risk.VERSION}): ${"%.2f".format(risk.value)} ${risk.level.name.lowercase()}")
        risk.factors.forEach { appendLine("- ${it.name}: ${it.detail}") }
        appendLine()
        appendLine("## Changed or affected code no test reaches")
        Risk.gaps(r, target).take(15).forEach { appendLine("- ${it.id}${if (it.changed) " (changed)" else ""}, used by ${it.fanIn}") }
        appendLine()
        appendLine("## Top ranked tests (static links, not measured coverage)")
        r.ranking.take(10).forEach { appendLine("- ${it.test.name} (${it.test.file}): ${it.evidence}") }
    }.let { if (it.length > MAX_CHARS) it.take(MAX_CHARS) + "\n[truncated]" else it }

    private fun body(g: CodeGraph, id: String): String? {
        val n = g.nodes[id] ?: return null
        val m = n.file?.let { g.modules[it] } ?: return null
        if (id == Graphify.moduleId(m.path)) return null
        val to = minOf(n.end, n.start + MAX_BODY_LINES - 1, m.lines.size)
        return (n.start..to).joinToString("\n") { m.lines[it - 1] } + if (to < n.end) "\n..." else ""
    }
}

/** Calls the chosen provider over HTTPS with the user's own key. Nothing is sent without the user's consent in the app. */
class AiClient {
    fun explain(provider: AiProvider, model: String, key: String, prompt: String): String = when (provider) {
        // xAI and Groq both speak the OpenAI chat-completions format.
        AiProvider.GROK, AiProvider.GROQ -> {
            val body = JSONObject().put("model", model).put("stream", false).put("temperature", 0.2)
                .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", prompt)))
            val url = if (provider == AiProvider.GROK) "https://api.x.ai/v1/chat/completions" else "https://api.groq.com/openai/v1/chat/completions"
            val o = post(url, body, mapOf("Authorization" to "Bearer $key"))
            o.getJSONArray("choices").getJSONObject(0).getJSONObject("message").getString("content")
        }
        AiProvider.GEMINI -> {
            val config = JSONObject().put("temperature", 0.2)
            // Gemini 3 models think before answering; a low level keeps an explanation to seconds rather than minutes.
            if (model.startsWith("gemini-3")) config.put("thinkingConfig", JSONObject().put("thinkingLevel", "low"))
            val body = JSONObject().put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", JSONArray().put(JSONObject().put("text", prompt)))))
                .put("generationConfig", config)
            val o = post("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent", body, mapOf("x-goog-api-key" to key))
            val parts = o.getJSONArray("candidates").getJSONObject(0).getJSONObject("content").getJSONArray("parts")
            (0 until parts.length()).joinToString("") { parts.getJSONObject(it).optString("text") }
        }
    }

    /** Posts once, and once more after a short pause when the provider is overloaded or rate-limited. */
    private fun post(url: String, body: JSONObject, headers: Map<String, String>): JSONObject = try {
        postOnce(url, body, headers)
    } catch (e: DeltaError) {
        if (e.code != "AI_503" && e.code != "AI_429") throw e
        Thread.sleep(RETRY_DELAY_MS)
        postOnce(url, body, headers)
    }

    private fun postOnce(url: String, body: JSONObject, headers: Map<String, String>): JSONObject {
        val c = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000; readTimeout = READ_TIMEOUT_MS
            requestMethod = "POST"; doOutput = true
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Accept", "application/json")
            setRequestProperty("User-Agent", "DELTA-Android/2.0")
            headers.forEach { (k, v) -> setRequestProperty(k, v) }
        }
        try {
            c.outputStream.use { it.write(body.toString().toByteArray()) }
            val code = c.responseCode
            val text = (if (code in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                android.util.Log.w("DELTA", "AI provider HTTP $code: ${text.take(300)}")
                val msg = runCatching { JSONObject(text).let { o -> o.optJSONObject("error")?.optString("message") ?: o.optString("error") } }.getOrNull()?.take(200)
                throw DeltaError(when (code) {
                    400 -> "The AI provider rejected the request${msg?.let { ": $it" } ?: ""}. Check the model name in Settings."
                    401, 403 -> "The API key was rejected (HTTP $code${msg?.let { ": $it" } ?: ""}). Check it in Settings."
                    404 -> "Model not found. Check the model name in Settings."
                    429 -> "The AI provider's rate or credit limit was reached. Try again later."
                    500, 502, 503, 504 -> "The AI provider is overloaded right now (HTTP $code). Try again in a minute, or pick another model or provider."
                    else -> "The AI provider returned HTTP $code${msg?.let { ": $it" } ?: ""}."
                }, "AI_$code")
            }
            return JSONObject(text)
        } catch (e: UnknownHostException) {
            throw DeltaError("No internet connection, or the AI provider cannot be reached.", "OFFLINE")
        } catch (e: SocketTimeoutException) {
            throw DeltaError("The AI provider took too long to answer. Try again.", "TIMEOUT")
        } catch (e: IOException) {
            throw DeltaError("Network error while contacting the AI provider (${e.javaClass.simpleName}).", "NETWORK")
        } finally { c.disconnect() }
    }

    companion object {
        private const val READ_TIMEOUT_MS = 180_000
        private const val RETRY_DELAY_MS = 3_000L
    }
}
