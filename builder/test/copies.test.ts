// A data type can say that it only keeps what a service answered last. The rules for a person's own entries then leave
// it out, and the checks make sure that it is true (brief 017).
import './everything.ts';
import assert from 'node:assert/strict';
import { join } from 'node:path';
import { after, describe, test } from 'node:test';
import { AppChecker } from '../src/check/checker.ts';
import { describeApp } from '../src/app/manifest.ts';
import { closeSandbox } from '../src/system/sandbox.ts';
import { collect } from '../src/app/source.ts';
import { withFiles } from './helpers.ts';

after(() => closeSandbox());
const { source: walks } = await collect(join(import.meta.dirname, 'apps/walks'));
const bare = new Map([...walks].filter(([path]) => path !== 'src/Widget.tsx'));
const identity = { id: 'dev.miniapp.made.sky', versionCode: 1 };
const app = JSON.parse(walks.get('app.json')!.toString());
const SKY = {
  name: 'outlook',
  title: 'Last forecast',
  copyOf: 'weather',
  basicTools: ['find'],
  unique: ['day'],
  search: {
    find: {
      when: 'Looking up the last forecast.',
      asks: ['How warm will it be?', 'What was the forecast?', 'Is it warm tomorrow?'],
    },
  },
  schema: {
    type: 'object',
    additionalProperties: false,
    required: ['day', 'high'],
    properties: {
      day: { type: 'string', title: 'Day', format: 'date' },
      high: { type: 'number', title: 'Warmest' },
      note: { type: 'string', title: 'Note', maxLength: 200 },
    },
  },
};
const OUTLOOKS = [
  { day: '2026-07-13', high: 20 },
  { day: '2026-07-14', high: 21 },
  { day: '2026-07-15', high: 22 },
];
/** Only shows the weather, and keeps the last answer. */
const appJson = (type: object = SKY) =>
  JSON.stringify({
    ...app,
    name: 'Sky',
    about: 'How warm it gets.',
    access: [app.access[0]],
    dataTypes: [type],
    examples: { outlook: OUTLOOKS },
  });
const KEEP = `const keep = async (day: string, high: number, note?: string) => {
  const data = { day, high, ...(note ? { note } : {}) }, before = (await records.all<typeof data>('outlook')).find((o) => o.data.day === day);
  await (before ? records.update(before, data) : records.create('outlook', data));
};`;
const screen = (ask: string, more = '') => `import { useEffect, useState } from 'react';
import { format } from 'date-fns';
import { blocks, credits, type Answer } from './kit/blocks';
import { onRecordsChanged, PlatformError, records } from './kit/host';
import { Button, Card, Notice, Page, TextField } from './kit/ui';
${KEEP}
const get = () => blocks.call('weather', 'forecast', { latitude: 52.52, longitude: 13.4, days: 2 });
type Forecast = Awaited<ReturnType<typeof get>>;
export function App() {
  const [answer, setAnswer] = useState<Forecast>(), [problem, setProblem] = useState<PlatformError>(), [saved, setSaved] = useState<{ day: string; high: number }>(), [note, setNote] = useState('');
  const read = () => records.all<{ day: string; high: number }>('outlook').then((all) => setSaved(all[0]?.data));
  const load = async () => { try { ${ask} } catch (e) { setProblem(e as PlatformError); } };
  useEffect(() => { void read(); void load(); }, []);
  useEffect(() => onRecordsChanged(() => void read()), []);
  const lasting = ['ACCESS_OFF'].includes(problem?.reason ?? '');
  void Button; void TextField; void note; void setNote; void format; void ({} as Answer<unknown>);
  return <Page title="Sky"><Card>
    {problem && <Notice>{problem.message}</Notice>}
    {problem && !lasting && <Button onClick={() => void load()}>Try again</Button>}
    {!answer && saved && <p>Kept from {saved.day}: {saved.high} degrees</p>}
    {answer?.data.days[0] && <p>Up to {answer.data.days[0].high} degrees</p>}
    {answer?.stale && <p>From {format(answer.fetchedAt, 'HH:mm')}, because there is no internet</p>}
    {(answer || saved) && <p>{credits.weather}</p>}
    ${more}
  </Card></Page>;
}`;
const ASK =
  'const a = await get(); setAnswer(a); setProblem(undefined); const d = a.data.days[0]; if (d) await keep(d.day, d.high);';
const scenario = (...steps: object[]) =>
  JSON.stringify({
    scenarios: [
      { name: 'You see how warm it gets', data: 'empty', steps: [{ do: 'expectText', text: 'Up to' }, ...steps] },
    ],
  });
async function check(files: Record<string, string>) {
  const r = await new AppChecker({ identity }).check(
    withFiles(bare, {
      'app.json': appJson(),
      'src/App.tsx': screen(ASK),
      'src/walks.ts': 'export {};',
      'scenario.json': scenario(),
      ...files,
    }),
    undefined,
    'proof',
  );
  return { ...r, text: r.problems.map((p) => `[${p.group}] ${p.message}`).join('\n') };
}

test('the mark is only for the checks, and names a service the app asks for', () => {
  const { manifest, problems } = describeApp(appJson(), identity);
  assert.deepEqual(problems, []);
  assert.ok(!JSON.stringify(manifest).includes('copyOf'), 'the phone never sees it');
  const one = JSON.stringify({ ...JSON.parse(appJson()), examples: { outlook: OUTLOOKS.slice(0, 1) } });
  assert.deepEqual(describeApp(one, identity).problems, [], 'one last answer is enough of an example');
  const none = JSON.stringify({ ...JSON.parse(appJson()), examples: { outlook: [] } });
  assert.match(describeApp(none, identity).problems.join(), /examples\.outlook needs a realistic item/);
  assert.match(
    describeApp(appJson({ ...SKY, copyOf: 'health' }), identity).problems.join(),
    /"copyOf" names "health", which this app doesn't ask for/,
  );
  assert.match(
    describeApp(appJson({ ...SKY, basicTools: undefined }), identity).problems.join(),
    /nobody adds or changes it by hand/,
  );
});

describe('an app that keeps the last forecast', { concurrency: 2 }, () => {
  test('passes without anything a person saves', async () => {
    const r = await check({});
    assert.equal(r.text, '');
    assert.ok(r.passed);
  });
  test('without the mark, it is held to the rules for what a person saves', async () => {
    const { copyOf: _, ...plain } = SKY;
    assert.match((await check({ 'app.json': appJson(plain) })).text, /saves something by touch/);
  });
  test('is refused when the marked items are saved although the person said no to the service', async () => {
    assert.match(
      (await check({ 'src/App.tsx': screen(`void keep(format(new Date(), 'yyyy-MM-dd'), 1); ${ASK}`) })).text,
      /marked as a copy, but it is saved while the person says no/,
    );
  });
  test('is refused when they hold what was typed', async () => {
    const more = `<TextField label="Note" value={note} onChange={(e) => setNote(e.target.value)} /><Button disabled={!answer} onClick={() => void keep(answer!.data.days[0]!.day, 1, note)}>Save</Button>`;
    const r = await check({
      'src/App.tsx': screen(ASK, more),
      'scenario.json': scenario(
        { do: 'type', label: 'Note', text: 'Bring the washing in' },
        { do: 'tap', role: 'button', name: 'Save' },
      ),
    });
    assert.match(r.text, /marked as a copy, but it holds words that were typed/);
  });
  test('may hold a word that was searched for, when the service answers with it', async () => {
    const more = `<TextField label="Note" value={note} onChange={(e) => setNote(e.target.value)} /><Button disabled={!answer} onClick={() => void keep(answer!.data.days[0]!.day, 1, note)}>Save</Button>`;
    const r = await check({
      'src/App.tsx': screen(ASK, more),
      'scenario.json': scenario(
        { do: 'type', label: 'Note', text: '2026-07-16' },
        { do: 'tap', role: 'button', name: 'Save' },
      ),
    });
    assert.doesNotMatch(r.text, /words that were typed/);
  });
  test('is not refused because a typed word is part of another word that was kept', async () => {
    const more = `<TextField label="Note" value={note} onChange={(e) => setNote(e.target.value)} /><Button disabled={!answer} onClick={() => void keep(answer!.data.days[0]!.day, 1, 'Unsunny')}>Save</Button>`;
    const r = await check({
      'src/App.tsx': screen(ASK, more),
      'scenario.json': scenario(
        { do: 'type', label: 'Note', text: 'sunny' },
        { do: 'tap', role: 'button', name: 'Save' },
      ),
    });
    assert.doesNotMatch(r.text, /words that were typed/);
  });
  test('is refused when a tool saves them', async () => {
    const tool = {
      name: 'note_sky',
      title: 'Note the sky',
      description: 'Writes a note about the sky of a day.',
      inputSchema: {
        type: 'object',
        additionalProperties: false,
        required: ['day', 'note'],
        properties: {
          day: { type: 'string', title: 'Day', format: 'date' },
          note: { type: 'string', title: 'Note', maxLength: 200 },
        },
      },
      annotations: { readOnlyHint: false, destructiveHint: false },
      search: {
        when: 'Writing a note about the sky.',
        asks: ['Note that the sky is red', 'Write down the sky', 'Add a note about the sky'],
      },
    };
    const r = await check({
      'app.json': JSON.stringify({ ...JSON.parse(appJson()), tools: [tool] }),
      'src/tools.ts': `import { records, type Tools } from './kit/host';
export const tools: Tools = { note_sky: async (input) => { await records.create('outlook', { day: '2026-07-20', high: 1, note: String(input.note) }); return { content: [{ type: 'text', text: 'Noted.' }] }; } };`,
      'scenario.json': scenario({
        do: 'callTool',
        tool: 'note_sky',
        input: { day: '2026-07-20', note: 'Red' },
        expectChanges: 1,
      }),
    });
    assert.match(r.text, /marked as a copy, but this tool saves it/);
  });
  test('is refused when nothing saves them', async () => {
    assert.match(
      (await check({ 'src/App.tsx': screen(ASK.replace('if (d) await', 'if (d && d.high > 900) await')) })).text,
      /nothing saves it when the service answers/,
    );
  });
  test('a test that fails in one place only is told what differs there', async () => {
    const r = await check({
      'src/App.tsx': screen(ASK, '{new Date().getHours() < 12 && <p>Good morning</p>}'),
      'scenario.json': scenario({ do: 'expectText', text: 'Good morning' }),
    });
    assert.match(
      r.text,
      /The same steps pass at 2026-07-15 08:00 in Auckland\. .*it is 20:00 where it fails and 08:00 where it passes, and UTC is on 2026-07-16 for the first and 2026-07-14 for the second/,
    );
  });
});

describe('what the checks once held against good apps', { concurrency: 2 }, () => {
  test('an app that waits a moment before it asks still says what went wrong', async () => {
    assert.equal(
      (await check({ 'src/App.tsx': screen(`await new Promise((done) => setTimeout(done, 700)); ${ASK}`) })).text,
      '',
    );
  });

  test('a strange answer may take the place of the last one', async () => {
    const noted = JSON.parse(appJson());
    for (const item of noted.examples.outlook) item.note = 'Mild and dry';
    const files = {
      'app.json': JSON.stringify(noted),
      'scenario.json': scenario().replace('"empty"', '"examples"'),
      'src/App.tsx': screen(
        ASK.replace(
          'keep(d.day, d.high);',
          "{ await keep(d.day, d.high, d.high > 40 ? 'Far too hot' : 'Mild and dry'); await read(); }",
        ).replace('await {', '{'),
        '{(saved as { note?: string } | undefined)?.note && <p>{(saved as { note?: string }).note}</p>}',
      ).replace('all[0]?.data', 'all.sort((a, b) => b.updatedAt - a.updatedAt)[0]?.data'),
    };
    assert.equal((await check(files)).text, '');
  });
});
