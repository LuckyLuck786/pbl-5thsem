# DELTA: Dependency and Execution Linked Test Analysis

An Android app that **graphifies a GitHub repository on the phone**. Every Python, TypeScript and JavaScript
function becomes a node in a **spider-web graph** around the repository. Compare any two commits and the same web
lights up: **orange** for changed code (the cause), **red** for code that depends on it, **green** for everything
else. Tests are ranked by how directly they reach the change, with the evidence for each rank.

Demo repository: [LuckyLuck786/lms-ai-platform](https://github.com/LuckyLuck786/lms-ai-platform) (34 commits,
186 source files, 532 functions, 334 tests). Any public GitHub repository works.

![Spider web](docs/screenshots/03-spider-web.png)

## Features
**Graph and impact**
- **Connect a repository**: type `owner/name` or a github.com link. DELTA reads the last 100 commits, downloads one snapshot and graphifies it on the phone (no server).
- **Languages**: Python, TypeScript/JavaScript, Java, Kotlin and Go (functions, methods, classes, imports, tests).
- **Spider-web home screen**: the repository at the centre, its entry points on the first ring, then files, then functions out to the leaves. Pinch, pan, double-tap, search, tap a node for its callers, callees, linked tests and source.
- **Framework routes and cross-service links**: FastAPI, Flask and Express routes become nodes; `fetch`/`axios`/`api.get`/`httpx`/supertest/TestClient requests are matched to them, so impact crosses from a Python service through a TypeScript backend to a React page.
- **Compare commits or a pull request**: added, modified, deleted and renamed functions, module-level and route changes, traced backwards through calls, references and HTTP links. Orange = changed, red = affected, green = not affected.
- **Ranked tests** with evidence, CI pass/fail tags, and a ready-to-run `pytest` / `vitest` / `go test` / Gradle command.

**Branches**
- **Cherry-pick check**: pick commits from one branch (say, only the 13th of 20) and DELTA replays them onto another branch on the phone, the way `git cherry-pick` would. It reports a verdict (already applied, safe, safe with warnings, needs other commits, documentation conflicts only, will conflict, breaks the target), every extra commit required and why (code it uses, a signature it calls, lines it edits), the conflicts git will stop on (target side next to commit side), later commits that fix or change the same code, the impact web on the target with the tests to run, and the `git cherry-pick -x` commands. Nothing is changed on GitHub.

**Insights**
- **Change risk** (documented heuristic: size, spread, centrality, untested share, hotspot) and **test gaps** (changed or affected code no test reaches).
- **Hotspots** (churn x dependents, as a heat overlay) and **co-change coupling**, including hidden coupling with no import or call.
- **Import cycles and architecture rules** ("frontend must not import backend"; application code must not import tests).
- **Vulnerable dependencies**: manifests checked against OSV.dev, with the functions that use each vulnerable package.
- **Dead code candidates**, **time-lapse** of the repository growing commit by commit, **export** as PNG or node-link JSON.

**Research**
- **CI ground truth** from GitHub Actions logs (pytest, vitest, jest, Playwright) and an **APFD evaluation** of the ranking methods against existing and random order.
- **Risk validation** against later fix commits (SZZ-style labels, ROC AUC) and the **history replay study** (CSV).

**Account and alerts**
- **GitHub sign-in** (device flow with your OAuth app's client ID, or a personal access token): 5000 requests per hour, private repositories, CI logs.
- **Watch a repository**: star functions; a background job checks every 30 minutes and notifies you when a new commit changes or affects one.
- **Opt-in AI explanation** of an analysis with your own Grok (xAI), Groq or Gemini (Google) key. Off by default; the exact text is shown before sending.

## Requirements
| Tool | Version |
|---|---|
| Android Studio | Latest stable (uses its bundled JDK) |
| Android SDK | Platform 35 |
| Device | Android 8.0 (API 26) or newer, emulator or phone, with internet |
| Optional | A GitHub token; a Grok, Groq or Gemini API key (entered in the app, never in source) |

## Run
Step-by-step instructions for Android Studio, the emulator and a physical phone: **[docs/RUN_GUIDE.md](docs/RUN_GUIDE.md)**.

Command line (macOS / Linux):

    export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
    ./gradlew :app:assembleRelease      # fast build: app/build/outputs/apk/release/app-release.apk
    ./gradlew :app:installRelease       # installs on the connected device or emulator

Use the **release** build for real repositories: R8 optimisation makes graphifying many times faster than the
debug build.

## Test

    ./gradlew :app:testDebugUnitTest

50 JVM tests (two run only when given real repository data, see below) cover the source masking, the Python,
TypeScript, Java, Kotlin and Go parsers, import resolution, call and JSX linking, framework routes and cross-service requests, entry detection, static test links, the radial layout, change
detection, impact traversal, deterministic ranking, run commands, URL validation, snapshot reading, CI log parsing,
APFD, co-change, hotspots, risk, test gaps, cycles and rules, dependency manifests and reach, graph export, the
research study, the line diff and three-way merge, and the cherry-pick check (dependencies, plan, conflicts, verdicts).

An optional check graphifies a real repository archive:

    git -C /path/to/repo archive --prefix=x/ -o /tmp/head.zip HEAD
    DELTA_REPO_ZIP=/tmp/head.zip ./gradlew :app:testDebugUnitTest --tests 'com.changescope.RealRepoCheck'

On the demo repository it graphifies 186 files in about 0.6 s on a laptop JVM.

Another optional check compares the cherry-pick check with real git on any public repository (needs `git`, `python3`
and a signed-in `gh`):

    scripts/cherrypick_vs_git.sh pallets/itsdangerous stable main 44

Results on nine repositories are in `docs/RESEARCH_RESULTS.md`.

## How it works
| Step | Code |
|---|---|
| Validate input, call the GitHub REST API, download zipballs | `data/RepoUrl.kt`, `data/GitHubClient.kt`, `data/SnapshotCache.kt` |
| Read the archive in memory, skip vendored and oversized files | `data/SnapshotReader.kt` |
| Blank strings, comments and regex literals (line structure kept) | `analysis/SourceMask.kt` |
| Parse Python (functions, methods, nested defs, imports) | `analysis/PythonParser.kt` |
| Parse TS/JS (declarations, arrow functions, classes, object methods, imports, tests) | `analysis/TsParser.kt` |
| Parse Java, Kotlin and Go (package index, same-package visibility, Go packages as directories) | `analysis/JvmGoParser.kt` |
| Framework routes and HTTP requests matched across services | `analysis/Routes.kt` |
| Build the graph: CONTAINS, CALL, REFERENCE, IMPORT edges, entry points, static test links | `analysis/Graphify.kt`, `analysis/Tokens.kt` |
| Spider-web layout: rings by depth, wedges by subtree | `analysis/RadialLayout.kt` |
| Diff two graphs, reverse breadth-first impact, ranking | `analysis/Impact.kt` |
| Reports and run commands | `analysis/Report.kt` |
| Research replay over history; APFD against CI | `research/HistoryStudy.kt`, `research/Evaluation.kt` |
| CI results from GitHub Actions logs | `ci/CiResults.kt`, `ci/CiFetcher.kt` |
| Co-change, hotspots, risk, test gaps, cycles, rules, export, time-lapse | `insights/` |
| Cherry-pick check: Myers line diff, three-way merge, per-line blame, commit dependencies, replay onto the target | `cherrypick/` |
| Dependency manifests and OSV.dev | `deps/` |
| Opt-in AI explanation (Grok, Groq, Gemini) | `ai/Explain.kt` |
| Watching and notifications (JobScheduler) | `watch/Watcher.kt` |
| Secrets encrypted with the Android Keystore | `data/SecureStore.kt` |
| Persistence (repositories, commits, analyses) | `data/Store.kt` |
| Screens | `ui/` (home, graph, compare, analysis, cherry-pick, projects, history, research, legal) |

The package name stays `com.changescope` so existing installs update in place.

`research/lms-ai-platform-graphify/` holds the output of the graphify CLI run on the demo repository
(`GRAPH_REPORT.md`, `graph.json`), used as the reference for the in-app graph.

## Limits (stated in the app too)
- Parsers are fast heuristics, not compilers: dynamic dispatch and runtime-generated calls are not traced, and calls
  that cannot be resolved are listed, not guessed. A method on an unknown object is linked only when its name is unique
  in the repository. Requests are matched to routes by path suffix; URLs built at runtime are missed.
- Test links are static (calls a test reaches within 3 hops), not measured coverage. DELTA never runs tests.
- The cherry-pick check analyses the newest 50 commits the target lacks; older ones count as part of the branch point.
  It follows renames inside a picked commit, not renames on the target's side. "Safe" means git applies it and every
  function, class and call signature it uses is there; it does not prove the code behaves the same.
- Without sign-in: public repositories and 60 GitHub API requests per hour per IP (a connect uses 2 requests plus
  one archive download per commit; mining history uses one per commit). CI logs need sign-in.
- CI outcomes are read from job logs: pytest's quiet mode only names failures, so a passing test is inferred from a
  successful job whose working directory contains it; anything else is UNKNOWN.
- Repositories up to 60 MB of source and 4000 supported files.
