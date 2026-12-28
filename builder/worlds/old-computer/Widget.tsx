import './world.css';
import { format } from 'date-fns';
import { boxOf, brief, Press, Print, Scene, sized, World } from './kit/draw';
import { records, type Saved, type WidgetProps } from './kit/host';

export const world = 'a dialog on an old computer';

interface Person { name: string; turns?: string[] }
const dayOf = (date: Date) => format(date, 'yyyy-MM-dd');
const last = (person: Person) => person.turns?.at(-1) ?? '';
/** Whoever did it longest ago is up. */
const queue = (people: Saved<Person>[]) => [...people].sort((a, b) => last(a.data).localeCompare(last(b.data)) || (a.data.turns?.length ?? 0) - (b.data.turns?.length ?? 0) || a.createdAt - b.createdAt);
const withTurn = (person: Saved<Person>, day: string): Person => ({ ...person.data, turns: [...person.data.turns ?? [], day].slice(-50) });

export async function load() {
  return { people: await records.all<Person>('person') };
}

/** Whoever is up did it. */
export async function press(name: string) {
  const person = (await records.all<Person>('person')).find((p) => p.id === name);
  if (!person) throw new Error('That person is gone.');
  await records.update(person, withTurn(person, dayOf(new Date())));
}

/** A window of that computer, at a place and size in the units of the scene. */
const Win = ({ x, y, w, h, title, front, children }: { x: number; y: number; w: number; h: number; title: string; front?: boolean; children?: React.ReactNode }) => (
  <div className={front ? 'win front' : 'win'} style={{ '--x': x, '--y': y, '--w2': w, '--h2': h } as React.CSSProperties}>
    <div className="bar" /><Print x={11} y={14} size={13} align="left" color="#FFFFFF">{title}</Print>{children}
  </div>
);

/** The computer asks whether it is done. Wide is its desktop, with whoever comes next waiting behind. */
export function Widget({ data, size }: WidgetProps<typeof load>) {
  const [up, ...others] = queue(data.people), wide = size === 'wide', then = others.slice(0, 2);
  const says = up ? `${up.data.name} is up${wide && then.length ? `, then ${then.map((p) => p.data.name).join(' and ')}` : ''}` : 'Nobody takes turns yet';
  const [W, H] = boxOf(size), h = wide ? 126 : Math.min(H - 20, 130), w = wide ? 214 : 150;
  const x = wide && then.length ? 20 : (W - w) / 2, y = wide && then.length ? 34 : (H - h) / 2;
  const ask = up ? `It’s ${brief(up.data.name, 10)}’s turn.` : 'Nobody is here.';
  return (
    <World says={says} ground="#1F7A7A" className="desk">
      <Scene w={W} h={H}>
        {wide && [...then].reverse().map((p, i) => { const back = then.length - i; return <Win key={p.id} x={x + back * 52} y={y - back * 13} w={w} h={h} title=""><Print x={w - 24} y={14} size={13} align="right" color="#FFFFFF">{brief(p.data.name, 5)}</Print></Win>; })}
        <Win x={x} y={y} w={w} h={h} title="Whose turn" front>
          <Print x={w / 2} y={(24 + h - 60) / 2 + 2} size={sized(ask, w - 22, wide ? 20 : 17, 0.52)}>{ask}</Print>
          {up ? <Press name={up.id} does={`${up.data.name} did it`} x={w / 2} y={h - 36} w={wide ? 104 : 96} h={44} className="ok"><Print x={0} y={0} size={15}>Done</Print></Press> : <Print x={w / 2} y={h - 36} size={14}>Add someone.</Print>}
        </Win>
      </Scene>
    </World>
  );
}
