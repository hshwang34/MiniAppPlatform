const meter = (n = 14) => `<span class="meter" aria-hidden="true">${Array.from({ length: n }, (_, i) => `<i style="--h:${[30,55,90,70,40,80,100,60,35,75,95,50,65,40][i % 14]}%;--d:${-(i * 137 % 900)}ms"></i>`).join('')}</span>`;
const A = {
  library: (s = {}) => phone('A', `
    <header class="bar pad" style="padding-right:4px;padding-left:16px"><h2 class="t1" style="flex:1">Your apps</h2><button class="hit" aria-label="Recent changes" ${s.live ? 'data-act="activity"' : ''}>${icon('activity')}</button><button class="hit" aria-label="Search apps">${icon('search')}</button></header>
    <div class="grow scroll-y pad" style="padding-top:6px;padding-bottom:12px"><div class="board">
      ${s.live && !s.done ? '' : `<button class="part w4" ${s.live ? 'data-go="app"' : ''}><span class="face f-life">${yearWeeks({ today: s.mood })}</span><span class="cap">Life in Pixels<small>Today is ${s.mood >= 0 ? MOODS[s.mood].name.toLowerCase() : 'empty'}</small></span></button>`}
      <button class="part w2"><span class="face f-sound"><span class="tn">Rain on the stairs<br>0:42</span>${wave({ h: 46 })}</span><span class="cap">Sound Diary<small>3 clips this week</small></span></button>
      <button class="part w2"><span class="face f-closet">${garment('coat')}${garment('trousers')}${garment('shoes')}</span><span class="cap">Closet Agent<small>Coat weather, 6°</small></span></button>
      <button class="part w2"><span class="face f-quest">${door()}<span>Find a<br>red door</span></span><span class="cap">Side Quest<small>Ends at 20:00</small></span></button>
      <button class="part w2"><span class="face f-draft draft">${plant()}<span>Draft</span></span><span class="cap">Plant check<small>Pick up where you left off</small></span></button>
    </div></div>
    <div class="pad" style="padding-bottom:6px"><button class="btn" ${s.live ? 'data-go="chat"' : ''}>${icon('plus')}Make an app</button></div>`),

  chat: (s = { sent: 1, dict: 1 }) => phone('A', `
    <header class="bar"><button class="hit" aria-label="Back to your apps" ${s.live ? 'data-go="library"' : ''}>${icon('back')}</button><h2 class="b">New app</h2></header>
    ${s.sent ? `<div class="desk chatdesk"><div class="draft" style="width:150px;height:124px;padding:12px 12px 0;overflow:visible"><div style="height:112px;overflow:hidden">${yearColumns({ w: 126, h: 6, gap: 1.6, r: 0, mode: 'pencil', letters: false })}</div></div><p class="tn" style="width:112px;margin-left:26px;align-self:center;color:var(--pencil-text)">First sketch. It changes as you talk.</p></div>` : ''}
    <div class="thread" tabindex="0" aria-label="Conversation">
      ${s.sent ? `<div class="me">${!s.live || s.photo ? `<div>${journalPhoto()}</div>` : ''}<p>${s.text || 'My whole year as one picture. One square a day, coloured by how I felt. Like my paper one.'}</p></div>
      <div class="it"><p>${!s.live || s.photo ? 'I read five colours and one column per month from your page.' : "I'll start with five colours and a column per month."} What should each day hold?</p></div>
      <div class="opts"><button class="opt" aria-pressed="${s.hold === 'colour'}" ${s.live ? 'data-act="hold" data-v="colour"' : ''}>Only a colour</button><button class="opt" aria-pressed="${s.hold === 'note'}" ${s.live ? 'data-act="hold" data-v="note"' : ''}>A colour and a note</button></div>`
      : `<div class="it" style="margin-bottom:auto;padding-top:10px"><h3 class="t1">What do you want<br>to make?</h3><p class="t3" style="margin-top:10px;font-size:calc(16px*var(--fs))">Describe it in your own words. A photo of something you already use helps.</p></div>`}
    </div>
    <div class="composer">
      ${s.live && s.photo && !s.sent ? `<div class="thumb">${journalPhoto()}</div>` : ''}
      ${s.live ? (s.dict ? `<div class="field" id="dictf" aria-live="polite">${s.typed || ''}<mark id="dictated"></mark></div>` : `<label class="sr" for="msg">Describe your app</label><textarea class="field" id="msg" rows="2" placeholder="${s.sent ? 'Reply or change something' : 'An app that…'}">${s.typed || ''}</textarea>`)
      : `<div class="field">A colour and a note. <mark>And a way to see just one mood</mark></div>`}
      <div class="row" style="gap:4px;margin-top:6px"><button class="round" aria-label="Add a photo" ${s.live ? 'data-act="photo"' : ''}>${icon('photo')}</button>
      ${s.dict ? `<button class="dict" ${s.live ? 'data-act="dictstop"' : ''}><span>Stop</span>${meter(18)}${icon('stop')}</button>` : `<button class="round" aria-label="Dictate" data-act="dict">${icon('mic')}</button><span class="grow"></span>`}
      <button class="round send" aria-label="Send" ${s.live ? 'data-act="send"' : ''}>${icon('send')}</button></div>
    </div>`),

  drafts: [
    { id: 'columns', name: 'A column per month', why: 'Closest to your page. The whole year fits on one screen.', art: () => yearColumns({ w: 224, h: 7.4, gap: 2, r: 0, mode: 'pencil' }) },
    { id: 'months', name: 'Twelve small months', why: 'Easy to find a date. Reads less like one picture.', art: () => yearMonths({ w: 224 }) },
    { id: 'coil', name: 'A coil', why: 'The most striking. Hard to find a single day.', art: () => `<div style="padding-top:26px">${yearCoil({ w: 224 })}</div>` },
  ],
  choose: (s = { pick: 0 }) => phone('A', `
    <header class="bar"><button class="hit" aria-label="Back to the chat" ${s.live ? 'data-go="chat"' : ''}>${icon('back')}</button><h2 class="b">Pick a layout</h2></header>
    <div class="reel" id="reel" tabindex="0" aria-label="Three drafts, swipe to compare">${(s.pick === 2 && !s.live ? A.drafts.slice(2) : A.drafts).map((d, i) => `<div class="draft rough" data-i="${i}" role="img" aria-label="Draft ${i + 1}: ${d.name}"><div class="clip">${d.art()}</div><div class="legend"><i></i><i></i><i></i><i></i><i></i></div></div>`).join('')}</div>
    <div class="pad grow scroll-y" id="pickinfo" style="padding-top:8px" aria-live="polite"><h3 class="t2">${A.drafts[s.pick].name}</h3><p class="t3" style="margin-top:4px;font-size:calc(16px*var(--fs))">${A.drafts[s.pick].why}</p></div>
    <div class="pad" style="display:grid;gap:8px;padding-bottom:6px"><button class="btn" ${s.live ? 'data-act="use"' : ''}>Use this layout</button><button class="btn quiet" ${s.live ? 'data-go="chat"' : ''}>Ask for something else</button></div>`),

  refine: (s = { part: 'corners', r: 1, gap: 1 }) => { const opt = { corners: [['Square', 0], ['Soft', 1], ['Round', 2]], gaps: [['None', 0], ['Thin', 1], ['Wide', 2]], letters: [['Show', 1], ['Hide', 0]] }[s.part]; const val = { corners: s.r, gaps: s.gap, letters: s.letters ?? 1 }[s.part];
    return phone('A', `
    <header class="bar"><button class="hit" aria-label="Back to layouts" ${s.live ? 'data-go="choose"' : ''}>${icon('back')}</button><h2 class="b">Life in Pixels</h2><button class="hit" aria-label="Undo last change" ${s.live ? 'data-act="refundo"' : ''}>${icon('undo')}</button></header>
    <div class="desk grow" style="align-items:center;padding:12px 24px"><div class="draft refdraft">${yearColumns({ w: 200, h: 8.2, gap: [.4, 2, 3.4][s.gap], r: [0, 2, 4][s.r], mode: 'pencil', letters: (s.letters ?? 1) == 1 })}</div></div>
    <div class="panel"><div class="scroll-y" style="display:flex;overflow-x:auto;margin:-8px -6px 10px" role="group" aria-label="Part to change">${[['corners', 'Corners'], ['gaps', 'Gaps'], ['letters', 'Month letters']].map(([k, l]) => `<button class="pt" aria-pressed="${s.part === k}" ${s.live ? `data-act="part" data-v="${k}"` : ''}>${l}</button>`).join('')}</div>
      <div class="seg" role="group" aria-label="Choices">${opt.map(([l, v]) => `<button aria-pressed="${val == v}" ${s.live ? `data-act="setpart" data-v="${v}"` : ''}>${l}</button>`).join('')}</div>
      <button class="opt" style="width:100%;margin:12px 0;font-weight:400;color:var(--ink2);display:flex;justify-content:space-between;align-items:center" ${s.live ? 'data-act="say"' : ''}>Or say what to change ${icon('mic')}</button>
      <div class="acts"><button class="btn" ${s.live ? 'data-act="build"' : ''}>Build this</button></div></div>`); },

  steps: ['Draw the year', 'Save a day and read it back', 'Open with no internet', 'Read well at the largest text', 'Tap any day easily'],
  build: (s = { n: 3, ink: 7 }) => phone('A', `
    <header class="bar"><button class="hit" aria-label="Back to your apps" ${s.live ? 'data-go="library"' : ''}>${icon('back')}</button><h2 class="b">Life in Pixels</h2></header>
    <div class="desk" style="padding:14px 24px 20px"><div class="draft" id="inkbox" style="width:212px;padding:10px 12px 12px;background:var(--sheet)">${yearColumns({ w: 188, h: 6.6, gap: 2, r: 1.5, ink: s.ink, label: 'Your app, partly built' })}</div></div>
    <div class="pad grow scroll-y"><h3 class="t2" aria-live="polite">${s.n < 5 ? `${s.n} of 5 checks passed` : 'All 5 checks passed'}</h3>
      <ol class="checks" style="margin-top:8px">${A.steps.map((t, i) => i < s.n ? `<li>${icon('check')}<span>${t}</span></li>` : `<li class="${i === s.n ? 'now' : 'todo'}"><span class="box"></span><span>${t}</span></li>`).join('')}</ol></div>
    <div class="pad" style="padding-bottom:6px"><p class="t3 note" style="padding-bottom:10px">You can leave this screen. We'll tell you when it's ready.</p><button class="btn quiet" ${s.live ? 'data-act="stop"' : ''}>Stop building</button></div>`),

  stuck: (s = { fix: 0 }) => phone('A', `
    <header class="bar"><button class="hit" aria-label="Back to your apps" ${s.live ? 'data-go="library"' : ''}>${icon('back')}</button><h2 class="b">Life in Pixels</h2></header>
    <div class="grow scroll-y pad"><div style="height:172px;overflow:hidden;border-radius:20px;background:var(--sheet);position:relative">
        <div style="padding:14px 16px">${yearColumns({ w: 296, h: 11, gap: 2, r: 2 })}</div>
        <svg style="position:absolute;inset:0" viewBox="0 0 328 172" aria-hidden="true"><circle cx="176" cy="96" r="24" fill="#A9DFF6" fill-opacity=".82" stroke="#075F88" stroke-width="2"/><path d="M200 96H222" stroke="#075F88" stroke-width="2"/><rect x="222" y="78" width="92" height="36" rx="8" fill="#A9DFF6"/><text x="268" y="101" text-anchor="middle" font-size="14" font-weight="600" fill="#0B1B23">A fingertip</text></svg></div>
      <h3 class="t1" style="margin-top:16px;font-size:calc(24px*var(--fs))">Days are too small to tap</h3>
      <p style="margin:6px 0 14px">A fingertip covers eight of them. The other 4 checks passed, and your draft is safe. How should picking a day work?</p>
      <div style="display:grid;gap:10px">
        <button class="fix" aria-pressed="${s.fix === 0}" ${s.live ? 'data-act="fix" data-v="0"' : ''}><span class="mini" style="color:var(--ink)">${svg(54, 54, '<g fill="#4FA98F"><rect x="0" y="0" width="5" height="54"/><rect x="7" y="0" width="5" height="54"/></g><rect x="17" y="6" width="37" height="42" rx="4" fill="none" stroke="currentColor" stroke-width="2"/><g fill="#4FA98F"><rect x="22" y="11" width="12" height="14"/><rect x="37" y="11" width="12" height="14" fill="#F2B632"/><rect x="22" y="29" width="12" height="14" fill="#5669B0"/><rect x="37" y="29" width="12" height="14"/></g>', 'art')}</span><span><span class="b">Tap a month, then a day</span><br><span class="t3">Keeps the full-year picture. One more tap.</span></span></button>
        <button class="fix" aria-pressed="${s.fix === 1}" ${s.live ? 'data-act="fix" data-v="1"' : ''}><span class="mini">${svg(54, 54, [0,1,2,3,4,5,6,7,8].map(i => `<rect x="${i % 3 * 19}" y="${Math.floor(i / 3) * 19}" width="16" height="16" fill="${MOODS[[1,1,0,3,2,1,0,1,4][i]].c}"/>`).join(''), 'art')}</span><span><span class="b">Show one month at a time</span><br><span class="t3">One tap per day. The year moves to its own screen.</span></span></button>
      </div></div>
    <div class="pad" style="display:grid;gap:8px;padding:10px 16px 6px"><button class="btn" ${s.live ? 'data-act="applyfix"' : ''}>Fix it this way</button></div>`),

  app: (s = {}, inner = '') => { const t = s.mood >= 0 ? (x, y, w, h) => `<rect x="${x}" y="${y}" width="${w.toFixed(1)}" height="${h}" rx="2" fill="${MOODS[s.mood].c}"/><rect x="${x - 2.5}" y="${y - 2.5}" width="${(w + 5).toFixed(1)}" height="${h + 5}" rx="4" fill="none" stroke="currentColor" stroke-width="2"/>` : s.proposed ? (x, y, w, h) => `<rect x="${x - 3}" y="${y - 3}" width="${(w + 6).toFixed(1)}" height="${h + 6}" fill="#A9DFF6"/><path d="M${x - 10} ${y - 3}H${+x + w + 10}M${x - 10} ${y + h + 3}H${+x + w + 10}M${x - 3} ${y - 10}V${y + h + 10}M${+x + w + 3} ${y - 10}V${y + h + 10}" stroke="var(--pencil-text)" stroke-width="1.6"/>` : null;
    return phone('A', `<div class="lip"><div class="top"><button class="hit" aria-label="Back to your apps" ${s.live ? 'data-go="library"' : ''}>${icon('back')}</button><h2 style="flex:1">2026</h2></div>
      <${s.live && !s.proposed ? 'button data-go="month" aria-label="Your year. Tap to open December"' : 'div'} class="yr" style="padding:6px 24px">${yearColumns({ w: 312, h: s.proposed ? 7.4 : 15, gap: 2.4, r: 2, today: t })}</${s.live && !s.proposed ? 'button' : 'div'}>${inner}</div>`); },

  confirm: (s = {}) => A.app({ ...s, proposed: 1 }, `<div class="panel" role="dialog" aria-label="Check this change" style="margin-top:auto;color:var(--ink);font-family:var(--font)">
      <h3 class="t2">Add this to Life in Pixels?</h3>
      <div class="draft" style="margin:20px 9px 16px;padding:14px"><div class="change"><span class="sw" style="background:${MOODS[1].c}"></span><dl><dt>Tuesday 22 December</dt><dd><span class="b">Empty, becomes Calm</span><br>Note: Walked by the river</dd></dl></div></div>
      <p class="t3" style="padding-bottom:12px">Nothing is saved until you tap Add.</p>
      <div class="acts" style="display:grid;gap:8px"><button class="btn blue" ${s.live ? 'data-act="save"' : ''}>Add to Life in Pixels</button><button class="btn quiet" ${s.live ? 'data-act="cancel"' : ''}>Don't add</button></div></div>`),

  voice: (s = {}) => phone('A', `${messagesApp()}
    <div class="panel" role="dialog" aria-label="Assistant" style="margin-top:auto;box-shadow:0 -1px 0 var(--edge)">
      <div class="row"><span class="grow" style="display:flex;align-items:center;gap:12px;color:var(--pencil-text)"><span style="width:64px">${meter(9)}</span><span class="b" style="color:var(--ink)" aria-live="polite">${s.state || 'Listening'}</span></span><button class="hit" aria-label="Close the assistant" ${s.live ? 'data-act="closevoice"' : ''} style="margin:-8px -8px -8px 0">${icon('close')}</button></div>
      <p class="t2" style="margin:14px 0 0;font-weight:450;line-height:1.3">Log today as calm. We walked by the river.</p>
      <p style="margin:14px 0 0" class="t3">Here's the entry. Tap Add if it's right.</p>
      <div class="draft" style="margin:18px 9px 18px;padding:12px"><div class="change"><span class="sw" style="background:${MOODS[1].c}"></span><dl><dt>Life in Pixels, Tuesday 22 December</dt><dd><span class="b">Calm.</span> Walked by the river</dd></dl></div></div>
      <div class="row acts" style="gap:8px"><button class="btn quiet" style="flex:1" ${s.live ? 'data-go="confirm"' : ''}>See it</button><button class="btn blue" style="flex:1.4" ${s.live ? 'data-act="save"' : ''}>Add</button></div></div>`, {}),

  ready: (s) => phone('A', `
    <header class="bar"><button class="hit" aria-label="Back to your apps" data-go="library">${icon('back')}</button><h2 class="b">Life in Pixels</h2></header>
    <div class="grow scroll-y"><div class="desk rdy" style="padding:10px 24px 18px;flex-direction:column;align-items:center"><div style="width:176px;padding:12px;background:var(--sheet);border-radius:20px">${yearColumns({ w: 152, h: 5, gap: 1.6, r: 1.2, letters: false })}</div></div>
    <div class="pad"><h3 class="t1">It's ready</h3><p style="padding:6px 0 14px">It works offline and keeps its days on this phone.</p>
      <h4 class="b" style="margin:0;font-size:1em">Assistant</h4>
      <button class="swrow" role="switch" aria-checked="${!!s.read}" data-act="read"><span>Can read your days</span><span class="toggle"></span></button><hr class="rule">
      <button class="swrow" role="switch" aria-checked="${!!s.propose}" data-act="propose"><span>Can suggest changes<br><span class="t3">You tap to approve each one</span></span><span class="toggle"></span></button></div></div>
    <div class="pad" style="display:grid;gap:8px;padding:10px 16px 6px"><button class="btn" data-go="app">Open Life in Pixels</button><button class="btn quiet" data-act="home">${s.home ? icon('check') + 'On your home screen' : 'Add to home screen'}</button></div>`),
  month: (s) => { const cells = Array.from({ length: 31 }, (_, d) => { const now = d === 21, fut = d > 21, m = now ? s.mood : YEAR[11][d]; const st = fut || !(m >= 0) ? 'box-shadow:inset 0 0 0 1.5px color-mix(in srgb,currentColor ' + (now ? '100%' : '25%') + ',transparent)' : `background:${MOODS[m].c};color:${m === 3 ? '#fff' : '#0F0C1E'}`; return `<button ${fut ? 'disabled' : ''} ${now ? 'data-act="today"' : ''} aria-label="${d + 1} December${m >= 0 && !fut ? ', ' + MOODS[m].name : ', empty'}" style="${d === 0 ? 'grid-column-start:2;' : ''}height:48px;border-radius:8px;text-align:center;font-size:14px;font-weight:600;${st}">${d + 1}</button>`; }).join('');
    return phone('A', `<div class="lip"><div class="top"><button class="hit" aria-label="Back to the year" data-go="app">${icon('back')}</button><h2 style="flex:1">December</h2></div>
      <div style="padding:10px 6px;display:grid;grid-template-columns:repeat(7,1fr);gap:2px">${cells}</div>
      <div style="padding:16px 16px"><h3 style="font-size:calc(20px*var(--fs));font-weight:600">How was today?</h3><div class="moods" style="display:grid;grid-template-columns:repeat(5,1fr);gap:8px;margin-top:12px">${MOODS.map((m, i) => `<button data-act="mood" data-v="${i}" aria-pressed="${s.mood === i}" style="text-align:center;font-size:calc(14px*var(--fs))"><span style="display:block;height:56px;border-radius:12px;background:${m.c};${s.mood === i ? 'box-shadow:0 0 0 3px var(--ink)' : ''}"></span>${m.name}</button>`).join('')}</div></div></div>`); },
  locked: () => phone('A', `${messagesApp()}<div class="panel" role="dialog" aria-label="Assistant" style="margin-top:auto"><div class="row"><h3 class="t2 grow" style="flex:1">I can't change Life in Pixels</h3><button class="hit" aria-label="Close the assistant" data-act="closevoice">${icon('close')}</button></div><p style="padding:6px 0 16px">Assistant access is off for this app. You can turn it on and ask again.</p><div class="acts"><button class="btn" data-go="ready">Open its settings</button></div></div>`),
  activity: (s) => phone('A', `<header class="bar"><button class="hit" aria-label="Back to your apps" data-go="library">${icon('back')}</button><h2 class="b">Recent changes</h2></header><div class="pad grow">${s.log.length ? s.log.map((l, i) => `<div class="entry" style="padding:14px 0;display:flex;gap:14px;align-items:center;border-bottom:1px solid var(--edge)"><span class="sw" style="background:${MOODS[l.mood].c};width:40px;height:40px;flex:none"></span><p style="flex:1"><span class="b">${MOODS[l.mood].name}, Tuesday 22 December</span><br><span class="t3">${l.undone ? 'Undone' : l.by}</span></p>${!l.undone && s.log.findIndex(x => !x.undone) === i ? '<button class="opt" data-act="undo">Undo</button>' : ''}</div>`).join('') : '<p style="padding-top:12px">No changes yet. Anything you or the assistant saves shows up here, with Undo.</p>'}</div>`),
};
