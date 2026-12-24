// Runs the real built Life in Pixels inside a mockup. It answers the app's bridge calls (records/list, create, update,
// delete) from memory, saves the assistant's changes at once and can take a whole task back, and pins the clock to the sample date.
const NOW = '2026-12-22T17:20:00';
const lipText = id => document.getElementById(id).textContent;

const NOTES = ['Baked bread with Ines. It rose this time.', 'Long walk, cold hands, good soup.', 'Missed the bus and read on the bench instead.', 'Fixed the squeaky door.', 'Slept badly, stayed in.', 'Swam twice.', 'Finished the shelf.', 'Lunch in the sun.', 'Everything took too long.', 'Phone off all evening.'];
function sampleYear() {
  let s = 29; const rnd = () => (s = (s * 16807) % 2147483647) / 2147483647, out = [];
  const names = ['Great', 'Good', 'Okay', 'Low', 'Rough'];
  let last = 1;
  for (let m = 0; m < 12; m++) for (let d = 1; d <= DAYS_IN[m]; d++) {
    if (m === 11 && d > 21) break;
    if (rnd() > .42) { const w = m < 2 ? [1, 3, 3, 3, 1] : m < 8 ? [4, 5, 2, 1, 1] : [2, 4, 3, 2, 1]; let r = rnd() * 12.9; r = Math.min(r, w.reduce((a, b) => a + b) - .01); last = w.findIndex(x => (r -= x) < 0); }
    const day = `2026-${String(m + 1).padStart(2, '0')}-${String(d).padStart(2, '0')}`, note = m === 11 && d === 20 ? NOTES[0] : rnd() < .13 ? NOTES[1 + Math.floor(rnd() * 9)] : '';
    out.push({ day, mood: names[last], ...(note ? { note } : {}) });
  }
  return out;
}
const makeStore = (days = []) => new Map(days.map((data, i) => ['r' + i, { id: 'r' + i, type: 'day', version: 1, createdAt: 0, updatedAt: 0, data }]));

// store: Map of records. tired: the copy that has the sixth mood. Returns { call, commit, drop }.
function runLife(frame, { store, dark, fs = 1, tired = false, onChange = () => {} }) {
  let js = lipText('lip-js'), css = lipText('lip-css');
  const swap = (from, to) => { if (!js.includes(from)) throw Error('Life in Pixels build changed: ' + from); js = js.replace(from, () => to); };
  if (tired) {
    swap('`Low`,`Rough`];function', '`Low`,`Rough`,`Tired`];function');
    swap('Low:0,Rough:0}', 'Low:0,Rough:0,Tired:0}');
    swap('Low:`M4 8Q10 -1 16 8`,', 'Low:`M4 8Q10 -1 16 8`,Tired:`M4 5Q7 1.5 10 5T16 5`,');
    css += '.fill[data-mood=Tired]{background:#e2a0c4}';
  }
  css = css.replaceAll('(prefers-color-scheme:dark)', dark ? 'all' : 'not all').replace(/@font-face\{[^}]*\}/, () => document.querySelector('style').textContent.match(/@font-face\{font-family:"Instrument Sans"[^}]*\}/)[0]);
  let before = null, waiting = new Map(), n = 0, seq = 1000;
  const w = () => frame.contentWindow;
  const toApp = m => w().miniappHost.onmessage?.({ data: JSON.stringify({ jsonrpc: '2.0', ...m }) });
  const write = f => { f(); onChange(store); };
  const answer = {
    'records/list': () => ({ records: [...store.values()].reverse() }), 'records/get': p => store.get(p.id),
    'records/create': p => { const r = { id: 'n' + ++seq, type: p.type, version: 1, createdAt: 0, updatedAt: 0, data: p.data }; write(() => store.set(r.id, r)); return r; },
    'records/update': p => { const r = { ...store.get(p.id), version: p.expectedVersion + 1, data: p.data }; write(() => store.set(r.id, r)); return r; },
    'records/delete': p => { write(() => store.delete(p.id)); return { id: p.id }; },
  };
  window.__lip ||= new Map(); const key = 'h' + Math.random().toString(36).slice(2);
  window.__lip.set(key, text => {
    const m = JSON.parse(text);
    if (m.method?.startsWith('records/')) { const result = answer[m.method](m.params); Promise.resolve().then(() => toApp({ id: m.id, result })); }
    else if (m.result && waiting.has(m.id)) { waiting.get(m.id)(m.result.content[0].text); waiting.delete(m.id); }
    else if (m.method === 'notifications/initialized') ready();
  });
  let ready; const started = new Promise(r => ready = r);
  frame.srcdoc = `<!doctype html><html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>Life in Pixels</title><style>${css}
html{font-size:${fs * 100}%;scrollbar-width:none}::-webkit-scrollbar{display:none}</style><script>{const R=Date,T=new R('${NOW}').getTime();window.Date=class extends R{constructor(...a){a.length?super(...a):super(T)}static now(){return T}}}
window.miniappHost={postMessage:t=>parent.__lip.get('${key}')(t),onmessage:null}<\/script></head><body><div id="root"></div><script type="module">${js}<\/script></body></html>`;
  return {
    started,
    async call(name, args) { await started; const id = 't' + ++n; return new Promise(r => { waiting.set(id, r); toApp({ id, method: 'tools/call', params: { name, arguments: args } }); }); },
    // One task: everything the assistant does for one request. Undo puts back all of it.
    async task(f) { await started; before = new Map(store); await f(store); onChange(store); toApp({ method: 'notifications/records/changed' }); },
    undo() { if (!before) return; store.clear(); before.forEach((v, k) => store.set(k, v)); before = null; onChange(store); toApp({ method: 'notifications/records/changed' }); },
  };
}
