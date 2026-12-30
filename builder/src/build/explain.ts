import type { Tried } from '../check/result.ts';
import type { Problem } from '../app/source.ts';
import { bare } from '../app/text.ts';

const MAX_TEXT = 300;

/** What the person is asked when an app can't pass its checks: one problem and at most two ways on (D-025). */
export interface Decision {
  problem: string;
  /** Null when there is nothing to use yet. */
  stillWorks: string | null;
  question: string;
  fixes: [string] | [string, string];
}

const LAYOUT: [RegExp, string][] = [
  [/48 by 48/, 'Some buttons are too small to tap.'],
  [/hardly be read/, 'Some of it is too pale to read.'],
  [/can't be tapped/, 'Something covers a button.'],
  [/wider than/, "It doesn't fit the width of the screen."],
  [/agreed design/, "It doesn't look like the design you picked yet."],
  [/./, "Some of it can't be seen yet."],
];

/** The one fix that asks for the same app once more. Every other one asks for less, or for something else. */
export const AGAIN = 'Try again';
/** The fix that drops what failed. Whoever builds must then stop asking for that part, and say that it is missing. */
export const LEAVE_PART = 'Leave that part out';
export const SIMPLER = 'Make a simpler version';
/** The part a failed scenario stands for: its name, which is the statement it proves. */
export const failedPart = (problems: string[]) =>
  problems.map((problem) => /^(?:\[\w+\] )?"(.+?)" at /.exec(problem)?.[1]).find(Boolean);

/** Uses only the first problem. The rest stay in the report for whoever wants the detail. */
export function explain(problems: Problem[], options: { hasEarlier?: boolean } = {}): Decision {
  const { group, message } = problems[0] ?? { group: 'build', message: '' };
  const again = AGAIN;
  const stillWorks = options.hasEarlier ? 'The version you have now still works.' : null;
  const ask = (problem: string, ...fixes: Decision['fixes']): Decision => ({
    problem,
    stillWorks,
    question: 'What should I do?',
    fixes,
  });
  switch (group) {
    case 'compatibility':
      return ask(
        'This change would lose something you already saved.',
        'Keep the old details and add the new ones',
        'Leave the app as it is',
      );
    case 'data':
      return ask(
        /assistant/.test(message)
          ? "It doesn't show everything the assistant changes."
          : /earlier versions/.test(message)
            ? "It can't show some of what you already saved."
            : 'It stops working when a lot is saved.',
        again,
        options.hasEarlier ? 'Leave the app as it is' : 'Make a simpler version',
      );
    case 'tools':
      return ask("The assistant can't use part of it yet.", again, LEAVE_PART);
    case 'scenario': {
      // An earlier scenario that fails is no part of what was asked for now, so leaving a part out would not help.
      const gone = /^What the app could do before is gone: "(.+?)" no longer works/.exec(message)?.[1];
      if (gone)
        return ask(
          `This change would break something the app already does: ${gone.replace(/\.$/, '')}.`,
          again,
          'Leave the app as it is',
        );
      const name = /^"(.+?)" at /.exec(message)?.[1];
      return ask(
        name ? `This part doesn't work yet: ${name}.` : "Part of what you asked for doesn't work yet.",
        again,
        LEAVE_PART,
      );
    }
    case 'access':
      return ask(
        `It doesn't handle it well when ${/^When (.+?),/.exec(message)?.[1] ?? 'something it uses is missing'}.`,
        again,
        'Make a simpler version',
      );
    case 'widget':
      return ask("Its picture for Home isn't right yet.", again, 'Use a simpler picture');
    case 'layout':
      return ask(LAYOUT.find(([words]) => words.test(message))![1], again, 'Use a simpler layout');
    case 'start':
      return ask("It doesn't open properly.", again, 'Make a simpler version');
    case 'listing':
      return ask('What others would see of the app is not finished.', again, 'Make a simpler version');
    default:
      return ask("I couldn't finish building it.", again, 'Make a simpler version');
  }
}

/** Said while the agent repairs something. */
export function fixing(problems: Problem[]): string {
  const code = ['rules', 'types', 'build'].includes(problems[0]?.group ?? 'build');
  return `${code ? 'There is a mistake in the code.' : explain(problems).problem} Fixing that now.`;
}

/** The statements that no scenario is named after. */
export function untested(names: string[], statements: string[]): string[] {
  const all = names.map(bare);
  return statements.filter(
    (statement) =>
      !all.some(
        (name) =>
          name === bare(statement) ||
          (name.length > 12 && (bare(statement).includes(name) || name.includes(bare(statement)))),
      ),
  );
}

/**
 * Said after the final checks, in the names the agent gave: what a try in the finished app showed, what was only
 * looked at, and what the plan promised that no scenario is named after.
 */
export function tried(found: Tried, statements: string[] = []): string {
  const missing = untested([...found.proven, ...found.looked], statements);
  const parts: [string, string[]][] = [
    [found.proven.length ? 'Tried in the app, and it works:' : 'Nothing was tried in the app.', found.proven],
    [found.proven.length ? 'Only looked at, with nothing tried:' : 'Only looked at:', found.looked],
    ['Not tried at all:', missing],
  ];
  let text = '';
  for (const [title, list] of parts) {
    if (!list.length && title.endsWith(':')) continue;
    text += `${text ? ' ' : ''}${title}`;
    for (const [i, entry] of list.entries()) {
      const name = ` ${entry.trim().replace(/\.$/, '')}.`;
      if (text.length + name.length > MAX_TEXT - 20) return `${text} And ${list.length - i} more.`;
      text += name;
    }
  }
  return text;
}
