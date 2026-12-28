import './world.css';
import { Art, boxOf, brief, Press, Print, Scene, Segments, segmentsWide, sized, World } from './kit/draw';
import { records, type Saved, type WidgetProps } from './kit/host';

export const world = 'a cheap kitchen timer with an LCD';

type Kind = 'green' | 'white' | 'oolong' | 'black' | 'herbal';
interface Tea { name: string; minutes: number; kind?: Kind }
interface Brew { tea: string; endsAt: string; minutes?: number; kind?: Kind }
/** What can be started. The first four stand on the keys. */
const USUAL: Tea[] = [{ name: 'Green tea', minutes: 2, kind: 'green' }, { name: 'White tea', minutes: 4, kind: 'white' }, { name: 'Oolong', minutes: 3, kind: 'oolong' }, { name: 'Black tea', minutes: 4, kind: 'black' }];
const onList = (teas: Saved<Tea>[]) => (teas.length ? teas.map((tea) => ({ tea: tea.data })) : USUAL.map((tea) => ({ tea })));
type Cup = { state: 'empty'; last?: Brew } | { state: 'brewing' | 'ready'; brew: Brew };
/** A tea counts as ready for half an hour. After that the timer is free again. */
function cup(brews: Saved<Brew>[], now: Date): Cup {
  const last = [...brews].sort((a, b) => b.createdAt - a.createdAt)[0]?.data;
  if (!last) return { state: 'empty' };
  const left = Date.parse(last.endsAt) - now.getTime();
  return left > 0 ? { state: 'brewing', brew: last } : left > -30 * 60_000 ? { state: 'ready', brew: last } : { state: 'empty', last };
}
const clock = (seconds: number) => `${Math.floor(seconds / 60)}:${String(Math.round(seconds % 60)).padStart(2, '0')}`;
const timeOf = (moment: string) => new Date(moment).toLocaleTimeString([], { hour: 'numeric', minute: '2-digit' });

export async function load() {
  const [brews, teas] = await Promise.all([records.all<Brew>('brew'), records.all<Tea>('tea')]);
  return { brews, teas };
}

/** Starts the tea on the key. */
export async function press(name: string) {
  const tea = onList(await records.all<Tea>('tea')).map((entry) => entry.tea).find((t) => t.name === name);
  if (!tea) throw new Error('That tea is no longer on the list.');
  await records.create<Brew>('brew', { tea: tea.name, kind: tea.kind ?? 'black', minutes: tea.minutes, endsAt: new Date(Date.now() + tea.minutes * 60_000).toISOString() });
}

const ON = '#1D2014', OFF = '#ABAE8E';

/** When the tea is ready, on the display, and a key that starts the usual one. Wide has a key for each of four teas. */
export function Widget({ data, size, now }: WidgetProps<typeof load>) {
  const state = cup(data.brews, now), wide = size === 'wide';
  const [ready = '', half = ''] = state.state === 'empty' ? [] : timeOf(state.brew.endsAt).split(/\s+/);
  const teas = onList(data.teas).map((entry) => entry.tea);
  const last = state.state === 'empty' ? state.last?.tea : state.brew.tea;
  const usual = teas.find((t) => t.name === last) ?? teas[0];
  const idle = state.state === 'empty';
  const says = idle ? `No tea brewing${usual ? `, ${usual.name} takes ${usual.minutes} minutes` : ''}` : `${state.brew.tea} ${state.state === 'brewing' ? 'is ready at' : 'has been ready since'} ${ready} ${half}`.trim();
  const time = !idle ? ready : usual ? clock(usual.minutes * 60) : '0:00';
  const above = idle ? 'STEEP FOR' : state.state === 'brewing' ? 'READY AT' : 'READY SINCE';
  const digits = /^\d?\d:\d\d$/.test(time) ? time.padStart(5, ' ') : '  :  ', w = 28, dw = segmentsWide('88:88', w, 6.4);
  const [W, H] = boxOf(size), high = wide ? 56 : Math.min(56, H - 96), up = wide ? (H - high) / 2 : (H - high - 86) / 2 + 27;
  const tea = idle ? usual?.name ?? 'NO TEAS' : state.brew.tea;
  const under = brief(tea.toUpperCase(), 14);
  return (
    <World says={says} ground="#B9BC9C" className="lcd">
      <Scene w={W} h={H}>
        <Art w={W} h={H}>
          <Segments text={digits} x={(wide ? 92 : 85) - dw / 2} y={up} w={w} h={high} gap={6.4} on={ON} off={OFF} />
          {wide ? <path d="M182 -500V676" stroke={ON} strokeWidth={2} /> : null}
        </Art>
        <Print x={wide ? 20 : 15} y={up - (wide ? 22 : 15)} size={13} align="left">{above}</Print>
        {half && <Print x={wide ? 164 : 155} y={up - (wide ? 22 : 15)} size={13} align="right">{half}</Print>}
        {wide ? (
          <>
            <Print x={20} y={up + high + 22} size={sized(under, 144, 14, 0.66)} align="left">{under}</Print>
            {teas.slice(0, 4).map((t, i) => {
              const name = brief(t.name.toUpperCase(), 9);
              return <Press key={t.name} name={t.name} does={`Start ${t.name}`} x={232 + (i % 2) * 80} y={H / 2 - 32 + Math.floor(i / 2) * 64} w={72} h={56} className={!idle && t.name === state.brew.tea ? 'key held' : 'key'}><Print x={36} y={28} size={sized(name, 62, 13, 0.62)}>{name}</Print></Press>;
            })}
          </>
        ) : state.state === 'brewing' || !usual ? <Print x={85} y={up + high + 28} size={sized(under, 140, 15, 0.66)}>{under}</Print>
          : <Press name={usual.name} does={`Start ${usual.name}`} x={85} y={up + high + 31} w={142} h={44} className="key"><Print x={70} y={22} size={sized(under, 122, 14, 0.66)}>{brief(usual.name.toUpperCase(), 14)}</Print></Press>}
      </Scene>
    </World>
  );
}
