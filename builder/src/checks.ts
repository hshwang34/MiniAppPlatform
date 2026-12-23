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
}

export interface CheckedApp { source: Source; description: AppDescription; manifest: Manifest; web: Web }

export interface Checker {
  check(source: Source, signal: AbortSignal): Promise<Checked>;
}
