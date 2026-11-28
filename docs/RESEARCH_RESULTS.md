# DELTA: research measurements on the demonstration repository

Repository: LuckyLuck786/lms-ai-platform (34 commits, Python FastAPI service, TypeScript Express backend, React
frontend). Measured on 22 November 2026 with the JVM engine. The figures below describe this one repository; they are
not general results.

## 1. Graph at the head commit (9082b97)

| Measure | Value |
|---|---|
| Source files | 186 |
| Functions, tests | 532, 334 |
| HTTP routes found | 118 (FastAPI and Express, with prefixes) |
| Requests found, matched to a route | 229, 227 (the other 2 are tests that expect a 404) |
| Cross-service request links | 117 |
| Tests with a static link | 247 of 334 (was 189 before routes and unique-method resolution) |
| Functions nothing reaches | 22 (was 42 before framework routes and registrations) |
| Graphify time, laptop JVM | 0.4 to 0.7 s |

## 2. Cross-service impact

Comparing 5376364 with 9082b97 (two Python functions changed in the AI service):

- **Before route links:** 3 affected nodes, all inside the AI service.
- **With route links:** 10 affected nodes. The impact now reaches the backend route that proxies to `/api/v1/ai/internal/explain` and the React component that calls it.

## 3. Fault detection against real CI results (APFD)

GitHub Actions results were read for all 33 commits with a CI run. Seven commits had failing jobs:

| Commits | What failed | Cause | Ranked? |
|---|---|---|---|
| 6 early commits (f8cc470 to 2b9429e) | pytest collection errors in `test_chunking.py` and `test_llm.py` | CI environment (fixed by 2e4290c), not the change | No, reported as environment errors |
| 7096a5e | Playwright test "admin is routed to the admin panel" | A real regression | Yes |

Ranking for 0e177fe..7096a5e (274 tests with a known outcome, 1 failing):

| Method | Rank of the failing test | APFD |
|---|---|---|
| Coverage + graph (heuristic-v3.0) | 35 | 0.874 |
| Coverage only | 35 | 0.874 |
| Graph only | 35 | 0.874 |
| Existing order (file, line) | 225 | 0.181 |
| Random (mean of 200 shuffles) | 128 | 0.531 |

The failing end-to-end test has no static link to project code: it drives the browser. It ranked 35th because of the
documented rule that a test without links scores above linked tests that do not reach the change. That rule exists
because missing data is not proof of no impact. One regression is far too few to compare methods; this shows the
evaluation pipeline working on real data.

## 4. Risk score validation (SZZ-style labels)

Each commit that changed code and was not itself a fix was scored with risk-v1.0. Churn came only from earlier
commits. A commit counts as later fixed when a commit with a fix-like message touched one of its files within the next
10 commits.

| Measure | Value |
|---|---|
| Commits scored | 18 |
| Later fixed | 7 |
| ROC AUC | 0.75 |

Large feature commits scored high and were often followed by fixes. The sample is small, and the label is a heuristic
taken from commit messages.

## 5. Other findings DELTA surfaced in this repository

- **Import cycle:** `backend/src/modules/account/account.service.ts` and `backend/src/modules/auth/auth.service.ts` import each other.
- **Vulnerable dependency:** `nodemailer` 10.0.13 in `backend/package.json` has 3 moderate advisories in OSV.dev, fixed in 10.1.4. Two functions use it, including `buildTransportOptions` in `backend/src/services/email.ts`.
- **Hidden coupling:** `ai-service/app/recommendation/engine.py` changes together with `backend/src/modules/ai/ai.router.ts`, but there is no import or call between them. The backend reaches it through a URL built at runtime.
- **Test gaps:** in the 5376364..9082b97 change, 4 of the 8 affected functions and routes are reached by no test. These include the React components `ExplainMistake` and `QuizTake`.

## How to reproduce

1. **Graph and timing:**
   - Run `git archive` on a commit.
   - Then run `DELTA_REPO_ZIP=... ./gradlew :app:testDebugUnitTest --tests 'com.changescope.RealRepoCheck'`.
   - Results are written to `delta_real.txt` in the system temp folder.
2. **In the app, with a GitHub token saved:** go to **Research**, then **Fetch CI results**, then **Evaluate rankings**, and **Validate risk score** after mining history in **Insights**.
