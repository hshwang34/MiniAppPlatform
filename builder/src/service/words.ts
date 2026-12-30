import { usesLines, usesOf } from '../app/catalog.ts';
import { toolLabel, type BasicAction, type Manifest } from '../app/manifest.ts';
import { shortened } from '../mockup/fit.ts';
import { makeshift, plain } from '../mockup/lines.ts';
import type { Version as Draft } from '../mockup/mockup.ts';
import { ABOUT, type About as Topic, type Brief } from '../mockup/shapes.ts';
import type { Choice, EventBody, Note, StudioEvent } from '../contract/events.ts';

// What the person reads, put together from what the designer, the builder and the app say. Nothing here changes a project.

const PROPOSAL: Choice[] = [
  { id: 'build', label: 'Build it' },
  { id: 'not-yet', label: 'Not yet' },
];

/** What the designer knows so far, as the phone lists it. */
export const notesOf = (brief: Brief): Note[] =>
  (Object.keys(ABOUT) as Topic[]).flatMap((about) => {
    const known = brief[about];
    return known ? [{ about, title: ABOUT[about], text: known.text.slice(0, 300), guess: !!known.guess }] : [];
  });

const CHANGE_LENGTH = 200,
  CHANGE_TOLD = 'This will be different too:';

/** The changes as the person read them before they agreed: what the last check listed, with the full words of those told in the chat just above it. */
export function changesRead(events: StudioEvent[], listed: string[]): string[] {
  const full: string[] = [];
  for (let i = events.findLastIndex((e) => e.type === 'proposal') - 1; i >= 0; i--) {
    const e = events[i]!;
    if (e.type !== 'said' || e.from !== 'agent' || !e.text.startsWith(`${CHANGE_TOLD} `)) break;
    full.unshift(e.text.slice(CHANGE_TOLD.length + 1));
  }
  const cut = new Set(full.map((line) => shortened(line, CHANGE_LENGTH)));
  return [...listed.filter((line) => !cut.has(line)), ...full];
}

/** The check before a build. `rest` says in words what its lists have no room for: a person can't agree to what they don't see. */
export function proposal(draft: Draft, guesses: string[], changes: string[]): { body: EventBody; rest: string[] } {
  const app = plain(draft.app ?? makeshift(draft, {}));
  const list = (all: string[], most: number, longest: number, intro: string) => {
    const shown = all.slice(0, most).map((line) => shortened(line, longest));
    return { shown, rest: all.filter((line, i) => shown[i] !== line).map((line) => `${intro} ${line}`) };
  };
  const guessed = list(guesses, 8, 300, 'A guess, in full:'),
    changed = list(changes, 10, CHANGE_LENGTH, CHANGE_TOLD);
  return {
    rest: [...guessed.rest, ...changed.rest],
    body: {
      type: 'proposal',
      version: draft.id,
      name: draft.name.slice(0, 80),
      summary: app.summary.slice(0, 600),
      statements: [...app.statements.slice(0, 8), ...usesLines(app.uses)].slice(0, 12).map((s) => s.slice(0, 300)),
      guesses: guessed.shown,
      changes: changed.shown,
      choices: PROPOSAL,
    },
  };
}

/** A project's name until the app has one. */
export const firstWords = (text: string) => {
  const line = text.trim().split('\n')[0]!;
  return line.length <= 40 ? line : `${line.slice(0, 40).replace(/\s+\S*$/, '')}…`;
};

/** Said with a preview whose app works but whose listing the build could not finish. The problems are the agent's to read, so only the parts are named. */
export function unlistedText(problems: string[]): string {
  const parts: [RegExp, string][] = [
    [/^listing\.json: tagline/, 'its tagline'],
    [/^listing\.json: (purpose|action|keeps|There are|A search word|The search word)/, 'the words it is found by'],
    [/^listing\.json: wish/, 'the sentence it could be made from'],
    [/^listing\.json: (asks|An ask|"|This app has no tools|\S+ is not a tool)/, 'the things to ask the assistant'],
  ];
  const wrong = parts.filter(([words]) => problems.some((p) => words.test(p))).map(([, part]) => part);
  const what =
    wrong.length && wrong.length < parts.length
      ? `${wrong.slice(0, -1).join(', ')}${wrong.length > 1 ? ' and ' : ''}${wrong.at(-1)}`
      : 'its tagline, the words it is found by and the things to ask the assistant';
  return `The app works. What others would see of it in the Playground is not finished: ${what}.`;
}

/** Text from an AI as it may be shown: nothing unseen in it, and no longer than `most`. */
export const shownText = (text: string, most: number) =>
  text
    .replace(/[\p{Cc}\p{Cf}\p{Zl}\p{Zp}\p{Cs}\p{Co}\p{Default_Ignorable_Code_Point}]/gu, '')
    .replace(/\s+/g, ' ')
    .trim()
    .slice(0, most);

// The words match BasicTool.kt, so the person reads the same names on the phone.
const BASIC: Record<BasicAction, [string, (title: string) => string]> = {
  find: ['Find', (t) => `Finds saved ${t} items.`],
  add: ['Add', (t) => `Adds one ${t}.`],
  change: ['Change', (t) => `Changes one saved ${t}.`],
  delete: ['Delete', (t) => `Deletes one saved ${t}.`],
};

/** What an app keeps and can do, for its preview. */
export function abilities({ access, dataTypes, tools }: Manifest) {
  const uses = usesOf(access);
  return {
    ...(uses.length ? { uses } : {}),
    stores: dataTypes.map(({ title, schema }) => ({
      title,
      fields: Object.entries(schema.properties ?? {}).map(([name, field]) => field.title ?? name),
    })),
    tools: [
      ...dataTypes.flatMap(({ title, basicTools }) =>
        (Object.keys(BASIC) as BasicAction[])
          .filter((a) => !basicTools || basicTools.includes(a))
          .map((action) => ({
            title: `${BASIC[action][0]} ${title}`,
            description: BASIC[action][1](title),
            changes: action !== 'find',
          })),
      ),
      ...tools.map((tool) => ({
        title: toolLabel(tool),
        description: tool.description,
        changes: !tool.annotations.readOnlyHint,
      })),
    ],
  };
}
