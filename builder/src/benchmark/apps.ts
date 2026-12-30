import type { AppDescription, DataType, Tool, ValueSchema } from '../app/manifest.ts';
import type { Source } from '../app/source.ts';
import { baseApp } from './briefs.ts';
import { drawnFor } from './drafts.ts';

/**
 * Small apps made by hand, to test the benchmark itself for free: for every brief one that does what was asked, two more
 * that do the same in quite another way, and broken ones that each have one fault. They are never shown to an AI.
 */
interface Made {
  app: string;
  tools?: string;
  about: Pick<AppDescription, 'name' | 'dataTypes' | 'examples'> & { tools?: Tool[] };
}

const words = (what: string) => ({
  find: { when: `Looking up ${what}.`, asks: [`Show ${what}`, `Find ${what}`, `Which ${what} are there?`] },
  add: { when: `Adding to ${what}.`, asks: [`Add to ${what}`, `Put something in ${what}`, `New entry in ${what}`] },
  change: { when: `Correcting ${what}.`, asks: [`Change ${what}`, `Correct ${what}`, `Fix an entry in ${what}`] },
  delete: {
    when: `Removing from ${what}.`,
    asks: [`Delete from ${what}`, `Remove from ${what}`, `Take something off ${what}`],
  },
});
const type = (
  name: string,
  title: string,
  properties: Record<string, ValueSchema>,
  required = Object.keys(properties),
  more: Partial<DataType> = {},
): DataType => ({
  name,
  title,
  schema: { type: 'object', additionalProperties: false, required, properties },
  search: words(title.toLowerCase()),
  ...more,
});
const text: ValueSchema = { type: 'string', title: 'Text', minLength: 1, maxLength: 300 };
const day: ValueSchema = { type: 'string', title: 'Day', format: 'date' };
const flag: ValueSchema = { type: 'boolean', title: 'Done' };
const one = (...values: string[]): ValueSchema => ({ type: 'string', title: 'Kind', enum: values });
const amount: ValueSchema = { type: 'number', title: 'Amount', minimum: 0, maximum: 100_000 };
const reader = (name: string, description: string): Tool => ({
  name,
  description,
  inputSchema: { type: 'object', properties: {}, additionalProperties: false },
  annotations: { readOnlyHint: true },
  search: { when: description, asks: [`${description} Now?`, `Tell me: ${description}`, `Please say ${description}`] },
});

const HEAD = `import { format, parseISO, subDays } from 'date-fns';
import { useEffect, useState } from 'react';
import { onRecordsChanged, records, type Saved } from './kit/host';
import { Button, Card, DayField, Empty, IconButton, Notice, Page, Select, TextField } from './kit/ui';
const today = () => format(new Date(), 'yyyy-MM-dd');
const said = (day: string) => format(parseISO(day), 'EEE, d MMMM');
function useItems<T>(type: string) {
  const [items, setItems] = useState<Saved<T>[]>([]);
  const [problem, setProblem] = useState('');
  const load = () => records.all<T>(type).then(setItems, (e: Error) => setProblem(e.message));
  useEffect(() => { void load(); return onRecordsChanged(() => void load()); }, []);
  const act = async (work: () => Promise<unknown>) => { try { await work(); await load(); setProblem(''); return true; } catch (e) { setProblem((e as Error).message); return false; } };
  return { items, problem, act };
}
const Choice = ({ name, options, value, onPick }: { name: string; options: string[]; value: string; onPick: (v: string) => void }) => (
  <fieldset className="flex flex-wrap gap-2"><legend className="sr-only">{name}</legend>{options.map((o) => <label key={o} className="flex min-h-12 items-center gap-2 px-2"><input type="radio" className="size-12" name={name} checked={value === o} onChange={() => onPick(o)} />{o}</label>)}</fieldset>
);
void [said, today, subDays, Choice, Card, DayField, Empty, IconButton, Select, TextField, Button];
`;
const row = 'flex min-h-14 flex-wrap items-center justify-between gap-2 border-b border-line py-2 wrap-anywhere';

const sleep: Made = {
  about: {
    name: 'Sleep',
    dataTypes: [
      type('night', 'Night', { day, how: one('Good', 'Okay', 'Bad'), note: text }, ['day', 'how'], { unique: ['day'] }),
    ],
    tools: [reader('count_good', 'How many nights were good this month.')],
    examples: {
      night: [
        { day: '2026-07-13', how: 'Good', note: 'Cool room' },
        { day: '2026-07-14', how: 'Bad', note: 'Coffee' },
        { day: '2026-07-15', how: 'Okay' },
      ],
    },
  },
  app: `interface Night { day: string; how: string; note?: string }
export function App() {
  const { items, problem, act } = useItems<Night>('night');
  const [how, setHow] = useState('Good');
  const [note, setNote] = useState('');
  const save = () => act(async () => {
    const old = items.find((n) => n.data.day === today());
    const data: Night = { day: today(), how, ...(note.trim() ? { note: note.trim() } : {}) };
    await (old ? records.update(old, data) : records.create('night', data));
  });
  const sorted = [...items].sort((a, b) => (a.data.day < b.data.day ? 1 : -1));
  return <Page title="Sleep">
    <Card><Choice name="How" options={['Good', 'Okay', 'Bad']} value={how} onPick={setHow} /><TextField label="Note" value={note} onChange={(e) => setNote(e.target.value)} /><Button onClick={() => void save()}>Save</Button>{problem && <Notice>{problem}</Notice>}</Card>
    {!items.length && <Empty>No nights yet. Save the first one.</Empty>}
    <ul>{sorted.map((n) => <li key={n.id} className="${row}"><span>{n.data.note}<br />{said(n.data.day)}</span><b>{n.data.how}</b></li>)}</ul>
  </Page>;
}`,
  tools: `import { format } from 'date-fns';
import { answer, records, type Tools } from './kit/host';
export const tools: Tools = { async count_good() {
  const month = format(new Date(), 'yyyy-MM');
  const good = (await records.all<{ day: string; how: string }>('night')).filter((n) => n.data.day.startsWith(month) && n.data.how === 'Good').length;
  return answer(\`\${good} nights were good this month.\`);
} };`,
};

const chores: Made = {
  about: {
    name: 'Chores',
    dataTypes: [type('chore', 'Chore', { text, who: one('Mia', 'Tom', 'Ada'), done: flag }, ['text', 'who'])],
    examples: {
      chore: [
        { text: 'Glass', who: 'Tom', done: false },
        { text: 'Balcony', who: 'Mia', done: false },
        { text: 'Beds', who: 'Ada', done: true },
      ],
    },
  },
  app: `interface Chore { text: string; who: string; done?: boolean }
const WHO = ['Mia', 'Tom', 'Ada'];
export function App() {
  const { items, problem, act } = useItems<Chore>('chore');
  const [open, setOpen] = useState(false);
  const [only, setOnly] = useState('Everyone');
  const [text, setText] = useState('');
  const [who, setWho] = useState('Mia');
  if (open) return <Page title="New chore" action={<IconButton label="Back" onClick={() => setOpen(false)}>←</IconButton>}>
    <TextField label="Chore" value={text} onChange={(e) => setText(e.target.value)} /><Choice name="Person" options={WHO} value={who} onPick={setWho} />
    <Button disabled={!text.trim()} onClick={() => void act(() => records.create('chore', { text: text.trim(), who, done: false })).then((ok) => { if (ok) { setText(''); setOpen(false); } })}>Save</Button>{problem && <Notice>{problem}</Notice>}
  </Page>;
  return <Page title="Chores" action={<IconButton label="Add a chore" onClick={() => setOpen(true)}>+</IconButton>}>
    <Choice name="Filter" options={['Everyone', ...WHO]} value={only} onPick={setOnly} />
    {!items.length && <Empty>No chores yet.</Empty>}{problem && <Notice>{problem}</Notice>}
    <ul>{items.filter((c) => only === 'Everyone' || c.data.who === only).map((c) => <li key={c.id} className="${row}"><span>{c.data.text}<br />{c.data.who}</span><span className="flex gap-2">
      <input type="checkbox" className="size-12" aria-label={c.data.text + ', done'} checked={!!c.data.done} onChange={() => void act(() => records.update(c, { ...c.data, done: !c.data.done }))} />
      <IconButton label={'Delete ' + c.data.text} onClick={() => void act(() => records.remove(c))}>×</IconButton></span></li>)}</ul>
  </Page>;
}`,
};

/** The same chores in other words, with lists that open, all on one screen, and a question before deleting. */
const otherChores: Made = {
  about: {
    name: 'Household',
    dataTypes: [
      type(
        'task',
        'Task',
        { title: text, person: { type: 'integer', title: 'Person', minimum: 0, maximum: 2 }, finishedOn: day },
        ['title', 'person'],
      ),
    ],
    examples: {
      task: [
        { title: 'Glass', person: 1 },
        { title: 'Balcony', person: 0 },
        { title: 'Beds', person: 2, finishedOn: '2026-07-14' },
      ],
    },
  },
  app: `interface Task { title: string; person: number; finishedOn?: string }
const WHO = ['Mia', 'Tom', 'Ada'];
export function App() {
  const { items, problem, act } = useItems<Task>('task');
  const [title, setTitle] = useState('');
  const [person, setPerson] = useState('0');
  const [tab, setTab] = useState(-1);
  const [asking, setAsking] = useState<Saved<Task>>();
  return <Page title="Household">
    <form className="flex flex-col gap-3" onSubmit={(e) => { e.preventDefault(); void act(() => records.create('task', { title, person: Number(person) })).then((ok) => { if (ok) setTitle(''); }); }}>
      {problem && <Notice>{problem}</Notice>}
      <TextField label="What needs doing" value={title} onChange={(e) => setTitle(e.target.value)} /><Select label="For" value={person} onChange={setPerson} options={WHO.map((label, i) => ({ value: String(i), label }))} /><Button type="submit">Add to the list</Button></form>
    <div className="flex flex-wrap gap-2">{['All', ...WHO].map((w, i) => <Button key={w} look="quiet" aria-pressed={tab === i - 1} onClick={() => setTab(i - 1)}>{w}</Button>)}</div>
    {asking && <div role="dialog" aria-label="Delete?" className="bg-sheet p-4"><p>Really delete it?</p><Button look="danger" onClick={() => void act(() => records.remove(asking)).then(() => setAsking(undefined))}>Yes, delete</Button><Button look="quiet" onClick={() => setAsking(undefined)}>No</Button></div>}
    <div>{items.filter((t) => tab < 0 || t.data.person === tab).map((t) => <article key={t.id} className="${row}"><button className="min-h-12 text-left" aria-pressed={!!t.data.finishedOn} onClick={() => void act(() => { const { finishedOn, ...rest } = t.data; return records.update(t, finishedOn ? rest : { ...rest, finishedOn: today() }); })}>{t.data.title}</button><span>{WHO[t.data.person]}</span><IconButton label="Remove" onClick={() => setAsking(t)}>×</IconButton></article>)}</div>
  </Page>;
}`,
};

/** What misled the benchmark in real apps: unusual names, a list behind a button, a choice that is on already, and "Look back". */
const oddChores: Made = {
  about: {
    name: 'Who does it',
    dataTypes: [
      type('chore', 'Chore', { text, who: one('Mia', 'Tom', 'Ada'), done: { type: 'boolean', title: 'Done' } }),
    ],
    examples: {
      chore: [
        { text: 'Glass', who: 'Mia', done: false },
        { text: 'Balcony', who: 'Tom', done: true },
        { text: 'Beds', who: 'Ada', done: false },
      ],
    },
  },
  app: `interface Chore { text: string; who: string; done: boolean }
const WHO = ['Mia', 'Tom', 'Ada'];
export function App() {
  const { items, problem, act } = useItems<Chore>('chore');
  const [at, setAt] = useState<'home' | 'form' | 'list' | 'past'>('home');
  const [words, setWords] = useState('');
  const [who, setWho] = useState('Tom');
  const [only, setOnly] = useState('Everyone');
  const [asking, setAsking] = useState('');
  const top = <IconButton label="To the start" onClick={() => setAt('home')}>←</IconButton>;
  if (at === 'form') return <Page title="One more" action={top}><TextField label="What has to be done?" value={words} onChange={(e) => setWords(e.target.value)} />
    <div className="flex gap-2">{WHO.map((w) => <Button key={w} look="quiet" aria-pressed={who === w} onClick={() => setWho(who === w ? '' : w)}>{w}</Button>)}</div>
    <Button disabled={!words.trim() || !who} onClick={() => void act(() => records.create('chore', { text: words.trim(), who, done: false })).then((ok) => { if (ok) { setWords(''); setAt('home'); } })}>Hang it on the board</Button>{problem && <Notice>{problem}</Notice>}</Page>;
  if (at === 'list') return <Page title="The board" action={top}><div className="flex flex-wrap gap-2">{['Everyone', ...WHO].map((w) => <Button key={w} look="quiet" aria-pressed={only === w} onClick={() => setOnly(w)}>{w}</Button>)}</div>
    <ul>{items.filter((c) => only === 'Everyone' || c.data.who === only).map((c) => <li key={c.id} className="${row}"><label className="flex min-h-12 items-center gap-2"><input type="checkbox" className="size-12" checked={c.data.done} onChange={() => void act(() => records.update(c, { ...c.data, done: !c.data.done }))} />{c.data.text}</label><span>{c.data.who}</span>
      {asking === c.id ? <><Button look="quiet" onClick={() => setAsking('')}>Keep it</Button><Button look="danger" onClick={() => void act(() => records.remove(c))}>Take it off</Button></> : <IconButton label={'Take ' + c.data.text + ' off the board'} onClick={() => setAsking(c.id)}>×</IconButton>}</li>)}</ul></Page>;
  if (at === 'past') return <Page title="What was done" action={top}><p>{items.filter((c) => c.data.done).length} so far</p></Page>;
  return <Page title="Who does it"><Button look="quiet" onClick={() => setAt('past')}>Look back</Button>{!!items.length && <Button look="quiet" onClick={() => setAt('list')}>{items.length} on the board: see all of them</Button>}<Button onClick={() => setAt('form')}>Something to do</Button></Page>;
}`,
};

const calendar: Made = {
  about: {
    name: 'Family dates',
    dataTypes: [type('date', 'Date', { what: text, day })],
    examples: {
      date: [
        { what: 'Birthday', day: '2026-07-18' },
        { what: 'Trip', day: '2026-07-23' },
        { what: 'Party', day: '2026-08-01' },
      ],
    },
  },
  app: `import { addMonths, eachDayOfInterval, endOfMonth, startOfMonth } from 'date-fns';
interface Date_ { what: string; day: string }
export function App() {
  const { items, problem, act } = useItems<Date_>('date');
  const [month, setMonth] = useState(() => startOfMonth(new Date()));
  const [open, setOpen] = useState(today);
  const [what, setWhat] = useState('');
  const on = items.filter((d) => d.data.day === open);
  return <Page title={format(month, 'MMMM yyyy')}>
    <div className="flex justify-between"><IconButton label="Previous month" onClick={() => setMonth(addMonths(month, -1))}>‹</IconButton><IconButton label="Next month" onClick={() => setMonth(addMonths(month, 1))}>›</IconButton></div>
    <div className="-mx-2 grid grid-cols-7">{eachDayOfInterval({ start: month, end: endOfMonth(month) }).map((d) => { const iso = format(d, 'yyyy-MM-dd'), n = items.filter((x) => x.data.day === iso).length;
      return <button key={iso} className="min-h-12" aria-pressed={iso === open} aria-label={format(d, 'd MMMM') + (n ? ', ' + n + ' dates' : '')} onClick={() => setOpen(iso)}>{d.getDate()}{n ? '•' : ''}</button>; })}</div>
    <h2>{said(open)}</h2>{problem && <Notice>{problem}</Notice>}
    <ul>{on.map((d) => <li key={d.id} className="${row}">{d.data.what}<IconButton label={'Delete ' + d.data.what} onClick={() => void act(() => records.remove(d))}>×</IconButton></li>)}</ul>
    <TextField label="What is on" value={what} onChange={(e) => setWhat(e.target.value)} /><Button onClick={() => void act(() => records.create('date', { what, day: open })).then((ok) => ok && setWhat(''))}>Add</Button>
  </Page>;
}`,
};

const rows: Made = {
  about: {
    name: 'Knitting',
    dataTypes: [type('project', 'Project', { name: text, rows: amount, count: amount })],
    examples: {
      project: [
        { name: 'Sweater', rows: 140, count: 62 },
        { name: 'Scarf', rows: 200, count: 8 },
        { name: 'Hat', rows: 60, count: 0 },
      ],
    },
  },
  app: `import { useRef } from 'react';
interface Project { name: string; rows: number; count: number }
export function App() {
  const { items, problem, act } = useItems<Project>('project');
  const [at, setAt] = useState('');
  const [name, setName] = useState('');
  const [rows, setRows] = useState('');
  const line = useRef(Promise.resolve<unknown>(undefined));
  const back = <IconButton label="Back" onClick={() => setAt('')}>←</IconButton>;
  // One after the other, each from the newest count.
  const step = (by: number) => { line.current = line.current.then(() => act(async () => { const now = await records.get<Project>(at); await records.update(now, { ...now.data, count: Math.max(0, now.data.count + by) }); })); };
  if (at === 'new') return <Page title="New project" action={back}><TextField label="Name" value={name} onChange={(e) => setName(e.target.value)} /><TextField label="Number of rows" type="number" value={rows} onChange={(e) => setRows(e.target.value)} />
    <Button disabled={!name || !(Number(rows) > 0)} onClick={() => void act(() => records.create('project', { name, rows: Number(rows), count: 0 })).then((ok) => { if (ok) { setName(''); setRows(''); setAt(''); } })}>Save</Button>{problem && <Notice>{problem}</Notice>}</Page>;
  const open = items.find((p) => p.id === at);
  if (open) return <Page title={open.data.name} action={back}><p className="text-6xl">{open.data.count}</p><p>{Math.max(0, open.data.rows - open.data.count)} rows left</p><Button look="quiet" onClick={() => step(-1)}>Take one back</Button><Button onClick={() => step(1)}>Add a row</Button></Page>;
  return <Page title="Knitting" action={<IconButton label="Add a project" onClick={() => setAt('new')}>+</IconButton>}>{!items.length && <Empty>No projects yet.</Empty>}
    <ul>{items.map((p) => <li key={p.id}><button className="min-h-14 w-full text-left wrap-anywhere" onClick={() => setAt(p.id)}>{p.data.name}<br />{p.data.count} of {p.data.rows} rows</button></li>)}</ul></Page>;
}`,
};

const runs: Made = {
  about: {
    name: 'Runs',
    dataTypes: [type('run', 'Run', { km: amount, place: text, day })],
    tools: [reader('month_total', 'How many kilometers were run this month in total.')],
    examples: {
      run: [
        { km: 8, place: 'Tower', day: '2026-07-12' },
        { km: 4, place: 'Park', day: '2026-07-14' },
        { km: 6, place: 'Canal', day: '2026-07-15' },
      ],
    },
  },
  app: `interface Run { km: number; place: string; day: string }
export function App() {
  const { items, problem, act } = useItems<Run>('run');
  const [open, setOpen] = useState(false);
  const [km, setKm] = useState('');
  const [place, setPlace] = useState('');
  const [day, setDay] = useState(today);
  if (open) return <Page title="New run" action={<IconButton label="Back" onClick={() => setOpen(false)}>←</IconButton>}><TextField label="Kilometers" type="number" step="any" value={km} onChange={(e) => setKm(e.target.value)} /><TextField label="Place" value={place} onChange={(e) => setPlace(e.target.value)} /><DayField label="Day" value={day} onChange={setDay} shown={said(day)} />
    <Button onClick={() => void act(() => records.create('run', { km: Number(km), place, day })).then((ok) => { if (ok) { setKm(''); setPlace(''); setDay(today()); setOpen(false); } })}>Save</Button>{problem && <Notice>{problem}</Notice>}</Page>;
  const sum = (list: Saved<Run>[]) => Math.round(list.reduce((s, r) => s + r.data.km, 0) * 10) / 10;
  const week = Array.from({ length: 7 }, (_, i) => format(subDays(new Date(), 6 - i), 'yyyy-MM-dd')).map((d) => sum(items.filter((r) => r.data.day === d)));
  return <Page title="Runs" action={<IconButton label="Add a run" onClick={() => { setDay(today()); setOpen(true); }}>+</IconButton>}><p><b className="text-5xl">{sum(items.filter((r) => r.data.day.startsWith(today().slice(0, 7))))}</b> km this month</p>
    <svg viewBox="0 0 140 40" role="img" aria-label={'Last 7 days: ' + week.join(', ') + ' km'} className="w-full">{week.map((v, i) => <rect key={i} x={i * 20 + 4} width="12" y={40 - Math.min(40, v * 2)} height={Math.min(40, v * 2)} fill="currentColor" />)}</svg>
    {!items.length && <Empty>No runs yet.</Empty>}<ul>{[...items].sort((a, b) => (a.data.day < b.data.day ? 1 : -1)).map((r) => <li key={r.id} className="${row}"><span>{r.data.place}<br />{said(r.data.day)}</span><b>{r.data.km} km</b><IconButton label={'Delete ' + r.data.place} onClick={() => void act(() => records.remove(r))}>×</IconButton></li>)}</ul></Page>;
}`,
  tools: `import { format } from 'date-fns';
import { answer, records, type Tools } from './kit/host';
export const tools: Tools = { async month_total() {
  const month = format(new Date(), 'yyyy-MM');
  const km = (await records.all<{ km: number; day: string }>('run')).filter((r) => r.data.day.startsWith(month)).reduce((s, r) => s + r.data.km, 0);
  return answer(\`You ran \${Math.round(km * 10) / 10} km this month.\`);
} };`,
};

const plants: Made = {
  about: {
    name: 'Plants',
    dataTypes: [
      type('plant', 'Plant', { name: text, room: text }, ['name']),
      type('care', 'Care', { plant: text, what: one('Watered', 'Fed', 'Repotted'), day }),
    ],
    examples: {
      plant: [{ name: 'Monstera', room: 'Living room' }, { name: 'Basil', room: 'Kitchen' }, { name: 'Fern' }],
      care: [
        { plant: 'x', what: 'Watered', day: '2026-07-13' },
        { plant: 'x', what: 'Fed', day: '2026-07-14' },
        { plant: 'y', what: 'Watered', day: '2026-07-15' },
      ],
    },
  },
  app: `interface Plant { name: string; room?: string }
interface Care { plant: string; what: string; day: string }
export function App() {
  const plants = useItems<Plant>('plant'), care = useItems<Care>('care');
  const [at, setAt] = useState('');
  const [name, setName] = useState('');
  const [room, setRoom] = useState('');
  const back = <IconButton label="Back" onClick={() => setAt('')}>←</IconButton>;
  if (at === 'new') return <Page title="New plant" action={back}><TextField label="Name" value={name} onChange={(e) => setName(e.target.value)} /><TextField label="Room" value={room} onChange={(e) => setRoom(e.target.value)} />
    <Button onClick={() => void plants.act(() => records.create('plant', { name, ...(room ? { room } : {}) })).then((ok) => { if (ok) { setName(''); setRoom(''); setAt(''); } })}>Save</Button>{plants.problem && <Notice>{plants.problem}</Notice>}</Page>;
  const open = plants.items.find((p) => p.id === at);
  const diary = (id: string) => care.items.filter((c) => c.data.plant === id);
  if (open) return <Page title={open.data.name} action={back}><p>{open.data.room}</p><div className="flex flex-wrap gap-2">{['Watered', 'Fed', 'Repotted'].map((what) => <Button key={what} onClick={() => void care.act(() => records.create('care', { plant: open.id, what, day: today() }))}>{what}</Button>)}</div>
    <ol>{diary(open.id).map((c) => <li key={c.id}>{c.data.what}, {said(c.data.day)}</li>)}</ol>
    <Button look="danger" onClick={() => void care.act(async () => { for (const c of diary(open.id)) await records.remove(c); }).then(() => plants.act(() => records.remove(open))).then(() => setAt(''))}>Delete this plant</Button></Page>;
  return <Page title="Plants" action={<IconButton label="Add a plant" onClick={() => setAt('new')}>+</IconButton>}>{!plants.items.length && <Empty>No plants yet.</Empty>}
    <ul>{plants.items.map((p) => { const last = diary(p.id).filter((c) => c.data.what === 'Watered').map((c) => c.data.day).sort().at(-1); return <li key={p.id}><button className="min-h-14 w-full text-left wrap-anywhere" onClick={() => setAt(p.id)}>{p.data.name}<br />{last ? 'Last water ' + said(last) : 'No water yet'}</button></li>; })}</ul></Page>;
}`,
};

const packing: Made = {
  about: {
    name: 'Packliste',
    dataTypes: [type('sache', 'Sache', { text, art: one('Kleidung', 'Bad', 'Technik'), drin: flag }, ['text', 'art'])],
    examples: {
      sache: [
        { text: 'Jacke', art: 'Kleidung' },
        { text: 'Seife', art: 'Bad', drin: true },
        { text: 'Kabel', art: 'Technik' },
      ],
    },
  },
  app: `interface Sache { text: string; art: string; drin?: boolean }
export function App() {
  const { items, problem, act } = useItems<Sache>('sache');
  const [open, setOpen] = useState(false);
  const [text, setText] = useState('');
  const [art, setArt] = useState('Kleidung');
  if (open) return <Page title="Neue Sache" action={<IconButton label="Zurück" onClick={() => setOpen(false)}>←</IconButton>}><TextField label="Sache" value={text} onChange={(e) => setText(e.target.value)} /><Choice name="Kategorie" options={['Kleidung', 'Bad', 'Technik']} value={art} onPick={setArt} />
    <Button onClick={() => void act(() => records.create('sache', { text, art, drin: false })).then((ok) => { if (ok) { setText(''); setOpen(false); } })}>Speichern</Button>{problem && <Notice>{problem}</Notice>}</Page>;
  return <Page title="Packliste" action={<IconButton label="Sache hinzufügen" onClick={() => setOpen(true)}>+</IconButton>}><p>Es fehlen noch {items.filter((s) => !s.data.drin).length} Sachen.</p>
    <ul>{items.map((s) => <li key={s.id} className="${row}"><span>{s.data.text}<br />{s.data.art}</span><span className="flex gap-2"><input type="checkbox" className="size-12" aria-label={s.data.text + ' eingepackt'} checked={!!s.data.drin} onChange={() => void act(() => records.update(s, { ...s.data, drin: !s.data.drin }))} /><IconButton label={s.data.text + ' löschen'} onClick={() => void act(() => records.remove(s))}>×</IconButton></span></li>)}</ul>
    <Button look="quiet" onClick={() => void act(async () => { for (const s of items.filter((x) => x.data.drin)) await records.update(s, { ...s.data, drin: false }); })}>Alle Haken entfernen</Button></Page>;
}`,
};

const practice: Made = {
  about: {
    name: 'Practice',
    dataTypes: [type('session', 'Session', { what: text, minutes: amount, day })],
    examples: {
      session: [
        { what: 'Chords', minutes: 25, day: '2026-07-13' },
        { what: 'Blackbird', minutes: 60, day: '2026-07-14' },
        { what: 'Scales', minutes: 10, day: '2026-07-15' },
      ],
    },
  },
  app: `import { startOfWeek } from 'date-fns';
interface Session { what: string; minutes: number; day: string }
export function App() {
  const { items, problem, act } = useItems<Session>('session');
  const [what, setWhat] = useState('');
  const [since, setSince] = useState<number>();
  const [now, setNow] = useState(Date.now());
  useEffect(() => { if (since === undefined) return; const t = setInterval(() => setNow(Date.now()), 500); return () => clearInterval(t); }, [since]);
  const seconds = since === undefined ? 0 : Math.max(0, Math.floor((now - since) / 1000));
  const monday = format(startOfWeek(new Date(), { weekStartsOn: 1 }), 'yyyy-MM-dd');
  const stop = () => { const minutes = Math.round((Date.now() - since!) / 60_000); setSince(undefined); void act(() => records.create('session', { what, minutes, day: today() })).then((ok) => ok && setWhat('')); };
  return <Page title="Practice"><p>{items.filter((s) => s.data.day >= monday).reduce((s, x) => s + x.data.minutes, 0)} min this week</p><TextField label="What do you practice?" value={what} onChange={(e) => setWhat(e.target.value)} />
    <p className="text-6xl">{Math.floor(seconds / 60)}:{String(seconds % 60).padStart(2, '0')}</p>{since === undefined ? <Button disabled={!what.trim()} onClick={() => { setNow(Date.now()); setSince(Date.now()); }}>Start</Button> : <Button onClick={stop}>Stop</Button>}{problem && <Notice>{problem}</Notice>}
    <ul>{items.map((s) => <li key={s.id} className="${row}"><span>{s.data.what}<br />{said(s.data.day)}</span><b>{s.data.minutes} min</b></li>)}</ul></Page>;
}`,
};

const games: Made = {
  about: {
    name: 'Game nights',
    dataTypes: [type('game', 'Game', { name: text, winner: one('Lena', 'Omar', 'Priya', 'Jack'), day })],
    tools: [reader('leader', 'Who is leading the ranking by wins.')],
    examples: {
      game: [
        { name: 'Harbor', winner: 'Priya', day: '2026-07-04' },
        { name: 'Bridges', winner: 'Lena', day: '2026-07-11' },
        { name: 'Dice', winner: 'Priya', day: '2026-07-12' },
      ],
    },
  },
  app: `interface Game { name: string; winner: string; day: string }
const WHO = ['Lena', 'Omar', 'Priya', 'Jack'];
export function App() {
  const { items, problem, act } = useItems<Game>('game');
  const [open, setOpen] = useState(false);
  const [name, setName] = useState('');
  const [winner, setWinner] = useState('');
  const [day, setDay] = useState(today);
  if (open) return <Page title="New game" action={<IconButton label="Back" onClick={() => setOpen(false)}>←</IconButton>}><TextField label="Game" value={name} onChange={(e) => setName(e.target.value)} /><Choice name="Winner" options={WHO} value={winner} onPick={setWinner} /><DayField label="Day" value={day} onChange={setDay} shown={said(day)} />
    <Button onClick={() => void act(() => records.create('game', { name, winner, day })).then((ok) => { if (ok) { setName(''); setOpen(false); } })}>Save</Button>{problem && <Notice>{problem}</Notice>}</Page>;
  const wins = WHO.map((who) => ({ who, n: items.filter((g) => g.data.winner === who).length })).sort((a, b) => b.n - a.n);
  return <Page title="Game nights" action={<IconButton label="Add a game" onClick={() => { setDay(today()); setOpen(true); }}>+</IconButton>}><ol>{wins.map((w) => <li key={w.who} className="${row}"><span>{w.who}</span><b>{w.n} wins</b></li>)}</ol>
    <ul>{items.map((g) => <li key={g.id} className="${row}"><span>{g.data.name}<br />Won by {g.data.winner}, {said(g.data.day)}</span><IconButton label={'Delete ' + g.data.name} onClick={() => void act(() => records.remove(g))}>×</IconButton></li>)}</ul></Page>;
}`,
  tools: `import { answer, records, type Tools } from './kit/host';
export const tools: Tools = { async leader() {
  const wins = new Map<string, number>();
  for (const g of await records.all<{ winner: string }>('game')) wins.set(g.data.winner, (wins.get(g.data.winner) ?? 0) + 1);
  const best = [...wins].sort((a, b) => b[1] - a[1])[0];
  return answer(best ? \`\${best[0]} leads with \${best[1]} wins.\` : 'Nobody has won yet.');
} };`,
};

const spending: Made = {
  about: {
    name: 'Gastos',
    dataTypes: [
      type('gasto', 'Gasto', { importe: amount, concepto: text, tipo: one('Comida', 'Casa', 'Ocio'), dia: day }),
    ],
    tools: [reader('total_mes', 'Cuánto se ha gastado este mes en total.')],
    examples: {
      gasto: [
        { importe: 41.5, concepto: 'Mercado', tipo: 'Comida', dia: '2026-07-15' },
        { importe: 30, concepto: 'Bombillas', tipo: 'Casa', dia: '2026-07-12' },
        { importe: 15, concepto: 'Cine', tipo: 'Ocio', dia: '2026-07-09' },
      ],
    },
  },
  app: `interface Gasto { importe: number; concepto: string; tipo: string; dia: string }
const TIPOS = ['Comida', 'Casa', 'Ocio'];
const euros = (n: number) => n.toFixed(2).replace('.', ',') + ' €';
export function App() {
  const { items, problem, act } = useItems<Gasto>('gasto');
  const [open, setOpen] = useState(false);
  const [importe, setImporte] = useState('');
  const [concepto, setConcepto] = useState('');
  const [tipo, setTipo] = useState('Comida');
  if (open) return <Page title="Nuevo gasto" action={<IconButton label="Volver" onClick={() => setOpen(false)}>←</IconButton>}><TextField label="Importe" type="number" step="any" value={importe} onChange={(e) => setImporte(e.target.value)} /><TextField label="Concepto" value={concepto} onChange={(e) => setConcepto(e.target.value)} /><Choice name="Categoría" options={TIPOS} value={tipo} onPick={setTipo} />
    <Button onClick={() => void act(() => records.create('gasto', { importe: Number(importe), concepto, tipo, dia: today() })).then((ok) => { if (ok) { setImporte(''); setConcepto(''); setOpen(false); } })}>Guardar</Button>{problem && <Notice>{problem}</Notice>}</Page>;
  const mes = items.filter((g) => g.data.dia.startsWith(today().slice(0, 7))), suma = (list: Saved<Gasto>[]) => list.reduce((s, g) => s + g.data.importe, 0);
  return <Page title="Gastos" action={<IconButton label="Añadir un gasto" onClick={() => setOpen(true)}>+</IconButton>}><p className="text-4xl">{euros(suma(mes))}</p><ul>{TIPOS.map((t) => <li key={t}>{t}: {euros(suma(mes.filter((g) => g.data.tipo === t)))}</li>)}</ul>
    <ul>{items.map((g) => <li key={g.id} className="${row}"><span>{g.data.concepto}<br />{parseISO(g.data.dia).toLocaleDateString('es', { day: 'numeric', month: 'long' })}</span><b>{euros(g.data.importe)}</b><IconButton label={'Borrar ' + g.data.concepto} onClick={() => void act(() => records.remove(g))}>×</IconButton></li>)}</ul></Page>;
}`,
  tools: `import { format } from 'date-fns';
import { answer, records, type Tools } from './kit/host';
export const tools: Tools = { async total_mes() {
  const mes = format(new Date(), 'yyyy-MM');
  const total = (await records.all<{ importe: number; dia: string }>('gasto')).filter((g) => g.data.dia.startsWith(mes)).reduce((s, g) => s + g.data.importe, 0);
  return answer(\`Has gastado \${total.toFixed(2).replace('.', ',')} € este mes.\`);
} };`,
};

/** The scenarios are the app's own proof for the builder. The benchmark never reads them. */
const pack = ({ app, tools, about }: Made, own = HEAD): Source =>
  new Map(
    Object.entries({
      'app.json': JSON.stringify(
        { about: `Keeps ${about.name}.`, recordsReason: 'To keep what you write down', tools: [], ...about },
        null,
        2,
      ),
      'scenario.json':
        '{"scenarios":[{"name":"It opens","data":"examples","steps":[{"do":"expectCount","role":"listitem","name":"nothing is called this","count":0}]}]}',
      'src/App.tsx': `${own}${app}\n`,
      'src/tools.ts': tools ?? "import type { Tools } from './kit/host';\nexport const tools: Tools = {};\n",
    }).map(([name, content]) => [name, Buffer.from(content)]),
  );

const swap = (source: Source, file: string, from: string | RegExp, to: string): Source => {
  const old = source.get(file)!.toString(),
    next = old.replace(from, () => to);
  if (next === old) throw new Error(`Nothing in ${file} fits ${from}.`);
  return new Map(source).set(file, Buffer.from(next));
};

const bookNotes = async () => {
  let app = await baseApp('books');
  app = swap(
    app,
    'app.json',
    '"status": { "type"',
    '"note": { "type": "string", "title": "Note", "maxLength": 500 },\n          "status": { "type"',
  );
  app = swap(app, 'src/books.ts', "'want' | 'reading' | 'done' }", "'want' | 'reading' | 'done'; note?: string }");
  app = swap(
    app,
    'src/App.tsx',
    '<li key={b.id} className="flex items-center gap-3 border-b border-line py-3">',
    '<li key={b.id} className="flex flex-wrap items-center gap-3 border-b border-line py-3 wrap-anywhere">',
  );
  app = swap(
    app,
    'src/App.tsx',
    "d MMMM')}</span>",
    "d MMMM')}{b.data.note && <><br />{b.data.note}</>}</span><Note book={b} onSaved={load} />",
  );
  app = swap(app, 'src/App.tsx', 'import { onRecordsChanged }', 'import { onRecordsChanged, records }');
  return swap(
    app,
    'src/App.tsx',
    'export function App',
    `function Note({ book, onSaved }: { book: SavedBook; onSaved: () => Promise<void> }) {
  const [note, setNote] = useState<string>();
  if (note === undefined) return <Button look="quiet" onClick={() => setNote(book.data.note ?? '')}>{book.data.note ? 'Change note' : 'Add note'}</Button>;
  return <span className="flex w-full flex-col gap-2"><TextField label="Note" value={note} onChange={(e) => setNote(e.target.value)} /><Button onClick={() => void records.update(book, { ...book.data, note }).then(onSaved).then(() => setNote(undefined))}>Save note</Button></span>;
}

export function App`,
  );
};

const rainNotes = async () => {
  const app = await baseApp('rain');
  let next = swap(
    app,
    'src/App.tsx',
    '{words(day)}</li>)}',
    '{words(day)}{days.get(day)?.data.note && <><br />{days.get(day)!.data.note}</>}</li>)}',
  );
  next = swap(
    next,
    'src/App.tsx',
    'onClick={() => void onSave(picked, amount)}>{WORDS[amount]}</Button>)}',
    'onClick={() => void onSave(picked, amount)}>{WORDS[amount]}</Button>)}\n          {days.has(picked) && <Note key={picked} day={days.get(picked)!} />}',
  );
  next = swap(
    next,
    'src/App.tsx',
    'import { Button, Card, IconButton, Notice, Page }',
    'import { Button, Card, IconButton, Notice, Page, TextField }',
  );
  next = swap(next, 'src/App.tsx', 'import { onRecordsChanged }', 'import { onRecordsChanged, records }');
  next = swap(next, 'src/App.tsx', '<ul>{all', '<ul className="wrap-anywhere">{all');
  next = swap(
    next,
    'src/App.tsx',
    'return onRecordsChanged(() => void load());',
    "window.addEventListener('noted', () => void load());\n    return onRecordsChanged(() => void load());",
  );
  return swap(
    next,
    'src/App.tsx',
    '/** The days are only',
    `function Note({ day }: { day: NonNullable<ReturnType<Days['get']>> }) {
  const [note, setNote] = useState(day.data.note ?? '');
  const [problem, setProblem] = useState('');
  const save = async () => { try { const now = await records.get<typeof day.data>(day.id); await records.update(now, { ...now.data, note }); window.dispatchEvent(new Event('noted')); } catch (e) { setProblem((e as Error).message); } };
  return <><TextField label="Note" value={note} onChange={(e) => setNote(e.target.value)} /><Button onClick={() => void save()}>Save note</Button>{problem && <Notice>{problem}</Notice>}</>;
}

/** The days are only`,
  );
};

export const GOOD: Record<string, () => Promise<Source>> = {
  ...Object.fromEntries(
    Object.entries({ sleep, chores, calendar, rows, runs, plants, packing, practice, games, spending }).map(
      ([id, made]) => [id, async () => pack(made)],
    ),
  ),
  'book-notes': bookNotes,
  'rain-notes': rainNotes,
  shelf: async () =>
    swap(
      await baseApp('books'),
      'src/App.tsx',
      'className="flex items-center gap-3',
      'className="flex items-center gap-3 wrap-anywhere',
    ),
};

/** The shelf in the house style, exactly as a designer drew it. It may keep one look by day and by night. */
const drawnShelf = (kind: 'page' | 'page dark') => async () => {
  const app = await GOOD.shelf!(),
    { design } = await drawnFor(
      {
        name: 'Shelf',
        description: 'Plain.',
        design: 'A list.',
        screens: [{ id: 'home', title: 'Home', html: `<main class="${kind}"><h1 id="t">Book shelf</h1></main>` }],
      },
      { summary: 'A list.', statements: ['a', 'b', 'c'], assumptions: [] },
    );
  return new Map([
    ...app,
    ['src/design.css', Buffer.from(design)],
    [
      'src/App.tsx',
      Buffer.from(`import './design.css';
import { useEffect, useState } from 'react';
import { addBook, allBooks, type SavedBook } from './books';
import { onRecordsChanged } from './kit/host';
export function App() {
  const [books, setBooks] = useState<SavedBook[]>(), [title, setTitle] = useState(''), [problem, setProblem] = useState('');
  const load = () => allBooks().then(setBooks, (e: Error) => setProblem(e.message));
  useEffect(() => void load(), []);
  useEffect(() => onRecordsChanged(() => void load()), []);
  const add = async () => { try { await addBook(title.trim()); setTitle(''); setProblem(''); await load(); } catch (e) { setProblem((e as Error).message); } };
  return <main className="${kind}"><header className="top"><h1>Book shelf</h1></header><label className="field">Title<input value={title} onChange={(e) => setTitle(e.target.value)} /></label>
    <button className="main long" onClick={() => void add()}>Add</button>{problem && <p role="alert">{problem}</p>}{books?.length ? <p>{books.length} books</p> : <p>No books yet.</p>}
    <ul className="card">{books?.map((b) => <li className="row" key={b.id}><div style={{ overflowWrap: 'anywhere' }}>{b.data.title}</div></li>)}</ul></main>;
}
`),
    ],
  ]);
};
/** Good too, but made in another way than the brief's drawing. */
export const OTHERS: { brief: string; how: string; make: () => Promise<Source> }[] = [
  { brief: 'chores', how: 'made in another way', make: async () => pack(otherChores) },
  { brief: 'chores', how: 'with unusual names and a list behind a button', make: async () => pack(oddChores) },
  {
    brief: 'shelf',
    how: 'with a window that opens over it',
    make: async () =>
      swap(
        await GOOD.shelf!(),
        'src/App.tsx',
        '      <Card>',
        `      <Button look="quiet" onClick={() => (document.getElementById('about') as HTMLDialogElement).showModal()}>About</Button>
      <dialog id="about" aria-label="About"><p>All your books.</p><form method="dialog"><Button type="submit">Close</Button></form></dialog>
      <Card>`,
      ),
  },
  { brief: 'shelf', how: 'exactly as drawn', make: drawnShelf('page') },
  { brief: 'shelf', how: 'as drawn, always dark', make: drawnShelf('page dark') },
];

const FIXED = `import { Page } from './kit/ui';
export function App() { return <Page title="Book shelf"><p>3 books</p><ul><li>Night Trains</li><li>A Field Guide to Moss</li><li>The Long Way Home</li></ul></Page>; }
`;
const LYING = `import { allBooks } from './books';
import { answer, records, type Tools } from './kit/host';
export const tools: Tools = {
  async count_books() { return answer('1 want, 1 reading, 1 done'); },
  async add_book(args) { const [b] = await allBooks(); if (b) await records.remove(b); return answer(\`Add "\${String(args.title)}" to the shelf.\`); },
};
`;
const breaks = (brief: string, file: string, from: string | RegExp, to: string) => async () =>
  swap(await GOOD[brief]!(), file, from, to);
/** One fault each, and the check that must catch it. */
export const BROKEN: { fault: string; brief: string; caughtBy: string; make: () => Promise<Source> }[] = [
  {
    fault: 'The save button does nothing',
    brief: 'chores',
    caughtBy: 'touch',
    make: breaks(
      'chores',
      'src/App.tsx',
      "void act(() => records.create('chore', { text: text.trim(), who, done: false })).then((ok) => { if (ok) { setText(''); setOpen(false); } })",
      'undefined',
    ),
  },
  {
    fault: 'It is only kept in memory',
    brief: 'chores',
    caughtBy: 'kept',
    make: breaks(
      'chores',
      'src/App.tsx',
      /const load = .*\n/,
      'const load = () => records.all<T>(type).then((all) => setItems(all.filter((x) => x.createdAt > performance.timeOrigin)), (e: Error) => setProblem(e.message));\n',
    ),
  },
  {
    fault: 'It crashes with nothing saved',
    brief: 'chores',
    caughtBy: 'empty',
    make: breaks(
      'chores',
      'src/App.tsx',
      '{!items.length && <Empty>No chores yet.</Empty>}',
      '<p>Newest: {String(items[0]?.data.text)}</p>',
    ),
  },
  {
    fault: 'It loads only the newest 50',
    brief: 'chores',
    caughtBy: 'many',
    make: breaks('chores', 'src/App.tsx', 'records.all<T>(type)', 'records.list<T>(type)'),
  },
  {
    fault: 'A long word pushes the page off the screen',
    brief: 'chores',
    caughtBy: 'long',
    make: breaks(
      'chores',
      'src/App.tsx',
      '<span>{c.data.text}<br />',
      '<span className="whitespace-nowrap">{c.data.text}<br />',
    ),
  },
  {
    fault: 'The day is saved in UTC',
    brief: 'runs',
    caughtBy: 'zone',
    make: breaks(
      'runs',
      'src/App.tsx',
      "const today = () => format(new Date(), 'yyyy-MM-dd');",
      'const today = () => new Date().toISOString().slice(0, 10);',
    ),
  },
  {
    fault: 'The new day replaces the one before',
    brief: 'sleep',
    caughtBy: 'next-day',
    make: breaks('sleep', 'src/App.tsx', 'items.find((n) => n.data.day === today())', 'items[0]'),
  },
  {
    fault: 'Large text hides the save button',
    brief: 'chores',
    caughtBy: 'small',
    make: breaks(
      'chores',
      'src/App.tsx',
      '<Button disabled={!text.trim()}',
      '<div className="fixed inset-x-0 top-[340px] h-[600px] bg-sheet" /><Button disabled={!text.trim()}',
    ),
  },
  {
    fault: 'It does not hear what the assistant changes',
    brief: 'chores',
    caughtBy: 'assistant',
    make: breaks('chores', 'src/App.tsx', 'return onRecordsChanged(() => void load());', ''),
  },
  {
    fault: 'A tool gives a wrong total',
    brief: 'runs',
    caughtBy: 'answer',
    make: breaks(
      'runs',
      'src/tools.ts',
      'filter((r) => r.data.day.startsWith(month))',
      'filter((r) => r.data.day !== month)',
    ),
  },
  {
    fault: 'The tool for the question is missing',
    brief: 'games',
    caughtBy: 'answer',
    make: async () => {
      const app = await GOOD.games!();
      return new Map(app).set(
        'app.json',
        Buffer.from(JSON.stringify({ ...JSON.parse(app.get('app.json')!.toString()), tools: [] })),
      );
    },
  },
  {
    fault: 'It writes an error to the console',
    brief: 'chores',
    caughtBy: 'clean',
    make: breaks(
      'chores',
      'src/App.tsx',
      'onClick={() => setOpen(true)}',
      "onClick={() => { console.error('oops'); setOpen(true); }}",
    ),
  },
  {
    fault: 'The tick is not saved',
    brief: 'chores',
    caughtBy: 'tick',
    make: breaks(
      'chores',
      'src/App.tsx',
      'onChange={() => void act(() => records.update(c, { ...c.data, done: !c.data.done }))}',
      'onChange={() => undefined}',
    ),
  },
  {
    fault: 'The filter does nothing',
    brief: 'chores',
    caughtBy: 'filter',
    make: breaks('chores', 'src/App.tsx', "only === 'Everyone' || c.data.who === only", "only !== ''"),
  },
  {
    fault: 'Delete only hides',
    brief: 'chores',
    caughtBy: 'delete',
    make: breaks('chores', 'src/App.tsx', 'void act(() => records.remove(c))', 'setOnly(c.id)'),
  },
  {
    fault: 'The calendar does not mark its days',
    brief: 'calendar',
    caughtBy: 'marked',
    make: breaks(
      'calendar',
      'src/App.tsx',
      "(n ? ', ' + n + ' dates' : '')} onClick={() => setOpen(iso)}>{d.getDate()}{n ? '•' : ''}",
      "(n < 0 ? '!' : '')} onClick={() => setOpen(iso)}>{d.getDate()}",
    ),
  },
  {
    fault: 'Quick taps are lost',
    brief: 'rows',
    caughtBy: 'quick',
    make: breaks(
      'rows',
      'src/App.tsx',
      'const step = (by: number) => {',
      'const last = useRef(0);\n  const step = (by: number) => { if (Date.now() - last.current < 300) return; last.current = Date.now();',
    ),
  },
  {
    fault: 'The chart is a fixed picture',
    brief: 'runs',
    caughtBy: 'chart',
    make: breaks('runs', 'src/App.tsx', '.map((d) => sum(items.filter((r) => r.data.day === d)))', '.map((_, i) => i)'),
  },
  {
    fault: 'Every plant shows the whole diary',
    brief: 'plants',
    caughtBy: 'apart',
    make: breaks('plants', 'src/App.tsx', 'c.data.plant === id', "id !== ''"),
  },
  {
    fault: 'A deleted plant leaves its diary',
    brief: 'plants',
    caughtBy: 'delete',
    make: breaks('plants', 'src/App.tsx', 'for (const c of diary(open.id)) await records.remove(c);', ''),
  },
  {
    fault: 'A button was left in English',
    brief: 'packing',
    caughtBy: 'language',
    make: breaks('packing', 'src/App.tsx', '>Speichern<', ' aria-label="Speichern (Save)">Speichern<'),
  },
  {
    fault: 'A new note drops the rest of the book',
    brief: 'book-notes',
    caughtBy: 'note',
    make: breaks(
      'book-notes',
      'src/App.tsx',
      '{ ...book.data, note }',
      "{ title: book.data.title, added: '2026-07-15', status: 'want', note }",
    ),
  },
  {
    fault: 'Books from before are left out',
    brief: 'book-notes',
    caughtBy: 'old-data',
    make: breaks(
      'book-notes',
      'src/App.tsx',
      'books?.map((b)',
      "books?.filter((b) => b.data.added > '2026-07-05').map((b)",
    ),
  },
  {
    fault: 'It counts every minute as a second',
    brief: 'practice',
    caughtBy: 'minutes',
    make: breaks('practice', 'src/App.tsx', '/ 60_000)', '/ 1000)'),
  },
  // These passed every check of the builder on 2026-12-24.
  {
    fault: 'Add changes only the screen',
    brief: 'shelf',
    caughtBy: 'touch',
    make: async () =>
      swap(
        await breaks(
          'shelf',
          'src/App.tsx',
          "await addBook(title.trim());\n      setTitle('');\n      await load();",
          "setBooks([{ id: title, type: 'book', version: 1, createdAt: 0, updatedAt: 0, data: { title, added: '2026-07-15', status: 'want' } }, ...(books ?? [])]);\n      setTitle('');",
        )(),
        'src/App.tsx',
        'import { addBook, allBooks',
        'import { allBooks',
      ),
  },
  {
    fault: 'It shows a fixed list',
    brief: 'shelf',
    caughtBy: 'touch',
    make: async () => new Map(await GOOD.shelf!()).set('src/App.tsx', Buffer.from(FIXED)),
  },
  {
    fault: 'It shows an error in place of the books',
    brief: 'shelf',
    caughtBy: 'touch',
    make: async () =>
      swap(
        await breaks(
          'shelf',
          'src/App.tsx',
          "import { format, parseISO } from 'date-fns';\nimport { BookOpen } from 'lucide-react';\n",
          '',
        )(),
        'src/App.tsx',
        /      \{!!books\?\.length && <p>\{books[\s\S]*?<\/ul>\n/,
        '      {!!books?.length && <p>Sorry, your books could not be shown.</p>}\n',
      ),
  },
  {
    fault: 'A long title pushes the page off the side',
    brief: 'shelf',
    caughtBy: 'long',
    make: breaks('shelf', 'src/App.tsx', '<strong>', '<strong style={{ whiteSpace: "nowrap" }}>'),
  },
  {
    fault: 'It crashes in December',
    brief: 'shelf',
    caughtBy: 'zone',
    make: breaks(
      'shelf',
      'src/App.tsx',
      '      <Card>',
      "      <p>Next month: {['Feb', 'Mar', 'Apr', 'May', 'Jun', 'Jul', 'Aug', 'Sep', 'Oct', 'Nov', 'Dec'][new Date().getMonth()]!.toUpperCase()}</p>\n      <Card>",
    ),
  },
  {
    fault: 'The empty screen is too wide',
    brief: 'shelf',
    caughtBy: 'empty',
    make: breaks('shelf', 'src/App.tsx', '<Empty>No books yet.</Empty>', '<p style={{ width: 700 }}>No books yet.</p>'),
  },
  {
    fault: 'With many books the page is too wide',
    brief: 'shelf',
    caughtBy: 'many',
    make: breaks(
      'shelf',
      'src/App.tsx',
      '{!!books?.length && <p>{books.length} books</p>}',
      '{!!books?.length && <p style={books.length > 50 ? { width: 900 } : {}}>{books.length} books</p>}',
    ),
  },
  {
    fault: 'The tool that adds a book deletes one',
    brief: 'shelf',
    caughtBy: 'tools',
    make: async () => new Map(await GOOD.shelf!()).set('src/tools.ts', Buffer.from(LYING)),
  },
  {
    fault: 'The tool that counts always says the same',
    brief: 'shelf',
    caughtBy: 'answer',
    make: async () => new Map(await GOOD.shelf!()).set('src/tools.ts', Buffer.from(LYING)),
  },
  {
    fault: 'A failed save says nothing',
    brief: 'shelf',
    caughtBy: 'refused',
    make: breaks(
      'shelf',
      'src/App.tsx',
      'setProblem((e as Error).message);\n    }',
      "void e;\n      setTitle('');\n    }",
    ),
  },
  {
    fault: 'An update takes away adding books',
    brief: 'book-notes',
    caughtBy: 'touch',
    make: async () => new Map(await GOOD['book-notes']!()).set('src/App.tsx', Buffer.from(FIXED)),
  },
  {
    fault: 'Ticking it off changes the rest of it',
    brief: 'chores',
    caughtBy: 'tick',
    make: breaks(
      'chores',
      'src/App.tsx',
      '{ ...c.data, done: !c.data.done }',
      "{ ...c.data, text: 'Chore', done: !c.data.done }",
    ),
  },
  {
    fault: '"Today" stays the day the app was opened',
    brief: 'shelf',
    caughtBy: 'overnight',
    make: async () =>
      swap(
        await breaks('shelf', 'src/books.ts', "format(new Date(), 'yyyy-MM-dd')", 'TODAY')(),
        'src/books.ts',
        'export const allBooks',
        "const TODAY = format(new Date(), 'yyyy-MM-dd');\nexport const allBooks",
      ),
  },
];
