import './world.css';
import { differenceInCalendarDays, format, parseISO } from 'date-fns';
import { Art, boxOf, brief, Press, Print, Scene, sized, World } from './kit/draw';
import { records, type Saved, type WidgetProps } from './kit/host';

export const world = 'a plant that looks at you';

const LOOKS = ['leafy', 'tall', 'fern', 'round'] as const;
type Look = (typeof LOOKS)[number];
interface Plant { name: string; every: number; watered?: string; look?: Look }
const dayOf = (date: Date) => format(date, 'yyyy-MM-dd');
const since = (plant: Plant, now: Date) => (plant.watered ? Math.max(0, differenceInCalendarDays(now, parseISO(plant.watered))) : plant.every);
const daysLeft = (plant: Plant, now: Date) => plant.every - since(plant, now);
/** From 0, just watered, to 1, a few days late. */
const thirst = (plant: Plant, now: Date) => Math.min(1, Math.max(0, (since(plant, now) / plant.every - 0.4) / 0.85));
const lookOf = ({ look, name }: Plant): Look => look ?? LOOKS[[...name].length % LOOKS.length]!;
const inOrder = (plants: Saved<Plant>[]) => [...plants].sort((a, b) => a.createdAt - b.createdAt);
const thirstiest = (plants: Saved<Plant>[], now: Date) => inOrder(plants).sort((a, b) => daysLeft(a.data, now) - daysLeft(b.data, now));

export async function load() {
  return { plants: await records.all<Plant>('plant') };
}

/** Waters the plant whose ID the button has. */
export async function press(name: string) {
  const plant = (await records.all<Plant>('plant')).find((p) => p.id === name);
  if (!plant) throw new Error('That plant is gone.');
  await records.update(plant, { ...plant.data, watered: dayOf(new Date()) });
}

const LEAF = '#7CC48D', SKIN = '#1F4B36';
/** What grows out of its head, from 0, 0 upward. */
const HAIR: Record<Look, string> = {
  leafy: 'M0 0C0-22 15-36 41-37C41-14 25 0 0 0ZM0 0C-1-15-13-25-33-25C-31-9-19 1 0 0Z',
  tall: 'M-5 0L-13-34L2-10L6-44L12-8L24-28L10 0Z',
  fern: 'M0 0C-4-20-16-30-32-28C-22-20-12-12 0 0C-2-20 0-34 6-42C10-28 6-14 0 0C8-14 20-24 36-22C28-12 14-4 0 0Z',
  round: 'M0 0V-12A13 13 0 1 1 2-12V0ZM-3 0C-8-4-14-6-18-7A10 10 0 1 1-14-12C-8-10-4-6 1-1ZM3 0C8-4 14-6 18-7A10 10 0 1 0 14-12C8-10 4-6-1-1Z',
};

/** A pair of eyes. The drier it is, the lower the lids hang. */
function Eyes({ x, y, r, dry }: { x: number; y: number; r: number; dry: number }) {
  const lid = dry <= 0.45 ? 0 : 0.45 + 0.75 * Math.min((dry - 0.45) / 0.55, 1), look = lid ? r * 0.36 : -r * 0.12;
  return (
    <>{[-1, 1].map((side) => {
      const cx = x + side * r * 1.18;
      return (
        <g key={side}>
          <circle cx={cx} cy={y} r={r} fill="#FFFFFF" /><circle cx={cx} cy={y + look} r={r * 0.42} fill="#141415" />
          {lid > 0 && <><rect x={cx - r - 1} y={y - r - 1} width={2 * r + 2} height={r * lid + 1} fill={SKIN} /><path d={`M${cx - r} ${y - r + r * lid}H${cx + r}`} stroke={LEAF} strokeWidth={r * 0.17} strokeLinecap="round" /></>}
        </g>
      );
    })}</>
  );
}
const Drop = () => <svg viewBox="0 0 24 24" aria-hidden="true"><path d="M12 3c4 5 6 8 6 11a6 6 0 0 1-12 0c0-3 2-6 6-11z" /></svg>;
const wait = (days: number) => (days === 1 ? 'tomorrow' : `${days} days`);

/** The thirstiest plant, and how it feels about that. Wide is four of them on the sill. */
export function Widget({ data, size, now }: WidgetProps<typeof load>) {
  const plants = thirstiest(data.plants, now), dry = plants.filter((p) => daysLeft(p.data, now) <= 0), first = plants[0];
  const says = !first ? 'No plants yet' : dry.length ? `${first.data.name} is thirsty${dry.length > 1 ? `, and ${dry.length - 1} more` : ''}` : `Nobody is thirsty, the next is ${first.data.name}`;
  if (size === 'small') {
    const [, h] = boxOf(size), r = Math.min(24, h * 0.145), eye = h * 0.4, asks = !!first && dry.length > 0;
    const name = brief(first?.data.name ?? '', 12), ask = `water ${name}?`, rest = first ? `${name}, ${wait(daysLeft(first.data, now))}` : 'nobody here yet';
    return (
      <World says={says} ground={SKIN} className="plant">
        <Scene h={h}>
          <Art h={h}><path d={HAIR[first ? lookOf(first.data) : 'leafy']} transform={`translate(85 ${eye - r - 3}) scale(${Math.min(1, (eye - r - 9) / 38)})`} fill={LEAF} /><Eyes x={85} y={eye} r={r} dry={first ? thirst(first.data, now) : 0} /></Art>
          {asks ? <Press name={first!.id} does={`Water ${first!.data.name}`} x={85} y={h * 0.76} w={138} h={42} round className="ask"><Print x={0} y={0} size={sized(ask, 122, 15, 0.56)}>{ask}</Print></Press>
            : <Print x={85} y={h * 0.78} size={sized(rest, 146, 15)}>{rest}</Print>}
        </Scene>
      </World>
    );
  }
  const four = first ? inOrder(plants.slice(0, 4)) : [], apart = 340 / Math.max(four.length, 1);
  return (
    <World says={first ? `${says}. ${plants.length} on the sill.` : says} ground={SKIN} className="plant">
      <Scene w={360} h={176}>
        <Art w={360} h={176}>
          {four.map((plant, i) => { const x = 10 + apart * (i + 0.5); return <g key={plant.id}><path d={HAIR[lookOf(plant.data)]} transform={`translate(${x} 56)`} fill={LEAF} /><Eyes x={x} y={80} r={17} dry={thirst(plant.data, now)} /></g>; })}
          {!first && <Eyes x={180} y={74} r={24} dry={0} />}
        </Art>
        {!first && <Print x={180} y={134} size={15}>nobody here yet</Print>}
        {four.map((plant, i) => { const x = 10 + apart * (i + 0.5), left = daysLeft(plant.data, now); return left <= 0
          ? <Press key={plant.id} name={plant.id} does={`Water ${plant.data.name}`} x={x} y={136} w={52} h={48} round className="ask"><Drop /></Press>
          : <Print key={plant.id} x={x} y={136} size={left === 1 ? 13 : 14}>{wait(left)}</Print>; })}
      </Scene>
    </World>
  );
}
