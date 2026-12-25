import { readdir, readFile } from 'node:fs/promises';
import { join } from 'node:path';
import { ScriptedAgent, type Hands, type Round } from './scripted.ts';
import type { AgentJob } from './types.ts';

const apps = join(import.meta.dirname, '../../test/apps');
const PLAN = {
  decision: 'build', summary: 'A list of your books, with the day you added each one.',
  assumptions: ['This is a prepared example. No AI read your request.'],
  statements: ['You can add a book', 'Each book shows its day', 'The list is still there after a restart'],
};
const AGAIN = '// Made again, as asked.\n';
const LAYOUTS = [
  { name: 'List first', description: 'Your books at the top, and a button to add one below.', order: 'column' },
  { name: 'Add first', description: 'A field to add a book at the top, and your books below.', order: 'column-reverse' },
].map(({ name, description, order }) => ({
  name, description,
  html: '<main><h1>Book shelf</h1><div class="parts"><ul><li>Night Trains</li><li>A Field Guide to Moss</li><li>The Long Way Home</li></ul><button>Add a book</button></div></main>',
  css: `.parts{display:flex;flex-direction:${order};gap:16px}ul{margin:0;padding:16px;list-style:none;background:var(--sheet);border-radius:var(--corner-card)}li{padding:12px 0}button{min-height:48px;border:0;border-radius:var(--corner);background:var(--accent);color:var(--on-accent);font:inherit}`,
}));

/**
 * Stands in for the AI, so that Studio can be tried for free. It always makes the same prepared app, and a
 * word in brackets shows another path: [decline], [alternative] or [problem].
 */
export const demoAgent = () => new ScriptedAgent((job) => ({ act: (hands) => act(hands, job) }) satisfies Round);

async function act(hands: Hands, job: AgentJob) {
  const has = (name: string) => job.tools.some((t) => t.name === name);
  const said = (word: string) => job.request.includes(`[${word}]`);
  if (has('submit_plan')) {
    const plan = said('decline') ? { ...PLAN, decision: 'decline', reason: "I can't make this app." }
      : said('alternative') && !job.request.includes('They agreed') ? { ...PLAN, decision: 'offer_alternative', reason: "A mini-app can't send anything over the internet." } : PLAN;
    await hands.call('submit_plan', plan);
    if (plan.decision !== 'build') return;
  }
  if (has('offer_layouts')) return void await hands.call('offer_layouts', { layouts: LAYOUTS });
  if (job.resume) return; // Asked to repair the problem below, which goes away once the person picks a fix.
  const files = await prepared('books');
  if (said('problem') && !job.request.includes('The person chose')) files['src/App.tsx'] = String(files['src/App.tsx']).replace('<Page', '<Page data-broken={missing}');
  // An app that is still what the build started from is refused, and this one is always the same. So a change to it
  // gets one more line that does nothing.
  // With an agreed design, the app must use its file and show the words of the draft.
  if (await readFile(join(job.folder, 'src/design.css')).then(() => true, () => false)) {
    files['src/App.tsx'] = `import './design.css';\n${String(files['src/App.tsx']).replace('>Add</Button>', '>Add a book</Button>').replace('<p>{books.length} books</p>', '<p className="lead">{books.length} books</p>')}`;
    files['scenario.json'] = String(files['scenario.json']).replaceAll('"name": "Add"', '"name": "Add a book"');
    delete files['src/design.css'];
  }
  const app = String(files['src/App.tsx']);
  const now = await readFile(join(job.folder, 'src/App.tsx'), 'utf8').catch(() => '');
  if (now.startsWith(app)) files['src/App.tsx'] = `${now}${AGAIN}`;
  await hands.write(files);
  await hands.call('check_app');
}

export async function prepared(name: string): Promise<Record<string, Buffer | string>> {
  const files: Record<string, Buffer> = {};
  for (const entry of await readdir(join(apps, name), { recursive: true, withFileTypes: true })) {
    const full = join(entry.parentPath, entry.name);
    if (entry.isFile() && !entry.name.startsWith('.')) files[full.slice(join(apps, name).length + 1)] = await readFile(full);
  }
  return files;
}
