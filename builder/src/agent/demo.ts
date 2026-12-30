import { readdir, readFile } from 'node:fs/promises';
import { join } from 'node:path';
import { ScriptedAgent, type Hands, type Round } from './scripted.ts';
import { WIDGET } from '../app/source.ts';
import { worldOf } from '../app/worlds.ts';
import type { AgentJob } from './types.ts';

const apps = join(import.meta.dirname, '../../test/apps');
const BOOK_PLAN = {
  decision: 'build',
  summary: 'A list of your books, with the day you added each one.',
  assumptions: ['This is a prepared example. No AI read your request.'],
  statements: ['You can add a book', 'Each book shows its day', 'The list is still there after a restart'],
};
/**
 * The second prepared app. It is made when the person's words fit `wanted`, and it uses the weather block, so the
 * whole way of an app that reaches outside can be tried for free.
 */
export const RUN_PLANNER = {
  wanted: /\b(runs?|running|runner|jog\w*|weather|forecast)\b/i,
  summary: 'The weather of the next days where you run, and a reminder in the morning.',
  statements: [
    'You can search the place where you run',
    'The next days show their weather',
    'The place is still there after a restart',
    'You can be reminded in the morning',
  ],
  assumptions: ['This is a prepared example. No AI read your request.'],
  uses: { blocks: [{ name: 'weather', operations: ['find_place', 'forecast'] }] },
};
const RUN_PLAN = (({ wanted: _, ...plan }) => ({ decision: 'build', ...plan }))(RUN_PLANNER);
const AGAIN = '// Made again, as asked.\n';
const LAYOUTS = [
  { name: 'List first', description: 'Your books at the top, and a button to add one below.', order: 'column' },
  {
    name: 'Add first',
    description: 'A field to add a book at the top, and your books below.',
    order: 'column-reverse',
  },
].map(
  layout(
    '<h1>Book shelf</h1>',
    '<ul><li>Night Trains</li><li>A Field Guide to Moss</li><li>The Long Way Home</li></ul><button>Add a book</button>',
  ),
);
const RUN_LAYOUTS = [
  {
    name: 'Forecast first',
    description: 'The next days at the top, and the search for a place below.',
    order: 'column',
  },
  {
    name: 'Search first',
    description: 'The search for a place at the top, and the next days below.',
    order: 'column-reverse',
  },
].map(
  layout(
    '<h1>Run planner</h1>',
    '<ul><li>Wed: partly cloudy</li><li>Thu: rain</li><li>Fri: showers</li></ul><button>Search</button>',
  ),
);

function layout(head: string, parts: string) {
  return ({ name, description, order }: { name: string; description: string; order: string }) => ({
    name,
    description,
    html: `<main>${head}<div class="parts">${parts}</div></main>`,
    css: `.parts{display:flex;flex-direction:${order};gap:16px}ul{margin:0;padding:16px;list-style:none;background:var(--sheet);border-radius:var(--corner-card)}li{padding:12px 0}button{min-height:48px;border:0;border-radius:var(--corner);background:var(--accent);color:var(--on-accent);font:inherit}`,
  });
}

/**
 * Stands in for the AI, so that Studio can be tried for free. It makes one of two prepared apps: the run planner
 * when the person's words ask for runs or weather, and else the shelf of books. A word in brackets shows another
 * path: [decline], [alternative] or [problem].
 */
export const demoAgent = () => new ScriptedAgent((job) => ({ act: (hands) => act(hands, job) }) satisfies Round);

async function act(hands: Hands, job: AgentJob) {
  const has = (name: string) => job.tools.some((t) => t.name === name);
  const said = (word: string) => job.request.includes(`[${word}]`);
  // A build knows it by the plan the person agreed to, and a change by the app in the folder. Their words may have moved on.
  const runs =
    job.request.includes(RUN_PLANNER.summary) ||
    (await readFile(join(job.folder, 'app.json'), 'utf8').then(
      (text) => text.includes('"Run planner"'),
      () => false,
    )) ||
    (has('submit_plan') && RUN_PLANNER.wanted.test(job.request));
  if (has('submit_plan')) {
    const PLAN = runs ? RUN_PLAN : BOOK_PLAN;
    const plan = said('decline')
      ? { ...PLAN, decision: 'decline', reason: "I can't make this app." }
      : said('alternative') && !job.request.includes('They agreed')
        ? { ...PLAN, decision: 'offer_alternative', reason: "A mini-app can't send anything over the internet." }
        : PLAN;
    await hands.call('submit_plan', plan);
    if (plan.decision !== 'build') return;
  }
  if (has('offer_layouts')) return void (await hands.call('offer_layouts', { layouts: runs ? RUN_LAYOUTS : LAYOUTS }));
  if (job.resume) return; // Asked to repair the problem below, which goes away once the person picks a fix.
  const files = await prepared(runs ? 'runs' : 'books');
  if (said('problem') && !job.request.includes('The person chose'))
    files['src/App.tsx'] = String(files['src/App.tsx']).replace('<Page', '<Page data-broken={missing}');
  // An app that is still what the build started from is refused, and this one is always the same. So a change to it
  // gets one more line that does nothing.
  // With an agreed design, the app must use its file and show the words of the draft.
  const designed = await readFile(join(job.folder, 'src/design.css')).then(
    () => true,
    () => false,
  );
  if (designed && runs) {
    files['src/App.tsx'] = `import './design.css';\n${String(files['src/App.tsx'])
      .replace(
        '<Empty>Search the place where you run.</Empty>',
        '<p className="lead">Search the place where you run.</p>',
      )
      .replace('<p className="text-ink-soft">{credits.weather}</p>', '<p className="label">{credits.weather}</p>')
      .replace('Button, Card, Empty, Notice,', 'Button, Card, Notice,')}`;
  } else if (designed) {
    files['src/App.tsx'] =
      `import './design.css';\n${String(files['src/App.tsx']).replace('>Add</Button>', '>Add a book</Button>').replace('<p>{books.length} books</p>', '<p className="lead">{books.length} books</p>')}`;
    files['scenario.json'] = String(files['scenario.json']).replaceAll('"name": "Add"', '"name": "Add a book"');
  }
  delete files['src/design.css'];
  const app = String(files['src/App.tsx']);
  const now = await readFile(join(job.folder, 'src/App.tsx'), 'utf8').catch(() => '');
  if (now.startsWith(app)) files['src/App.tsx'] = `${now}${AGAIN}`;
  await hands.write(files);
  if (has('choose_world')) await hands.call('choose_world', ideasFor(files));
  await hands.call('check_app');
}

/** Three ideas for the widget of a prepared app. The best is the one it already is. */
export const ideasFor = (files: Record<string, Buffer | string>) => ({
  best: 1,
  ideas: [worldOf(new Map([[WIDGET, Buffer.from(files[WIDGET]!)]]))!, 'a paper boat', 'a tin drum'].map((world) => ({
    world,
    shows: 'It fills up with everything that is saved.',
  })),
});

export async function prepared(name: string): Promise<Record<string, Buffer | string>> {
  const files: Record<string, Buffer> = {};
  for (const entry of await readdir(join(apps, name), { recursive: true, withFileTypes: true })) {
    const full = join(entry.parentPath, entry.name);
    if (entry.isFile() && !entry.name.startsWith('.'))
      files[full.slice(join(apps, name).length + 1)] = await readFile(full);
  }
  return files;
}
