# DELTA: feature research and proposals

Status: all proposals in section 3 were implemented on 22 November 2026 (see README.md and docs/RESEARCH_RESULTS.md). Device-flow sign-in needs your own OAuth app client ID; a personal access token works without it.
Date: 21 November 2026.

## 1. What already exists (checked 21 November 2026)

| Product | What it does | Gap DELTA can fill |
|---|---|---|
| Datadog Test Impact Analysis (formerly Intelligent Test Runner) | Skips tests in CI using per-test coverage | Runs in CI only. Needs coverage instrumentation. No graph view. |
| CloudBees Smart Tests (formerly Launchable) | Predictive test selection: ML trained on past CI runs | Needs a long test history. Gives no explanation path. |
| repowise | Web dependency graph and file-level "blast radius", 28 languages, git history | Works at file level, not function level. No test ranking. Web or self-hosted only. |
| CodeScene | Hotspots, code health, PR quality gates | Gives quality trends, not the impact of a change. Paid per author. |
| Sourcegraph | Code search and navigation | Enterprise product with no impact colouring. |
| CodeSee | Codebase maps | Acquired by GitKraken in 2024 and no longer sold on its own. |
| pytest-testmon, Ekstazi | Coverage or runtime-based test selection | Single language. Needs a local build. |

In this search I found no tool that does all of the following together:
- runs on a phone;
- needs no setup;
- works at function level across Python and TypeScript;
- shows impact and ranked tests with an evidence path in one picture.

This search was short, so treat that claim as "not found", not "proven absent".

## 2. Problems in the same domain DELTA could also solve

| Problem | Who has it | How DELTA's graph helps |
|---|---|---|
| Onboarding to an unfamiliar codebase | New team members, students | The web already shows entry points, files and functions. Add guided tours and hotspots. |
| Reviewing a pull request away from a laptop | Reviewers, leads | Pull-request mode colours the web for the PR's diff. |
| AI-written changes with an unclear blast radius | Teams using coding agents | Impact and risk score per commit, plus "changed code no test reaches" warnings. |
| Test gaps | Every team | DELTA already found 4 of 12 real code changes in lms-ai-platform that no test reaches. |
| Vulnerable dependencies | Security, maintainers | Show which functions import a package that has a known vulnerability. |
| Dead code and architecture drift | Maintainers | Find functions unreachable from any entry point, import cycles and forbidden imports. |
| Hidden coupling | Everyone | Files that always change together but have no static link. |

## 3. Proposed features

Effort: S = about a day, M = a few days, L = a week or more.

### A. Accuracy (fix what the current results show)

1. **Framework route edges (M).** FastAPI `@router.get`, Express `router.post(...)` and React Router `<Route element>` become route nodes linked to their handlers.
   - Why: 42 functions in the demo repository appear "never called" because frameworks register them at runtime.
2. **Cross-service API edges (M to L). Strongest novelty candidate.** Match the URL strings in `fetch`/`axios`/`httpx` calls to the route paths found in feature 1. This links frontend to backend to AI service.
   - Result: a change in `ai-service/app/routers/explain.py` turns the backend proxy and the React page red.
   - Import graphs, including repowise's file-level blast radius, stop at the process boundary.
   - The demo repository has exactly this three-service shape.
3. **Semantic diff (S).** Ignore whitespace-only and formatting-only changes. Detect functions moved between files as moves, not as delete plus add.

### B. Research-grade features (for the paper)

4. **Ground truth from GitHub Actions (M). Unlocks the evaluation.** For each commit, read the check runs and the uploaded JUnit test-report artifacts through the GitHub API. This gives real pass/fail labels without running anything on the phone.
   - With those labels, DELTA can report APFD, time to first failure and recall for the three ranking methods against random order.
   - That turns "no accuracy claim" into a measured result.
5. **Static links vs. measured coverage (M).** Where CI uploads `coverage.xml` or `lcov`, compare DELTA's static test links with real coverage.
   - Paper question: "How precise are static test links on mixed-language repositories?"
6. **Evolutionary coupling (M).** Mine co-change from the 100 commits already downloaded: files that change together (Zimmermann et al., 2004).
   - Draw these as a fourth edge type.
   - Measure how much impact the static graph misses and the coupling catches.
7. **Change risk score (L).** Just-in-time defect prediction from graph features:
   - inputs: fan-in of the changed nodes, impact ratio, churn, test reachability, and whether a later "fix" commit touched the same functions (SZZ-style labels);
   - output: a risk score per commit, evaluated on history with chronological splits.
8. **Learned test ranker (L).** The planned ML phase, trained on the labels from feature 4 and compared with the three documented methods.

### C. New technical features

9. **Pull-request mode with GitHub sign-in (M).** Use the OAuth device flow, which works well on phones.
   - Raises the rate limit from 60 to 5000 requests per hour.
   - Opens private repositories and lets the user pick a PR instead of two commits.
   - The token goes in Android Keystore-backed storage.
10. **Test-gap report (S).** List changed or affected functions that no test reaches and rank them by fan-in: "write a test here first".
11. **Vulnerable-dependency reach (M).** Read `requirements.txt` and `package.json`, query the free OSV.dev API, and colour every function that imports an affected package.
12. **Hotspot overlay (S).** Heat-colour the web by churn × fan-in from the commit history.
13. **Time-lapse web (M).** Animate the repository's growth across commits. Useful for showing architecture drift, and visually strong for the demo.
14. **Architecture rules (S to M).** Detect import cycles and forbidden imports (for example frontend importing backend code). Show them as warnings on the web.
15. **Watch a repository (M).** WorkManager checks for new commits. A notification fires when a new commit affects functions the user starred.
16. **AI change explanation (M, optional, opt-in).** Send the diff and the impact path to the Claude API and get a plain-language summary plus suggested tests for the gaps from feature 10.
    - Needs a user-supplied key.
    - Must be off by default because it sends code to a third party.
17. **More languages (L each).** Java, Kotlin, Go.
18. **Graph export (S).** Export the graph as JSON compatible with graphify, and as a PNG of the web for reports.

## 4. Recommendation

For a research paper that is also a product nobody else ships, build in this order:

1. **Feature 4, ground truth from GitHub Actions.** Without it the paper cannot claim the ranking works.
2. **Features 1 and 2, route and cross-service API edges.** This is the clearest novelty, it fits the demo repository, and it fixes the 42 "uncalled" functions.
3. **Feature 6, evolutionary coupling.** A second measurable research result that uses data already downloaded.
4. **Feature 9, PR mode with sign-in.** Removes the rate limit and makes the app practical for real use.
5. **Feature 10, test-gap report.** Small effort with immediate value.

Everything else is optional polish.

## 5. Risks

- Feature 4 depends on the repository uploading test reports in CI. Many repositories only expose job-level pass or fail. The demo repository's CI must be checked first.
- Feature 2 matches URL strings heuristically, so dynamic URLs will be missed. They must be listed as unresolved, as calls are today.
- Feature 16 sends source code to an external service. It needs explicit consent and a privacy-policy update.
