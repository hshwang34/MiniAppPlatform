import { records } from './kit/host';

export interface Place { name: string; region?: string; country?: string; latitude: number; longitude: number }

/** Every choice is kept as an item, and the newest one counts. So a place that the assistant adds is used too. */
export const chosenPlace = async () => (await records.list<Place>('place', 1))[0];
export type SavedPlace = NonNullable<Awaited<ReturnType<typeof chosenPlace>>>;

export const choose = ({ name, region, country, latitude, longitude }: Place) =>
  records.create<Place>('place', { name, ...(region ? { region } : {}), ...(country ? { country } : {}), latitude, longitude });

export const where = ({ name, region, country }: Place) => [name, region, country].filter(Boolean).join(', ');
