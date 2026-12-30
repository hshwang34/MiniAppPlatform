import type { AppPage, Look } from '../browser/browser.ts';
import { classesOf } from '../browser/draft.ts';
import { Inspector } from '../browser/layout.ts';
import { DESIGN, type Agreed } from './agreed.ts';
import { LEAP_DAY, place, PLACES, YEAR_END } from './places.ts';
import { readWithAll } from './tools.ts';
import type { Saved, Trial } from './trial.ts';

async function opens(trial: Trial, name: string, saved: Saved, look: Look): Promise<string[]> {
  const problems = await trial.screen(trial.gateway(saved, look), look, async ({ page }) => {
    const text = (await page.locator('#root').innerText()).trim();
    if (!text) return ['The screen is empty.'];
    return text.startsWith('Something went wrong. Close this app') ? ['The app crashed while drawing the screen.'] : [];
  });
  return problems.map((p) => `${name}: ${p}`);
}

export async function startProblems(trial: Trial) {
  return (
    await Promise.all([
      opens(trial, 'With nothing saved', {}, PLACES[0]!),
      opens(trial, `At ${place(PLACES[1]!)}`, trial.examples, PLACES[1]!),
      opens(trial, `At ${place(LEAP_DAY)}`, trial.examples, LEAP_DAY),
      opens(trial, `At ${place(YEAR_END)}`, trial.examples, YEAR_END),
    ])
  ).flat();
}

export async function dataProblems(trial: Trial, earlier: Saved | undefined) {
  if (!trial.manifest.dataTypes.length) return [];
  return (
    await Promise.all([
      opens(trial, 'With 400 items', trial.many(), PLACES[0]!),
      opens(trial, 'With items added by the assistant', trial.addedByAssistant(), PLACES[0]!),
      hearsChanges(trial),
      ...(earlier
        ? [opens(trial, 'With items from earlier versions', earlier, PLACES[0]!), readWithAll(trial, earlier)]
        : []),
    ])
  ).flat();
}

/** The assistant can change saved items while the app is open. */
async function hearsChanges(trial: Trial): Promise<string[]> {
  const gateway = trial.gateway(trial.examples, PLACES[0]!);
  return trial.screen(gateway, PLACES[0]!, async (page) => {
    const before = page.session.reads;
    if (!before) return [];
    gateway.changedElsewhere();
    await page.settle();
    return page.session.reads > before
      ? []
      : [
          'The screen keeps showing old data when the assistant changes something. Load it again with onRecordsChanged.',
        ];
  });
}

/** The same rules for every screen the checks reach. */
export async function inspect(app: AppPage): Promise<string[]> {
  const inspector = await Inspector.open(app.page);
  return [
    ...(await inspector.measure()),
    ...(await inspector.faint()).map((html) => `This text can hardly be read on what is behind it: ${html}`),
  ];
}

export async function layoutProblems(trial: Trial, looks: string[], agreed: Agreed | undefined) {
  if (looks.length) return looks;
  const first = (
    name: string,
    look: Partial<Look>,
    work: (app: AppPage) => Promise<string[]>,
    saved = trial.examples,
  ) => {
    const full = { ...PLACES[0]!, ...look };
    return trial
      .screen(trial.gateway(saved, full), full, work)
      .then((found) => found.map((p) => `First screen, ${name}: ${p}`));
  };
  const classes = agreed ? classesOf(agreed.css) : [];
  const plain = (dark: boolean) =>
    first(dark ? 'dark' : 'light', { dark }, async (app) => {
      await trial.shoot(app, `First screen, ${dark ? 'dark' : 'light'}`);
      const used =
        !agreed ||
        dark ||
        (await app.page
          .locator('#root [class]')
          .evaluateAll((all, names) => all.some((e) => [...e.classList].some((c) => names.includes(c))), classes));
      return [
        ...(used
          ? []
          : [
              `the agreed design is not used. Nothing on it has a class from ${DESIGN}. Build the screens from those classes, as in the draft.`,
            ]),
        ...(await inspect(app)),
      ];
    });
  const narrow = first('360 wide', { width: 360 }, async (app) => {
    await trial.shoot(app, 'First screen, 360 wide');
    return inspect(app);
  });
  // The examples are the agent's own. What people really save is nothing at first, then a lot.
  const others: [string, Saved][] = trial.manifest.dataTypes.length
    ? [
        ['with nothing saved', {}],
        ['with 400 items', trial.many()],
      ]
    : [];
  return (
    await Promise.all([
      plain(false),
      plain(true),
      narrow,
      ...others.map(([name, saved]) => first(name, {}, (app) => inspect(app), saved)),
    ])
  ).flat();
}
