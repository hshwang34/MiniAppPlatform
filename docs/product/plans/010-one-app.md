# One app to install: implementation plan

**Status:** built · **Decision:** D-096, accepted, replaces D-033 · **Updated:** 2026-12-29

> Since D-116 the assistant's panel and set-up run in the main process, and `:online` holds only Studio and the outside services.

> **For agentic workers:** use superpowers:subagent-driven-development or superpowers:executing-plans, task by task. Steps use checkboxes.

**Goal:** People install one Android app, MiniApps, and mini-apps still can't reach the internet.

**Architecture:** The app gets two processes. The main one holds Home, the mini-apps, the data and the phone's model, and Android denies it the internet. The second, `:online`, holds Studio, the assistant's panel and the fetching of information. They keep talking over today's AIDL doors. The `companion` module becomes a library inside MiniApps.

**Tech stack:** Kotlin, Android 12 to 17 (`minSdk 31`, `targetSdk 37`), Hilt, AIDL, WebView, OkHttp 5.5.1. No new dependency.

**Based on:** D-033 and the [isolation probe](../../../spikes/internet-isolation/README.md).

## What changes for people

| | Today | After |
|---|---|---|
| Installs | MiniApps and MiniApps Assistant | MiniApps |
| Icons | 2 | 1 |
| Choosing the assistant in Android's settings | MiniApps Assistant | MiniApps |
| "Update both to the same version" | Can happen | Can't happen |

Nothing else should look different.

## What gets weaker

- **A mini-app that breaks out of the WebView** could probably reach the internet by calling the kernel directly. Today Android's kernel stops that too. The probe's reading of Android's source suggests this; it was not tested.
- **The online process could open the database file**, because both processes are one app to Android. Today Android prevents it. After this, only our code structure does.
- **`<deny-permission>` is missing from Android's manifest reference**, so a phone maker could break it unnoticed. Task 1 tests it, and Task 2 makes the app check it at every start.

- **On Android 12, `DownloadManager` still works from the offline process.** Only the app's own code can call it, not a page, so it adds to the first point.

## What was built differently

- No real phone was connected, so Task 1 ran on Android 12 and 17 emulators only. The owner asked for the merge to go ahead without further questions. The check at every start covers a phone that behaves differently.
- `Door.isOwnApp` replaced both caller checks. The assistant's own license screen is gone, because the list under **You** covers everything, so `:online` has six components.
- The build check kept its name, `checkDebugHasNoInternet`. Gradle itself refuses `companion/` depending on `:app`, as a circle.
- The test for the platform stopping in the middle of an install is gone. In the test build Studio shares its process.

## Global constraints

- The application ID stays `dev.miniapp.platform`, so saved data survives the update.
- The main process never gets the internet in a debug or release build. If it has it anyway, no mini-app opens.
- The existing guards stay: the closed proxy, the page rules and the script that removes WebRTC.
- `companion/`, `assistant/` and `studio/` never depend on `:app`.
- Work happens in one worktree, as one PR. Writers compile (`./gradlew :app:assembleDebug`) but run no test suites. The lead runs the full gate once, in Task 7. Task 1 is the exception, because it decides whether the rest happens.

## Review focus

1. **A phone ignores `<deny-permission>`:** mini-apps stay closed and the person is told why (Task 2).
2. **The online process is killed during a request:** the mini-app gets a failure and the next request works (Task 4).
3. **The online process starts first**, because Android starts the assistant after a reboot: it must not open the database (Task 3).
4. **The old companion is still installed:** MiniApps never talks to it (Task 4).
5. **A library adds a component or a process:** the build fails if that gives the internet to anything outside `:online` (Task 5).

---

### Task 1: Prove it on real phones (go or no-go)

**Files:** modify `spikes/internet-isolation/run.sh` and `spikes/internet-isolation/README.md`

The probe already has this design, as the `denied` app. It has only run on an Android 17 emulator.

- [ ] Let `run.sh` take the listening computer's address: `HOST="${HOST:-10.0.2.2}"`, used for `--es host`. A real phone needs the computer's Wi-Fi address.
- [ ] Add a line that `PageActivity` logs at start: the result of `Os.socket(AF_INET, SOCK_STREAM, 0)`, and of the same with `AF_INET6`. Expected in `denied`: `EPERM` for both. Expected in `single`: a socket.
- [ ] Run it on: one Pixel, one Samsung, an Android 12 emulator (API 31) and an Android 17 emulator. One emulator at a time.
- [ ] Add a results table to the README, with phone, Android version and WebView version.

**Go** if nothing from `denied` arrives on any of them: web requests, WebRTC, media and DNS. **Stop and ask the owner** if anything arrives on any device. Do not fall back to our own guards alone.

### Task 2: The app checks that it is offline

**Files:**
- Create: `app/src/main/kotlin/dev/miniapp/platform/web/OfflineCheck.kt`
- Create: `app/src/shipped/kotlin/dev/miniapp/platform/OfflineModule.kt`, `app/src/isolation/kotlin/dev/miniapp/platform/OfflineModule.kt`
- Modify: `web/MiniAppPage.kt`, and the screens that open a page
- Test: `app/src/test/kotlin/dev/miniapp/platform/web/OfflineCheckTest.kt`

**Produces:** `class OfflineCheck(private val open: (family: Int) -> FileDescriptor)` with `val isOffline: Boolean`, worked out once per process.

- [ ] Write the tests. `open` throws `ErrnoException("socket", OsConstants.EPERM)` for both families: `isOffline` is true. A socket for either family: false, and the socket is closed. Any other error: false, because it proves nothing.
- [ ] Implement it with `Os.socket(family, SOCK_STREAM, 0)` for `AF_INET` and `AF_INET6`. This creates a socket and sends nothing.
- [ ] Every place that makes a mini-app's WebView asks it first: screens, hidden tool calls and Playground trials. Put the check in `MiniAppPage`, so that none can be forgotten. When it is false, no page is made, and the person reads: "MiniApps can't keep apps offline on this phone, so it won't open them."
- [ ] The shipped module provides the real check. The isolation module provides one that is always true, because that build has the internet on purpose.
- [ ] Commit. This lands before the merge and is already true today.

### Task 3: One app, two processes

**Files:**
- Modify: `companion/build.gradle.kts` (application to library), `app/build.gradle.kts`, `app/src/main/AndroidManifest.xml`, `companion/src/main/AndroidManifest.xml`, `assistant/src/main/AndroidManifest.xml`, `PlatformApp.kt`, `StudioActivity.kt`
- Replace: `CompanionApp.kt` with `companion/src/main/kotlin/dev/miniapp/companion/OnlineParts.kt`
- Delete: the companion's launcher icon, `app_name` and `data_extraction_rules.xml`

**Produces:** `object OnlineParts { fun start(context: Context); fun platform(context: Context): PlatformLink; fun studio(context: Context): Studio }`, each made once per process from the application context.

- [ ] Make `companion` an Android library with the same build types and source sets, and add `implementation(project(":companion"))` to `:app`.
- [ ] Declare the processes in the app's manifest:

```xml
<uses-permission android:name="android.permission.INTERNET" />
<application ...>
    <processes>
        <deny-permission android:name="android.permission.INTERNET" />
        <deny-permission android:name="android.permission.RECORD_AUDIO" />
        <deny-permission android:name="android.permission.ACCESS_LOCAL_NETWORK" />
        <process android:process="${applicationId}" />
        <process android:process=":online">
            <allow-permission android:name="android.permission.INTERNET" />
            <allow-permission android:name="android.permission.RECORD_AUDIO" />
            <allow-permission android:name="android.permission.ACCESS_LOCAL_NETWORK" />
        </process>
    </processes>
```

- [ ] Give `android:process=":online"` to `StudioActivity`, `ConnectionsService`, `SetUpActivity`, `LicensesActivity`, `AssistantService`, `PanelService` and `NoRecognizer`. Everything else stays in the main process, including the `FileProvider`, since both processes share the files.
- [ ] Remove the `LAUNCHER` filter from `SetUpActivity`. Keep its `ASSIST` filter, or Android won't offer MiniApps as an assistant.
- [ ] Move the companion's other permissions, its `tools:node="remove"` lines and `network_security.xml` (with its debug version) to the app.
- [ ] In `PlatformApp`, make the injected fields `dagger.Lazy`. If `Application.getProcessName()` ends in `:online`, `onCreate` calls `OnlineParts.start(this)` and returns before touching any of them. Without this, `ChangeNotices` and the gateway open the database in both processes.
- [ ] `OnlineParts.start` calls `WebView.disableWebView()`, because no page belongs there and two processes can't share a WebView folder. It also calls `OkHttp.initialize(context)`: OkHttp normally gets its context from App Startup, which runs only in the main process.
- [ ] `StudioActivity` uses `OnlineParts` instead of casting its application.
- [ ] Build both variants: `./gradlew :app:assembleDebug :app:assembleRelease`. Commit.

Storage names were compared: preferences, folders and notification channels of the two apps don't clash.

### Task 4: Doors inside one app

**Files:**
- Modify: `Door.kt`, `StudioDoor.kt`, `CallerCheck.kt`, `Callers.kt`, `CompanionConnection.kt`, `CompanionBroker.kt`, `PlatformLink.kt`, `DoorClient.kt`, `AssistantService.kt`, `InstallActivity.kt`, `OpenStudio.kt`, and `AccessScreen.kt`, `LibraryScreen.kt`, `YouPlace.kt`, `PlatformUi.kt`, `Real.kt`, `Panel.kt`, `SetUpActivity.kt`
- Delete: `OtherApp.kt`
- Test: `CallersTest`, `CompanionConnectionTest`, `CompanionBrokerTest`, `BlockAnswersTest`, `CompanionServiceTest`, `AssistantBoundaryTest`

**Produces:** `Door.PACKAGE`, in place of `PLATFORM_PACKAGE` and `COMPANION_PACKAGE`. `CallerCheck.isOwn(uid: Int): Boolean` and `Callers.isOwn(uid: Int): Boolean`, both `uid == Process.myUid()`.

- [ ] Set `android:exported="false"` on the three door services, `InstallActivity` and `StudioActivity`, and delete the four signature permissions. Android then lets in nobody else.
- [ ] Turn the caller tests around: our own user ID is let in. Any other is refused, including another app with our signature and the isolated ID that a WebView renderer runs under. Keep the check on every call.
- [ ] Delete what can't happen any more: `Found.Missing`, `Found.OtherSigner`, `Found.OtherVersion`, `PlatformProblem.MISSING`, `OUTDATED` and `OTHER_SIGNER`, the version calls and every sentence about a missing or outdated MiniApps Assistant. Keep `Found.Unreachable` and `PlatformProblem.STOPPED`.
- [ ] `InstallActivity` checks who started it by package name. That is now our own: `callingPackage == packageName`. A start with no caller is still refused.
- [ ] `isFromCompanion` still accepts only our own packages authority. It must also accept only the `packages` path, because our own provider is now the one being asked. Add tests that a link to any other path is refused.
- [ ] Add to `CompanionServiceTest`: end the online process between two requests with `ActivityManager.killBackgroundProcesses` or `Process.killProcess` on its ID. The request under way ends as `Reply.Failed`, and the next one succeeds.
- [ ] Set-up copy: the title becomes "Assistant", and the choice reads "Choose MiniApps as the phone's digital assistant. It replaces the one you use now."
- [ ] Build, commit.

### Task 5: The build fails if the wall gets a hole

**Files:** modify `app/build.gradle.kts`, `tools/check.mjs`

- [ ] Replace `CheckNoInternet` with `CheckInternetIsSeparate`. Task names: `checkDebugInternetIsSeparate` and `checkReleaseInternetIsSeparate`. It parses the merged manifest as XML and fails unless all of these hold:
  - There is one `<processes>`, and it denies `INTERNET` by default.
  - It lists exactly two processes, the application ID and `:online`. Only `:online` allows `INTERNET`.
  - `<application>` has no `android:process`.
  - The components in `:online` are exactly the seven of Task 3.
- [ ] Add a check that `:companion`, `:assistant` and `:studio` don't depend on `:app`, directly or through another module.
- [ ] Try each rule by hand: break it, see the build fail, put it back. List what was tried in the PR.
- [ ] Use the new task names in `tools/check.mjs`, and drop `:companion:writeReleaseThirdPartyNotices`. The app's own notices now cover those libraries. Commit.

### Task 6: Move the tests that needed two apps

**Files:**
- Modify: `app/src/isolation/AndroidManifest.xml`, `ManifestTest.kt`, `CompanionServiceTest.kt`, `InstallScreenTest.kt`
- Move: `HandOverTest.kt` and `packages.mjs` from `companion/src/androidTest` to `app/src/androidTest`
- Create: `app/src/isolation/kotlin/dev/miniapp/platform/OfflineProbeService.kt`, `app/src/androidTest/kotlin/dev/miniapp/platform/OfflineProcessTest.kt`

- [ ] The test build keeps the internet in its main process, so that `NetworkIsolationTest` still tests our guards alone. Remove the three default denials there with `tools:node="remove"`. Give it a `network_security.xml` that allows plain text, because that file overrides `usesCleartextTraffic` and the control tests would fail.
- [ ] Give the test build a third process, `:offline`, which denies `INTERNET` as the shipped main process does. `OfflineProbeService` runs there and loads the probe's page in a WebView with none of our guards. Give that WebView its own data folder with `WebView.setDataDirectorySuffix("offline")`.
- [ ] `OfflineProcessTest`: nothing reaches the TCP and UDP listeners, and `OfflineCheck.isOffline` is true there. A control loads the same page in the main process, and it arrives.
- [ ] In the test build, `StudioActivity` runs in the main process (`tools:replace="android:process"`), because `ActivityScenario` can't start a screen of another process. `HandOverTest` therefore tests the hand-over and not the two processes. Task 7 covers those by hand.
- [ ] `CompanionServiceTest` no longer skips itself, since there is no second app to be missing.
- [ ] `ManifestTest`: open to others are only `MainActivity`, `SetUpActivity`, `NoRecognizer`, and the two services that need Android's `BIND_VOICE_INTERACTION`.
- [ ] Commit.

### Task 7: Documents, gate and hand check

**Files:** modify `README.md`, `companion/README.md`, `assistant/README.md`, `licenses/README.md`, `docs/RELEASE.md`, `docs/product/briefs/015-connections.md`, `tools/try.mjs`, `architecture/index.html`

- [ ] README: one app with an offline and an online part, and the limits from "What gets weaker". Remove the part about two apps with one key.
- [ ] `tools/try.mjs` installs one app. If `dev.miniapp.companion` is still there, it prints how to remove it, and says that its unfinished Studio chats and pairing go with it. It never removes it itself.
- [ ] Record in the architecture page what was built. D-096 becomes Accepted, and D-033 superseded, only if the owner confirms.
- [ ] Run the gate once: `node tools/check.mjs`, then `./gradlew :app:connectedIsolationAndroidTest` and `./gradlew :studio:connectedDebugAndroidTest`, one after the other.
- [ ] By hand, on a real phone with the debug build:
  - Update over an existing MiniApps. Saved data is still there.
  - Make an app: **+**, pair, build, install, open.
  - Allow the weather in a mini-app, and see a forecast.
  - Choose MiniApps as the assistant, restart the phone, and open the panel before opening MiniApps.
  - `adb shell ps -A | grep dev.miniapp` shows the main process and `:online`.
- [ ] Compare the size of the installed app with the two apps before, and the memory of both processes. Write both down in the PR.

## Order

Task 1 decides. Task 2 is useful whatever it says. Tasks 3 and 4 depend on each other and go to one writer. Tasks 5 and 6 follow, then 7.

## What is lost on phones that have both apps today

The pairing, unfinished Studio chats and assistant settings live in the old companion and are not carried over. Mini-apps and saved data are kept. Nothing has been released, so this affects only development phones. After a public release it would need a migration, which is the reason to do this before one.

## Not in this piece

Removing the older cloud assistant, renaming the `companion` module, encrypting the database, and iOS.
