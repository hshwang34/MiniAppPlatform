import { z } from 'zod';
import { CATALOG, type Uses } from '../app/catalog.ts';
import { usesProblems } from '../app/plan.ts';
import { shortened } from './fit.ts';
import type { App, Mockup } from './mockup.ts';
import { impossible } from './promises.ts';
import { ABOUT, app, type About, type Brief, type wholeApp } from './shapes.ts';

// What the app will do, as lines that can be changed one by one.

/** More guesses than this don't fit into a plan. */
export const MOST_GUESSES = 8;
export const LONGEST_GUESS = 300;

/** Leaves out "days" where a block has no such thing. It changes nothing, so it is no reason to ask the AI again. */
function meant(uses: Uses | undefined): Uses | undefined {
  if (!uses?.blocks) return uses;
  return {
    ...uses,
    blocks: uses.blocks.map((b) => {
      const { days: _, ...rest } = b,
        known = CATALOG.find((c) => c.name === b.name);
      return known && !known.maxDays ? rest : b;
    }),
  };
}
const kept = (uses: Uses | undefined) => (uses?.blocks?.length || uses?.addresses?.length ? { uses } : {});
export const numbered = ({ summary, statements, assumptions, uses }: z.infer<typeof wholeApp>): App => ({
  ...kept(meant(uses)),
  summary,
  statements: statements.map((text, i) => ({ id: `s${i + 1}`, text })),
  assumptions: assumptions.map((text, i) => ({ id: `a${i + 1}`, text })),
});
export const plain = ({ summary, statements, assumptions, uses }: App) => ({
  ...kept(uses),
  summary,
  statements: statements.map((l) => l.text),
  assumptions: assumptions.map((l) => l.text),
});

/** Changes single lines of what the app will do, or says what is wrong. */
export function changeLines(
  old: App,
  lines: { line: string; text: string }[],
  given: Uses | undefined = old.uses,
): App | string[] {
  const uses = meant(given);
  const next: App = {
    ...kept(uses),
    summary: old.summary,
    statements: [...old.statements],
    assumptions: [...old.assumptions],
  };
  const problems = usesProblems(uses);
  for (const { line, text } of lines) {
    if (line === 'summary') {
      next.summary = text;
    } else if (line === 'new-statement' || line === 'new-assumption') {
      const [list, letter] =
        line === 'new-statement' ? ([next.statements, 's'] as const) : ([next.assumptions, 'a'] as const);
      // Sent again together with something else that was wrong.
      if (!list.some((l) => l.text === text))
        list.push({ id: `${letter}${Math.max(0, ...list.map((l) => Number(l.id.slice(1)))) + 1}`, text });
    } else {
      const list = [next.statements, next.assumptions].find((l) => l.some(({ id }) => id === line));
      if (!list) problems.push(`There is no line "${line}".`);
      else if (text) list[list.findIndex(({ id }) => id === line)] = { id: line, text };
      else
        list.splice(
          list.findIndex(({ id }) => id === line),
          1,
        );
    }
  }
  if (problems.length) return problems;
  const read = app.safeParse(plain(next));
  if (read.success) return next;
  return next.statements.length < 3 || next.statements.length > 8
    ? ['There must be 3 to 8 statements.']
    : [z.prettifyError(read.error)];
}

/** The list for a build when the designer can't be asked: only what the draft and the notes say for sure. */
export function makeshift({ description, screens }: Mockup, brief: Brief): App {
  const known = Object.entries(brief) as [About, { text: string; guess?: boolean }][];
  const statements = [
    ...known.filter(([about, b]) => !b.guess && about !== 'feel').map(([about, b]) => `${ABOUT[about]}: ${b.text}`),
    ...screens.map((s) => `It has the screen “${s.title}”, as it was drawn.`),
    'It looks like the draft.',
    'What you enter is still there after a restart.',
    'You can change and remove what you enter.',
  ]
    .map((line) => shortened(line, 200))
    .slice(0, 8);
  return {
    ...numbered({
      summary: description,
      statements,
      assumptions: [
        'This list was made without the designer. The app gets nothing from outside, such as weather or your location. Press Finish again for the full list.',
      ],
    }),
    makeshift: true,
  };
}

/** What the app will do, line by line, as the AI reads it. */
export const listing = (app: App): string =>
  `The app:\n${[{ id: 'summary', text: app.summary }, ...app.statements, ...app.assumptions].map((l) => `${l.id}: ${l.text}`).join('\n')}\nuses: ${app.uses ? JSON.stringify(app.uses) : 'nothing'}`;

/**
 * Everything that is not certain, as the person reads it before a build and as the build gets it. Nothing is left out:
 * when there are too many, short ones share a line. What an app here can't do is said too, if the AI still promises it.
 */
export function guessed(app: App, brief: Brief): string[] {
  const notes = Object.entries(brief) as [About, { text: string; guess?: boolean }][];
  const list = [
    ...impossible(
      [
        app.summary,
        ...app.statements.map((l) => l.text),
        ...app.assumptions.map((l) => l.text),
        ...notes.map(([, b]) => b.text),
      ],
      app.uses,
    ).map(
      ({ what, sentence }) =>
        `An app here can't ${what}, so this holds only without that: “${shortened(sentence, 120)}”`,
    ),
    ...app.assumptions.map((l) => l.text),
    ...notes.filter(([, b]) => b.guess).map(([about, b]) => `${ABOUT[about]}: ${b.text}`),
  ];
  while (list.length > MOST_GUESSES) {
    const [a, b] = list
      .map((text, i) => ({ i, long: text.length }))
      .sort((x, y) => x.long - y.long)
      .slice(0, 2)
      .map((x) => x.i)
      .sort((x, y) => x - y) as [number, number];
    list.splice(a, 1, `${list[a]!.replace(/[^.!?”]$/, '$&.')} ${list[b]!}`);
    list.splice(b, 1);
  }
  return list;
}
