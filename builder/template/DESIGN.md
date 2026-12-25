# The house style

How every app made here looks unless its owner asks for something else. This one file is read three ways: the
values below become the style sheet, the rules are given to the designer, and the limits are checked by code
after each drawing. Change a value here and all three follow.

The style in one line: a precise, calm instrument panel. Charcoal or pale gray, three shapes, thin white lines
and dots, a great deal of empty space, one large thing per screen, and one small red mark that means something.

## Values

```css
:root {
  --board: #F2F2F2;      /* the page */
  --sheet: #FFFFFF;      /* tiles and cards, one step lighter than the page */
  --sheet-2: #E6E6E6;    /* a control that is off, a track, a quiet tile */
  --ink: #000000;
  --ink-soft: #5E5E5E;   /* second-rank words */
  --ink-faint: #9A9A9A;  /* marks only, never words */
  --line: #E0E0E0;       /* hairlines inside a card */
  --accent: #D71921;     /* now, live, needs you */
  --assist: #F2CB23;     /* the app is listening, thinking or suggesting */
  --ok: #2FA36B;         /* connected, working, safe */
  --on-accent: #FFFFFF;

  --sans: 'Geist', 'Noto Sans', sans-serif;
  --label: 'Geist Mono', monospace;
  --title: 'IBM Plex Serif', serif;
  --reading: 'Doto', monospace;

  --size-label: 13px;
  --size-body: 16px;
  --size-row: 17px;
  --size-title: 34px;
  --size-figure: 72px;

  --gap: 8px;           /* between tiles */
  --edge: 16px;          /* page margin and tile padding */
  --corner-tile: 20px;
  --corner-card: 20px;
  --control-size: 56px;  /* height of a button or field; a round button is this wide too */
  --quick: 200ms;        /* an answer to a tap */
  --once: 500ms;         /* the one movement when a screen opens */
}
.dark {
  --board: #1C1C1C;
  --sheet: #2A2A2A;
  --sheet-2: #3B3B3B;
  --ink: #FFFFFF;
  --ink-soft: #A8A8A8;
  --ink-faint: #6E6E6E;
  --line: #3B3B3B;
  --on-accent: #FFFFFF;
}
```

## Limits

```json
{ "ownObjects": 3, "ownNames": 12, "changedParts": 4, "ownCss": 2000, "ownColors": 2, "smallestText": 13, "accentsOnScreen": 3 }
```

## Rules

**Four voices, each with one job.**
- Body: the sans. Almost everything: rows, buttons, sentences. Weight 400, or 500 for the name of a thing. A
  screen may open with one large light sentence whose counts are bold, such as "You have **4 tasks** today."
- Title: the light serif. Titles of pages you go into, the one headline number, and any text the app wrote
  itself, such as a summary or a suggestion. Sentence case, never bold.
- Label: the mono, small. What a tile or a number is. Section names and tags are in capitals, widely spaced.
- Reading: dot letters. Only on a dark screen that is one instrument to glance at, and only for one short
  reading such as a time or a count. Never in a screen of lists and text. Never a word.

**Color has jobs.** The screen is black, white and gray, and photos. Red means now, live, needs you, or delete.
Yellow means the app is listening, thinking or suggesting. Green means connected or working. An app may choose
one color of its own in place of red. Color appears as a mark:
a dot, one bar, one filled toggle, one small tile. On and off are shown by light and dark, not by color.

**Three shapes.** Circles, pills and rounded squares. Filled, with no outlines and no shadows. Nothing else.

**One large thing.** Each screen has one object that is by far the largest: a number, an instrument or the
app's own drawing. Everything else is small and quiet. Leave about a third of the screen empty.

**A tile.** Small label at the top left, one graphic or value, the value at the bottom left, at most one mark
of color in a corner. One idea per tile.

**Two kinds of screen.** A screen to read and work in is light, quiet and mostly text: a leading sentence or a
title, then borderless cards one step lighter than the page, with gaps between them and hairlines only inside.
A screen to glance at is one instrument or object, often dark, with almost no words. Decide which one each
screen is.

**Where things sit.** What you do is at the bottom, where the thumb is: a solid pill, a round button, or a
field to type in. Moving between sections is a floating row at the bottom, with a pill of sections and, if
needed, a round button at each end. Never a bar of icons with labels.

**What the app wrote.** A summary, a suggestion or an answer is set in the serif, with no bubble and no
sparkles. A small line names what it is based on. Suggestions come with two pills: one to dismiss, one to take.

**Every number gets a small drawing of the thing itself.** Humidity is a cylinder that fills. Wind is a compass
with a needle. Daylight is a curve with a dot on it. The drawing is made of thin lines, one pixel wide, with one
red mark where the value is. Beside it: a title and one small gray value. No axes, no legends, no chart frames.

**Pictures are built from dots.** The one picture a screen may have (a sun, a cup, a face) is a small grid of
round dots, alone in a large empty area.

**Round among square.** In a grid of tiles, one or two may be circles. It breaks the grid just enough.

**Motion.** A tap is answered within 200 ms. One thing may move when a screen opens, once, for half a second.
Nothing loops.

**What comes from outside.** A number from the phone or a service is drawn like any other. Its credit is one small
plain line at the end of the screen, and so is its age when it is old: "From 3 hours ago". When something is turned
off or there is no internet, one quiet sentence stands where the number would be, with one pill to try again.
Everything that is saved stays in its place.

**Night and day.** A screen is either light or dark as a whole. Dark suits a single object to look at; light
suits lists and things to fill in.

## Never

- Gradients, shadows, glows, outlines around tiles, blurred backgrounds.
- A second or third color used as decoration. Color-coded categories.
- Emoji as icons. Icons with labels under them. Decorative illustrations.
- Bold titles, capitals outside section names and tags, text smaller than 13px.
- Dot letters for words, in more than one place, or on a screen of lists and text.
- Charts with axes, pie charts, progress bars with percent labels beside them.
- A screen filled edge to edge with tiles. A list where every row has an icon, a title, a subtitle and a button.
- More than one large thing.
