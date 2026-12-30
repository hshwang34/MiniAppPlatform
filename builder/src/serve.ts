import { existsSync } from 'node:fs';
import { mkdir, rm } from 'node:fs/promises';
import { join } from 'node:path';
import { parseArgs } from 'node:util';
import { CLAUDE_MODEL, claudeAndAi } from './agent/claude.ts';
import { demoAgent } from './agent/demo.ts';
import { PiAgent } from './agent/pi.ts';
import type { CodingAgent } from './agent/types.ts';
import { Ai } from './ai/ai.ts';
import { packageVersion } from './deliver.ts';
import { instructions } from './kit.ts';
import { MockupChat } from './mockup/chat.ts';
import { designerRules } from './mockup/looks.ts';
import { openSearch } from './playground/local.ts';
import type { FindSimilar } from './playground/playground.ts';
import { scriptedDesigner, type Designers } from './mockup/scripted.ts';
import { LIMITS } from './run.ts';
import { AiGuard, safetyModel, type Guard } from './safety/guard.ts';
import { closeSandbox } from './sandbox.ts';
import { followPairing, loadPairing, newPairing, savePairing, showCode } from './service/pairing.ts';
import { PORT, startServer } from './service/server.ts';
import { Store } from './service/store.ts';
import { Studio } from './service/studio.ts';
import { Traces } from './service/traces.ts';
import { collect } from './source.ts';
import { Versions } from './versions.ts';

/** Real AI costs money, so it is never the default. Claude runs through its own SDK, and Pi works with every service. */
const DRAFT_MODEL = 'anthropic/claude-sonnet-5-6';

/** The designer that draws with real AI. Each conversation has its own limit, which `MockupChat` keeps. */
function drawing(ai: Ai, wanted: string | undefined): { designers: Designers; draws: string } {
  const ids = ai.choices().map((c) => c.id);
  const model = wanted ?? (ids.includes(DRAFT_MODEL) ? DRAFT_MODEL : ids[0]);
  if (!model) throw new Error('No model can draw. Add a key for one, or use --flow plan.');
  ai.model(model);
  return {
    draws: model,
    designers: async (saved) => {
      const chat = new MockupChat({ ai, model, instructions: await designerRules(), log: (message) => console.error(message), ...(similar ? { similar } : {}), ...(saved ? { saved } : {}) });
      if (saved) chat.use(model);
      return chat;
    },
  };
}

/** Set below, once the service starts. A conversation begins later than that. */
let similar: FindSimilar | undefined;
let mostUsd: number | undefined;
let inSteps = false;
/** Only with --trace. */
let traces: Traces | undefined;
async function choose(): Promise<{ agent: CodingAgent; model: string; guard: Guard | null; designers?: Designers; draws?: string }> {
  const { values: { agent, model, flow, 'draft-model': draft, 'safety-model': safety, most, builder: way, trace } } = parseArgs({
    options: { trace: { type: 'boolean', default: false }, builder: { type: 'string', default: 'one' }, most: { type: 'string' }, agent: { type: 'string', default: 'scripted' }, model: { type: 'string' }, flow: { type: 'string', default: 'design' }, 'draft-model': { type: 'string' }, 'safety-model': { type: 'string' } },
  });
  if (model && agent !== 'pi') throw new Error('--model works only with --agent pi.');
  if (flow !== 'design' && flow !== 'plan') throw new Error('Use --flow design or --flow plan.');
  if (most !== undefined && !(Number(most) > 0)) throw new Error('--most is the most one app may cost in US dollars, such as 3.');
  // One app may cost $5 with everything made for it, as the owner chose. The stand-in costs nothing.
  mostUsd = most !== undefined ? Number(most) : agent === 'scripted' ? undefined : LIMITS.costUsd;
  if (way !== 'one' && way !== 'steps') throw new Error('Use --builder one or --builder steps.');
  if (way === 'steps' && agent !== 'pi') throw new Error('--builder steps works only with --agent pi.');
  inSteps = way === 'steps';
  if (trace && agent !== 'pi') throw new Error('--trace works only with --agent pi.');
  if (trace && flow !== 'design') throw new Error('--trace needs the design conversation, so leave out --flow plan.');
  const design = flow === 'design';
  // The stand-in makes only its two prepared apps, whatever it is asked for. Real AI never runs without the safety check.
  const checks = (own: Ai, otherwise: string) => new AiGuard(own, safety ?? safetyModel(own, otherwise));
  if (agent === 'scripted') return { guard: null, agent: demoAgent(), model: 'scripted', ...(design ? { designers: scriptedDesigner, draws: 'scripted' } : {}) };
  if (agent === 'claude') {
    const { coding, ai: own } = claudeAndAi();
    return { agent: coding, model: CLAUDE_MODEL, guard: checks(own, draft ?? DRAFT_MODEL), ...(design ? drawing(own, draft) : {}) };
  }
  if (agent !== 'pi') throw new Error('Use --agent scripted, --agent claude or --agent pi.');
  const ai = Ai.fromEnvironment();
  if (!model) throw new Error(`Choose a model, such as: npm run serve:pi -- --model ${ai.choices()[0]?.id}`);
  ai.model(model); // Fails now and not in the middle of the first app.
  const heard = (who: Parameters<Traces['watch']>[1]) => traces?.watch(ai, who) ?? ai;
  if (trace) traces = await Traces.with({ builder: model, designer: drawing(ai, draft).draws, 'safety check': safety ?? safetyModel(ai, draft ?? model) }, mostUsd!, (message) => console.error(message));
  return { agent: new PiAgent(heard('builder')), model, guard: checks(heard('safety check'), draft ?? model), ...(design ? drawing(heard('designer'), draft) : {}) };
}
let chosen;
try {
  chosen = await choose();
} catch (error) {
  console.error((error as Error).message);
  process.exit(1);
}
const { agent, model, designers, draws, guard } = chosen;
const builder = join(import.meta.dirname, '..');
const folder = join(builder, '.studio');

const pairingFile = join(folder, 'pairing.json');

/** Made once and kept, so the phone is paired once. `npm run app -- new-code` makes another. */
async function kept() {
  const saved = await loadPairing(pairingFile);
  if (saved) return saved;
  const pairing = await newPairing();
  await savePairing(pairingFile, pairing);
  return pairing;
}

if (!existsSync(join(builder, '../.keys/dev-signing.key'))) {
  console.error('No signing key yet. Run this first, then build the Android app again: node ../tools/keygen.mjs');
  process.exit(1);
}
await mkdir(folder, { recursive: true, mode: 0o700 });
await rm(join(folder, 'token'), { force: true }); // From before there were codes.
const store = await Store.open(folder);
const versions = new Versions(join(builder, '.apps'));
const log = (message: string) => console.error(message);
const studio = new Studio({
  store, versions, agent, guard, model, instructions: { design: await instructions('PLAN.md'), build: await instructions('AGENT.md') },
  template: (await collect(join(builder, 'template'))).source, sign: (version) => packageVersion(versions, version), log, ...(designers ? { designers } : {}), ...(mostUsd === undefined ? {} : { mostUsd }), ...(inSteps ? { builder: 'steps' as const } : {}),
  ownWidget: guard !== null, testsFirst: guard !== null, ...(traces ? { traces } : {}),
});

try {
  let pairing = await kept();
  const server = await startServer({ store, studio, agent: agent.name, pairing, log });
  const unfollow = followPairing(pairingFile, (next) => {
    if (next.token === pairing.token) return;
    pairing = next;
    server.pair(next);
    // Not the code itself, because output is often kept or shared.
    console.log('There is a new pairing code. The old one no longer works.');
  }, (error) => log((error as Error).message));
  // Only now, because a second copy of the service would already have failed on the port.
  const search = designers && draws !== 'scripted' ? await openSearch(log) : undefined;
  similar = search?.similar;
  await studio.resume();
  await store.sweep();
  console.log(`The builder is ready on this computer.

Agent:          ${agent.name}${agent.name === 'scripted' ? ' (makes a prepared app for free: a run planner if you ask for runs or weather, and else a shelf of books)' : ` (${model}, at most $${mostUsd} for one app with all its drafts, builds and changes)`}
Starts with:    ${designers ? `the design conversation (${draws === 'scripted' ? 'prepared, for free' : draws})` : 'a plan and layouts'}
Safety check:   ${guard ? guard.model : 'not needed for the two prepared apps'}
Similar apps:   ${search ? 'looked for in this computer\'s Playground before anything is drawn' : 'not looked for'}
Traces:         ${traces ? `every step is kept in ${join(folder, 'projects')}, with what people write` : 'none. Start with --trace to keep every step'}
Pairing code:   ${showCode(pairing.token)}
Connect with:   adb reverse tcp:${PORT} tcp:${PORT}

Press Control-C to stop.`);
  let closing = false;
  const close = async () => {
    if (closing) return;
    closing = true;
    unfollow();
    await server.close();
    await studio.close();
    await search?.close();
    await closeSandbox();
  };
  for (const signal of ['SIGINT', 'SIGTERM', 'SIGHUP'] as const) process.on(signal, () => void close());
} catch (error) {
  const taken = (error as NodeJS.ErrnoException).code === 'EADDRINUSE';
  console.error(taken ? `Port ${PORT} is in use. The builder may already be running.` : (error as Error).message);
  process.exitCode = 1;
}
