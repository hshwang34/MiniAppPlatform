import { readFileSync } from 'node:fs';
import { join } from 'node:path';
import { Ajv2020 } from 'ajv/dist/2020.js';

// These follow contract/studio-api/schema.json. A test checks every answer and event against it.
export type Step = 'described' | 'designing' | 'layouts' | 'building' | 'preview' | 'approved' | 'ready' | 'stopped';
export type StopReason = 'cancelled' | 'declined' | 'discarded' | 'limit' | 'interrupted' | 'failed';
export interface Picture { fileId: string; width: number; height: number; description: string }
export interface Choice { id: string; label: string }
export interface DraftPart { id: string; x: number; y: number; width: number; height: number; leadsTo?: string; name?: string }
export interface DraftScreen { id: string; title: string; picture: Picture; parts: DraftPart[] }
export interface SimilarApp { appId: string; name: string; about: string; same: string; different: string }
export interface Note { about: 'for' | 'moment' | 'does' | 'keeps' | 'feel'; title: string; text: string; guess: boolean }
export type EventBody =
  | { type: 'said'; from: 'person' | 'agent'; text: string; photos?: Picture[]; about?: About }
  | { type: 'plan'; summary: string; assumptions: string[]; statements: string[] }
  | { type: 'layouts'; layouts: { choice: string; name: string; description: string; picture: Picture }[]; choices: Choice[] }
  | { type: 'progress'; text: string }
  | {
      type: 'preview'; name: string; version: number; pictures: Picture[]; stores: { title: string; fields: string[] }[];
      /** What kind of app it is, in a few words, as its card will say under the name. Left out when the listing is not complete. */
      tagline?: string;
      /** What the app uses besides saving, in the platform's words and from the manifest, such as "your sleep (30 days)". Left out when that is nothing. */
      uses?: string[];
      tools: { title: string; description: string; changes: boolean }[]; resetsAccess: boolean; choices: Choice[];
    }
  | { type: 'question'; problem: string; question: string; stillWorks: string | null; choices: Choice[] }
  | { type: 'answered'; eventId: number; choice: string | null }
  | {
      type: 'ready'; name: string; appId: string; version: number; resetsAccess: boolean;
      package: { fileId: string; fileName: string; bytes: number; sha256: string };
      /** Set when the project started from someone else's app. The phone passes it on, and the platform asks in stronger words. */
      remix?: true;
    }
  /** `usedUp`: the app has cost all it may, so a message makes nothing more until the limit is raised where the builder runs. */
  | { type: 'stopped'; reason: StopReason; text: string; stillWorks: string | null; usedUp?: true }
  | { type: 'ask'; question: string; choices: Choice[] }
  /** Apps that exist already. `name` and `about` come from the Playground, and only `same` and `different` from the designer. */
  | { type: 'similar'; apps: SimilarApp[]; choices: Choice[] }
  | { type: 'draft'; version: string; from: string | null; name: string; description: string; screens: DraftScreen[]; ideas: string[] }
  | { type: 'notes'; notes: Note[] }
  | { type: 'proposal'; version: string; name: string; summary: string; statements: string[]; guesses: string[]; changes: string[]; choices: Choice[] };
/** `yourTurn` is on the last event of an answer: nothing is running, and the next move is the person's. */
export type StudioEvent = { id: number; at: string; step: Step; yourTurn?: true } & EventBody;

export interface Project {
  id: string; name: string; step: Step; running: boolean; openEventId: number | null; lastEventId: number;
  appId: string | null; version: number | null; createdAt: string; updatedAt: string;
  /** The draft in front, when the project has a design conversation. */
  draft?: string | null;
}

export interface PhotoInput { type: 'image/jpeg' | 'image/png' | 'image/webp'; data: string }
export interface About { version: string; screen?: string; part?: string }
export interface Said { requestId: string; text: string; photos?: PhotoInput[]; about?: About }
export interface AskToBuild { requestId: string; version?: string }
export interface Choose { requestId: string; eventId: number; choice: string }
export interface Accepted { projectId: string; lastEventId: number }

export const STATUS_OF = {
  bad_request: 400, unauthorized: 401, forbidden: 403, not_found: 404, busy: 409, choice_closed: 409, request_reused: 409,
  too_large: 413, too_many: 429, internal: 500,
} as const;

export class ApiError extends Error {
  readonly code: keyof typeof STATUS_OF;
  constructor(code: keyof typeof STATUS_OF, message: string) {
    super(message);
    this.code = code;
  }
}

const schema = JSON.parse(readFileSync(join(import.meta.dirname, '../../contract/studio-api/schema.json'), 'utf8'));
// The date format appears only in what the service sends.
const ajv = new Ajv2020({ allowUnionTypes: true, validateFormats: false }).addSchema(schema, 'api');

/** Checks a request against the same schema that Studio uses. */
export function parse<T>(kind: 'hello' | 'startProject' | 'sendMessage' | 'choose' | 'cancel' | 'askToBuild', body: unknown): T {
  if (!ajv.validate(`api#/$defs/${kind}`, body)) throw new ApiError('bad_request', ajv.errorsText(undefined, { dataVar: 'body' }).slice(0, 300));
  return body as T;
}
