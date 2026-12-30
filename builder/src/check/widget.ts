import { WIDGET_PAGE } from '../app/bundle.ts';
import { WIDGET } from '../app/source.ts';
import type { Look } from '../browser/browser.ts';
import { Inspector, type WidgetLook } from '../browser/layout.ts';
import { PLACES } from './places.ts';
import type { Saved, Trial } from './trial.ts';

/** The boxes a widget is drawn in on Home, in CSS pixels. */
export const WIDGET_SIZES = { small: { width: 170, height: 136 }, wide: { width: 360, height: 176 } } as const;
type WidgetSize = keyof typeof WIDGET_SIZES;
/** The small widget on the phone's own home screen, where two cells by two are higher than they are wide. */
const TALL = { width: 170, height: 200 };
type WidgetBox = WidgetSize | 'tall';
/** How long a widget has to say that it is drawn. */
const WIDGET_MS = 4000;
/** A picture with less than this part of it in another tone than the rest shows nothing. */
const BLANK = 0.004;

/**
 * The widget for Home is a page of its own. It is opened as the phone opens it: with a session that can only read
 * the saved items, in the box of a tile, once for each size, and small also in the higher box of the phone's home screen. See template/WIDGET.md, "Checked on every build".
 */
export async function drawnWidgetProblems(trial: Trial, keepsAll: boolean): Promise<string[]> {
  const sets: [string, Saved][] = trial.manifest.dataTypes.length
    ? [
        ['with the examples', trial.examples],
        ['with nothing saved', {}],
        ['with 400 items', trial.many()],
      ]
    : [['with nothing saved', {}]];
  const sizes: WidgetBox[] = ['small', 'wide', 'tall'];
  const found: string[] = [];
  for (const [i, [name, saved]] of sets.entries()) {
    // The same mistake shows at both sizes and by day and by night. It is said once, with the first place it was seen.
    const said = new Map<string, string>();
    const modes = i < 2 ? [false, true] : [false];
    const drawn = await Promise.all(
      sizes.flatMap((size) =>
        (size === 'tall' ? [false] : modes).map(async (dark) => ({
          size,
          dark,
          ...(await drawWidget(trial, size, saved, dark, keepsAll || (i === 0 && !dark))),
        })),
      ),
    );
    for (const size of sizes)
      for (const { png, dark } of drawn.filter((d) => d.size === size))
        if (png)
          trial.shots.push({ name: `Widget, ${size}${keepsAll ? `, ${name}${dark ? ', dark' : ''}` : ''}`, png });
    for (const { size, dark, problems } of drawn)
      for (const problem of problems)
        if (!said.has(problem)) said.set(problem, `Widget, ${size}, ${name}${dark ? ', dark' : ''}`);
    found.push(...[...said].map(([problem, where]) => `${where}: ${problem}`));
    if (found.length) return found;
    if (i < 2) {
      // Each button once, in whichever of the three boxes it is found first.
      const tried = new Set<string>();
      for (const { size, dark, buttons, look } of drawn)
        for (const { name: button, label } of buttons ?? []) {
          if (dark || tried.has(button)) continue;
          tried.add(button);
          const wrong = await pressWidget(trial, size, saved, button, look?.drawn);
          if (wrong) return [`Widget, ${size}, ${name}: ${wrong.replace('%', `The button ${JSON.stringify(label)}`)}`];
        }
    }
  }
  return found;
}

/** Opens the widget once and reads it. `keep` hands back its picture, for the agent to look at. */
async function drawWidget(
  trial: Trial,
  box: WidgetBox,
  saved: Saved,
  dark: boolean,
  keep: boolean,
): Promise<{ problems: string[]; look?: WidgetLook; png?: Uint8Array; buttons?: { name: string; label: string }[] }> {
  const size: WidgetSize = box === 'tall' ? 'small' : box;
  const look: Look = { ...PLACES[0]!, ...(box === 'tall' ? TALL : WIDGET_SIZES[box]), dark, scale: 2 };
  const session = trial.gateway(saved, look).openWidget();
  const app = await trial.browser.open(trial.web, session, look, `${WIDGET_PAGE}?size=${size}`);
  try {
    const drawn = app.problems.length ? undefined : await session.whenDrawn(WIDGET_MS);
    if (drawn) await app.settle();
    const png = keep ? await app.page.screenshot({ timeout: 5000 }).catch(() => undefined) : undefined;
    const kept = { ...(png ? { png } : {}), ...(drawn ? { buttons: drawn.buttons } : {}) };
    const refused = (reason: string) => session.refusals.some((r) => r.reason === reason);
    const found: string[] = [];
    // A widget that saves in `load` also fails to draw, and a page that crashed also says nothing. The cause is named, not what follows from it.
    if (refused('TOOL_READ_ONLY'))
      found.push(
        'The widget tried to save while it was drawn. Only `press` may save, when the person pressed a button. `load` and `Widget` work out the picture from what is saved and the time, and never create, change or remove an item.',
      );
    if (refused('NEEDS_SCREEN'))
      found.push(
        'The widget asked for something from outside: a block, an address or a notification. A widget reads only what is saved, with `records`. If it needs a value from outside, let the app save it as an item when the screen gets it, and show that with its age.',
      );
    found.push(
      ...session.refusals
        .filter((r) => ['INVALID_INPUT', 'APP_ACCESS_MISSING'].includes(r.reason))
        .map((r) => `The widget sent something the platform refused: ${r.message}`),
    );
    found.push(...app.problems);
    if (!found.length && !drawn)
      found.push(
        `It did not say within ${WIDGET_MS / 1000} seconds that it is drawn. \`load\` must come back quickly: read with \`records\` and wait for nothing else.`,
      );
    if (!found.length && drawn!.failed)
      found.push(
        'It could not be drawn: `load` or `Widget` threw an error. Both must work with nothing saved, and with items that have only their required fields.',
      );
    if (found.length) return { problems: found, ...kept };

    const inspector = await Inspector.open(app.page);
    const read = await inspector.widget();
    const name = trial.manifest.name;
    const bare = (text: string) =>
      text
        .toLowerCase()
        .replace(/[^\p{L}\p{N}]+/gu, ' ')
        .replace(/\bwidget\b/g, '')
        .trim();
    const example = 'such as "5 of 8 glasses today": the value first, then what it is';
    if (read.role !== 'img' || !read.label?.trim())
      found.push(
        `Its outermost element needs role="img" and an aria-label that says in words what the picture shows, ${example}.`,
      );
    else if (!bare(read.label) || bare(read.label) === bare(name))
      found.push(
        `Its spoken description is only ${JSON.stringify(read.label.trim().slice(0, 60))}. Home already says the app's name. Say what the picture shows, ${example}.`,
      );
    found.push(...read.problems);
    found.push(
      ...(await inspector.faint()).map(
        (html) =>
          `These words are too pale to read: ${html}. Use --ink and --ink-soft on --sheet, in light and in dark.`,
      ),
    );
    const shown = await shownPart(trial, await app.page.screenshot({ timeout: 5000 }));
    if (shown < BLANK && !read.problems.length) {
      found.push(
        `It is blank${dark ? ' in dark mode' : ''}: nothing in the picture can be told from its background. Every state has a face. ` +
          (Object.keys(saved).length
            ? 'Show the label and the hero.'
            : 'With nothing saved, show the label and the hero as it is at zero, or a few words in the app\'s own voice, such as "No runs yet".') +
          (dark ? ' Take the colors from --sheet, --ink and --ink-soft, which change with the phone.' : ''),
      );
    }
    return { problems: found, look: read, ...kept };
  } finally {
    await app.close();
  }
}

/**
 * Presses a button of the widget as the phone does: the widget's page opens once more, `press` runs, what it changed is
 * saved, and the page draws what is saved then. Says what is wrong, with a % where the button is named.
 */
async function pressWidget(
  trial: Trial,
  box: WidgetBox,
  saved: Saved,
  button: string,
  before?: string,
): Promise<string | undefined> {
  const look: Look = { ...PLACES[0]!, ...(box === 'tall' ? TALL : WIDGET_SIZES[box]), dark: false, scale: 1 };
  const session = trial.gateway(saved, look).openPress();
  const app = await trial.browser.open(
    trial.web,
    session,
    look,
    `${WIDGET_PAGE}?size=${box === 'tall' ? 'small' : box}&press=${encodeURIComponent(button)}`,
  );
  try {
    const drawn = await session.whenDrawn(WIDGET_MS);
    const [refusal] = session.refusals;
    if (refusal) return `% was refused: ${refusal.message}`;
    if (session.pressed === 'failed')
      return `% did not work${app.problems[0] ? `: ${app.problems[0]}` : ''}. \`press\` in ${WIDGET} gets the button's data-press and saves with \`records\`.`;
    if (session.pressed === 'nothing')
      return '% saved nothing. A press changes something that is saved, every time. A button with nothing left to do is not drawn.';
    if (!drawn || !session.pressed)
      return `% did not finish within ${WIDGET_MS / 1000} seconds. \`press\` saves with \`records\` and waits for nothing else.`;
    if (drawn.failed || app.problems.length)
      return `after a press on %, the widget could not be drawn${app.problems[0] ? `: ${app.problems[0]}` : ''}.`;
    if ((await (await Inspector.open(app.page)).widget()).drawn === before)
      return '% changes nothing that can be seen. After a press the widget shows it: one more, the next one, or done.';
    return undefined;
  } finally {
    await app.close();
  }
}

/** How much of a picture is in another tone than most of it, from 0 to 1. Read in an empty page, away from the app. */
function shownPart(trial: Trial, png: Uint8Array): Promise<number> {
  return trial.browser.inEmptyPage<number>(`(async () => {
    const image = new Image();
    image.src = 'data:image/png;base64,${Buffer.from(png).toString('base64')}';
    await image.decode();
    const pen = new OffscreenCanvas(image.width, image.height).getContext('2d');
    pen.drawImage(image, 0, 0);
    const { data } = pen.getImageData(0, 0, image.width, image.height);
    const tones = new Map();
    for (let i = 0; i < data.length; i += 4) {
      const tone = (data[i] >> 3) << 10 | (data[i + 1] >> 3) << 5 | data[i + 2] >> 3;
      tones.set(tone, (tones.get(tone) ?? 0) + 1);
    }
    return 1 - Math.max(...tones.values()) / (data.length / 4);
  })()`);
}
