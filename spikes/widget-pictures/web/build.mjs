// Makes a page with only the widget for every app in gallery/apps, and a few states to step through.
import { cpSync, existsSync, mkdirSync, readFileSync, readdirSync, rmSync, symlinkSync, writeFileSync } from 'node:fs';
import { join, resolve } from 'node:path';
import { pathToFileURL } from 'node:url';
const here = import.meta.dirname, repo = resolve(here, '../../..'), tools = join(repo, 'builder/toolchain');
const lib = (file) => import(pathToFileURL(join(tools, 'node_modules', file)).href);
const { build } = await lib('vite/dist/node/index.js');
const react = (await lib('@vitejs/plugin-react/dist/index.js')).default;
const out = join(here, '../build/assets'), work = join(here, '../build/web');
const TODAY = '2026-07-15';

/** What a tap changes: a function from one state to the next. `of` finds the items of one type. */
const CHANGES = {
  glasses: (s) => { const d = s.of('day').find((i) => i.data.day === TODAY); d.data.glasses = d.data.glasses >= 8 ? 1 : d.data.glasses + 1; },
  nights: (s) => { const d = s.of('night').find((i) => i.data.day === TODAY); d.data.hours = d.data.hours >= 8 ? 4 : d.data.hours + 1; },
  plants: (s) => { const p = s.of('plant').sort((a, b) => a.data.watered.localeCompare(b.data.watered))[0]; p.data.watered = TODAY; },
  days: (s) => { const p = s.of('countdown').find((i) => i.data.name === 'Lisbon'); p.data.day = `2026-08-${String(30 - s.step * 5).padStart(2, '0')}`; },
  run: (s) => s.add('run', { day: TODAY, distance: 3.8 + s.step * 0.3 }),
  movies: (s) => { for (const m of s.of('movie')) delete m.data.picked; s.of('movie').filter((m) => !m.data.seen)[s.step].data.picked = TODAY; },
  streak: (s) => (s.step === 1 ? s.add('day', { day: TODAY }) : s.remove(s.of('day').at(-1 - s.step))),
  coffee: (s) => s.add('cup', { day: TODAY, time: `1${s.step + 2}:15` }),
  turn: (s) => { const p = s.of('person').sort((a, b) => a.data.turns.length - b.data.turns.length)[0]; p.data.turns.push(TODAY); },
  reading: (s) => { const b = s.of('book').find((i) => i.data.status === 'reading'); b.data.page = Math.min(b.data.pages, b.data.page + 40); },
  coins: (s) => s.add('money', { amount: 40, way: 'Put in', day: TODAY }),
  calls: (s) => { s.of('person').sort((a, b) => a.data.talked.localeCompare(b.data.talked))[0].data.talked = TODAY; },
  practice: (s) => s.add('session', { day: TODAY, minutes: 30 }),
  tea: (s) => { s.of('brew').at(-1).data.endsAt = `now+${86 - s.step * 20}`; },
  even: (s) => s.add('payment', { payer: 'Ben', amount: 20, what: 'Bread', day: TODAY }),
  pills: (s) => s.add('taken', { day: TODAY, time: ['noon', 'evening'][s.step - 1] ?? 'evening' }),
};

const T0 = Date.UTC(2026, 6, 1);
function states(name, examples) {
  let items = [], n = 0;
  const saved = (type, data) => ({ id: `${name}-${++n}`, type, version: 1, createdAt: T0 + n, updatedAt: T0 + n, data });
  for (const [type, list] of Object.entries(examples)) for (const data of list) items.push(saved(type, data));
  const found = [items];
  if (name === 'tea') items.filter((i) => i.type === 'brew').at(-1).data.endsAt = 'now+86';
  for (let step = 1; step < 5; step++) {
    items = structuredClone(items);
    CHANGES[name]({ step, of: (type) => items.filter((i) => i.type === type), add: (type, data) => items.push(saved(type, data)), remove: (i) => items.splice(items.indexOf(i), 1) });
    if (name === 'pills' && step > 2) items = structuredClone(found[step - 3]);
    found.push(items);
  }
  // The gateway lists the newest first.
  return found.map((list) => [...list].reverse());
}

rmSync(work, { recursive: true, force: true }); rmSync(out, { recursive: true, force: true });
const only = process.argv.slice(2);
const names = readdirSync(join(repo, 'gallery/apps')).filter((n) => CHANGES[n] && existsSync(join(repo, 'gallery/apps', n, 'src/Widget.tsx')) && (!only.length || only.includes(n)));
for (const name of names) {
  const app = join(repo, 'gallery/apps', name), root = join(work, name), to = join(out, 'web', name);
  mkdirSync(root, { recursive: true });
  cpSync(join(app, 'src'), join(root, 'src'), { recursive: true });
  cpSync(join(repo, 'builder/template/src/kit'), join(root, 'src/kit'), { recursive: true });
  cpSync(join(here, 'widget.tsx'), join(root, 'src/widget-page.tsx'));
  symlinkSync(join(tools, 'node_modules'), join(root, 'node_modules'));
  writeFileSync(join(root, 'index.html'), '<!doctype html><html lang="en"><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><meta name="color-scheme" content="light dark"><body><div id="root"></div><script type="module" src="/src/widget-page.tsx"></script></body></html>');
  await build({ root, base: './', configFile: false, publicDir: false, logLevel: 'error', plugins: [react()], build: { outDir: to, target: 'es2022', assetsInlineLimit: 0, modulePreload: false } });
  const about = JSON.parse(readFileSync(join(app, 'app.json'), 'utf8'));
  writeFileSync(join(to, 'states.json'), JSON.stringify(states(name, about.examples)));
  writeFileSync(join(to, 'name.txt'), about.name);
}
console.log(names.length, 'widgets');
