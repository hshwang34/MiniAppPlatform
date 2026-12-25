import type { Web } from './build.ts';
import type { Listing } from './listing.ts';
import type { AppDescription, Manifest } from './manifest.ts';
import type { Problem, Source } from './source.ts';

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
  /** What the earlier version could do and this one, as it says itself, does away with. For the person to see. */
  replaced?: { scenario: string; because: string }[];
}

export interface CheckedApp { source: Source; description: AppDescription; manifest: Manifest; web: Web }

export interface Checker {
  check(source: Source, signal: AbortSignal): Promise<Checked>;
}

/** The two pictures an app is shown by: its first screen with example data, as the checks saw it. */
export function firstScreens(shots: Shot[]): { light?: Uint8Array; dark?: Uint8Array } {
  const of = (name: string) => shots.find((shot) => shot.name === name)?.png;
  const light = of('First screen, light'), dark = of('First screen, dark');
  return { ...(light ? { light } : {}), ...(dark ? { dark } : {}) };
}
