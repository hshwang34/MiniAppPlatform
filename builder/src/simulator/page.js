const $ = (id) => document.getElementById(id);
const IDEAS = [
  'A list of shared groceries for three roommates that shows who owes whom',
  'A small calendar where I color each day by my mood, so my year becomes one picture',
  'Help me keep my plants alive. I always forget which one needs water',
];

let state;
/** What is in the phone: a draft or a finished app. What they look at is what a message changes. */
let view;
let look; // undefined is a blue draft
let screen, point, pointing = false;
let photos = [];
let frame, frameKey;
let toastTimer;

function h(tag, props = {}, ...children) {
  const element = document.createElement(tag);
  for (const [name, value] of Object.entries(props)) {
    if (name.startsWith('on')) element.addEventListener(name.slice(2), value);
    else if (name === 'class') element.className = value;
    else if (value === true) element.setAttribute(name, '');
    else if (value !== undefined && value !== false) element.setAttribute(name, value);
  }
  element.append(...children.filter((c) => c !== undefined && c !== false && c !== ''));
  return element;
}

function toast(text) {
  $('toast').textContent = text;
  clearTimeout(toastTimer);
  toastTimer = setTimeout(() => { $('toast').textContent = ''; }, 5000);
}

async function post(path, body = {}) {
  let answer;
  try {
    answer = await fetch(path, { method: 'POST', headers: { 'content-type': 'application/json' }, body: JSON.stringify(body) });
  } catch {
    toast('The helper program has stopped. Start it again with: npm run simulate -- --continue');
    return undefined;
  }
  const result = await answer.json();
  if (answer.ok) return result;
  toast(result.problem);
  return undefined;
}

const seconds = (n) => (n < 60 ? `${n.toFixed(n < 10 ? 1 : 0)} s` : `${Math.floor(n / 60)} min ${Math.round(n % 60)} s`);
const money = (n) => (n < 0.01 ? 'under 1 cent' : `$${n.toFixed(2)}`);
/** The AI marks button names with **two stars**. */
const bold = (text) => text.split(/\*\*(.+?)\*\*/).map((part, i) => (i % 2 ? h('strong', {}, part) : part));
const same = (a, b) => a?.kind === b?.kind && a?.id === b?.id;
const draftOf = (id) => state.versions.find((v) => v.id === id) ?? state.early.find((v) => v.id === id);
const modelName = (id) => state.models.find((m) => m.id === id)?.name ?? id;

/** Loads behind what is shown and then takes its place, so nothing flashes white. */
async function showView() {
  const kind = view?.kind;
  const phone = $('phone');
  phone.classList.add('lines');
  if (kind) phone.dataset.kind = kind;
  const early = kind === 'draft' ? state.early.find((v) => v.id === view.id) : undefined;
  const key = kind === 'draft' ? `${view.id} ${early?.n ?? ''} ${look ?? ''}` : kind ? `app ${view.id} ${view.data ?? ''} ${view.turn ?? 0}` : undefined;
  if (key === frameKey) return;
  frameKey = key;
  setPointing(false);
  let url = kind === 'draft' ? `/draft/${view.id}?look=${look ?? ''}&n=${early?.n ?? ''}#${encodeURIComponent(screen ?? '')}` : undefined;
  if (kind === 'app') {
    url = (await post('/open', { number: view.id, data: view.data ?? 'keep' }))?.url;
    if (view.data) [view.data, frameKey] = [undefined, `app ${view.id}  ${view.turn}`];
  }
  if (!url) return;
  const next = h('iframe', { title: kind === 'app' ? 'The finished app' : 'The draft', sandbox: kind === 'app' ? 'allow-scripts allow-same-origin allow-forms' : 'allow-scripts', src: url });
  frame = next;
  next.addEventListener('load', () => {
    if (frame !== next) return next.remove();
    for (const other of phone.querySelectorAll('iframe')) if (other !== next) other.remove();
    next.dataset.shown = '';
    $('blank').hidden = true;
  });
  phone.append(next);
}

addEventListener('message', async (event) => {
  if (!frame || event.source !== frame.contentWindow) return;
  if (view.kind === 'app') {
    if (typeof event.data?.bridge !== 'string') return;
    const { origin, source } = event;
    const result = await post('/bridge', { number: view.id, text: event.data.bridge });
    if (typeof result?.reply === 'string') source.postMessage({ bridge: result.reply }, origin);
    return;
  }
  if (typeof event.data?.screen !== 'string') return;
  screen = event.data.screen;
  point = typeof event.data.part === 'string' ? { part: event.data.part, text: String(event.data.text) } : undefined;
  if (point) {
    $('toast').textContent = '';
    setPointing(false, true);
    $('message').focus();
  }
  renderComposer();
  renderUnder();
});

function setPointing(on, keep = false) {
  pointing = on;
  if (!keep) point = undefined;
  if (view?.kind === 'draft') frame?.contentWindow?.postMessage({ pointing: on, keep }, '*');
}

function open(next) {
  if (!same(view, next)) [screen, point] = next.kind === view?.kind && next.follows ? [screen, undefined] : [undefined, undefined];
  view = next;
  render();
}

function tile(v) {
  return h('button', { class: 'tile lines', 'data-key': `tile ${v.id}`, 'aria-pressed': String(same(view, { kind: 'draft', id: v.id })), onclick: () => { open({ kind: 'draft', id: v.id }); tab('app'); } },
    h('b', {}, `${v.id} ${v.name}`), v.description ? h('span', {}, v.description) : 'Still being drawn');
}

function entry(e) {
  if (e.who === 'you') return h('div', { class: 'you' }, e.about ? h('small', {}, `About “${e.about}”`) : '', e.text, e.photos ? h('small', {}, `${e.photos} ${e.photos === 1 ? 'photo' : 'photos'}`) : '');
  const running = e.who === 'build' && e.seconds === undefined && !e.problem;
  const parts = [e.firstSeconds !== undefined && `Seen after ${seconds(e.firstSeconds)}`, e.seconds !== undefined && `done in ${seconds(e.seconds)}`, e.usd !== undefined && money(e.usd), e.model && modelName(e.model)].filter(Boolean).join(', ');
  return h('div', { class: `ai${e.problem ? ' problem' : ''}` },
    h('p', {}, ...bold(e.text)),
    e.versions?.length ? h('div', { class: 'tiles' }, ...e.versions.map((id) => tile(draftOf(id)))) : '',
    e.steps?.length ? h('ul', { class: `steps${e.built ? ' done' : ''}`, 'data-end': true }, ...e.steps.map((s) => h('li', {}, s))) : '',
    running ? h('p', { class: 'wait' }, 'Building for ', h('span', { 'data-since': state.building }), '. You can keep changing the draft.') : '',
    running ? h('div', {}, h('button', { 'data-key': 'stop build', onclick: () => post('/stop', { what: 'building' }) }, 'Stop building')) : '',
    e.built ? h('button', { class: 'finished', 'data-key': `built ${e.built}`, onclick: () => { open({ kind: 'app', id: e.built }); tab('app'); } }, `Open version ${e.built}`) : '',
    parts ? h('span', { class: 'meta' }, parts.charAt(0).toUpperCase() + parts.slice(1)) : '');
}

function renderTalk() {
  const talk = $('talk');
  const atEnd = talk.scrollHeight - talk.scrollTop - talk.clientHeight < 80;
  const count = talk.childElementCount;
  const now = state.log.length ? state.log.map(entry) : [h('div', { class: 'start' },
    h('h2', {}, 'What should your app do?'),
    h('p', {}, 'Say it in your own words. You get a blue draft first and can change it as often as you like. The real app is only made when you say so.'),
    h('div', { class: 'ideas' }, ...IDEAS.map((idea) => h('button', { onclick: () => { $('message').value = idea; $('message').focus(); renderComposer(); } }, idea))))];
  if (state.drawing) {
    now.push(h('div', { class: 'ai' },
      state.early[0] ? h('p', {}, state.early[0].say) : '',
      state.early.length ? h('div', { class: 'tiles' }, ...state.early.map(tile)) : '',
      h('p', { class: 'wait' }, state.early.length ? 'Still writing the rest, ' : 'Drawing, ', h('span', { 'data-since': state.drawing }))));
  }
  talk.replaceChildren(...now);
  for (const list of talk.querySelectorAll('[data-end]')) list.scrollTop = list.scrollHeight;
  if (atEnd || talk.childElementCount > count) talk.scrollTop = talk.scrollHeight;
}

function renderComposer() {
  const app = view?.kind === 'app';
  $('about').hidden = !point;
  if (point) $('about').replaceChildren(h('span', {}, `About “${point.text}”`), h('button', { type: 'button', onclick: () => { setPointing(false); renderComposer(); renderUnder(); } }, 'Remove'));
  $('message').placeholder = !state.log.length ? 'Describe your app' : app ? 'What should change in the finished app?' : 'What should change?';
  const stopping = !app && state.drawing;
  $('send').textContent = stopping ? 'Stop' : 'Send';
  $('send').disabled = !stopping && (!$('message').value.trim() || (app && !!state.building));
  document.querySelector('.photo').hidden = app;
  document.querySelector('.photo span').textContent = photos.length ? `${photos.length} added` : 'Add photos';
  $('hint').textContent = app ? 'Changes the real app. Takes minutes' : view ? `Changes ${view.id}` : '';
}

function renderUnder() {
  const draft = view?.kind === 'draft' && draftOf(view.id);
  $('under').replaceChildren(...(draft ? [
    h('span', {}, `Draft ${draft.id}, ${draft.name}`),
    h('button', { 'data-key': 'point', 'aria-pressed': String(pointing), onclick: () => { setPointing(!pointing); renderComposer(); renderUnder(); if (pointing) toast('Now click the part you mean.'); } }, 'Point at something'),
  ] : view?.kind === 'app' ? [
    h('span', {}, `Real app, version ${view.id}`),
    ...[['examples', 'Use example items'], ['empty', 'Start empty']].map(([data, name]) => h('button', { 'data-key': data, onclick: () => { view = { ...view, data, turn: (view.turn ?? 0) + 1 }; void showView(); } }, name)),
  ] : []));
}

function renderSide() {
  // While the next draft is being written, this keeps what is agreed so far.
  const now = view?.kind === 'draft' ? state.versions.find((v) => v.id === view.id) ?? state.versions.find((v) => v.id === state.current) : undefined;
  const before = now?.from ? state.versions.find((v) => v.id === now.from) : undefined;
  const known = new Set(before ? [...before.app.statements, ...before.app.assumptions].map((l) => l.text) : []);
  const lines = (list) => h('ul', { class: 'does' }, ...list.map((l) => h('li', { class: before && !known.has(l.text) ? 'new' : '' }, before && !known.has(l.text) ? `New: ${l.text}` : l.text)));
  const pick = (kind, id, name, small) => h('li', {}, h('button', { 'data-key': `${kind} ${id}`, 'aria-pressed': String(same(view, { kind, id })), onclick: () => open({ kind, id }) }, name, small ? h('small', {}, small) : ''));
  $('side').replaceChildren(
    state.built.length ? h('section', {}, h('h3', {}, 'Finished app'), h('ul', { class: 'versions' }, ...state.built.toReversed().map((b) => pick('app', b.number, `${b.name}, version ${b.number}`)))) : '',
    state.versions.length ? h('section', {}, h('h3', {}, 'Drafts'), h('ul', { class: 'versions' }, ...state.versions.toReversed().map((v) => pick('draft', v.id, `${v.id} ${v.name}`, v.from ? `From ${v.from}` : '')))) : '',
    now ? h('section', {}, h('h3', {}, 'Look'), h('div', { class: 'looks' }, ...[{ name: 'Blue draft' }, ...state.looks].map((l) => h('button', { 'data-key': `look ${l.id}`, 'aria-pressed': String(look === l.id), onclick: () => { look = l.id; render(); } }, l.name)))) : '',
    now ? h('section', {}, h('h3', {}, 'What it will do'), h('p', { class: 'side-note' }, now.app.summary), lines(now.app.statements), now.app.assumptions.length ? h('h3', {}, 'Guesses') : '', now.app.assumptions.length ? lines(now.app.assumptions) : '') : '',
    now ? h('section', { class: 'go' }, h('button', { class: 'main', 'data-key': 'build', disabled: !!state.building || !!state.drawing, onclick: () => build(now.id) }, state.building ? 'Building' : 'Build it'),
      h('p', { class: 'side-note' }, `Makes the real app from ${now.id}${look ? '' : ' in the look “Plain”'}. Takes some minutes.`)) : '',
  );
}

function render() {
  if (!state) return;
  const key = document.activeElement?.dataset?.key;
  $('spent').textContent = state.usd ? `${money(state.usd)} so far` : '';
  for (const [id, chosen] of [['draft-model', state.draftModel], ['build-model', state.buildModel]]) {
    if (!$(id).options.length) $(id).append(...state.models.map((m) => h('option', { value: m.id }, m.name)));
    $(id).value = chosen;
  }
  renderTalk();
  renderComposer();
  renderUnder();
  renderSide();
  void showView();
  tick();
  if (key && document.activeElement === document.body) document.querySelector(`[data-key="${CSS.escape(key)}"]`)?.focus();
}

function tick() {
  for (const e of document.querySelectorAll('[data-since]')) e.textContent = seconds(Math.floor((Date.now() - e.dataset.since) / 1000)).replace('.0', '');
}

function tab(name) {
  document.querySelector('main').dataset.tab = name;
  for (const b of document.querySelectorAll('[data-tab]')) if (b.tagName === 'BUTTON') b.setAttribute('aria-pressed', String(b.dataset.tab === name));
  fit();
}

function fit() {
  const room = $('room'), scale = Math.min(1, (room.clientHeight - 28) / 860, (room.clientWidth - 28) / 412);
  $('phone').style.transform = `scale(${scale}) translateX(-50%)`;
}

async function send() {
  const text = $('message').value.trim();
  const app = view?.kind === 'app';
  if (!app && state.drawing) return void post('/stop', { what: 'drawing' });
  if (!text || (app && state.building)) return;
  const data = await Promise.all(photos.map(async (file) => ({ type: file.type, data: await new Promise((done) => {
    const reader = new FileReader();
    reader.onload = () => done(reader.result.split(',')[1]);
    reader.readAsDataURL(file);
  }) })));
  const sent = app ? await post('/change-app', { text })
    : await post('/say', { text, look: look ?? null, photos: data, ...(view ? { at: view.id, ...(screen ? { screen } : {}), ...(point ? { part: point.part, about: point.text } : {}) } : {}) });
  if (!sent) return;
  $('message').value = '';
  photos = [];
  setPointing(false);
  renderComposer();
}

async function build(id) {
  if (await post('/build', { at: id, look: look ?? null })) tab('chat');
}

function receive(next) {
  const last = state;
  state = next;
  if (!last) {
    look = state.look;
    view = state.built.length ? { kind: 'app', id: state.built.at(-1).number } : state.current ? { kind: 'draft', id: state.current } : undefined;
  } else {
    const drafts = [...state.early, ...state.versions.filter((v) => !last.versions.some((o) => o.id === v.id))];
    const isNew = drafts.find((d) => !last.early.some((e) => e.id === d.id) && !last.versions.some((v) => v.id === d.id));
    // Follows the first new draft, and leaves the choice alone while the others arrive.
    if (isNew && (!last.early.length || !view)) open({ kind: 'draft', id: isNew.id, follows: true });
    // A new draft can be taken back when the check finds a mistake.
    if (view?.kind === 'draft' && !draftOf(view.id)) view = state.current ? { kind: 'draft', id: state.current } : undefined;
    if (state.look !== last.look && state.look) look = state.look;
    const made = state.built.at(-1);
    if (made && state.built.length > last.built.length) view = { kind: 'app', id: made.number };
  }
  render();
}

const events = new EventSource('/events');
events.onmessage = (event) => receive(JSON.parse(event.data));
$('composer').addEventListener('submit', (event) => { event.preventDefault(); void send(); });
$('message').addEventListener('input', renderComposer);
$('message').addEventListener('keydown', (event) => {
  if (event.key !== 'Enter' || event.shiftKey || event.isComposing) return;
  event.preventDefault();
  if (!state.drawing || view?.kind === 'app') void send();
});
$('photos').addEventListener('change', (event) => {
  photos = [...event.target.files].slice(0, 5);
  event.target.value = '';
  renderComposer();
});
$('draft-model').addEventListener('change', (event) => post('/models', { draft: event.target.value }));
$('build-model').addEventListener('change', (event) => post('/models', { build: event.target.value }));
for (const b of document.querySelectorAll('.tabs button')) b.addEventListener('click', () => tab(b.dataset.tab));
$('note-open').addEventListener('click', () => {
  $('note-where').textContent = view?.kind === 'draft' ? `About draft ${view.id}${screen ? `, screen “${screen}”` : ''}. Claude reads these notes later.` : view ? `About version ${view.id} of the real app. Claude reads these notes later.` : 'Claude reads these notes later.';
  $('note').showModal();
});
$('note-save').addEventListener('click', async (event) => {
  event.preventDefault();
  const text = $('note-text').value.trim();
  if (!text || !await post('/note', { text, ...(view ? { at: view.kind === 'app' ? `app ${view.id}` : view.id } : {}), ...(screen && view?.kind === 'draft' ? { screen } : {}) })) return;
  $('note-text').value = '';
  $('note').close();
  toast('Note saved');
});
new ResizeObserver(fit).observe($('room'));
setInterval(tick, 1000);
