import './world.css';
import { differenceInCalendarDays, parseISO } from 'date-fns';
import { Art, boxOf, brief, Print, Scene, sized, World } from './kit/draw';
import { records, type Saved, type WidgetProps } from './kit/host';

export const world = 'a station departure board';

interface Countdown { name: string; day: string }
/** What is still to come, the next one first. */
const coming = (items: Saved<Countdown>[], now: Date) => items.map((item) => ({ item, days: differenceInCalendarDays(parseISO(item.data.day), now) })).filter((c) => c.days >= 0).sort((a, b) => a.days - b.days);

export async function load() {
  return { countdowns: await records.all<Countdown>('countdown') };
}

const said = (days: number) => (days === 0 ? 'today' : days === 1 ? 'tomorrow' : `in ${days} days`);

const Flap = ({ x, y, w, h }: { x: number; y: number; w: number; h: number }) => <><rect x={x} y={y} width={w} height={h} rx={w * 0.12} fill="#2C2C30" /><rect x={x} y={y + h / 2 - h * 0.012} width={w} height={Math.max(1, h * 0.024)} fill="#161618" /></>;

/** The days on large flaps. Wide is the board, with the next three departures letter by letter. */
export function Widget({ data, size, now }: WidgetProps<typeof load>) {
  const all = coming(data.countdowns, now), next = all[0];
  const says = !next ? 'Nothing to count down to yet' : `${next.item.data.name} ${next.days < 2 ? 'is ' : ''}${said(next.days)}`;
  if (size === 'small') {
    const digits = !next ? ['0'] : next.days === 0 ? [...'NOW'] : [...String(next.days)];
    const [, h] = boxOf(size), tall = Math.min(100, h - 58), y = (h - tall - 40) / 2 + 2;
    const w = Math.min(66, (146 - (digits.length - 1) * 6) / digits.length), from = 85 - (digits.length * w + (digits.length - 1) * 6) / 2;
    const name = brief(next ? next.item.data.name.toUpperCase() : 'NO TRIPS YET', 18);
    return (
      <World says={says} ground="#161618" className="board">
        <Scene h={h}>
          <Art h={h}>{digits.map((_, i) => <Flap key={i} x={from + i * (w + 6)} y={y} w={w} h={tall} />)}</Art>
          {digits.map((digit, i) => <Print key={i} x={from + i * (w + 6) + w / 2} y={y + tall / 2} size={Math.min(88, tall, w * (digits[0] === 'N' ? 0.98 : 1.36))} className="digit">{digit}</Print>)}
          <Print x={85} y={y + tall + 24} size={sized(name, 146, 17, 0.66)} color="#FFC629" className="name">{name}</Print>
        </Scene>
      </World>
    );
  }
  const across = 15, w = 20, row = 48;
  const lines = Array.from({ length: 3 }, (_, i) => {
    const trip = all[i];
    if (!trip) return i === 0 ? 'NOTHING YET    '.slice(0, across) : ' '.repeat(across);
    const days = trip.days === 0 ? 'NOW' : String(trip.days), name = brief(trip.item.data.name.toUpperCase(), across - 1 - days.length);
    return `${name}${' '.repeat(Math.max(1, across - [...name].length - days.length))}${days}`;
  });
  return (
    <World says={`${says}${all.length > 1 ? `, then ${all.slice(1, 3).map((t) => `${t.item.data.name} ${said(t.days)}`).join(' and ')}` : ''}`} ground="#161618" className="board">
      <Scene w={360} h={176}>
        <Art w={360} h={176}>{lines.map((_, y) => Array.from({ length: across }, (__, x) => <Flap key={`${x}-${y}`} x={18 + x * 21.7} y={18 + y * row} w={w} h={44} />))}</Art>
        {lines.map((line, y) => [...line].map((letter, x) => letter !== ' ' && <Print key={`${x}-${y}`} x={28 + x * 21.7} y={40 + y * row} size={21} className="digit" color={y === 0 ? '#FFC629' : '#F4F2EC'}>{letter}</Print>))}
      </Scene>
    </World>
  );
}
