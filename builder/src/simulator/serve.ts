import { readdir } from 'node:fs/promises';
import { join } from 'node:path';
import { parseArgs } from 'node:util';
import { PiAgent } from '../agent/pi.ts';
import { Ai } from '../ai/ai.ts';
import { BUILD_MODEL, DRAFT_MODEL } from '../ai/models.ts';
import { AiGuard, safetyModel } from '../safety/guard.ts';
import { closeSandbox } from '../system/sandbox.ts';
import { startSimulator } from './simulator.ts';

const home = join(import.meta.dirname, '../../.mockups');
const { values } = parseArgs({
  options: { model: { type: 'string' }, 'build-model': { type: 'string' }, continue: { type: 'boolean' } },
});
try {
  const ai = Ai.fromEnvironment();
  const ids = ai.choices().map((c) => c.id);
  const pick = (...wanted: string[]) => wanted.find((id) => ids.includes(id)) ?? ids[0]!;
  const draftModel = values.model ?? pick(DRAFT_MODEL);
  const buildModel = values['build-model'] ?? pick(BUILD_MODEL);
  for (const id of [draftModel, buildModel]) ai.model(id);
  const latest = values.continue
    ? (await readdir(home).catch(() => []))
        .filter((n) => n.startsWith('simulator-'))
        .sort()
        .at(-1)
    : undefined;
  const folder = join(home, latest ?? `simulator-${new Date().toISOString().slice(0, 19).replaceAll(':', '-')}`);
  const simulator = await startSimulator({
    ai,
    agent: new PiAgent(ai),
    guard: new AiGuard(ai, safetyModel(ai, draftModel)),
    folder,
    draftModel,
    buildModel,
    log: (text) => console.error(text),
  });
  console.log(
    `Open ${simulator.entry} in Chrome. The key in it is new each time, and keeps other programs on this computer out. It uses your own AI key and costs money.\nEverything is kept in ${folder}\nPress Control-C to stop.`,
  );
  let closing = false;
  for (const signal of ['SIGINT', 'SIGTERM', 'SIGHUP'] as const) {
    process.on(signal, () => {
      if (closing) return;
      closing = true;
      void simulator
        .close()
        .then(() => closeSandbox())
        .then(() => process.exit(0));
    });
  }
} catch (error) {
  console.error((error as Error).message);
  process.exitCode = 1;
}
