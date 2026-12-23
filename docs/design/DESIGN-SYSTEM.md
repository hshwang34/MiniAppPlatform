# Draft design system: Blue pencil

**Status:** Blue pencil is the chosen direction. The rule below is settled. Values, components and timings are a first draft, to be adjusted after testing on a real phone.

## The rule

**Blue is a draft. Ink is real.** Blue means "not decided yet, and waiting for you". It is never decoration.

| Blue | Ink |
|---|---|
| Words still being dictated | Words in the message field |
| Rough layouts | The chosen, built app |
| Parts of a build that have not passed their checks | Parts that have |
| A change the assistant suggests | A change the person approved |

- The button that approves an assistant change is filled blue. The only other blue control is the Stop button shown during dictation, because those words are not settled yet.
- Selected states, links and ordinary buttons use ink. The focus ring borrows the dark blue, because focus is also "not chosen yet".
- Never rely on blue alone. A draft also has construction lines that run past its corners, and says "Draft", "Add" or "Nothing is saved" in words.

## Values

[`tokens.json`](tokens.json) is the source. The build writes [`tokens.css`](tokens.css) and checks contrast.

### Colour roles

| Token | Compose (Material 3 role) | React |
|---|---|---|
| `board` | `background`, `surface` | `var(--board)` |
| `sheet` | `surfaceContainer` | `var(--sheet)` |
| `sheetInset` | `surfaceContainerHigh` | `var(--sheet-inset)` |
| `ink` / `sheet` | `primary` / `onPrimary`, also `onSurface` | `var(--ink)` |
| `inkSoft` | `onSurfaceVariant` | `var(--ink-soft)` |
| `control` | `outline` | `var(--control)` |
| `line` | `outlineVariant` | `var(--line)` |
| `draftFill` / `onDraft` | `tertiaryContainer` / `onTertiaryContainer` | `var(--draft-fill)` / `var(--on-draft)` |
| `draftText` | `tertiary` | `var(--draft-text)` |
| `draftLine` | Custom, through a `CompositionLocal` | `var(--draft-line)` |
| `danger` | `error` | `var(--danger)` |

Turn off Material dynamic colour in the platform. Wallpaper blue would break the rule.

### Type

One family, Instrument Sans. Weight and size carry hierarchy. The narrow width is only for tile captions and notes on a draft. It covers Latin, so other scripts fall back to Noto Sans. In Compose, set the axes with `FontVariation.Settings`, which needs Android 8 or later.

### Shape and space

- Tiles 20, sheets 24, buttons 16, chips 14. Drafts and checks have square corners.
- Space in steps of 4. Screen margin 16, gap between tiles 12.
- No shadows. Layers separate by tone.

### Motion, touch feel and sound

| Moment | Motion | Haptic (`HapticFeedbackConstants`) |
|---|---|---|
| Selecting | `tap`, 120 ms | `CLOCK_TICK` |
| Opening a sheet | `move`, 240 ms | None |
| Approving a change | `inkIn`, 480 ms: lines pull back to the edge, then fill | `CONFIRM` |
| Declining or undoing | `move`, 240 ms | None |
| A build needs a decision | None | `REJECT`, only while the screen is open |

With reduced motion, the final state appears at once. No sounds by default. These timings are starting points and have not been felt on a phone.

## Components

| Component | Rules |
|---|---|
| **App tile** | Spans 2 or 4 of 4 columns. The app owns everything inside. The platform owns the outline shape and the caption below: name, then one live fact. |
| **Draft frame** | Square, 1.5 dp lines that overrun corners by 9 dp. Wraps any draft, from a tile to an assistant suggestion. |
| **Main button** | 56 high, full width, ink. One per screen, at the bottom. |
| **Quiet button** | Same size, outlined with `control`. |
| **Approve button** | Main button in `draftFill`. Only for an assistant change. |
| **Composer** | Photo, dictate, send. While dictating, the microphone becomes a wide Stop button and new words are blue. Nothing sends by itself. |
| **Choice chips** | Studio's questions come with tappable answers. Typing always works too. |
| **Layout picker** | Two or three drafts that differ in structure, not colour. Each has a name and one honest trade-off. |
| **Part editor** | Pick one part, change it, see it at once. Nothing else moves. Undo is always visible. |
| **Build checks** | Named by what the person gets. A check turns to ink only when it has really passed. Never show a made-up percentage. |
| **Build problem** | What is wrong, shown on the app itself, what still works, and at most two fixes. The last working version stays usable. |
| **Change preview** | App, date, old value, new value, note. Then Add and Don't add. Can be shown in place inside the app. |
| **Assistant panel** | Bottom sheet over any app. What it heard, then the draft. If access is off, it says so and links to the setting. |
| **Access switches** | "Can read" and "Can suggest changes" are separate, and both start off. |

## Gallery (proposed)

| Component | Rules |
|---|---|
| **Entry box** | First on the screen and always in reach while the gallery scrolls. One tap to type, add a photo or dictate. |
| **Grid pin** | A 4 dp dot in `control` where the gallery's rows and columns cross. Decoration, so screen readers skip it. |
| **App card** | The app's own picture, its name, and one question it can answer, in quotes. The whole card is one button. The card's outline is the only platform colour on the picture. |
| **App page** | Pictures, one sentence, questions to ask, what it keeps. "Try it" and "Make it yours" stay at the bottom. Things the assistant would change say "You approve it first". |
| **Trial** | The real app on sample days, with a line that says nothing is kept. Suggested changes use the normal change preview. |
| **Copy** | Starts empty, with its own data and assistant access off. The original never changes. |
| **Change to a copy** | The existing parts are shown in their own colours. Only the new part is a draft. |

At large text the grid becomes one column. A card already copied says "You have a copy", and its page offers "Open yours" first.

## Mini-apps

A mini-app should feel at home without looking like the platform. The React starter template imports `tokens.css` and may override colour, type and shape inside its own frame.

**Fixed by the platform:** the frame, the back button, the caption, access screens, change previews and the draft style. The gateway draws every preview and approval itself, outside the mini-app, so generated code cannot imitate or alter one. A mini-app may not use the draft frame.

**Defaults an app can change:** colours, fonts from an approved list of open fonts, corners, layout, illustration.

**Checked in every build:**
- Text contrast of at least 4.5 to 1, or 3 to 1 for large text and controls.
- Touch targets of at least 48 dp.
- Works at 200% text size without losing content or actions.
- Follows light, dark and reduced motion.
- Colour never carries meaning alone. Life in Pixels names each mood when a month is open and to screen readers, because its year view is a picture first.

## Large text

Test every screen at 200%. Illustrations shrink first, then secondary notes go. Words and actions stay. Main actions stay pinned while the content above scrolls. Titles grow more slowly than body text.

## Words

- Use sentence case and short, plain sentences. Say "you". No exclamation marks.
- Name the thing: "Add to Life in Pixels", not "Confirm".
- The button and the result match: "Add" leads to "Added".
- Say what happened, then what to do. Don't apologise. "Days are too small to tap. How should picking a day work?"
- Never claim more than is true. "4 of 5 checks passed", not "Almost done".
- Studio says "layout", "change" and "build". It never says prompt, generate, deploy, token, manifest or agent.
- The assistant speaks as "I". The rest of the app does not.

| Instead of | Write |
|---|---|
| Generation failed | Days are too small to tap |
| Permission denied | Assistant access is off for this app |
| Deployed successfully! | It's ready |
| Are you sure? | Nothing is saved until you tap Add |

## Checked so far

Mockups viewed at phone width in light and dark, and this direction at 130% and 200% text. Token contrast is checked by the build. The clickable flow was run from start to finish with no target under 48 px and no main action off screen. Not checked: a real Android phone, TalkBack, haptics, or text in other languages.
