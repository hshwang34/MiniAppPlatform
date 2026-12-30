import { readFileSync } from 'node:fs';
import { join } from 'node:path';
import { Ajv2020 } from 'ajv/dist/2020.js';
import type { About, Step } from '../contract/events.ts';

// These follow contract/studio-api/schema.json. A test checks every answer against it.
export interface Project {
  id: string;
  name: string;
  step: Step;
  running: boolean;
  openEventId: number | null;
  lastEventId: number;
  appId: string | null;
  version: number | null;
  createdAt: string;
  updatedAt: string;
  /** The draft in front, when the project has a design conversation. */
  draft?: string | null;
}

export interface PhotoInput {
  type: 'image/jpeg' | 'image/png' | 'image/webp';
  data: string;
}
export interface Said {
  requestId: string;
  text: string;
  photos?: PhotoInput[];
  about?: About;
}
export interface AskToBuild {
  requestId: string;
  version?: string;
}
export interface Choose {
  requestId: string;
  eventId: number;
  choice: string;
}
export interface Accepted {
  projectId: string;
  lastEventId: number;
}

export const STATUS_OF = {
  bad_request: 400,
  unauthorized: 401,
  forbidden: 403,
  not_found: 404,
  busy: 409,
  choice_closed: 409,
  request_reused: 409,
  too_large: 413,
  too_many: 429,
  internal: 500,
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
export function parse<T>(
  kind: 'hello' | 'startProject' | 'sendMessage' | 'choose' | 'cancel' | 'askToBuild',
  body: unknown,
): T {
  if (!ajv.validate(`api#/$defs/${kind}`, body))
    throw new ApiError('bad_request', ajv.errorsText(undefined, { dataVar: 'body' }).slice(0, 300));
  return body as T;
}
