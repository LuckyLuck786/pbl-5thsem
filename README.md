# ChangeScope (Android simulation)

Kotlin + Jetpack Compose simulation of the ChangeScope PRD (code change impact analysis + test prioritization).
The "backend" is an on-device engine over a bundled fixture repo (2 commits). No Git/Python/network.

## Files
| File | Purpose |
|---|---|
| settings.gradle.kts, build.gradle.kts, gradle.properties | Gradle project setup |
| app/build.gradle.kts | Android + Compose config and dependencies |
| app/src/main/AndroidManifest.xml | App entry |
| .../Engine.kt | Fixture repo, parser, diff, graph, reverse traversal, ranking, report |
| .../Sim.kt | Simulated test worker (timeouts, infra errors) and baseline evaluation |
| .../MainActivity.kt | UI: Home, Changes, Graph, Tests, History, Eval |

## Run it (Android Studio)
1. Install Android Studio (latest stable) with an Android SDK 35 and an emulator image.
2. File > Open > select this `ChangeScope` folder. Accept "Trust project".
3. Let Gradle sync. If prompted for a Gradle wrapper/JDK: choose Android Studio's bundled JDK 17 and "Use Gradle from the IDE" (or accept the AGP upgrade assistant).
4. Device Manager > create a Pixel emulator > Run `app` (green play button).

## Demo walkthrough
Home: pick base `a1b2c3`, target `d4e5f6`, Start analysis > Changes (modified/deleted/added fns, module-level, unresolved calls) > Graph (depth filter, tap nodes) > Tests (ranked + evidence, run simulated worker) > Eval > Home: export report.

## PRD coverage
FR-01..08, FR-10 done on fixtures; FR-09 simulated; Phase 2 evaluation simulated (controlled faults, no accuracy claim).
Not included: real Git/AST, SQLite persistence, ML training, multi-repo support.

## How this project was made
1. Read the PRD; noted Android cannot run FastAPI/Git/Python, so the backend is simulated in Kotlin.
2. Modeled the fixture repo, parser, diff, graph and ranking in `Engine.kt`.
3. Added simulated execution + evaluation in `Sim.kt`.
4. Built the Compose UI in `MainActivity.kt`.
5. Added Gradle/manifest files and committed to git.

## Push to GitHub
    git remote add origin https://github.com/<you>/ChangeScope.git
    git branch -M main && git push -u origin main
