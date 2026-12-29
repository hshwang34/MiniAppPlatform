import { CATALOG, isOutside, operationKey, SHORT, standIn } from '../catalog.ts';
import type { FakeGateway } from '../gateway/fake.ts';
import { NOTIFICATIONS, type Call, type Conditions } from '../gateway/outside.ts';
import type { JsonObject, Manifest } from '../manifest.ts';
import type { AppPage } from './browser.ts';
import type { Scenario, Step } from './scenario.ts';

/**
 * The checks of an app that uses something outside its saved items, whatever its scenarios say. The scenarios only
 * show the way to the screen where each thing is used. The same way is then taken with everything that can go wrong.
 * What a screen says is compared with what it says when all is well, so this works in every language.
 */
export interface Reached {
  scenario: Scenario;
  /** By what was used, such as "weather.forecast": after how many steps of the scenario it was. 0 is when the app opens. */
  at: Map<string, number>;
  texts: string[];
}
export interface Room {
  manifest: Manifest;
  /** The saved texts that a scenario starts with, in small letters. `own`: without copies of what a service said. */
  savedWords(scenario: Scenario, own?: boolean): string[];
  usual(scenario: Scenario): Conditions;
  open<T>(scenario: Scenario, conditions: Conditions, work: (app: AppPage, gateway: FakeGateway) => Promise<T>): Promise<{ result?: T; problems: string[] }>;
  step(app: AppPage, gateway: FakeGateway, step: Step): Promise<string | undefined>;
  textOf(app: AppPage): Promise<string>;
  inspect(app: AppPage): Promise<string[]>;
}

const MOST_WAYS = 4;
/** An app that asks for the same thing this often, and is refused each time, does so in a loop. */
const LOOP = 4;
const PATIENCE_MS = 1000;
const ROUNDS = 6, ROUND_MS = 10_000;
/** How many buttons are tapped to find the one that tries again. */
const MOST_BUTTONS = 12;
const LEFTOVERS = new Set(['nan', 'undefined', 'null', 'object', 'infinity']);

interface Way { scenario: Scenario; until: number; whats: string[] }
interface Seen { text: string; buttons: string[]; before: string; calls: Call[]; blocked: boolean; emptied: boolean; looks: string[]; again: boolean; times: string[] }

const words = (text: string) => new Set((text.match(/\p{L}{2,}/gu) ?? []).filter((w) => !LEFTOVERS.has(w)));
const flat = (text: string) => text.toLowerCase().replace(/\s+/g, ' ');

export const usesOutside = (manifest: Manifest, reached: Reached[]) => manifest.access.some(isOutside) || reached.some((r) => r.at.has(NOTIFICATIONS));

export async function accessChecks(room: Room, reached: Reached[]): Promise<string[]> {
  const asked = room.manifest.access.filter(isOutside).flatMap((a) => (a.capability === 'web' ? ['web'] : a.operations.map((o) => operationKey(a.name, o))));
  const missing = asked.filter((what) => !reached.some((r) => r.at.has(what)));
  if (missing.length) {
    return [`app.json asks for ${missing.join(', ')}, and no scenario reaches a screen that gets an answer from it. Take it out of app.json if the app doesn't need it. Otherwise add a scenario where it is used and allowed.`];
  }
  const ways: Way[] = [];
  for (const what of [...asked, NOTIFICATIONS]) {
    if (ways.some((w) => w.whats.includes(what))) continue;
    // With examples if there is such a scenario, because then there are saved items to look for, and the shortest way.
    const [best] = reached.filter((r) => r.at.has(what)).sort((a, b) => Number(b.scenario.data === 'examples') - Number(a.scenario.data === 'examples') || a.at.get(what)! - b.at.get(what)!);
    if (!best) continue;
    const until = best.at.get(what)!;
    ways.push({ scenario: best.scenario, until, whats: [...best.at].filter(([name, at]) => at <= until && !ways.some((w) => w.whats.includes(name))).map(([name]) => name) });
  }
  const problems: string[] = [];
  for (const way of ways.slice(0, MOST_WAYS)) {
    problems.push(...await alongTheWay(room, way, reached));
    if (problems.length) break;
  }
  return problems;
}

/** Takes the steps of a scenario up to where something is used. A step that can't be taken ends the way there. */
async function walk(room: Room, app: AppPage, gateway: FakeGateway, { scenario, until }: Way): Promise<Pick<Seen, 'before' | 'blocked' | 'emptied'>> {
  // The conditions answer every question beforehand, and what is expected holds only when all is well.
  const steps = scenario.steps.slice(0, until).filter((s) => !['answerAccess', 'expectText', 'expectNoText', 'expectCount', 'expectNotification'].includes(s.do));
  const typed = steps.filter((s): s is Extract<Step, { do: 'type' }> => s.do === 'type' && !!s.text.trim());
  let before = '', asked = 0;
  for (const [i, step] of steps.entries()) {
    if (i === steps.length - 1) before = await room.textOf(app);
    asked = gateway.outside.calls.length;
    if (await room.step(app, gateway, step)) return { before, blocked: true, emptied: false };
  }
  await app.settle();
  // An app may wait until somebody stops typing before it asks.
  if (gateway.outside.calls.length === asked) {
    await app.page.clock.fastForward(PATIENCE_MS);
    await app.settle();
  }
  const values = await Promise.all(typed.map((s) => app.page.getByLabel(s.label, { exact: true }).first().inputValue({ timeout: 1000 }).catch(() => undefined)));
  return { before, blocked: false, emptied: values.length > 0 && values.every((v) => v === '') };
}

const buttonNames = (app: AppPage) => app.page.getByRole('button').filter({ visible: true })
  .evaluateAll((all) => all.map((b) => (b.getAttribute('aria-label') ?? b.textContent ?? '').trim()));

/**
 * Everything works again. Whether a tap on some button of the screen asks once more. The buttons that are not there
 * when all is well come first, because another one can open another screen.
 */
async function asksAgain(app: AppPage, gateway: FakeGateway, usual: string[]): Promise<boolean> {
  const { outside } = gateway, asked = () => outside.calls.filter((c) => c.what !== NOTIFICATIONS).length;
  const mark = asked();
  outside.change({ standIns: {} });
  const buttons = app.page.getByRole('button').filter({ visible: true });
  const names = await buttonNames(app);
  for (const i of names.flatMap((name, at) => (usual.includes(name) ? [] : [at])).slice(0, MOST_BUTTONS)) {
    if ((await buttonNames(app))[i] !== names[i]) break;
    await buttons.nth(i).tap({ timeout: 1000 }).catch(() => {});
    await app.settle();
    if (asked() === mark) {
      await app.page.clock.fastForward(PATIENCE_MS);
      await app.settle();
    }
    if (asked() > mark) return true;
  }
  for (let i = 0; i < Math.min(await buttons.count(), MOST_BUTTONS); i++) {
    await buttons.nth(i).tap({ timeout: 1000 }).catch(() => {});
    await app.settle();
    if (asked() > mark) return true;
  }
  return false;
}

async function alongTheWay(room: Room, way: Way, reached: Reached[]): Promise<string[]> {
  const { manifest } = room, { scenario, whats } = way;
  const usual = room.usual(scenario);
  const names = manifest.access.filter(isOutside).map((a) => (a.capability === 'web' ? 'web' : a.name));
  const all = (value: 'allowed' | 'off') => Object.fromEntries(names.map((name) => [name, value]));
  const every = (name: string): Conditions => ({ ...usual, grants: all('allowed'), standIns: Object.fromEntries(names.map((n) => [n, name])) });
  const well: Conditions = { ...usual, grants: all('allowed'), standIns: {} };

  const go = async (conditions: Conditions, options: { patient?: boolean; again?: string[]; inspect?: boolean } = {}) => {
    const { result, problems } = await room.open(scenario, conditions, async (app, gateway): Promise<Seen> => {
      const walked = await walk(room, app, gateway, way);
      const text = await room.textOf(app);
      const buttons = await buttonNames(app);
      const looks = options.inspect ? await room.inspect(app) : [];
      if (options.patient) {
        for (let i = 0; i < ROUNDS; i++) {
          await app.page.clock.fastForward(ROUND_MS);
          await app.settle();
        }
      }
      const calls = [...gateway.outside.calls];
      const times = gateway.outside.notifications.map((n) => n.nextAt.slice(11));
      return { ...walked, text, buttons, looks, calls, times, again: !options.again || await asksAgain(app, gateway, options.again) };
    });
    return { ...(result ? { seen: result } : {}), problems };
  };

  const [fine, waiting, empty] = await Promise.all([go(well), go({ ...usual, grants: {}, standIns: {} }), go(every('empty'))]);
  if (!fine.seen || fine.seen.blocked) return [];
  const ok = fine.seen;
  const usualWords = words([ok.text, ok.before, waiting.seen?.text ?? '', empty.seen?.text ?? ''].join('\n'));
  const saved = room.savedWords(scenario).filter((w) => ok.text.includes(w));
  const own = (text: string) => [...words(text)].filter((w) => !usualWords.has(w));
  const problems: string[] = [];

  const judge = ({ seen, problems: broken }: Awaited<ReturnType<typeof go>>, when: string, mustSpeak: boolean | 'if refused' = false, advice = '', kept = saved) => {
    const say = (text: string) => void problems.push(`When ${when}, ${text} Seen on the way of "${scenario.name}".`);
    if (broken.length) say(`the app breaks: ${broken[0]}`);
    if (!seen) return;
    const refused = seen.calls.filter((c) => c.refused);
    if (!seen.text.trim()) return say('the screen is empty.');
    if (mustSpeak === true || (mustSpeak && refused.length)) {
      if (!own(seen.text).length) {
        say(`the screen says nothing about it${seen.text === empty.seen?.text ? ', and looks as if there were simply nothing to show' : seen.text === waiting.seen?.text ? ', and looks as if it were still loading' : ''}. ${advice}`);
      }
      if (seen.emptied && !ok.emptied) say('what the person typed is gone. Keep it.');
    }
    if (kept.length && !seen.blocked && !kept.some((w) => seen.text.includes(w))) say('the saved items are gone from the screen. They are there without any access, so keep showing them.');
    const loop = [...Map.groupBy(refused, (c) => c.asked).values()].find((calls) => calls.length >= LOOP);
    if (loop) say(`the app asked for ${loop[0]!.what} ${loop.length} times in a minute, and nobody tapped anything. Ask once, say what is wrong, and ask again only when the person taps for it.`);
    if (!seen.again && refused.length) say('there is no way to try again. It often passes in seconds, so offer a button that asks once more.');
    if (seen.looks.length) say(`the screen doesn't look right: ${seen.looks[0]}`);
  };

  if (whats.some((w) => w !== NOTIFICATIONS)) {
    judge(waiting, 'nothing has been answered yet');
    judge(empty, 'there is no data yet');

    // Each kind of failure that something on this way can have, as its stand-in tells it.
    const fails = (name: string) => whats.some((what) => {
      if (what === NOTIFICATIONS) return false;
      const [block, operation] = what.split('.') as [string, string];
      return what === 'web' ? ['offline', 'limited', 'failed'].includes(name) : 'refusal' in standIn(block, operation, name, '2026-07-15');
    });
    const failures = ([['offline', 'there is no internet'], ['limited', 'a limit is reached'], ['failed', 'a service fails'], ['unsupported', "the phone doesn't have what the app uses"]] as const).filter(([name]) => fails(name));
    const refused = await go({ ...usual, grants: all('off'), standIns: {} }, { patient: true, inspect: true });
    const failed = await Promise.all(failures.map(([name]) => go(every(name), { patient: true, ...(name === 'offline' ? { again: ok.buttons } : {}) })));
    judge(refused, 'the person says no', true, 'Say that it is turned off, and that it can be turned on under Access for this app. Keep the rest of the app working.');
    failed.forEach((run, i) => judge(run, failures[i]![1], 'if refused', 'Say in words what is wrong, and offer a button to try again.'));
    const offline = failed[failures.findIndex(([name]) => name === 'offline')]?.seen;
    if (offline && refused.seen && own(offline.text).length && own(offline.text).sort().join() === own(refused.seen.text).sort().join()) {
      problems.push('When there is no internet, the screen says the same as when the person says no. Those need different answers: trying again later, or turning it on. Read `reason` of the PlatformError.');
    }

    const looksBack = manifest.access.flatMap((a) => {
      const block = a.capability === 'block' ? CATALOG.find((b) => b.name === a.name) : undefined;
      return a.capability === 'block' && block?.maxDays ? [{ block, operations: a.operations }] : [];
    });
    if (looksBack.length) judge(await go(every(SHORT)), 'there are fewer days than the app asked for');
    // The person can leave out some of what a block offers.
    const partly = looksBack.filter((b) => b.operations.length > 1).flatMap(({ block, operations: [first, ...rest] }) => [[[first!], rest], [rest, [first!]]].map(([left, others]) =>
      ({ name: block.name, left: left!, others: others!, title: block.operations.filter((o) => left!.includes(o.name)).map((o) => o.title).join(' and ') })));
    const parts = await Promise.all(partly.map(({ name, left }) => go({ ...well, grants: { ...all('allowed'), [name]: { state: 'allowed', operations: left } } })));
    parts.forEach((run, i) => {
      const { name, left, others, title } = partly[i]!;
      const used = (list: string[]) => list.some((o) => whats.includes(operationKey(name, o)));
      if (used(others)) judge(run, `only ${title} is allowed`, true, 'Show what is allowed, and say what is turned off.');
      if (used(left) && run.seen && run.seen.text === refused.seen?.text) problems.push(`When only ${title} is allowed, the screen is the same as with nothing allowed. Ask for each operation on its own, and show what comes back.`);
    });

    // It is an answer like any other, so it may take the place of the last one.
    const theirs = new Set(room.savedWords(scenario, true));
    judge(await go(every('hostile'), { inspect: true }), 'a service sends strange text', false, '', saved.filter((w) => theirs.has(w)));
    problems.push(...credits(ok, waiting.seen, refused.seen, whats, reached), ...await old(room, way, well, names));
  }

  if (whats.includes(NOTIFICATIONS)) {
    const [off, phone] = await Promise.all([go({ ...well, notifications: 'off' }), go({ ...well, notifications: 'phone_off' })]);
    judge(off, 'notifications are turned off for this app', true, 'Say that nothing will come, and that notifications can be turned on under Access for this app.');
    judge(phone, "notifications are turned off in the phone's settings", true, 'Show the message of the PlatformError.');
    const exact = ok.times.map((time) => promisesMinute(ok.text, time)).find(Boolean);
    if (exact) problems.push(`The screen promises an exact time: "${exact}". A notification comes around its time, and up to an hour late on a sleeping phone. Say "around" before the time.`);
  }
  return problems;
}

/** Only in English. In other languages the instructions are the only guard. */
export function promisesMinute(text: string, time: string): string | undefined {
  const [hour, minute] = time.split(':').map(Number) as [number, number];
  const minutes = String(minute).padStart(2, '0');
  return new RegExp(`\\b(?:at|exactly|precisely) (?:exactly |precisely )?0?(?:${hour}|${hour % 12 || 12})(?:[:.]${minutes}${minute ? '' : '|(?![:.]?\\d)'})(?: ?[ap]\\.?m\\b)?`, 'i').exec(text)?.[0];
}

/** Data of a service is shown with the line its license asks for. The platform itself shows the link. */
function credits(ok: Seen, waiting: Seen | undefined, refused: Seen | undefined, whats: string[], reached: Reached[]): string[] {
  const parts = (text: string) => text.match(/[\p{L}\p{N}]+/gu) ?? [];
  // Something is on this screen that isn't there without an answer.
  const known = new Set([waiting, refused].flatMap((s) => (s ? parts(s.text) : [])));
  const shown = parts(ok.text).some((w) => !known.has(w));
  return CATALOG.filter((b) => b.credit && whats.some((w) => w.startsWith(`${b.name}.`))).flatMap((block) => {
    const has = (text: string) => flat(text).includes(flat(block.credit!));
    if (has(ok.text) || (!shown && reached.some((r) => r.texts.some(has)))) return [];
    return [`Data of ${block.title} is shown without its credit. Show "${block.credit}" as plain text on the same screen: \`credits.${block.name}\` from src/kit/blocks holds it.`];
  });
}

/** An older answer, which the platform gives when there is no internet, is shown with its age. */
async function old(room: Room, way: Way, well: Conditions, names: string[]): Promise<string[]> {
  const kept = CATALOG.flatMap((b) => b.operations.filter((o) => o.freshFor && o.usableFor && way.whats.includes(operationKey(b.name, o.name))));
  if (!kept.length) return [];
  const freshFor = Math.max(...kept.map((o) => o.freshFor!)), usableFor = Math.min(...kept.map((o) => o.usableFor!));
  const seconds = freshFor + Math.min(3600, Math.max(60, (usableFor - freshFor) / 2));
  const { result, problems } = await room.open(way.scenario, well, async (app, gateway) => {
    const first = await walk(room, app, gateway, way);
    const fresh = await room.textOf(app);
    const { outside } = gateway, mark = outside.calls.length;
    outside.wait(seconds);
    outside.change({ standIns: Object.fromEntries(names.map((n) => [n, 'offline'])) });
    await app.page.clock.fastForward(seconds * 1000);
    await app.load();
    const again = await walk(room, app, gateway, way);
    const answer = outside.calls.slice(mark).find((c) => c.answered?.stale === true)?.answered;
    if (first.blocked || again.blocked || !answer) return undefined;
    const at = await app.page.evaluate((ms) => [new Date(ms).getHours(), new Date(ms).getMinutes()] as [number, number], answer.fetchedAt as number);
    return { fresh, text: await room.textOf(app), at };
  });
  if (problems.length) return [`When an older answer comes because there is no internet, the app breaks: ${problems[0]}`];
  if (!result) return [];
  const [hour, minute] = result.at;
  const time = new RegExp(`(?<!\\d)0?(?:${hour}|${hour % 12 || 12})[:.]${String(minute).padStart(2, '0')}(?!\\d)`);
  return result.text !== result.fresh || time.test(result.text) ? []
    : [`When an older answer comes because there is no internet, the screen looks as if it were new. If \`stale\` is true, say how old it is, from \`fetchedAt\`. Seen on the way of "${way.scenario.name}".`];
}

/** All saved texts of some length, as they may be found on a screen. */
export const savedTexts = (saved: Record<string, JsonObject[]>) => Object.values(saved).flat().flatMap((item) => Object.values(item))
  .filter((v): v is string => typeof v === 'string' && v.trim().length > 2 && !/^\d{4}-\d{2}-\d{2}/.test(v)).map((v) => v.toLowerCase().slice(0, 20));
