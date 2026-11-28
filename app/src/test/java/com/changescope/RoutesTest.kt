package com.changescope

import com.changescope.analysis.Graphify
import com.changescope.analysis.Impact
import com.changescope.analysis.Routes
import com.changescope.domain.EdgeType
import com.changescope.domain.Method
import com.changescope.domain.NodeKind
import com.changescope.domain.Snapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Framework routes and cross-service HTTP links on a three-service fixture shaped like the demonstration repository. */
class RoutesTest {
    private val files = mapOf(
        "ai/app/main.py" to """
from fastapi import FastAPI
from app.routers import explain

app = FastAPI()
app.include_router(explain.router, prefix="/api/v1/ai/internal")

@app.get("/health")
def health():
    return {"ok": True}
""".trimIndent(),
        "ai/app/routers/explain.py" to """
from fastapi import APIRouter
from app.rag.prompt import build_prompt

router = APIRouter()

@router.post("/explain")
async def explain(body: dict):
    return build_prompt(body)
""".trimIndent(),
        "ai/app/rag/prompt.py" to """
def build_prompt(body):
    return "x"
""".trimIndent(),
        "ai/tests/test_explain.py" to """
from fastapi.testclient import TestClient
from app.main import app

client = TestClient(app)

def test_explain_answers():
    r = client.post("/api/v1/ai/internal/explain", json={})
    assert r.status_code == 200
""".trimIndent(),
        "backend/src/app.ts" to """
import express from 'express';
import { aiRouter } from './modules/ai/ai.router';

export const app = express();
app.use('/api/v1/ai', aiRouter);
""".trimIndent(),
        "backend/src/modules/ai/ai.router.ts" to """
import { Router } from 'express';
import { env } from '../../config/env';

export const aiRouter = Router();

aiRouter.post(
  '/attempts/:attemptId/questions/:qid/explain',
  async (req, res) => {
    const upstream = await fetch(`${'$'}{env.aiServiceUrl}/api/v1/ai/internal/explain`, { method: 'POST' });
    res.json(await upstream.json());
  },
);
""".trimIndent(),
        "backend/src/config/env.ts" to """
export const env = { aiServiceUrl: 'http://localhost:8000' };
""".trimIndent(),
        "backend/tests/ai.test.ts" to """
import request from 'supertest';
import { app } from '../src/app';

it('explains a mistake', async () => {
  const r = await request(app).post('/api/v1/ai/attempts/a1/questions/q1/explain');
  expect(r.status).toBe(200);
});
""".trimIndent(),
        "frontend/src/main.tsx" to """
import { ExplainMistake } from './ExplainMistake';
export function main() { return <ExplainMistake />; }
""".trimIndent(),
        "frontend/src/ExplainMistake.tsx" to """
import { api } from './api';

export function ExplainMistake({ attemptId, questionId }: { attemptId: string; questionId: string }) {
  const load = async () => (await api.post<string>(`/ai/attempts/${'$'}{attemptId}/questions/${'$'}{questionId}/explain`)).data;
  return <button onClick={load}>Explain</button>;
}
""".trimIndent(),
        "frontend/src/api.ts" to """
export const api = { post: <T,>(p: string) => fetch(p) };
""".trimIndent()
    )
    private val g by lazy { Graphify.build("acme/lms", Snapshot("t", files)) }

    @Test fun routesGetPrefixesFromRoutersAndMounts() {
        val paths = g.routes.map { "${it.method} ${it.path}" }.toSet()
        assertTrue(paths.toString(), "POST /api/v1/ai/internal/explain" in paths)
        assertTrue(paths.toString(), "GET /health" in paths)
        assertTrue(paths.toString(), "POST /api/v1/ai/attempts/*/questions/*/explain" in paths)
        val fast = g.routes.first { it.path == "/api/v1/ai/internal/explain" }
        assertEquals("ai/app/routers/explain.py::explain", fast.handler)
        assertEquals(NodeKind.ROUTE, g.nodes.getValue(fast.id).kind)
    }

    @Test fun requestsLinkAcrossServices() {
        val http = g.edges.filter { it.type == EdgeType.HTTP }.map { (if (it.src.startsWith("route::")) it.src else it.src.substringAfterLast('/')) to it.dst }.toSet()
        assertTrue("frontend to backend: $http", ("ExplainMistake.tsx::ExplainMistake" to "route::POST /api/v1/ai/attempts/*/questions/*/explain") in http)
        assertTrue("backend to AI service: $http", ("route::POST /api/v1/ai/attempts/*/questions/*/explain" to "route::POST /api/v1/ai/internal/explain") in http)
        assertTrue("route to handler", ("route::POST /api/v1/ai/internal/explain" to "ai/app/routers/explain.py::explain") in http)
    }

    @Test fun aChangeBehindARouteReachesTheFrontend() {
        val changed = files + ("ai/app/rag/prompt.py" to "def build_prompt(body):\n    return 'y'")
        val r = Impact.analyze(g, Graphify.build("acme/lms", Snapshot("u", changed)), Method.COMBINED)
        assertTrue(r.affectedIds.toString(), r.affectedIds.contains("frontend/src/ExplainMistake.tsx::ExplainMistake"))
        assertTrue(r.affectedIds.contains("route::POST /api/v1/ai/internal/explain"))
    }

    @Test fun testClientsLinkTestsToRoutes() {
        val py = g.testLinks.getValue("ai/tests/test_explain.py::test_explain_answers")
        assertTrue(py.toString(), "ai/app/routers/explain.py::explain" in py)
        val ts = g.testLinks.getValue("backend/tests/ai.test.ts::explains a mistake")
        assertTrue(ts.toString(), "route::POST /api/v1/ai/attempts/*/questions/*/explain" in ts)
    }

    @Test fun pathsNormaliseAndMatchBySuffix() {
        assertEquals("/api/v1/x/*", Routes.normalize("http://host:8000/api/v1/x/{id}?q=1"))
        assertEquals("/x/*/y", Routes.normalize("\${base}/x/\${id}/y"))
        assertNull(Routes.normalize("key"))
        val one = g.routes.filter { it.path.endsWith("/explain") }
        assertEquals(1, Routes.match(com.changescope.analysis.CallSite("f", 1, "POST", "/internal/explain"), one).size)
        assertTrue(Routes.match(com.changescope.analysis.CallSite("f", 1, "GET", "/internal/explain"), one).isEmpty())
    }
}
