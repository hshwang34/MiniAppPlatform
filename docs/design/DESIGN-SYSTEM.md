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

## Motion

Motion says where something came from, what changed, or that work is going on. If it says none of these, leave it out.

**Rules**

- **Never in the way.** A tap works while something still moves. What travels uses a spring, so a second tap or a back gesture can turn it around at any point.
- **Nothing jumps.** Reserve the space before the content arrives. Animate position, size of a whole surface, and opacity. Never animate text size or the height of a row in a scrolling list.
- **Once.** Nothing loops, except the one line that shows the computer is still working.
- **Real progress only.** A wait shows the steps that really happened. No made-up percentage.
- **Remove animations.** With Android's setting on, the final state appears at once, nothing takes turns, and the spoken announcement stays.

**Values** (`dev.miniapp.design.Motion`)

| Name | Value | For |
|---|---|---|
| `tap` | 120 ms | Pressed and selected states |
| `move` | 240 ms | Fades, and changes that don't travel |
| `inkIn` | 480 ms | A draft becoming real, a drawing that sketches itself. Once |
| `settle` | Spring, no overshoot | What travels: screens, sheets, tiles, the mark in the bar |
| `lively` | Spring, slight overshoot | One arrival worth noticing: a new tile on Home |
| Stagger | 40 ms, at most 5 items | Items of one group that arrive together |

**Patterns**

| Moment | Motion |
|---|---|
| Tile to its app, and back | The tile grows into the screen, `settle`. Back shrinks it into the tile, and follows the back gesture |
| Home, Playground, You | The old place fades out, the new one fades in, `move`. The mark in the bar slides, `settle` |
| A screen further in (Access, Activity) | Slides in a short way from the side with a fade. Back follows the gesture |
| Sheet | Rises, `settle`. The dim fades. Swipe down or back closes it |
| New item in the Studio chat | Fades in and rises 12 dp, once. Pictures fade in, never pop |
| A drawing arrives | Its lines sketch themselves, `inkIn` |
| Build wait | A list of the real steps. The current one has the working line, finished ones turn to ink |
| Install | The new tile lands on Home, `lively`, with one haptic |
| Removing a tile | It fades and the others close the gap, `settle` |
| An app opened from Studio | No tile grows: the app's last picture stands in at once, then the page fades in, `move` |
| Pinned drawings in the chat | Fold to a small strip while a decision or the build is on screen, one `settle` on their height. A tap unfolds them |
| Studio opens | The window has the board color from the first frame. Where to go is decided before anything is drawn |

**Haptics** (`HapticFeedbackConstants`, through `rememberHaptics()`)

| Moment | Haptic |
|---|---|
| Picking a choice, a layout or a place | `CLOCK_TICK` |
| Picking up a tile | `LONG_PRESS` |
| Installed, saved by the assistant, undone | `CONFIRM` |
| A build needs a decision, undo is not possible, something failed | `REJECT` |

No sounds. Checked on an emulator only: these values have not been felt on a phone.

## Components

| Component | Rules |
|---|---|
| **App tile** | Spans 2 or 4 of 4 columns. The app draws the picture, which fills it from edge to edge. The platform writes the name and one line below it, on the background and without a card. See "Widgets on the Board". |
| **Draft frame** | Square, 1.5 dp lines that overrun corners by 9 dp. Wraps any draft in Studio, and the one app still being made on the Board. Never used for an assistant change. |
| **Bottom bar** | One ink block, 56 high, with 16 dp corners and 16 dp from the sides. Home, Playground and You are words. A thin line keeps the plus apart, because it does something and the others only show something. The open place has a mark in the background color, which slides. |
| **Profile** | You: a drawn face of 76 that a tap changes, the name beside it, then three numbers with their signs. Under them a dot for each day, stronger the more was made, a column a week. A tap on a dot says what was made that day. Then the person's own apps on the grid of Home with a blue frame to make another, the momentum, what is new and the reviews. Faces have six grounds and none is blue. Settings stands behind the icon in the title row. |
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

The homepage (Board) and the gallery (Drawer) use one tile component with two forms. A Board tile holds a live widget. A Drawer card holds a picture, because those apps are not installed.

**The same in both:** the upper area for the widget or picture, 20 dp corners, 2 or 4 of 4 columns, 12 dp gaps across, the name style, one tap target that opens the app, and one column at large text.

| | Board: yours | Drawer: to start from |
|---|---|---|
| **Upper area** | A live widget, drawn by the app | A picture |
| **Surface** | None. The widget lies bare on the background, 16 dp above the next row | None. The picture lies bare on the background, with a hairline outline |
| **Text** | Under the widget: name, then one line. It is what the widget says about itself, such as "Today is empty". Without a widget it is what is saved, such as "3 saved items" | Under the picture: name, then a tagline of two or three words, such as "Sleep tracking" or "A new version of yours". Never the sentence it was made from |
| **Pins** | None | At every crossing |
| **Extra control** | None on the tile. Holding it shows Access, size and order | None, because nothing is yours yet |
| **Nothing to show above** | A plain `sheet` tile | Not allowed. Every gallery app has a picture |
| **Status** | The line under the name | "Planned" or "You have a copy" |
| **Order and size** | Chosen by the person, and nothing moves by itself | Chosen by the gallery |
| **Top and bottom of the screen** | "Your apps" with Activity and search, and the bar with Home, Playground, You and + | "Playground" with search, which also takes a description of an app, and the same bar |
| **Still being made** | One tile in the draft frame: the newest app that was begun and never installed. A tap goes on in Studio | Ideas that nobody has made, each in the draft frame at the end of the same grid |

In code, share the card shape and size rules. Let the two forms pass their own upper area, text and extra control, so that the shared part never asks which screen it is on.

## Widgets on the Board

**Decided:** each app makes its own widget, the widget always matches the app's current data, and no widget may affect another. **Proposed:** how they are drawn (D-060), and everything else in this section.

### Who draws what

| The app draws | The platform draws |
|---|---|
| The upper area, edge to edge, in its own colors | The card and its corners |
| | The name, the line under it and the access button |
| | A 1 dp `line` outline around the card, stronger after a change, and the undo notice |
| | Every "starting", "updating" and "stopped" message |

The two parts never overlap. The upper area is 164 dp high in a wide tile and 122 dp in a small one, and 186 dp at large text. These are starting values.

### States

| State | Widget area | Line under the name |
|---|---|---|
| **Starting, first time** | Plain `sheetInset`. No spinner and no shimmer | "Starting…" |
| **Up to date** | The widget | "355 saved items" |
| **Just changed by the assistant** | The widget, already showing the change | "Just changed", with a 2.5 dp `ink` outline on the card, for as long as the undo notice is up |
| **Paused, nothing has changed** | Its last picture, which is still right. It looks the same as up to date | "355 saved items" |
| **Paused, and out of date** | Its last picture at 30% | "Updating…" |
| **Broken or too slow** | Plain `sheetInset`: "This widget stopped. Tap to open the app." | "355 saved items" |

- **An old picture never looks current.** The platform knows when an app's data changes. It also counts a new day, a switch between light and dark, and a change of text size.
- **Restarting is not "Starting…".** If the last picture is still right, show it at once while the widget starts behind it.
- **A changed widget runs first.** When only a few can run, choose the one that just changed, then the ones on screen.
- **Too slow means no first picture within 5 seconds**, to be tuned on a real phone. Cover the last picture, because Android keeps showing it after a widget stops.
- **Try again quietly** the next time the Board opens. After three failures, wait until the app is opened or updated.
- **Nothing moves.** A tile keeps its size and place in every state. The name, the access button and a tap to open always work, because none of them needs the widget.

### What a widget may do

A widget may:
- Read its own app's saved items and draw them.
- Redraw when those items, the day, the color mode or the text size change.
- Animate a change once, for up to 480 ms. No loops, and no motion when reduced motion is on.

A widget may not:
- Show its app's name, an access or lock symbol, an undo control, a notification, a system dialog or anything that asks for permission.
- Use the draft frame, or draft blue as a signal.
- Say "Starting", "Updating" or "Stopped" about itself. The platform says that.
- Save or delete anything, open a link, use the network, play sound, vibrate, open the keyboard or cover anything outside its area.

**How firmly each rule holds.** The platform can block saving, links, network, sound, the keyboard and drawing outside the area. It can't reliably block a drawing that looks like a permission question. Three things keep that harmless:
- A tap in the widget area only ever opens the app, so a fake "Allow" allows nothing.
- Real questions never appear inside a tile. They open in a sheet over the whole Board.
- The build checks a picture of the widget at each size and refuses one that copies platform parts. This catches mistakes, not a determined attacker.

**For the agent that makes widgets:** design for a glance, at both sizes. The small one may drop words and keep the picture. Text follows the person's text size, and the picture shrinks before the words do. Give the widget a short description for screen readers, such as "Today, Good". The platform reads the name first, then that description, then its own line.

### Touch

| | Now | Later |
|---|---|---|
| **Tap on a widget's control** | Opens the app | Goes to the widget |
| **Tap anywhere else in the widget** | Opens the app | Opens the app |
| **Tap on the name or line** | Opens the app | Opens the app, always |
| **Press and hold, anywhere** | Picks up the tile | Picks up the tile, even on a control |
| **Drag or swipe** | Scrolls the Board | Scrolls the Board |

How touch can be added later without breaking press and hold:
- **Widgets get taps and nothing else.** No holds, drags, swipes or double taps. Those belong to the Board, in every tile, so rearranging always works the same way.
- **The Board decides first.** A widget acts only when a finger lifts. If the hold time passes or the finger moves, the Board takes over and the widget is told to cancel.
- **Controls are declared.** The widget tells the platform where its controls are and what each is called. The Board then knows at once whose tap it is, even if the widget is slow, and TalkBack can list them. Each is at least 48 dp.
- **While rearranging,** every widget is paused and gets no touches.
- **A paused or stopped widget** has no controls. A tap opens the app.
- **Saving from a widget** goes through the same checks and history as the app, marked "By you, on the Board". Show the undo notice too, because a tap on the Board is easy to make by accident.
- **Without holding:** TalkBack and keyboard users get "Open", "Move" and "Change size" as actions on the tile.

Touch inside a widget does not need a new layout. It does need the rule that a tap can never grant anything, so keep access and install questions out of tiles for good.

### Not chosen for the Board

- **Describe it.** The app lists what to show and the platform draws it. Safe and always up to date, but apps could only use the platform's own shapes.
- **Keep a snapshot.** The platform saves a picture when the person leaves the app. Exact, but it goes out of date and could never be interactive.

## Mini-apps

A mini-app should feel at home without looking like the platform. The React starter template imports `tokens.css` and may override color, type and shape inside its own frame.

**Fixed by the platform:** the frame, the back button, the tile's name and status line, access screens, the undo notice and the draft style. The platform draws every notice and access question itself, outside the mini-app, so generated code cannot alter one. A mini-app may not use the draft frame.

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

Cut first, then polish. Most screens need fewer words, not better ones.

**Rules**

- **One idea per sentence. One sentence where three stand.** If the screen already shows it, don't say it.
- **Buttons say what happens, in one to three words:** "Build it", "Install", "Remove". Name the thing only when two things could be meant.
- **Titles are the question or the fact:** "Install Practice year?", "It's ready".
- **Errors say what happened, then what to do.** Don't apologize. "Lost your computer. Check the cable."
- **Stay true.** Never promise what the app doesn't do. "4 of 5 checks passed", not "Almost done".
- **Keep every fact a decision needs.** Access, cost and deletion texts can be short, but they still say what is read, what is changed, what it costs and what can't be undone.
- Sentence case. Say "you". No exclamation marks. American spelling: "color", "gray".
- After a change, past tense: "Deleted 3 days". Never "Success" or "Done!".
- The assistant and the designer speak as "I". The rest of the app does not.
- No developer words: prompt, generate, deploy, token, manifest, agent, package, sandbox, pairing token, debug.

**One name for one thing**

| Say | Not |
|---|---|
| app | mini-app, package, project |
| Home, Playground, You | library, store, gallery, settings |
| Make | create, generate, new project |
| drawing | sketch, mockup, picture of the app |
| idea | layout, concept, option |
| build | generate, compile |
| your computer | builder, server, host |
| the assistant | agent, AI, bot |
| Access | permissions |
| Activity | history, log |
| Remove | uninstall, delete app |
| saved items | data, records, entries |

**Before and after**

| Before | After |
|---|---|
| You can leave this screen. Your computer goes on working. | You can leave. It keeps building. |
| Version 1 of the app is built and checked. It is not installed. | Built and checked. Not installed yet. |
| Nothing is installed yet. MiniApps checks it first, then asks you. | MiniApps checks it, then asks you. |
| It can't read or change anything in Practice year unless you allow it. You can change that at any time. | The assistant can't use it until you allow it. |
| Everything saved in it is deleted. It has no items now, and its history goes too. This can't be undone. | Deletes its 12 saved items and its history. This can't be undone. |
| Generation failed | Days are too small to tap |
| Permission denied | Assistant access is off for this app |

## Checked so far

The Android polish of December 2026 went through three rounds. In each, a reviewer who had not seen the work walked every flow in the emulator (API 37) with the prepared demo builder: first launch, Studio from the first words to the installed app, changing an app, Home, Access, Activity, removing, Playground and You, in light and dark, at 150% and 200% text, and with animations removed. Transitions were judged from frame strips of screen recordings. Nothing of this ran on a real phone, so haptics and timing are unconfirmed there. TalkBack labels and states were read from the accessibility tree, not listened to.

Mockups viewed at phone width in light and dark, and at 200% text. Token contrast is checked by the build. The gallery flow was clicked through by a script at 100%, 130% and 200% text, with no target under 48 px and no main action off screen. In "Try it", a change and a three-day deletion were saved to the real Life in Pixels app and undone, and its counts returned to where they started. The widget states were viewed at both sizes in light and dark, and at 200% text. The Life in Pixels widget is a drawing made for this page: the real app has none yet. Not checked: a real Android phone, the notice over other real apps, TalkBack, haptics, or text in other languages.
