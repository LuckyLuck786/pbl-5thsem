package com.changescope.analysis

import com.changescope.domain.CodeGraph
import com.changescope.domain.CodeNode
import com.changescope.domain.Edge
import com.changescope.domain.EdgeType
import com.changescope.domain.FnDef
import com.changescope.domain.GraphStats
import com.changescope.domain.HttpCall
import com.changescope.domain.IMPACT_EDGES
import com.changescope.domain.ImportBinding
import com.changescope.domain.Lang
import com.changescope.domain.NodeKind
import com.changescope.domain.ParsedModule
import com.changescope.domain.Snapshot
import com.changescope.domain.Unresolved

/**
 * Graphify: turns a repository snapshot into a dependency graph. Every file becomes a module node, every named
 * function or method a function node, and calls, references and imports become typed edges (caller -> callee).
 * A synthetic repository node sits at the centre and connects to the detected entry points.
 */
object Graphify {
    const val TEST_LINK_DEPTH = 3
    private val PY_ENTRY = listOf("main.py", "app.py", "__main__.py", "manage.py", "asgi.py", "wsgi.py", "server.py", "run.py", "cli.py", "__init__.py")
    private val JVM_GO_ENTRY = listOf("main.go", "Main.java", "Application.java", "App.java", "Main.kt", "Application.kt", "App.kt", "MainActivity.kt", "MainActivity.java")
    private val TS_ENTRY = listOf("main.tsx", "main.ts", "index.tsx", "app.ts", "index.ts", "server.ts", "main.js", "index.js", "app.js", "server.js", "main.jsx", "index.jsx")
    private val PY_BUILTINS = setOf(
        "print", "len", "range", "str", "int", "float", "bool", "list", "dict", "set", "tuple", "sum", "min", "max", "abs", "round",
        "sorted", "reversed", "enumerate", "zip", "map", "filter", "any", "all", "isinstance", "issubclass", "hasattr", "getattr",
        "setattr", "super", "open", "iter", "next", "type", "id", "repr", "hash", "format", "vars", "dir", "callable", "object",
        "Exception", "ValueError", "KeyError", "TypeError", "RuntimeError", "NotImplementedError", "StopIteration", "AttributeError",
        "IndexError", "OSError", "IOError", "PermissionError", "FileNotFoundError", "TimeoutError", "AssertionError", "frozenset",
        "bytes", "bytearray", "SystemExit", "KeyboardInterrupt", "ConnectionError", "UnicodeDecodeError", "ZeroDivisionError", "divmod", "pow", "chr", "ord", "hex", "bin", "slice", "property", "staticmethod", "classmethod", "input", "exec", "eval"
    )
    private val KEYWORDS = setOf(
        "if", "elif", "while", "for", "return", "not", "and", "or", "in", "is", "with", "assert", "lambda", "yield", "raise", "def",
        "class", "await", "async", "except", "switch", "catch", "function", "typeof", "new", "else", "do", "try", "import", "export",
        "from", "case", "delete", "void", "instanceof", "super", "this", "self", "constructor", "let", "const", "var", "print",
        "when", "as", "fun", "val", "go", "defer", "func", "range", "select", "chan", "synchronized", "throw", "make", "len", "append", "cap", "panic"
    )

    private const val MIN_UNIQUE_NAME = 3
    /** Method names too generic to resolve by name alone (they collide with standard library and framework methods). */
    private val COMMON_METHODS = setOf(
        "get", "set", "add", "run", "load", "loads", "dump", "dumps", "save", "update", "delete", "remove", "close", "open", "read", "write", "send",
        "init", "start", "stop", "call", "apply", "map", "filter", "items", "keys", "values", "append", "extend", "pop", "copy", "format", "join",
        "split", "strip", "replace", "find", "push", "then", "catch", "finally", "json", "text", "next", "list", "create", "execute", "query",
        "parse", "render", "build", "handle", "process", "validate", "clear", "reset", "toString", "equals", "hashCode", "length", "size", "emit",
        "subscribe", "dispatch", "fetch", "post", "put", "patch", "use", "listen", "connect", "commit", "rollback", "flush", "encode", "decode", "sign", "unsign", "verify"
    )

    fun interface Progress { fun onFile(done: Int, total: Int, path: String) }

    fun isSupported(path: String) = path.endsWith(".py") || TsParser.isSupported(path) || JvmGoParser.isSupported(path)

    /**
     * Parsed files reused between snapshots of the same repository (consecutive commits change few files). Import
     * resolution depends on which files exist, so the cache is emptied whenever the set of paths changes, and for Java,
     * Kotlin and Go (package-wide name lookups) whenever any file in those languages changes.
     */
    class ParseCache {
        private var pathsKey = 0
        private var jvmKey = 0
        private val entries = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, ParsedModule>>()

        internal fun prepare(snapshot: Snapshot) {
            val pk = snapshot.files.keys.sorted().hashCode()
            val jk = snapshot.files.filterKeys { JvmGoParser.isSupported(it) }.entries.sortedBy { it.key }.map { it.key to it.value.hashCode() }.hashCode()
            if (pk != pathsKey || jk != jvmKey) { entries.clear(); pathsKey = pk; jvmKey = jk }
        }

        // Hash and length together identify a file's text.
        private fun key(text: String) = (text.hashCode().toLong() shl 32) or text.length.toLong()
        internal fun get(path: String, text: String): ParsedModule? = entries[path]?.takeIf { it.first == key(text) }?.second
        internal fun put(path: String, text: String, m: ParsedModule) { entries[path] = key(text) to m }
    }

    fun parseAll(snapshot: Snapshot, progress: Progress? = null, cache: ParseCache? = null): Map<String, ParsedModule> {
        cache?.prepare(snapshot)
        val paths = snapshot.files.keys
        val exists: (String) -> Boolean = { it in paths }
        val sorted = snapshot.files.keys.sorted()
        val done = java.util.concurrent.atomic.AtomicInteger()
        val index = if (sorted.any { JvmGoParser.isSupported(it) }) PackageIndex(snapshot.files, snapshot.extras) else null
        // Files are independent, so they are parsed on all cores; results keep the sorted order.
        val parsed = sorted.parallelStream().map { path ->
            val text = snapshot.files.getValue(path)
            val m = cache?.get(path, text) ?: when {
                path.endsWith(".py") -> PythonParser.parse(path, text, exists)
                JvmGoParser.isSupported(path) -> JvmGoParser.parse(path, text, index!!)
                else -> TsParser.parse(path, text, exists)
            }.also { cache?.put(path, text, it) }
            progress?.onFile(done.incrementAndGet(), sorted.size, path)
            m
        }.collect(java.util.stream.Collectors.toList())
        return sorted.zip(parsed).toMap()
    }

    fun moduleId(path: String) = "$path::<module>"
    const val REPO_ID = "<repo>"

    fun build(repoName: String, snapshot: Snapshot, cache: ParseCache? = null, progress: Progress? = null): CodeGraph {
        val modules = parseAll(snapshot, progress, cache)
        val fnByFile: Map<String, Map<String, FnDef>> = modules.mapValues { (_, m) -> m.functions.associateBy { it.qualName } }
            .let { byFile ->
                // A Go package is a directory: every file sees the others' functions, so lookups use the whole package.
                val goDirs = modules.values.filter { it.lang == Lang.GO && !it.isTest }.groupBy { it.path.substringBeforeLast('/', "") }
                    .mapValues { (_, ms) -> ms.flatMap { it.functions }.associateBy { it.qualName } }
                byFile.mapValues { (p, fns) -> if (modules.getValue(p).lang == Lang.GO) (goDirs[p.substringBeforeLast('/', "")].orEmpty() + fns) else fns }
            }
        // Methods whose name appears once in the repository's application code: `obj.name()` can only mean that method.
        val uniqueMethods: Map<String, String> = modules.values.filter { !it.isTest }.flatMap { m -> m.functions.filter { it.qualName.contains('.') } }
            .groupBy { it.qualName.substringAfterLast('.') }.filter { (n, fs) -> fs.size == 1 && n.length > MIN_UNIQUE_NAME && n !in COMMON_METHODS }
            .mapValues { it.value.single().id }
        val nodes = linkedMapOf<String, CodeNode>()
        val edges = linkedSetOf<Edge>()
        val unresolved = mutableListOf<Unresolved>()
        val entries = detectEntries(modules)
        val scan = Routes.scan(modules)
        val routesByFile = scan.routes.groupBy { it.file }

        nodes[REPO_ID] = CodeNode(REPO_ID, NodeKind.REPO, repoName.substringAfter('/'), null)
        for ((path, m) in modules) {
            val kind = if (moduleId(path) in entries) NodeKind.ENTRY else NodeKind.MODULE
            nodes[moduleId(path)] = CodeNode(moduleId(path), kind, path.substringAfterLast('/'), path, 1, m.lines.size, m.lang)
            val testIds = m.tests.map { it.id }.toSet()
            for (f in m.functions) {
                val fk = if (f.id in testIds) NodeKind.TEST else NodeKind.FUNCTION
                nodes[f.id] = CodeNode(f.id, fk, f.qualName, path, f.start, f.end, m.lang)
                edges += Edge(moduleId(path), f.id, EdgeType.CONTAINS)
            }
            for (t in m.tests) if (t.id !in nodes) nodes[t.id] = CodeNode(t.id, NodeKind.TEST, t.name, path, t.start, t.end, m.lang)
            for (imp in m.imports) if (imp.targetFile != null && imp.targetFile != path && imp.spec != JvmGoParser.SAME_PACKAGE) edges += Edge(moduleId(path), moduleId(imp.targetFile), EdgeType.IMPORT)
            for (r in routesByFile[path].orEmpty()) {
                nodes[r.id] = CodeNode(r.id, NodeKind.ROUTE, "${r.method} ${r.path}", path, r.start, r.end, m.lang)
                edges += Edge(moduleId(path), r.id, EdgeType.CONTAINS)
                r.handler?.let { edges += Edge(r.id, it, EdgeType.HTTP) }
            }
        }
        entries.forEach { edges += Edge(REPO_ID, it, EdgeType.CONTAINS) }

        // Calls and references, attributed to the innermost function containing each line, else to the module.
        // Each module is linked independently on all cores, then merged in module order so the graph is deterministic.
        val perModule = modules.entries.toList().parallelStream().map { (path, m) ->
            val edges = linkedSetOf<Edge>()
            val unresolved = mutableListOf<Unresolved>()
            val owners = ownerByLine(m, routesByFile[path].orEmpty())
            val imports = m.imports.associateBy { it.local }
            val localFns = fnByFile.getValue(path)
            val fnById = m.functions.associateBy { it.id }
            for ((idx, line) in m.masked.withIndex()) {
                if (line.isBlank()) continue
                val owner = owners[idx + 1] ?: moduleId(path)
                val ownerFn = fnById[owner]
                val isDefLine = ownerFn != null && ownerFn.start == idx + 1
                for (use in Tokens.scan(line, m.lang == Lang.TYPESCRIPT)) {
                    when (use.kind) {
                        NameUse.Kind.CALL -> {
                            if (isDefLine && m.lang == Lang.PYTHON) continue
                            resolveCall(use.expr, path, m, imports, localFns, fnByFile, modules, ownerFn, uniqueMethods)?.let { (dst, note) ->
                                if (dst != null) { if (dst != owner) edges += Edge(owner, dst, EdgeType.CALL) }
                                else if (note != null) unresolved += Unresolved(owner, use.expr, note)
                            }
                        }
                        NameUse.Kind.JSX -> resolveCall(use.expr, path, m, imports, localFns, fnByFile, modules, ownerFn, uniqueMethods)?.first?.let { dst ->
                            if (dst != owner) edges += Edge(owner, dst, EdgeType.CALL)
                        }
                        // Plain identifiers that name a function or an imported value: references (handlers, routers, callbacks).
                        NameUse.Kind.REF -> {
                            val name = use.expr
                            if (name in KEYWORDS) continue
                            val target = localFns[name]?.id ?: imports[name]?.let { importTarget(it, fnByFile, modules) } ?: continue
                            if (target != owner && target != moduleId(path) && !(isDefLine && target == ownerFn?.id)) edges += Edge(owner, target, EdgeType.REFERENCE)
                        }
                    }
                }
            }
            edges to unresolved
        }.collect(java.util.stream.Collectors.toList())
        for ((e, u) in perModule) { edges += e; unresolved += u }
        edges += frameworkRegistrations(modules)
        // Requests to routes: the sending code depends on the route, so a change behind the route reaches it.
        val owners = scan.calls.map { it.file }.distinct().associateWith { p -> ownerByLine(modules.getValue(p), routesByFile[p].orEmpty()) }
        val httpCalls = scan.calls.map { c ->
            val owner = owners[c.file]?.get(c.line) ?: moduleId(c.file)
            val matched = Routes.match(c, scan.routes).map { it.id }
            matched.forEach { if (it != owner) edges += Edge(owner, it, EdgeType.HTTP) }
            HttpCall(owner, c.file, c.line, c.method, c.path, matched)
        }
        // Calls into a module node are references to that module's value, not calls.
        val finalEdges = edges.map { e ->
            if (e.type == EdgeType.CALL && nodes[e.dst]?.kind.let { it == NodeKind.MODULE || it == NodeKind.ENTRY }) e.copy(type = EdgeType.REFERENCE) else e
        }.distinct()

        val tests = modules.values.flatMap { it.tests }
        val graphNoLinks = CodeGraph(repoName, snapshot.sha, nodes, finalEdges, unresolved.distinct(), entries, modules, tests, emptyMap(),
            GraphStats(0, 0, 0, 0, 0, 0, 0, 0), scan.routes, httpCalls)
        val links = linkTests(graphNoLinks, modules, fnByFile)
        val testEdges = links.flatMap { (t, targets) -> targets.filter { nodes[it]?.kind == NodeKind.FUNCTION }.map { Edge(t, it, EdgeType.CALL) } }
        val all = (finalEdges + testEdges).distinct()
        val stats = GraphStats(
            files = modules.size,
            modules = modules.size,
            functions = nodes.values.count { it.kind == NodeKind.FUNCTION },
            tests = tests.size,
            edges = all.size,
            calls = all.count { it.type == EdgeType.CALL },
            unresolved = unresolved.distinct().size,
            skippedFiles = snapshot.skipped
        )
        return graphNoLinks.copy(edges = all, testLinks = links, stats = stats)
    }

    private val PY_REGISTER = Regex("""^@\s*[\w.]*\b(middleware|on_event|exception_handler|listener|task|shared_task|before_request|after_request|errorhandler|teardown_request|teardown_appcontext|websocket|event|command|callback|validator|field_validator|model_validator|root_validator|receiver|hookimpl|lru_cache|cache)\b""")
    private val PY_PROPERTY = Regex("""^@\s*(?:functools\.)?(?:property|cached_property|[\w.]+\.setter)\b""")

    /**
     * Python functions a framework calls (middleware, event handlers, tasks, validators) get a REFERENCE from their module,
     * and properties get a REFERENCE from code that reads `.name`, when that property name is unique in the repository.
     */
    private fun frameworkRegistrations(modules: Map<String, ParsedModule>): List<Edge> {
        val out = mutableListOf<Edge>()
        val props = mutableMapOf<String, MutableList<String>>()
        for (m in modules.values) {
            if (m.lang != Lang.PYTHON) continue
            for (f in m.functions) {
                var l = f.start - 2
                while (l >= 0 && m.masked[l].trimStart().startsWith("@")) {
                    val t = m.masked[l].trim()
                    if (PY_REGISTER.containsMatchIn(t)) out += Edge(moduleId(m.path), f.id, EdgeType.REFERENCE)
                    if (PY_PROPERTY.containsMatchIn(t)) props.getOrPut(f.qualName.substringAfterLast('.')) { mutableListOf() } += f.id
                    l--
                }
            }
        }
        val unique = props.filterValues { it.size == 1 }.mapValues { it.value.single() }
        if (unique.isEmpty()) return out
        for (m in modules.values) {
            if (m.lang != Lang.PYTHON) continue
            val owners = ownerByLine(m)
            for ((i, line) in m.masked.withIndex()) {
                if (line.indexOf('.') < 0) continue
                for ((name, fn) in unique) {
                    val at = line.indexOf(".$name")
                    if (at < 0) continue
                    val after = at + name.length + 1
                    if (after < line.length && (line[after].isLetterOrDigit() || line[after] == '_')) continue
                    val owner = owners[i + 1] ?: moduleId(m.path)
                    if (owner != fn) out += Edge(owner, fn, EdgeType.REFERENCE)
                }
            }
        }
        return out
    }

    /** Maps each line to the innermost function containing it, else to the route registration spanning it. */
    private fun ownerByLine(m: ParsedModule, routes: List<com.changescope.domain.RouteDef> = emptyList()): Map<Int, String> {
        val out = HashMap<Int, String>()
        for (r in routes) if (r.handler == null) for (l in r.start..r.end) out[l] = r.id
        for (f in m.functions.sortedBy { it.end - it.start }.reversed()) for (l in f.start..f.end) out[l] = f.id
        return out
    }

    private fun importTarget(b: ImportBinding, fnByFile: Map<String, Map<String, FnDef>>, modules: Map<String, ParsedModule>): String? {
        val file = b.targetFile ?: return null
        if (b.name == null) return moduleId(file)
        val fns = fnByFile[file] ?: return moduleId(file)
        val name = if (b.name == "default") modules[file]?.defaultExport ?: return moduleId(file) else b.name
        return fns[name]?.id ?: fns.values.firstOrNull { it.qualName.substringBefore('.') == name && !it.qualName.contains('.') }?.id
            ?: moduleId(file)
    }

    /** Returns (target id or null, note for an unresolved call or null to ignore the call). */
    private fun resolveCall(
        expr: String, path: String, m: ParsedModule, imports: Map<String, ImportBinding>, localFns: Map<String, FnDef>,
        fnByFile: Map<String, Map<String, FnDef>>, modules: Map<String, ParsedModule>, ownerFn: FnDef?,
        uniqueMethods: Map<String, String> = emptyMap()
    ): Pair<String?, String?>? {
        val parts = expr.split('.')
        val name = parts.last()
        if (parts.size == 1) {
            if (name in KEYWORDS) return null
            localFns[name]?.let { return it.id to null }
            if (m.lang == Lang.JAVA || m.lang == Lang.KOTLIN) {
                // Unqualified calls inside a class reach the class's own methods (and its enclosing classes').
                var cls = ownerFn?.qualName?.substringBeforeLast('.', "") ?: ""
                while (cls.isNotEmpty()) {
                    localFns["$cls.$name"]?.let { return it.id to null }
                    cls = cls.substringBeforeLast('.', "")
                }
            }
            localFns["$name.__init__"]?.let { return it.id to null }
            localFns["$name.constructor"]?.let { return it.id to null }
            imports[name]?.let { b ->
                if (b.targetFile == null) return null
                val t = importTarget(b, fnByFile, modules)
                val init = b.name?.let { fnByFile[b.targetFile]?.get("$it.__init__") }
                return (init?.id ?: t) to null
            }
            if (m.lang == Lang.PYTHON) {
                if (name in PY_BUILTINS || name in m.declared || m.moduleNames.values.any { name in it }) return null
                return null to "no definition found in this revision"
            }
            return null
        }
        val head = parts.first()
        if ((head == "self" || head == "this" || head == "cls") && parts.size == 2) {
            val cls = ownerFn?.qualName?.substringBeforeLast('.', "") ?: ""
            if (cls.isNotEmpty()) localFns["$cls.$name"]?.let { return it.id to null }
            return null
        }
        if (parts.size == 2) {
            localFns["$head.$name"]?.let { return it.id to null }
            imports[head]?.let { b ->
                val file = b.targetFile ?: return null
                val fns = fnByFile[file] ?: return null
                if (b.name == null) {
                    fns[name]?.let { return it.id to null }
                    fns["$name.__init__"]?.let { return it.id to null }
                    return null to "'$name' not found in ${file.substringAfterLast('/')}"
                }
                val objName = if (b.name == "default") modules[file]?.defaultExport ?: b.name else b.name
                fns["$objName.$name"]?.let { return it.id to null }
            }
            // A method on an unknown object (a variable, a parameter): only a name unique in the repository is trusted.
            if (head !in imports) uniqueMethods[name]?.let { return it to null }
        }
        return null
    }

    /** Entry points: per top-level directory, the best-ranked entry file; falls back to the most-importing modules. */
    fun detectEntries(modules: Map<String, ParsedModule>): List<String> {
        val byGroup = modules.keys.filter { !(modules.getValue(it).isTest) }.groupBy { if (it.contains('/')) it.substringBefore('/') else "" }
        val entries = mutableListOf<String>()
        for ((_, files) in byGroup.toSortedMap()) {
            val best = files.mapNotNull { f ->
                val name = f.substringAfterLast('/')
                val rank = (PY_ENTRY.indexOf(name).takeIf { it >= 0 } ?: TS_ENTRY.indexOf(name).takeIf { it >= 0 }
                    ?: JVM_GO_ENTRY.indexOf(name).takeIf { it >= 0 }) ?: return@mapNotNull null
                Triple(f, rank, f.count { it == '/' })
            }.minWithOrNull(compareBy({ it.third }, { it.second }, { it.first }))
            if (best != null) entries += moduleId(best.first)
        }
        if (entries.isEmpty()) {
            entries += modules.values.filter { !it.isTest }.sortedByDescending { it.imports.count { i -> i.targetFile != null } }
                .take(3).map { moduleId(it.path) }
        }
        return entries
    }

    /** Static test links: everything reachable by CALL/REFERENCE edges from a test's lines within a few hops. */
    private fun linkTests(g: CodeGraph, modules: Map<String, ParsedModule>, fnByFile: Map<String, Map<String, FnDef>>): Map<String, Set<String>> {
        val out = mutableMapOf<String, Set<String>>()
        val byOwner = g.edges.filter { it.type in IMPACT_EDGES }.groupBy { it.src }
        val callsByFile = g.httpCalls.groupBy { it.file }
        for (t in g.tests) {
            val m = modules[t.file] ?: continue
            val startSet = mutableSetOf<String>()
            // Direct targets: edges from the test function itself (Python) or from the module lines it spans (TS blocks).
            byOwner[t.id]?.forEach { startSet += it.dst }
            callsByFile[t.file].orEmpty().filter { it.line in t.start..t.end }.forEach { startSet += it.routes }
            if (m.lang == Lang.TYPESCRIPT) {
                val imports = m.imports.associateBy { it.local }
                for (l in t.start..t.end) {
                    val line = m.masked.getOrNull(l - 1) ?: continue
                    for (use in Tokens.scan(line, false)) {
                        if (use.kind != NameUse.Kind.CALL) continue
                        val parts = use.expr.split('.')
                        val b = imports[parts.first()] ?: continue
                        val file = b.targetFile ?: continue
                        val target = if (parts.size == 2 && b.name == null) "$file::${parts[1]}" else importTarget(b, fnByFile, modules)
                        if (target != null && target in g.nodes) startSet += target
                    }
                }
            }
            val seen = startSet.toMutableSet()
            var frontier = startSet.toList()
            repeat(TEST_LINK_DEPTH - 1) {
                frontier = frontier.flatMap { n -> byOwner[n].orEmpty().map { it.dst } }.filter { seen.add(it) }
            }
            out[t.id] = seen.filter { g.nodes[it]?.kind.let { k -> k == NodeKind.FUNCTION || k == NodeKind.MODULE || k == NodeKind.ROUTE } }.toSet()
        }
        return out
    }
}
