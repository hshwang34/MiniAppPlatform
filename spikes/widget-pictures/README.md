# Widget pictures probe (throwaway)

Tests D-060: can one hidden page draw every app's widget when something changes, and leave nothing running? Not product code.

## What it does

A homepage with 16 tiles, one for each demo app in `gallery/apps`. Each tile is the app's own `Widget` drawing, made from the app's example data.

- `web/build.mjs` makes a page with only the widget for each app, and five states to step through.
- `Painter` runs in a process of its own. It opens one page at a time on a hidden display, waits until the page has drawn exactly this state, hands over the picture and ends the page's process. Three seconds after the last picture, it ends too.
- `Home` never runs a web page. It shows pictures and one line of text, and keeps the pictures for the next start.

A tap on a tile changes the app's data, as a save would. In the product a tap opens the app.

## Result (2026-12-24, emulator only)

Android 17 emulator, arm64, on a Mac. A phone may be slower.

| | Measured |
|---|---|
| Change until the new tile shows, nothing running before | 0.9 to 1.2 s |
| The same while the painter is still there | 0.25 s in the middle of 10 |
| The same while 40 other tiles wait | 0.45 s (one try), because the newest change goes first |
| First 16 tiles | About 5 s |
| 100 tiles | 23 s. Each 0.2 s in the middle, 95% within 0.25 s |
| Memory at rest | 51 MB for the homepage. No painter and no page process |
| Memory while drawing (PSS) | 160 to 190 MB on top, in three samples while drawing 100 tiles |
| Opening the homepage again | Tiles come from saved pictures. Nothing is drawn |

- **The pictures are right.** All 16 were compared with the simple way of copying a page (`View.draw`): under 1% of pixels differ clearly. Fonts, SVG, dark mode and text at 200% were looked at. The simple way worked here too, but Chromium calls it deprecated.
- **A stuck widget stops only itself.** One with an endless loop was ended after 4 s, and the next tiles were drawn as usual.
- **A hostile widget doesn't hold up the others.** A 5 MB label is cut to 200 characters. If the painter dies on a widget, that one is tried once more and then left out.
- **Profiles keep apps apart.** With a profile each, one page looped and the other kept counting (40 steps in 2 s). With one shared profile, both stopped (0 and 0).

## What we learned

- **The page's process has to be ended on purpose.** Closing the page isn't enough: about 60 processes were alive while drawing 100 tiles. With `terminate()` there were 2 at most in the samples.
- **One shared page for all apps** is twice as fast (0.1 s) but grew to 286 MB, and gives up the separation between apps. Not worth it.
- A saved picture is right only for the same data, size, dark mode **and text size**.
- **A countdown stands still.** Tea Timer shows the moment it was drawn.

Not tested: a real phone, battery, the platform's page guards, the gateway and its read-only rule, a new day, or Android ending the painter when memory is short. Every test page leaves a browser profile on the disk.

## Run it

Needs the demo apps, which aren't in this repository, `npm ci` in `builder/toolchain`, and one Gradle build of the project for the libraries. Set `JAVA_HOME`, `ANDROID_HOME` and, if needed, `NODE`.

`./build.sh`, then `./run.sh <adb name> <folder for results> <part>`. The parts are listed in `run.sh`. Remove it with `adb uninstall dev.miniapp.widgetpictures`.
