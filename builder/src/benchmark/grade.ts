import { AsyncLocalStorage } from 'node:async_hooks';
import { randomUUID } from 'node:crypto';
import { mkdir, readdir, rm, writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import { AppBrowser, firstLine, Stuck, toUtc, type AppPage, type Look } from '../browser/browser.ts';
import { Inspector } from '../browser/layout.ts';
import type { Web } from '../app/bundle.ts';
import { FakeGateway, Refusal, type Change, type Session, type ToolOutcome } from '../gateway/fake.ts';
import { isDay, isMoment, type Json, type JsonObject, type Manifest, type Tool } from '../app/manifest.ts';
import { shiftDay, toolInput } from '../app/samples.ts';
import type { Brief, Item } from './briefs.ts';
import { exactly, Hand, Lost, Wrong, type Clock, type Guide, type Names } from './hand.ts';

export const TODAY = '2026-07-15';
const HERE: Look = { now: `${TODAY}T09:00:00`, zone: 'Europe/London' };
/** Both are a different day in UTC, and the second is a different year too. */
const AWAY: Look[] = [{ now: `${TODAY}T08:00:00`, zone: 'Pacific/Auckland' }, { now: '2026-12-31T20:00:00', zone: 'America/Los_Angeles' }];
const CHECK_MS = 60_000, LATE = 'This check took too long and was stopped.';
/** Pages open at the same time, all in one browser. */
const AT_ONCE = 3;

export type Verdict = 'passed' | 'failed' | 'unclear';
export interface Grade { id: string; says: string; verdict: Verdict; why?: string; picture?: string; /** It failed at first and passed when it was tried again alone. */ shaky?: string }

/** What an item looks like in this app's own data, learned from the item that was added by touch. */
type Learned = { type: string; id: string; data: JsonObject }[];

type Phone = FakeGateway & { clock: Clock; /** Refuses to save, as a full phone would. */ full: boolean };
const FULL = 'There is no room for more. Nothing was saved.';
class NotAsked extends Error {}

/**
 * Tries a finished app in a real browser against what its brief promised. Items for the harder checks are copies of one
 * that was added by touch, so nothing here needs to know how the app names its data.
 */
export class Grader {
  private readonly browser: AppBrowser;
  private readonly brief: Brief;
  private readonly web: Web;
  readonly manifest: Manifest;
  private learned: Learned = [];
  /** Ways through this app that no name in the brief leads to. */
  private readonly openers = new Map<string, Promise<Names[] | undefined>>();
  private readonly places: RegExp[][] = [];
  private searches = 0;
  /** A search left controls untried, so not finding something proves nothing. */
  private cutShort = false;
  private readonly guide: Guide = {
    opener: async (hand, field, names, kind) => {
      for (const [key, way] of this.openers) {
        const [first] = key.startsWith(`${String(field)} `) && await way || [];
        if (first && await hand.has(first)) return way;
      }
      // An app often has another way in once something is saved. What is found is for every check, so the search is
      // not ended with the one that asked first.
      const key = `${String(field)} ${hand.gateway.all().length ? 'with' : 'without'} items`;
      return this.openers.get(key) ?? this.openers.set(key, this.running.exit(() => this.lookFor(() => this.twin(hand.gateway as Phone), async (other) => {
        if (await other.hasField(field, kind)) return [];
        if (!await other.has(names)) return undefined;
        await other.tap(names);
        return await other.hasField(field, kind) ? [names] : undefined;
      }, savedWords(hand)))).get(key)!;
    },
  };
  private readonly faults = new Set<string>();
  /** The check that is running, with its pages. Several run side by side, and each may only close its own. */
  private readonly running = new AsyncLocalStorage<{ over: boolean; pages: Set<AppPage> }>();

  constructor(browser: AppBrowser, brief: Brief, web: Web, manifest: Manifest) {
    [this.browser, this.brief, this.web, this.manifest] = [browser, brief, web, manifest];
  }

  get item(): Item { return this.brief.items[0]; }
  /** What adding an item by touch saved. */
  get saved(): Learned { return this.learned; }
  get other(): Item { return this.brief.items[1]; }

  /** The platform for one try of the app, with a clock that can be moved. */
  gateway(look: Look = HERE, saved = true): Phone {
    const clock = { now: toUtc(look), zone: look.zone };
    const gateway = Object.assign(new FakeGateway(this.manifest, { now: () => clock.now }), { clock, full: false });
    const { requireUnique } = gateway;
    gateway.requireUnique = (changes) => {
      if (gateway.full) throw new Refusal('LIMIT_REACHED', FULL);
      requireUnique.call(gateway, changes);
    };
    for (const [type, items] of Object.entries(saved ? this.brief.saved ?? {} : {})) gateway.seed(type, items, (i) => clock.now - (items.length - i) * 60_000);
    return gateway;
  }

  /** Opens a page for the check that is running. One whose time is up gets none, because the next check runs by then. */
  private async page(session: Session, look: Look): Promise<AppPage> {
    const check = this.running.getStore();
    if (check?.over) throw new Lost(LATE);
    const app = await this.browser.open(this.web, session, look);
    check?.pages.add(app);
    if (!check?.over) return app;
    await app.close();
    throw new Lost(LATE);
  }

  private note(fault: string) {
    // A page that was closed because the time was up breaks in ways that are no fault of the app.
    if (!this.running.getStore()?.over) this.faults.add(fault);
  }

  /** Opens the app, and collects every error it causes on the way. */
  async open<T>(gateway: Phone, work: (hand: Hand) => Promise<T>, look: Look = HERE, small = false): Promise<T> {
    const app = await this.page(gateway.openScreen(), look);
    const hand = new Hand(app, gateway, gateway.clock, small);
    try {
      if (small) await app.page.setViewportSize({ width: 360, height: 640 });
      hand.guide = this.guide;
      await hand.settle();
      return await work(hand);
    } catch (error) {
      // Kept for whoever reads the report.
      if (error instanceof Error) Object.assign(error, { picture: await app.page.screenshot({ timeout: 3000 }).catch(() => undefined) });
      throw error;
    } finally {
      for (const p of [...app.problems, ...hand.noise, ...app.session.refusals.filter((r) => r.reason === 'INVALID_INPUT').map((r) => `The platform refused what the app sent: ${r.message}`)]) this.note(p);
      await app.close();
    }
  }

  /** Taps every control of the first screen in turn, each in a new copy of the app, until `found` gives the rest of the way. */
  private async lookFor(gateway: () => Phone, found: (hand: Hand) => Promise<Names[] | undefined>, skip: string[] = []): Promise<Names[] | undefined> {
    const doors = await this.peek(gateway(), (hand) => hand.doors());
    // The items themselves are no way to a new one, and there can be hundreds.
    for (const door of doors.filter((d) => !skip.some((text) => d.includes(text))).slice(0, TRIES)) {
      const own = gateway(), before = own.stamp;
      const there = await this.peek(own, async (hand) => {
        await hand.tap(exactly(door));
        return own.stamp === before ? await found(hand) : undefined;
      }).catch(() => undefined);
      if (there) return [exactly(door), ...there];
    }
    return undefined;
  }

  /** The way to these words, at most two taps from the first screen. */
  private async lookDeeper(hand: Hand, text: string): Promise<RegExp[] | undefined> {
    const items = savedWords(hand), isItem = (door: string) => items.some((word) => door.includes(word));
    const seen = new Set<string>(), ways: string[][] = [[]];
    // The first way is the first screen itself, and every new control found on a way is tried later.
    for (let tries = 0; ways.length; tries++) {
      if (tries > DEEP_TRIES) {
        this.cutShort = true;
        return undefined;
      }
      const way = ways.shift()!, own = this.twin(hand.gateway as Phone), before = own.stamp;
      const doors = await this.peek(own, async (other) => {
        for (const door of way) await other.tap(exactly(door));
        if (own.stamp !== before) return [];
        return way.length && await other.shows(text, 300) ? undefined : other.doors();
      }).catch(() => []);
      if (!doors) return way.map(exactly);
      if (way.length === 2) continue;
      const fresh = doors.filter((door) => !seen.has(door));
      for (const door of fresh) seen.add(door);
      // Hundreds of items open the same screen, so one of them stands for all.
      ways.push(...[...fresh.filter((d) => !isItem(d)), ...fresh.filter(isItem).slice(0, 1)].map((door) => [...way, door]));
    }
    return undefined;
  }

  /** Opens a copy. What goes wrong there is no fault of the app, because nobody asked for those taps. */
  private async peek<T>(gateway: Phone, work: (hand: Hand) => Promise<T>): Promise<T> {
    const app = await this.page(gateway.openScreen(), { now: new Intl.DateTimeFormat('sv-SE', { timeZone: gateway.clock.zone, dateStyle: 'short', timeStyle: 'medium' }).format(gateway.clock.now).replace(' ', 'T'), zone: gateway.clock.zone });
    try {
      const hand = new Hand(app, gateway, gateway.clock);
      await hand.settle();
      return await work(hand);
    } finally {
      await app.close();
    }
  }

  /** The same data once more, to look around in. */
  private twin(from: FakeGateway & { clock: Clock }): Phone {
    const twin = this.gateway(HERE, false);
    Object.assign(twin.clock, from.clock);
    twin.confirm(from.all().reverse().map(({ id, type, createdAt, data }) => ({ kind: 'create', id, type, createdAt, after: data })));
    return twin;
  }

  /** Goes to the screen that shows these words, which may be behind a tab or a "see list". */
  async goTo(hand: Hand, text: string, elsewhere = false): Promise<boolean> {
    const known = async () => {
      for (const place of this.places) {
        if (!await hand.has(place[0]!)) continue;
        for (const step of place) if (await hand.has(step)) await hand.tap(step);
        if (await hand.shows(text, 800)) return true;
        await this.brief.home?.(hand);
      }
      return false;
    };
    await this.brief.home?.(hand);
    if ((!elsewhere && await hand.shows(text, 200)) || await known()) return true;
    if (this.searches++ >= 3) return false;
    const place = await this.lookDeeper(hand, text);
    if (place) this.places.push(place);
    return !!place && await known();
  }

  /** Adds an item by touch, and makes sure that it was saved and is shown. */
  async add(hand: Hand, item: Item, shown = item.text) {
    const before = hand.gateway.stamp;
    await this.brief.add(hand, item);
    if (hand.gateway.stamp === before) {
      const refused = hand.app.session.refusals.at(-1);
      if (refused) throw new Wrong(`The platform refused what the app wanted to save: ${refused.message}`);
      const message = await hand.message();
      if (message) throw new Lost(`Nothing was saved. The app says: ${message.slice(0, 160)}`);
      throw new Wrong('Nothing was saved, and the app does not say why.');
    }
    await this.see(hand, item, shown);
  }

  async see(hand: Hand, item: Item, shown = item.text) {
    if (await hand.shows(shown, 400)) return;
    await this.brief.see?.(hand, item);
    if (await hand.shows(shown, 1500) || await this.goTo(hand, shown)) return;
    this.unsure(shown);
    await hand.expect(shown, `"${shown}" is saved, but the screen does not show it.`);
  }

  private unsure(text: string) {
    if (this.cutShort) throw new Lost(`"${text}" is saved, but was not found. There are more controls than were tried.`);
  }

  /** Copies of the item that was added by touch, each with other words and another day. Items that belong together stay together. */
  copies(count: number, change: (i: number) => { text?: string; day?: string } = (i) => ({ text: numbered(this.item.text, i) })): Learned[] {
    if (!this.learned.length) throw new Lost('No item could be added by touch, so there is none to copy.');
    return Array.from({ length: count }, (_, i) => {
      const { text = this.item.text, day = this.item.day ?? TODAY } = change(i);
      const by = Math.round((Date.parse(day) - Date.parse(this.item.day ?? TODAY)) / 86_400_000);
      const ids = new Map(this.learned.map((r) => [r.id, randomUUID() as string]));
      const copy = (value: Json): Json => {
        if (typeof value !== 'string') return Array.isArray(value) ? value.map(copy) : value && typeof value === 'object' ? Object.fromEntries(Object.entries(value).map(([k, v]) => [k, copy(v)])) : value;
        if (ids.has(value)) return ids.get(value)!;
        if (isDay(value) || isMoment(value)) return shiftDay(value.slice(0, 10), by) + value.slice(10);
        return value.replaceAll(this.item.text, () => text);
      };
      return this.learned.map((r) => ({ type: r.type, id: ids.get(r.id)!, data: copy(r.data) as JsonObject }));
    });
  }

  /** Where copies go. With one entry a day, they would meet those that the brief already has. */
  private room() { return this.gateway(HERE, !this.brief.oneADay); }

  /** Saves copies as the platform would, the last one newest. Open screens hear about it. */
  put(gateway: FakeGateway, groups: Learned[]) {
    const now = gateway.time();
    const changes = groups.flatMap((group, i) => group.map(({ id, type, data }, j): Change => ({ kind: 'create', id, type, createdAt: now - (groups.length - i) * 60_000 + j, after: data })));
    try {
      gateway.confirm(changes);
    } catch (error) {
      throw error instanceof Refusal ? new Lost(`Copies of the item could not be saved: ${error.message}`) : error;
    }
  }

  /** The record of a group that holds the item's words. */
  private main(group: Learned, text: string) {
    const found = group.find((r) => JSON.stringify(r.data).includes(JSON.stringify(text).slice(1, -1)));
    if (!found) throw new Lost("The item's words are not in what was saved.");
    return found;
  }

  async callTool(gateway: FakeGateway, tool: Tool, input: JsonObject, look: Look = HERE): Promise<ToolOutcome> {
    const session = gateway.openTool(tool, input);
    const answer = session.outcome().then((outcome) => ({ outcome }), (refusal: Error) => ({ refusal }));
    const app = await this.page(session, look);
    let done;
    try {
      done = await answer;
      for (const p of app.problems) this.note(`${tool.name}: ${p}`);
    } finally {
      await app.close();
    }
    if ('refusal' in done) {
      const what = `${tool.name} with ${JSON.stringify(input).slice(0, 160)}: ${done.refusal.message}`;
      // "There is no such item" is a fair answer to a made-up question.
      throw done.refusal instanceof Refusal && done.refusal.reason === 'TOOL_FAILED' && !app.problems.length ? new Lost(what) : new Wrong(what);
    }
    return done.outcome;
  }

  // The checks that every app gets.

  private async byTouch() {
    const gateway = this.gateway();
    await this.open(gateway, async (hand) => {
      const old = new Set(gateway.all().map((r) => r.id));
      try {
        await this.add(hand, this.item);
      } finally {
        this.learned = gateway.all().filter((r) => !old.has(r.id)).reverse().map(({ id, type, data }) => ({ id, type, data }));
      }
    });
  }

  private async kept() {
    const gateway = this.gateway();
    await this.open(gateway, async (hand) => {
      await this.add(hand, this.item);
      if (this.brief.oneADay) return;
      await this.brief.home?.(hand);
      await this.add(hand, this.other);
    });
    await this.open(gateway, async (hand) => {
      for (const item of this.brief.oneADay ? [this.item] : [this.item, this.other]) {
        await this.brief.home?.(hand);
        await this.see(hand, item).catch((error) => { throw error instanceof Wrong ? new Wrong(`"${item.text}" is gone after the app was closed and opened again.`) : error; });
      }
    });
  }

  private async empty() {
    if (this.brief.saved) throw new NotAsked();
    await this.open(this.gateway(), async (hand) => {
      if (!(await hand.words()).trim()) throw new Wrong('The screen is empty.');
      if (!(await hand.controls()).length) throw new Wrong('Nothing on the empty screen can be tapped or filled in.');
      if (hand.noise.size) throw new Wrong([...hand.noise][0]!);
      await this.fits(hand);
    });
  }

  private async fits(hand: Hand) {
    const wide = (await (await Inspector.open(hand.page)).measure()).filter((p) => /wider than/.test(p));
    if (wide.length) throw new Wrong(wide[0]!);
  }

  /** The platform refuses to save. The person has to notice, or their words are gone without a trace. */
  private async refused() {
    const gateway = this.gateway();
    await this.open(gateway, async (hand) => {
      gateway.full = true;
      const told = () => hand.app.session.refusals.some((r) => r.message === FULL);
      await this.brief.add(hand, this.item).catch((error) => { if (!told()) throw error; });
      if (!told()) throw new Lost('The app did not try to save.');
      await hand.settle();
      if (await hand.message() || /no room|nothing was saved|not saved|(could|can)(n't| ?not)|went wrong|failed|error|problem|try again|nicht|fehler|no se (pudo|ha)|error/i.test(await hand.words())) return;
      const fields = await hand.page.locator('input, textarea').filter({ visible: true }).evaluateAll((all) => all.map((e) => (e as HTMLInputElement).value));
      if (fields.some((value) => value.includes(this.item.text))) throw new Lost('It keeps what was typed, but does not say that it was not saved.');
      throw new Wrong('When saving fails, the app does not say so, and what was typed is gone.');
    });
  }

  /** Nobody closes an app at midnight. */
  private async overnight() {
    if (!this.learned.some((r) => Object.values(r.data).some((v) => typeof v === 'string' && isDay(v)))) throw new NotAsked();
    const gateway = this.gateway(), tomorrow = shiftDay(TODAY, 1), known = new Set(gateway.all().map((r) => r.id));
    await this.open(gateway, async (hand) => {
      await hand.wait(24 * 60);
      await this.add(hand, { ...this.item, ...(this.item.day ? { day: tomorrow } : {}) });
    });
    const days = gateway.all().filter((r) => !known.has(r.id)).flatMap((r) => Object.values(r.data)).filter((v): v is string => typeof v === 'string' && isDay(v));
    const wrong = days.find((day) => day !== tomorrow);
    if (wrong) throw new Wrong(`The app was left open until ${tomorrow}, and then saved under ${wrong}.`);
  }

  private async many() {
    const count = this.brief.many ?? 300;
    const gateway = this.room();
    const spread = (i: number) => ({ text: numbered(this.item.text, i), ...(this.item.day ? { day: shiftDay(TODAY, i + 1 - count - (this.brief.oneADay ? 1 : 0)) } : {}) });
    this.put(gateway, this.copies(count, spread));
    await this.open(gateway, async (hand) => {
      const newest = numbered(this.item.text, count - 1), oldest = numbered(this.item.text, 0);
      const more = [/show all|see all|show (more|older)|load more|^(more|older|earlier|all)\b/i, /mehr|ältere|alle anzeigen/i, /m[aá]s|anteriores|ver todo/i];
      const reach = async (text: string, times: number) => { for (let i = 0; i < times && !await hand.shows(text, 200) && await hand.has(more); i++) await hand.tap(more); };
      if (!this.brief.see) await reach(newest, 3);
      await this.see(hand, { ...this.item, ...spread(count - 1) }, newest);
      await this.fits(hand);
      if (!this.brief.reachesOnlyByDay) {
        await reach(oldest, 12);
        if (!await hand.shows(oldest, 200)) {
          if (await this.goTo(hand, oldest)) await reach(oldest, 12);
          else this.unsure(oldest);
        }
        if (!await hand.shows(oldest, 1500)) {
          if (await hand.has([...more, /previous|month|year|vorige|mes/i])) throw new Lost(`The oldest of ${count} items was not found, but there may be a way to it.`);
          throw new Wrong(`With ${count} items, the oldest can't be reached.`);
        }
      }
      await this.brief.home?.(hand);
      await this.add(hand, this.other);
    });
  }

  private async long() {
    const text = 'Rhododendronbewässerungsanlagenüberprüfung and everything else that has to be written down before the summer, with details';
    await this.open(this.gateway(), async (hand) => {
      await this.add(hand, { ...this.item, text }, 'Rhododendronbew');
      await this.fits(hand);
    });
  }

  private async elsewhere() {
    for (const look of AWAY) {
      const gateway = this.gateway(look), today = look.now.slice(0, 10), known = new Set(gateway.all().map((r) => r.id));
      await this.open(gateway, (hand) => this.add(hand, { ...this.item, ...(this.item.day ? { day: today } : {}) }), look);
      const days = gateway.all().filter((r) => !known.has(r.id)).flatMap((r) => Object.values(r.data)).filter((v): v is string => typeof v === 'string' && isDay(v));
      const wrong = days.find((day) => day !== today);
      if (wrong) throw new Wrong(`On ${today} in ${look.zone}, it was saved under ${wrong}.`);
    }
  }

  private async nextDay() {
    const gateway = this.gateway(), look = { ...HERE, now: `${shiftDay(TODAY, 1)}T09:00:00` };
    await this.open(gateway, (hand) => this.add(hand, this.item));
    gateway.clock.now += 86_400_000;
    await this.open(gateway, async (hand) => {
      await this.see(hand, this.item);
      if (/\b(today|heute|hoy)\b/i.test(await hand.around(this.item.text))) throw new Wrong('A day later, the item still says that it is from today.');
    }, look);
    if (!this.brief.oneADay) return;
    // Opened again, because the look back may have left the day before selected.
    await this.open(gateway, async (hand) => {
      await this.add(hand, { ...this.other, day: shiftDay(TODAY, 1) });
      // Apps that show one day at a time are right not to show both.
      if (!JSON.stringify(gateway.all()).includes(this.item.text)) throw new Wrong("The next day's entry took the place of the day before.");
      await this.see(hand, this.item);
    }, look);
  }

  private async small() {
    await this.open(this.gateway(), async (hand) => {
      await this.add(hand, this.item);
      await this.fits(hand);
    }, { ...HERE, width: 360 }, true);
  }

  /** The platform's own tools add, change and delete while the app is open. */
  private async assistant() {
    const gateway = this.room();
    const day = (i: number) => (this.brief.oneADay ? { day: shiftDay(TODAY, -i) } : {});
    const [a, b, c] = this.copies(3, (i) => ({ text: numbered(this.item.text, i + 1), ...day(i) })) as [Learned, Learned, Learned];
    const text = (i: number) => numbered(this.item.text, i);
    const type = this.manifest.dataTypes.find((t) => t.name === this.main(a, text(1)).type)!;
    const can = type.basicTools ?? ['add', 'change', 'delete'];
    if (!['add', 'change', 'delete'].some((x) => can.includes(x as 'add'))) throw new NotAsked();
    this.put(gateway, [a, b]);
    await this.open(gateway, async (hand) => {
      await this.see(hand, this.item, text(1));
      const now = (record: { id: string }) => gateway.record(record.id)!;
      if (can.includes('add')) {
        this.put(gateway, [c]);
        await hand.settle();
        await hand.expect(text(3), 'The assistant added an item, but the open screen does not show it.');
      }
      if (can.includes('change')) {
        const old = now(this.main(a, text(1)));
        const after = JSON.parse(JSON.stringify(old.data).replaceAll(JSON.stringify(text(1)).slice(1, -1), 'Changed by voice')) as JsonObject;
        gateway.confirm([{ kind: 'update', id: old.id, type: old.type, before: old.data, after, expectedVersion: old.version }]);
        await hand.settle();
        await hand.expect('Changed by voice', 'The assistant changed an item, but the open screen still shows the old words.');
      }
      if (can.includes('delete')) {
        const old = now(this.main(b, text(2)));
        gateway.confirm([{ kind: 'delete', id: old.id, type: old.type, before: old.data, expectedVersion: old.version }]);
        await hand.settle();
        await hand.expectNot(text(2), 'The assistant deleted an item, but the open screen still shows it.');
      }
    });
  }

  /** The app's own tools: each answers, and what a changing one proposes is on the screen after a yes. */
  private async tools() {
    if (!this.manifest.tools.length) throw new NotAsked();
    for (const tool of this.manifest.tools) await this.works(tool);
  }

  async works(tool: Tool) {
    let lost: unknown;
    // A tool that adds may refuse what is there already, and one that changes needs it.
    for (const way of [0, 1, 2, 3]) {
      try {
        return await this.tryTool(tool, way);
      } catch (error) {
        if (!(error instanceof Lost)) throw error;
        lost ??= error;
      }
    }
    throw lost;
  }

  private async tryTool(tool: Tool, way: number) {
    const gateway = this.room();
    this.put(gateway, this.copies(3, (i) => ({ text: numbered(this.item.text, i + 1), ...(this.brief.oneADay ? { day: shiftDay(TODAY, i - 3) } : {}) })));
    const input = [() => named(tool, gateway.all(), numbered(this.item.text, 1)), () => toolInput(tool.inputSchema, gateway.all(), false), () => toolInput(tool.inputSchema, [], false), () => now(tool)][way]!();
    const reader = tool.annotations.readOnlyHint;
    await this.open(gateway, async (hand) => {
      const before = await hand.words();
      const { text, changes } = await this.callTool(gateway, tool, input);
      if (!text.trim()) throw new Wrong(`${tool.name} answered without any words.`);
      if (/\b(NaN|undefined|Invalid Date)\b/.test(text)) throw new Wrong(`${tool.name} answered: ${text.slice(0, 160)}`);
      if (reader) return;
      if (!changes.length) throw new Lost(`${tool.name} proposed no change for ${JSON.stringify(input).slice(0, 160)}. It said: ${text.slice(0, 160)}`);
      if (changes.some((c) => c.kind === 'delete') && (tool.annotations.destructiveHint === false || /^(add|create|new|log)_/.test(tool.name))) throw new Wrong(`${tool.name} deletes something, and its description does not say so.`);
      gateway.confirm(changes);
      await hand.settle();
      for (const until = Date.now() + 2000; Date.now() < until; await new Promise((done) => setTimeout(done, 60))) if (await hand.words() !== before) return;
      const later = await this.open(gateway, (again) => again.words());
      if (later === before) throw new Lost(`${tool.name} changed something that the first screen does not show.`);
      throw new Wrong(`${tool.name} changed something, but the open screen does not show it until the app is opened again.`);
    });
  }

  /** A question from the brief that needs a tool of the app's own, such as a total. */
  private async answers() {
    const { answer } = this.brief;
    if (!answer) throw new NotAsked();
    const tools = this.manifest.tools.filter((t) => t.annotations.readOnlyHint);
    if (!tools.length) throw new Wrong(`No tool can answer "${answer.question}".`);
    const gateway = this.gateway();
    this.put(gateway, this.copies(answer.days.length, (i) => ({ text: numbered(this.item.text, i + 1), day: answer.days[i]! })));
    const heard: string[] = [];
    let sure = false;
    // The likeliest first: its words are about the question. Others may answer it too.
    const about = (t: Tool) => Number(answer.about.test(`${t.name} ${t.title ?? ''} ${t.description}`));
    for (const tool of [...tools].sort((a, b) => about(b) - about(a))) {
      for (const input of [toolInput(tool.inputSchema, [], true), now(tool)]) {
        let said: string;
        try {
          const { text, result } = await this.callTool(gateway, tool, input);
          said = `${text} ${JSON.stringify(result.structuredContent ?? '')}`;
        } catch (error) {
          said = (error as Error).message;
        }
        if (answer.expect.test(said)) return;
        heard.push(`${tool.name} said "${said.trim().slice(0, 120)}"`);
        if (about(tool) && !tool.inputSchema.required?.length) sure = true;
      }
    }
    const why = `"${answer.question}" should be answered with ${answer.expect.source.replaceAll('\\b', '').replaceAll('[.,]', '.')}. ${[...new Set(heard)].slice(0, 3).join('. ')}`;
    throw sure ? new Wrong(why) : new Lost(why);
  }

  private async clean() {
    if (this.faults.size) throw new Wrong([...this.faults].slice(0, 3).join(' '));
  }

  /** Runs every check. The first shows how the app saves an item, so the others wait for it. */
  async run({ only, again = true, checkMs = CHECK_MS }: { only?: string[] | undefined; again?: boolean; /** The most one check may take. */ checkMs?: number } = {}): Promise<(Grade & { png?: Buffer })[]> {
    const { brief } = this;
    const first: [string, string, () => Promise<unknown>] = ['touch', brief.task, () => this.byTouch()];
    const middle: [string, string, () => Promise<unknown>][] = [
      ['kept', 'What was saved is still there after the app is opened again', () => this.kept()],
      ['empty', 'It opens with nothing saved', () => this.empty()],
      ['many', `It works with ${brief.many ?? 300} items`, () => this.many()],
      ['long', 'It copes with a long text', () => this.long()],
      ['zone', 'It saves the right day in other time zones', () => this.elsewhere()],
      ['next-day', 'It is right on the next day', () => this.nextDay()],
      ['overnight', 'It is right when it was left open overnight', () => this.overnight()],
      ['refused', 'It says so when something could not be saved', () => this.refused()],
      ['small', 'It can be used on a small screen with large text', () => this.small()],
      ['assistant', 'The open screen shows what the assistant adds, changes and deletes', () => this.assistant()],
      ['tools', "The app's own tools work, and the screen shows it", () => this.tools()],
      ['answer', brief.answer ? `The assistant can answer: ${brief.answer.question}` : 'A question', () => this.answers()],
      ...brief.own.map(({ id, says, run }): [string, string, () => Promise<unknown>] => [id, says, () => run(this)]),
    ];
    const last: typeof first = ['clean', 'No errors and no broken values at any time', () => this.clean()];
    const waiting = [first, ...middle.filter(([id]) => !only || only.includes(id))];
    /** A busy computer can make an app look broken, so what does not pass is tried once more with nothing beside it. */
    const alone = async (check: typeof first, before: Grade & { png?: Buffer } | undefined) => {
      if (!again || !before || before.verdict === 'passed') return before;
      const faults = new Set(this.faults);
      const second = await this.one(checkMs, check);
      if (second?.verdict !== 'passed') return second ?? before;
      this.faults.clear();
      for (const fault of faults) this.faults.add(fault);
      return { ...second, shaky: before.why ?? '' };
    };
    const grades: (Grade & { png?: Buffer } | undefined)[] = [await alone(first, await this.one(checkMs, waiting.shift()!))];
    const rest = [...waiting.entries()];
    await Promise.all(Array.from({ length: AT_ONCE }, async () => {
      for (let next = rest.shift(); next; next = rest.shift()) grades[next[0] + 1] = await this.one(checkMs, next[1]);
    }));
    for (const [i, check] of waiting.entries()) grades[i + 1] = await alone(check, grades[i + 1]);
    grades.push(await this.one(checkMs, last));
    return grades.filter((g) => g !== undefined);
  }

  private async one(checkMs: number, [id, says, work]: [string, string, () => Promise<unknown>]): Promise<Grade & { png?: Buffer } | undefined> {
    const check = { over: false, pages: new Set<AppPage>() };
    try {
      let timer: NodeJS.Timeout;
      const late = new Promise<never>((_, reject) => { timer = setTimeout(() => reject(new Lost(LATE)), checkMs); });
      await Promise.race([this.running.run(check, work), late]).finally(() => clearTimeout(timer));
      return { id, says, verdict: 'passed' };
    } catch (error) {
      if (error instanceof NotAsked) return undefined;
      const png = (error as { picture?: Buffer }).picture;
      const verdict = error instanceof Wrong || error instanceof Stuck ? 'failed' : 'unclear';
      return { id, says, verdict, why: error instanceof Stuck ? 'The app stopped answering.' : (error as Error).message.split('\n')[0]!.slice(0, 400) || firstLine(error), ...(png ? { png } : {}) };
    } finally {
      check.over = true;
      await Promise.all([...check.pages].map((page) => page.close()));
    }
  }
}

/** Three digits, so that no number is the beginning of another. */
export const numbered = (text: string, i: number) => `${text} ${String(i).padStart(3, '0')}`;

/** How many controls are tried when something has to be found. */
const TRIES = 12, DEEP_TRIES = 30;
const savedWords = (hand: Hand) => hand.gateway.all().flatMap((r) => Object.values(r.data)).filter((v): v is string => typeof v === 'string' && v.length > 3);

/** An input that names a saved item, as an assistant would after looking it up. */
function named(tool: Tool, saved: { id: string; data: JsonObject }[], text: string): JsonObject {
  const { properties = {} } = tool.inputSchema, free = (f: { type?: unknown; enum?: unknown; format?: unknown } | undefined) => f?.type === 'string' && !f.enum && !f.format;
  const lists = new Map<string, number>();
  return Object.fromEntries(Object.entries(toolInput(tool.inputSchema, saved, false)).map(([name, value]) => {
    // Nobody pays a debt to themselves, or gives something the name that it has.
    const choice = properties[name]!.enum, at = lists.get(String(choice)) ?? 0;
    lists.set(String(choice), at + 1);
    if (choice && at > 0) return [name, choice[at % choice.length]!];
    if (/^new/i.test(name) && free(properties[name])) return [name, 'Another name'];
    const field = properties[name]!, known = saved.some((r) => name in r.data) || /(^|_)id$|Id$/.test(name);
    if (/month|monat|mes\b/i.test(name) && free(field)) return [name, TODAY.slice(0, 7)];
    if (free(field) && !known) return [name, text];
    return [name, field.type === 'array' && free(field.items) && !known ? [text] : value];
  }));
}

/** An input that asks for today or this month, whatever the fields are called. */
function now(tool: Tool): JsonObject {
  return Object.fromEntries(Object.entries(toolInput(tool.inputSchema, [], false)).map(([name, value]) => {
    const field = tool.inputSchema.properties![name]!;
    if (field.type === 'string' && !field.format && !field.enum) return [name, /month|monat|mes/i.test(name) ? TODAY.slice(0, 7) : value];
    if (field.format === 'date') return [name, /from|start|since|begin/i.test(name) ? `${TODAY.slice(0, 7)}-01` : TODAY];
    if (/year/i.test(name)) return [name, 2026];
    return [name, /month/i.test(name) && field.type === 'integer' ? 7 : value];
  }));
}

/** Grades one app, and keeps a picture of everything that did not pass. */
export async function grade(brief: Brief, web: Web, manifest: Manifest, options: { browser?: AppBrowser; pictures?: string; only?: string[] | undefined; again?: boolean; /** Is given the app once it was tried, before the browser closes. */ after?: (grader: Grader) => Promise<void> } = {}): Promise<Grade[]> {
  const { pictures } = options, browser = options.browser ?? await AppBrowser.launch();
  try {
    const grader = new Grader(browser, brief, web, manifest), grades = await grader.run(options);
    await options.after?.(grader);
    if (pictures) {
      await mkdir(pictures, { recursive: true });
      for (const old of await readdir(pictures)) if (old.endsWith('.png')) await rm(join(pictures, old));
    }
    return await Promise.all(grades.map(async ({ png, ...rest }) => {
      if (!png || !pictures) return rest;
      await writeFile(join(pictures, `${rest.id}.png`), png);
      return { ...rest, picture: `${rest.id}.png` };
    }));
  } finally {
    if (!options.browser) await browser.close();
  }
}
