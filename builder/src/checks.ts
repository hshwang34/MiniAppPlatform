import type { Web } from './build.ts';
import type { Listing } from './listing.ts';
import type { AppDescription, Manifest } from './manifest.ts';
import type { Problem, Source } from './source.ts';
import type { Try } from './browser/scenario.ts';

export interface Shot { name: string; png: Uint8Array }

export interface Checked {
  passed: boolean;
  problems: Problem[];
  /** The groups that ran. Checking stops at the first group with a problem. */
  ran: Problem['group'][];
  shots: Shot[];
  /** Present when the app itself passed. If only its listing has problems, the app is here and `passed` is false. */
  app?: CheckedApp;
  /** How the app is shown and found. Present only when everything passed. */
  listing?: Listing;
  /** Which scenarios showed something by trying it, and which only looked. For the person to see. */
  tried?: Tried;
  /** What the earlier version could do and this one, as it says itself, does away with. For the person to see. */
  replaced?: { scenario: string; because: string }[];
}

/** Scenario names. `proven`: something the scenario did changed what it then expected. `looked`: nothing did. */
export interface Tried { proven: string[]; looked: string[] }

export interface CheckedApp { source: Source; description: AppDescription; manifest: Manifest; web: Web }

/**
 * How much of an app is there to check. `app`: its code, without tests, widget and listing. `proof`: also its tests.
 * `all`: everything, which is what every finished app has to pass.
 */
export type Step = 'app' | 'proof' | 'all';

export interface Checker {
  /** Without `step`, everything is checked. */
  check(source: Source, signal: AbortSignal, step?: Step): Promise<Checked>;
  /**
   * What is wrong with app.json and scenario.json before there is any code. `source` is the app that every build starts
   * from, with these two files. A scenario that passes in it shows nothing.
   */
  tests?(source: Source, signal: AbortSignal): Promise<string[]>;
  /** Opens an app that may not be finished and does a few steps in it. It never says that an app passed. */
  tryOut?(source: Source, asked: Try, signal: AbortSignal): Promise<Tryout>;
}

/** What a few steps in an unfinished app showed. `wrong`: a step could not be done, or the app has a fault. */
export interface Tryout { text: string; wrong: boolean; png?: Uint8Array }

/** The two pictures an app is shown by: its first screen with example data, as the checks saw it. */
export function firstScreens(shots: Shot[]): { light?: Uint8Array; dark?: Uint8Array } {
  const of = (name: string) => shots.find((shot) => shot.name === name)?.png;
  const light = of('First screen, light'), dark = of('First screen, dark');
  return { ...(light ? { light } : {}), ...(dark ? { dark } : {}) };
}
