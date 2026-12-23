// Gallery screens. Every function takes the state and returns a phone. mountGallery makes them clickable.
const q = t => `“${t}”`;
const planned = '<span class="plan"><i></i>Planned</span>', have = `<span class="mine">${icon('check', 18)}You have a copy</span>`;
const pins = '<div class="pins" aria-hidden="true"><i></i><i></i><i></i></div>';
const back = (to, label) => `<button class="hit" aria-label="${label}" data-go="${to}">${icon('back')}</button>`;
const offnote = t => `<p class="off" role="status"><i aria-hidden="true"></i><span>${t}</span></p>`;

const SAMPLE = daysOf(makeStore(sampleYear()));
const G = {
  library: s => phone('A gal', `
    <header class="bar pad" style="padding-left:16px"><h2 class="t1" style="flex:1">Your apps</h2></header>
    <div class="grow scroll-y pad" style="padding-top:6px">${s.own ? boardTile(s.own.store ? daysOf(s.own.store) : {}, { live: 1 })
    : `${pins}<div class="none"><p class="t2">Nothing here yet</p><p class="t3">Describe an app, or start from one that already works.</p></div>${pins}`}</div>
    <div class="pad" style="padding-bottom:6px"><button class="btn" data-go="gallery">${icon('plus')}Make an app</button></div>`),

  entry: () => `<div class="entry-bar"><button class="ent" data-go="blank" aria-label="Describe your own app">An app that…</button><button class="round" aria-label="Add a photo" data-go="blank" data-with="photo">${icon('photo')}</button><button class="round" aria-label="Dictate" data-go="blank" data-with="dict">${icon('mic')}</button></div>`,

  tile: (a, s) => `<button class="tile ${a.wide ? 'w' : ''}" data-app="${a.id}"><span class="fw">${FACE[a.id]()}</span><span class="cp"><b>${a.name}</b><span class="q"><span class="sr">You can ask: </span>${q(a.card)}</span>${a.real ? (s.own ? have : '') : planned}</span></button>`,

  // Direction 1. A flat drawer of parts: pictures first, held on a strict two-column grid with a pin at every crossing.
  drawer: s => {
    const rows = []; let r = []; for (const a of APPS) { if (a.wide) rows.push([a]); else { r.push(a); if (r.length === 2) { rows.push(r); r = []; } } }
    const body = s.net === 'empty' ? `<div class="grid">${pins}<div class="hole w"></div>${pins}<div class="hole"></div><div class="hole"></div>${pins}</div>`
      : `<div class="grid">${pins}${rows.map(r => r.map(a => G.tile(a, s)).join('') + pins).join('')}</div>`;
    return phone('A gal', `<div class="grow scroll-y" data-scroll>
      <header class="bar">${back('library', 'Back to your apps')}</header>
      <h2 class="t1 pad">What do you want<br>to make?</h2>
      ${G.entry()}
      <div class="pad">${s.net === 'off' ? offnote('You’re offline. You can try these and take one as it is. Changing one needs a connection.') : ''}
      ${s.net === 'empty' ? `<h3 class="t2 lead1">The gallery didn’t load</h3><p class="t3">You can still describe your own app above.</p><button class="btn quiet" style="margin:14px 0 18px" data-act="retry">Try again</button>` : `<h3 class="t2 lead1">Or start from one of these</h3><p class="t3" style="margin-bottom:12px">The quotes are things you can ask them.</p>`}
      ${body}
      ${s.net === 'empty' ? '' : `<button class="btn quiet" style="margin:14px 0 20px" data-go="blank">Describe your own instead</button>`}</div></div>`);
  },

  // Direction 2. One long list set in large type. Your own idea is its first line. One row is open at a time.
  // The Board, with the widget at both sizes. A real Board has one tile for each app.
  board: s => { const d = { ...SAMPLE, ...(s.st === 'changed' ? { [THIS_DAY]: 'Good' } : {}) }, big = s.big;
    return phone('A gal', `<header class="bar pad" style="padding-left:16px"><h2 class="t1">Your apps</h2></header><div class="grow pad scroll-y" style="padding-top:6px"><div class="grid" style="gap:12px;align-items:stretch">${boardTile(d, { state: s.st })}${big ? '' : boardTile(d, { state: s.st, small: 1 })}${boardTile(6, { small: 1, name: 'Plant check' })}</div></div>${s.st === 'changed' ? `<div class="over">${notice('one')}</div>` : `<div class="pad" style="padding-bottom:6px"><button class="btn">${icon('plus')}Make an app</button></div>`}`); },

  // The notice over other apps, and the same task in the history.
  over: s => phone('A gal', `${s.on === 'life' ? `<div class="grow appbox under">${shot(s.pic || 'cleared', 'fc shot')}</div>` : messagesApp()}<div class="over">${notice(s.k)}</div>`),
  history: s => phone('A gal', `<header class="bar">${back('library', 'Back to your apps')}<h2 class="b">Activity</h2></header><div class="grow scroll-y pad">
      <h3 class="t3" style="padding-top:4px">Today</h3>
      <div class="task ${s.undone ? 'gone' : ''}"><div class="hd"><p><b>Deleted 3 days</b><br><span class="t3">Life in Pixels<br>By the assistant, 17:20</span></p>${s.undone ? '<span class="b">Undone</span>' : `<button class="opt" aria-label="Undo. Deleted 3 days, Life in Pixels">${icon('undo', 20)}Undo</button>`}</div>
        <p class="t3" style="margin-top:10px">You asked: ${q('Delete the 11th to the 13th.')}</p><ul class="hang"><li>Friday 11, Rough</li><li>Saturday 12, Rough</li><li>Sunday 13, Rough</li></ul></div>
      <div class="task"><div class="hd"><p><b>Set Monday 21 to Good</b><br><span class="t3">Life in Pixels<br>By you, in the app, 09:04</span></p><button class="opt" aria-label="Undo. Set Monday 21 to Good, Life in Pixels">${icon('undo', 20)}Undo</button></div></div>
      <h3 class="t3" style="padding-top:18px">Yesterday</h3><div class="task gone"><div class="hd"><p><b>Changed 2 days</b><br><span class="t3">Life in Pixels<br>By the assistant, 18:12</span></p><span class="b">Undone</span></div></div></div>`),

  index: s => phone('A gal', `<div class="grow scroll-y" data-scroll>
      <header class="bar">${back('library', 'Back to your apps')}<h2 class="b">What do you want to make?</h2></header>
      <div class="ix own"><button class="ixb" data-go="blank" aria-label="Describe your own app"><span class="t1">An app that…</span></button><button class="round" aria-label="Add a photo" data-go="blank" data-with="photo">${icon('photo')}</button><button class="round" aria-label="Dictate" data-go="blank" data-with="dict">${icon('mic')}</button></div>
      <h3 class="t3 pad" style="padding-top:14px;padding-bottom:10px">Or start from one of these</h3>
      ${APPS.map(a => { const o = s.row === a.id; return `<div class="ix ${o ? 'on' : ''}"><button class="ixb" aria-expanded="${o}" data-act="row" data-v="${a.id}"><span class="t1">${a.name}</span>${o ? '' : `<span class="th">${FACE[a.id]()}</span>`}</button>
        ${o ? `<div class="ixo"><span class="fw">${FACE[a.id]()}</span><p>${a.what}</p><p class="q">${q(a.card)}</p>${a.real ? (s.own ? have : '') : planned}<button class="btn quiet" data-app="${a.id}">Look inside</button></div>` : ''}</div>`; }).join('')}
      <div style="height:20px"></div></div>`),

  page: s => {
    const a = app(s.app), own = a.real && s.own, asks = a.asks;
    return phone('A gal', `<header class="bar">${back('gallery', 'Back to the gallery')}</header>
      <div class="grow scroll-y" data-scroll>
      ${a.real ? `<div class="shots" tabindex="0" role="group" aria-label="Three pictures of the app, swipe to see them">${[['year', 'The year at the top, one month open below'], ['day', 'One day, with its mood and note'], ['count', 'How many days you had of each mood']].map(([n, t]) => `<figure>${shot(n)}<figcaption>${t}</figcaption></figure>`).join('')}</div>` : `<div class="pad"><span class="fw hero ${s.play ? 'play' : ''}">${FACE[a.id]()}</span></div>`}
      <div class="pad"><h2 class="t1" style="margin-top:18px">${a.name}</h2>${a.real ? (own ? have : '') : planned}<p style="margin-top:8px">${a.what}</p>
      ${a.real ? '' : '<p class="t3" style="margin-top:10px">Nobody has made this one yet, so there is nothing to try.</p>'}
      <h3 class="t2" style="margin-top:26px">${a.real ? 'Ask your assistant' : 'What you could ask'}</h3>
      ${a.real ? '<p class="t3">Tap one to see the answer with sample days.</p>' : ''}
      <ul class="asks">${asks.map((x, i) => `<li>${a.real ? `<button data-act="ask" data-v="${i}">` : '<div>'}<span class="q">${q(x.t)}</span>${x.change ? `<small>${icon('undo', 16)}Saves at once, with Undo</small>` : ''}${a.real ? icon('next', 20) + '</button>' : '</div>'}</li>`).join('')}</ul>
      <h3 class="t2" style="margin-top:24px">What it keeps</h3><p>${a.keeps} It stays on this phone and works offline.</p>
      <p class="t3" style="margin:10px 0 24px">Your assistant can’t read or change any of it until you turn that on.</p></div></div>
      <div class="pad two">${own ? `<button class="btn quiet" data-act="yours">Copy again</button><button class="btn" data-go="open">Open yours</button>` : a.real ? `<button class="btn quiet" data-go="try">Try it</button><button class="btn" data-act="yours">Make it yours</button>` : `<button class="btn one" data-act="like">Describe one like it</button>`}</div>`);
  },

  try: s => phone('A gal', `<header class="bar trybar"><h2 class="grow"><b>Trying Life in Pixels</b><small>Sample days. Nothing here is kept.</small></h2><button class="opt" data-go="page">Done</button></header>
      <div class="grow appbox">${s.still ? shot(s.asked === 3 && !s.undone ? 'cleared' : 'year', 'fc shot') : '<iframe class="appf" title="Life in Pixels, with sample days"></iframe>'}</div><div class="tp" id="tp" aria-live="polite">${G.panel(s)}</div>`),
  panel: s => {
    const a = app('life').asks, x = a[s.asked];
    const list = `<div class="qs">${a.map((y, i) => i === s.asked ? '' : `<button class="opt" data-act="ask" data-v="${i}">${q(y.t)}</button>`).join('')}</div>`;
    if (!x) return `<h3 class="b">Try asking</h3>${list}`;
    if (x.change) return `<p class="t3 heard">${q(x.t)}</p><p class="ans">${s.undone ? 'I put it back as it was.' : x.do === 'del' ? 'Done. I deleted 3 days, Friday 11 to Sunday 13.' : 'Done. Today is Good, with your note.'}</p><div class="tn1">${notice(s.undone ? (x.do === 'del' ? 'undone' : 'undone1') : x.do === 'del' ? 'many' : 'one')}</div>${list}`;
    return `<p class="t3">${q(x.t)}</p><p class="ans" role="status">${s.answer || '…'}</p>${list}`;
  },

  composer: (s, label, ph) => `<div class="composer">${s.photo ? `<div class="thumb">${journalPhoto()}</div>` : ''}${s.dict ? `<div class="field">${s.typed}<mark id="dictated">${s.still ? 'Add a color for days when I was' : ''}</mark></div>` : `<label class="sr" for="gm">${label}</label><textarea class="field" id="gm" rows="2" placeholder="${ph}">${s.typed}</textarea>`}
      <div class="row" style="gap:4px;margin-top:6px"><button class="round" aria-label="Add a photo" data-act="photo">${icon('photo')}</button>${s.dict ? `<button class="dict" data-act="dictstop"><span>Stop</span>${meter(18)}${icon('stop')}</button>` : `<button class="round" aria-label="Dictate" data-act="dict">${icon('mic')}</button><span class="grow"></span>`}<button class="round send" aria-label="Send" data-act="send">${icon('send')}</button></div></div>`,

  blank: s => phone('A gal', `<header class="bar">${back('gallery', 'Back to the gallery')}<h2 class="b">New app</h2></header>
      <div class="thread" tabindex="0" aria-label="Conversation">${s.sent ? `<div class="me"><p>${s.sent}</p></div><div class="it"><p>I’ll sketch two or three layouts for you to compare.</p></div>` : `<div class="it" style="margin-bottom:auto;padding-top:10px"><h3 class="t1">What do you want<br>to make?</h3><p class="t3" style="margin-top:10px;font-size:calc(16px*var(--fs))">Describe it in your own words. A photo of something you already use helps.</p></div>`}</div>${G.composer(s, 'Describe your app', 'An app that…')}`),

  chat: s => phone('A gal', `<header class="bar">${back('page', 'Back to Life in Pixels')}<h2 class="b">Your copy</h2></header>
      <div class="thread" data-scroll tabindex="0" aria-label="Conversation">
        <div class="from"><span class="fw">${shot('empty', 'fc shot')}</span><p><b>Starts as Life in Pixels</b><br><span class="t3">Your copy has no days in it yet. The original stays as it is.</span></p></div>
        <div class="it"><p>What should be different in yours? Say it your way, or start from one of these.</p></div>
        <div class="opts">${['Add a color for tired days', 'Start the week on Sunday', 'Leave out the notes'].map(t => `<button class="opt" data-act="idea" data-v="${t}">${t}</button>`).join('')}</div>
        <button class="btn quiet" data-act="asis">Take it as it is</button>
        ${s.net === 'off' ? offnote('You’re offline. Changes need a connection. Your words stay here until then.') : ''}
      </div>${G.composer(s, 'What should change?', 'Change something')}`),

  change: s => phone('A gal', `<header class="bar">${back('chat', 'Back to the chat')}<h2 class="b">Your copy</h2></header>
      <div class="thread" tabindex="0" aria-label="Conversation"><div class="me"><p>${s.sent || 'Add a color for tired days'}</p></div>
        <div class="it"><p>One thing changes. It’s drawn in blue. Everything else stays as you saw it.</p></div>
        <div class="six" role="img" aria-label="Draft: the five moods stay, and a sixth called Tired is added"><i style="background:#F0B02E">Great</i><i style="background:#79B56A">Good</i><i style="background:#C9B08C">Okay</i><i style="background:#9790CF">Low</i><i style="background:#E07A68">Rough</i><i class="draft new">Tired</i></div>
        <ul class="diff"><li>You can count tired days too</li><li>Your assistant can set a day to Tired, if you let it</li></ul></div>
      <div class="pad two stack"><button class="btn" data-act="build">Make my copy</button><button class="btn quiet" data-go="chat">Change something else</button></div>`),

  CHECKS: ['Copy made, with no days in it', 'Tired added to the moods', 'Every day can still be tapped', 'Easy to read in light and dark', 'The assistant can count tired days'],
  build: s => phone('A gal', `<header class="bar pad" style="padding-left:16px"><h2 class="b">Making your copy</h2></header>
      <div class="grow scroll-y pad"><div class="six" role="img" aria-label="${s.n >= 2 ? 'Tired is in' : 'Tired is still a draft'}"><i style="background:#F0B02E">Great</i><i style="background:#79B56A">Good</i><i style="background:#C9B08C">Okay</i><i style="background:#9790CF">Low</i><i style="background:#E07A68">Rough</i><i class="${s.n >= 2 ? '' : 'draft new'}" style="${s.n >= 2 ? 'background:#E2A0C4' : ''}">Tired</i></div>
      <ul class="checks" style="margin-top:26px" role="status">${G.CHECKS.map((c, i) => i < s.n ? `<li>${icon('check')}<span>${c}</span></li>` : `<li class="${i === s.n ? 'now' : 'todo'}"><i class="box"></i><span>${c}</span></li>`).join('')}</ul></div>
      <p class="t3 pad" style="padding-bottom:12px">You can leave. It keeps going.</p>`),

  ready: s => phone('A gal', `<header class="bar pad" style="padding-left:16px"></header><div class="grow scroll-y pad"><span class="fw hero">${shot(s.own?.tired ? 'tired' : 'empty', 'fc shot' + (s.own?.tired ? ' low' : ''))}</span>
      <h2 class="t1" style="margin-top:20px">Your copy is ready</h2><p style="margin-top:6px">${s.own?.tired ? 'Life in Pixels, with a color for tired days.' : 'Life in Pixels, just as you saw it.'}</p>
      <ul class="facts"><li>It has its own days, and none yet</li><li>The one in the gallery hasn’t changed</li><li>Your assistant can’t use it until you turn that on</li></ul></div>
      <div class="pad two stack"><button class="btn" data-go="open">Open it</button><button class="btn quiet" data-go="library">Go to your apps</button></div>`),

  open: s => phone('A gal', `<header class="bar">${back('library', 'Back to your apps')}<h2 class="b">Life in Pixels</h2></header><div class="grow appbox">${s.still ? shot('empty', 'fc shot') : '<iframe class="appf" title="Your copy of Life in Pixels"></iframe>'}</div>`),
};
G.gallery = s => G[s.gallery](s);

const HINT = {
  library: s => s.own ? 'Your copy lives in your apps. The original is still in the gallery.' : 'Tap “Make an app”.', gallery: s => s.net === 'empty' ? 'The text box works even when the gallery doesn’t.' : 'Describe your own app at the top, or tap Life in Pixels.',
  page: s => !app(s.app).real ? 'Planned apps say so, and offer the text box instead.' : s.own ? 'You already have this one, so opening yours comes first.' : 'Try it, tap a question, or make it yours.',
  try: () => 'This is the real app, running on invented days. Ask for a change: it saves at once, and Undo takes back the whole task.', blank: () => 'Starting from nothing is one tap from the gallery.', chat: () => 'Type or dictate a change, tap an idea, or take it as it is.',
  change: () => 'Only the part that changes is blue.', build: () => 'Each line turns to ink when its check passes.', ready: () => 'The copy starts empty, with assistant access off.', open: () => 'This is your copy, running. Color today, then go back.',
};
function mountGallery(root, { gallery = 'drawer', onHint = () => {}, start = 'library' } = {}) {
  const fresh = () => ({ gallery, view: start, net: 'on', app: 'life', row: 'life', asked: -1, typed: '', n: 0, own: null, days: 0, scroll: {} });
  let s = fresh(), host = null, timers = [];
  const calm = matchMedia('(prefers-reduced-motion: reduce)');
  const later = (f, ms) => timers.push(setTimeout(f, calm.matches ? Math.min(ms, 60) : ms)), stop = () => { timers.forEach(clearTimeout); timers = []; };
  const esc = t => t.replace(/[&<>"]/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;' }[c]));
  const $ = x => root.querySelector(x), dark = () => document.documentElement.dataset.mode === 'dark', fs = () => +(root.dataset.fs || 1);
  const run = (store, tired) => { host = runLife($('.appf'), { store, dark: dark(), fs: fs(), tired, onChange: st => { if (s.view === 'open') s.days = [...st.values()].filter(r => r.data.mood).length; } }); };
  function draw(focus) {
    const old = $('[data-scroll]'); if (old) s.scroll[s.drawn] = old.scrollTop;
    root.innerHTML = G[s.view]({ ...s, typed: esc(s.typed), sent: s.sent && esc(s.sent) }); s.drawn = s.view + (s.view === 'page' ? s.app : '');
    root.firstElementChild.classList.toggle('big', fs() >= 1.6);
    const sc = $('[data-scroll]'); if (sc) sc.scrollTop = s.scroll[s.drawn] || 0;
    if (s.view === 'try') { run(makeStore(sampleYear()), false); if (s.asked >= 0) ask(s.asked); }
    if (s.view === 'open') run(s.own.store, s.own.tired);
    const th = $('.thread:not([data-scroll])'); if (th) th.scrollTop = th.scrollHeight;
    if (focus) $(focus)?.focus({ preventScroll: true });
    onHint(HINT[s.view](s));
  }
  const keep = () => { const m = $('#gm'); if (m) s.typed = m.value; };
  function go(v) { stop(); keep(); if (s.dict) endDict(); if (v !== s.view) s.sent = v === 'change' ? s.sent : ''; if (v === 'gallery') s.typed = ''; if (v === 'page' && s.view === 'try') s.asked = -1; const from = s.view; s.play = v === 'page' && from === 'gallery'; if (v === 'page' && from === 'gallery') s.scroll['page' + s.app] = 0; s.view = v; draw(); const scr = $('.scr'); scr.tabIndex = -1; scr.focus({ preventScroll: true }); }
  const panel = () => { $('#tp').innerHTML = G.panel(s); };
  async function ask(i) {
    s.asked = i; s.undone = 0; s.answer = ''; panel(); const x = app('life').asks[i];
    if (x.do === 'count') { const t = await host.call('count_moods', { year: 2026, month: 12 }); s.answer = `You had ${t.match(/Good: (\d+)/)[1]} good days in December, and ${t.match(/Great: (\d+)/)[1]} great ones.`; }
    if (x.do === 'find') s.answer = `On Sunday you wrote “${NOTES[0]}”`;
    if (x.do === 'set') await host.task(() => host.call('set_day', { day: '2026-12-22', mood: 'Good', note: 'Finished the report' }));
    if (x.do === 'del') await host.task(st => { for (const [k, r] of st) if (/-12-1[123]$/.test(r.data.day)) st.delete(k); });
    if (s.view === 'try') { panel(); root.dispatchEvent(new Event('answered')); }
  }
  function endDict() { stop(); s.typed = (s.typed + ($('#dictated')?.textContent || '')).trim(); s.dict = 0; }
  function own(tired) { s.own = { tired, store: makeStore() }; s.days = 0; }
  const act = {
    row: v => { s.row = s.row === v ? '' : v; draw(`[data-act=row][data-v=${v}]`); }, retry: () => { s.net = 'on'; draw(); },
    ask: v => { if (s.view === 'try') ask(+v); else { s.asked = +v; go('try'); } },
    undo: () => { host.undo(); s.undone = 1; panel(); $('#tp button').focus(); },
    yours: () => { s.typed = ''; go('chat'); }, like: () => { const t = app(s.app).like; go('blank'); s.typed = t; draw('#gm'); }, idea: v => { s.typed = v; draw('#gm'); },
    asis: () => { own(false); go('ready'); }, build: () => { go('build'); s.n = 0; const step = () => { s.n++; draw(); if (s.n < 5) later(step, 800); else later(() => { own(true); go('ready'); }, 900); }; later(step, 900); },
    photo: () => { keep(); s.photo = 1; draw('#gm'); }, dictstop: () => { endDict(); draw('#gm'); },
    dict: () => { keep(); if (s.typed && !/\s$/.test(s.typed)) s.typed += ' '; s.dict = 1; draw('.dict'); const w = (s.view === 'chat' ? 'Add a color for days when I was just tired.' : 'An app that reminds me which plant I watered last.').split(' '); let i = 0; const step = () => { const d = $('#dictated'); if (!d) return; d.textContent = w.slice(0, ++i).join(' '); if (i < w.length) later(step, 150); }; later(step, 300); },
    send: () => { if (s.dict) endDict(); else keep(); if (!s.typed.trim()) { draw('#gm'); onHint('Type something first, or tap the microphone.'); return; } if (s.view === 'chat' && s.net === 'off') { draw('#gm'); onHint('Offline, a change waits here. Taking it as it is still works.'); return; } s.sent = s.typed.trim(); s.typed = ''; s.photo = 0; if (s.view === 'chat') { go('change'); onHint('Only the part that changes is blue. This demo always draws the tired-days change, whatever you typed.'); } else { draw(); onHint('From here it is the Studio flow you already have: layouts, build, ready.'); } },
  };
  root.addEventListener('click', e => { const b = e.target.closest('[data-go],[data-act],[data-app]'); if (!b) return; if (b.dataset.app) { s.app = b.dataset.app; go('page'); } else if (b.dataset.act) act[b.dataset.act](b.dataset.v); else { const w = b.dataset.with; if (b.dataset.go === 'blank') { s.typed = ''; s.photo = 0; } go(b.dataset.go); if (b.dataset.go === 'blank') w ? act[w]() : $('#gm').focus({ preventScroll: true }); } });
  draw();
  return { draw: () => draw(), reset: () => { stop(); s = fresh(); draw(); }, net: v => { s.net = v; go('gallery'); }, get state() { return s; }, jump: v => { if (v === 'own') { own(false); s.app = 'life'; go('page'); return; } if (v === 'planned') { s.app = 'loan'; s.view = 'gallery'; go('page'); return; } s.app = 'life'; go(v); } };
}
