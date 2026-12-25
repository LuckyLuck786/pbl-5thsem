# DELTA: step-by-step run guide

This guide takes you from a fresh clone to DELTA running on the Android emulator and on your own phone.

## Part A. One-time setup

1. Install **Android Studio** (latest stable) from developer.android.com/studio.
2. Open Android Studio. Go to **Settings > Languages & Frameworks > Android SDK**.
   - On **SDK Platforms**, tick **Android 15 (API 35)**.
   - On **SDK Tools**, tick **Android SDK Build-Tools**, **Android Emulator** and **Android SDK Platform-Tools**.
   - Click **Apply** and wait for the downloads.
3. Get the code:

       git clone https://github.com/LuckyLuck786/pbl-5thsem.git

   Or use your existing folder `~/pbl-5thsem`.

## Part B. Open the project

1. In Android Studio choose **File > Open** and select the `pbl-5thsem` folder (the one containing `settings.gradle.kts`).
2. Click **Trust Project** when asked.
3. Wait for **Gradle sync** to finish. The bar at the bottom shows progress; the first sync downloads dependencies
   and can take a few minutes.
   - If Android Studio asks for a JDK, choose its **bundled JDK (jbr)**.
   - If it offers an **Android Gradle Plugin upgrade**, choose **Don't remind me** for now; the project builds as is.
4. Select the **release** variant, which is much faster at graphifying:
   **View > Tool Windows > Build Variants**, then set `app` to **release**.
   (The release build is signed with the local debug key so it installs straight from Android Studio.)

## Part C. Run on the emulator

1. Open **Device Manager** (phone icon on the right edge, or **View > Tool Windows > Device Manager**).
2. Click **+ > Create Virtual Device**, pick **Pixel 8** (or any phone), choose a system image with
   **API 35** (download it if needed), and click **Finish**.
3. Start the emulator with the play button in Device Manager and wait for the home screen.
4. In the toolbar, check the run configuration is **app** and the device is your emulator, then press **Run** (green
   triangle).
5. In DELTA:
   1. Tap **Use demo repo** (fills `LuckyLuck786/lms-ai-platform`), then **Connect and graphify**.
   2. Watch the six Graphify stages. The emulator is slower than a real phone; allow up to a minute.
   3. The **spider web** appears. Pinch or double-tap to zoom, drag to pan, tap any node for its details.
   4. Tap **Compare**. Pick base **5376364** ("Stop the tutor citing unrelated lectures") and target **9082b97**,
      then **Start analysis**. The Impact tab shows the changed functions in orange and what they affect in red.
   5. Back on the home screen, switch on **Impact of #N** to see the same colours on the main web.

The emulator uses your Mac's internet connection automatically. If the first step fails with "No internet
connection", check that the emulator's status bar shows Wi-Fi, or restart it with **Cold Boot Now** from the
Device Manager menu.

## Part D. Run on your Android phone

1. On the phone, enable **Developer options**: **Settings > About phone**, tap **Build number** seven times.
2. In **Settings > System > Developer options**, turn on **USB debugging**.
3. Connect the phone to the Mac with a USB data cable. On the phone, accept **Allow USB debugging** (tick *Always
   allow from this computer*).
4. In Android Studio the phone appears in the device drop-down at the top. Select it and press **Run**.
5. The phone must have internet (Wi-Fi or mobile data). DELTA declares the `INTERNET` permission and talks only to
   `api.github.com` and `codeload.github.com` over HTTPS, so no extra setup is needed.

**Wireless instead of USB** (Android 11+): in Developer options turn on **Wireless debugging**, then in Android
Studio open the device drop-down, choose **Pair Devices Using Wi-Fi**, and scan the QR code from the phone.

**Install without Android Studio**: copy `app/build/outputs/apk/release/app-release.apk` to the phone and open it.
Android will ask you to allow installs from that app (for example Files); allow it once.

## Part E. Try another repository

1. Tap **Repos**, type any public repository (for example `pallets/itsdangerous`, or a friend's
   `owner/name`), and tap **Connect and graphify**.
2. Supported code: Python (`.py`), TypeScript/JavaScript (`.ts .tsx .js .jsx .mjs .cjs`), Java (`.java`), Kotlin
   (`.kt`) and Go (`.go`). Private repositories work after signing in (Part F). Folders such as
   `node_modules`, `dist`, `build` and `venv` are skipped.
3. Each repository keeps its own graph and history; switch between them on the **Repos** screen.

## Part F. Sign in to GitHub (optional, recommended)

Sign-in raises GitHub's limit from 60 to 5000 requests per hour and unlocks private repositories, CI test results and
large history mining.

**Personal access token (works out of the box)**
1. On github.com open **Settings > Developer settings > Fine-grained tokens > Generate new token**.
2. Repository access: the repositories you want to analyse (or all public ones). Permissions, all **read-only**:
   Contents, Metadata, Pull requests, Actions.
3. In DELTA open **Settings**, paste the token into **Personal access token** and tap **Save token**. DELTA checks it
   with GitHub and shows your login. The token is encrypted with the Android Keystore.

**Browser sign-in (device flow)**, if you want the "Sign in with GitHub" button:
1. On github.com open **Settings > Developer settings > OAuth Apps > New OAuth App**. Any homepage and callback URL
   work (for example `https://github.com`). After creating it, tick **Enable Device Flow**.
2. Copy the **Client ID** (it is not a secret) into `local.properties` in the project root:

       delta.githubClientId=Iv1.xxxxxxxxxxxxxxxx

3. Rebuild. Settings now shows **Sign in with GitHub**: it gives a short code, opens github.com/login/device, and
   finishes on its own when you approve.

## Part G. AI explanations (optional)

1. Get an API key from the provider: xAI console for **Grok**, console.groq.com for **Groq**, or Google AI Studio for **Gemini**.
2. In DELTA open **Settings > AI explanations**, pick the provider, paste the key, keep or change the model
   (`grok-4.7`, `openai/gpt-oss-120b` for Groq, or `gemini-3.8-flash`), tap **Save**, then **Test key** (sends one short sentence, no code).
3. Turn on **Allow sending code to the AI provider**.
4. Open any completed analysis, tab **Risk and AI**, tap **Prepare request**, read the exact text, then **Send**.

Keys are entered in the app only. Never put them in source files or `local.properties`.

## Part H. Tour of the features

| Where | What to try |
|---|---|
| Home, tap a node | **Star** a function, then watch the repository in **Settings > Watching** and tap **Check now** |
| Home, **Export** | Share the web as a PNG image or node-link JSON |
| **Insights > Hotspots** | **Mine history**, then **Show heat on the web** |
| **Insights > Coupling** | Files that change together; "Hidden coupling" has no import or call between them |
| **Insights > Routes** | HTTP routes and the requests that reach them across services |
| **Insights > Architecture** | Import cycles; add a rule such as `frontend` must not import `backend` |
| **Insights > Dependencies** | Check manifests against OSV.dev and see which functions use a vulnerable package |
| **Insights > Dead code** | Functions nothing reaches |
| **Pull requests** | **Analyse** any pull request against the commit it branched from |
| **Cherry-pick** (home bar, or Compare) | See Part I |
| **Time-lapse** | Build 10 commits and press **Play** |
| Analysis, **Risk and AI** | Change risk, test gaps, AI explanation |
| **Research** | History replay, CI ground truth (sign in first), **Evaluate rankings** (APFD), **Validate risk score** |

## Part I. Cherry-pick check

Use it when a branch has commits you want only some of. Example: commits 1 to 10 are already on `main`, commits 11
to 20 are not, and you want only commit 13.

1. On the home screen tap **Cherry-pick**.
2. **Take commits from**: the branch that has the commits (the sub branch). **Apply them onto**: the branch that
   should receive them (`main`). Choosing the same branch on both sides swaps them.
3. Tap **Find commits to pick**. DELTA shows the branch point and how many commits the target lacks.
4. Tap **Analyse N commits**. DELTA downloads each commit once (cached afterwards) and graphifies it. Signed out, the
   note under the button says how many of the 60 hourly requests this uses.
5. Tick commit 13 in the list, or tap its dot in the arc diagram. Arcs show which commits depend on which: solid when
   one breaks or conflicts without the other, dashed when it may only behave differently.
6. Tap **Check 1 picked**.

| Verdict | Meaning |
|---|---|
| Already on the target | Its changes are already there; nothing to do |
| Safe to cherry-pick | git applies it cleanly and everything it uses exists |
| Safe, with warnings | Applies, but it calls code whose body differs on the target, or a later commit fixes it |
| Needs other commits | It applies only with the commits listed under **Cherry-pick these, in order**; each has a reason |
| Applies, with documentation conflicts | Code is clean; git stops on files such as the changelog. Keep both sides there |
| Will conflict | Even with its dependencies git stops, or a call will not match; the conflicts are shown side by side |
| Breaks the target | It uses code the target lacks and no analysed commit provides |

**Pick the required commits too** ticks the listed commits; tap **Check** again to confirm. **Copy commands** gives the
`git cherry-pick -x` commands; **Share report** gives the whole report as Markdown. The impact web shows what the pick changes on the
target and which tests to run. Nothing is changed on GitHub.

## Troubleshooting

| Message | What to do |
|---|---|
| Repository not found | Check the spelling. Private repositories cannot be read. |
| GitHub's limit of 60 requests per hour... | GitHub limits apps without sign-in. Wait until the time shown, or switch networks. |
| No Python, TypeScript or JavaScript files were found | The repository has no supported source files. |
| Repository is larger than DELTA can analyse | Over 60 MB of source; pick a smaller repository. |
| Gradle sync fails offline | Connect to the internet for the first sync so dependencies can download. |
| Analysis shows 0 changed | Only docs or config changed between those commits. Pick an older base. |
| GitHub rejected the saved token | It expired or was revoked. Create a new one and save it in Settings. |
| Reading GitHub Actions logs needs sign-in | Save a token in Settings; logs are not public on GitHub. |
| The API key was rejected / Model not found | Check the key and the model name in Settings, then **Test key**. |
| No notification from a watched repository | Allow notifications for DELTA in Android settings; checks run about every 30 minutes when online. |

## Command line (optional)

    cd pbl-5thsem
    export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
    ./gradlew :app:testDebugUnitTest        # 50 tests, 2 skipped without input data
    ./gradlew :app:installRelease           # build and install on the connected device

## Before publishing to the Play Store
- Create your own upload keystore (**Build > Generate Signed App Bundle / APK**) and replace the debug signing in
  `app/build.gradle.kts`.
- Change `applicationId` if you want a new store listing.
