# The widget

Every app has a widget: its face on Home. It is the first thing its owner sees of the app, many times a day, and
most days the only thing. It follows the house style in `DESIGN.md` and uses the same values. The checks at the end
are run by code on every build.

The widget in one line: one reading from one instrument. A small label, one large value or one small drawing, a
great deal of empty space, and at most one red mark that means something.

## What it is

- **An answer, not a door.** It answers the one question its owner opens the app to ask: how many, how long, what
  is next, how is today. Someone who only ever looks at the widget still gets what the app is for.
- **Made for the tile.** It is drawn for this box. It is never the first screen made small, a cut-out of it, or a
  row of its buttons.
- **True right now.** It is worked out from what is saved and the time, and from nothing else. The same saved
  items at the same time give the same picture.
- **A picture.** It shows. It has no buttons, fields, links or scrolling, and it never saves. A tap anywhere opens
  the app.

## Two sizes

| | Small | Wide |
|---|---|---|
| Box | about 170 by 136 | about 360 by 176 |
| Holds | **One thing**: the value, or the drawing | The same thing, plus **one layer** that explains it |
| Words | The label, and at most one short line | The label, the line, and up to three short items |

The box changes with the phone and with text size, so fill it: 100% wide and high, no fixed pixel sizes for the
layout. Wide is not small stretched. It keeps the hero where it was and adds what small had no room for: the
week as seven dots, the next two items, the drawing beside the number. If wide has nothing true to add, it gives
the room to the drawing, never to more words.

A wide widget may split in two with one hairline: the value and its label on the left, the layer on the right.

## What goes in it

**One hero.** By far the largest thing, at the bottom left or alone in the middle:
- a **value**: a count, a time, a day, an amount, with its unit small and tight beside it ("5 of 8", "17°",
  "12 min"); or
- a **drawing of the thing itself**, made of thin lines or of dots, with one mark where the value is: a glass
  that fills, a year of days, a shelf, a route; or
- a **few words the app would say**, when the answer is not a number: "Water the fern", "Sam has the drill".

**One label.** At the top left, small, capitals, widely spaced: what the hero is. "TODAY", "NEXT RUN", "LENT OUT".
Never the app's name: Home writes that under the widget.

**At most one line under or beside the hero**, in the soft ink: what makes the value mean something. "3 to go",
"since March 3", "best week yet".

**Nothing else.** No title bar, no icons with labels, no second value of the same size, no list of rows, no
picture for decoration.

## How it looks

- **Type.** The label is the mono at 12 or 13. The hero value is the sans, light, as large as the box allows:
  around 44 in small, up to 64 in wide. Dot letters are allowed for one short reading, such as a time or a count,
  on a dark widget, and never for words. Words that are the hero are the sans at 20 to 24, at most three lines.
  Nothing is smaller than 12.
- **Color.** Black, white and gray. The widget's ground is `--sheet`, or `--ink` with light text for an
  instrument to glance at; one app keeps one ground. One red mark, or the app's own color in its place, for what
  is now or needs its owner. On and off are light and dark, not colors. Never say something with color alone.
- **Shape.** Circles, pills and rounded squares, filled. Lines one pixel wide. No outlines around the widget,
  no shadows, no gradients: Home draws the card and its corners.
- **Room.** 14 at every edge. About a third of the box stays empty. Things sit on the edges of that margin, the
  label at the top and the hero at the bottom, with the room between them.
- **Night and day.** The widget follows the phone. Both use the same layout and change only their tones.
- **Still.** Nothing moves. No clocks with seconds and no countdowns that run: say "Ready at 8:01", never
  "4:12 left".

## Every state has a face

- **Nothing saved yet.** Never a blank box and never a tutorial. The label, and the hero as it is at zero or a few
  words of invitation in the app's own voice: "0 of 8", "No runs yet", "Nothing lent out".
- **A great deal saved.** The widget shows the same one thing. It counts, sums or picks the next; it never lists.
- **Long words.** A name someone typed can be long. It wraps to at most two lines and then ends with "…". A value
  is never cut.
- **Large text.** At twice the size the drawing shrinks first, then the line goes. The label and the hero stay,
  whole.
- **Old or missing information from outside.** Draw what is saved and say its age in the line: "From 3 hours ago".
  If there is nothing, "—" stands where the value would be.

## What it says aloud

The widget's outermost element has `role="img"` and an `aria-label` that says the same thing as the picture, as a
person would: "5 of 8 glasses today", "Next run tomorrow at 7:10, dry". Value first, then what it is. Not the
app's name, and not "widget".

## Never

- The app's name, logo or icon. A header bar. "Open" or "Tap to open".
- Buttons, toggles, chips, fields, links, anything that looks pressable, or anything that asks for permission.
- A list of rows, a table, a feed, or more than three items of any kind.
- The first screen made small.
- Two heroes. A second large number. A chart with axes or a legend.
- Dot letters for words. Bold. Text under 12. Text cut through at the edge.
- More than one mark of color. Gradients, shadows, glows, outlines.
- Movement. Seconds. Anything that is only true for a moment.
- Blue lines that run past corners: on Home that means a draft, and a widget is never a draft.

## Checked on every build

Both sizes, with nothing saved and with the example items, in light and in dark, and at twice the text size:

1. It reports that it is drawn within 4 seconds.
2. It is not blank.
3. Nothing is cut off, overlaps or leaves the box, including text inside a drawing.
4. No text is under 12, and all text has enough contrast.
5. It has no control and nothing that scrolls or moves.
6. It has a spoken description that is not just the app's name.
7. It saves nothing and asks for nothing from outside.
8. Wide is not small stretched.
9. It is not the first screen made small.

## One good widget

For "count the glasses of water I drink":

- **Small.** Label `TODAY`. Hero `5`, with `of 8` small beside it. Along the top right, eight dots, five of them
  filled. Aloud: "5 of 8 glasses today".
- **Wide.** The same on the left. Right of a hairline: `THIS WEEK` and seven small columns of dots, today's with
  the red mark. Aloud: "5 of 8 glasses today. 41 this week."
- **Nothing saved.** `TODAY`, `0`, `of 8`, eight open dots.
