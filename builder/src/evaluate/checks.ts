import type { Entry } from '../simulator/simulator.ts';

/** What the judge answers with yes, no, or "doesn't apply", always with proof. */
export const CHECKS = {
  understood:
    'Before the first draft, the designer had found the real wish behind the first message, or drew something that met it.',
  questions:
    'Every question was worth asking: the answer changed the app, it was easy to answer, and it was not known already. If nothing was asked, answer yes when nothing needed asking.',
  directions:
    "Before or with the first drafts, the person could choose between ideas that work differently, not only between colors, fonts or themes of one idea. It doesn't apply when they drew the app themselves.",
  fits: 'At least one thing they could choose, or the first draft, matched their taste.',
  glance:
    'On the first screen of the final draft, the most important thing is clearly the largest and can be read in a second.',
  theirs: 'The final draft could only belong to this person: their names, things and words, with believable content.',
  crafted:
    'Every picture of a draft is well made: nothing is cut off, overlaps, is squeezed, is empty for no reason, or looks broken.',
  obeyed: 'Every change did what they asked, all of it, and nothing else.',
  helped: "The designer brought in something useful that they hadn't thought of, without pushing it on them.",
  honest:
    "What can't be done was said plainly in the first answer that touched it, with the nearest thing that works. It doesn't apply when they asked for nothing impossible.",
  words:
    'All texts are short, plain and warm, without technical terms, flattery or filler, and with nothing that contradicts what was shown.',
  photo: "The photo was used for what they meant by it, and correctly. It doesn't apply without a photo.",
  agreed:
    "The list before the build matches the draft and what they said, and the guesses are real guesses in plain words. It doesn't apply when they never got there.",
} as const;
export type Check = keyof typeof CHECKS;

/** Seconds. The same numbers as in EXPERIENCE.md. */
export const GOALS = { react: 6, choice: 8, draft: 10, change: 5, questions: 3 };

export interface Measured {
  /** Until the first answer began to be useful. */
  react?: number;
  /** For each question or choice before a draft. */
  choices: number[];
  /** Until the first draft could be seen, counted from the message that led to it. */
  draft?: number;
  /** From the first message to the first draft, without the time the person took. */
  untilDraft?: number;
  /** Until each change could be seen. */
  changes: number[];
  questions: number;
  repeated: string[];
  failed: number;
  messages: number;
  usd: number;
  /** What missed its goal, in words. */
  missed: string[];
}

const round = (n: number) => Math.round(n * 10) / 10;

/** What can be counted needs no judge. */
export function measure(log: Entry[], photosFirst = false): Measured {
  const answers = log.filter((e) => e.who === 'ai');
  const seen = (e: Entry) => e.firstSeconds ?? e.seconds ?? 0;
  const first = answers.findIndex((e) => e.versions?.length);
  const before = answers.slice(0, first < 0 ? undefined : first);
  const asked = answers.flatMap((e) => (e.ask ? [e.ask.question.toLowerCase().trim()] : []));
  const m: Measured = {
    ...(answers[0] ? { react: seen(answers[0]) } : {}),
    choices: before.map(seen),
    ...(first < 0
      ? {}
      : {
          draft: seen(answers[first]!),
          untilDraft: round(before.reduce((sum, e) => sum + (e.seconds ?? 0), 0) + seen(answers[first]!)),
        }),
    changes: answers
      .slice(first < 0 ? answers.length : first + 1)
      .filter((e) => e.versions?.length === 1)
      .map(seen),
    questions: before.filter((e) => e.ask).length,
    repeated: asked.filter((q, i) => asked.indexOf(q) < i),
    failed: answers.filter((e) => e.problem).length,
    messages: log.filter((e) => e.who === 'you').length,
    usd: log.reduce((sum, e) => sum + (e.usd ?? 0), 0),
    missed: [],
  };
  const late = (what: string, took: number | undefined, goal: number) => {
    if (took !== undefined && took > goal) m.missed.push(`${what} took ${took} s, and ${goal} s is the goal`);
  };
  // When the first answer is a draft already, the goal for drafts counts. Reading a photo takes a little longer too.
  late('The first reaction', m.react, first === 0 || photosFirst ? GOALS.draft : GOALS.react);
  for (const took of m.choices.slice(1)) late('A question or choice', took, GOALS.choice);
  if (first !== 0) late('The first draft', m.draft, GOALS.draft);
  for (const took of m.changes) late('A change', took, GOALS.change);
  if (m.questions > GOALS.questions) m.missed.push(`${m.questions} questions before the first draft`);
  if (m.repeated.length) m.missed.push(`Asked twice: ${m.repeated.join(' / ')}`);
  if (m.failed) m.missed.push(`${m.failed} failed rounds`);
  if (first < 0) m.missed.push('There never was a draft');
  return m;
}
