import { firstProblem, type DataType, type JsonObject, type Manifest, type ValueSchema } from './manifest.ts';

/**
 * Everything saved by an earlier version must stay valid, because the platform never converts saved items.
 * So a new version may only add: a type, an optional field, more choices or a wider range. It may also add or
 * drop `unique`, because the platform keeps older duplicates and lets people edit them.
 */
export function incompatibilities(
  before: DataType[],
  after: DataType[],
  saved: Record<string, JsonObject[]> = {},
): string[] {
  const problems: string[] = [];
  for (const old of before) {
    const now = after.find((t) => t.name === old.name);
    if (!now) {
      problems.push(`The data type ${old.name} is gone, which would hide what is saved. Keep it.`);
      continue;
    }
    narrower(old.schema, now.schema, old.name, problems);
    // The rules above should make this impossible. It is here in case they miss something.
    if (!problems.length) {
      for (const item of saved[old.name] ?? []) {
        const problem = firstProblem(now.schema, item);
        if (problem) {
          problems.push(`A saved ${old.name} would no longer be valid. ${problem}`);
          break;
        }
      }
    }
  }
  return problems;
}

function narrower(old: ValueSchema, now: ValueSchema, place: string, problems: string[]) {
  const refuse = (what: string) => void problems.push(`${place}: ${what}`);
  if (old.type !== now.type && !(old.type === 'integer' && now.type === 'number'))
    return refuse(`${old.type} can't become ${now.type}. Add a new optional field instead.`);

  const choices = (s: ValueSchema) => (s.const !== undefined ? [s.const] : s.enum);
  const wasOneOf = choices(old),
    isOneOf = choices(now);
  if (isOneOf) {
    const kept = new Set(isOneOf.map((v) => JSON.stringify(v)));
    if (!wasOneOf) refuse("an open value can't become a list of choices.");
    else if (!wasOneOf.every((v) => kept.has(JSON.stringify(v)))) refuse('choices may be added but not removed.');
  }

  if (now.format && now.format !== old.format)
    refuse(`text can't become a ${now.format}, because older items may hold something else.`);

  const lower = (s: ValueSchema): [number, boolean] => {
    const at = s.minimum ?? -Infinity,
      above = s.exclusiveMinimum ?? -Infinity;
    return above >= at && above !== -Infinity ? [above, true] : [at, false];
  };
  const upper = (s: ValueSchema): [number, boolean] => {
    const at = s.maximum ?? Infinity,
      below = s.exclusiveMaximum ?? Infinity;
    return below <= at && below !== Infinity ? [below, true] : [at, false];
  };
  const [oldLow, oldLowOpen] = lower(old),
    [low, lowOpen] = lower(now);
  const [oldHigh, oldHighOpen] = upper(old),
    [high, highOpen] = upper(now);
  if (
    low > oldLow ||
    (low === oldLow && lowOpen && !oldLowOpen) ||
    high < oldHigh ||
    (high === oldHigh && highOpen && !oldHighOpen)
  ) {
    refuse('the range may only get wider.');
  }
  for (const [least, most] of [
    ['minLength', 'maxLength'],
    ['minItems', 'maxItems'],
  ] as const) {
    if ((now[least] ?? 0) > (old[least] ?? 0) || (now[most] ?? Infinity) < (old[most] ?? Infinity))
      refuse(`${least} and ${most} may only get wider.`);
  }

  if (now.items) {
    if (old.items) narrower(old.items, now.items, `${place}[]`, problems);
    else refuse("items can't get rules they did not have.");
  }
  if (old.type !== 'object') return;
  for (const name of now.required ?? []) {
    if (!old.required?.includes(name)) refuse(`"${name}" can't be required, because older items may not have it.`);
  }
  for (const [name, child] of Object.entries(old.properties ?? {})) {
    const next = Object.hasOwn(now.properties ?? {}, name) ? now.properties![name] : undefined;
    if (next) narrower(child, next, `${place}.${name}`, problems);
    else refuse(`the field "${name}" is gone. Keep it, even if the app no longer shows it.`);
  }
}

/** The gateway turns assistant access off when any of these change, and the person should hear that first. */
export function resetsAssistantAccess(before: Manifest, after: Manifest): boolean {
  const types = (m: Manifest) =>
    m.dataTypes.map((t) => ({
      ...t,
      unique: [...(t.unique ?? [])].sort(),
      basicTools: [...(t.basicTools ?? ['add', 'change', 'delete', 'find'])].sort(),
    }));
  const seen = (m: Manifest) => stable([m.access, types(m), m.tools]);
  return seen(before) !== seen(after);
}

function stable(value: unknown): string {
  return JSON.stringify(value, (_, v: unknown) =>
    v && typeof v === 'object' && !Array.isArray(v)
      ? Object.fromEntries(Object.entries(v).sort(([a], [b]) => (a < b ? -1 : 1)))
      : v,
  );
}
