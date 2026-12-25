import type { Web } from './build.ts';
import type { AppDescription, Manifest } from './manifest.ts';
import type { Problem, Source } from './source.ts';

export interface Shot { name: string; png: Uint8Array }

export interface Checked {
  passed: boolean;
  problems: Problem[];
  /** The groups that ran. Checking stops at the first group with a problem. */
  ran: Problem['group'][];
  shots: Shot[];
  /** Present only when everything passed. */
  app?: CheckedApp;
  /** What the earlier version could do and this one, as it says itself, does away with. For the person to see. */
  replaced?: { scenario: string; because: string }[];
}

export interface CheckedApp { source: Source; description: AppDescription; manifest: Manifest; web: Web }

export interface Checker {
  check(source: Source, signal: AbortSignal): Promise<Checked>;
}
