# The widget

Every app has a widget: its face on Home, and on the phone's home screen if its owner puts it there. It is the first
thing they see of the app, many times a day, and most days the only thing. It follows the house style in `DESIGN.md`.
The checks at the end are run by code on every build.

The widget in one line: **this app's own picture, saying one thing.** Someone who knows the app recognizes its
widget before reading a word, and someone who has six widgets side by side sees six different things.

## It is this app and no other

A widget is a reflection of the app behind it. So it is made of what the app is made of:

- **The app's ground.** The color the app's own picture stands on fills the whole widget, edge to edge. Not white
  and not gray, unless that is the app's ground.
- **The app's object.** The thing the app is about, drawn the way the app draws it: the water that rises, the moon
  that fills, the jar of coins, the shelf of books, the track. It is the same drawing as the large picture on the
  app's first screen, from the same code, so the two can never disagree.
- **The app's colors.** The two or three the app already uses, with their meaning unchanged.
- **The app's voice.** If the app sets its number in the serif, in dot letters or in a marquee of lights, so does
  its widget.

**The test:** cover the words. Can you still tell which app it is, and roughly what it says? Put it beside another
app's widget. If they could be swapped, neither is finished.

A plain label over a large number on an empty ground is the last resort, for an app that has no picture at all. An
app should have one: see "one object" in `DESIGN.md`.

## It says one thing

- **An answer, not a door.** It answers the one question its owner opens the app to ask: how many, how long, who
  is next, how is today. Someone who only ever looks at the widget still gets what the app is for.
- **The picture carries the answer.** The level of the water is the count. The value stands in or beside the
  picture, once, large. If the picture alone says it, the value may be small.
- **True right now.** Worked out from what is saved and the time, and from nothing else. The same saved items at
  the same time give the same picture.
- **A picture.** It has no buttons, fields, links or scrolling, and it never saves. A tap anywhere opens the app.

## Two sizes

| | Small | Wide |
|---|---|---|
| Box | about 170 by 136, and up to 170 by 200 on the phone's own home screen | about 360 by 176 |
| Holds | **The picture and its one reading** | The same, plus **one layer** that explains it |
| Words | The reading, and at most one short line or label | Up to three short pieces beside the picture |

The box changes with the phone and with text size, so fill it: 100% wide and high, no fixed pixel sizes for the
layout. The drawing is made for the box. It is not the app's square picture squeezed, cut off or left floating in
the middle with empty bands at its sides: the ground runs to every edge, and the object is placed for this shape.

Small has to hold in both of its boxes. Place the reading and the object by the edges they belong to, and give each its
own part of the box, so that a higher box gives the object more room and never pushes it into the words.

Wide is not small stretched. Either the picture takes one side and the reading with one layer the other (the week,
what comes next, how far to go), or the picture itself grows sideways into something small had no room for: seven
moons in place of one, the whole shelf in place of one book. If wide has nothing true to add, it gives the room to
the picture, never to more words.

## What goes in it

1. **The ground**, everywhere.
2. **The object**, as large as the box allows. It may run off an edge where that reads as the thing continuing
   (water, a track), never where it reads as a mistake (a face, a number, a letter).
3. **One reading**: the value with its unit small beside it ("5 of 8", "17 days", "$640"), or a few words when the
   answer is not a number ("Ben", "A Goat Named Tuesday").
4. **At most one line or one small label**, where the reading alone would not be understood. Never the app's name:
   Home writes that under the widget.

Nothing else. No title bar, no second value of the same size, no list of rows, no legend.

## How it looks

- **Type.** The reading is in the app's own voice and as large as fits: around 44 in small, up to 64 in wide. Small
  words are the sans or the mono at 12 or 13. Dot letters only for a short reading, never for words. Nothing is
  smaller than 12.
- **Color.** The app's own, used the way the app uses it. Words stand on the ground or on a quiet part of the
  picture, never across a busy part, and are always readable: dark on light, light on dark. One color means now
  or needs its owner, and it means only that. Never say something with color alone.
- **Shape.** Circles, pills, rounded squares and the object itself. No outline around the widget, no shadows, no
  gradients: Home draws the card and its corners.
- **Room.** Words keep 14 from every edge. The picture may touch the edges. Words and picture do not sit on top of
  each other unless the picture was drawn to hold them, like a jar with a label.
- **Night and day.** The widget follows the phone. Both use the same layout. A ground that is already dark or strong
  may stay as it is.
- **Still.** Nothing moves. No seconds and no countdowns that run: say "Ready at 8:01", never "4:12 left".

## Every state has a face

- **Nothing saved yet.** Never a blank box and never a tutorial. The object in its empty form: the glass before
  the water, the bare shelf, the new moon. With it the reading at zero or a few words in the app's own voice:
  "0 of 8", "No runs yet".
- **A great deal saved.** The same one thing. It counts, sums or picks the next; it never lists. A drawing with a
  piece for each item stops at what fits and stays calm.
- **Long words.** A name someone typed can be long. It wraps to at most two lines and then ends with "…". A value
  is never cut.
- **Large text.** At twice the size the line goes first, then the picture gives room. The reading stays, whole.
- **Old or missing information from outside.** Draw what is saved and say its age in the line: "From 3 hours ago".
  If there is nothing, "—" stands where the value would be.

## What it says aloud

The widget's outermost element has `role="img"` and an `aria-label` that says the same thing as the picture, as a
person would: "5 of 8 glasses today", "Ben is up next, then Sam". Value first, then what it is. Not the app's name,
and not "widget". Everything drawn inside is hidden from the screen reader, so it is said once.

## Never

- A widget that could belong to any app: a gray label over a number on white.
- The app's name, logo or icon. A header bar. "Open" or "Tap to open".
- Buttons, toggles, chips, fields, links, anything that looks pressable, or anything that asks for permission.
- A list of rows, a table, a feed, or more than three pieces of text.
- The first screen made small, or the app's square picture shrunk into the box with bands beside it.
- Two readings of the same size. A chart with axes or a legend.
- Words across a busy picture. Text under 12. Text or a face cut through at the edge.
- Gradients, shadows, glows, outlines. Colors the app doesn't have.
- Movement. Seconds. Anything that is only true for a moment.
- Blue lines that run past corners: on Home that means a draft, and a widget is never a draft.

## Checked on every build

Both sizes, with nothing saved and with the example items, in light and in dark, and at twice the text size. Small is
also checked in the tall box of the phone's home screen, by day:

1. It reports that it is drawn within 4 seconds.
2. It is not blank.
3. No text is cut off, overlaps other text or leaves the box, including text inside a drawing.
4. No text is under 12, and all text has enough contrast with what is behind it.
5. It has no control and nothing that scrolls or moves.
6. It has a spoken description that is not just the app's name.
7. It saves nothing and asks for nothing from outside, and it reads what the app saves.
8. Wide is not small stretched.
9. It is not the first screen made small.

Code can't check that a widget looks like its app. Look at its three pictures beside the app's first screen
before calling it done.

## One good widget

For "count the glasses of water I drink", an app whose picture is water rising in a pale green tile, with a large
serif number:

- **Small.** The pale green ground. Water fills the box from the bottom to five eighths, running off both sides.
  The serif `5` stands in it at the bottom left, with `of 8` small beside it. Aloud: "5 of 8 glasses today".
- **Wide.** The same water, and the same `5 of 8`. The picture has grown sideways: the water's surface now runs
  through the week, high on a good day and low on a dry one, with a dot for each day and a larger one for today.
  No chart was added. Aloud: "5 of 8 glasses today. 41 this week."
- **Nothing saved.** The ground, a thin line of water at the bottom, `0 of 8`.
