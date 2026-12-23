import { records, type Saved } from './kit/host';

export type Amount = 'dry' | 'light' | 'heavy';
export interface Rain { day: string; amount: Amount; note?: string }
export type Days = Map<string, Saved<Rain>>;

/** The assistant may add a second item for a day. The newest one counts. */
export async function loadDays(): Promise<Days> {
  const days: Days = new Map();
  for (const item of await records.all<Rain>('rain')) if (!days.has(item.data.day)) days.set(item.data.day, item);
  return days;
}

export async function mark(days: Days, day: string, amount: Amount) {
  const old = days.get(day);
  if (old) await records.update(old, { ...old.data, amount });
  else await records.create<Rain>('rain', { day, amount });
}
