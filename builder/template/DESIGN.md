# The starting look

The ready parts and the values they start from. An app made here gets a design of its own: its designer sets
these values again for that app, and draws whatever the parts can't show. This one file is read three ways: the
values below become the style sheet of the parts, the rules are given to the designer, and the limit is applied
by code to each drawing.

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
  --pill: 999px;         /* buttons, chips and fields with round ends; 0 makes them square */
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
{ "smallestText": 13 }
```

## Rules

**Each app has a look of its own.** Its colors, shapes, letters and layout come from its own world: what it is
about, who it is for, how it should feel in the hand. Two apps made here are never mistaken for each other. A
coffee log may be brown paper and a stamp; a game-night score may be a loud scoreboard; a countdown may be one
enormous number on a color.

**Decide the design before you draw.** A ground (the page and its surfaces), an ink, one or two colors that each
have a job, a language of shapes (sharp, round, outlined, cut, stacked), one or two families of letters, and a
mood. Then keep to it on every screen, so the app is one thing.

**One thing leads.** Each screen has one object that is clearly the most important: the app's own picture, a
number, a sentence. The rest is quieter and smaller. Size, weight and room say what matters, not decoration.

**Color with a reason.** Any palette is possible: dark, pale, saturated, two-tone. Few colors that each mean
something are stronger than many. Words are always easy to read on what is behind them, and a color that stands
for a value is told apart from its neighbors.

**Letters with character.** The phone has Geist, Instrument Sans, Nunito, IBM Plex Serif, Newsreader, Geist Mono,
JetBrains Mono, Pixelify Sans and Doto (dot letters, for short readings). Choose for the app, at most two
families, and let large against small and light against heavy do the work.

**Room and order.** Things line up, gaps repeat, and something is left empty. A screen that is full from edge to
edge of equal boxes says nothing.

**Where things sit.** What they do most is at the bottom, where the thumb is. Use a ready part for anything
that is pressed, typed into or switched, and for whatever stays at the bottom.

**What comes from outside.** A number from the phone or a service gets one small plain line that says where it
is from, and its age when it is old. When something is turned off or there is no internet, one quiet sentence
stands where the number would be, with one button to try again.

**Motion.** A tap is answered within 200 ms. One thing may move when a screen opens, once. Nothing loops.

## Worn out

Seen too often. Use one only when it is truly the idea of this app:

- A grid of gray rounded tiles, each with a label, a number and a small chart.
- A title, one big number and a list of rows under it.
- Black, white, gray and one red dot, whatever the app is about.
- The same corner, the same card and the same gap everywhere, so that nothing leads.
- Purple gradients, glass, glows, and shadows under every card.
- Emoji as icons. A row of icons with labels at the bottom.
- Charts with axes and legends where a picture of the thing itself would say it.
