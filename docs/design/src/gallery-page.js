{
  const $ = x => document.querySelector(x), root = document.documentElement, S = { gallery: 'drawer', net: 'on', app: 'life', row: 'life', asked: -1, typed: '', n: 0, still: 1 };
  const press = (box, b) => box.querySelectorAll('button').forEach(x => x.setAttribute('aria-pressed', x === b));
  root.dataset.mode = location.hash === '#dark' || (location.hash !== '#light' && matchMedia('(prefers-color-scheme: dark)').matches) ? 'dark' : 'light';
  const flow = mountGallery($('#flowroot'), { onHint: t => { $('#hint').textContent = t; } }), d1 = mountGallery($('#d1'), { start: 'gallery' }), d2 = mountGallery($('#d2'), { start: 'gallery', gallery: 'index' });
  window.__g = flow;
  const mode = m => { root.dataset.mode = m; press($('#mode'), $(`#mode [data-m=${m}]`)); [flow, d1, d2].forEach(f => ['try', 'open'].includes(f.state.view) && f.draw()); };
  mode(root.dataset.mode); $('#mode').onclick = e => e.target.dataset.m && mode(e.target.dataset.m);
  $('#again').onclick = () => { flow.reset(); press($('#net'), $('[data-n=on]')); };
  document.querySelectorAll('[data-j]').forEach(b => b.onclick = () => flow.jump(b.dataset.j));
  $('#net').onclick = e => { if (e.target.dataset.n) { press($('#net'), e.target); flow.net(e.target.dataset.n); } };
  const st = document.createElement('style'); document.head.append(st);
  $('#fs').onclick = e => { const f = e.target.dataset.f; if (!f) return; $('#flowroot').dataset.fs = f; st.textContent = `#flowroot .phone{--fs:${f}}`; press($('#fs'), e.target); flow.draw(); };
  const strip = (el, list, big) => { $(el).innerHTML = list.map(([v, t, x]) => `<figure><div inert>${G[v]({ ...S, ...x })}</div><figcaption>${t}</figcaption></figure>`).join(''); if (big) $(el).querySelectorAll('.phone').forEach(p => { p.style.setProperty('--fs', 2); p.classList.add('big'); }); };
  const ends = () => document.querySelectorAll('.reelp .thread:not([data-scroll])').forEach(e => { e.scrollTop = e.scrollHeight; });
  const copy = { own: { tired: true } }, ans = { asked: 0, answer: '' };
  strip('#reelF', [['library', 'Library, first time'], ['drawer', 'Make an app opens the gallery'], ['page', 'The app’s page'], ['try', 'Trying it, and asking a question', ans], ['try', 'A change waits for a tap', { asked: 2 }], ['chat', 'Make it yours opens the chat', { dict: 1 }], ['change', 'Only what changes is blue'], ['build', 'Making the copy', { n: 2 }], ['ready', 'Ready, empty and separate', copy], ['library', 'Your copy, in your apps', { own: {}, days: 0 }]]);
  strip('#reelS', [['drawer', 'Offline: trying and copying still work, if the gallery ships with the app', { net: 'off' }], ['chat', 'Offline: a change waits', { net: 'off', typed: 'Add a colour for tired days' }], ['drawer', 'Nothing loaded: the text box still works', { net: 'empty' }], ['page', 'An app you already have', { own: {} }], ['page', 'A planned app', { app: 'loan' }], ['page', 'Another planned app', { app: 'moss' }]]);
  strip('#reelL', [['drawer', 'Gallery'], ['page', 'App page'], ['try', 'Trying it', ans], ['try', 'A change to approve', { asked: 2 }], ['chat', 'Make it yours'], ['change', 'What will change'], ['index', 'Index, for comparison']], 1);
  // The stills use the same answer the real app gives.
  { const f = document.createElement('iframe'); f.style.cssText = 'position:absolute;width:360px;height:600px;left:-9999px;visibility:hidden'; f.tabIndex = -1; f.setAttribute('aria-hidden', 'true'); document.body.append(f); const h = runLife(f, { store: makeStore(sampleYear()) });
    h.call('count_moods', { year: 2026, month: 12 }).then(t => { ans.answer = `You had ${t.match(/Good: (\d+)/)[1]} good days in December, and ${t.match(/Great: (\d+)/)[1]} great ones.`; document.querySelectorAll('#reelF .ans,#reelL .ans').forEach(e => { e.textContent = ans.answer; }); f.remove(); }); }
  const order = w => {
    const box = $('#oph'); box.innerHTML = `<div inert>${G[w](S)}</div>`; const ph = box.querySelector('.phone'); ph.classList.add('tall');
    const items = [...ph.querySelectorAll('.scr h2,.scr h3,.scr button,.scr p,.scr textarea,.scr [role=group],.scr figure')].filter(e => !e.parentElement.closest('button') && !(e.matches('.asks p')));
    const o = box.getBoundingClientRect(); const say = e => { const c = e.cloneNode(true); c.querySelectorAll('[aria-hidden]').forEach(x => x.remove()); c.querySelectorAll('br').forEach(x => x.replaceWith(' ')); c.querySelectorAll('b,small,.q,.plan,.mine').forEach(x => x.append(', ')); return (e.getAttribute('aria-label') || c.textContent).replace(/\s+/g, ' ').replace(/([.?!”])?,\s*$/, '$1').trim(); };
    $('#olist').innerHTML = items.map((e, i) => { const r = e.getBoundingClientRect(), kind = e.matches('h2,h3') ? 'Heading' : e.matches('button') ? 'Button' : e.matches('figure') ? 'Picture' : e.matches('[role=group]') ? 'Group' : ''; box.insertAdjacentHTML('beforeend', `<span class="num" aria-hidden="true" style="left:${Math.min(330, Math.max(-12, r.left - o.left - (kind === 'Button' ? 12 : 28)))}px;top:${r.top - o.top - (kind ? 4 : 0)}px">${i + 1}</span>`); return `<li><b>${i + 1}</b><div>${say(e)} <span>${kind}</span></div></li>`; }).join('');
  };
  $('#which').onclick = e => { if (e.target.dataset.w) { press($('#which'), e.target); order(e.target.dataset.w); } };
  document.fonts.ready.then(() => { order('drawer'); ends(); });
  $('#tb').innerHTML = APPS.map(a => `<tr><td>${FACE[a.id]()}</td><th scope="row">${a.name}</th><td>${a.what}</td><td>${a.real ? 'Real. Made through the platform.' : ['sound', 'closet', 'quest'].includes(a.id) ? 'Planned' : 'Planned. New proposal.'}</td></tr>`).join('');
}
