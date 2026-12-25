// The page that draws one widget and nothing else. It is the same component, styles and data as in the app.
import { createRoot } from 'react-dom/client';
import { flushSync } from 'react-dom';
import './base.css';
import './app.css';
import { Widget } from './Widget';

interface Job { mark: string; items: { data: Record<string, unknown> }[] }
const host = (window as unknown as { host: { ready(label: string): void; tick(n: number): void } }).host;

const job: Job = await (await fetch('./state.json')).json();
// Every example is from around this day. The product would pass the real time.
const now = new Date(2026, 6, 15, 8, 0, 0);
for (const { data } of job.items) for (const [key, value] of Object.entries(data)) {
  if (typeof value === 'string' && value.startsWith('now+')) data[key] = new Date(now.getTime() + Number(value.slice(4)) * 1000).toISOString();
}
const only = document.createElement('style');
only.textContent = 'html,body{margin:0;overflow:hidden}.glance{width:100vw;max-height:none;border-radius:0}*{transition:none!important;animation:none!important}'
  + `#mark{position:fixed;left:0;right:0;top:100vw;height:16px;background:${job.mark}}`;
document.head.append(only);
const root = createRoot(document.getElementById('root')!);
flushSync(() => root.render(<Widget items={job.items as never} now={now} />));
await document.fonts.ready;
// A strip below the picture in a color of its own. The platform takes a picture only when it sees this job's color.
const mark = document.createElement('div');
mark.id = 'mark';
document.body.append(mark);
host.ready(document.querySelector('.glance')?.getAttribute('aria-label') ?? '');
