# Live widgets on the Board

**Status:** built and tried in an emulator, not yet on a phone · **Decisions:** D-060, D-098 (the widget's design and checks), D-099 (how Home draws it), D-101 (the phone's home screen), D-102 (buttons) · **Updated:** 2026-12-28

## What is built (2026-12-27)
- The builder makes the app first. Once it passes, the agent gets a picture of its first screen and writes `src/Widget.tsx`, which has its own checks and repairs. If no widget passes, the app is handed over without one. The design rules are in `builder/template/WIDGET.md`: one personality in all widgets, and a world of its own for each, such as a fish tank, a departure board or an old computer. The agent studies the library in `builder/worlds/` (31 worlds, eight with a finished example), names three ideas and chooses one that no other app of the person has.
- Home draws each widget in the main process, one at a time, and keeps the picture. It never draws beside an app someone can see. An app that is out of sight stays open, and widgets are drawn meanwhile in a browser profile of their own.
- A widget can go on the phone's home screen. The person picks the app from pictures of its widgets, and a tap opens the app. Two cells by two are higher there than a tile on Home, so the builder checks and shows each small widget in that box too.
- A widget may have up to four buttons. A press runs the app's own code in the same hidden page, saves everything at once as the person's change, and draws the widget anew. It works on Home and on the phone's home screen without opening the app, and Activity can undo it.
- Different from the idea below: there is no process of its own for drawing, an older picture of the same size and light or dark is shown dimmed while a new one is drawn, and the widget is a design of its own, not the first screen's drawing.
- The unit tests, the builder's tests and the tests in an emulator pass. Nothing has run on a phone, and no real AI has made a widget yet.
- 16 of the 20 demo apps in `gallery/` have a widget. The four older ones keep the picture of their last screen.

## What the owner decided
- Every app can be a widget. The tile shows a simpler version of the app, and a tap opens the app.
- The tile always shows the app's real current state. The last screen that was open is not good enough.
- No widget may affect another.

How to do that cheaply is proposed here. A throwaway prototype with 16 of the demo apps works in the emulator (`spikes/widget-pictures/`). Nothing is in the product, and nothing has been measured on a phone.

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
| **Memory at rest** | None, measured in the emulator | Almost none | About 78 MB each, measured in the emulator |
| **100 apps** | Works: 23 seconds to draw all, once | Should be fine | Not possible |
| **Touch and movement** | No, a tap opens the app | Declared buttons only | Yes |
| | **Recommended** | | Later, for the one or two widgets that need it |

While it draws, the hidden page needed 160 to 190 MB while drawing 100 tiles, and about 0.2 seconds for each tile. A single change with nothing running took 0.9 to 1.2 seconds to show, mostly for starting up. All measured in the emulator.

## What an app has to provide
- One drawing of its state, `Widget({ items, now })`, worked out only from what is saved and the time. It saves nothing. (Since D-102 it may have buttons, whose code is separate.)
- The app shows the same drawing at the top of its own first screen. So there is one version, the app and its tile can't disagree, and the builder's checks already cover it.
- 16 of the 20 demo apps are written this way. The four older ones aren't, and keep the plain tile until they are changed.

## Time
- Day changes are redrawn by the platform.
- A widget that depends on the hour, such as a countdown, has to say when it next changes. It doesn't show seconds: in the prototype, Tea Timer's countdown stood still. It should say "Ready at 8:01" instead.

## Limits
- Every limit of a mini-app page holds: no internet (D-019), only its own app's data, no phone features.
- **Read only while it is drawn.** The platform refuses every write then. Only a press by the person may save. Automated tests cover both.
- A widget that is stuck is stopped after a few seconds and tried once more. Then its tile is plain until the app is updated. It delays the others by those seconds and doesn't change them.
- While a mini-app or an assistant's tool is running, drawing waits.
- What a widget says about itself is cut to a short length, and every drawing gets an answer, so no widget can hold up the others. This needs automated tests.
- The name and the access button always come from the platform, outside the picture.

## What the prototype showed
In the emulator, on 2026-12-24. The numbers are in `spikes/widget-pictures/README.md`.
- **Pictures.** All 16 are right, with fonts, SVG, dark mode and large text. They are taken from a hidden display, the supported way.
- **Keeping apart.** With one WebView profile for each app, a stuck widget didn't stop another. With one shared profile it did. So D-039's separate Android processes aren't needed.
- **Closing.** The page's process doesn't end by itself soon enough. It has to be ended after each picture, or they pile up.
- **Order.** What someone just changed has to be drawn first.
- **Saved pictures** are right only for the same data, size, dark mode and text size.

## Still to test
- **A real phone:** time, memory and battery over a day.
- The page guards, the read-only rule and the day change, which come with the real gateway.

If the pictures aren't right on real phones, the fallback is D-039: up to four running widgets, each in its own process, and pictures for the rest.

## Sources
- [Apple: Keeping a widget up to date](https://developer.apple.com/documentation/widgetkit/keeping-a-widget-up-to-date)
- [Android: JavaScriptEngine](https://developer.android.com/jetpack/androidx/releases/javascriptengine)
- [Chromium: WebView renderer processes](https://chromium.googlesource.com/chromium/src/+/HEAD/android_webview/renderer/README.md)
- [Chromium: software drawing is deprecated](https://chromium.googlesource.com/chromium/src/+/HEAD/android_webview/docs/software_draw_deprecated.md)
- Our test with four widgets: `spikes/widget-isolation/README.md`
