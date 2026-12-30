import { CATALOG, isOutside, operationKey, standIn } from '../app/catalog.ts';
import type { FakeGateway } from '../gateway/fake.ts';
import { NOTIFICATIONS, type Call, type Conditions } from '../gateway/outside.ts';
import type { JsonObject, Manifest } from '../app/manifest.ts';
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
  /** The saved texts that a scenario starts with, in small letters. */
  savedWords(scenario: Scenario): string[];
  usual(scenario: Scenario): Conditions;
  open<T>(
    scenario: Scenario,
    conditions: Conditions,
    work: (app: AppPage, gateway: FakeGateway) => Promise<T>,
  ): Promise<{ result?: T; problems: string[] }>;
  step(app: AppPage, gateway: FakeGateway, step: Step): Promise<string | undefined>;
  textOf(app: AppPage): Promise<string>;
}

const MOST_WAYS = 4;
/** An app that asks for the same thing this often, and is refused each time, does so in a loop. */
const LOOP = 4;
const PATIENCE_MS = 1000;
const ROUNDS = 6,
  ROUND_MS = 10_000;
const LEFTOVERS = new Set(['nan', 'undefined', 'null', 'object', 'infinity']);

interface Way {
  scenario: Scenario;
  until: number;
  whats: string[];
}
interface Seen {
  text: string;
  before: string;
  calls: Call[];
  blocked: boolean;
  emptied: boolean;
}

const words = (text: string) => new Set((text.match(/\p{L}{2,}/gu) ?? []).filter((w) => !LEFTOVERS.has(w)));
const flat = (text: string) => text.toLowerCase().replace(/\s+/g, ' ');

export const usesOutside = (manifest: Manifest, reached: Reached[]) =>
  manifest.access.some(isOutside) || reached.some((r) => r.at.has(NOTIFICATIONS));

export async function accessChecks(room: Room, reached: Reached[]): Promise<string[]> {
  const asked = room.manifest.access
    .filter(isOutside)
    .flatMap((a) => (a.capability === 'web' ? ['web'] : a.operations.map((o) => operationKey(a.name, o))));
  const missing = asked.filter((what) => !reached.some((r) => r.at.has(what)));
  if (missing.length) {
    return [
      `app.json asks for ${missing.join(', ')}, and no scenario reaches a screen that gets an answer from it. Take it out of app.json if the app doesn't need it. Otherwise add a scenario where it is used and allowed.`,
    ];
  }
  const ways: Way[] = [];
  for (const what of [...asked, NOTIFICATIONS]) {
    if (ways.some((w) => w.whats.includes(what))) continue;
    // With examples if there is such a scenario, because then there are saved items to look for, and the shortest way.
    const [best] = reached
      .filter((r) => r.at.has(what))
      .sort(
        (a, b) =>
          Number(b.scenario.data === 'examples') - Number(a.scenario.data === 'examples') ||
          a.at.get(what)! - b.at.get(what)!,
      );
    if (!best) continue;
    const until = best.at.get(what)!;
    ways.push({
      scenario: best.scenario,
      until,
      whats: [...best.at]
        .filter(([name, at]) => at <= until && !ways.some((w) => w.whats.includes(name)))
        .map(([name]) => name),
    });
  }
  const problems: string[] = [];
  for (const way of ways.slice(0, MOST_WAYS)) {
    problems.push(...(await alongTheWay(room, way, reached)));
    if (problems.length) break;
  }
  return problems;
}

/** Takes the steps of a scenario up to where something is used. A step that can't be taken ends the way there. */
async function walk(
  room: Room,
  app: AppPage,
  gateway: FakeGateway,
  { scenario, until }: Way,
): Promise<Pick<Seen, 'before' | 'blocked' | 'emptied'>> {
  // The conditions answer every question beforehand, and what is expected holds only when all is well.
  const steps = scenario.steps
    .slice(0, until)
    .filter((s) => !['answerAccess', 'expectText', 'expectNoText', 'expectCount', 'expectNotification'].includes(s.do));
  const typed = steps.filter((s): s is Extract<Step, { do: 'type' }> => s.do === 'type' && !!s.text.trim());
  let before = '',
    asked = 0;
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
  const values = await Promise.all(
    typed.map((s) =>
      app.page
        .getByLabel(s.label, { exact: true })
        .first()
        .inputValue({ timeout: 1000 })
        .catch(() => undefined),
    ),
  );
  return { before, blocked: false, emptied: values.length > 0 && values.every((v) => v === '') };
}

async function alongTheWay(room: Room, way: Way, reached: Reached[]): Promise<string[]> {
  const { manifest } = room,
    { scenario, whats } = way;
  const usual = room.usual(scenario);
  const names = manifest.access.filter(isOutside).map((a) => (a.capability === 'web' ? 'web' : a.name));
  const all = (value: 'allowed' | 'off') => Object.fromEntries(names.map((name) => [name, value]));
  const every = (name: string): Conditions => ({
    ...usual,
    grants: all('allowed'),
    standIns: Object.fromEntries(names.map((n) => [n, name])),
  });
  const well: Conditions = { ...usual, grants: all('allowed'), standIns: {} };

  const go = async (conditions: Conditions, options: { patient?: boolean } = {}) => {
    const { result, problems } = await room.open(scenario, conditions, async (app, gateway): Promise<Seen> => {
      const walked = await walk(room, app, gateway, way);
      const text = await room.textOf(app);
      if (options.patient) {
        for (let i = 0; i < ROUNDS; i++) {
          await app.page.clock.fastForward(ROUND_MS);
          await app.settle();
        }
      }
      return { ...walked, text, calls: [...gateway.outside.calls] };
    });
    return { ...(result ? { seen: result } : {}), problems };
  };

  const [fine, waiting, empty] = await Promise.all([
    go(well),
    go({ ...usual, grants: {}, standIns: {} }),
    go(every('empty')),
  ]);
  if (!fine.seen || fine.seen.blocked) return [];
  const ok = fine.seen;
  const usualWords = words([ok.text, ok.before, waiting.seen?.text ?? '', empty.seen?.text ?? ''].join('\n'));
  const saved = room.savedWords(scenario).filter((w) => ok.text.includes(w));
  const own = (text: string) => [...words(text)].filter((w) => !usualWords.has(w));
  const problems: string[] = [];

  const judge = (
    { seen, problems: broken }: Awaited<ReturnType<typeof go>>,
    when: string,
    mustSpeak: boolean | 'if refused' = false,
    advice = '',
    keeps = true,
  ) => {
    const say = (text: string) => void problems.push(`When ${when}, ${text} Seen on the way of "${scenario.name}".`);
    if (broken.length) say(`the app breaks: ${broken[0]}`);
    if (!seen) return;
    const refused = seen.calls.filter((c) => c.refused);
    if (!seen.text.trim()) return say('the screen is empty.');
    if (mustSpeak === true || (mustSpeak && refused.length)) {
      if (!own(seen.text).length) {
        say(
          `the screen says nothing about it${seen.text === empty.seen?.text ? ', and looks as if there were simply nothing to show' : seen.text === waiting.seen?.text ? ', and looks as if it were still loading' : ''}. ${advice}`,
        );
      }
      if (seen.emptied && !ok.emptied) say('what the person typed is gone. Keep it.');
    }
    if (keeps && saved.length && !seen.blocked && !saved.some((w) => seen.text.includes(w)))
      say('the saved items are gone from the screen. They are there without any access, so keep showing them.');
    const loop = [...Map.groupBy(refused, (c) => c.asked).values()].find((calls) => calls.length >= LOOP);
    if (loop)
      say(
        `the app asked for ${loop[0]!.what} ${loop.length} times in a minute, and nobody tapped anything. Ask once, say what is wrong, and ask again only when the person taps for it.`,
      );
  };

  if (whats.some((w) => w !== NOTIFICATIONS)) {
    judge(waiting, 'nothing has been answered yet');
    judge(empty, 'there is no data yet');

    // Each kind of failure that something on this way can have, as its stand-in tells it.
    const fails = (name: string) =>
      whats.some((what) => {
        if (what === NOTIFICATIONS) return false;
        const [block, operation] = what.split('.') as [string, string];
        return what === 'web'
          ? ['offline', 'failed'].includes(name)
          : 'refusal' in standIn(block, operation, name, '2026-07-15');
      });
    const failures = (
      [
        ['offline', 'there is no internet'],
        ['failed', 'a service fails'],
      ] as const
    ).filter(([name]) => fails(name));
    const refused = await go({ ...usual, grants: all('off'), standIns: {} }, { patient: true });
    const failed = await Promise.all(failures.map(([name]) => go(every(name), { patient: true })));
    judge(
      refused,
      'the person says no',
      true,
      'Say that it is turned off, and that it can be turned on under Access for this app. Keep the rest of the app working.',
    );
    failed.forEach((run, i) =>
      judge(run, failures[i]![1], 'if refused', 'Say in words what is wrong, and offer a button to try again.'),
    );
    judge(await go(every('hostile')), 'a service sends strange text', false, '', false);
    problems.push(...credits(ok, waiting.seen, refused.seen, whats, reached));
  }

  if (whats.includes(NOTIFICATIONS)) {
    judge(
      await go({ ...well, notifications: 'off' }),
      'notifications are turned off for this app',
      true,
      'Say that nothing will come, and that notifications can be turned on under Access for this app.',
    );
  }
  return problems;
}

/** Data of a service is shown with the line its license asks for. The platform itself shows the link. */
function credits(
  ok: Seen,
  waiting: Seen | undefined,
  refused: Seen | undefined,
  whats: string[],
  reached: Reached[],
): string[] {
  const parts = (text: string) => text.match(/[\p{L}\p{N}]+/gu) ?? [];
  // Something is on this screen that isn't there without an answer.
  const known = new Set([waiting, refused].flatMap((s) => (s ? parts(s.text) : [])));
  const shown = parts(ok.text).some((w) => !known.has(w));
  return CATALOG.filter((b) => b.credit && whats.some((w) => w.startsWith(`${b.name}.`))).flatMap((block) => {
    const has = (text: string) => flat(text).includes(flat(block.credit!));
    if (has(ok.text) || (!shown && reached.some((r) => r.texts.some(has)))) return [];
    return [
      `Data of ${block.title} is shown without its credit. Show "${block.credit}" as plain text on the same screen: \`credits.${block.name}\` from src/kit/blocks holds it.`,
    ];
  });
}

/** All saved texts of some length, as they may be found on a screen. */
export const savedTexts = (saved: Record<string, JsonObject[]>) =>
  Object.values(saved)
    .flat()
    .flatMap((item) => Object.values(item))
    .filter((v): v is string => typeof v === 'string' && v.trim().length > 2 && !/^\d{4}-\d{2}-\d{2}/.test(v))
    .map((v) => v.toLowerCase().slice(0, 20));
