package com.changescope.analysis

import com.changescope.domain.Lang
import com.changescope.domain.ParsedModule
import com.changescope.domain.RouteDef

/** A request site found in source: file, 1-based line, HTTP method if known, and the path as normalised segments. */
data class CallSite(val file: String, val line: Int, val method: String?, val path: String)

data class RouteScan(val routes: List<RouteDef>, val calls: List<CallSite>)

/**
 * Framework routes and HTTP calls. Routes are found for FastAPI and Flask decorators and Express `router.get(...)`
 * registrations, with prefixes from `APIRouter(prefix=)`, `include_router(prefix=)`, `register_blueprint(url_prefix=)`
 * and `app.use('/prefix', router)`. Requests are `fetch`, `axios`, `api.get` style calls, `requests`/`httpx`, and test
 * clients such as supertest and FastAPI's TestClient. A request is matched to the routes whose path ends with the
 * request's path, because base URLs usually come from configuration that static analysis cannot read.
 */
object Routes {
    const val MAX_MATCHES = 3
    private const val SPAN_LIMIT = 200
    private const val ARG_LOOKAHEAD = 6
    private val VERBS = setOf("get", "post", "put", "patch", "delete", "head", "options")

    private val PY_DECORATOR = Regex("""^@\s*(\w+)\s*\.\s*(get|post|put|patch|delete|head|options|api_route|route|websocket)\s*\(""")
    private val PY_ROUTER = Regex("""^(\w+)\s*(?::[^=]+)?=\s*(?:fastapi\s*\.\s*)?(APIRouter|Blueprint|FastAPI|Flask)\s*\(""")
    private val PY_INCLUDE = Regex("""(\w+)\s*\.\s*(include_router|register_blueprint)\s*\(\s*([\w.]+)""")
    private val PY_CLIENT = Regex("""\b(\w+)\s*\.\s*(get|post|put|patch|delete|head|options|request|stream)\s*\(""")
    private val TS_ROUTER = Regex("""(?:const|let|var)\s+(\w+)\s*(?::[^=]+)?=\s*(?:express\s*\.\s*)?(Router|express)\s*\(""")
    private val TS_DEF = Regex("""(?<![\w$.])([A-Za-z_$][\w$]*)\s*\.\s*(get|post|put|patch|delete|all|options|head)\s*\(""")
    private val TS_USE = Regex("""(?<![\w$.])([A-Za-z_$][\w$]*)\s*\.\s*use\s*\(""")
    private val TS_CLIENT = Regex("""(?:\.\s*(get|post|put|patch|delete|head)|(?<![\w$.])(fetch|axios|ky|request|useFetch))\s*(?:<[^()]{0,120}>)?\s*\(""")
    private val METHOD_OPT = Regex("""method\s*:\s*['"](\w+)['"]""")
    private val PY_METHODS_OPT = Regex("""methods\s*=\s*\[\s*['"](\w+)['"]""")
    private val PREFIX_OPT = Regex("""(?:prefix|url_prefix)\s*=\s*""")
    private val IDENT = Regex("""[A-Za-z_$][\w$]*""")
    /** Cheap substring checks run before any regex: Android's regex engine is slow, and most lines hold no route or request. */
    private val TS_HINTS = listOf(".get", ".post", ".put", ".patch", ".delete", ".all", ".head", ".options", "fetch", "axios", "ky(", "request(")
    private val PY_HINTS = listOf(".get", ".post", ".put", ".patch", ".delete", ".head", ".options", ".request", ".stream")
    private fun hinted(line: String, hints: List<String>) = line.indexOf('(') >= 0 && hints.any { line.contains(it) }

    fun scan(modules: Map<String, ParsedModule>): RouteScan {
        val routes = mutableListOf<RouteDef>()
        val calls = mutableListOf<CallSite>()
        val mounts = mutableMapOf<Pair<String, String>, MutableList<Pair<String, Pair<String, String>?>>>()
        val ownPrefix = mutableMapOf<Pair<String, String>, String>()
        data class Raw(val file: String, val owner: String, val method: String, val path: String, val start: Int, val end: Int, val handler: String?)
        val raws = mutableListOf<Raw>()

        for ((file, m) in modules) {
            val routerVars = mutableSetOf<String>()
            val defSpans = mutableListOf<IntRange>()
            if (m.lang == Lang.PYTHON) {
                for ((i, ml) in m.masked.withIndex()) {
                    val t = ml.trim()
                    if (!t.contains("Router") && !t.contains("Blueprint") && !t.contains("FastAPI") && !t.contains("Flask")) continue
                    PY_ROUTER.find(t)?.let { r ->
                        routerVars += r.groupValues[1]
                        statementText(m, i)?.let { st -> prefixArg(st)?.let { ownPrefix[file to r.groupValues[1]] = it } }
                    }
                }
                for ((i, ml) in m.masked.withIndex()) {
                    val t = ml.trim()
                    if (!t.startsWith("@") && !t.contains("include_router") && !t.contains("register_blueprint")) continue
                    val dec = PY_DECORATOR.find(t)
                    if (dec != null) {
                        val verb = dec.groupValues[2]
                        val path = literalAfter(m, i, m.masked[i].indexOf('(')) ?: continue
                        val st = statementText(m, i).orEmpty()
                        val method = when (verb) {
                            "route", "api_route" -> PY_METHODS_OPT.find(st)?.groupValues?.get(1)?.uppercase() ?: if (verb == "route") "GET" else "ANY"
                            "websocket" -> "WS"
                            else -> verb.uppercase()
                        }
                        val handler = m.functions.filter { it.start > i + 1 && it.start <= i + 1 + ARG_LOOKAHEAD }.minByOrNull { it.start }
                        raws += Raw(file, dec.groupValues[1], method, path, i + 1, i + 1, handler?.id)
                        defSpans += i..i
                        continue
                    }
                    val joined = if (t.contains("include_router") || t.contains("register_blueprint")) {
                        val open = m.masked[i].indexOf('(')
                        if (open < 0) t else (i..closeLine(m, i, open)).joinToString(" ") { m.masked[it].trim() }
                    } else t
                    PY_INCLUDE.find(joined)?.let { inc ->
                        val target = inc.groupValues[3]
                        val st = statementText(m, i).orEmpty()
                        val prefix = prefixArg(st) ?: ""
                        mounts.getOrPut(file to inc.groupValues[1]) { mutableListOf() } += prefix to pyTarget(m, modules, target)
                    }
                }
                for ((i, ml) in m.masked.withIndex()) {
                    if (!hinted(ml, PY_HINTS) || ml.trimStart().startsWith("@")) continue
                    for (c in PY_CLIENT.findAll(ml)) {
                        val verb = c.groupValues[2]
                        val path = literalAfter(m, i, c.range.last) ?: continue
                        calls += CallSite(file, i + 1, if (verb in VERBS) verb.uppercase() else null, path)
                    }
                }
            } else if (m.lang == Lang.TYPESCRIPT) {
                for (ml in m.masked) if (ml.contains("Router") || ml.contains("express")) TS_ROUTER.findAll(ml).forEach { routerVars += it.groupValues[1] }
                fun isRouter(v: String) = v in routerVars || v == "app" || v == "router" || v.endsWith("Router") || v == "server"
                for ((i, ml) in m.masked.withIndex()) {
                    if (!hinted(ml, TS_HINTS) && !ml.contains(".use")) continue
                    for (d in TS_DEF.findAll(ml)) {
                        val recv = d.groupValues[1]
                        if (!isRouter(recv)) continue
                        val open = d.range.last
                        val path = literalAfter(m, i, open) ?: continue
                        val end = closeLine(m, i, open)
                        val verb = d.groupValues[2]
                        // A route's own lines are attributed to it, so the calls its inline handler makes are its edges.
                        raws += Raw(file, recv, if (verb == "all") "ANY" else verb.uppercase(), path, i + 1, end + 1, null)
                        defSpans += i..end
                    }
                    for (u in TS_USE.findAll(ml)) {
                        val recv = u.groupValues[1]
                        if (!isRouter(recv)) continue
                        val open = u.range.last
                        val end = closeLine(m, i, open)
                        val prefix = literalAfter(m, i, open) ?: ""
                        val args = (i..end).joinToString(" ") { m.masked[it] }.substringAfter("use").substringAfter('(')
                        for (id in IDENT.findAll(args).map { it.value }.distinct()) {
                            val target = tsTarget(m, modules, id) ?: continue
                            mounts.getOrPut(file to recv) { mutableListOf() } += prefix to target
                        }
                    }
                }
                val defStarts = defSpans.map { it.first }.toHashSet()
                for ((i, ml) in m.masked.withIndex()) {
                    if (i in defStarts || !hinted(ml, TS_HINTS)) continue
                    for (c in TS_CLIENT.findAll(ml)) {
                        val verb = c.groupValues[1].ifEmpty { null }
                        val open = c.range.last
                        val path = literalAfter(m, i, open) ?: continue
                        val method = verb?.uppercase() ?: (i..minOf(i + 4, m.lines.size - 1)).firstNotNullOfOrNull { METHOD_OPT.find(m.lines[it])?.groupValues?.get(1)?.uppercase() }
                        calls += CallSite(file, i + 1, method, path)
                    }
                }
            }
        }

        // Prefixes: a router mounted under a prefix by its parent; parents may themselves be mounted (resolved a few levels deep).
        val mountedUnder = mutableMapOf<Pair<String, String>, Pair<String, Pair<String, String>>>()
        for ((parent, list) in mounts) for ((prefix, target) in list) if (target != null) mountedUnder[target] = prefix to parent
        fun fullPrefix(key: Pair<String, String>, depth: Int = 0): String {
            if (depth > 4) return ""
            val up = mountedUnder[key]
            val parentPrefix = up?.let { fullPrefix(it.second, depth + 1) + it.first } ?: ""
            return parentPrefix + (ownPrefix[key] ?: "")
        }
        for (r in raws) {
            val full = normalize(fullPrefix(r.file to r.owner) + "/" + r.path) ?: continue
            val id = "route::${r.method} $full"
            routes += RouteDef(id, r.method, full, r.file, r.start, r.end, r.handler)
        }
        val normCalls = calls.mapNotNull { c -> normalize(c.path)?.let { c.copy(path = it) } }
            .filter { c -> c.path.split('/').any { it.isNotEmpty() && it != "*" } }
        return RouteScan(routes.distinctBy { it.id }, normCalls)
    }

    /** Matches a request path to routes: the request's segments must equal the route's last segments ("*" matches anything). */
    fun match(call: CallSite, routes: List<RouteDef>): List<RouteDef> {
        val cs = call.path.split('/').filter { it.isNotEmpty() }
        if (cs.isEmpty()) return emptyList()
        val scored = routes.mapNotNull { r ->
            if (call.method != null && r.method != "ANY" && r.method != call.method) return@mapNotNull null
            val rs = r.path.split('/').filter { it.isNotEmpty() }
            if (cs.size > rs.size) return@mapNotNull null
            val tail = rs.takeLast(cs.size)
            var score = 0
            for ((a, b) in cs.zip(tail)) {
                score += when {
                    a == b && a != "*" -> 3
                    a == "*" || b == "*" -> 1
                    else -> return@mapNotNull null
                }
            }
            if (score < 3) return@mapNotNull null
            r to score + if (cs.size == rs.size) 2 else 0
        }
        val best = scored.maxOfOrNull { it.second } ?: return emptyList()
        val top = scored.filter { it.second == best }.map { it.first }
        return if (top.size > MAX_MATCHES) emptyList() else top
    }

    /** Strips scheme, host and leading placeholders; parameters become "*". Returns null when the text is not a path. */
    fun normalize(raw: String): String? {
        var s = raw.trim()
        s = s.replace(Regex("""^https?://[^/]*"""), "")
        while (true) {
            val m = Regex("""^(\$\{[^}]*\}|\{[^}]*\})""").find(s) ?: break
            s = s.substring(m.value.length)
        }
        if (!s.startsWith("/")) return null
        s = s.substringBefore('?').substringBefore('#')
        if (s.any { it.isWhitespace() }) return null
        val segs = s.split('/').filter { it.isNotEmpty() }.map { seg ->
            if (seg.contains("\${") || seg.contains('{') || seg.startsWith(':') || seg.startsWith('<') || seg == "*") "*" else seg
        }
        return "/" + segs.joinToString("/")
    }

    // ---------------------------------------------------------------- helpers

    /** The first string literal after column [col] of line [i] (or on the next lines), read from the original source. */
    private fun literalAfter(m: ParsedModule, i: Int, col: Int): String? {
        var line = i
        var c = col + 1
        while (line < m.lines.size && line <= i + 2) {
            val text = m.lines[line]
            while (c < text.length && (text[c].isWhitespace() || (m.lang == Lang.PYTHON && text[c] in "fFrRbBuU" && c + 1 < text.length && text[c + 1] in "\"'fFrRbB"))) c++
            if (c >= text.length) { line++; c = 0; continue }
            val q = text[c]
            if (q != '"' && q != '\'' && q != '`') return null
            val sb = StringBuilder()
            var k = c + 1
            var depth = 0
            while (k < text.length) {
                val ch = text[k]
                if (ch == '\\') { k += 2; continue }
                if (q == '`' && ch == '$' && k + 1 < text.length && text[k + 1] == '{') depth++
                if (depth > 0 && ch == '}') depth--
                if (ch == q && depth == 0) return sb.toString()
                sb.append(ch); k++
            }
            return null
        }
        return null
    }

    private fun closeLine(m: ParsedModule, i: Int, open: Int): Int {
        var depth = 0
        var line = i
        var c = open
        while (line < m.masked.size && line < i + SPAN_LIMIT) {
            val t = m.masked[line]
            while (c < t.length) {
                when (t[c]) { '(' -> depth++; ')' -> { depth--; if (depth == 0) return line } }
                c++
            }
            line++; c = 0
        }
        return i
    }

    /** The text of a Python statement starting on line [i], joined across bracketed continuation lines. */
    private fun statementText(m: ParsedModule, i: Int): String? {
        val open = m.masked[i].indexOf('(')
        if (open < 0) return m.lines[i]
        val end = closeLine(m, i, open)
        return (i..end).joinToString(" ") { m.lines[it] }
    }

    private fun prefixArg(statement: String): String? {
        val at = PREFIX_OPT.find(statement) ?: return null
        val rest = statement.substring(at.range.last + 1).trimStart().trimStart('f', 'r')
        if (rest.isEmpty() || (rest[0] != '"' && rest[0] != '\'')) return null
        return rest.substring(1).substringBefore(rest[0])
    }

    /** Resolves `chat.router` or `chat_router` in a Python file to (file, router variable). */
    private fun pyTarget(m: ParsedModule, modules: Map<String, ParsedModule>, expr: String): Pair<String, String>? {
        val parts = expr.split('.')
        val b = m.imports.firstOrNull { it.local == parts[0] }
        if (b == null) return if (parts.size == 1) m.path to parts[0] else null
        val file = b.targetFile ?: return null
        if (parts.size >= 2) return file to parts[1]
        return if (b.name == null) null else file to b.name
    }

    /** Resolves an Express router identifier in a TS file to (file, router variable). */
    private fun tsTarget(m: ParsedModule, modules: Map<String, ParsedModule>, id: String): Pair<String, String>? {
        val b = m.imports.firstOrNull { it.local == id } ?: return null
        val file = b.targetFile ?: return null
        val target = modules[file] ?: return null
        val name = when (b.name) {
            null -> return null
            "default" -> target.defaultExport ?: Regex("""export\s+default\s+(\w+)""").find(target.masked.joinToString("\n"))?.groupValues?.get(1) ?: return null
            else -> b.name
        }
        return file to name
    }
}
