// The page that draws the app's widget for Home and nothing else. It reads, draws once and says that it is done.
import { Component, type ReactNode } from 'react';
import { flushSync } from 'react-dom';
import { createRoot } from 'react-dom/client';
import { load, Widget } from '../Widget';
import { listen, tell, type WidgetSize } from './host';
import './style.css';
import './widget.css';

const MAX_LABEL = 200;
const size: WidgetSize = new URLSearchParams(location.search).get('size') === 'wide' ? 'wide' : 'small';
document.documentElement.dataset.size = size;

let failed = false;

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

async function draw() {
  const root = document.getElementById('root')!;
  try {
    listen();
    const data = await load();
    flushSync(() => createRoot(root).render(<Guard><Widget data={data} size={size} now={new Date()} /></Guard>));
    await document.fonts.ready;
    await painted();
  } catch (error) {
    failed = true;
    console.error(error);
  }
  if (failed) return tell('widget/drawn', { failed: true });
  tell('widget/drawn', { label: (root.firstElementChild?.getAttribute('aria-label') ?? '').slice(0, MAX_LABEL) });
}

void draw();
