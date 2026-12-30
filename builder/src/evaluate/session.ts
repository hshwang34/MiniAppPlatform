import { mkdir, writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import type { Browser, Frame, Page } from 'playwright';
import type { CodingAgent } from '../agent/types.ts';
import type { Ai } from '../ai/ai.ts';
import type { Budget } from '../ai/budget.ts';
import { startSimulator, type State } from '../simulator/simulator.ts';
import { lookBack, next, type Step, type Verdict } from './person.ts';
import type { Person } from './people.ts';
import { takePhoto } from './photos.ts';

const PHONE = { width: 412, height: 915 };
const MOST_STEPS = 32;

export interface Moment extends Omit<Step, 'number'> {
  picture: string;
  did: string;
}
export interface Session {
  person: string;
  /** `agreed`: they pressed the button that starts the build. We stop there, because a build costs much more. */
  outcome: 'agreed' | 'left' | 'ran out of patience' | 'broke';
  moments: Moment[];
  log: State['log'];
  versions: State['versions'];
  brief: State['brief'];
  /** File names. */
  pictures: { of: string; file: string }[];
  verdict?: Verdict;
  problem?: string;
}

/** Nothing can be built here. */
const noBuilds: CodingAgent = {
  name: 'none',
  async *run() {
    throw new Error('Builds are switched off in an evaluation.');
  },
};

/** What can be tapped now: in the page, and in the draft when it is in view. Numbers and names are all the person gets. */
async function choices(page: Page): Promise<{ name: string; tap: () => Promise<void> }[]> {
  const read = (where: Page | Frame, among: string) =>
    where.evaluate((selector) => {
      const found: { at: number; name: string }[] = [];
      document.querySelectorAll<HTMLElement>(selector).forEach((e, at) => {
        if (!e.checkVisibility({ visibilityProperty: true }) || (e as HTMLButtonElement).disabled) return;
        const name = (e.innerText || e.getAttribute('aria-label') || e.getAttribute('placeholder') || e.title || e.id)
          .trim()
          .replace(/\s+/g, ' ')
          .slice(0, 140);
        const group = e.closest('section,[aria-label]')?.querySelector('h3')?.textContent;
        found.push({ at, name: `${group ? `${group}: ` : ''}${name}${e.ariaPressed === 'true' ? ' (chosen)' : ''}` });
      });
      return found;
    }, among);
  const own = 'main button:not(#send), .tabs button';
  const list = (await read(page, own)).map(({ at, name }) => ({
    name,
    tap: async () => {
      const button = page.locator(own).nth(at);
      // A click during the scrolling can get lost, and a person waits for it to stop too.
      await button.scrollIntoViewIfNeeded({ timeout: 5000 });
      await page.waitForTimeout(300);
      await button.click({ timeout: 5000 });
    },
  }));
  const frame = (await page
    .locator('#phone iframe[data-shown]')
    .isVisible()
    .catch(() => false))
    ? await (await page.locator('#phone iframe[data-shown]').last().elementHandle())?.contentFrame()
    : undefined;
  if (frame) {
    const inside = '[data-go], input, summary';
    // The page shows the phone smaller than it is, and a click by position would miss.
    for (const { at, name } of await read(frame, inside))
      list.push({
        name: `In the draft: ${name}`,
        tap: () =>
          frame.evaluate(
            ([selector, i]) => {
              document.querySelectorAll<HTMLElement>(selector)[i]?.click();
            },
            [inside, at] as const,
          ),
      });
  }
  return list;
}

/** One person makes one app in the real page, on a screen as large as a phone. */
export async function play({
  ai,
  browser,
  person,
  folder,
  draftModel,
  personModel,
  budget,
  draftLimitUsd,
  watch = (same) => same,
}: {
  ai: Ai;
  browser: Browser;
  person: Person;
  folder: string;
  draftModel: string;
  personModel: string;
  budget: Budget;
  draftLimitUsd: number;
  /** Notes what each role asks the AI. */
  watch?: (ai: Ai, who: 'designer' | 'person') => Ai;
}): Promise<Session> {
  await mkdir(folder, { recursive: true });
  const simulator = await startSimulator({
    ai: watch(ai, 'designer'),
    agent: noBuilds,
    folder: join(folder, 'page'),
    draftModel,
    guard: null, // The people here are our own, and what they ask for is judged by the report.
    buildModel: draftModel,
    limitUsd: draftLimitUsd,
    port: 0,
    appPort: 0,
  });
  const personAi = watch(ai, 'person');
  const context = await browser.newContext({ viewport: PHONE, colorScheme: 'light', hasTouch: true });
  const session: Session = {
    person: person.id,
    outcome: 'broke',
    moments: [],
    log: [],
    versions: [],
    brief: [],
    pictures: [],
  };
  const state = async () =>
    (await (await fetch(`${simulator.url}/state`, { headers: { cookie: simulator.cookie } })).json()) as State;
  try {
    const page = await context.newPage();
    page.setDefaultTimeout(15_000);
    page.on('pageerror', (error) => {
      session.problem ??= `The page had an error: ${error.message}`;
    });
    const photo = person.photo
      ? {
          name: `${person.photo.name}.jpg`,
          mimeType: 'image/jpeg',
          buffer: await takePhoto(browser, person.photo.name),
        }
      : undefined;
    if (photo) await writeFile(join(folder, 'photo.jpg'), photo.buffer);
    const settle = async () => {
      await page.waitForTimeout(300);
      for (const end = Date.now() + 5 * 60_000; (await state()).drawing && Date.now() < end; )
        await page.waitForTimeout(250);
      await page.waitForTimeout(900); // Frames load and fonts arrive.
    };
    const say = async (text: string, withPhoto: boolean) => {
      const chat = page.locator('.tabs [data-tab=chat]');
      if (await chat.isVisible()) await chat.click();
      if (withPhoto && photo) {
        await page.locator('#photos').setInputFiles(photo);
        await page.locator('#added img').waitFor();
      }
      await page.locator('#message').fill(text);
      await page.locator('#send').click();
    };
    await page.goto(simulator.entry);
    await page.locator('#message').waitFor();
    await say(person.opening, !!person.photo?.first);
    await settle();
    const before = [`You wrote: "${person.opening}"${person.photo?.first ? ', with your photo' : ''}`];
    let sent = !!person.photo?.first;
    let messages = 1;
    while (session.moments.length < MOST_STEPS) {
      const screen = await page.screenshot();
      const picture = `${String(session.moments.length + 1).padStart(2, '0')}.png`;
      await writeFile(join(folder, picture), screen);
      const offer = page.locator('.offer').last();
      if ((await offer.isVisible().catch(() => false)) && !session.pictures.some((p) => p.of === 'offer')) {
        // Tall enough to show all of it at once.
        await page.setViewportSize({ ...PHONE, height: 2600 });
        await page.waitForTimeout(300);
        await offer.screenshot({ path: join(folder, 'offer.png') });
        await page.setViewportSize(PHONE);
        await page.waitForTimeout(300);
        session.pictures.push({ of: 'offer', file: 'offer.png' });
      }
      const can = await choices(page);
      const step = await next(personAi, budget, personModel, person, {
        screen,
        choices: can.map((c) => c.name),
        before,
        left: person.patience - messages,
      });
      const chosen = step.does === 'tap' ? can[(step.number ?? 0) - 1] : undefined;
      const did =
        step.does === 'tap'
          ? `Tapped "${chosen?.name ?? 'nothing'}"`
          : step.does === 'leave'
            ? 'Left'
            : `${step.does === 'photo' ? 'Sent the photo and wrote' : 'Wrote'}: "${step.text ?? ''}"`;
      const { number: _, ...rest } = step;
      session.moments.push({ ...rest, picture, did });
      before.push(`You thought: ${step.thinks} Then you: ${did}`);
      if (step.does === 'leave') {
        session.outcome = 'left';
        break;
      }
      if (step.does === 'tap') {
        if (!chosen) {
          before.push('Nothing happened, because there was no such number.');
          continue;
        }
        if (/^Build it$/.test(chosen.name.split(': ').at(-1)!)) {
          session.outcome = 'agreed';
          break;
        }
        await chosen.tap().catch(() => {
          before.push('Nothing happened when you tapped it.');
        });
      } else {
        const text = step.text?.trim() || (step.does === 'photo' ? 'like this' : '');
        if (!text) continue;
        await say(text, step.does === 'photo' && !sent);
        if (step.does === 'photo') sent = true;
      }
      await settle();
      messages = (await state()).log.filter((l) => l.who === 'you').length;
      if (messages > person.patience) {
        session.outcome = 'ran out of patience';
        break;
      }
    }
    if (session.outcome === 'broke') session.outcome = 'ran out of patience';
    const last = await page.screenshot();
    await writeFile(join(folder, 'last.png'), last);
    const end = await state();
    Object.assign(session, { log: end.log, versions: end.versions, brief: end.brief });
    // Each draft as large as on a phone: its first screen, and all screens of the last one, by day and by night.
    const plain = await context.newPage();
    const draw = async (id: string, screenId: string, of: string, dark = false) => {
      await plain.emulateMedia({ colorScheme: dark ? 'dark' : 'light' });
      await plain.goto('about:blank');
      await plain.goto(`${simulator.url}/draft/${id}#${screenId}`);
      await plain.waitForTimeout(250);
      const name = `${id}-${screenId}${dark ? '-night' : ''}.png`;
      await plain.screenshot({ path: join(folder, name) });
      session.pictures.push({ of, file: name });
    };
    const final = end.versions.find((v) => v.id === end.current);
    for (const v of end.versions) if (v !== final) await draw(v.id, v.screens[0]!.id, `${v.id}, first screen`);
    if (final) {
      for (const s of final.screens) await draw(final.id, s.id, `${final.id}, the final draft, screen "${s.title}"`);
      await draw(final.id, final.screens[0]!.id, `${final.id}, the final draft, by night`, true);
    }
    session.verdict = await lookBack(personAi, budget, personModel, person, last, before);
  } catch (error) {
    session.problem = error instanceof Error ? error.message : String(error);
    const end = await state().catch(() => undefined);
    if (end && !session.log.length) Object.assign(session, { log: end.log, versions: end.versions, brief: end.brief });
  } finally {
    await context.close();
    await simulator.close();
  }
  return session;
}
