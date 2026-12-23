# Design

**Status:** the project owner chose Blue pencil on 2026-12-22. Its exact values and components are still a draft until they are tried on a real phone.

| Open this | To see |
|---|---|
| [`index.html`](index.html) | All three directions, eight screens each, in light and dark, plus the clickable flow |
| [`flow.html`](flow.html) | Only the clickable flow |
| [`gallery.html`](gallery.html) | The gallery of mini-apps to start from: the undo notice, Drawer beside Index, live widgets on the homepage and their states, the full flow, other states, large text and reading order |
| [`DESIGN-SYSTEM.md`](DESIGN-SYSTEM.md) | Draft rules for Blue pencil |
| [`tokens.json`](tokens.json) | Draft values. `tokens.css` is generated from it |

The pages are single files that work offline. The apps, people and photo in them are invented, and the build and voice steps are scripted.

## Directions

1. **Blue pencil (chosen).** Blue is a draft, ink is real. Drafts in Studio and words being dictated are blue, and turn to ink when they are settled. Assistant changes save at once (D-036), so they are ink, with an undo notice.
2. **Plain words (not chosen).** The interface is a sentence, and the things in it are live. Strong for voice and approvals. Harder to translate and to scan.
3. **Clear case (not chosen).** Every app has a back you can see. Strong for showing data and access. Harder to keep fast and readable.

The screens for 2 and 3 still show the earlier idea of approving each assistant change. They are kept as a record.

## Gallery

**Status:** Drawer is chosen (D-038). Index is kept for comparison.

1. **Drawer (chosen).** Pictures first, on a two-column grid with a pin at every crossing.
2. **Index.** Words first, one list in large type, with the person's own idea as its first line.

Life in Pixels in this page is the real built app, kept in [`life-in-pixels/`](life-in-pixels/) with its [licenses](life-in-pixels/LICENSES.md). The page answers its platform calls from memory with invented days. Its manifest still calls it "Mood Year". The sixth mood in the changed copy is a small patch made by the page, not a run of the builder, and typing any change shows that same one. Its homepage widget is a design drawn by this page, not part of the real app. The other seven apps are plans and are marked that way.

## Editing

Change files in `src/` or `tokens.json`, then run:

```bash
node docs/design/build.mjs
```

The build fails if a text or control color in `tokens.json` drops below WCAG AA contrast.

## Fonts

All are under the SIL Open Font License 1.1, which allows bundling and embedding with the license text included. Checked against the Google Fonts repository on 2026-12-22. The files are its unmodified Latin subsets.

| Font | Used for | Source | License |
|---|---|---|---|
| Instrument Sans | Blue pencil, and these pages | [Instrument/instrument-sans](https://github.com/Instrument/instrument-sans) | [text](fonts/instrument-sans-OFL.txt) |
| Funnel Display | Plain words, and the sample Life in Pixels app | [Dicotype/Funnel](https://github.com/Dicotype/Funnel) | [text](fonts/funnel-display-OFL.txt) |
| Geist | Clear case | [vercel/geist-font](https://github.com/vercel/geist-font) | [text](fonts/geist-OFL.txt) |

Icons and illustrations were drawn for this project and are covered by its MIT license.
