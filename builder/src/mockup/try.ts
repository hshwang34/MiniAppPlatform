import { mkdir, readFile, writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import { createInterface } from 'node:readline/promises';
import { parseArgs } from 'node:util';
import { Ai } from '../ai/ai.ts';
import { replaceFile } from '../system/files.ts';
import { MockupChat } from './chat.ts';
import type { Preview } from './glimpse.ts';
import { designerRules, THEMES } from './looks.ts';
import { tappable } from './tap.ts';

const HELP = `Describe an app, then say what to change. Each round costs money with your own AI key.

  /look v2        Go back to a version, or pick one
  /wear soft pink Put on another theme and color. Free
  /models [word]  List the models your keys can use
  /model <id>     Go on with another model
  /submit         Agree to the version you are looking at. It is saved, but not built yet
  /quit           Stop. The conversation is saved`;

const { values } = parseArgs({
  options: { model: { type: 'string' }, folder: { type: 'string' }, limit: { type: 'string', default: '1' } },
});
try {
  const limitUsd = Number(values.limit);
  if (!(limitUsd > 0 && limitUsd <= 5)) throw new Error('--limit is in US dollars, more than 0 and at most 5.');
  const ai = Ai.fromEnvironment();
  const folder =
    values.folder ??
    join(import.meta.dirname, '../../.mockups', new Date().toISOString().slice(0, 19).replaceAll(':', '-'));
  const file = join(folder, 'conversation.json');
  const saved = values.folder ? await readFile(file, 'utf8') : undefined;
  if (!saved && !values.model)
    throw new Error(`Choose a model, such as: npm run mockup -- --model ${ai.choices()[0]?.id}`);
  const chat = new MockupChat({ ai, model: values.model ?? '', limitUsd, saved, instructions: await designerRules() });
  if (saved && values.model) chat.use(values.model);
  await mkdir(folder, { recursive: true, mode: 0o700 });
  console.log(`${HELP}\n\nModel: ${chat.model}. Limit: $${limitUsd}.`);

  // One at a time, so that an early draft never lands on top of a finished one.
  let writing = Promise.resolve();
  const draw = (v: Omit<Preview, 'say'>) => {
    writing = writing
      .catch(() => {})
      .then(async () => writeFile(join(folder, `${v.id}.html`), await tappable(v), { mode: 0o600 }));
    return writing.then(() => console.log(`      ${join(folder, `${v.id}.html`)}`));
  };

  // Last, because lines that arrive before the loop below would be lost.
  const input = createInterface({ input: process.stdin, output: process.stdout, prompt: '\n> ' });
  let running: AbortController | undefined;
  let open = true;
  input.on('SIGINT', () => (running ? running.abort() : input.close()));
  input.on('close', () => {
    open = false;
    running?.abort();
  });
  input.prompt();
  for await (const line of input) {
    const [command, rest = ''] = line.trim().split(/\s+(.*)/s);
    try {
      if (command === '/quit') break;
      else if (command === '/look') console.log(`Looking at ${chat.look(rest).name}.`);
      else if (command === '/wear') {
        const [theme = '', color = THEMES[theme as keyof typeof THEMES]?.color ?? ''] = rest.split(' ');
        chat.wear(chat.current?.id ?? '', { theme, color });
        await draw(chat.current!);
      } else if (command === '/models')
        console.log(
          ai
            .choices()
            .filter((c) => c.id.includes(rest))
            .map((c) => c.id)
            .join('\n'),
        );
      else if (command === '/model') {
        chat.use(rest);
        console.log(`Now using ${chat.model}.`);
      } else if (command === '/submit') {
        await writeFile(join(folder, 'approved.json'), JSON.stringify(await chat.submit(), null, 2), { mode: 0o600 });
        console.log(`Saved what you agreed to in ${join(folder, 'approved.json')}`);
      } else if (command?.startsWith('/')) console.log(HELP);
      else if (command) {
        running = new AbortController();
        const started = Date.now();
        const seconds = () => `${((Date.now() - started) / 1000).toFixed(1)} s`;
        const seen = new Set<string>();
        const round = await chat.say(
          { text: line.trim() },
          {
            signal: running.signal,
            onShow: (p) => {
              if (!seen.has(p.id))
                console.log(`${seen.size ? '' : `\n${p.say}\n`}  ${p.id}  first seen after ${seconds()}`);
              seen.add(p.id);
              void draw(p).catch(() => {});
            },
          },
        );
        running = undefined;
        if (!round.versions.length) console.log(`\n${round.text}`);
        for (const d of round.directions ?? []) console.log(`  - ${d.name}: ${d.idea}`);
        if (round.ask)
          console.log(
            `\n${round.ask.question}\n${round.ask.options.map((o) => `  - ${o.label}${o.detail ? `: ${o.detail}` : ''}`).join('\n')}`,
          );
        for (const v of round.versions) {
          console.log(`  ${v.id}  ${v.name}: ${v.description}`);
          await draw(v);
        }
        if (round.ideas) console.log(`\n  You could say: ${round.ideas.join(' / ')}`);
        console.log(`  ${seconds()}, $${round.costUsd.toFixed(3)}. In all $${chat.spentUsd.toFixed(3)}.`);
      }
      await replaceFile(file, chat.save(), { mode: 0o600 });
    } catch (error) {
      running = undefined;
      console.log((error as Error).message);
    }
    if (open) input.prompt();
  }
  input.close();
} catch (error) {
  console.error((error as Error).message);
  process.exitCode = 1;
}
