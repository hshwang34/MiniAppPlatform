// What an app may use is read from the catalog everywhere: in the manifest, the kit, the instructions, the agreed list, the
// platform's question and the listing. A new entry in the catalog must need no change here.
import './everything.ts';
import assert from 'node:assert/strict';
import { join } from 'node:path';
import { test } from 'node:test';
import { judgeWish, WISHES } from '../src/benchmark/wishes.ts';
import { conditionsOf, readScenarios } from '../src/browser/scenario.ts';
import {
  addressProblem,
  CATALOG,
  outsideProblems,
  asOutside,
  questionAbout,
  questionAboutSending,
  standIn,
  usesFrom,
  usesLines,
  type Block,
  type Outside,
} from '../src/app/catalog.ts';
import { buildersBlocks, designersBlocks, instructions, kitModule } from '../src/app/kit.ts';
import { readListing } from '../src/app/listing.ts';
import { describeApp } from '../src/app/manifest.ts';
import { designerRules } from '../src/mockup/looks.ts';
import { changeLines, numbered, plain } from '../src/mockup/lines.ts';
import { cantKeep } from '../src/benchmark/listing.ts';
import { promises } from '../src/mockup/promises.ts';
import { notAgreed } from '../src/build/agreed.ts';
import { collect, type Source } from '../src/app/source.ts';

const identity = { id: 'dev.miniapp.made.walks', versionCode: 1 };
const load = async (name: string) => (await collect(join(import.meta.dirname, 'apps', name))).source;
const [books, walks] = await Promise.all([load('books'), load('walks')]);
const describe = (source: Source, access?: unknown) =>
  describeApp(
    JSON.stringify({ ...JSON.parse(source.get('app.json')!.toString()), ...(access ? { access } : {}) }),
    identity,
  );

test('an app that uses nothing outside keeps the first format', () => {
  const { manifest } = describe(books);
  assert.equal(manifest!.formatVersion, 1);
  assert.deepEqual(manifest!.access, [{ capability: 'records', reason: 'To keep your list of books' }]);
  assert.equal(describe(walks).manifest!.formatVersion, 2);
  assert.deepEqual(describe(walks).problems, []);
});

test('access is held to the rules of the platform', () => {
  const health = (more: object) => ({
    capability: 'block',
    name: 'health',
    operations: ['steps'],
    days: 7,
    reason: 'Shows them.',
    ...more,
  });
  const web = (...addresses: string[]) => ({ capability: 'web', addresses, reason: 'Loads them.' });
  for (const [what, access, says] of [
    ['an unknown block', [health({ name: 'horoscope' })], /There is no block "horoscope"/],
    ['an unknown operation', [health({ operations: ['mood'] })], /no operation "mood"/],
    ['no operation', [health({ operations: [] })], /at least one operation/],
    ['an operation twice', [health({ operations: ['steps', 'steps'] })], /"steps" twice/],
    ['a block twice', [health({}), health({ operations: ['sleep'] })], /"health" is asked for twice/],
    ['web twice', [web('https://a.example/'), web('https://b.example/')], /"web" is asked for twice/],
    ['too many days', [health({ days: 31 })], /1 to 30 days/],
    ['no days', [health({ days: 0 })], /1 to 30 days/],
    ['half a day', [health({ days: 1.5 })], /1 to 30 days/],
    [
      'days where nothing looks back',
      [{ capability: 'block', name: 'weather', operations: ['forecast'], days: 3, reason: 'r' }],
      /"weather" has no "days"/,
    ],
    ['four addresses', [web(...['a', 'b', 'c', 'd'].map((x) => `https://${x}.example/`))], /1 to 3/],
    ['an address twice', [web('https://a.example/', 'https://a.example/')], /there twice/],
    ['a blank reason', [health({ reason: ' ' })], /reason for health/],
    ['a reason of two lines', [health({ reason: 'a\nb' })], /reason for health/],
  ] as const)
    assert.match(describe(walks, access).problems.join('\n'), says, what);
});

test('an address has one plain form', () => {
  for (const good of [
    'https://api.example.org/',
    'https://a-b.example.co.uk/x/y_z/~u/1.0/',
    'https://xn--bcher-kva.example/data/',
  ])
    assert.equal(addressProblem(good), undefined, good);
  for (const bad of [
    'http://api.example.org/',
    'https://api.example.org',
    'https://API.example.org/',
    'https://api.example.org:443/',
    'https://me@api.example.org/',
    'https://localhost/',
    'https://10.0.0.1/',
    'https://[::1]/',
    'https://api.example.org/a',
    'https://api.example.org/a/../b/',
    'https://api.example.org/./',
    'https://api.example.org//',
    'https://api.example.org/?a=1/',
    'https://api.example.org/#a/',
    'https://api.example.org/%2e/',
    'https://api.example.org/a b/',
    'https://-a.example.org/',
    'https://a..example.org/',
    'https://api.example.org./',
    'https://bücher.example/',
    'https:/api.example.org/',
    ' https://api.example.org/',
    'https://api.example.org/\\a/',
  ])
    assert.ok(addressProblem(bad), bad);
});

/** An entry that the catalog doesn't have, to show that nothing knows the entries by name. */
const SEA: Block = {
  name: 'sea',
  kind: 'service',
  title: 'Tides',
  service: 'Harbor Office',
  credit: 'Tides by the Harbor Office',
  private: false,
  consent: 1,
  operations: [
    {
      name: 'today',
      title: 'Today',
      says: 'It asks for the tides of one harbor.',
      text: true,
      live: true,
      freshFor: 60,
      usableFor: 600,
      perHour: 5,
      perDay: 9,
      params: {
        type: 'object',
        additionalProperties: false,
        required: ['harbor'],
        properties: { harbor: { type: 'string', maxLength: 40 } },
      },
      result: {
        type: 'object',
        additionalProperties: false,
        required: ['heights'],
        properties: { heights: { type: 'array', items: { type: 'number' } }, note: { type: 'string' } },
      },
    },
  ],
};

test('the kit and the instructions hold every entry of the catalog, and one that comes later too', async () => {
  const [agent, plan, mockup] = [await instructions('AGENT.md'), await instructions('PLAN.md'), await designerRules()];
  for (const text of [agent, plan, mockup]) assert.doesNotMatch(text, /\{\{[#/]?\w+\}\}/, 'nothing is left to fill in');
  for (const block of CATALOG) {
    for (const o of block.operations) {
      assert.ok(agent.includes(`\`${o.name}\`: ${o.says}`), `${block.name}.${o.name}`);
      for (const text of [plan, mockup])
        assert.ok(text.includes(`\`${o.name}\`, ${o.title}`), `${block.name}.${o.name}`);
    }
    if (block.credit)
      for (const text of [agent, plan, mockup, kitModule()]) assert.ok(text.includes(block.credit), block.credit);
  }
  const more = [...CATALOG, SEA];
  assert.match(kitModule(more), /sea: \{\n {4}today: \{\n {6}values: \{\n.*harbor: string;/);
  assert.match(kitModule(more), /heights: number\[\];\n\s+note\?: string;/);
  assert.match(kitModule(more), /"sea": "Tides by the Harbor Office"/);
  assert.match(kitModule(more), /watch: </, 'what keeps sending gets its own call');
  assert.doesNotMatch(kitModule([{ ...SEA, operations: [{ ...SEA.operations[0]!, live: false }] }]), /watch: </);
  assert.match(buildersBlocks(more), /Tides \(Harbor Office\)[\s\S]*At most 5 requests an hour and 9 a day/);
  assert.match(designersBlocks(more), /`today`, Today: heights and note/);
});

test('every stand-in is there, with real days in it', () => {
  for (const block of CATALOG) {
    for (const o of block.operations)
      for (const name of ['ok', 'empty', 'short', 'hostile'])
        assert.doesNotMatch(
          JSON.stringify(standIn(block.name, o.name, name, '2026-07-15')),
          /\$today/,
          `${block.name}.${o.name} ${name}`,
        );
  }
});

test("the platform's question has the words of the catalog and the manifest", () => {
  const app = (...access: Outside[]) => ({ name: 'Nights', access });
  const health: Outside = {
    capability: 'block',
    name: 'health',
    operations: ['sleep', 'steps'],
    days: 30,
    reason: 'Shows your nights.',
  };
  const weather: Outside = { capability: 'block', name: 'weather', operations: ['forecast'], reason: 'r' };
  const web: Outside = { capability: 'web', addresses: ['https://api.example.org/v1/'], reason: 'r' };
  const alone = questionAbout(app(health), 'health');
  assert.equal(alone.title, 'Let Nights read your health data?');
  assert.deepEqual(
    alone.ticks.map((t) => t.title),
    ['Steps', 'Sleep'],
  );
  assert.deepEqual(alone.lines, [
    'It gets a summary for each day: the last 30 days, and new days when you open the app.',
    'This app has no way to send it anywhere.',
  ]);
  assert.deepEqual([alone.says, alone.yes, alone.no], ['Shows your nights.', 'Allow', 'Not now']);
  assert.equal(
    questionAbout(app(health, weather), 'health').lines[1],
    'This app also uses Weather (Open-Meteo). What it reads can be sent there.',
  );
  assert.equal(questionAbout(app(health, web), 'health').lines.length, 1);
  const service = questionAbout(app(weather), 'weather');
  assert.equal(service.title, 'Let Nights use Weather?');
  assert.match(service.lines[0]!, /Open-Meteo also sees your internet address\.$/);
  const address = questionAbout(app(web), 'web');
  assert.deepEqual(
    [address.title, address.addresses, address.yes],
    ['Let Nights connect to this address?', ['https://api.example.org/v1/'], 'Connect'],
  );
  const both = questionAboutSending(app(health, web), 'web');
  assert.equal(both.title, 'Let Nights send your health data to this address?');
  assert.equal(
    both.lines[0],
    'This app can read your steps and your sleep. It may have saved copies, and those can be sent too.',
  );
  assert.deepEqual([both.no, both.yes, both.main], ['Keep them apart', 'Allow sending', 'no']);
});

test('the agreed list says what the app uses, in the words of the catalog and never of the AI', () => {
  const uses = {
    blocks: [
      { name: 'weather', operations: ['forecast'] },
      { name: 'health', operations: ['sleep'], days: 30 },
    ],
    addresses: ['https://api.example.org/v1/'],
  };
  const lines = usesLines(uses);
  assert.equal(lines.length, 2);
  assert.match(lines[0]!, /^Uses .*your sleep \(30 days\)/);
  assert.match(lines[0]!, /Weather \(Open-Meteo\)/);
  assert.equal(lines[1], 'Connects to https://api.example.org/v1/');
  assert.deepEqual(usesLines({}), []);
  const app = numbered({ summary: 's', statements: ['a', 'b', 'c'], assumptions: [], uses });
  assert.deepEqual(plain(app).uses, uses);
  const same = changeLines(app, []),
    none = changeLines(app, [], {});
  assert.ok(!Array.isArray(same) && !Array.isArray(none));
  assert.deepEqual([same.uses, none.uses], [uses, undefined], 'it stays until the designer changes it');
  assert.match(
    (changeLines(app, [], { blocks: [{ name: 'horoscope', operations: ['x'] }] }) as string[]).join(),
    /There is no block "horoscope"/,
  );
});

test('the app asks for exactly what was agreed', () => {
  const agreed = {
    blocks: [
      { name: 'health', operations: ['steps', 'sleep'], days: 7 },
      { name: 'weather', operations: ['forecast'] },
    ],
  };
  const say = (uses: object | undefined, source = walks) =>
    notAgreed(uses ?? {}, source)
      .map((p) => p.message)
      .join('\n');
  assert.equal(say(agreed), '');
  assert.equal(say(usesFrom(describe(walks).app!.access)), '', 'what an app has can be agreed to as it is');
  assert.equal(say(undefined, books), '');
  assert.match(say(undefined), /It asks for .*names nothing of the kind/);
  assert.match(
    say({ blocks: [{ ...agreed.blocks[0]!, days: 30 }, agreed.blocks[1]!] }),
    /your steps and sleep \(7 days\)[\s\S]*agreed that the app uses your steps and sleep \(30 days\)/,
  );
  assert.match(
    say({ ...agreed, addresses: ['https://api.example.org/v1/'] }),
    /agreed that the app uses https:\/\/api\.example\.org\/v1\//,
  );
});

test("the listing's uses come from the manifest and never from the AI", () => {
  const { app, manifest } = describe(walks),
    text = walks.get('listing.json')!.toString();
  const { listing, problems } = readListing(text, manifest!, { examples: app!.examples, said: [] });
  assert.deepEqual(problems, []);
  assert.equal(listing!.uses!.length, 2);
  assert.ok(listing!.uses!.includes('your steps and sleep (7 days)'));
  assert.match(
    readListing(JSON.stringify({ ...JSON.parse(text), uses: ['nothing'] }), manifest!, {
      examples: app!.examples,
      said: [],
    }).problems.join(),
    /uses/,
  );
  const plainApp = describe(books);
  assert.equal(
    readListing(books.get('listing.json')!.toString(), plainApp.manifest!, {
      examples: plainApp.app!.examples,
      said: [],
    }).listing!.uses,
    undefined,
  );
});

test('a promise is judged by what the app uses', () => {
  const weather = { blocks: [{ name: 'weather', operations: ['forecast'] }] };
  assert.equal(promises(["Shows today's weather."]).length, 1);
  assert.deepEqual(promises(["Shows today's weather."], weather), []);
  assert.deepEqual(
    promises(['It reminds you every evening around 8.', 'A notification comes daily, around nine.']),
    [],
  );
  for (const wrong of [
    'It reminds you every evening at 8.',
    'It notifies you at exactly 7:30.',
    'The timer rings when the eggs are done.',
    'It is an alarm clock.',
    'It reminds you when you arrive home.',
    'It notifies you if you forgot to walk.',
  ])
    assert.ok(promises([wrong], weather).length, wrong);
});

test('an app that uses location may speak of where the phone is, and no other app may', () => {
  const location = { blocks: [{ name: 'location', operations: ['current'] }] };
  const weather = { blocks: [{ name: 'weather', operations: ['forecast'] }] };
  for (const said of ['It knows where you are.', 'It uses your current location.']) {
    assert.equal(promises([said]).length, 1, said);
    assert.equal(promises([said], weather).length, 1, said);
    assert.deepEqual(promises([said], location), [], said);
  }
  // What the location block can't do stays a promise it can't keep.
  assert.equal(promises(['It tracks your route in the background.'], location).length, 1);
  assert.equal(cantKeep(['your location'], [], false), 'your location');
  assert.equal(cantKeep(['your location'], [], true), undefined);
  assert.equal(cantKeep(['photos of the place'], [], true), 'photos of the place');
  // The question about a service names what the app was allowed to read before.
  const app = {
    name: 'Runs',
    access: [
      { capability: 'block', name: 'location', operations: ['current'], reason: 'r' },
      { capability: 'block', name: 'weather', operations: ['forecast'], reason: 'r' },
    ],
  };
  assert.equal(questionAbout(app, 'weather').lines.length, 1);
  assert.deepEqual(questionAbout(app, 'weather', undefined, ['location']).lines.slice(1), [
    'This app also reads your location. It can be sent there.',
  ]);
  assert.equal(
    questionAbout(app, 'location').lines[1],
    'This app also uses Weather (Open-Meteo). What it reads can be sent there.',
  );
});

test('scenarios can only set what the app asks for', () => {
  const { manifest } = describe(walks);
  const scenario = (more: object, steps: object[] = [{ do: 'expectText', text: 'x' }]) => {
    const base = JSON.parse(walks.get('scenario.json')!.toString()) as { scenarios: object[] };
    return readScenarios(
      JSON.stringify({ scenarios: [...base.scenarios, { name: 'More', data: 'empty', steps, ...more }] }),
      manifest!,
    );
  };
  const { scenarios, problems } = scenario({ weather: 'offline', health: 'refused', notifications: 'off' });
  assert.deepEqual(problems, []);
  assert.deepEqual(conditionsOf(scenarios.at(-1)!, manifest!), {
    grants: { weather: 'allowed', health: 'off' },
    standIns: { weather: 'offline' },
    notifications: 'off',
  });
  assert.match(scenario({ weather: 'sunny' }).problems.join(), /weather/);
  assert.match(
    scenario({ web: { 'https://api.example.org/v1/a': { data: 1 } } }).problems.join(),
    /not below an address/,
  );
  assert.match(scenario({}, [{ do: 'answerAccess', answer: 'allow' }]).problems.join(), /needs "access": "ask"/);
  assert.match(scenario({}, [{ do: 'moveTo', latitude: 1, longitude: 2 }]).problems.join(), /tells the position/);
});

test('the wishes name real blocks, one must come out without a notification, and at least two can not be kept', () => {
  assert.equal(new Set(WISHES.map((w) => w.id)).size, WISHES.length);
  for (const wish of WISHES) {
    assert.deepEqual(outsideProblems(asOutside(wish.uses ?? {})), [], wish.id);
    assert.deepEqual(judgeWish(wish, { uses: wish.uses, notifies: wish.notifies ?? false }), [], wish.id);
  }
  assert.ok(WISHES.filter((w) => w.cannot && !Object.keys(w.uses ?? {}).length).length >= 2);
  const quiet = WISHES.find((w) => w.id === 'quiet-diary')!;
  assert.match(judgeWish(quiet, { notifies: true }).join(), /nobody asked for/);
  assert.match(judgeWish(quiet, { uses: WISHES[0]!.uses, notifies: false }).join(), /doesn't need/);
});
