import { existsSync } from 'node:fs';
import { mkdir, rm } from 'node:fs/promises';
import { join } from 'node:path';
import { parseArgs } from 'node:util';
import { CLAUDE_MODEL, claudeAndAi } from './agent/claude.ts';
import { demoAgent } from './agent/demo.ts';
import type { CodingAgent } from './agent/types.ts';
import { Ai } from './ai/ai.ts';
import { DRAFT_MODEL } from './ai/models.ts';
import { packageVersion } from './deliver.ts';
import { instructions } from './kit.ts';
import { openSearch } from './playground/local.ts';
import type { FindSimilar } from './playground/playground.ts';
import { scriptedDesigner, type Designers } from './mockup/scripted.ts';
import { LIMITS } from './run.ts';
import { AiGuard, safetyModel, type Guard } from './safety/guard.ts';
import { closeSandbox } from './sandbox.ts';
import { drawing, realAgents } from './service/agents.ts';
import { followPairing, loadPairing, newPairing, savePairing, showCode } from './service/pairing.ts';
import { PORT, startServer } from './service/server.ts';
import { Store } from './service/store.ts';
import { Studio } from './service/studio.ts';
import type { Traces } from './service/traces.ts';
import { collect } from './source.ts';
import { Versions } from './versions.ts';

interface Chosen {
  agent: CodingAgent;
  model: string;
  guard: Guard | null;
  designers?: Designers;
  /** The model that draws. */
  draws?: string;
  mostUsd?: number;
  inSteps: boolean;
  /** Only with --trace. */
  traces?: Traces;
}

/** Reads the command line. Real AI costs money, so it is never the default. Claude runs through its own SDK, and Pi works with every service. */
async function choose(log: (message: string) => void, similar: () => FindSimilar | undefined): Promise<Chosen> {
  const { values: { agent, model, flow, 'draft-model': draft, 'safety-model': safety, most, builder: way, trace } } = parseArgs({
    options: { trace: { type: 'boolean', default: false }, builder: { type: 'string', default: 'one' }, most: { type: 'string' }, agent: { type: 'string', default: 'scripted' }, model: { type: 'string' }, flow: { type: 'string', default: 'design' }, 'draft-model': { type: 'string' }, 'safety-model': { type: 'string' } },
  });
  if (model && agent !== 'pi') throw new Error('--model works only with --agent pi.');
  if (flow !== 'design' && flow !== 'plan') throw new Error('Use --flow design or --flow plan.');
  if (most !== undefined && !(Number(most) > 0)) throw new Error('--most is the most one app may cost in US dollars, such as 3.');
  // One app may cost $5 with everything made for it, as the owner chose. The stand-in costs nothing.
  const mostUsd = most !== undefined ? Number(most) : agent === 'scripted' ? undefined : LIMITS.costUsd;
  if (way !== 'one' && way !== 'steps') throw new Error('Use --builder one or --builder steps.');
  if (way === 'steps' && agent !== 'pi') throw new Error('--builder steps works only with --agent pi.');
  if (trace && agent !== 'pi') throw new Error('--trace works only with --agent pi.');
  if (trace && flow !== 'design') throw new Error('--trace needs the design conversation, so leave out --flow plan.');
  const design = flow === 'design';
  const settings = { ...(mostUsd === undefined ? {} : { mostUsd }), inSteps: way === 'steps' };
  // The stand-in makes only its two prepared apps, whatever it is asked for. Real AI never runs without the safety check.
  if (agent === 'scripted') return { guard: null, agent: demoAgent(), model: 'scripted', ...(design ? { designers: scriptedDesigner, draws: 'scripted' } : {}), ...settings };
  const drawsWith = (ai: Ai) => {
    if (!design) return {};
    const ids = ai.choices().map((c) => c.id);
    const draws = draft ?? (ids.includes(DRAFT_MODEL) ? DRAFT_MODEL : ids[0]);
    if (!draws) throw new Error('No model can draw. Add a key for one, or use --flow plan.');
    ai.model(draws);
    return { draws };
  };
  if (agent === 'claude') {
    const { coding, ai } = claudeAndAi();
    const guard = new AiGuard(ai, safety ?? safetyModel(ai, draft ?? DRAFT_MODEL)), { draws } = drawsWith(ai);
    return { agent: coding, model: CLAUDE_MODEL, guard, ...(draws ? { draws, designers: drawing(ai, draws, log, similar) } : {}), ...settings };
  }
  if (agent !== 'pi') throw new Error('Use --agent scripted, --agent claude or --agent pi.');
  const ai = Ai.fromEnvironment();
  if (!model) throw new Error(`Choose a model, such as: npm run serve:pi -- --model ${ai.choices()[0]?.id}`);
  ai.model(model); // Fails now and not in the middle of the first app.
  const drawn = drawsWith(ai);
  return { ...await realAgents({ ai, model, ...drawn, checks: safety ?? safetyModel(ai, draft ?? model), ...(trace ? { tracedUsd: mostUsd } : {}), log, similar }), model, ...drawn, ...settings };
}

const log = (message: string) => console.error(message);
/** Opened below, once this is known to be the only copy. A conversation that begins before that goes without it. */
let search: Awaited<ReturnType<typeof openSearch>>;
let chosen;
try {
  chosen = await choose(log, () => search?.similar);
} catch (error) {
  console.error((error as Error).message);
  process.exit(1);
}
const { agent, model, designers, draws, guard, mostUsd, inSteps, traces } = chosen;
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
const studio = new Studio({
  store, versions, agent, guard, model, instructions: { design: await instructions('PLAN.md'), build: await instructions('AGENT.md') },
  template: (await collect(join(builder, 'template'))).source, sign: (version) => packageVersion(versions, version), log, ...(designers ? { designers } : {}), ...(mostUsd === undefined ? {} : { mostUsd }), ...(inSteps ? { builder: 'steps' as const } : {}),
  ownWidget: guard !== null, plansFirst: guard !== null, ...(traces ? { traces } : {}),
});

/** What is open, in the order in which it is closed. */
let unfollow: (() => void) | undefined;
let server: Awaited<ReturnType<typeof startServer>> | undefined;
let opening: ReturnType<typeof openSearch> | undefined;
let closing = false;
async function close() {
  closing = true;
  try {
    unfollow?.();
    await server?.close();
    await studio.close();
    await (await opening)?.close();
    await closeSandbox();
  } catch (error) {
    log(`The builder did not close as it should: ${(error as Error).message}`);
    process.exitCode = 1;
  }
}
// Before the slow part of the start, so that Control-C closes what is open by then. Whoever presses it again won't wait.
for (const signal of ['SIGINT', 'SIGTERM', 'SIGHUP'] as const) process.on(signal, () => (closing ? process.exit(1) : void close()));

async function start() {
  let pairing = await kept();
  if (closing) return;
  const listening = server = await startServer({ store, studio, agent: agent.name, pairing, log });
  if (closing) return listening.close();
  unfollow = followPairing(pairingFile, (next) => {
    if (next.token === pairing.token) return;
    pairing = next;
    listening.pair(next);
    // Not the code itself, because output is often kept or shared.
    console.log('There is a new pairing code. The old one no longer works.');
  }, (error) => log((error as Error).message));
  // Only now, because a second copy of the service would already have failed on the port.
  search = designers && draws !== 'scripted' ? await (opening = openSearch(log)) : undefined;
  if (closing) return;
  await studio.resume();
  await store.sweep();
  if (closing) return;
  console.log(`The builder is ready on this computer.

Agent:          ${agent.name}${agent.name === 'scripted' ? ' (makes a prepared app for free: a run planner if you ask for runs or weather, and else a shelf of books)' : ` (${model}, at most $${mostUsd} for one app with all its drafts, builds and changes)`}
Starts with:    ${designers ? `the design conversation (${draws === 'scripted' ? 'prepared, for free' : draws})` : 'a plan and layouts'}
Safety check:   ${guard ? guard.model : 'not needed for the two prepared apps'}
Similar apps:   ${search ? 'looked for in this computer\'s Playground before anything is drawn' : 'not looked for'}
Traces:         ${traces ? `every step is kept in ${join(folder, 'projects')}, with what people write` : 'none. Start with --trace to keep every step'}
Pairing code:   ${showCode(pairing.token)}
Connect with:   adb reverse tcp:${PORT} tcp:${PORT}

Press Control-C to stop.`);
}

try {
  await start();
} catch (error) {
  const taken = (error as NodeJS.ErrnoException).code === 'EADDRINUSE';
  console.error(taken ? `Port ${PORT} is in use. The builder may already be running.` : (error as Error).message);
  process.exitCode = 1;
  // Otherwise a service that failed after it began to listen would go on without having looked at its projects.
  if (!closing) await close();
}
