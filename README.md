# ChangeScope (Android)

Kotlin + Jetpack Compose build of the ChangeScope PRD: compare two revisions of a Python repository, see which
functions changed, trace potential impact through a call graph, and rank regression tests with an explainable heuristic.

Android cannot run Git, Python or FastAPI, so the "backend" is an on-device engine over bundled demo repositories.
Predictions are advisory: affected does not mean broken.

## Requirements
- Android Studio (latest stable) with its bundled JDK
- Android SDK 35 and an emulator image (API 26+)

## Run
1. File > Open > select this folder. Trust the project and let Gradle sync.
2. Device Manager > start a phone emulator.
3. Run the `app` configuration.

From a terminal (macOS):

    export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
    ./gradlew :app:assembleDebug
    ./gradlew :app:installDebug

## Test

    ./gradlew :app:testDebugUnitTest --tests 'com.changescope.*'

16 JVM unit tests cover line diffs, changed and deleted functions, renames, module-level changes, reverse traversal,
unresolved calls, missing and stale coverage, deterministic ranking, history leakage, worker outcomes, project
validation and the evaluation run.

## Demo walkthrough
1. Dashboard: `demo-shop` is registered on first launch. Tap **New analysis**.
2. Pick base `a1b2c3d` and target `b7e4f10` (tax rate change). Keep **Coverage + graph**. Start.
3. Watch the job stages and log. Cancel is available while it runs.
4. **Summary**: impact counts, top tests, limitations. **Changes**: files, functions (tap to see source with changed
   lines), module-level changes, unresolved calls.
5. **Graph**: drag to pan, pinch or use Zoom, filter by depth and module, tap a node for details and its highlighted path.
6. **Tests**: ranked list with score, coverage state and an evidence path from the change to each test.
7. **Run**: choose a time budget and run the simulated worker. Failures, timeouts and infra errors are reported separately.
8. **Report**: share or copy Markdown or JSON.
9. Back on the dashboard: **Evaluate** compares baselines, ablations and discovery curves across all commits.
10. Try base `e5f6a71`, target `a1b2c3d` to see a failed job and **Swap and retry**.
11. **Register project**: try `/repos/inventory-api` (approved) and any other path (rejected).

## Code layout (by feature)
| Path | Purpose |
|---|---|
| `domain/Model.kt` | Data model from PRD section 11 |
| `data/Fixtures.kt` | Approved demo repos: `demo-shop` (5 commits), `inventory-api` (3 commits), tests, coverage, controlled faults |
| `data/Store.kt` | SQLite persistence for projects, analyses, test runs |
| `data/Registration.kt` | FR-01 path and name validation |
| `analysis/Parser.kt` | Python subset parser: functions, classes, methods, imports, module-level lines |
| `analysis/LineDiff.kt` | LCS line diff and rename similarity |
| `analysis/Engine.kt` | Diff to function mapping, typed graph, reverse BFS, coverage mapping, ranking, evidence |
| `analysis/Report.kt` | Markdown and JSON export |
| `execution/Worker.kt` | Simulated restricted test worker |
| `evaluation/Evaluation.kt` | APFD, first failure, recall within budget, random baseline, curves |
| `ui/` | Compose screens: dashboard, register, new analysis, analysis tabs, graph, history, evaluation, about, terms, privacy |

## Status against the PRD
Done on fixtures: FR-01 to FR-08, FR-10 (Markdown and JSON). Partial: FR-04 resolves a supported Python subset only.
Simulated: FR-09 test execution and the Phase 2 evaluation (controlled faults, no accuracy claim).
Not started: ML model training, PDF export, real Git/AST, multi-language support.

## Known gaps
- The parser is line-based, not a real AST. Decorators, nested functions and dynamic dispatch are not resolved.
- Analysis results are recomputed from stored inputs instead of being stored, which relies on the engine staying deterministic.
- `app/src/main/java/com/example/pbl/` holds unused Android Studio template files, and `settings.gradle.kts`
  includes `:app` twice. Both came from the IDE's project setup and are left untouched.
