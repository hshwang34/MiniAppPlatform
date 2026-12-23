const mini = {
  pix: svg(20, 20, [0,1,2,3,4,5,6,7,8,9,10,11,12,13,14,15].map(i => `<rect x="${i % 4 * 5}" y="${Math.floor(i / 4) * 5}" width="5" height="5" fill="${MOODS[[0,1,1,3,1,0,2,1,4,1,0,0,3,1,1,0][i]].c}"/>`).join('')),
  snd: svg(20, 20, '<rect width="20" height="20" fill="#2A1D27"/><path d="M4 8V12M8 5V15M12 3V17M16 7V13" stroke="#FFB59E" stroke-width="2"/>'),
  clo: svg(20, 20, '<rect width="20" height="20" fill="#E9E2D6"/><g transform="translate(1 0) scale(.18)">' + GARMENTS.coat + '</g>'),
  sq: svg(20, 20, '<rect width="20" height="20" fill="#1E5B45"/><path d="M6 18V7Q10 2 14 7V18Z" fill="#E2543E"/>'),
  plt: svg(20, 20, '<rect width="20" height="20" fill="none"/><path d="M10 18V8M10 12Q4 12 4 6Q10 6 10 12M10 9Q11 3 16 3Q16 9 10 9" fill="none" stroke="currentColor" stroke-width="1.6"/>'),
  photo: `<svg viewBox="26 34 90 90"><g>${journalPhoto().replace(/^<svg[^>]*>|<\/svg>$/g, '')}</g></svg>`,
  dot: c => `<svg viewBox="0 0 20 20"><rect width="20" height="20" fill="${c}"/></svg>`,
};
const tok = (t, art = '', cls = '') => `<button class="tok ${cls}">${art ? `<span class="o">${art}</span>` : ''}${t}</button>`;
const B = {
  library: () => phone('B', `<header><span></span><button class="hit" aria-label="Recent changes">${icon('activity')}</button></header>
    <div class="pad grow scroll-y"><ul class="lines say">
      <li>${tok('Life in Pixels', mini.pix)} is missing today.</li><li>${tok('Closet Agent', mini.clo)} says wear the grey coat.</li>
      <li>${tok('Side Quest', mini.sq)} ends at 20:00.</li><li>${tok('Sound Diary', mini.snd)} has three new clips.</li><li class="dim">${tok('Plant check', mini.plt)} is half made.</li></ul></div>
    <div class="ask"><span class="grow" style="flex:1">Make an app that…</span><button class="hit" aria-label="Dictate">${icon('mic')}</button><button class="hit go" aria-label="Start">${icon('send')}</button></div>`),
  chat: () => phone('B', `<header><button class="hit" aria-label="Back">${icon('back')}</button></header>
    <div class="pad"><p class="say">An app where every ${tok('day')} is a ${tok('square')} coloured by ${tok('my mood')} and set out like ${tok('this page', mini.photo)}.</p></div>
    <div class="grow pad" style="display:flex;flex-direction:column;justify-content:flex-end;gap:14px;padding-bottom:16px"><p class="bubble dim">My whole year as one picture. One square a day, like my paper one.</p><p>That's the app so far, in the sentence above. Tap any word to change it.</p><p>Should a day hold a note as well?</p></div>
    <div class="ask" style="border-radius:26px;display:block;padding:14px 8px 8px"><p style="padding:0 12px 8px;color:var(--ink)">Yes, a short note. <span style="text-decoration:underline;text-decoration-thickness:2px;text-underline-offset:4px">And a way to see just one mood</span></p>
      <div class="row" style="gap:4px"><button class="hit" aria-label="Add a photo">${icon('photo')}</button><button class="stopd">Stop ${meter(16)}</button><button class="hit go" aria-label="Send">${icon('send')}</button></div></div>`),
  choose: () => phone('B', `<header><button class="hit" aria-label="Back">${icon('back')}</button></header>
    <div class="pad"><p class="say">Show my year as ${tok('month columns', '', 'solid')} or ${tok('small months')} or ${tok('a coil')}.</p></div>
    <div class="grow pad" style="padding:22px 52px 10px;overflow:hidden;color:var(--ink)">${yearColumns({ w: 256, h: 7.6, gap: 2, r: 0 })}</div>
    <div class="pad" style="padding-bottom:6px"><p class="sm dim" style="padding-bottom:12px">Rough version with made-up days. The whole year fits on one screen.</p><button class="yes">Use month columns</button></div>`),
  refine: () => phone('B', `<header><button class="hit" aria-label="Back">${icon('back')}</button><button class="hit" aria-label="Undo">${icon('undo')}</button></header>
    <div class="grow pad" style="padding:0 76px 14px;overflow:hidden">${yearColumns({ w: 208, h: 8, gap: 2, r: 2.4 })}</div>
    <div class="pad"><p class="say m">Days have ${tok('soft', '', 'solid')} corners and ${tok('thin')} gaps. Month letters are ${tok('on')}. A tap ${tok('adds a mood')} and ${tok('a note')}.</p></div>
    <div class="pad" style="padding-top:16px;padding-bottom:6px"><div class="ask" style="margin:0 0 8px"><span style="flex:1">Or say what to change</span><button class="hit" aria-label="Dictate">${icon('mic')}</button></div><button class="yes">Build it</button></div>`),
  build: () => phone('B', `<header><button class="hit" aria-label="Back">${icon('back')}</button></header>
    <div class="pad grow"><ul class="lines say"><li>Drew your year.</li><li>Saved a test day and read it back.</li><li>Opened it with no internet.</li><li>Checking it at the largest text…</li><li class="dim">Then, how easy each day is to tap.</li></ul></div>
    <div class="pad" style="padding-bottom:6px"><p class="sm dim" style="padding-bottom:12px">You can leave. We'll tell you when it's ready.</p><button class="no" style="border-radius:30px;box-shadow:inset 0 0 0 1.5px var(--edge)">Stop building</button></div>`),
  stuck: () => phone('B', `<header><button class="hit" aria-label="Back">${icon('back')}</button></header>
    <div class="pad grow"><p class="say">Days are too small to tap. A fingertip covers eight of them.</p><p class="say" style="padding-top:26px">Should a tap ${tok('open the month', '', 'solid')} first, or should the app ${tok('show one month')} at a time?</p>
      <div style="width:176px;margin-top:30px;display:flex;gap:14px;align-items:center"><div style="flex:0 0 62px">${yearColumns({ w: 62, h: 2, gap: 1, r: 0, letters: false })}</div>${icon('next')}<div style="flex:0 0 140px">${svg(140, 106, Array.from({ length: 31 }, (_, i) => `<rect x="${i % 7 * 20}" y="${Math.floor(i / 7) * 21}" width="18" height="19" rx="2" fill="${MOODS[YEAR[9][i]].c}"/>`).join(''), 'art')}</div></div></div>
    <div class="pad" style="padding-bottom:6px"><p class="sm dim" style="padding-bottom:12px">Everything else passed. Your draft is safe.</p><button class="yes">Open the month first</button></div>`),
  confirm: () => phone('B', `<header><span></span><button class="hit" aria-label="Don't add">${icon('close')}</button></header>
    <div class="pad grow"><p class="say">Colour ${tok('today')} as ${tok('calm', mini.dot(MOODS[1].c))} in ${tok('Life in Pixels', mini.pix)} with the note ${tok('Walked by the river')}.</p>
      <div style="margin-top:34px;display:flex;gap:18px;align-items:flex-end"><div style="width:124px">${yearColumns({ w: 124, h: 4.4, gap: 1.3, r: 0, letters: false, today: (x, y, w, h) => `<rect x="${x - 2}" y="${y - 2}" width="${w + 4}" height="${h + 4}" fill="${MOODS[1].c}" stroke="currentColor" stroke-width="2"/>` })}</div><p class="sm dim" style="flex:1">Today was empty.<br>Tap a word to change it before you add it.</p></div></div>
    <div class="pad" style="padding-bottom:6px"><button class="yes">Add it</button><button class="no">Don't add</button></div>`),
  voice: () => phone('B', `${messagesApp()}<div class="sheet" style="margin-top:auto"><div class="row"><span style="width:90px">${meter(12)}</span><span class="grow sm dim">Listening</span><button class="hit" aria-label="Close the assistant">${icon('close')}</button></div>
      <p class="say m" style="padding:10px 0 18px">Colour ${tok('today')} as ${tok('calm', mini.dot(MOODS[1].c))} in ${tok('Life in Pixels', mini.pix)}, with the note ${tok('Walked by the river')}.</p><button class="yes">Add it</button></div>`),
};
