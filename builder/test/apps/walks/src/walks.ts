import { format } from 'date-fns';
import { records } from './kit/host';

interface Walk { note: string; day: string }
export const allWalks = () => records.all<Walk>('walk');
export type SavedWalk = Awaited<ReturnType<typeof allWalks>>[number];
export const addWalk = (note: string) => records.create('walk', { note, day: format(new Date(), 'yyyy-MM-dd') });
