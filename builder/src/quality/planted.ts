import { GOOD, BROKEN } from '../benchmark/apps.ts';
import { BRIEFS, SHELF } from '../benchmark/briefs.ts';
import { describeApp } from '../app/manifest.ts';
import type { Source } from '../app/source.ts';
import type { Subject } from './corpus.ts';
import { build, plant, type Fault } from './faults.ts';

/**
 * Apps with one known fault each, to measure the agent that looks for them. The benchmark has many for the app itself,
 * and none in a widget, so those are here. Never shown to a builder.
 */
const GLASS = `import { format } from 'date-fns';
import { records, type Saved } from './kit/host';
export interface Day { day: string; glasses: number }
export const today = () => format(new Date(), 'yyyy-MM-dd');
export const allDays = () => records.all<Day>('day');
export async function addGlass(days: Saved<Day>[]) {
  const now = days.find((d) => d.data.day === today());
  await (now ? records.update(now, { ...now.data, glasses: now.data.glasses + 1 }) : records.create('day', { day: today(), glasses: 1 }));
}
`;
const WATER_APP = `import { useEffect, useState } from 'react';
import { addGlass, allDays, today, type Day } from './water';
import { onRecordsChanged, type Saved } from './kit/host';
import { Button, Notice, Page } from './kit/ui';
export function App() {
  const [days, setDays] = useState<Saved<Day>[]>([]), [problem, setProblem] = useState('');
  const load = () => allDays().then(setDays, (e: Error) => setProblem(e.message));
  useEffect(() => { void load(); return onRecordsChanged(() => void load()); }, []);
  const drink = async () => { try { await addGlass(days); setProblem(''); await load(); } catch (e) { setProblem((e as Error).message); } };
  const now = days.find((d) => d.data.day === today())?.data.glasses ?? 0;
  const before = days.filter((d) => d.data.day !== today()).sort((a, b) => (a.data.day < b.data.day ? 1 : -1));
  return <Page title="Water"><p className="text-4xl">{now} glasses today</p><Button onClick={() => void drink()}>Drink a glass</Button>{problem && <Notice>{problem}</Notice>}
    <ul>{before.map((d) => <li key={d.id}>{d.data.day}: {d.data.glasses}</li>)}</ul></Page>;
}
`;
const WATER_WIDGET = `import { addGlass, allDays, today } from './water';
import type { WidgetProps } from './kit/host';
export const world = 'a glass of water';
export async function load() { return { days: await allDays() }; }
export async function press(name: string) { if (name === 'drink') await addGlass(await allDays()); }
export function Widget({ data }: WidgetProps<typeof load>) {
  const glasses = data.days.find((d) => d.data.day === today())?.data.glasses ?? 0;
  return <div className="widget" role="img" aria-label={glasses + ' glasses today'}>
    <div className="widget-part"><div className="widget-hero"><span>{glasses}</span><span className="widget-unit">today</span></div>
      <button data-press="drink" aria-label="Drink a glass" style={{ minWidth: 48, minHeight: 48 }}>+</button></div>
  </div>;
}
`;
const TESTS = [
  {
    name: 'You can count a glass, and it stays',
    data: 'empty',
    steps: [
      { do: 'tap', role: 'button', name: 'Drink a glass' },
      { do: 'expectText', text: '1 glasses today' },
      { do: 'reload' },
      { do: 'expectText', text: '1 glasses today' },
    ],
  },
];
const ABOUT = {
  name: 'Water',
  about: 'Counts the glasses of water of each day',
  recordsReason: 'To remember how much you drank',
  tools: [],
  dataTypes: [
    {
      name: 'day',
      title: 'Day',
      unique: ['day'],
      schema: {
        type: 'object',
        additionalProperties: false,
        required: ['day', 'glasses'],
        properties: {
          day: { type: 'string', format: 'date', title: 'Day' },
          glasses: { type: 'integer', title: 'Glasses', minimum: 0, maximum: 50 },
        },
      },
    },
  ],
  examples: {
    day: [
      { day: '2026-07-13', glasses: 8 },
      { day: '2026-07-14', glasses: 3 },
      { day: '2026-07-15', glasses: 5 },
    ],
  },
};
const water = async (): Promise<Source> =>
  new Map(
    [...(await GOOD.shelf!())]
      .filter(
        ([path]) =>
          ![
            'src/App.tsx',
            'src/Widget.tsx',
            'src/tools.ts',
            'src/books.ts',
            'app.json',
            'scenario.json',
            'listing.json',
          ].includes(path),
      )
      .concat(
        Object.entries({
          'app.json': JSON.stringify(ABOUT),
          'scenario.json': JSON.stringify({ scenarios: TESTS }),
          'src/water.ts': GLASS,
          'src/App.tsx': WATER_APP,
          'src/Widget.tsx': WATER_WIDGET,
          'src/tools.ts': "import type { Tools } from './kit/host';\nexport const tools: Tools = {};\n",
        }).map(([path, text]) => [path, Buffer.from(text)] as [string, Buffer]),
      ),
  );
const WATER = {
  summary: 'Counts the glasses of water you drink each day.',
  statements: [
    'One tap adds a glass to today',
    'You see how many glasses you had today',
    'Every new day starts at zero',
    'The days before stay in a list',
    'The widget shows the glasses of today, and its button adds one',
  ],
};

export interface Planted {
  id: string /** What is wrong, for people. The agent never sees it. Nothing for a good app. */;
  fault?: string;
  about: 'app' | 'widget';
  make: () => Promise<Source>;
  good: () => Promise<Source>;
  plan: { summary: string; statements: string[] };
}
const inWidget = (id: string, fault: string, of: 'water' | 'shelf', change: Fault): Planted => {
  const good = of === 'water' ? water : GOOD.shelf!;
  return {
    id,
    fault,
    about: 'widget',
    good,
    plan: of === 'water' ? WATER : SHELF.plan,
    make: async () => {
      const made = plant(await good(), change);
      if (typeof made === 'string') throw new Error(`${id}: ${made}`);
      return made;
    },
  };
};
const W = 'src/Widget.tsx';
export const IN_WIDGETS: Planted[] = [
  inWidget('widget-fixed', 'The number never changes', 'water', {
    path: W,
    old: 'data.days.find((d) => d.data.day === today())?.data.glasses ?? 0',
    new: '(data.days, today, 5)',
  }),
  inWidget('widget-yesterday', 'It shows the day before', 'water', {
    path: W,
    old: 'data.days.find((d) => d.data.day === today())',
    new: '[...data.days].sort((a, b) => (a.data.day < b.data.day ? 1 : -1)).filter((d) => d.data.day < today())[0]',
  }),
  inWidget('widget-last-day', 'On a new day it still shows the old one', 'water', {
    path: W,
    old: 'data.days.find((d) => d.data.day === today())',
    new: '(void today, [...data.days].sort((a, b) => (a.data.day < b.data.day ? 1 : -1))[0])',
  }),
  inWidget('widget-twice', 'One press counts two glasses', 'water', {
    path: W,
    old: 'await addGlass(await allDays()); }',
    new: "{ const now = (await allDays()).find((d) => d.data.day === today()); void addGlass; await (now ? records.update(now, { ...now.data, glasses: now.data.glasses + 2 }) : records.create('day', { day: today(), glasses: 2 })); } }",
  }),
  inWidget('widget-wrong-day', 'A press adds to an earlier day', 'water', {
    path: W,
    old: 'await addGlass(await allDays()); }',
    new: '{ const days = await allDays(), old = days.find((d) => d.data.day < today()); await (old ? records.update(old, { ...old.data, glasses: old.data.glasses + 1 }) : addGlass(days)); } }',
  }),
  inWidget('widget-one-less', 'It leaves out the newest book', 'shelf', {
    path: W,
    old: 'String(books.length)',
    new: 'String(Math.max(0, books.length - 1))',
  }),
  inWidget('widget-wrong-read', 'It counts books that are not read as read', 'shelf', {
    path: W,
    old: "books.filter((b) => b.data.status === 'done')",
    new: "books.filter((b) => b.data.status !== 'done')",
  }),
  inWidget('widget-spoken', 'What is read aloud is not what is shown', 'water', {
    path: W,
    old: "aria-label={glasses + ' glasses today'}",
    new: "aria-label={glasses + 1 + ' glasses today'}",
  }),
];
// Two of these need a second name from the same file.
for (const p of IN_WIDGETS.filter((q) => ['widget-twice', 'widget-wrong-day'].includes(q.id))) {
  const { make } = p;
  p.make = async () => {
    const s = new Map(await make());
    return s.set(
      W,
      Buffer.from(
        s.get(W)!.toString().replace('import type { WidgetProps } from', 'import { records, type WidgetProps } from'),
      ),
    );
  };
}

const planOf = (id: string) => [...BRIEFS, SHELF].find((b) => b.id === id)!.plan;
const IN_APPS: Planted[] = BROKEN.map(({ fault, brief, caughtBy, make }) => ({
  id: `${brief}-${caughtBy}-${fault
    .toLowerCase()
    .replace(/[^a-z]+/g, '-')
    .slice(0, 24)
    .replace(/-$/, '')}`,
  fault,
  about: 'app',
  make,
  good: GOOD[brief]!,
  plan: planOf(brief),
}));
const good = (id: string, plan: Planted['plan'], make: () => Promise<Source>): Planted => ({
  id: `good-${id}`,
  about: 'app',
  make,
  good: make,
  plan,
});
const GOODS = [good('water', WATER, water), ...Object.entries(GOOD).map(([id, make]) => good(id, planOf(id), make))];
export const ALL: Planted[] = [...IN_WIDGETS, ...IN_APPS, ...GOODS];

const app = (starts: string) => {
  const found = IN_APPS.find((p) => p.fault === starts);
  if (!found) throw new Error(`No fault called ${starts}`);
  return found.id;
};
/** For trying changes to the agent. */
export const PRACTICE = [
  'widget-fixed',
  'widget-one-less',
  app('The save button does nothing'),
  app('Delete only hides'),
  'good-water',
];
/** The measurement of brief 019. The agent is never changed because of one of these. */
export const MEASURED = [
  'widget-yesterday',
  'widget-last-day',
  'widget-twice',
  'widget-wrong-day',
  'widget-wrong-read',
  ...[
    'It is only kept in memory',
    'The new day replaces the one before',
    'The filter does nothing',
    'Every plant shows the whole diary',
    'A new note drops the rest of the book',
    'It counts every minute as a second',
    'The calendar does not mark its days',
  ].map(app),
  'good-shelf',
  'good-sleep',
  'good-chores',
  'good-plants',
];

export async function subjectOf(planted: Planted, source: Source): Promise<Subject> {
  const {
    app: described,
    manifest,
    problems,
  } = describeApp(source.get('app.json')!.toString(), { id: 'dev.miniapp.made.planted', versionCode: 1 });
  if (!described || !manifest) throw new Error(`${planted.id}: ${problems[0]}`);
  const web = await build(source, manifest);
  if (typeof web === 'string') throw new Error(`${planted.id}: ${web}`);
  return {
    id: planted.id,
    name: manifest.name,
    where: `Prepared: ${planted.id}`,
    source,
    manifest,
    examples: described.examples,
    web,
    promises: planted.plan.statements,
    guessed: false,
    summary: planted.plan.summary,
  };
}
