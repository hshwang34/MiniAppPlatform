/**
 * Makes one app through the builder's own service, without a phone: one step for each call, as the phone would take it.
 * Everything is kept in `.made/<name>/`, so a step can follow hours after the one before.
 *
 *   npm run make -- <name> start "<what the app should do>" [--agent pi --model <id> --most <usd> [--trace]]
 *   npm run make -- <name> pick <choice>        answers the open question, idea, check or preview
 *   npm run make -- <name> say "<a change>" [v2] about the newest draft, or about an older one
 *   npm run make -- <name> ready [v2]           asks for the check before the build
 *   npm run make -- <name> show                 everything so far
 *   npm run make -- <name> gallery              signs the finished app with this checkout's key and puts it in gallery/,
 *                                               with its tagline, its sentence and its two pictures
 *   npm run make -- <name> listing <file>       gives a finished app the listing its build could not finish, without a build
 *   npm run make -- <name> submit [--no-remix]  puts the finished app in this computer's Playground, with the card in its listing
 */
import { existsSync } from 'node:fs';
import { copyFile, mkdir, readFile, writeFile } from 'node:fs/promises';
import { basename, join } from 'node:path';
import { parseArgs } from 'node:util';
import { demoAgent } from './agent/demo.ts';
import { toGallery } from './gallery.ts';
import { PiAgent } from './agent/pi.ts';
import type { CodingAgent } from './agent/types.ts';
import { Ai } from './ai/ai.ts';
import { packageVersion } from './deliver.ts';
import { instructions } from './kit.ts';
import { MockupChat } from './mockup/chat.ts';
import { designerRules } from './mockup/looks.ts';
import { scriptedDesigner, type Designers } from './mockup/scripted.ts';
import { localPlayground } from './playground/local.ts';
import { entryOf } from './playground/submit.ts';
import { AiGuard, safetyModel, type Guard } from './safety/guard.ts';
import { closeSandbox } from './sandbox.ts';
import type { EventBody } from './service/contract.ts';
import { Store } from './service/store.ts';
import { Studio } from './service/studio.ts';
import { Traces } from './service/traces.ts';
import { collect } from './source.ts';
import { Versions } from './versions.ts';

const DRAFT_MODEL = 'anthropic/claude-sonnet-5-6';
/** Real AI is never started without a limit for the whole app. */
const MOST_USD = 3;
interface Settings { agent: 'scripted' | 'pi'; model: string; draws: string; mostUsd: number; /** Every step of the agents is kept. */ trace?: true }

const fail = (message: string): never => {
  console.error(message);
  process.exit(1);
};
const { values, positionals: [name, action, ...rest] } = parseArgs({
  allowPositionals: true,
  options: { agent: { type: 'string' }, model: { type: 'string' }, 'draft-model': { type: 'string' }, most: { type: 'string' }, 'no-remix': { type: 'boolean' }, trace: { type: 'boolean' } },
});
if (!name || !/^[a-z0-9][a-z0-9-]{0,40}$/.test(name)) fail('Give the app a short name in small letters, such as: npm run make -- pixels start "A year of days, one dot each"');
if (!['start', 'pick', 'say', 'ready', 'show', 'gallery', 'listing', 'submit'].includes(action ?? '')) fail('After the name comes start, pick, say, ready, show, gallery, listing or submit.');

const builder = join(import.meta.dirname, '..');
const home = join(builder, '.made', name!);
const settingsFile = join(home, 'settings.json');
if (action !== 'submit' && !existsSync(join(builder, '../.keys/dev-signing.key'))) fail('No signing key yet. Run this first: node ../tools/keygen.mjs');

let settings: Settings;
if (action === 'start') {
  if (existsSync(settingsFile)) fail(`There is already an app called ${name}. Choose another name, or go on with pick, say, ready or show.`);
  const agent = values.agent ?? 'scripted';
  if (agent !== 'scripted' && agent !== 'pi') fail('Use --agent scripted (free, one of two prepared apps) or --agent pi (real AI).');
  const mostUsd = Number(values.most ?? MOST_USD);
  if (!(mostUsd > 0 && mostUsd <= 50)) fail('--most is the most this app may cost in US dollars, such as 3.');
  if (agent === 'pi' && !values.model) fail('Real AI needs a model for the build, such as: --model anthropic/claude-opus-5-6');
  if (values.trace && agent !== 'pi') fail('--trace works only with --agent pi.');
  settings = { agent: agent as Settings['agent'], model: values.model ?? 'scripted', draws: agent === 'pi' ? values['draft-model'] ?? DRAFT_MODEL : 'scripted', mostUsd, ...(values.trace ? { trace: true as const } : {}) };
} else {
  if (values.agent || values.model || values['draft-model'] || values.most || values.trace) fail('The agent, the models, the limit and the traces are chosen once, with start.');
  settings = JSON.parse(await readFile(settingsFile, 'utf8').catch(() => fail(`There is no app called ${name} yet. Begin with start.`))) as Settings;
}

let agent: CodingAgent = demoAgent();
let designers: Designers = scriptedDesigner;
/** The stand-in makes only its two prepared apps, whatever it is asked for. */
let guard: Guard | null = null;
let traces: Traces | undefined;
// Looking at what there is and signing it again cost nothing, so they need no key.
if (settings.agent === 'pi' && !['show', 'gallery', 'listing', 'submit'].includes(action!)) {
  // The key is read from the environment and taken out of it at once. It is never printed or written anywhere.
  const own = Ai.fromEnvironment();
  for (const model of [settings.model, settings.draws]) own.model(model);
  const looks = safetyModel(own, settings.draws);
  if (settings.trace) traces = await Traces.with({ builder: settings.model, designer: settings.draws, 'safety check': looks }, settings.mostUsd, (message) => console.log(message));
  const heard = (who: Parameters<Traces['watch']>[1]) => traces?.watch(own, who) ?? own;
  agent = new PiAgent(heard('builder'));
  guard = new AiGuard(heard('safety check'), looks);
  const rules = await designerRules();
  const draws = heard('designer');
  designers = async (saved) => {
    const chat = new MockupChat({ ai: draws, model: settings.draws, instructions: rules, ...(saved ? { saved } : {}) });
    if (saved) chat.use(settings.draws);
    return chat;
  };
}

await mkdir(join(home, 'pictures'), { recursive: true, mode: 0o700 });
if (action === 'start') await writeFile(settingsFile, JSON.stringify(settings, null, 2) + '\n');
const store = await Store.open(join(home, 'studio'));
const versions = new Versions(join(home, 'apps'));
const logs: string[] = [];
const studio = new Studio({
  store, versions, agent, guard, model: settings.model, designers, mostUsd: settings.mostUsd,
  instructions: { design: await instructions('PLAN.md'), build: await instructions('AGENT.md') }, template: (await collect(join(builder, 'template'))).source,
  sign: (version) => packageVersion(versions, version), log: (message) => void logs.push(message), ...(traces ? { traces } : {}),
  // As in the service: the widget is made from the app's own drawing (D-109).
  ownWidget: guard !== null, testsFirst: guard !== null,
});

let code = 0;
try {
  await studio.resume();
  const request = () => ({ requestId: `make-${Date.now()}-${Math.random().toString(16).slice(2, 10)}` });
  let id = store.all()[0]?.project.id;
  const before = id ? store.get(id).events.length : 0;
  if (action === 'start') {
    if (!rest[0]) fail('Say what the app should do, in quotes.');
    id = (await studio.start({ ...request(), text: rest[0]! })).projectId;
  } else if (!id) {
    fail('Nothing was started. Begin with start.');
  } else if (action === 'pick') {
    const open = store.get(id).project.openEventId;
    if (open === null || !rest[0]) fail(open === null ? 'Nothing is waiting for a choice. Use say or ready.' : 'Which choice? Run show to see them.');
    await studio.choose(id, { ...request(), eventId: open!, choice: rest[0]! });
  } else if (action === 'say') {
    if (!rest[0]) fail('Say what should change, in quotes.');
    await studio.message(id, { ...request(), text: rest[0]!, ...(rest[1] ? { about: { version: rest[1] } } : {}) });
  } else if (action === 'ready') {
    await studio.ready(id, { ...request(), ...(rest[0] ? { version: rest[0] } : {}) });
  }
  const project = id!;
  while (store.get(project).project.running) await new Promise((done) => setTimeout(done, 300));

  const entry = store.get(project);
  if (action === 'gallery') {
    const { appId, version: number } = entry.project;
    if (!appId || number === null) fail('This app is not finished yet. Approve its preview first.');
    // Signed again here, so the package carries the key of the checkout this runs in.
    const signed = await packageVersion(versions, await versions.read(appId!, number!));
    const gallery = join(builder, '../gallery');
    await mkdir(gallery, { recursive: true });
    await copyFile(signed, join(gallery, basename(signed)));
    console.log(`In the gallery: gallery/${basename(signed)}`);
    // Everything else comes from the listing and the pictures that this exact version was finished with.
    const version = await versions.read(appId!, number!);
    const kept = await versions.pictures(version);
    // A version from before pictures were kept with it still has them in its preview.
    const shown = entry.events.findLast((e) => e.type === 'preview' && e.version === number);
    const fromPreview = async (description: string) => {
      const picture = shown?.type === 'preview' ? shown.pictures.find((p) => p.description === description) : undefined;
      return picture ? store.file(picture.fileId) : undefined;
    };
    const light = kept.light ?? await fromPreview('First screen, light'), dark = kept.dark ?? await fromPreview('First screen, dark');
    const said = await toGallery(gallery, appId!, { ...(version.listing ? { listing: version.listing } : {}), pictures: { ...(light ? { light } : {}), ...(dark ? { dark } : {}) } });
    console.log(said.join('\n'));
  }
  if (action === 'listing') {
    const { appId, version: number } = entry.project;
    if (!appId || number === null) fail('This app is not finished yet. Approve its preview first.');
    if (!rest[0]) fail('Which file? Give a listing.json, as template/AGENT.md describes it.');
    const text = await readFile(rest[0]!, 'utf8').catch(() => fail(`${rest[0]} can't be read.`));
    const said = entry.events.flatMap((e) => (e.type === 'said' && e.from === 'person' ? [e.text] : []));
    const { problems } = await versions.complete(appId!, number!, text, said);
    if (problems.length) fail(`The listing was not kept:\n${problems.map((p) => `    ${p}`).join('\n')}`);
    console.log(`Version ${number} now has its listing. Nothing was built.`);
  }
  if (action === 'submit') {
    const { appId, version: number } = entry.project;
    if (!appId || number === null) fail('This app is not finished yet. Approve its preview first.');
    const { manifest, listing } = await versions.read(appId!, number!);
    if (!listing) fail(`This version has no listing, and so no card. Change the app and build it again, or give it one: npm run make -- ${name} listing <file>`);
    const playground = await localPlayground();
    try {
      await playground.store.submit(entryOf({ manifest, events: entry.events, card: listing!.card, author: 'MiniAppPlatform', state: 'listed', mayRemix: !values['no-remix'] }));
    } finally {
      await playground.close();
    }
    console.log(`${manifest.name}, version ${number}, is in this computer's Playground.${values['no-remix'] ? ' It can\'t be remixed.' : ''}`);
  }
  const keep = async (fileId: string, file: string) => {
    await writeFile(join(home, file), await store.file(fileId));
    return join('.made', name!, file);
  };
  const choices = (list: { id: string; label: string }[]) => list.map((c) => `\n    pick ${c.id}   ${c.label}`).join('');
  const lines: Record<EventBody['type'], (e: never) => Promise<string> | string> = {
    said: (e: Extract<EventBody, { type: 'said' }>) => `${e.from === 'person' ? 'You' : 'Designer'}: ${e.text}`,
    answered: (e: Extract<EventBody, { type: 'answered' }>) => (e.choice === null ? "(the choice was left open)" : `You chose: ${e.choice}`),
    progress: (e: Extract<EventBody, { type: 'progress' }>) => `… ${e.text}`,
    plan: (e: Extract<EventBody, { type: 'plan' }>) => `Plan: ${e.summary}`,
    notes: (e: Extract<EventBody, { type: 'notes' }>) => `Notes:${e.notes.map((n) => `\n    ${n.title}: ${n.text}${n.guess ? ' (a guess)' : ''}`).join('')}`,
    ask: (e: Extract<EventBody, { type: 'ask' }>) => `Question: ${e.question}${choices(e.choices)}`,
    similar: (e: Extract<EventBody, { type: 'similar' }>) => `Apps like this exist already:${e.apps.map((a) => `\n    ${a.name}: ${a.about}\n        Same: ${a.same}\n        Different: ${a.different}`).join('')}${choices(e.choices)}`,
    layouts: async (e: Extract<EventBody, { type: 'layouts' }>) => `Ideas:${(await Promise.all(e.layouts.map(async (l) =>
      `\n    pick ${l.choice}   ${l.name}: ${l.description}\n              ${await keep(l.picture.fileId, `pictures/idea-${l.choice}.png`)}`))).join('')}`,
    draft: async (e: Extract<EventBody, { type: 'draft' }>) => `Draft ${e.version}: ${e.name}. ${e.description}${(await Promise.all(e.screens.map(async (s) =>
      `\n    ${s.title}: ${await keep(s.picture.fileId, `pictures/${e.version}-${s.id}.png`)}`))).join('')}${e.ideas.length ? `\n    You could say: ${e.ideas.join(' | ')}` : ''}`,
    proposal: (e: Extract<EventBody, { type: 'proposal' }>) => `Before the build, ${e.version} "${e.name}": ${e.summary}\n    It will: ${e.statements.join(' | ')}`
      + `${e.guesses.length ? `\n    Guessed: ${e.guesses.join(' | ')}` : ''}${e.changes.length ? `\n    Different in the app: ${e.changes.join(' | ')}` : ''}${choices(e.choices)}`,
    question: (e: Extract<EventBody, { type: 'question' }>) => `${e.choices.some((c) => c.id === 'go-on') ? 'It broke off' : 'A check failed'}: ${e.problem}\n    ${e.question}${choices(e.choices)}`,
    preview: async (e: Extract<EventBody, { type: 'preview' }>) => `The app passed its checks: ${e.name}${e.tagline ? ` (${e.tagline})` : ''}, version ${e.version}${e.uses ? `\n    Uses: ${e.uses.join(', ')}` : ''}\n    Tools: ${e.tools.map((t) => t.title).join(', ') || 'none of its own'}${
      (await Promise.all(e.pictures.map(async (p, i) => `\n    ${p.description}: ${await keep(p.fileId, `pictures/app-${e.version}-${i + 1}.png`)}`))).join('')}${choices(e.choices)}`,
    ready: async (e: Extract<EventBody, { type: 'ready' }>) => `Signed: ${e.name} (${e.appId}), version ${e.version}, ${e.package.bytes} bytes\n    ${await keep(e.package.fileId, e.package.fileName)}`,
    stopped: (e: Extract<EventBody, { type: 'stopped' }>) => `Stopped (${e.reason}): ${e.text}`,
  };
  for (const event of entry.events.slice(action === 'show' ? 0 : ['gallery', 'listing', 'submit'].includes(action!) ? Infinity : before)) console.log(await (lines[event.type] as (e: EventBody) => Promise<string> | string)(event));

  const spent = entry.work.totalUsd ?? 0;
  await writeFile(join(home, 'cost.json'), JSON.stringify({ spentUsd: Number(spent.toFixed(4)), mostUsd: settings.mostUsd, agent: settings.agent, model: settings.model, draws: settings.draws }, null, 2) + '\n');
  const { step, draft, version, openEventId } = entry.project;
  console.log(`\n${name}: ${step}${draft ? `, draft ${draft}` : ''}${version ? `, app version ${version}` : ''}. Spent $${spent.toFixed(2)} of $${settings.mostUsd}.`
    + ` ${openEventId === null ? 'Next: say, ready or show.' : 'Next: pick one of the choices above.'}`);
  if (logs.length) console.error(`\nFrom the builder:\n${logs.join('\n').slice(0, 2000)}`);
} catch (error) {
  console.error((error as Error).message);
  code = 1;
} finally {
  await studio.close();
  await closeSandbox();
}
process.exit(code);
