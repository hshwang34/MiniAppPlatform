// A design for the widget Life in Pixels could make for the Board. The real app does not have one yet.
// widget() is what the app draws. boardTile() is the platform's card around it: name, status line and access button.
const daysOf = store => Object.fromEntries([...store.values()].filter(r => r.data.mood).map(r => [r.data.day, r.data.mood]));
const THIS_DAY = '2026-12-22', wday = (d, extra = '') => `class="${d || 'unset'} ${extra}"`;
function widget(days, { small, controls } = {}) {
  const now = days[THIS_DAY];
  if (small) {
    const cells = Array.from({ length: 31 }, (_, i) => { const d = i + 1, c = i + 1, id = `2026-12-${String(d).padStart(2, '0')}`; return `<rect x="${3 + c % 7 * 19}" y="${3 + Math.floor(c / 7) * 19}" width="16" height="16" rx="4" ${wday(days[id], d > 22 ? 'later' : '')}/>${d === 22 ? `<rect x="${c % 7 * 19 + .5}" y="${Math.floor(c / 7) * 19 + .5}" width="21" height="21" rx="6" class="ring"/>` : ''}`; }).join('');
    return `<span class="wg sm"><svg viewBox="0 0 136 98" role="img" aria-label="December, one square a day. Today, ${now || 'not set'}">${cells}</svg></span>`;
  }
  let col = 0; const cells = [], t = new Date(2026, 0, 1);
  for (; t.getFullYear() === 2026; t.setDate(t.getDate() + 1)) {
    const row = (t.getDay() + 6) % 7, id = `2026-${String(t.getMonth() + 1).padStart(2, '0')}-${String(t.getDate()).padStart(2, '0')}`;
    cells.push(`<rect x="${(col * 5.74).toFixed(2)}" y="${row * 11}" width="4.7" height="10" rx="1.4" ${wday(days[id], id > THIS_DAY ? 'later' : '')}/>`); if (row === 6) col++;
  }
  const names = ['Great', 'Good', 'Okay', 'Low', 'Rough'];
  return `<span class="wg ${controls ? 'picks' : ''}"><svg class="weave" viewBox="0 0 304 76" preserveAspectRatio="none" role="img" aria-label="2026, one square a day">${cells.join('')}</svg>${controls ? `<span class="set">${names.map(n => `<i class="sq ${n}"></i>`).join('')}</span>` : `<span class="now"><i class="sq ${now || 'unset'}"></i><span>Today${now ? `, ${now}` : ', not set'}</span></span>`}</span>`;
}
// state: '' (up to date), start, changed, paused, wait (paused, and its data has changed since), broken.
const count = n => n ? `${n} saved ${n === 1 ? 'item' : 'items'}` : 'Nothing saved yet';
function boardTile(days, { state = '', small, live, controls, name = 'Life in Pixels' } = {}) {
  const n = days && Object.keys(days).length;
  const line = { start: 'Starting…', wait: 'Updating…', changed: 'Just changed' }[state] || count(typeof days === 'number' ? days : n);
  const face = typeof days === 'number' ? '' : `<span class="wbox ${state}">${state === 'start' ? '' : state === 'broken' ? '<span class="stop">This widget stopped. Tap to open the app.</span>' : widget(days, { small, controls })}</span>`;
  return `<div class="wt ${small ? 'sm' : 'wide'} ${state} ${face ? '' : 'bare'}"><button class="tap" ${live ? 'data-go="open"' : ''}>${face}<span class="cp"><b>${name}</b><span class="s">${line}</span></span></button><button class="hit" aria-label="Access for ${name}">${icon('access')}</button></div>`;
}
