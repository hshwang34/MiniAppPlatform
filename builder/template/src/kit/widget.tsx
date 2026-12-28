// The page that draws the app's widget for Home and nothing else. It reads, draws once and says that it is done.
// If the person pressed a button on it, the app's own `press` runs first, and the platform saves what it changed.
import { Component, type ReactNode } from 'react';
import { flushSync } from 'react-dom';
import { createRoot } from 'react-dom/client';
import * as own from '../Widget';
import { listen, request, tell, type WidgetSize } from './host';
import './style.css';
import './widget.css';

const MAX_LABEL = 200;
const { load, Widget } = own;
const asked = new URLSearchParams(location.search);
const size: WidgetSize = asked.get('size') === 'wide' ? 'wide' : 'small';
document.documentElement.dataset.size = size;

let failed = false;
let facts: { pieces: Place[]; buttons: object[] } = { pieces: [], buttons: [] };

class Guard extends Component<{ children: ReactNode }, { broken: boolean }> {
  state = { broken: false };
  static getDerivedStateFromError() {
    failed = true;
    return { broken: true };
  }
  render() {
    return this.state.broken ? null : this.props.children;
  }
}

/** Two frames, so that the picture is on the screen. A page that is never shown gets no frame, so it waits a second at most. */
const painted = () => Promise.race([
  new Promise<void>((done) => requestAnimationFrame(() => requestAnimationFrame(() => done()))),
  new Promise<void>((done) => setTimeout(done, 1000)),
]);

/** Runs the app's code for a pressed button. Everything it saves counts at once, or nothing does. */
async function press(name: string) {
  try {
    const act = (own as { press?: (name: string) => unknown }).press;
    if (!act) throw new Error('src/Widget.tsx has a button and no `press`');
    await act(name);
  } catch (error) {
    console.error(error);
    await request('widget/pressed', { failed: true }).catch(() => {});
    return;
  }
  // A refusal is the platform's to tell. The picture is then of what is saved, as always.
  await request('widget/pressed', {}).catch(() => {});
}

interface Place { left: number; top: number; width: number; height: number; round: number }

/** Where something is, in parts of the box, and how round its corners are: 0 is square, 1 a circle or a pill. */
function placeOf(element: Element): Place {
  const box = element.getBoundingClientRect(), W = innerWidth, H = innerHeight;
  const corner = getComputedStyle(element).borderTopLeftRadius, short = Math.min(box.width, box.height);
  const radius = corner.endsWith('%') ? (parseFloat(corner) / 100) * short : parseFloat(corner) || 0;
  return { left: box.left / W, top: box.top / H, width: box.width / W, height: box.height / H, round: short ? Math.min(1, (2 * radius) / short) : 0 };
}

/** The pieces of a widget that doesn't fill its box. Outside them everything is cut away, here as on the phone. */
function cut(root: HTMLElement): Place[] {
  const pieces = [...root.querySelectorAll('[data-piece]')].map(placeOf);
  if (!pieces.length) return [];
  const W = innerWidth, H = innerHeight;
  const path = pieces.map(({ left, top, width, height, round }) => {
    const w = width * W, h = height * H, r = (round * Math.min(w, h)) / 2;
    return `M${left * W + r} ${top * H}h${w - 2 * r}a${r} ${r} 0 0 1 ${r} ${r}v${h - 2 * r}a${r} ${r} 0 0 1 ${-r} ${r}h${2 * r - w}a${r} ${r} 0 0 1 ${-r} ${-r}v${2 * r - h}a${r} ${r} 0 0 1 ${r} ${-r}z`;
  }).join('');
  root.style.clipPath = `path("${path}")`;
  document.documentElement.classList.add('in-pieces');
  return pieces;
}

const buttonsOf = (root: HTMLElement) => [...root.querySelectorAll<HTMLElement>('button[data-press]')]
  .map((button) => ({ name: button.dataset.press ?? '', label: button.getAttribute('aria-label') ?? button.textContent?.trim() ?? '', ...placeOf(button) }));

async function draw() {
  const root = document.getElementById('root')!;
  try {
    listen();
    const pressed = asked.get('press');
    if (pressed !== null) await press(pressed);
    const data = await load();
    flushSync(() => createRoot(root).render(<Guard><Widget data={data} size={size} now={new Date()} /></Guard>));
    await document.fonts.ready;
    const drawn = root.firstElementChild as HTMLElement | null;
    if (drawn && !failed) facts = { pieces: cut(drawn), buttons: buttonsOf(drawn) };
    await painted();
  } catch (error) {
    failed = true;
    console.error(error);
  }
  if (failed) return tell('widget/drawn', { failed: true });
  tell('widget/drawn', { label: (root.firstElementChild?.getAttribute('aria-label') ?? '').slice(0, MAX_LABEL), ...facts });
}

void draw();
