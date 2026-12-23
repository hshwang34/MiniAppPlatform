# Design

**Status:** the project owner chose Blue pencil on 2026-12-22. Its exact values and components are still a draft until they are tried on a real phone.

| Open this | To see |
|---|---|
| [`index.html`](index.html) | All three directions, eight screens each, in light and dark, plus the clickable flow |
| [`flow.html`](flow.html) | Only the clickable flow |
| [`DESIGN-SYSTEM.md`](DESIGN-SYSTEM.md) | Draft rules for Blue pencil |
| [`tokens.json`](tokens.json) | Draft values. `tokens.css` is generated from it |

Both pages are single files that work offline. The apps, people and photo in them are invented, and the build and voice steps are scripted.

## Directions

1. **Blue pencil (chosen).** Blue is a draft, ink is real. Anything not yet decided is drawn in blue and turns to ink when the person approves it.
2. **Plain words (not chosen).** The interface is a sentence, and the things in it are live. Strong for voice and approvals. Harder to translate and to scan.
3. **Clear case (not chosen).** Every app has a back you can see. Strong for showing data and access. Harder to keep fast and readable.

## Editing

Change files in `src/` or `tokens.json`, then run:

```bash
node docs/design/build.mjs
```

The build fails if a text or control colour in `tokens.json` drops below WCAG AA contrast.

## Fonts

All are under the SIL Open Font License 1.1, which allows bundling and embedding with the license text included. Checked against the Google Fonts repository on 2026-12-22. The files are its unmodified Latin subsets.

| Font | Used for | Source | License |
|---|---|---|---|
| Instrument Sans | Blue pencil, and these pages | [Instrument/instrument-sans](https://github.com/Instrument/instrument-sans) | [text](fonts/instrument-sans-OFL.txt) |
| Funnel Display | Plain words, and the sample Life in Pixels app | [Dicotype/Funnel](https://github.com/Dicotype/Funnel) | [text](fonts/funnel-display-OFL.txt) |
| Geist | Clear case | [vercel/geist-font](https://github.com/vercel/geist-font) | [text](fonts/geist-OFL.txt) |

Icons and illustrations were drawn for this project and are covered by its MIT license.
