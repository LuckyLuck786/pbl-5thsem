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
| Random (mean of 200 shuffles) | 129 | 0.531 |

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

## 6. Cherry-pick check against real git

The demonstration repository has one branch, so this was measured on nine public repositories with real release
branches (25 December 2026, laptop JVM). The window is the one the app uses: the newest 50 commits the source branch has
and the target lacks. For every non-merge commit in it:

1. **Single pick.** `git cherry-pick` of that commit alone onto the target, compared with DELTA's predicted conflicts.
2. **Full check.** DELTA's plan (the commits it says are required, then the pick) replayed with git, compared with its
   verdict.

The first four repositories were used while the check was built. The other five, one per language, were chosen before any
of their results were seen, and DELTA was not changed after they were run.

| Repository | Target (commit), source (commit) | Window | Picks checked | Conflict in git | Same answer | Conflicting files (TP, FP, FN) |
|---|---|---|---|---|---|---|
| pallets/itsdangerous | stable (b0410878b9), main (672971d66a) | 44 of 44 | 21 | 17 | 21 | 32, 0, 0 |
| pallets/click | stable (25b998df06), main (433aba86a6) | 38 of 38 | 27 | 20 | 27 | 38, 0, 0 |
| pallets/flask | stable (81798b406f), main (49943b5a94) | 50 of 87 | 29 | 19 | 29 | 39, 0, 0 |
| expressjs/express | 4.x (2fd3d1f336), master (43fca52d28) | 50 of 329 | 50 | 42 | 50 | 73, 0, 1 |
| **Development group** | | | **127** | **98** | **127** | **182, 0, 1** |
| pytest-dev/pytest (Python) | 9.0.x (9577bd9d07), main (083dabb1e5) | 50 of 1220 | 19 | 12 | 12 | 27, 20, 1 |
| vuejs/pinia (TypeScript) | v2 (9a8700a010), v3 (f57ca4c4dc) | 50 of 139 | 50 | 28 | 49 | 59, 1, 2 |
| FasterXML/jackson-core (Java) | 2.21 (6347689e23), 2.x (0b8fd9f04b) | 50 of 244 | 16 | 13 | 16 | 16, 0, 1 |
| square/moshi (Kotlin) | moshi_1.15.x (4109c5a9ec), master (fda59acd68) | 50 of 547 | 48 | 48 | 48 | 70, 0, 4 |
| hashicorp/raft (Go) | release/1.2.x (bd11c76151), main (dd4346dbb1) | 50 of 222 | 41 | 38 | 41 | 159, 0, 1 |
| **Unseen group** | | | **174** | **139** | **166** | **331, 21, 9** |

Always answering "conflict" would be right for 139 of the 174 unseen picks (80%); DELTA is right for 166 (95%).

| Verdict of the full check | Plans (development + unseen) | git agrees |
|---|---|---|
| Will conflict | 68 + 104 = 172 | 167 |
| Applies, with documentation conflicts | 17 + 10 = 27 | 26 |
| Safe, with warnings | 9 + 11 = 20 | 20 (applies without a code conflict) |
| Safe | 11 + 15 = 26 | 26 |
| Needs other commits | 3 + 3 = 6 | 6 (the listed commits plus the pick apply) |
| Breaks the target | 13 + 27 = 40 | not checkable with git, see below |

The conflicting files of a plan match git exactly in 258 of 291 plans.

**Causes of the 31 wrong file predictions (21 FP, 10 FN):**
- 19: pytest's `.git_archival.txt`. GitHub writes the commit id into it when it builds a zip (`export-subst`), so every
  snapshot appears to change it. This causes 7 of the 8 wrong answers and 5 of the 6 wrong verdicts.
- 6: changes next to repeated lines, which DELTA's line diff places at a different, equally valid position than git's.
  One of them is the sixth wrong verdict (express `ae6dd37`, `test/req.fresh.js`).
- 4: files DELTA does not read: `gradle-wrapper.jar` (binary, 3 times) and a `pnpm-lock.yaml` above 400 kB.
- 2: one file with different names on the two branches (`python_api.py`, renamed to `approx.py`).

**The "breaks the target" verdict is too cautious.** DELTA requires everything a changed function calls, including calls
the commit did not add. In only 5 of the 40 plans (3 in flask, 2 in pytest) do added lines use a name that is missing
from the target. All 21 raft plans fail this test, and the one express verdict is a URL requested by a test that was
read as a missing route. A correct case is flask `7b00886`: git applies it to stable without a message, and the result
calls `_get_session`, which stable does not have.

**Time.** Building the history took 0.9 to 33 s per repository, measured one at a time, and one check under 1 s on
average. On the emulator, analysing itsdangerous (44 commits, 45 downloads) took about 3 minutes.

Defects found by comparing with git on the development group, fixed before these figures:
- Commits are now measured against their first parent, as git does.
- A merge whose merged-in commits are also listed is no longer treated as a dependency.
- Renames are followed inside a commit, including a rename onto a path the target already has.
- Requirements that a later picked commit moves to another file are no longer reported as missing.
- `requirements.txt` is no longer treated as documentation.

**Corrections to the figures of 8 to 12 December (100 picks, 153 files, 81 of 96 plans):**
- The app and the script asked GitHub for the first 100 commits of a comparison, which are the oldest. For express, 329
  commits ahead, that window was commits 61 to 100 and not the newest. Both now get the newest commits.
- After a conflict between a changed and a deleted file, the script left the deleted file on disk. Git then refused the
  later picks of that plan, and the script counted them as clean. It now removes the file, and stops if git refuses a pick.

## How to reproduce

1. **Graph and timing:**
   - Run `git archive` on a commit.
   - Then run `DELTA_REPO_ZIP=... ./gradlew :app:testDebugUnitTest --tests 'com.changescope.RealRepoCheck'`.
   - Results are written to `delta_real.txt` in the system temp folder.
2. **In the app, with a GitHub token saved:** go to **Research**, then **Fetch CI results**, then **Evaluate rankings**, and **Validate risk score** after mining history in **Insights**.
3. **Cherry-pick check against git:** `scripts/cherrypick_vs_git.sh pallets/click stable main 50` (needs `git`,
   `python3` and a signed-in `gh`). It prints both comparisons above.
