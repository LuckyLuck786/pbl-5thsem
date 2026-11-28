package com.changescope

import com.changescope.analysis.Graphify
import com.changescope.analysis.Impact
import com.changescope.analysis.PythonParser
import com.changescope.analysis.RadialLayout
import com.changescope.analysis.Report
import com.changescope.analysis.SourceMask
import com.changescope.analysis.TsParser
import com.changescope.data.RepoUrl
import com.changescope.data.SnapshotReader
import com.changescope.domain.ChangeKind
import com.changescope.domain.CoverageState
import com.changescope.domain.DeltaError
import com.changescope.domain.EdgeType
import com.changescope.domain.Method
import com.changescope.domain.NodeKind
import com.changescope.domain.Snapshot
import com.changescope.research.HistoryStudy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class DeltaEngineTest {
    private val shop = DemoFixtures.approved[0]
    private fun snap(hash: String) = Snapshot(hash, shop.commit(hash).files)
    private fun graph(hash: String) = Graphify.build("demo/shop", snap(hash))

    /** A small mixed-language repository: a FastAPI-style service, an Express-style backend and a React frontend. */
    private val mixed = mapOf(
        "api/app/main.py" to """
from fastapi import FastAPI
from .routers import chat
from .core.config import get_settings

app = FastAPI()
app.include_router(chat.router)

@app.get("/health")
def health():
    return {"ok": get_settings().name}
""".trimIndent(),
        "api/app/core/config.py" to """
class Settings:
    def __init__(self):
        self.name = "x"

    def describe(self):
        return self.name.upper()


def get_settings():
    return Settings()
""".trimIndent(),
        "api/app/routers/chat.py" to """
from ..core.config import get_settings
from ..core import llm

router = object()


async def send(text):
    s = get_settings()
    if s:
        return await llm.complete(text)
    return print_pdf(text)
""".trimIndent(),
        "api/app/core/llm.py" to """
async def complete(text):
    return _clean(text)


def _clean(text):
    # strip(not a call)
    return "".join(text.split())
""".trimIndent(),
        "api/tests/test_chat.py" to """
from app.routers.chat import send

def test_send_returns_text():
    assert send("hi")
""".trimIndent(),
        "web/src/app.ts" to """
import express from 'express';
import { authRouter } from './modules/auth/auth.router';

export function createApp() {
  const app = express();
  app.use('/auth', authRouter);
  return app;
}
""".trimIndent(),
        "web/src/modules/auth/auth.router.ts" to """
import { Router } from 'express';
import * as authService from './auth.service';

export const authRouter = Router();

const wrap = (fn: (req: any) => Promise<void>) => (req: any, res: any) => { fn(req).catch(res.next); };

authRouter.post('/login', wrap(async (req) => {
  await authService.login(req.body); // a "comment" with login(
}));
""".trimIndent(),
        "web/src/modules/auth/auth.service.ts" to """
import { queryOne } from '../../db/pool';

export async function login(input: { email: string }): Promise<{ ok: true }> {
  const row = await queryOne(`SELECT * FROM users WHERE email = ${'$'}{input.email}`);
  return { ok: !!row && /a+b/.test(input.email) } as any;
}

export class TokenStore {
  private cache = new Map<string, string>();
  save(key: string): void { this.cache.set(key, key); }
  clear = () => { this.cache.clear(); };
}
""".trimIndent(),
        "web/src/db/pool.ts" to """
export const queryOne = async (sql: string) => {
  return sql.length > 0 ? { id: 1 } : null;
};
""".trimIndent(),
        "web/tests/auth.test.ts" to """
import { login } from '../src/modules/auth/auth.service';

describe('auth', () => {
  it('logs a user in', async () => {
    expect(await login({ email: 'a@b.c' })).toBeTruthy();
  });
});
""".trimIndent(),
        "ui/src/main.tsx" to """
import App from './App';
import { createRoot } from 'react-dom/client';

createRoot(document.getElementById('root')!).render(<App />);
""".trimIndent(),
        "ui/src/App.tsx" to """
import { useCallback } from 'react';
import { Card } from '@/components/Card';

export default function App() {
  const onClick = useCallback(() => {}, []);
  return <Card title="Don't panic" onClick={onClick} />;
}
""".trimIndent(),
        "ui/src/components/Card.tsx" to """
export const Card = ({ title }: { title: string }) => (
  <div className="card">{title}</div>
);

export const api = {
  async get(path: string) { return fetch(path); },
  post: (path: string) => fetch(path),
};
""".trimIndent()
    )
    private val mixedGraph by lazy { Graphify.build("acme/mixed", Snapshot("t", mixed)) }

    // ------------------------------------------------------------------ masking and parsing

    @Test fun pythonMaskKeepsLinesAndBlanksStringsAndComments() {
        val src = "a = \"call(x)\"  # f(y)\nb = '''\nz(1)\n'''\nc()"
        val m = SourceMask.python(src)
        assertEquals(src.length, m.length)
        assertEquals(src.count { it == '\n' }, m.count { it == '\n' })
        assertFalse(m.contains("call(") || m.contains("f(y)") || m.contains("z(1)"))
        assertTrue(m.contains("c()"))
    }

    @Test fun typescriptMaskHandlesTemplatesRegexAndJsxApostrophes() {
        val src = "const q = `a ${'$'}{f(x)} b(c)`;\nconst r = /x(y)/g.test(s);\n// g(1)\nconst t = 'it''s';\nh();"
        val m = SourceMask.typescript(src)
        assertEquals(src.length, m.length)
        assertTrue("template expression kept", m.contains("f(x)"))
        assertFalse(m.contains("b(c)") || m.contains("x(y)") || m.contains("g(1)"))
        assertTrue(m.contains("h();"))
    }

    @Test fun pythonParserFindsNestedAsyncAndClassFunctions() {
        val m = PythonParser.parse("a/b.py", "import os\n\nclass K:\n    def m(self):\n        def inner():\n            pass\n        return inner\n\n@dec\nasync def f(\n    x,\n):\n    return x\n", { false })
        assertEquals(listOf("K.m", "K.m.inner", "f"), m.functions.map { it.qualName })
        assertEquals(10, m.functions.first { it.qualName == "f" }.start)
        assertEquals(13, m.functions.first { it.qualName == "f" }.end)
    }

    @Test fun pythonRelativeAndAbsoluteImportsResolve() {
        val paths = setOf("svc/app/core/llm.py", "svc/app/core/__init__.py", "svc/app/routers/chat.py")
        assertEquals("svc/app/core/llm.py", PythonParser.resolveModule("svc/app/routers/chat.py", 2, "core.llm", paths::contains))
        assertEquals("svc/app/core/llm.py", PythonParser.resolveModule("svc/app/routers/chat.py", 0, "app.core.llm", paths::contains))
        assertNull(PythonParser.resolveModule("svc/app/routers/chat.py", 0, "fastapi", paths::contains))
    }

    @Test fun typescriptParserFindsEveryFunctionForm() {
        val m = mixedGraph.modules.getValue("web/src/modules/auth/auth.service.ts")
        assertEquals(setOf("login", "TokenStore.save", "TokenStore.clear"), m.functions.map { it.qualName }.toSet())
        val card = mixedGraph.modules.getValue("ui/src/components/Card.tsx")
        assertEquals(setOf("Card", "api.get", "api.post"), card.functions.map { it.qualName }.toSet())
        assertEquals("App", mixedGraph.modules.getValue("ui/src/App.tsx").defaultExport)
    }

    @Test fun typescriptImportsResolveRelativeAliasAndExtensions() {
        val paths = setOf("ui/src/components/Card.tsx", "ui/src/lib/index.ts", "web/src/x.ts")
        assertEquals("ui/src/components/Card.tsx", TsParser.resolveSpec("ui/src/App.tsx", "@/components/Card", paths::contains))
        assertEquals("ui/src/lib/index.ts", TsParser.resolveSpec("ui/src/App.tsx", "./lib", paths::contains))
        assertEquals("web/src/x.ts", TsParser.resolveSpec("web/src/a/b.ts", "../x.js", paths::contains))
        assertNull(TsParser.resolveSpec("ui/src/App.tsx", "react", paths::contains))
    }

    // ------------------------------------------------------------------ graph

    @Test fun graphifyDetectsOneEntryPerService() {
        assertEquals(listOf("api/app/main.py", "ui/src/main.tsx", "web/src/app.ts").map { Graphify.moduleId(it) }, mixedGraph.entries)
        assertEquals(NodeKind.REPO, mixedGraph.nodes.getValue(Graphify.REPO_ID).kind)
        assertTrue(mixedGraph.edges.any { it.src == Graphify.REPO_ID && it.dst == Graphify.moduleId("web/src/app.ts") })
    }

    @Test fun graphifyLinksCallsAcrossFilesAndLanguages() {
        val e = mixedGraph.edges.filter { it.type == EdgeType.CALL }.map { it.src.substringAfterLast('/') to it.dst.substringAfterLast('/') }.toSet()
        // The router file's module-level lines belong to its route registrations, so the call is the route's.
        assertTrue("namespace import call", mixedGraph.edges.any { it.dst.endsWith("auth.service.ts::login") && mixedGraph.nodes[it.src]?.file == "web/src/modules/auth/auth.router.ts" })
        assertTrue("python relative module call", ("chat.py::send" to "llm.py::complete") in e)
        assertTrue("python constructor", ("config.py::get_settings" to "config.py::Settings.__init__") in e)
        assertTrue("JSX component usage", ("main.tsx::<module>" to "App.tsx::App") in e)
        assertTrue("alias import + JSX", ("App.tsx::App" to "Card.tsx::Card") in e)
        assertTrue("arrow const call", ("auth.service.ts::login" to "pool.ts::queryOne") in e)
        assertFalse("calls in comments are ignored", e.any { it.first == "auth.router.ts::wrap" && it.second.endsWith("login") })
    }

    @Test fun graphifyRecordsReferencesAndUnresolvedCalls() {
        assertTrue(mixedGraph.edges.any { it.src == Graphify.moduleId("web/src/app.ts").replace("<module>", "createApp") && it.dst == Graphify.moduleId("web/src/modules/auth/auth.router.ts") && it.type == EdgeType.REFERENCE })
        assertEquals(listOf("print_pdf"), mixedGraph.unresolved.map { it.call })
    }

    @Test fun graphifyLinksTestsStatically() {
        val py = mixedGraph.testLinks.getValue("api/tests/test_chat.py::test_send_returns_text")
        assertTrue(py.contains("api/app/routers/chat.py::send"))
        assertTrue("transitive within depth", py.contains("api/app/core/llm.py::complete"))
        val ts = mixedGraph.testLinks.getValue("web/tests/auth.test.ts::logs a user in")
        assertTrue(ts.contains("web/src/modules/auth/auth.service.ts::login"))
    }

    @Test fun radialLayoutPlacesEveryNodeOnIncreasingRings() {
        val l = RadialLayout.layout(mixedGraph)
        assertEquals(mixedGraph.nodes.count { it.value.kind != NodeKind.TEST }, l.nodes.size)
        val c = l.nodes.getValue(Graphify.REPO_ID)
        assertEquals(0f, c.x, 0.01f); assertEquals(0f, c.y, 0.01f)
        assertEquals(setOf(1), mixedGraph.entries.map { l.nodes.getValue(it).depth }.toSet())
        assertTrue(l.ringRadii.zipWithNext().all { (a, b) -> b > a })
        assertEquals(l.nodes.size - 1, l.parent.size)
    }

    // ------------------------------------------------------------------ impact

    @Test fun modifiedFunctionAndModuleConstantPropagateToCallers() {
        val r = Impact.analyze(graph("a1b2c3d"), graph("b7e4f10"), Method.COMBINED)
        assertEquals(ChangeKind.MODIFIED, r.changes.single { it.id == "shop/pricing.py::tax" }.kind)
        val mod = r.changes.single { it.kind == ChangeKind.MODULE }
        assertEquals(Graphify.moduleId("shop/config.py"), mod.id)
        assertTrue(mod.names.contains("TAX_RATE"))
        assertEquals(1, r.dist["shop/pricing.py::total"])
        assertEquals(2, r.dist["shop/orders.py::checkout"])
        assertEquals("shop/pricing.py::tax", r.parent["shop/pricing.py::total"])
    }

    @Test fun deletedAndAddedFunctionsAreReported() {
        val r = Impact.analyze(graph("b7e4f10"), graph("c93d5e2"), Method.COMBINED)
        assertEquals(ChangeKind.DELETED, r.changes.single { it.id.endsWith("::legacy_discount") }.kind)
        assertEquals(ChangeKind.ADDED, r.changes.single { it.id.endsWith("::apply_coupon") }.kind)
        assertEquals("legacy_discount", r.deleted.single().qualName)
    }

    @Test fun renameIsDetected() {
        val r = Impact.analyze(graph("d4e5f60"), graph("e5f6a71"), Method.COMBINED)
        assertEquals("shop/stock.py", r.renames["shop/inventory.py"])
        assertEquals(ChangeKind.MODIFIED, r.changes.single { it.id == "shop/stock.py::check_stock" }.kind)
        assertTrue(r.fileChanges.any { it.kind == ChangeKind.RENAMED && it.oldPath == "shop/inventory.py" })
    }

    @Test fun rankingIsDeterministicAndLabelsMissingLinks() {
        val target = mixed.toMutableMap()
        target["web/src/db/pool.ts"] = target.getValue("web/src/db/pool.ts").replace("sql.length > 0", "sql.length > 1")
        val base = mixedGraph
        val tg = Graphify.build("acme/mixed", Snapshot("t2", target))
        val a = Impact.analyze(base, tg, Method.COMBINED)
        val b = Impact.analyze(base, tg, Method.COMBINED)
        assertEquals(a.ranking.map { it.test.id to it.score }, b.ranking.map { it.test.id to it.score })
        assertTrue(a.changedIds.contains("web/src/db/pool.ts::queryOne"))
        assertEquals("web/tests/auth.test.ts::logs a user in", a.ranking.first().test.id)
        assertEquals(CoverageState.STATIC, a.ranking.first().coverage)
        assertTrue(a.ranking.first().path.first() == "web/src/db/pool.ts::queryOne")
    }

    @Test fun reportRunCommandsTargetBothRunners() {
        val target = mixed + ("api/app/core/llm.py" to mixed.getValue("api/app/core/llm.py").replace("_clean(text)", "_clean(text.strip())"))
        val r = Impact.analyze(mixedGraph, Graphify.build("acme/mixed", Snapshot("t3", target)), Method.COMBINED)
        val cmd = Report.runCommands(r, 5)
        assertTrue(cmd, cmd.contains("pytest \"api/tests/test_chat.py::test_send_returns_text\""))
        assertTrue(cmd, cmd.contains("npx vitest run \"web/tests/auth.test.ts\""))
    }

    // ------------------------------------------------------------------ input validation and snapshot reading

    @Test fun repoUrlAcceptsCommonFormsAndRejectsOthers() {
        fun ok(s: String) = (RepoUrl.parse(s) as RepoUrl.Result.Ok).ref.fullName
        assertEquals("LuckyLuck786/lms-ai-platform", ok("https://github.com/LuckyLuck786/lms-ai-platform.git"))
        assertEquals("a/b", ok("a/b"))
        assertEquals("a/b", ok("github.com/a/b/tree/main/src"))
        assertTrue(RepoUrl.parse("https://gitlab.com/a/b") is RepoUrl.Result.Error)
        assertTrue(RepoUrl.parse("git@github.com:a/b.git") is RepoUrl.Result.Error)
        assertTrue(RepoUrl.parse("a/b;rm -rf") is RepoUrl.Result.Error)
        assertTrue(RepoUrl.parse("") is RepoUrl.Result.Error)
    }

    @Test fun snapshotReaderStripsPrefixAndSkipsVendoredAndOversizedFiles() {
        val bytes = ByteArrayOutputStream().also { out ->
            ZipOutputStream(out).use { z ->
                fun put(name: String, text: String) { z.putNextEntry(ZipEntry(name)); z.write(text.toByteArray()); z.closeEntry() }
                put("owner-repo-abc/src/a.ts", "export function a() {}")
                put("owner-repo-abc/node_modules/x/index.js", "function x() {}")
                put("owner-repo-abc/README.md", "# hi")
                put("owner-repo-abc/types.d.ts", "declare const x: number;")
                put("owner-repo-abc/big.py", "x = 1\n".repeat(SnapshotReader.MAX_FILE_BYTES / 4))
            }
        }.toByteArray()
        val s = SnapshotReader.read("abc", ByteArrayInputStream(bytes))
        assertEquals(setOf("src/a.ts"), s.files.keys)
        assertEquals(1, s.skipped)
    }

    @Test fun snapshotReaderRejectsRepositoriesWithoutSource() {
        val bytes = ByteArrayOutputStream().also { out ->
            ZipOutputStream(out).use { z -> z.putNextEntry(ZipEntry("r/README.md")); z.write("x".toByteArray()); z.closeEntry() }
        }.toByteArray()
        try { SnapshotReader.read("x", ByteArrayInputStream(bytes)); fail("expected DeltaError") } catch (e: DeltaError) { assertEquals("NO_SOURCES", e.code) }
    }

    @Test fun historyStudyProducesOneRowPerPairAndCsv() {
        val commits = shop.commits
        val pairs = (1 until commits.size).map { i ->
            Triple(com.changescope.domain.CommitInfo(commits[i].hash, commits[i].message, "", ""), graph(commits[i - 1].hash), graph(commits[i].hash))
        }
        val rows = HistoryStudy.run(pairs)
        assertEquals(4, rows.size)
        assertTrue(rows.all { it.nodesChanged > 0 && it.impactRatio in 0.0..1.0 })
        val csv = HistoryStudy.csv(rows).lines().filter { it.isNotBlank() }
        assertEquals(5, csv.size)
        assertNotNull(csv.first().split(',').indexOf("impact_ratio").takeIf { it >= 0 })
    }
}
