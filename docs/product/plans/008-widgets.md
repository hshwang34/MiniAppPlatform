# Live widgets on the Board

**Status:** proposed, not started · **Decision:** D-060, instead of D-039's way of running · **Updated:** 2026-12-24

## What the owner decided
- Every app can be a widget. The tile shows a simpler version of the app, and a tap opens the app.
- The tile always shows the app's real current state. The last screen that was open is not good enough.
- No widget may affect another.

How to do that cheaply is proposed here. Nothing below has been built or measured on a phone.

## The idea: draw when something changes, don't keep running
An accurate tile doesn't need a running app. It needs a new picture each time the app's state changes, and the platform knows when that is: **everything an app saves goes through our gateway**, including changes by the assistant and undo.

1. Something is saved, the day changes, or the person switches dark mode, theme or text size.
2. The platform marks the pictures that are now out of date.
3. One hidden page, in a process of its own, opens that app's widget with its data, draws it, hands over the picture and is closed. Then it takes the next one.
4. The tile shows the new picture. Until then it shows the plain tile, never an old picture.

At rest nothing runs, so the number of apps on the homepage hardly matters. iPhone and Android widgets work in much the same way: the app's code runs for a moment, leaves a result, and the system shows it.

## Ways to do it

| | One hidden page draws all | The app describes a picture, the platform draws it | Every widget keeps running |
|---|---|---|---|
| **Looks like the app** | Yes, it is the same code | No. Only shapes the platform knows | Yes |
| **Accurate** | After each change | After each change, but a second version of the app that can disagree with it | Always |
| **Memory at rest** | Almost none | Almost none | About 78 MB each, measured in the emulator |
| **100 apps** | Should be fine | Should be fine | Not possible |
| **Touch and movement** | No, a tap opens the app | Declared buttons only | Yes |
| | **Recommended** | | Later, for the one or two widgets that need it |

While it draws, the hidden page may need 100 to 250 MB and 0.1 to 0.5 seconds for each tile. These are estimates from reading, not measurements.

## What an app has to provide
- One drawing of its state, `Widget({ items, now })`, worked out only from what is saved and the time. It has no buttons and saves nothing.
- The app shows the same drawing at the top of its own first screen. So there is one version, the app and its tile can't disagree, and the builder's checks already cover it.
- 16 of the 20 demo apps are written this way. The four older ones aren't, and keep the plain tile until they are changed.

## Time
- Day changes are redrawn by the platform.
- A widget that depends on the hour, such as a countdown, has to say when it next changes. It doesn't show seconds.

## Limits
- Every limit of a mini-app page holds: no internet (D-019), only its own app's data, no phone features.
- **Read only.** The platform refuses every write from a widget. This needs automated tests.
- A widget that is stuck is stopped after a few seconds and tried once more. Then its tile is plain until the app is updated. It delays the others by those seconds and doesn't change them.
- While a mini-app or an assistant's tool is running, drawing waits.
- The name and the access button always come from the platform, outside the picture.

## Test first
A small prototype, on a real phone, before anything is built into the product:
- **Taking the picture.** Android's simple way to copy a web page into a picture is outdated, and Chromium warns that it can be wrong. The supported way is to show the page on a hidden display. Check fonts, SVG and dark mode.
- **Time and memory** for 20 and for 100 tiles, and battery over a day.
- **Keeping apps apart.** Chromium's documents say that each WebView profile gets its own process, and our pages already use one profile for each app. If that holds, a stuck widget can't stop another, and D-039's separate Android processes aren't needed. Our earlier test had no profiles.
- **Closing.** Whether the page's process really ends each time.

If the pictures aren't right on real phones, the fallback is D-039: up to four running widgets, each in its own process, and pictures for the rest.

## Sources
- [Apple: Keeping a widget up to date](https://developer.apple.com/documentation/widgetkit/keeping-a-widget-up-to-date)
- [Android: JavaScriptEngine](https://developer.android.com/jetpack/androidx/releases/javascriptengine)
- [Chromium: WebView renderer processes](https://chromium.googlesource.com/chromium/src/+/HEAD/android_webview/renderer/README.md)
- [Chromium: software drawing is deprecated](https://chromium.googlesource.com/chromium/src/+/HEAD/android_webview/docs/software_draw_deprecated.md)
- Our test with four widgets: `spikes/widget-isolation/README.md`
