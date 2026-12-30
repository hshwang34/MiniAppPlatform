import { Pages } from './pages.ts';
import { Simulation, type SimulationOptions } from './simulation.ts';

export type { Entry, State } from './simulation.ts';

export interface SimulatorOptions extends SimulationOptions {
  port?: number;
  appPort?: number;
}

/**
 * A page for this computer's browser, to try out the whole experience before the phone app has it: chat, drafts, looks,
 * the real build and the app itself. It is a tool for making the product and no part of it.
 */
export async function startSimulator({ port = 8790, appPort = 8791, ...options }: SimulatorOptions) {
  const simulation = await Simulation.open(options),
    pages = new Pages(simulation);
  await pages.listen(port, appPort);
  return {
    url: pages.origin,
    appUrl: (number: number) => pages.appUrl(number),
    /** The address to open. Only this one lets a browser in. */
    entry: pages.entry,
    /** For code on this computer that asks without a browser, such as a test. */
    cookie: pages.cookie,
    async close() {
      await simulation.close();
      await pages.close();
    },
  };
}
