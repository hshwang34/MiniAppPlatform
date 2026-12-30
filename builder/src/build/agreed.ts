import { z } from 'zod';
import {
  asOutside,
  listed,
  operationKey,
  OR_ADDRESS,
  outsideProblems,
  usesFrom,
  usesOf,
  type Outside,
  type Uses,
} from '../app/catalog.ts';
import { outsideShape } from '../app/manifest.ts';
import type { Problem, Source } from '../app/source.ts';
import type { RunOptions } from './options.ts';

/** What `app.json` asks for, or nothing when that can't be read or is not allowed. The checker says what is wrong with it. */
function accessOf(source: Source): Outside[] | undefined {
  try {
    const items = z
      .array(outsideShape)
      .safeParse((JSON.parse(source.get('app.json')?.toString() ?? '') as { access?: unknown }).access ?? []);
    return items.success && !outsideProblems(items.data).length ? items.data : undefined;
  } catch {
    return undefined;
  }
}

export const usesOfApp = (source: Source): Uses => usesFrom(accessOf(source));

/**
 * What a person agreed that the app uses: the plan they approved, or else what they already have. Never anything the
 * builder wrote in this run. A new app without an approved plan starts from the template, so it may use nothing.
 */
export const agreedUses = ({ plan, uses, start }: Pick<RunOptions, 'plan' | 'uses' | 'start'>): Uses =>
  plan ? (plan.uses ?? {}) : (uses ?? usesOfApp(start));

/** The app uses what was agreed, no more and no less: by the words a person reads, and by the operations behind them. */
export function notAgreed(uses: Uses, source: Source): Problem[] {
  const access = accessOf(source);
  if (!access) return [];
  const was = asOutside(uses);
  const unlike = (names: (items: Outside[]) => string[]) => {
    const [agreed, asked] = [names(was), names(access)];
    return { agreed, more: asked.filter((a) => !agreed.includes(a)), less: agreed.filter((a) => !asked.includes(a)) };
  };
  const words = unlike(usesOf);
  const { agreed, more, less } =
    words.more.length || words.less.length
      ? words
      : unlike((items) =>
          items.flatMap((a) => (a.capability === 'block' ? a.operations.map((o) => operationKey(a.name, o)) : [])),
        );
  const problem = (message: string): Problem => ({ group: 'rules', message: `app.json access: ${message}` });
  return [
    ...(more.length
      ? [
          problem(
            `It asks for ${listed(more)}, and the list the person agreed to ${agreed.length ? `says ${listed(agreed)}` : 'names nothing of the kind'}. Ask for exactly what was agreed.`,
          ),
        ]
      : []),
    ...(less.length
      ? [
          problem(
            `The person agreed that the app uses ${listed(less)}, and app.json doesn't ask for that. Name the block, the same operations and the same days${OR_ADDRESS && ','}${OR_ADDRESS}.`,
          ),
        ]
      : []),
  ];
}
