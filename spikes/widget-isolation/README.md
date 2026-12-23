# Widget isolation probe (throwaway)

Tests D-039: can several mini-app widgets run on the homepage without affecting each other? Not product code.

## What it does

Four small web pages count five times a second and log each step. The app runs them in two ways:

- **shared**: four WebViews in the app's own process, as Android does by default
- **split**: each WebView in its own Android process. `SurfaceControlViewHost` shows it on the board, which passes touches to it

Then widget 1 enters an endless loop and is stopped. In `split`, the whole process of widget 2 is killed as well.

## Result (2026-12-22, one run, emulator only)

Android 17 emulator, arm64. Steps counted in two seconds, where about 10 is healthy:

| | Shared: widgets 0, 1, 2, 3 | Split: widgets 0, 1, 2, 3 |
|---|---|---|
| Healthy | 10, 11, 11, 11 | 11, 10, 11, 11 |
| Widget 1 loops | **0, 0, 0, 0** | 11, 0, 11, 11 |
| Widget 1 is stopped | **0, 0, 0, 0** (all four pages closed) | 10, 0, 10, 10 |
| Widget 2's process is killed | Not run | 10, 0, 0, 10 |
| Tap on widget 0 | Not seen in the log, not investigated | Worked before and during the loop |
| First count after start | 0.3 to 0.5 s | 0.6 to 1.2 s |
| Memory for everything (PSS) | About 130 MB | About 340 MB, or 78 MB for each widget |

In `split`, a stopped widget and a killed one kept showing their last picture.

## What this means

- A process for each widget keeps a broken one from affecting the others.
- Memory limits how many can run at once. Android also needs these processes listed in the manifest, so their number is fixed when the platform is built.
- Google advises most apps to keep WebView in one process, so this needs care on updates.

Not tested: a real phone, more than four widgets, scrolling, battery, the platform's page guards, or saved data.

## Run it

`./build.sh`, then `./run.sh <adb name> <folder for screenshots>`. Set `JAVA_HOME` and `ANDROID_HOME`. It uninstalls itself.
