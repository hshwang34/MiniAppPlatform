# Draft design system: Blue pencil

**Status:** Blue pencil is the chosen direction. The rule below follows D-036, which lets the assistant save without asking first. Values, components and timings are a first draft, to be adjusted after testing on a real phone.

## The rule

**Blue is a draft. Ink is real.** Blue appears in two places only: drafts in Studio, and words still being dictated. It is never decoration.

| Blue | Ink |
|---|---|
| Words still being dictated | Words in the message field |
| Rough layouts | The chosen, built app |
| Parts of a build that have not passed their checks | Parts that have |
| The new part in a changed copy | Everything the assistant saves |

- An assistant change is saved at once, so it is never blue. The undo notice is ink.
- The only blue control is the Stop button shown during dictation, because those words are not settled yet.
- Selected states, links, ordinary buttons and the focus ring use ink.
- Never rely on blue alone. A draft also has construction lines that run past its corners, and says "Draft" in words.

## Values

[`tokens.json`](tokens.json) is the source. The build writes [`tokens.css`](tokens.css) and checks contrast.

### Color roles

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

Turn off Material dynamic color in the platform. Wallpaper blue would break the rule.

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
| A draft in Studio passes its check | `inkIn`, 480 ms: lines pull back to the edge, then fill | None |
| The assistant saves a change | The notice rises, `move`, 240 ms | `CONFIRM` |
| Undo | The notice changes its words in place | `CONFIRM` |
| Undo is not possible | The notice changes its words in place | `REJECT` |
| A build needs a decision | None | `REJECT`, only while the screen is open |

With reduced motion, the final state appears at once. No sounds by default. These timings are starting points and have not been felt on a phone.

## Components

| Component | Rules |
|---|---|
| **App tile** | Spans 2 or 4 of 4 columns. The app owns everything inside. The platform owns the outline shape and the caption below: name, then one live fact. |
| **Draft frame** | Square, 1.5 dp lines that overrun corners by 9 dp. Wraps any draft in Studio. Never used for an assistant change. |
| **Main button** | 56 high, full width, ink. One per screen, at the bottom. |
| **Quiet button** | Same size, outlined with `control`. |
| **Composer** | Photo, dictate, send. While dictating, the microphone becomes a wide Stop button and new words are blue. Nothing sends by itself. |
| **Choice chips** | Studio's questions come with tappable answers. Typing always works too. |
| **Layout picker** | Two or three drafts that differ in structure, not color. Each has a name and one honest trade-off. |
| **Part editor** | Pick one part, change it, see it at once. Nothing else moves. Undo is always visible. |
| **Build checks** | Named by what the person gets. A check turns to ink only when it has really passed. Never show a made-up percentage. |
| **Build problem** | What is wrong, shown on the app itself, what still works, and at most two fixes. The last working version stays usable. |
| **Assistant panel** | Bottom sheet over any app. What it heard, what it did, then the undo notice. If access is off, it says so and links to the setting. |
| **Undo notice** | See below. |
| **History entry** | One entry per task: what happened, the app, who did it, when, and every item it changed. One Undo for the whole task. Afterwards the title is struck through and the entry says "Undone". |
| **Access switches** | "Can read" and "Can make changes" are separate, and both start off. The second says "They save at once. You can undo the last task." |

Installing an app and turning on access still ask first.

## Undo notice

The assistant saves without asking (D-036), so this notice is the main protection for a person's data. It has to be easy to see and hit without being loud.

**Settled:** changes save at once, the notice names the change, and one Undo reverses the whole task.

**Suggested:**

- **Look.** Filled with `ink`, with a 2 dp ring in `sheet`. One of the two always stands out from the app behind it, light or dark. No red, not even for a deletion, because the words carry that.
- **Words.** The change first, then the app: "Deleted 3 days", "from Life in Pixels". Count the items when there is more than one. The platform writes this from the saved change. It never uses text from the mini-app or the model, so neither can hide a deletion.
- **Undo.** At least 96 by 56 dp, on the right. At 150% text and above it moves below the words and takes the full width. The words are never cut short.
- **Place.** 12 dp from the sides, above the navigation bar and the keyboard. Touches outside it go to the app behind.
- **Time.** 10 seconds for an addition or edit. A deletion stays until the person undoes it, swipes it away or asks for something else. Never shorter than the time set in Android's accessibility settings, and the clock stops while a finger or screen reader is on it.
- **One at a time.** A new task replaces the notice. The earlier task is still in the history.
- **After Undo.** "3 days are back" for 4 seconds, with no button. If something has changed since, nothing is undone: "Couldn't undo", the reason, and a button to the history.
- **Screen readers.** Announced politely, words before button. The button reads "Undo. Deleted 3 days, from Life in Pixels".

**What it needs from the app**

- One id for everything a request changes, across several tool calls and apps. Today each saved change has its own Undo.
- Undo by task: all of it or none of it.
- A window that outlives the assistant panel. While the assistant session is open, its own window can show the notice and let other touches through. Once the session closes, Android removes that window, so a silent notification with the same Undo is a sensible backup. It needs notification permission. Neither has been tried on a phone.
- The history mockup quotes the request ("You asked: ..."). That means storing the person's words, which is a separate decision. The entry works without that line.

## Gallery

Drawer is the chosen layout (D-038). The rules below are still a first draft.

| Component | Rules |
|---|---|
| **Entry box** | First on the screen and always in reach while the gallery scrolls. One tap to type, add a photo or dictate. |
| **Grid pin** | A 4 dp dot in `control` where the gallery's rows and columns cross. Decoration, so screen readers skip it. |
| **App card** | An app tile in its gallery form. See the next section. |
| **App page** | Pictures, one sentence, questions to ask, what it keeps. "Try it" and "Make it yours" stay at the bottom. Questions that change something say "Saves at once, with Undo". |
| **Trial** | The real app on sample days, with a line that says nothing is kept. Assistant changes save to the sample days at once and show the normal undo notice. |
| **Copy** | Starts empty, with its own data and assistant access off. The original never changes. |
| **Change to a copy** | The existing parts are shown in their own colors. Only the new part is a draft. |

At large text the grid becomes one column. A card already copied says "You have a copy", and its page offers "Open yours" first.

## App tile: Board and Drawer

The homepage (Board) and the gallery (Drawer) use one tile component with two forms.

**The same in both:** the picture area, 20 dp corners, a hairline outline, 2 or 4 of 4 columns, 12 dp gaps, the name style, one tap target that opens the app, and one column at large text.

| | Board: yours | Drawer: to start from |
|---|---|---|
| **Surface** | A solid `sheet` card around everything | None. The picture lies bare on the background |
| **Text** | Inside the card: name, then a fact such as "355 saved items" | Under the picture: name, then a question in quotes |
| **Pins** | None | At every crossing |
| **Extra control** | Access button | None, because nothing is yours yet |
| **Without a picture** | A plain card with its text | Not allowed. Every gallery app has a picture |
| **Status** | None | "Planned" or "You have a copy" |
| **Order and size** | Chosen by the person, and nothing moves by itself | Chosen by the gallery |
| **Top and bottom of the screen** | "Your apps", with "Make an app" at the bottom | The text box, always in reach at the top |

In code, share the picture area and the size rules. Let the two forms pass their own text and extra control, so that the shared part never asks which screen it is on.

The Board has no picture yet and today draws the plain card. The app's current "1 saved item" text and 120 and 168 dp minimum heights fit this design.

### Live pictures (proposed)

The homepage must not run a mini-app's code. Two ways to show a live picture without doing that:

| | 1. Describe it (recommended) | 2. Keep a snapshot |
|---|---|---|
| **How** | The app's package lists what to show, such as "squares by day, colored by mood". The platform reads the saved items and draws it | When the person leaves the app, the platform saves a picture of its screen and shows that |
| **Up to date** | Always, even after the assistant changes or undoes something | Only since the app was last open. Wrong after an assistant change, at midnight and after switching to dark mode |
| **Looks like the app** | Partly. Only the shapes the platform supports | Exactly |
| **Privacy** | Shows only the fields the description names, which the platform can list when the app is installed | Shows whatever was on screen, including private notes |
| **Screen readers and large text** | Real text, so both work | A flat picture, so neither does |
| **Safety** | Check the description strictly: known shapes only, limits on items and text length, no links | The app could draw something misleading. It stays inside its tile, under a name the platform writes |
| **Work** | Design and test each shape. Start with three: day squares, a big number, a short list | Smaller to build, plus storage and clean-up |

Recommendation: build 1, and keep the plain card for apps that describe nothing. A saved picture is a poor fit now that the assistant can change data without opening the app. If 2 is ever used, delete the picture whenever that app's data changes.

## Mini-apps

A mini-app should feel at home without looking like the platform. The React starter template imports `tokens.css` and may override color, type and shape inside its own frame.

**Fixed by the platform:** the frame, the back button, the caption, access screens, the undo notice and the draft style. The platform draws every notice and access question itself, outside the mini-app, so generated code cannot alter one. A mini-app may not use the draft frame.

**Defaults an app can change:** colors, fonts from an approved list of open fonts, corners, layout, illustration.

**Checked in every build:**
- Text contrast of at least 4.5 to 1, or 3 to 1 for large text and controls.
- Touch targets of at least 48 dp.
- Works at 200% text size without losing content or actions.
- Follows light, dark and reduced motion.
- Color never carries meaning alone. Life in Pixels names each mood when a month is open and to screen readers, because its year view is a picture first.

## Large text

Test every screen at 200%. Illustrations shrink first, then secondary notes go. Words and actions stay. Main actions stay pinned while the content above scrolls. Titles grow more slowly than body text.

## Words

- Use sentence case and short, plain sentences. Say "you". No exclamation marks.
- Use American spelling in everything a person reads: "color", "gray".
- Name the thing: "Open Life in Pixels", not "Continue".
- After an assistant change, say what happened in the past tense: "Deleted 3 days". Never "Success" or "Done!".
- Say what happened, then what to do. Don't apologise. "Days are too small to tap. How should picking a day work?"
- Never claim more than is true. "4 of 5 checks passed", not "Almost done".
- Studio says "layout", "change" and "build". It never says prompt, generate, deploy, token, manifest or agent.
- The assistant speaks as "I". The rest of the app does not.

| Instead of | Write |
|---|---|
| Generation failed | Days are too small to tap |
| Permission denied | Assistant access is off for this app |
| Deployed successfully! | It's ready |
| Changes applied | Deleted 3 days from Life in Pixels |
| Can suggest changes | Can make changes |

## Checked so far

Mockups viewed at phone width in light and dark, and at 200% text. Token contrast is checked by the build. The gallery flow was clicked through by a script at 100%, 130% and 200% text, with no target under 48 px and no main action off screen. In "Try it", a change and a three-day deletion were saved to the real Life in Pixels app and undone, and its counts returned to where they started. Not checked: a real Android phone, the notice over other real apps, TalkBack, haptics, or text in other languages.
