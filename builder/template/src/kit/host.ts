// The mini-app's side of the platform bridge: JSON-RPC 2.0 in both directions.

declare global {
  interface Window {
    /** Added by the platform. */
    miniappHost: { postMessage(text: string): void; onmessage: ((event: MessageEvent<string>) => void) | null };
  }
}

export interface Saved<T> {
  id: string;
  type: string;
  /** Goes up with every change. Pass it back to update or remove, so that nobody's change is lost. */
  version: number;
  createdAt: number;
  updatedAt: number;
  data: T;
}

/** The MCP tool result shape. */
export interface ToolResult {
  content: { type: 'text'; text: string }[];
  structuredContent?: Record<string, unknown>;
  isError?: boolean;
}
export type Tools = Record<string, (args: Record<string, unknown>) => Promise<ToolResult>>;

/** `reason` is a stable code such as RECORD_CHANGED or ITEM_EXISTS. `message` can be shown to the person. */
export class PlatformError extends Error {
  readonly reason: string | undefined;
  /** For LIMIT_REACHED: when asking again makes sense. */
  readonly retryAfterSeconds: number | undefined;
  constructor(message: string, reason?: string, retryAfterSeconds?: number) {
    super(message);
    this.reason = reason;
    this.retryAfterSeconds = retryAfterSeconds;
  }
}

interface Message {
  id?: string | number;
  method?: string;
  params?: { name: string; arguments: Record<string, unknown> };
  result?: unknown;
  error?: Refused;
}
export interface Refused { message: string; data?: { reason?: string; retryAfterSeconds?: number } }
export const refusal = ({ message, data }: Refused) => new PlatformError(message, data?.reason, data?.retryAfterSeconds);

const waiting = new Map<number, { resolve: (value: unknown) => void; reject: (error: Error) => void }>();
let handlers: Tools = {};
const listeners = new Set<() => void>();
const others = new Map<string, (params: unknown) => void>();
let nextId = 1;

function send(message: object) {
  window.miniappHost.postMessage(JSON.stringify({ jsonrpc: '2.0', ...message }));
}

/** For the other files of the kit: a message of the platform that is no answer to a request. */
export const hear = (method: string, listener: (params: unknown) => void) => void others.set(method, listener);

/** For the other files of the kit: a message to the platform that gets no answer. */
export const tell = (method: string, params: object) => send({ method, params });

/** For the other files of the kit. An app uses `records` and what `./blocks` has. */
export function request<T>(method: string, params: object): Promise<T> {
  const id = nextId++;
  return new Promise<T>((resolve, reject) => {
    waiting.set(id, { resolve: resolve as (value: unknown) => void, reject });
    send({ id, method, params });
  });
}

async function runTool(message: Message) {
  let result: ToolResult;
  try {
    const name = message.params?.name ?? '';
    const handler = Object.hasOwn(handlers, name) ? handlers[name] : undefined;
    if (!handler) throw new Error('Unknown tool');
    result = await handler(message.params?.arguments ?? {});
  } catch (error) {
    // Errors the app throws on purpose are an answer. Anything else is a bug, and the checks look for it here.
    if (error instanceof Error && error.constructor !== Error && !(error instanceof PlatformError)) console.error(error);
    result = { isError: true, content: [{ type: 'text', text: error instanceof Error ? error.message : String(error) }] };
  }
  send({ id: message.id, result });
}

function receive(event: MessageEvent<string>) {
  const message = JSON.parse(event.data) as Message;
  if (message.method === 'tools/call') return void runTool(message);
  if (message.method === 'notifications/records/changed') return listeners.forEach((listener) => listener());
  if (message.method) return others.get(message.method)?.(message.params);
  const entry = waiting.get(Number(message.id));
  if (!entry) return;
  waiting.delete(Number(message.id));
  if (message.error) entry.reject(refusal(message.error));
  else entry.resolve(message.result);
}

/** Called once by the starter page. The platform can call tools as soon as this returns. */
export function connect(tools: Tools) {
  handlers = tools;
  window.miniappHost.onmessage = receive;
  send({ method: 'notifications/initialized' });
}

/** Called once by the widget page in place of `connect`. It hears the answers to what it reads and offers no tools. */
export function listen() {
  window.miniappHost.onmessage = receive;
}

/**
 * Calls the listener when the assistant or an undo changed this app's data, but not for the app's own saves.
 * Returns a function that stops it, so it fits in an effect: `useEffect(() => onRecordsChanged(load), [])`.
 */
export function onRecordsChanged(listener: () => void): () => void {
  listeners.add(listener);
  return () => void listeners.delete(listener);
}

/** Turns text into a tool result. `data` is optional extra detail for the assistant. */
export const answer = (text: string, data?: Record<string, unknown>): ToolResult =>
  ({ content: [{ type: 'text', text }], ...(data ? { structuredContent: data } : {}) });

interface Page<T> {
  records: Saved<T>[];
  nextCursor?: string;
  /** True when the app's data changed since the first page. */
  changed?: boolean;
}

const ATTEMPTS = 3;

export const records = {
  /** The newest items, at most 200. */
  list: async <T>(type: string, limit = 50) => (await request<Page<T>>('records/list', { type, limit })).records,
  /**
   * Every item, newest first. Starts again if something changes on the way. After three tries it returns
   * what it has: each item that was there all along, once.
   */
  async all<T>(type: string): Promise<Saved<T>[]> {
    for (let attempt = 1; ; attempt++) {
      const found: Saved<T>[] = [];
      let cursor: string | undefined;
      let changed = false;
      do {
        const page: Page<T> = await request('records/list', { type, limit: 200, ...(cursor ? { cursor } : {}) });
        found.push(...page.records);
        cursor = page.nextCursor;
        changed = page.changed ?? false;
      } while (cursor && !(changed && attempt < ATTEMPTS));
      if (!changed || attempt === ATTEMPTS) return found;
    }
  },
  get: <T>(id: string) => request<Saved<T>>('records/get', { id }),
  create: <T>(type: string, data: T) => request<Pick<Saved<T>, 'id' | 'type' | 'version'>>('records/create', { type, data }),
  /** Replaces the whole item, so start from its current data. */
  update: <T>(item: Pick<Saved<T>, 'id' | 'version'>, data: T) =>
    request<Pick<Saved<T>, 'id' | 'type' | 'version'>>('records/update', { id: item.id, expectedVersion: item.version, data }),
  remove: (item: Pick<Saved<unknown>, 'id' | 'version'>) =>
    request<{ id: string }>('records/delete', { id: item.id, expectedVersion: item.version }),
};

/** The box a widget is drawn in on Home: about 170 by 136, or about 360 by 176. */
export type WidgetSize = 'small' | 'wide';

/**
 * What `Widget` in src/Widget.tsx is given: what its own `load` returned, the size of its box and the time.
 * Written as `export function Widget({ data, size, now }: WidgetProps<typeof load>)`.
 */
export interface WidgetProps<Load extends () => Promise<unknown>> {
  data: Awaited<ReturnType<Load>>;
  size: WidgetSize;
  now: Date;
}
