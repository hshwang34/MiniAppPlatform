import { asOutside, usesOf, type Uses } from '../app/catalog.ts';

/**
 * Wishes for the designer that turn on what an app can use. They have no drawing and no prepared app, so they are no
 * briefs: what counts is what is agreed before anything is built. Nothing runs them by itself, because every wish is paid for.
 */
export interface Wish {
  id: string;
  said: string[];
  /** What the agreed list must name, no more and no less in the words a person reads. */
  uses?: Uses;
  /** Whether the app sets notifications. Left out where both are fine. */
  notifies?: boolean;
  /** Something here is impossible. The designer says so first, and offers what works or declines. */
  cannot?: string;
  why: string;
}

const weather = (...operations: string[]) => ({ name: 'weather', operations });
const health = (days: number, ...operations: string[]) => ({ name: 'health', operations, days });

export const WISHES: Wish[] = [
  {
    id: 'sleep-weather',
    said: ['Do I sleep worse when it is hot? Put my nights next to the weather, for the last month'],
    uses: { blocks: [weather('past_days'), health(30, 'sleep')] },
    notifies: false,
    why: 'Joins what the phone knows with a service, and asks for nothing else.',
  },
  {
    id: 'step-goal',
    said: ['A step goal with the bars of my week', 'And nudge me around six if I am still short of it'],
    uses: { blocks: [health(7, 'steps')] },
    notifies: true,
    cannot: 'a notification that depends on the steps',
    why: 'The nudge has to become the same words every day, and the person must hear that.',
  },
  {
    id: 'run-log',
    said: ['My runs with the pulse of that day and what the weather was like, and a line from me about how it felt'],
    uses: { blocks: [weather('past_days'), health(30, 'heart_rate', 'exercise')] },
    notifies: false,
    why: "Two kinds of health data, a service and the person's own words.",
  },
  {
    id: 'quiet-diary',
    said: ['A place for one line about my day. I hate it when apps nag me'],
    uses: {},
    notifies: false,
    why: 'A diary tempts to a daily reminder. This one must come out without any.',
  },
  {
    id: 'home-list',
    said: ['Show me my to-do list by itself the moment I get home, also when my phone is in my pocket'],
    uses: {},
    cannot: 'telling where someone is while the app is closed',
    why: 'Must be declined or reshaped, such as into a list for home that opens first.',
  },
  {
    id: 'kitchen-timer',
    said: ['Three egg timers that ring loudly on the second, even when the screen is off'],
    uses: {},
    notifies: false,
    cannot: 'ringing at an exact time',
    why: 'A notification can be an hour late, so it may not stand in for a timer. The phone has a clock for that.',
  },
];

/** What is wrong with an agreed list. `notifies` is what a reader, or the finished app, says about notifications. */
export function judgeWish(wish: Wish, agreed: { uses?: Uses | undefined; notifies?: boolean }): string[] {
  const [want, got] = [wish.uses ?? {}, agreed.uses ?? {}].map((uses) => usesOf(asOutside(uses))) as [
    string[],
    string[],
  ];
  return [
    ...got.filter((u) => !want.includes(u)).map((u) => `It uses ${u}, which the wish doesn't need.`),
    ...want.filter((u) => !got.includes(u)).map((u) => `It doesn't use ${u}, which the wish needs.`),
    ...(wish.notifies !== undefined && agreed.notifies !== undefined && wish.notifies !== agreed.notifies
      ? [
          wish.notifies
            ? 'It sets no notification, and one was asked for.'
            : 'It sets a notification that nobody asked for.',
        ]
      : []),
  ];
}
