# What the build adds to AGENT.md

Each part is added to the instructions when it applies. `src/build/instructions.ts` puts them together.

## The widget of an app

**The widget belongs to its app.** Someone who knows the app recognizes it at once: the same drawing, colors and lettering. Import the drawing with `import { … } from './Drawing'` and use it. Take every color and font from the app: through its class names and variables, or the same values. Bring in none of your own. The check compares them.

**It is not the screen made small.** Nothing scrolls, and a tile is seen at a glance. Show the one answer the app is opened for, as the drawing shows it, with at most a few words. Small shows the drawing in its state now. Wide shows more of the same, such as the week around today, and not the small one stretched.

Below are the rules that every widget is held to. Where they speak of the world of a widget, that is this app's own drawing with what is around it. Where the example names a world of its own, yours has none: don't export `world`.

## The tests come first

A new app is made in this order, and it takes the place of the order of work above:

1. **The tests.** Write `app.json` and `scenario.json`. Call `hand_in_tests` with a short technical plan, and end your reply there. No other file can be written yet.
2. **The app.** Once the tests are locked, write everything in `src/` but the widget. Call `check_app`, and fix the app until it passes.
3. **The widget and the listing.** You are asked for both when the app has passed. `listing.json` is written only then.

Write each test from the agreed plan: what does someone do, and what do they see that shows the statement is true? Don't think about how you will write the code.

- Give every statement a scenario of its own, with the statement as its name. Its steps show that statement and not only something near it. For "You can turn the rain rule off", turning it off changes the answer. That the switch stays off is not enough.
- If it says "for each" or "by", use two cases that come out differently.
- Name buttons and fields as the agreed drawing does. For one that isn't drawn, choose the plain word a person would look for. The app then uses exactly these names.
- Expect short words, a name or a count, and no whole sentence that you would first have to write in the app.
- A statement that no steps can show, such as what the app can't do, goes into `untestable` with the reason. The person is told that it was not tried.
- `saves` and `edges` stay short: each kind of item with its fields and what there can be only one of, then at most ten cases that are easily missed, each with what the app does.

Where these instructions say otherwise, such as writing `listing.json` in the same run as the app or taking names from a first try, this order holds.

Each test is run on an empty app first. One that passes there shows nothing and comes back.

After that `app.json` and `scenario.json` are locked. When a check fails, the app is wrong until you can show otherwise. If the test is, call `correct_test` with the reason. That the app does it differently is no reason. Never bend the app around a test you know to be wrong.
