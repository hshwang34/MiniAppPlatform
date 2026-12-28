import './world.css';
import { format, subHours } from 'date-fns';
import { Art, boxOf, brief, Dots, dotsWide, DotText, inDots, Press, Print, Scene, World } from './kit/draw';
import { records, type Saved, type WidgetProps } from './kit/host';

export const world = 'the lamp sign over a cinema';

interface Movie { title: string; seen?: boolean; picked?: string }
/** The evening goes on until four in the morning. */
const evening = (now: Date) => format(subHours(now, 4), 'yyyy-MM-dd');
const toSee = (movies: Saved<Movie>[]) => movies.filter((m) => !m.data.seen);
const tonight = (movies: Saved<Movie>[], now: Date) => movies.find((m) => m.data.picked === evening(now) && !m.data.seen);
const others = (movies: Saved<Movie>[], now: Date) => toSee(movies).filter((m) => m.id !== tonight(movies, now)?.id);

export async function load() {
  return { movies: await records.all<Movie>('movie') };
}

/** Puts on another one for tonight, as the button in the app does. */
export async function press() {
  const movies = await records.all<Movie>('movie'), now = new Date();
  const on = tonight(movies, now), next = others(movies, now)[0];
  if (!next) throw new Error('There is no other movie to see.');
  if (on) await records.update(on, { title: on.data.title });
  await records.update(next, { ...next.data, picked: evening(now) });
}

const AMBER = '#FFB000', OFF = '#4A3608';

/** The title in at most `most` lines, as large as its lamps can be. */
function lines(title: string, room: number, high: number, most: number) {
  const words = title.trim().split(/\s+/).map((word) => brief(word, 14));
  let best = { rows: [''], pitch: 0 };
  for (let count = 1; count <= most; count++) for (let wide = 20; wide <= 170; wide += 6) {
    const rows: string[] = [];
    for (const word of words) { const last = rows.at(-1); if (last !== undefined && dotsWide(`${last} ${word}`) <= wide) rows[rows.length - 1] = `${last} ${word}`; else rows.push(word); }
    const kept = rows.length > count ? [...rows.slice(0, count - 1), brief(`${rows[count - 1]}…`, 14)] : rows;
    if (rows.length > count && count < most) continue;
    const pitch = Math.min(room / Math.max(...kept.map(dotsWide)), high / (kept.length * 9.6 - 2.6), 5.4) * (rows.length > count ? 0.6 : 1);
    if (pitch > best.pitch) best = { rows: kept, pitch };
  }
  return best;
}

/** What is on tonight, in lamps. Wide has the switch that puts on another one. */
export function Widget({ data, size, now }: WidgetProps<typeof load>) {
  const { movies } = data, on = tonight(movies, now), left = toSee(movies), wide = size === 'wide';
  const title = on ? on.data.title : !movies.length ? 'No movies yet' : left.length ? 'Nothing picked' : 'All seen';
  const more = wide && others(movies, now).length > 0;
  const [w, h] = boxOf(size), room = more ? 244 : w - 36, X = 18 + room / 2;
  const { rows, pitch } = lines(title, room, h - 64, wide ? 3 : 4), high = (rows.length * 9.6 - 2.6) * pitch, spelled = rows.every(inDots);
  const chain = Array.from({ length: 81 }, (_, i) => i - 20), dots = (y: number, odd: number) => chain.filter((i) => (i & 1) === odd).map((i) => [w / 2 + (i - 20) * 9, y] as const);
  return (
    <World says={`${on ? `${on.data.title} is on tonight` : title}${wide && movies.length ? `, ${left.length} still to see` : ''}`} ground="#0C0A08" className="cinema">
      <Scene w={w} h={h}>
        <Art w={w} h={h}>
          {[16, h - 16].map((y) => <g key={y}><Dots at={dots(y, 0)} dot={4.4} color={AMBER} /><Dots at={dots(y, 1)} dot={3.4} color={on ? AMBER : OFF} /></g>)}
          {spelled && rows.map((row, i) => <DotText key={i} text={row} x={X} y={h / 2 - high / 2 + (3.5 + i * 9.6) * pitch} pitch={pitch} color={AMBER} />)}
          {more && <><rect x={282} y={57} width={62} height={62} rx={9} fill="#C9341B" /><DotText text={on ? 'NEXT' : 'PICK'} x={313} y={88} pitch={2.05} color="#FFFFFF" /></>}
        </Art>
        {!spelled && rows.map((row, i) => <Print key={i} x={X} y={h / 2 + (i - (rows.length - 1) / 2) * 22} size={16} color={AMBER}>{brief(row, wide ? 24 : 9)}</Print>)}
        {more && <Press name="pick" does={on ? 'Pick another movie' : 'Pick a movie'} x={313} y={88} w={62} h={62} />}
      </Scene>
    </World>
  );
}
