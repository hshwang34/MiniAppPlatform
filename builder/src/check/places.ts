import { toUtc, type Look } from '../browser/browser.ts';

/** "Today" in every check is 15 July 2026, and it is a different day in UTC in both places. */
export const TODAY = '2026-07-15';
export const PLACES: Look[] = [
  { now: `${TODAY}T08:00:00`, zone: 'Pacific/Auckland' },
  { now: `${TODAY}T20:00:00`, zone: 'America/Los_Angeles' },
];
export const LEAP_DAY: Look = { now: '2028-02-29T12:00:00', zone: 'Europe/London' };
export const YEAR_END: Look = { now: '2026-12-31T23:30:00', zone: 'Asia/Tokyo' };
/** Twenty minutes before a midnight, and how long until twenty minutes after it. */
export const EVENING: Look = { now: `${TODAY}T23:40:00`, zone: 'Europe/London' };
export const OVER_MIDNIGHT_MS = 40 * 60_000;
export const NEXT_DAY = '2026-07-16';

/** A time and a place as a person and the agent read it. */
export const place = (look: Look) =>
  `${look.now.slice(0, 16).replace('T', ' ')} in ${look.zone.split('/').at(-1)!.replace('_', ' ')}`;
export const utcDay = (look: Look) => new Date(toUtc(look)).toISOString().slice(0, 10);
