import { createHash, randomUUID } from 'node:crypto';
import {
  firstProblem,
  toolLabel,
  uniqueKey,
  type Json,
  type JsonObject,
  type Manifest,
  type Tool,
} from '../app/manifest.ts';
import { OUTSIDE_METHODS, OutsideGateway, type Conditions } from './outside.ts';
import { Refusal } from './refusal.ts';

export { Refusal };

/**
 * A small copy of the platform's gateway, so apps can be tried in a desktop browser. It follows
 * `core/`: a test compares the limits, and both must pass `contract/bridge-examples.json`. The platform's
 * basic data tools are not here, because they never start the app.
 */
export interface SavedRecord {
  id: string;
  type: string;
  version: number;
  createdAt: number;
  updatedAt: number;
  data: JsonObject;
}
export interface Change {
  kind: 'create' | 'update' | 'delete';
  id: string;
  type: string;
  createdAt?: number;
  before?: JsonObject;
  after?: JsonObject;
  expectedVersion?: number;
}
export interface ToolOutcome {
  text: string;
  result: JsonObject;
  changes: Change[];
}

export const TOOL_TIMEOUT_MS = 10_000;
export const LIMITS = {
  MAX_LIST: 200,
  MAX_STAGED: 20,
  MAX_RECORDS: 10_000,
  MAX_RECORD_BYTES: 64 * 1024,
  MAX_RECORDS_BYTES: 8 * 1024 * 1024,
  MAX_CHARS: 4096,
  MAX_MESSAGE_CHARS: 256 * 1024,
  MAX_PREVIEW_FIELDS: 240,
  MAX_PREVIEW_CHARS: 10_000,
};
const {
  MAX_LIST,
  MAX_STAGED,
  MAX_RECORDS,
  MAX_RECORD_BYTES,
  MAX_RECORDS_BYTES,
  MAX_CHARS,
  MAX_MESSAGE_CHARS,
  MAX_PREVIEW_FIELDS,
  MAX_PREVIEW_CHARS,
} = LIMITS;
/** Tells the page to read its data again. */
export const RECORDS_CHANGED = '{"jsonrpc":"2.0","method":"notifications/records/changed"}';

const refuse = (reason: string, message: string): never => {
  throw new Refusal(reason, message);
};
const size = (data: JsonObject) => Buffer.byteLength(JSON.stringify(data));

export class FakeGateway {
  readonly manifest: Manifest;
  private readonly saved = new Map<string, SavedRecord>();
  private bytes = 0;
  private readonly now: () => number;
  private lastTime = 0;
  private readonly screens: Session[] = [];
  /** Goes up with every change. */
  stamp = 0;
  /** Blocks, web addresses and notifications. */
  readonly outside: OutsideGateway;

  /** `zone` is the phone's time zone, and `conditions` what the person decided and how the services are doing. */
  constructor(
    manifest: Manifest,
    options: { now?: () => number; zone?: string; conditions?: Conditions; answerMs?: number } = {},
  ) {
    this.manifest = manifest;
    this.now = options.now ?? Date.now;
    this.outside = new OutsideGateway(manifest, { ...options, now: this.now });
  }

  /** Puts in records as an older version of the app may have left them, so they are not checked. */
  seed(type: string, items: JsonObject[], createdAt: (index: number) => number = () => this.time()) {
    items.forEach((data, i) => {
      const at = createdAt(i);
      this.put({ id: seededId(type, i), type, version: 1, createdAt: at, updatedAt: at, data });
    });
  }

  /** Newest first, and by ID when two have the same time. */
  all(type?: string): SavedRecord[] {
    return [...this.saved.values()]
      .filter((r) => type === undefined || r.type === type)
      .sort((a, b) => b.createdAt - a.createdAt || (a.id < b.id ? 1 : -1));
  }

  openScreen(): Session {
    const screen = new Session(this, (change) => this.save([change]));
    this.screens.push(screen);
    return screen;
  }

  /** The page that draws the app's widget for Home. It can read what is saved, and nothing else. */
  openWidget(): WidgetSession {
    return new WidgetSession(this);
  }

  /** The same page after a press on one of its buttons. It may save once, as the person. */
  openPress(): WidgetSession {
    return new WidgetSession(this, []);
  }

  openTool(tool: Tool, input: JsonObject): ToolSession {
    const problem = firstProblem(tool.inputSchema, input);
    if (problem) refuse('INVALID_INPUT', `${toolLabel(tool)} can't use that input. ${problem}`);
    return new ToolSession(this, tool, input);
  }

  /** What tapping Confirm does. */
  confirm(changes: Change[]) {
    for (const change of changes) {
      if (change.expectedVersion !== undefined && this.saved.get(change.id)?.version !== change.expectedVersion) {
        refuse('RECORD_CHANGED', 'This item has changed since it was opened.');
      }
    }
    this.save(changes);
    this.changedElsewhere();
  }

  /** An open screen hears about changes it did not make itself. */
  changedElsewhere() {
    for (const screen of this.screens) if (!screen.closed) screen.push?.(RECORDS_CHANGED);
  }

  record(id: string): SavedRecord | undefined {
    return this.saved.get(id);
  }

  /** Never the same twice, so items saved at once keep their order. */
  time() {
    return (this.lastTime = Math.max(this.now(), this.lastTime + 1));
  }

  /** Refuses changes that, taken together, would give two items the same unique value. Follows UniqueItems.kt. */
  requireUnique(changes: Change[]) {
    for (const type of this.manifest.dataTypes) {
      if (!type.unique) continue;
      const ofType = changes.filter((c) => c.type === type.name);
      const made = ofType.map((c) => uniqueKey(type, c.after)).filter((key) => key !== undefined);
      const taken = new Set(
        ofType
          .filter((c) => uniqueKey(type, c.after) !== uniqueKey(type, c.before))
          .map((c) => uniqueKey(type, c.after)),
      );
      taken.delete(undefined);
      if (!taken.size) continue;
      const others = this.all(type.name).filter((r) => !ofType.some((c) => c.id === r.id));
      if (
        made.some((key, i) => taken.has(key) && made.indexOf(key) !== i) ||
        others.some((r) => taken.has(uniqueKey(type, r.data)))
      ) {
        const fields = type.unique.map((name) => type.schema.properties?.[name]?.title ?? name).join(' and ');
        refuse('ITEM_EXISTS', `Another ${type.title} already has the same ${fields}. Nothing was saved.`);
      }
    }
  }

  private put(record: SavedRecord) {
    const old = this.saved.get(record.id);
    this.bytes += size(record.data) - (old ? size(old.data) : 0);
    this.saved.set(record.id, record);
  }

  private save(changes: Change[]) {
    this.requireUnique(changes);
    const added = changes.filter((c) => c.kind === 'create').length;
    const growth = changes.reduce((sum, c) => sum + (c.after ? size(c.after) : 0) - (c.before ? size(c.before) : 0), 0);
    if ((added && this.saved.size + added > MAX_RECORDS) || (growth > 0 && this.bytes + growth > MAX_RECORDS_BYTES)) {
      refuse('LIMIT_REACHED', `${this.manifest.name} has no room for more. Nothing was saved.`);
    }
    this.stamp++;
    for (const change of changes) {
      const old = this.saved.get(change.id);
      if (change.kind === 'delete') {
        this.saved.delete(change.id);
        this.bytes -= size(old!.data);
      } else {
        const at = this.now();
        this.put({
          id: change.id,
          type: change.type,
          version: (old?.version ?? 0) + 1,
          createdAt: old?.createdAt ?? change.createdAt ?? this.time(),
          updatedAt: at,
          data: change.after!,
        });
      }
    }
  }
}

/** One open page. The app it belongs to comes from here and never from what the page sends. */
export class Session {
  closed = false;
  readonly gateway: FakeGateway;
  private readonly handle: ((change: Change) => void) | undefined;
  /** Every refusal the page caused, for the checks. */
  readonly refusals: Refusal[] = [];
  /** How often the page asked for saved data. */
  reads = 0;
  /** Everything this page saved, changed or deleted itself, in order. */
  readonly own: Change[] = [];
  /** For the checks: the next saves are refused, as when the phone has no room left. */
  failSaves = false;
  /** Sends the page a message it did not ask for. Set by whoever shows the page. */
  push?: (text: string) => void;
  /** Answers this page still waits for, and what it follows. Both end when the page loads again. */
  readonly tickets = new Set<string>();
  readonly watches = new Set<string>();

  constructor(gateway: FakeGateway, handle: ((change: Change) => void) | undefined) {
    this.gateway = gateway;
    this.handle = handle;
  }

  /** The page is loaded again. */
  reload() {
    this.gateway.outside.forget(this);
  }

  /** The page was closed, or the whole browser. Nothing comes from it any more. */
  gone() {
    this.closed = true;
  }

  /** Whether the person can see this page. A tool runs in one that nobody sees. */
  protected get visible() {
    return true;
  }

  /** Who is told that it can't save or reach outside. */
  protected get reader() {
    return 'tool';
  }

  /** Answers one message from the page. Returns undefined when there is nothing to send back. */
  receive(text: string): string | undefined {
    const message = parse(text);
    if (!message)
      return reply(null, { error: { code: -32700, message: 'The message is not readable JSON or is too large.' } });
    const { method, id } = message;
    if (typeof method !== 'string' || id === undefined || id === null || typeof id === 'object') return undefined;
    try {
      const params = isObject(message.params) ? message.params : {};
      const result = this.run(method, params);
      return reply(id, result ? { result } : { error: { code: -32601, message: 'Unknown method.' } });
    } catch (error) {
      if (!(error instanceof Refusal)) throw error;
      this.refusals.push(error);
      return reply(id, { error: { code: -32000, message: error.message, data: error.data } });
    }
  }

  private run(method: string, params: JsonObject): JsonObject | undefined {
    if (OUTSIDE_METHODS.includes(method)) {
      if (!this.visible)
        refuse('NEEDS_SCREEN', `This works only on the open screen. A ${this.reader} uses what is saved.`);
      if (this.closed) refuse('SESSION_CLOSED', `${this.gateway.manifest.name} was closed.`);
      return this.gateway.outside.handle(this, method, params);
    }
    const text = (name: string) =>
      (typeof params[name] === 'string' ? params[name] : refuse('INVALID_INPUT', `"${name}" must be text.`)) as string;
    const whole = (name: string) =>
      (Number.isSafeInteger(params[name])
        ? params[name]
        : refuse('INVALID_INPUT', `"${name}" must be a whole number.`)) as number;
    const object = (name: string) =>
      (isObject(params[name]) ? params[name] : refuse('INVALID_INPUT', `"${name}" must be an object.`)) as JsonObject;
    switch (method) {
      case 'records/list':
        return this.list(text('type'), params.limit === undefined ? 50 : whole('limit'), params.cursor);
      case 'records/get': {
        this.reads++;
        return { ...this.need(text('id')) };
      }
      case 'records/create': {
        this.needWriter();
        const type = text('type'),
          data = object('data');
        this.checkData(type, data);
        return this.change({ kind: 'create', id: randomUUID(), type, createdAt: this.gateway.time(), after: data });
      }
      case 'records/update': {
        this.needWriter();
        const id = text('id'),
          expected = whole('expectedVersion'),
          data = object('data');
        const old = this.need(id, expected);
        this.checkData(old.type, data);
        return this.change({
          kind: 'update',
          id: old.id,
          type: old.type,
          before: old.data,
          after: data,
          expectedVersion: old.version,
        });
      }
      case 'records/delete': {
        this.needWriter();
        const old = this.need(text('id'), whole('expectedVersion'));
        return this.change({
          kind: 'delete',
          id: old.id,
          type: old.type,
          before: old.data,
          expectedVersion: old.version,
        });
      }
      default:
        return undefined;
    }
  }

  private live() {
    if (this.closed) refuse('SESSION_CLOSED', `${this.gateway.manifest.name} was closed.`);
    if (!this.gateway.manifest.access.some((a) => a.capability === 'records'))
      refuse('APP_ACCESS_MISSING', `${this.gateway.manifest.name} did not ask to save data.`);
  }

  private list(type: string, limit: number, cursor: Json | undefined): JsonObject {
    if (limit < 1 || limit > MAX_LIST) refuse('INVALID_INPUT', `The limit must be between 1 and ${MAX_LIST}.`);
    this.live();
    this.typeOf(type);
    this.reads++;
    const { stamp } = this.gateway;
    const from = cursor === undefined || cursor === null ? undefined : readCursor(cursor, type);
    // By position and not by count, so that adding and deleting in the meantime skips and repeats nothing.
    const rest = this.gateway
      .all(type)
      .filter((r) => !from || r.createdAt < from.createdAt || (r.createdAt === from.createdAt && r.id < from.id));
    const records = rest.slice(0, limit),
      last = records.at(-1);
    return {
      records: records.map((r) => ({ ...r })),
      ...(rest.length > limit
        ? { nextCursor: writeCursor({ type, createdAt: last!.createdAt, id: last!.id, stamp: from?.stamp ?? stamp }) }
        : {}),
      ...(from && from.stamp !== stamp ? { changed: true } : {}),
    };
  }

  private need(id: string, expectedVersion?: number): SavedRecord {
    this.live();
    const record = this.gateway.record(id) ?? refuse('RECORD_NOT_FOUND', 'This item no longer exists.');
    if (expectedVersion !== undefined && record.version !== expectedVersion)
      refuse('RECORD_CHANGED', 'This item has changed since it was opened.');
    return record;
  }

  private needWriter() {
    if (!this.handle) refuse('TOOL_READ_ONLY', `This ${this.reader} may only read, so it can't save anything.`);
    this.live();
  }

  private typeOf(name: string) {
    return (
      this.gateway.manifest.dataTypes.find((t) => t.name === name) ??
      refuse('INVALID_INPUT', `${this.gateway.manifest.name} has no data type called ${name}.`)
    );
  }

  private checkData(typeName: string, data: JsonObject) {
    const type = this.typeOf(typeName);
    if (size(data) > MAX_RECORD_BYTES) refuse('LIMIT_REACHED', `This ${type.title} is too large to save.`);
    const problem = firstProblem(type.schema, data);
    if (problem) refuse('INVALID_INPUT', `This ${type.title} is not valid. ${problem}`);
  }

  private change(change: Change): JsonObject {
    if (this.failSaves) refuse('LIMIT_REACHED', 'There is no room left on this phone to save that.');
    this.handle!(change);
    this.own.push(change);
    if (!change.after) return { id: change.id, type: change.type };
    const old = change.kind === 'update' ? this.gateway.record(change.id) : undefined;
    return {
      id: change.id,
      type: change.type,
      version: (change.expectedVersion ?? 0) + 1,
      createdAt: old?.createdAt ?? change.createdAt!,
      data: change.after,
    };
  }
}

/** One tool call. Changes are only collected, and dropped unless the tool finishes. */
export class ToolSession extends Session {
  readonly changes: Change[];
  private readonly token = randomUUID();
  private readonly tool: Tool;
  private readonly input: JsonObject;
  private readonly name: string;
  private sent = false;
  private tooMuch: Refusal | undefined;
  private readonly answered = Promise.withResolvers<ToolOutcome>();

  constructor(gateway: FakeGateway, tool: Tool, input: JsonObject) {
    const changes: Change[] = [];
    let fields = 0,
      chars = 0;
    super(
      gateway,
      tool.annotations.readOnlyHint
        ? undefined
        : (change) => {
            if (this.tooMuch) throw this.tooMuch;
            const tooMuch = (what: string) => {
              throw (this.tooMuch = new Refusal('LIMIT_REACHED', `${this.name} ${what} Nothing was saved.`));
            };
            if (changes.length >= MAX_STAGED) tooMuch(`tried to change more than ${MAX_STAGED} items at once.`);
            if (changes.some((c) => c.id === change.id))
              refuse('INVALID_INPUT', 'One tool call can change each item only once.');
            gateway.requireUnique([...changes, change]);
            // Close to ChangePreview.kt, which uses the field titles shown to the person.
            for (const key of new Set([...Object.keys(change.before ?? {}), ...Object.keys(change.after ?? {})])) {
              fields++;
              chars += key.length + shown(change.before?.[key]) + shown(change.after?.[key]);
            }
            if (fields > MAX_PREVIEW_FIELDS || chars > MAX_PREVIEW_CHARS)
              tooMuch('proposed a change that is too large to check on one screen.');
            changes.push(change);
          },
    );
    this.changes = changes;
    this.tool = tool;
    this.input = input;
    this.name = gateway.manifest.name;
    this.answered.promise.catch(() => {});
  }

  outcome(timeoutMs = TOOL_TIMEOUT_MS): Promise<ToolOutcome> {
    const timer = setTimeout(() => this.fail('TOOL_TIMED_OUT', 'took too long and was stopped.'), timeoutMs);
    return this.answered.promise.finally(() => {
      clearTimeout(timer);
      this.closed = true;
    });
  }

  fail(reason: string, what: string) {
    this.answered.reject(new Refusal(reason, `${this.name} ${what} Nothing was saved.`));
  }

  /** Whoever waits for the answer is told at once, and not when its time is up. */
  override gone() {
    this.fail('TOOL_FAILED', 'was closed before it answered.');
    super.gone();
  }

  protected override get visible() {
    return false;
  }

  override receive(text: string): string | undefined {
    const message = parse(text);
    if (message?.method === 'notifications/initialized') {
      if (this.sent) return undefined;
      this.sent = true;
      return JSON.stringify({
        jsonrpc: '2.0',
        id: this.token,
        method: 'tools/call',
        params: { name: this.tool.name, arguments: this.input },
      });
    }
    if (!message || 'method' in message) return super.receive(text);
    if (this.sent && message.id === this.token)
      this.finish(isObject(message.result) ? message.result : { isError: true, content: [] });
    return undefined;
  }

  private finish(result: JsonObject) {
    const parts = Array.isArray(result.content) ? result.content : [];
    const text = parts.map((p) => (isObject(p) && typeof p.text === 'string' ? p.text : '')).join('\n');
    if (this.tooMuch) this.answered.reject(this.tooMuch);
    else if (result.isError === true)
      this.fail('TOOL_FAILED', `could not finish ${toolLabel(this.tool)}: ${text.slice(0, 300)}.`);
    else this.answered.resolve({ text, result, changes: this.changes });
  }
}

/** What a widget page said when it had drawn. */
export interface Place {
  left: number;
  top: number;
  width: number;
  height: number;
  round: number;
}
export interface Drawn {
  label: string;
  failed: boolean;
  buttons: (Place & { name: string; label: string })[];
  pieces: Place[];
}
export const WIDGET_DRAWN = 'widget/drawn';
export const WIDGET_PRESSED = 'widget/pressed';
/** How many buttons of a widget the phone keeps: see WidgetFacts.kt. */
export const MOST_BUTTONS = 4;
/** The same example has the same ID in every gateway, so that a button drawn with one can be pressed with another. */
const seededId = (type: string, i: number) =>
  createHash('sha256')
    .update(`${type} ${i}`)
    .digest('hex')
    .replace(/^(.{8})(.{4}).(.{3}).(.{3})(.{12}).*$/, '$1-$2-4$3-8$4-$5');
const places = (said: Json | undefined) => (Array.isArray(said) ? said.filter(isObject) : []) as unknown as Place[];
export const MAX_WIDGET_LABEL = 200;

/**
 * One drawing of a widget. As on the phone, it only reads the saved items, and only its first report counts. After a
 * press the app's code changes things first: that is collected, and saved all at once.
 */
export class WidgetSession extends Session {
  drawn: Drawn | undefined;
  /** What came of the press. Undefined while it runs, and without one. */
  pressed: 'saved' | 'nothing' | 'failed' | undefined;
  /** What the press changed. */
  readonly staged: Change[];
  private readonly mayPress: boolean;
  private readonly said = Promise.withResolvers<Drawn>();

  constructor(gateway: FakeGateway, staged?: Change[]) {
    super(
      gateway,
      staged &&
        ((change) => {
          if (this.pressed) refuse('TOOL_READ_ONLY', 'The press was already saved, so nothing more can be.');
          if (staged.length >= MAX_STAGED)
            refuse('LIMIT_REACHED', `A press can't change more than ${MAX_STAGED} items.`);
          if (staged.some((c) => c.id === change.id))
            refuse('INVALID_INPUT', 'One press can change each item only once.');
          gateway.requireUnique([...staged, change]);
          staged.push(change);
        }),
    );
    this.staged = staged ?? [];
    this.mayPress = staged !== undefined;
  }

  protected override get visible() {
    return false;
  }
  protected override get reader() {
    return 'widget';
  }

  private save(failed: boolean) {
    if (!this.mayPress || this.pressed) refuse('TOOL_READ_ONLY', 'There is no press to save.');
    this.pressed = 'failed';
    if (failed) return;
    if (this.staged.length) this.gateway.confirm(this.staged);
    this.pressed = this.staged.length ? 'saved' : 'nothing';
  }

  /** What the page said, or nothing if it said nothing in this time. */
  whenDrawn(ms: number): Promise<Drawn | undefined> {
    let timer: NodeJS.Timeout;
    const late = new Promise<undefined>((done) => {
      timer = setTimeout(() => done(undefined), ms);
    });
    return Promise.race([this.said.promise, late]).finally(() => clearTimeout(timer));
  }

  override receive(text: string): string | undefined {
    const message = parse(text);
    const params = isObject(message?.params) ? message.params : {};
    const failed = params.failed === true;
    if (message?.method === WIDGET_PRESSED) {
      try {
        this.save(failed);
        return reply(message.id ?? null, { result: {} });
      } catch (error) {
        if (!(error instanceof Refusal)) throw error;
        this.refusals.push(error);
        return reply(message.id ?? null, { error: { code: -32000, message: error.message, data: error.data } });
      }
    }
    if (message?.method !== WIDGET_DRAWN) return super.receive(text);
    this.drawn ??= {
      failed,
      label: failed || typeof params.label !== 'string' ? '' : params.label.slice(0, MAX_WIDGET_LABEL).trim(),
      buttons: places(params.buttons) as Drawn['buttons'],
      pieces: places(params.pieces),
    };
    this.said.resolve(this.drawn);
    return undefined;
  }
}

interface Cursor {
  type: string;
  createdAt: number;
  id: string;
  stamp: number;
}
const writeCursor = (cursor: Cursor) => Buffer.from(JSON.stringify(cursor)).toString('base64url');

function readCursor(value: Json, type: string): Cursor {
  const cursor =
    typeof value === 'string' && value.length <= MAX_CHARS
      ? parse(Buffer.from(value, 'base64url').toString())
      : undefined;
  if (typeof cursor?.createdAt !== 'number' || typeof cursor.id !== 'string' || typeof cursor.stamp !== 'number') {
    return refuse('INVALID_INPUT', 'This cursor is not valid. Start from the beginning.');
  }
  if (cursor.type !== type)
    refuse('INVALID_INPUT', 'This cursor belongs to a different request. Start from the beginning.');
  return cursor as unknown as Cursor;
}

const shown = (value: Json | undefined) =>
  value === undefined ? 0 : typeof value === 'string' ? value.length : JSON.stringify(value).length;
const isObject = (value: unknown): value is JsonObject =>
  typeof value === 'object' && value !== null && !Array.isArray(value);
const reply = (id: Json, rest: object) => JSON.stringify({ jsonrpc: '2.0', id, ...rest });

function parse(text: string): JsonObject | undefined {
  if (text.length > MAX_MESSAGE_CHARS) return undefined;
  try {
    const value: unknown = JSON.parse(text);
    return isObject(value) ? value : undefined;
  } catch {
    return undefined;
  }
}
