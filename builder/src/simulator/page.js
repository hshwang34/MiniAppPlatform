const $ = (id) => document.getElementById(id);
/** People start with a wish. The first ones are only a beginning, to finish in their own words. */
const STARTS = ['I keep forgetting ', 'I want to look back on ', 'I want to count ', 'Something fun with '];
const IDEAS = [
  'Something for my plants',
  'A mood a day, so my year becomes one picture',
  'Shared groceries for three roommates that show who owes whom',
];

let state;
/** What is in the phone: a draft or a finished app. What they look at is what a message changes. */
let view;
let screen,
  point,
  pointing = false;
/** What goes with the next message: each a JPEG and an address to show it. */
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
  toastTimer = setTimeout(() => {
    $('toast').textContent = '';
  }, 5000);
}

async function post(path, body = {}) {
  let answer;
  try {
    answer = await fetch(path, {
      method: 'POST',
      headers: { 'content-type': 'application/json' },
      body: JSON.stringify(body),
    });
  } catch {
    toast('The helper program has stopped. Start it again with: npm run simulate -- --continue');
    return undefined;
  }
  const result = await answer.json();
  if (answer.ok) return result;
  toast(result.problem);
  return undefined;
}

const seconds = (n) =>
  n < 60 ? `${n.toFixed(n < 10 ? 1 : 0)} s` : `${Math.floor(n / 60)} min ${Math.round(n % 60)} s`;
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
  const look = kind === 'draft' && Object.values(state.versions.find((v) => v.id === view.id)?.look ?? {}).join('-');
  const key =
    kind === 'draft'
      ? `${view.id} ${early?.n ?? ''} ${look}`
      : kind
        ? `app ${view.id} ${view.data ?? ''} ${view.turn ?? 0}`
        : undefined;
  if (key === frameKey) return;
  frameKey = key;
  setPointing(false);
  let url =
    kind === 'draft'
      ? `/draft/${view.id}?look=${look}&n=${early?.n ?? ''}#${encodeURIComponent(screen ?? '')}`
      : undefined;
  if (kind === 'app') {
    url = (await post('/open', { number: view.id, data: view.data ?? 'keep' }))?.url;
    if (view.data) [view.data, frameKey] = [undefined, `app ${view.id}  ${view.turn}`];
  }
  if (!url) return;
  const next = h('iframe', {
    title: kind === 'app' ? 'The finished app' : 'The draft',
    sandbox: kind === 'app' ? 'allow-scripts allow-same-origin allow-forms' : 'allow-scripts',
    src: url,
  });
  frame = next;
  next.addEventListener('load', () => {
    if (frame !== next) return next.remove();
    for (const other of phone.querySelectorAll('iframe')) if (other !== next) other.remove();
    next.dataset.shown = '';
    $('blank').hidden = true;
  });
  phone.append(next);
}

/** What the app gets that is no reply. It waits until every reply is delivered, because a ticket always comes first. */
let posting = 0;
let pushed = [];
function deliver() {
  if (posting) return;
  for (const { number, text } of pushed.splice(0)) {
    if (view?.kind === 'app' && view.id === number && frame)
      frame.contentWindow?.postMessage({ bridge: text }, new URL(frame.src).origin);
  }
}

/** Stands in for the platform's own question. Its words come from the platform's catalog, and the app draws none of it. */
function renderAsking() {
  const ask = view?.kind === 'app' && state.asking?.number === view.id ? state.asking : undefined;
  const form = $('asking'),
    key = ask ? JSON.stringify(ask) : '';
  form.hidden = !ask;
  if (form.dataset.key === key) return;
  form.dataset.key = key;
  if (!ask) return form.replaceChildren();
  const answer = (what) => () =>
    post('/access', {
      number: ask.number,
      answer: what,
      ...(what === 'allow' && ask.ticks.length
        ? { operations: [...form.querySelectorAll('input:checked')].map((box) => box.value) }
        : {}),
    });
  const yes = h(
    'button',
    { type: 'button', class: ask.main === 'yes' ? 'main' : '', onclick: answer('allow') },
    ask.yes,
  );
  const no = h(
    'button',
    { type: 'button', class: ask.main === 'no' ? 'main' : '', onclick: answer('not_now') },
    ask.no,
  );
  form.replaceChildren(
    h('h2', { id: 'asking-title' }, ask.title),
    ...ask.ticks.map(({ operation, title }) =>
      h(
        'label',
        {},
        h('input', {
          type: 'checkbox',
          value: operation,
          checked: true,
          onchange: () => {
            yes.disabled = !form.querySelector('input:checked');
          },
        }),
        title,
      ),
    ),
    ...ask.addresses.map((address) => h('p', { class: 'address' }, address)),
    ...ask.lines.map((line) => h('p', {}, line)),
    ...(ask.says ? [h('p', {}, h('em', {}, 'The app says:'), ` "${ask.says}"`)] : []),
    h('div', { class: 'ends' }, no, yes),
  );
}

addEventListener('message', async (event) => {
  if (!frame || event.source !== frame.contentWindow) return;
  if (view.kind === 'app') {
    if (typeof event.data?.bridge !== 'string') return;
    const { origin, source } = event;
    posting++;
    try {
      const result = await post('/bridge', { number: view.id, text: event.data.bridge });
      if (typeof result?.reply === 'string') source.postMessage({ bridge: result.reply }, origin);
    } finally {
      posting--;
      deliver();
    }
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
  if (!same(view, next))
    [screen, point] = next.kind === view?.kind && next.follows ? [screen, undefined] : [undefined, undefined];
  view = next;
  render();
}

/** A small picture of a page the AI drew. Nothing in it can be tapped. */
const small = (title, src) =>
  h('div', { class: 'window' }, h('iframe', { title, sandbox: 'allow-scripts', tabindex: -1, src }));

function tile(v) {
  return h(
    'div',
    { class: 'tile lines', 'data-draft': v.id, 'data-chosen': same(view, { kind: 'draft', id: v.id }) },
    small(`Draft ${v.id}`, `/draft/${v.id}?${v.look ? Object.values(v.look).join('-') : 'early'}`),
    h(
      'button',
      {
        'data-key': `tile ${v.id}`,
        'aria-pressed': String(same(view, { kind: 'draft', id: v.id })),
        onclick: () => {
          open({ kind: 'draft', id: v.id });
          tab('app');
        },
      },
      h('b', {}, `${v.id} ${v.name}`),
      h('span', {}, v.description ?? 'Still being drawn'),
      h('span', { class: 'try' }, 'Try it'),
    ),
  );
}

const theme = (id) => state.themes.find((t) => t.id === id);

/** Sends an answer that was tapped. */
const answer = (text) => tell({ text });

function question({ question, options, several }, open, chosen) {
  const picks = options.map(({ label, detail }) =>
    h(
      'button',
      {
        class: 'pick',
        disabled: !open,
        'aria-pressed': several || chosen ? String(chosen?.split(', ').includes(label) ?? false) : undefined,
        onclick: (event) =>
          several
            ? event.currentTarget.setAttribute('aria-pressed', String(event.currentTarget.ariaPressed !== 'true'))
            : answer(label),
      },
      h('b', {}, label),
      detail ? h('span', {}, detail) : '',
    ),
  );
  return h(
    'div',
    { class: 'ask' },
    h('p', { class: 'question' }, question),
    h('div', { class: 'picks' }, ...picks),
    open
      ? h(
          'div',
          { class: 'also' },
          several
            ? h(
                'button',
                {
                  class: 'main',
                  onclick: () => {
                    const all = picks
                      .filter((p) => p.ariaPressed === 'true')
                      .map((p) => p.querySelector('b').textContent);
                    if (all.length) void answer(all.join(', '));
                    else toast('Pick at least one, or type your own answer.');
                  },
                },
                'Done',
              )
            : '',
          h('button', { onclick: () => answer('You choose') }, 'You choose'),
        )
      : '',
  );
}

const card = ({ name, idea, look }, src, open, chosen) =>
  h(
    'div',
    { class: 'look-card' },
    small(name, src),
    h(
      'button',
      { disabled: !open, 'aria-pressed': chosen ? String(chosen === name) : undefined, onclick: () => answer(name) },
      h('b', {}, name),
      h('span', {}, idea),
      look.theme === 'own'
        ? ''
        : h('small', {}, `${theme(look.theme).name}, ${look.color === 'gray' ? 'black and white' : look.color}`),
    ),
  );

function directions(list, open, line, chosen) {
  return h(
    'div',
    { class: 'choose' },
    h('div', { class: 'offer' }, ...list.map((d, i) => card(d, `/direction/${line}/${i}`, open, chosen))),
    open
      ? h(
          'div',
          { class: 'also' },
          h('button', { onclick: () => answer('Surprise me') }, 'Surprise me'),
          h('button', { onclick: () => answer('Show me other ideas') }, 'Show me other ideas'),
        )
      : '',
  );
}

async function ready() {
  const at = view?.kind === 'draft' ? view.id : state.current;
  if (await post('/ready', { at })) tab('chat');
}

function readyCard({ version, changes }, open) {
  const v = state.versions.find((o) => o.id === version);
  const list = (title, lines) =>
    lines.length ? [h('h3', {}, title), h('ul', { class: 'does' }, ...lines.map((l) => h('li', {}, l)))] : [];
  const app = v.app ?? { summary: '', statements: [], assumptions: [] };
  return h(
    'div',
    { class: 'ready' },
    h('h3', {}, `${v.id} ${v.name}`),
    h(
      'div',
      { class: 'shots' },
      ...v.screens
        .slice(0, 3)
        .map((s) => small(s.title, `/draft/${v.id}?${Object.values(v.look).join('-')}#${encodeURIComponent(s.id)}`)),
    ),
    changes?.length ? '' : h('p', {}, app.summary),
    ...(changes?.length
      ? list('What will be different', changes)
      : list(
          'What it will do',
          app.statements.map((l) => l.text),
        )),
    ...list('My guesses, please check', [
      ...app.assumptions.map((l) => l.text),
      ...state.brief.filter((b) => b.guess).map((b) => `${b.about}: ${b.text}`),
    ]),
    open
      ? h(
          'div',
          { class: 'also' },
          h(
            'button',
            { class: 'main', onclick: () => build(version) },
            state.built.length ? 'Change the app' : 'Build it',
          ),
          h(
            'button',
            {
              onclick: () => {
                openDraft(version);
                $('message').focus();
              },
            },
            'Not yet',
          ),
        )
      : '',
    open ? h('small', {}, 'Takes some minutes and costs about a dollar with your key.') : '',
  );
}
const openDraft = (id) => {
  open({ kind: 'draft', id });
};

function entry(e, line, open, chosen) {
  if (e.who === 'you')
    return h(
      'div',
      { class: 'you' },
      e.about ? h('small', {}, `About “${e.about}”`) : '',
      e.pictures
        ? h(
            'div',
            { class: 'pictures' },
            ...e.pictures.map((name, i) => h('img', { src: `/photo/${name}`, alt: `Your photo ${i + 1}` })),
          )
        : e.photos
          ? h('small', {}, `Adding ${e.photos === 1 ? 'your photo' : `${e.photos} photos`}`)
          : '',
      e.text,
    );
  const running = e.who === 'build' && e.seconds === undefined && !e.problem;
  const parts = [
    e.firstSeconds !== undefined && `Seen after ${seconds(e.firstSeconds)}`,
    e.seconds !== undefined && `done in ${seconds(e.seconds)}`,
    e.usd !== undefined && money(e.usd),
    e.model && modelName(e.model),
  ]
    .filter(Boolean)
    .join(', ');
  return h(
    'div',
    { class: `ai${e.problem ? ' problem' : ''}` },
    e.text ? h('p', {}, ...bold(e.text)) : '',
    e.versions?.length ? h('div', { class: 'tiles' }, ...e.versions.map((id) => tile(draftOf(id)))) : '',
    e.directions ? directions(e.directions, open, line, chosen) : '',
    e.ask ? question(e.ask, open, chosen) : '',
    e.ready ? readyCard(e.ready, open) : '',
    open && state.versions.length && !e.ready && !e.ask && !e.directions && e.who === 'ai'
      ? h(
          'div',
          { class: 'also next' },
          ...(e.ideas ?? []).map((text) => h('button', { onclick: () => answer(text) }, text)),
          h(
            'button',
            { class: 'happy', 'data-key': 'happy', onclick: ready },
            `I’m happy with ${view?.kind === 'draft' ? view.id : state.current}`,
          ),
        )
      : '',
    e.steps?.length
      ? h('ul', { class: `steps${e.built ? ' done' : ''}`, 'data-end': true }, ...e.steps.map((s) => h('li', {}, s)))
      : '',
    running
      ? h(
          'p',
          { class: 'wait' },
          'Building for ',
          h('span', { 'data-since': state.building }),
          '. You can keep changing the draft.',
        )
      : '',
    running
      ? h(
          'div',
          {},
          h(
            'button',
            { 'data-key': 'stop build', onclick: () => post('/stop', { what: 'building' }) },
            'Stop building',
          ),
        )
      : '',
    e.built
      ? h(
          'button',
          {
            class: 'finished',
            'data-key': `built ${e.built}`,
            onclick: () => {
              openApp(e.built);
            },
          },
          `Open version ${e.built}`,
        )
      : '',
    parts ? h('span', { class: 'meta' }, parts.charAt(0).toUpperCase() + parts.slice(1)) : '',
  );
}
const openApp = (id) => {
  open({ kind: 'app', id });
  tab('app');
};

const drawn = new Map();
/** Lines that stay the same keep their element, because a frame that is moved loads again. */
function line(e, i) {
  const later = state.log.slice(i + 1);
  const open =
    !state.drawing &&
    !later.some((l) => l.who === 'you') &&
    !(e.ready && (state.building || later.some((l) => l.built)));
  const chosen = e.ask || e.directions ? later.find((l) => l.who === 'you')?.text : undefined;
  const key = JSON.stringify([
    e,
    open,
    chosen,
    e.versions && [view, e.versions.map((id) => draftOf(id)?.look)],
    open && e.who === 'ai' && [state.versions.length, view],
    e.ready && open && [state.brief, state.built.length],
  ]);
  if (drawn.get(i)?.key !== key) drawn.set(i, { key, element: entry(e, i, open, chosen) });
  return drawn.get(i).element;
}

let coming;
/** What the designer is writing now. It only grows, because a frame that is moved loads again. */
function arriving() {
  if (!coming) {
    const [say, offer, tiles, since] = [
      h('p', { hidden: true }),
      h('div', { class: 'offer' }),
      h('div', { class: 'tiles', hidden: true }),
      h('span', { 'data-since': state.drawing }),
    ];
    const wait = h('p', { class: 'wait' }, h('span', {}, 'Thinking, '), since);
    coming = { say, offer, tiles, wait, element: h('div', { class: 'ai' }, say, offer, tiles, wait) };
  }
  const { say, offer, tiles, wait, element } = coming;
  const text = state.saying;
  [say.hidden, say.textContent] = [!text, text ?? ''];
  for (const [i, d] of (state.offering?.directions ?? []).entries())
    if (!offer.children[i]) offer.append(card(d, `/direction/now/${i}`, false));
  const gone = [...tiles.children].filter((t) => !state.early.some((v) => v.id === t.dataset.draft));
  for (const t of gone) t.remove();
  for (const v of state.early) if (![...tiles.children].some((t) => t.dataset.draft === v.id)) tiles.append(tile(v));
  offer.hidden = !offer.childElementCount;
  tiles.hidden = !tiles.childElementCount;
  wait.firstChild.textContent = text ? 'Still drawing, ' : 'Thinking, ';
  return element;
}

function renderTalk() {
  const talk = $('talk');
  const atEnd = talk.scrollHeight - talk.scrollTop - talk.clientHeight < 80;
  const count = talk.childElementCount;
  const begin = (text) => {
    $('message').value = text;
    $('message').focus();
    renderComposer();
  };
  const now = state.log.length
    ? state.log.map(line)
    : [
        h(
          'div',
          { class: 'start' },
          h('h2', {}, 'What do you wish your phone did?'),
          h('p', {}, 'A few words are enough. We work out the rest together, and nothing is built until you say so.'),
          h(
            'div',
            { class: 'ideas' },
            ...STARTS.map((text) => h('button', { onclick: () => begin(text) }, `${text.trim()}…`)),
          ),
          h('p', { class: 'side-note' }, 'Or begin with one of these'),
          h('div', { class: 'ideas' }, ...IDEAS.map((text) => h('button', { onclick: () => begin(text) }, text))),
        ),
      ];
  if (!state.drawing) coming = undefined;
  else {
    now.push(arriving());
  }
  for (const [i, element] of now.entries()) {
    const old = talk.children[i];
    if (!old) talk.append(element);
    else if (old !== element) old.replaceWith(element);
  }
  while (talk.childElementCount > now.length) talk.lastElementChild.remove();
  for (const list of talk.querySelectorAll('[data-end]')) list.scrollTop = list.scrollHeight;
  if (atEnd || talk.childElementCount > count) talk.scrollTop = talk.scrollHeight;
}

function renderComposer() {
  const app = view?.kind === 'app';
  $('about').hidden = !point;
  if (point)
    $('about').replaceChildren(
      h('span', {}, `About “${point.text}”`),
      h(
        'button',
        {
          type: 'button',
          onclick: () => {
            setPointing(false);
            renderComposer();
            renderUnder();
          },
        },
        'Remove',
      ),
    );
  $('message').placeholder = !state.log.length
    ? 'I wish my phone…'
    : state.log.at(-1).directions
      ? 'Or mix them, or say it in your own words'
      : !state.versions.length
        ? 'Or say it in your own words'
        : app
          ? 'What should be different in the app?'
          : `What should change in ${view?.id ?? 'it'}?`;
  const stopping = !!state.drawing;
  $('send').textContent = stopping ? 'Stop' : 'Send';
  $('send').disabled = !stopping && !$('message').value.trim() && !photos.length;
  $('added').hidden = !photos.length;
  $('added').replaceChildren(
    ...photos.map((p, i) =>
      h(
        'div',
        {},
        h('img', { src: p.url, alt: `Photo ${i + 1}` }),
        h(
          'button',
          {
            type: 'button',
            'aria-label': `Remove photo ${i + 1}`,
            onclick: () => {
              URL.revokeObjectURL(p.url);
              photos = photos.filter((o) => o !== p);
              renderComposer();
            },
          },
          '×',
        ),
      ),
    ),
  );
}

function renderUnder() {
  const draft = view?.kind === 'draft' && draftOf(view.id);
  $('under').replaceChildren(
    ...(draft
      ? [
          h('span', {}, `Draft ${draft.id}, ${draft.name}`),
          h(
            'button',
            {
              'data-key': 'point',
              'aria-pressed': String(pointing),
              onclick: () => {
                setPointing(!pointing);
                renderComposer();
                renderUnder();
                if (pointing) toast('Now click the part you mean.');
              },
            },
            'Point at something',
          ),
        ]
      : view?.kind === 'app'
        ? [
            h('span', {}, `Real app, version ${view.id}`),
            ...[
              ['examples', 'Use example items'],
              ['empty', 'Start empty'],
            ].map(([data, name]) =>
              h(
                'button',
                {
                  'data-key': data,
                  onclick: () => {
                    view = { ...view, data, turn: (view.turn ?? 0) + 1 };
                    void showView();
                  },
                },
                name,
              ),
            ),
          ]
        : []),
  );
}

function renderSide() {
  // While the next draft is being written, this keeps what is agreed so far.
  const now =
    view?.kind === 'draft'
      ? (state.versions.find((v) => v.id === view.id) ?? state.versions.find((v) => v.id === state.current))
      : undefined;
  const before = now?.from ? state.versions.find((v) => v.id === now.from) : undefined;
  const known = new Set(before?.app ? [...before.app.statements, ...before.app.assumptions].map((l) => l.text) : []);
  const lines = (list) =>
    h(
      'ul',
      { class: 'does' },
      ...list.map((l) =>
        h(
          'li',
          { class: before?.app && !known.has(l.text) ? 'new' : '' },
          before?.app && !known.has(l.text) ? `New: ${l.text}` : l.text,
        ),
      ),
    );
  const pick = (kind, id, name, small) =>
    h(
      'li',
      {},
      h(
        'button',
        {
          'data-key': `${kind} ${id}`,
          'aria-pressed': String(same(view, { kind, id })),
          onclick: () => open({ kind, id }),
        },
        name,
        small ? h('small', {}, small) : '',
      ),
    );
  const brief = h(
    'ul',
    { class: 'brief' },
    ...state.brief.map((b) =>
      h(
        'li',
        { class: b.text ? '' : 'open' },
        h('b', {}, b.about),
        h('span', {}, b.text ? `${b.text}${b.guess ? ' (a guess)' : ''}` : 'Still open'),
      ),
    ),
  );
  const dress = (look) => post('/look', { at: now.id, ...now.look, ...look });
  const wasOpen = $('side').querySelector('details')?.open;
  $('side').replaceChildren(
    state.built.length
      ? h(
          'section',
          {},
          h('h3', {}, 'Finished app'),
          h(
            'ul',
            { class: 'versions' },
            ...state.built.toReversed().map((b) => pick('app', b.number, `${b.name}, version ${b.number}`)),
          ),
        )
      : '',
    state.log.length && !now ? h('section', {}, h('h3', {}, 'What I know so far'), brief) : '',
    now && now.look.theme !== 'own'
      ? h(
          'section',
          {},
          h('h3', {}, 'Look'),
          h(
            'div',
            { class: 'looks' },
            ...state.themes.map((t) =>
              h(
                'button',
                {
                  title: t.feels,
                  'data-key': `theme ${t.id}`,
                  'aria-pressed': String(now.look.theme === t.id),
                  disabled: !!state.drawing,
                  onclick: () => dress({ theme: t.id, color: t.color }),
                },
                t.name,
              ),
            ),
          ),
          h(
            'div',
            { class: 'colors' },
            ...state.colors.map((c) =>
              h('button', {
                'aria-label': c,
                title: c,
                'data-color': c,
                'data-key': `color ${c}`,
                'aria-pressed': String(now.look.color === c),
                disabled: !!state.drawing,
                onclick: () => dress({ color: c }),
              }),
            ),
          ),
        )
      : '',
    state.versions.length
      ? h(
          'section',
          {},
          h('h3', {}, 'Drafts'),
          h(
            'ul',
            { class: 'versions' },
            ...state.versions
              .toReversed()
              .map((v) => pick('draft', v.id, `${v.id} ${v.name}`, v.from ? `From ${v.from}` : '')),
          ),
        )
      : '',
    now?.app
      ? h(
          'section',
          {},
          h('h3', {}, 'What it will do'),
          h('p', { class: 'side-note' }, now.app.summary),
          lines(now.app.statements),
          now.app.assumptions.length ? h('h3', {}, 'Guesses') : '',
          now.app.assumptions.length ? lines(now.app.assumptions) : '',
        )
      : '',
    now
      ? h(
          'details',
          { open: wasOpen },
          h('summary', { 'data-key': 'brief' }, 'What I know about you and this app'),
          brief,
        )
      : '',
    now
      ? h(
          'section',
          { class: 'go' },
          h(
            'button',
            { class: 'main', 'data-key': 'ready', disabled: !!state.building || !!state.drawing, onclick: ready },
            state.building ? 'Building' : 'Ready to build',
          ),
          h(
            'button',
            {
              class: 'talk-on',
              'data-key': 'talk on',
              onclick: () => {
                tab('chat');
                $('message').focus();
              },
            },
            'Change something',
          ),
        )
      : '',
  );
}

function render() {
  if (!state) return;
  const key = document.activeElement?.dataset?.key;
  $('spent').textContent = state.usd ? `${money(state.usd)} so far` : '';
  for (const [id, chosen] of [
    ['draft-model', state.draftModel],
    ['build-model', state.buildModel],
  ]) {
    if (!$(id).options.length) $(id).append(...state.models.map((m) => h('option', { value: m.id }, m.name)));
    $(id).value = chosen;
  }
  renderTalk();
  renderComposer();
  renderUnder();
  renderSide();
  renderAsking();
  void showView();
  tick();
  if (key && document.activeElement === document.body)
    document.querySelector(`[data-key="${CSS.escape(key)}"]`)?.focus();
}

function tick() {
  for (const e of document.querySelectorAll('[data-since]'))
    e.textContent = seconds(Math.floor((Date.now() - e.dataset.since) / 1000)).replace('.0', '');
}

function tab(name) {
  document.querySelector('main').dataset.tab = name;
  for (const b of document.querySelectorAll('[data-tab]'))
    if (b.tagName === 'BUTTON') b.setAttribute('aria-pressed', String(b.dataset.tab === name));
  document.querySelector('main').scrollTop = 0;
  fit();
}

function fit() {
  const room = $('room'),
    scale = Math.min(1, (room.clientHeight - 28) / 860, (room.clientWidth - 28) / 412);
  $('phone').style.transform = `scale(${scale}) translateX(-50%)`;
}

/** Says something to the designer, about whatever is on the phone. */
function tell(more) {
  const about =
    view?.kind === 'draft'
      ? { at: view.id, ...(screen ? { screen } : {}), ...(point ? { part: point.part, about: point.text } : {}) }
      : view
        ? { usingApp: true }
        : {};
  return post('/say', { ...about, ...more });
}

async function send() {
  const text = $('message').value.trim();
  if (state.drawing) return void post('/stop', { what: 'drawing' });
  if (!text && !photos.length) return;
  const sent = photos;
  const data = await Promise.all(
    sent.map(async ({ blob }) => ({
      type: 'image/jpeg',
      data: await new Promise((done) => {
        const reader = new FileReader();
        reader.onload = () => done(reader.result.split(',')[1]);
        reader.readAsDataURL(blob);
      }),
    })),
  );
  if (!(await tell({ text, photos: data }))) return;
  $('message').value = '';
  for (const p of sent) URL.revokeObjectURL(p.url);
  photos = photos.filter((p) => !sent.includes(p));
  setPointing(false);
  renderComposer();
}

const MOST_PHOTOS = 5,
  LONGEST_SIDE = 2000;
/** Draws a picture as a JPEG of a sensible size. Phones make files that are far larger than anyone needs here. */
async function toPhoto(source, width, height) {
  const scale = Math.min(1, LONGEST_SIDE / Math.max(width, height));
  const canvas = h('canvas', {
    width: Math.max(1, Math.round(width * scale)),
    height: Math.max(1, Math.round(height * scale)),
  });
  const context = canvas.getContext('2d');
  context.fillStyle = '#fff';
  context.fillRect(0, 0, canvas.width, canvas.height);
  context.drawImage(source, 0, 0, canvas.width, canvas.height);
  const blob = await new Promise((done) => {
    canvas.toBlob(done, 'image/jpeg', 0.9);
  });
  return { blob, url: URL.createObjectURL(blob) };
}

function addPhoto(photo) {
  if (photos.length >= MOST_PHOTOS) return toast(`${MOST_PHOTOS} photos at a time are the most.`);
  photos.push(photo);
  renderComposer();
  $('message').focus();
}

async function addFiles(files) {
  for (const file of [...files].slice(0, MOST_PHOTOS)) {
    const picture = await createImageBitmap(file).catch(() => undefined);
    if (!picture) {
      toast(`“${file.name}” can't be read here. Save it as JPEG or PNG and add it again.`);
      continue;
    }
    addPhoto(await toPhoto(picture, picture.width, picture.height));
    picture.close();
  }
}

/** A phone has a better camera app than any page. A computer has none, so there the page shows the picture itself. */
async function openCamera() {
  if (matchMedia('(pointer: coarse)').matches) return $('camera-app').click();
  const stream = await navigator.mediaDevices
    ?.getUserMedia({ video: { facingMode: 'environment', width: { ideal: 1920 } } })
    .catch(() => undefined);
  if (!stream) return toast("The camera can't be used. Allow it in the browser, or add a photo from your files.");
  $('lens').srcObject = stream;
  $('camera').showModal();
  await $('lens').play();
}

function closeCamera() {
  for (const track of $('lens').srcObject?.getTracks() ?? []) track.stop();
  $('lens').srcObject = null;
}

async function build(id) {
  if (await post('/build', { at: id })) tab('chat');
}

function receive(next) {
  const last = state;
  state = next;
  if (!last) {
    view = state.built.length
      ? { kind: 'app', id: state.built.at(-1).number }
      : state.current
        ? { kind: 'draft', id: state.current }
        : undefined;
  } else {
    const drafts = [...state.early, ...state.versions.filter((v) => !last.versions.some((o) => o.id === v.id))];
    const isNew = drafts.find(
      (d) => !last.early.some((e) => e.id === d.id) && !last.versions.some((v) => v.id === d.id),
    );
    // Follows the first new draft, and leaves the choice alone while the others arrive.
    if (isNew && (!last.early.length || !view)) open({ kind: 'draft', id: isNew.id, follows: true });
    // A new draft can be taken back when the check finds a mistake.
    if (view?.kind === 'draft' && !draftOf(view.id))
      view = state.current ? { kind: 'draft', id: state.current } : undefined;
    const made = state.built.at(-1);
    if (made && state.built.length > last.built.length) view = { kind: 'app', id: made.number };
  }
  render();
}

const events = new EventSource('/events');
events.onmessage = (event) => receive(JSON.parse(event.data));
events.addEventListener('push', (event) => {
  pushed.push(JSON.parse(event.data));
  deliver();
});
$('composer').addEventListener('submit', (event) => {
  event.preventDefault();
  void send();
});
$('message').addEventListener('input', renderComposer);
$('message').addEventListener('keydown', (event) => {
  if (event.key !== 'Enter' || event.shiftKey || event.isComposing) return;
  event.preventDefault();
  if (!state.drawing) void send();
});
for (const id of ['photos', 'camera-app'])
  $(id).addEventListener('change', async (event) => {
    const files = [...event.target.files];
    event.target.value = '';
    await addFiles(files);
  });
$('camera-open').addEventListener('click', openCamera);
$('camera-close').addEventListener('click', () => $('camera').close());
$('camera').addEventListener('close', closeCamera);
$('camera-take').addEventListener('click', async () => {
  const lens = $('lens');
  if (!lens.videoWidth) return;
  const photo = await toPhoto(lens, lens.videoWidth, lens.videoHeight);
  closeCamera();
  $('camera').close();
  addPhoto(photo);
});
addEventListener('paste', (event) => {
  const files = [...(event.clipboardData?.files ?? [])].filter((f) => f.type.startsWith('image/'));
  if (files.length) {
    event.preventDefault();
    void addFiles(files);
  }
});
addEventListener('dragover', (event) => {
  if (event.dataTransfer?.types.includes('Files')) event.preventDefault();
});
addEventListener('drop', (event) => {
  if (!event.dataTransfer?.files.length) return;
  event.preventDefault();
  void addFiles(event.dataTransfer.files);
});
$('settings-open').addEventListener('click', () =>
  $('settings-open').setAttribute('aria-expanded', String($('settings-open').ariaExpanded !== 'true')),
);
$('draft-model').addEventListener('change', (event) => post('/models', { draft: event.target.value }));
$('build-model').addEventListener('change', (event) => post('/models', { build: event.target.value }));
for (const b of document.querySelectorAll('.tabs button')) b.addEventListener('click', () => tab(b.dataset.tab));
$('note-open').addEventListener('click', () => {
  $('note-where').textContent =
    view?.kind === 'draft'
      ? `About draft ${view.id}${screen ? `, screen “${screen}”` : ''}. Claude reads these notes later.`
      : view
        ? `About version ${view.id} of the real app. Claude reads these notes later.`
        : 'Claude reads these notes later.';
  $('note').showModal();
});
$('note-save').addEventListener('click', async (event) => {
  event.preventDefault();
  const text = $('note-text').value.trim();
  if (
    !text ||
    !(await post('/note', {
      text,
      ...(view ? { at: view.kind === 'app' ? `app ${view.id}` : view.id } : {}),
      ...(screen && view?.kind === 'draft' ? { screen } : {}),
    }))
  )
    return;
  $('note-text').value = '';
  $('note').close();
  toast('Note saved');
});
new ResizeObserver(fit).observe($('room'));
setInterval(tick, 1000);
