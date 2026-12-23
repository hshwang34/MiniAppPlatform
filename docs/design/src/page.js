{
  const $ = q => document.querySelector(q), root = document.documentElement;
  const setMode = m => { root.dataset.mode = m; document.querySelectorAll('#mode button').forEach(b => b.setAttribute('aria-pressed', b.dataset.m === m)); };
  setMode(location.hash === '#dark' || (location.hash !== '#light' && matchMedia('(prefers-color-scheme: dark)').matches) ? 'dark' : 'light');
  $('#mode').addEventListener('click', e => e.target.dataset.m && setMode(e.target.dataset.m));
  if ($('#flowroot')) {
    const flow = mountFlow($('#flowroot'), (t) => { $('#hint').textContent = t; });
    $('#power').onclick = flow.assistant; $('#again').onclick = flow.reset;
    document.querySelectorAll('[data-j]').forEach(b => b.onclick = () => flow.jump(b.dataset.j));
    const st = document.createElement('style'); document.head.append(st);
    $('#fs').addEventListener('click', e => { const f = e.target.dataset.f; if (!f) return; $('#flowroot').dataset.fs = f; $('#flowroot .phone').classList.toggle('big', +f >= 1.6); st.textContent = `#flowroot .phone{--fs:${f}}`; document.querySelectorAll('#fs button').forEach(b => b.setAttribute('aria-pressed', b === e.target)); });
    window.__flow = flow;
  }
  const SCREENS = [['library', 'Library'], ['chat', 'Studio chat, with a photo and dictation running'], ['choose', 'Choosing a layout'], ['refine', 'Refining it'], ['build', 'Building'], ['stuck', 'A failure you can fix'], ['confirm', 'Checking a change before it is saved'], ['voice', 'The voice assistant over another app']];
  const DIR = { A, B, C }, NAMES = { A: 'Blue pencil', B: 'Plain words', C: 'Clear case' };
  if ($('#byscreen')) {
    for (const k in DIR) $('#reel' + k).innerHTML = SCREENS.map(([id, t]) => `<figure>${DIR[k][id]()}<figcaption>${t}</figcaption></figure>`).join('');
    const seg = $('#pickscreen'); seg.innerHTML = SCREENS.map(([id], i) => `<button data-s="${id}" aria-pressed="${!i}">${['Library', 'Chat', 'Choose', 'Refine', 'Build', 'Failure', 'Confirm', 'Assistant'][i]}</button>`).join('');
    const show = id => { $('#byscreen').innerHTML = Object.keys(DIR).map(k => `<figure>${DIR[k][id]()}<figcaption>${NAMES[k]}</figcaption></figure>`).join(''); seg.querySelectorAll('button').forEach(b => b.setAttribute('aria-pressed', b.dataset.s === id)); };
    seg.addEventListener('click', e => e.target.dataset.s && show(e.target.dataset.s)); show('library');
    document.querySelectorAll('.reelp .phone button,.cmp .phone button').forEach(b => b.tabIndex = -1);
  }
}
