# The widget

Every app has a widget: its face on Home, and on the phone's home screen if its owner puts it there. It is the first
thing they see of the app, many times a day, and most days the only thing. It follows the house style in `DESIGN.md`.
The checks at the end are run by code on every build.

The widget in one line: **one personality, a world of its own.** Someone with six widgets side by side sees six different
things: a fish tank, a departure board, a plant that looks at them. And they still see that one hand made all six.

## The personality, the same in every widget

- **One idea.** It can be said in four words, and nothing in the widget is there for another reason.
- **Flat and exact.** Plain shapes in flat color with sharp edges, set where they belong to the unit. No shadows,
  gradients, glows, glass, fake wood or sketchy lines.
- **Air.** A few large things and calm ground around them. When in doubt, take something out and make the rest larger.
- **Few words, small and dry.** "not yet", "water Fig?", "7 h". Never a sentence that explains, cheers or thanks.
- **A straight face.** It takes its joke seriously: the fish without water lies in a puddle, and nobody comments on it.
- **One warm spot.** Mostly one element in one strong color, and it means "now" or "press here". It never decorates.

This is not a recipe of black, dots and a red accent. Those are one world among many. Dots are right on a lamp sign, and
wrong in a book.

## The character, never the same twice

Everything else comes from the world that the widget borrows: a real thing, a place, a game, a machine or an animal.
**Take all of it, not only its outline:**

| | Fish tank | Departure board | Old computer |
|---|---|---|---|
| Ground | water from edge to edge | black flaps | a teal desktop |
| Color | blue, white and one orange | black and amber | gray and navy |
| Lettering | a small mono mark | capitals, one on each flap | plain system letters |
| Layout | a level that rises | rows on a grid | a window in the middle |
| What moves | the water | the flaps | the question |
| Voice | silent | "LISBON 64" | "It's Ben's turn." |

If two widgets agree in more than one or two of these rows, one of them hasn't found its world yet.

## 1. Find the world

1. Look through the library, and open two or three worlds with `open_worlds`. An example shows how few parts a good one
   needs and how it is built. It is there to learn from. It is not a template.
2. Think of three ideas that have nothing in common, and call `choose_world` with them. Good places to look:
   - the thing that people used for this before phones, and what was printed on it
   - what the app is about, seen from very close, from straight above, or from inside
   - something that is counted, filled, emptied, turned, lit or used up in the same way
   - a creature that has an opinion about it
   - a game, a sign, a ticket, a dial, an instrument, a piece of clothing
3. Take the one that could belong to no other app. A coffee app that is a stamp card is good. A coffee app that is a
   progress ring is nothing. "A card", "a chart", "a dashboard" and "a number" are not worlds.
4. Never one that another widget of this person already is, and not the picture that the app shows on its first screen
   made small. The app's own object may be the start of the idea.

Write it into the file as `export const world = 'a fish tank';`, in the words you chose it with.

## 2. Draw it from edge to edge

- **The world fills the whole rounded box.** Its ground runs to every edge, and Home rounds the corners. Never an object
  on an empty card, never a frame inside the frame.
- **Go close.** Let large things run off the edge: one bend of the track, a few frets of the guitar. A part that is large
  says more than a whole that is small.
- **What is saved changes the drawing,** not only a number in it. The water stands higher, the string swings further, the
  lids sink. Someone who can't read it still sees whether it is much or little.
- **At most one reading,** printed where the thing would carry it: on the coin, the flap, the page. Many need none.
- Draw with `src/kit/draw.tsx`: `World`, `Scene`, `Art`, `Print` and `Press`, and lamps, pixels and LCD digits for the
  worlds that have them. Most widgets are 40 to 90 lines. If yours needs more, the idea has too many parts.

## 3. Avoid the look of every other widget

A large number at the bottom left, a small unit beside it, a drawing at the right, on a flat color. A ring around a
number. A gray label over a value. A row of rounded buttons. **Don't draw these.** They make every app look the same,
whatever its colors are.

## 4. Decide what a press does

A widget may have buttons. A press runs the app's own code, right there on the home screen, without opening the app.
A tap anywhere else opens it.

**Give it a button when one tap is a whole, true entry:** one more glass, this pill taken, that plant watered, ten more
pages. **Give it none** when the person would have to choose or type something first (how long was the run, how many
hours of sleep), when it could hurt to press it by mistake (settling a debt, deleting), or when there is nothing to do.
Many good widgets have none.

- **It is part of the world.** The coin goes into the slot. The next free place on the card is the red ring. The plant asks
  for its water. Never a row of gray buttons under a picture.
- **One is best.** Small has one or two, wide at most four, and only of the same kind: three coins, four tea bags.
- **At least 48 by 48,** with its own place, also where the drawing in it is smaller.
- **It must be plain what it does** from the picture: `+`, `+15`, `$5`, a drop on a dry plant, a tick beside a name.
- **Every press changes the picture.** The glass fills, the name on the badge changes. When there is nothing left to do,
  the button goes and the drawing shows that it is done.
- **Leave room to open the app.** Buttons cover less than three quarters of the widget.
- The person can take any press back in Activity, so it never asks "Are you sure?" and never says "Saved".

## 5. Two sizes, two compositions

| | Small | Wide |
|---|---|---|
| Box | about 170 by 136, and up to 170 by 200 on the phone's own home screen | about 360 by 176 |
| Holds | **The object, in its state now** | **The same world, seen wider** |
| Words | The reading, and at most one short line | Up to three short pieces |

Wide is not small stretched, and not small with text beside it. Step back and draw what is around the object: one
moon becomes the week's sky, one fish becomes the whole tank, one dialog has the next two behind it, the bend becomes the
oval.

The box changes with the phone. A `Scene` of `boxOf(size)` fills it, so place things from its `w` and `h`. In the higher
small box the drawing grows or stands in the middle, and nothing drifts apart.

## How it looks

- **Type.** The lettering of the world: flaps, a stamp, a book serif, an LCD, pixels, lamps. One face, or two at most, and
  never smaller than 12. Dots, pixels and LCD digits only for a few words or a reading, never for sentences.
- **Color.** Two or three flat colors that belong to the world, strong or quiet as it is. Never say something with color
  alone.
- **Contrast.** Every word stands on a quiet, single-color part, dark on light or light on dark.
- **Room.** Words keep 12 from the edge of what they stand on, and more in a round part.
- **Night and day.** The widget follows the phone, with the same layout. A world that has its own light, such as a night sky or a red button, stays as it is.
- **Still.** Nothing moves. No seconds and no countdowns that run: say "8:01", never "4:12 left".

## Every state has a face

- **Nothing saved yet.** The world in its empty form: the fish in its puddle, the card without a stamp, the moon before it
  rises. With it zero or a few words in its own voice. Never a tutorial.
- **A great deal saved.** It counts, sums or picks the next. It never lists, and a drawing stops at what fits.
- **Done.** The best state of the day deserves its own look: all eight full, the red button pressed in, the box empty.
- **Long words.** A name wraps to two lines, or is made smaller, and then ends with "…". A value is never cut.
- **Large text.** At twice the size the line goes first, then the drawing gives room. The reading stays, whole.
- **Old or missing information from outside.** Draw what is saved and say its age: "From 3 hours ago".

## What it says aloud

The outermost element has `role="img"` and an `aria-label` that says the same as the picture, as a person would: "5 of 8
glasses today", "Ben is up, then Sam". Value first. Not the app's name, and not "widget". What is drawn inside is
hidden from the screen reader. Each button has an `aria-label` that says what it does: "Add a glass", "Water Fig".

## Never

- A large number, a small unit and a drawing beside it on a flat card. A gray label over a number.
- The app's name, logo or icon. A header bar. "Open" or "Tap to open".
- Something that looks pressable and isn't, or a button that needs a word of explanation.
- Fields, links, switches, menus, tabs, or anything that scrolls or asks for permission.
- A list of rows, a table, a chart with axes, a legend, or two readings of the same size.
- The first screen made small.
- Words across a busy picture, under 12, or cut through at an edge.
- Blue lines that run past corners: on Home that means a draft, and a widget is never a draft.

## Before calling it done

Look at its three pictures, and answer these honestly:

1. Cover the words. Can you name the world?
2. Put it beside another app's widget. If changing the colors would make them the same, go back to the three ideas.
3. Is there a part that could go without anyone missing it? Take it out.
4. Does it still show how things stand when it is as small as a stamp?
5. Would someone know what the button does without having opened the app?
6. Would someone put it on their home screen even if they never opened the app? If not, it is only correct.

## Checked on every build

Both sizes, with nothing saved and with the example items, in light and in dark, and at twice the text size. Small is
also checked in the tall box of the phone's home screen, by day:

1. It reports that it is drawn within 4 seconds, and it is not blank.
2. No text is cut off, overlaps other text, or leaves the box.
3. No text is under 12, and all text has enough contrast with what is behind it.
4. Its only controls are `button[data-press]`: at most 4, each 48 by 48 or more, apart from each other and named.
5. **Every button is pressed.** It has to save something without an error, and the widget has to look or read differently
   afterwards.
6. Nothing scrolls or moves.
7. It has a spoken description that is not just the app's name.
8. Drawing it saves nothing and asks for nothing from outside, and it reads what the app saves.
9. Wide is not small stretched, and neither is the first screen made small.
10. It says which world it is, that world was chosen from three with `choose_world`, and none of the person's other apps
   has it.
