import './world.css';
import { format, subDays } from 'date-fns';
import { Art, Plus, Press, Print, Scene, World } from './kit/draw';
import { records, type Saved, type WidgetProps } from './kit/host';

export const world = 'a café stamp card';

interface Cup { day: string; time?: string }
const dayOf = (date: Date) => format(date, 'yyyy-MM-dd');
const cupsOn = (cups: Saved<Cup>[], day: string) => cups.filter((cup) => cup.data.day === day);

export async function load() {
  return { cups: await records.all<Cup>('cup') };
}

/** A cup, had now. */
export async function press() {
  const now = new Date();
  await records.create<Cup>('cup', { day: dayOf(now), time: format(now, 'HH:mm') });
}

const TURNS = [-14, 9, -4, 17, -20, 6, 12, -9, 3, -16, 8, -6, 14, -11, 5];

/** A stamp for each cup of today, and the next empty place is the button. Wide is the whole card. */
export function Widget({ data, size, now }: WidgetProps<typeof load>) {
  const cups = cupsOn(data.cups, dayOf(now)).length, wide = size === 'wide';
  const week = Array.from({ length: 7 }, (_, i) => cupsOn(data.cups, dayOf(subDays(now, i))).length).reduce((sum, n) => sum + n, 0);
  const [w, h, across, first, apart] = wide ? [360, 176, 5, 142, 45] : [170, 170, 3, 37, 48];
  const places = across * 3, down = wide ? 42 : 37, step = wide ? 46 : 48;
  const on = Math.min(cups, places - 1);
  const at = (i: number) => [first + (i % across) * apart, down + Math.floor(i / across) * step] as const;
  const [x, y] = at(on);
  return (
    <World says={`${cups} ${cups === 1 ? 'cup' : 'cups'} of coffee today${wide ? `, ${week} this week` : ''}`} ground="#E9DCC3" className="card">
      <Scene w={w} h={h}>
        <Art w={w} h={h}>
          {wide && <path d="M112 -500V676" stroke="#2A1A12" strokeOpacity={0.35} strokeWidth={2} strokeDasharray="0 7" strokeLinecap="round" />}
          {Array.from({ length: places }, (_, i) => {
            const [cx, cy] = at(i);
            if (i < on) return (
              <g key={i} transform={`translate(${cx} ${cy}) rotate(${TURNS[i]})`}>
                <circle r={18.5} fill="#2A1A12" /><ellipse rx={7} ry={10} fill="#E9DCC3" /><path d="M1 -10C-5 -4 5 4 -1 10" stroke="#2A1A12" strokeWidth={2.2} fill="none" />
              </g>
            );
            return i === on ? <g key={i}><circle cx={cx} cy={cy} r={17.5} fill="none" stroke="#C4321A" strokeWidth={2.6} /><Plus x={cx} y={cy} size={13} color="#C4321A" thick={2.6} /></g>
              : <circle key={i} cx={cx} cy={cy} r={17.5} fill="none" stroke="#2A1A12" strokeOpacity={0.3} strokeWidth={1.5} />;
          })}
        </Art>
        {wide && <><Print x={57} y={68} size={cups > 99 ? 40 : 62} className="count">{cups}</Print><Print x={57} y={118} size={12} className="small">today</Print><Print x={57} y={140} size={12} className="small">{week} this week</Print></>}
        <Press name="add" does="Add a cup" x={x} y={y} round />
      </Scene>
    </World>
  );
}
