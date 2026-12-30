import { partName } from '../browser/pictures.ts';
import type { End, Said } from './chat.ts';
import { shortened } from './fit.ts';
import { listing } from './lines.ts';
import { copy, type App, type Version } from './mockup.ts';
import { ABOUT, type About, type Brief } from './shapes.ts';
import { starts } from './starts.ts';
import type { Built, Talk } from './saved.ts';
import { theirs } from './words.ts';

// What the designer's AI reads at the beginning of a round.

/** Talk that is kept word for word, and photos from the beginning and the end, when the AI starts from a clean copy. */
export const COPY = { latest: 4, short: 40, photos: 4 };

/**
 * Stands in for the whole conversation. Everything the person said stays. Of the designer's own words, only the latest
 * matter. `counts` tells which words belong to the version they are looking at.
 */
export function soFar({
  talk,
  versions,
  facts,
  current,
  counts,
}: {
  talk: Talk[];
  versions: Version[];
  facts: Brief;
  current: Version;
  counts: (t: Talk) => boolean;
}): string {
  const old = talk.filter((t) => t.who === 'you').slice(0, -COPY.latest),
    latest = versions.slice(-COPY.latest);
  return [
    'This conversation goes on from here. What was said so far:',
    talk
      .map((t) =>
        t.who === 'you'
          ? `You: ${theirs(old.includes(t) ? shortened(t.text, COPY.short) : t.text)}`
          : `They${counts(t) ? '' : ', about a draft they have left since'}: ${theirs(t.text)}`,
      )
      .join('\n'),
    `All versions. Use read_version when you need one of the others:\n${versions.map((v) => `${v.id}, "${v.name}"${v.from ? `, made from ${v.from}` : ''}: ${latest.includes(v) ? v.description : shortened(v.description, COPY.short)}`).join('\n')}`,
    `What you know:\n${(Object.entries(facts) as [About, Brief[About]][]).map(([about, b]) => `${about}: ${theirs(b!.text)}${b!.guess ? ' (your guess)' : ''}`).join('\n') || 'Nothing written down yet.'}`,
    `The version they are looking at:\n\n${copy(current)}`,
  ].join('\n\n');
}

/** What they point at, in words the AI knows. A part without an `id` has a name that only the picture uses. */
function pointed(
  current: Version | undefined,
  { screen, part }: { screen: string; part?: string },
): string | undefined {
  const at = current?.screens.findIndex((s) => s.id === screen) ?? -1;
  if (at < 0 || !part) return undefined;
  if (new RegExp(`\\bid\\s*=\\s*["']?${part.replace(/[^\w-]/g, '\\$&')}["'\\s>]`).test(current!.screens[at]!.html))
    return `They point at the part "${part}".`;
  const seen = current!.parts?.[at]?.find((p) => p.id === part),
    name = partName(seen?.name).replaceAll('"', "'");
  return name
    ? `They point at "${name}"${seen!.leadsTo ? `, which leads to the screen "${seen!.leadsTo}"` : ''}.`
    : undefined;
}

/** What they said, with everything the AI has to know to answer it. */
export function request({
  said,
  on,
  usingApp,
  seen,
  fresh,
  now,
  built,
  ready,
  planned,
  broken,
  picked,
  wrong,
  leftOver,
  unsearched,
  missing,
}: {
  said: string[];
  on: Said['on'];
  usingApp: boolean | undefined;
  /** A picture of the screen in front of them goes with this. */
  seen: boolean;
  fresh: boolean;
  now: Version | undefined;
  built: Built | undefined;
  ready: boolean;
  planned: App | undefined;
  broken: Version | undefined;
  /** The idea they named, as the beginning of a draft. */
  picked: Version | undefined;
  wrong: string[];
  /** Only after a round that broke off: how to go on from what is kept of it. */
  leftOver: string | undefined;
  unsearched: boolean;
  missing: About[];
}): string {
  const words =
    said.length > 1
      ? `They said, in this order:\n${said.map((s, i) => `${i + 1}. ${theirs(s)}`).join('\n')}`
      : `They said:\n${theirs(said[0]!)}`;
  const begin = starts(said.join(' '));
  const here = on && now?.screens.some((s) => s.id === on.screen) ? on : undefined;
  return `${[
    // The model doesn't know the date, and example dates from another year look wrong.
    `Today is ${new Date().toLocaleDateString('en-GB', { dateStyle: 'full' })}.`,
    now &&
      `The person is looking at ${now.id}, "${now.name}"${now.look.theme === 'own' ? '' : `, in the theme "${now.look.theme}" and the color "${now.look.color}"`}${here ? `, on the screen "${here.screen}"` : ''}.`,
    seen && 'The last picture is how that screen looks to them before they tap anything. Compare their words with it.',
    here && pointed(now, here),
    built && `The real app exists: version ${built.number}, was made from ${built.from}.`,
    usingApp && 'Right now they are using the real app.',
    ready &&
      'They pressed "Finish", which says they are ready to build. Decide what is still open yourself, write it down as a guess, and call propose_build.',
    ready &&
      !planned &&
      (now?.app && !now.app.makeshift
        ? `The list of the app was written for an earlier build or draft. Correct with \`lines\` and \`uses\` whatever is no longer true.\n\n${listing(now.app)}\n\n`
        : 'Nothing is written down yet of what the app will do, so send all of it in `app`.'),
    leftOver !== undefined &&
      `Your last round broke off before they saw anything. ${leftOver} That holds unless they want something else now.${wrong.length ? ` What was wrong with it:\n${wrong.join('\n')}\n` : ''}${broken ? `\n\n${copy(broken)}\n\n` : ''}${planned ? `\n\n${listing(planned)}\n\n` : ''}`,
    picked &&
      `They named your idea "${picked.name}". It is kept as ${picked.id}, on the screen "${picked.screens[0]!.id}", and every part has an id now. If they want it, also in a changed form, don't write it again: call change_mockup with from "${picked.id}", and send only the screens that are missing and the parts that lead to them or must be different.\n\n${copy(picked)}\n\n`,
    fresh &&
      "They want none of the apps you offered, and an app of their own. Go on with your ideas now, and don't mention those apps again.",
    !now &&
      !picked &&
      !ready &&
      `So that your ideas don't look alike, each begins somewhere else. The first from: ${begin[0]}. The second from: ${begin[1]}. Leave a starting point wherever their words or the app's own world ask for something else. The third is in the classic look, exactly as Classic describes it, with no colors or corners of its own.`,
    unsearched &&
      'Once you know what the app does and keeps, call find_similar, before offer_directions or show_mockups.',
    // Nobody needs the notes before the build, and writing them takes time in which the person waits.
    ready &&
      missing.length > 0 &&
      `Nothing is written down yet about: ${missing.map((a) => `${a} (${ABOUT[a]})`).join(', ')}. Send it in \`learned\`.`,
  ]
    .filter(Boolean)
    .join(' ')}\n\n${words}\n\n(They are waiting. Answer at once, without planning first.)`;
}

/** What happened, for a designer that starts again from a clean copy. */
export const inWords = ({ text, ask, directions, similar, ideas, changes }: End) =>
  [
    text,
    ask && `${ask.question} (${ask.options.map((o) => o.label).join(', ')})`,
    directions &&
      `You offered these directions: ${directions.map((d) => `"${d.name}", ${d.idea} In "${d.look.theme}", ${d.look.color}.`).join(' ')}`,
    similar && `You offered these apps, which exist already: ${similar.map((s) => `"${s.app.name}"`).join(' and ')}.`,
    ideas?.length && `You suggested: ${ideas.join(', ')}.`,
    changes?.length && `You proposed to change the real app: ${changes.join(' ')}`,
  ]
    .filter(Boolean)
    .join(' ');
