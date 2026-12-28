import './world.css';
import { format } from 'date-fns';
import { Art, boxOf, Plus, Press, Print, Scene, World } from './kit/draw';
import { records, type Saved, type WidgetProps } from './kit/host';

export const world = 'a fish tank';

interface Day { day: string; glasses: number }
const GOAL = 8;
const dayOf = (date: Date) => format(date, 'yyyy-MM-dd');
const glassesOn = (days: Saved<Day>[], day: string) => days.find((i) => i.data.day === day)?.data.glasses ?? 0;

export async function load() {
  return { days: await records.all<Day>('day') };
}

/** One more glass today. */
export async function press() {
  const day = dayOf(new Date());
  const saved = (await records.all<Day>('day')).find((i) => i.data.day === day);
  await (saved ? records.update(saved, { ...saved.data, glasses: saved.data.glasses + 1 }) : records.create<Day>('day', { day, glasses: 1 }));
}

const Fish = ({ x, y, s = 1, left, color = '#FF7A2F' }: { x: number; y: number; s?: number; left?: boolean; color?: string }) => (
  <g transform={`translate(${x} ${y}) scale(${left ? -s : s} ${s})`}>
    <path d="M-19 0C-9-14 11-14 20 0C11 14-9 14-19 0ZM-16 0L-31-10V10Z" fill={color} /><circle cx={9} cy={-3} r={2.4} fill="#141415" />
  </g>
);
/** Where the fish of the wide tank swim: across, how deep in the water from 0 to 1, how large, and which way. */
const SCHOOL: [number, number, number, boolean, string][] = [
  [236, .62, 1.05, false, '#FF7A2F'], [150, .36, .72, false, '#FFC629'], [292, .3, .6, true, '#FFFFFF'], [92, .7, .85, true, '#FF7A2F'],
  [186, .8, .55, false, '#FFFFFF'], [322, .76, .7, true, '#FFC629'], [46, .34, .55, false, '#FFFFFF'], [232, .2, .5, true, '#FF7A2F'],
];

/** The tank rises with every glass, and without any the fish lies in a puddle. Wide is the whole tank, and every glass is a fish in it. */
export function Widget({ data, size, now }: WidgetProps<typeof load>) {
  const glasses = glassesOn(data.days, dayOf(now)), full = glasses >= GOAL, wide = size === 'wide';
  const [w, h] = boxOf(size);
  const deep = full ? h + 60 : glasses ? h * (0.22 + 0.055 * glasses) : 13, top = h - deep;
  return (
    <World says={`${glasses} of ${GOAL} glasses today`} className={full ? 'tank full' : 'tank'}>
      <Scene w={w} h={h}>
        <Art w={w} h={h}>
          <rect className="water" x={-500} y={top} width={1500} height={900} />
          {!glasses && <Fish x={w * 0.6} y={h - 12} s={0.9} />}
          {wide ? SCHOOL.slice(0, glasses).map(([x, down, s, left, color], i) => <Fish key={i} x={x} y={Math.max(top, 44) + 14 * s + (h - 28 * s - Math.max(top, 44)) * down} s={s} left={left} color={color} />)
            : glasses > 0 && <Fish x={full ? 78 : 112} y={full ? 88 : (Math.max(top, 0) + h) / 2 + 2} s={full ? 1.5 : 1} />}
          {!wide && full && <Fish x={128} y={132} s={0.7} left color="#FFC629" />}
          {!full && <Plus x={w - 30} y={30} color="currentColor" size={15} thick={2.6} />}
        </Art>
        <Print x={18} y={30} size={18} align="left" className="mark">{glasses}/{GOAL}</Print>
        {!full && <Press name="add" does="Add a glass" x={w - 30} y={30} round />}
      </Scene>
    </World>
  );
}
