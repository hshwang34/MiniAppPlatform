// The clickable build flow in direction A. No network, no storage: everything here is a scripted demo.
function mountFlow(root, onHint = () => {}) {
  const calm = matchMedia('(prefers-reduced-motion: reduce)');
  const fresh = () => ({ live: 1, view: 'library', typed: '', text: '', photo: 0, dict: 0, sent: 0, hold: '', pick: 0, part: 'corners', r: 1, gap: 1, letters: 1, hist: [], n: 0, ink: 0, fix: 0, fixed: 0, done: 0, home: 0, read: 0, propose: 0, mood: -1, log: [] });
  let s = fresh(), timers = [];
  const later = (f, ms) => timers.push(setTimeout(f, calm.matches ? Math.min(ms, 60) : ms));
  const stop = () => { timers.forEach(clearTimeout); timers = []; };
  const SAY = 'My whole year as one picture. One square a day, coloured by how I felt.', SAY2 = 'A colour and a short note.';
  const hints = {
    library: s => s.done ? 'Your new app is in the library. Open it, or start another.' : 'Tap “Make an app”.',
    chat: s => s.dict ? 'Dictated words stay blue until you stop. Then you can edit them like any text.' : s.sent ? 'Answer with a tap, or type a reply.' : 'Type anything, or tap the microphone for a sample. Add the sample photo too, then send.',
    choose: () => 'Swipe between three rough layouts. They are drafts, so they are drawn in blue.',
    refine: () => 'Change one part at a time. Nothing else moves. Then build it.',
    build: () => 'Months turn from blue pencil to ink as real checks pass.',
    stuck: () => 'One check failed. The app says what is wrong and asks for the one decision it needs.',
    ready: () => 'Assistant access starts off. Turn on suggestions if you want to try the assistant later.',
    app: () => 'Tap the year to open December and set today by hand. Or hold the power button, below.',
    month: () => 'Your own taps save straight away.',
    voice: () => 'The assistant opens over any app. Its suggestion is blue because it is not saved.',
    locked: () => 'Access is off, so the assistant can only say so.',
    confirm: () => 'The same suggestion, shown in the place it would land.',
    activity: () => 'Every saved change is listed here, with who made it.',
  };
  const esc = t => t.replace(/[&<>"]/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;' }[c]));
  function draw(focusKey) {
    root.innerHTML = A[s.view]({ ...s, typed: esc(s.typed), text: esc(s.text) });
    root.firstElementChild.classList.toggle('big', +root.dataset.fs >= 1.6);
    onHint(hints[s.view](s), s);
    const f = focusKey && root.querySelector(focusKey);
    if (f) f.focus({ preventScroll: true });
    const th = root.querySelector('.thread'); if (th) th.scrollTop = th.scrollHeight;
    const reel = root.querySelector('#reel');
    if (reel) {
      const kids = [...reel.children], at = i => kids[i].offsetLeft - (reel.clientWidth - kids[i].offsetWidth) / 2;
      reel.scrollLeft = at(s.pick);
      reel.addEventListener('scroll', () => {
        const mid = reel.scrollLeft + reel.clientWidth / 2, i = kids.reduce((b, k, j) => Math.abs(k.offsetLeft + k.offsetWidth / 2 - mid) < Math.abs(kids[b].offsetLeft + kids[b].offsetWidth / 2 - mid) ? j : b, 0);
        if (i !== s.pick) { s.pick = i; const d = A.drafts[i], p = root.querySelector('#pickinfo'); p.children[0].textContent = d.name; p.children[1].textContent = d.why; }
      }, { passive: true });
      kids.forEach((k, i) => k.addEventListener('click', () => reel.scrollTo({ left: at(i), behavior: calm.matches ? 'auto' : 'smooth' })));
      reel.addEventListener('keydown', e => { const d = { ArrowRight: 1, ArrowLeft: -1 }[e.key]; if (d) { e.preventDefault(); reel.scrollTo({ left: at(Math.max(0, Math.min(2, s.pick + d))) }); } });
    }
  }
  function go(v) { stop(); keep(); if (v === 'app' && s.fix === 1 && ['ready', 'library'].includes(s.view)) v = 'month'; if (s.dict) endDict(); s.view = v; draw(); root.querySelector('.scr').setAttribute('tabindex', '-1'); root.querySelector('.scr').focus({ preventScroll: true }); }
  const keep = () => { const m = root.querySelector('#msg'); if (m) s.typed = m.value; };
  function endDict() { stop(); const d = root.querySelector('#dictated'); s.typed = (s.typed + (d ? d.textContent : '')).trim(); s.dict = 0; }
  function runBuild() {
    s.view = 'build'; s.n = s.fixed ? 4 : 0; s.ink = s.fixed ? 10 : 0; draw();
    const total = s.fixed ? 12 : 10;
    const tick = () => {
      s.ink++; if (!s.fixed) s.n = Math.min(4, Math.floor(s.ink / 2.5));
      if (s.view !== 'build') return;
      if (s.ink >= total) { if (s.fixed) { s.n = 5; draw(); later(() => { s.done = 1; go('ready'); }, 1100); } else { draw(); later(() => go('stuck'), 1200); } return; }
      draw(); later(tick, 620);
    };
    later(tick, 500);
  }
  const saved = by => { s.log.unshift({ mood: s.mood, by }); };
  const act = {
    photo: () => { keep(); s.photo = 1; draw('#msg'); },
    dict: () => { keep(); if (s.typed && !/\s$/.test(s.typed)) s.typed += ' '; s.dict = 1; draw('.dict'); const words = (s.sent ? SAY2 : SAY).split(' '); let i = 0; const step = () => { const d = root.querySelector('#dictated'); if (!d) return; d.textContent = words.slice(0, ++i).join(' '); if (i < words.length) later(step, 150); }; later(step, 300); },
    dictstop: () => { endDict(); draw('#msg'); },
    send: () => { if (s.dict) endDict(); else keep(); if (!s.typed.trim()) { draw('#msg'); onHint('Type something first, or tap the microphone.', s); return; } if (s.sent) { s.typed = ''; s.hold = 'note'; go('choose'); } else { s.text = s.typed.trim(); s.typed = ''; s.sent = 1; draw('#msg'); } },
    hold: v => { s.hold = v; draw(`[data-v=${v}]`); later(() => go('choose'), 650); },
    use: () => { go('refine'); },
    part: v => { s.part = v; draw(`[data-act=part][data-v=${v}]`); },
    setpart: v => { s.hist.push([s.r, s.gap, s.letters]); s[{ corners: 'r', gaps: 'gap', letters: 'letters' }[s.part]] = +v; draw(`[data-act=setpart][data-v="${v}"]`); },
    refundo: () => { const h = s.hist.pop(); if (h) [s.r, s.gap, s.letters] = h; draw('[data-act=refundo]'); },
    say: () => { s.typed = 'Make the corners '; go('chat'); },
    build: () => { stop(); s.fixed = 0; runBuild(); }, stop: () => go('refine'),
    fix: v => { s.fix = +v; draw(`[data-act=fix][data-v="${v}"]`); }, applyfix: () => { stop(); s.fixed = 1; runBuild(); },
    read: () => { s.read = !s.read; if (!s.read) s.propose = 0; draw('[data-act=read]'); },
    propose: () => { s.propose = !s.propose; draw('[data-act=propose]'); },
    home: () => { s.home = 1; draw('[data-act=home]'); },
    today: () => {}, mood: v => { s.mood = +v; saved('Set by you'); draw(`[data-act=mood][data-v="${v}"]`); },
    save: () => { s.mood = 1; saved('Suggested by the assistant, approved by you'); go('app'); toast(); },
    cancel: () => go('app'), closevoice: () => go('app'), undo: () => { const l = s.log.find(l => !l.undone); if (!l) return; l.undone = 1; const p = s.log.find(l => !l.undone); s.mood = p ? p.mood : -1; if (s.view === 'activity') draw(); else go('app'); }, activity: () => go('activity'),
  };
  function toast() { const t = document.createElement('div'); t.setAttribute('role', 'status'); t.style.cssText = 'position:absolute;left:12px;right:12px;bottom:12px;background:var(--ink);color:var(--sheet);border-radius:16px;padding:4px 6px 4px 18px;display:flex;align-items:center;justify-content:space-between;font-family:var(--font)'; t.innerHTML = '<span>Added to Life in Pixels</span><button data-act="undo" style="min-height:48px;padding:0 14px;font-weight:600">Undo</button>'; root.querySelector('.lip').append(t); }
  root.addEventListener('click', e => { const b = e.target.closest('[data-go],[data-act]'); if (!b || !root.contains(b)) return; if (b.dataset.go) { if (b.dataset.go === 'chat' && s.view === 'library') { const d = s; s = { ...fresh(), done: d.done, mood: d.mood, log: d.log, read: d.read, propose: d.propose, home: d.home }; } go(b.dataset.go); } else act[b.dataset.act]?.(b.dataset.v); });
  draw();
  return { reset: () => { stop(); s = fresh(); draw(); }, assistant: () => { go(s.propose ? 'voice' : 'locked'); }, jump: v => { s.done = +['ready', 'app', 'voice'].includes(v); s.sent = 1; s.text ||= SAY; s.propose = +(v === 'voice') || s.propose; s.read = s.propose || s.read; if (v === 'build') { stop(); s.fixed = 0; runBuild(); } else go(v); } };
}
