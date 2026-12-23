// Shared sample content: the same mini-apps appear in every direction, so only the platform's design changes.
const MOODS = [
  { id: 'bright', name: 'Bright', c: '#F2B632' },
  { id: 'calm', name: 'Calm', c: '#4FA98F' },
  { id: 'flat', name: 'Flat', c: '#A9AFBC' },
  { id: 'low', name: 'Low', c: '#5669B0' },
  { id: 'rough', name: 'Rough', c: '#D4573F' },
];
const MONTHS = ['J','F','M','A','M','J','J','A','S','O','N','D'];
const MONTH_NAMES = ['January','February','March','April','May','June','July','August','September','October','November','December'];
const DAYS_IN = [31,28,31,30,31,30,31,31,30,31,30,31];
const TODAY = { m: 11, d: 22 }; // Tuesday 22 December 2026

// Moods drift in runs, so the sample year looks lived in instead of like noise.
const YEAR = (() => {
  let s = 7, last = 1;
  const rnd = () => ((s = (s * 16807) % 2147483647) / 2147483647);
  return DAYS_IN.map((n, m) => Array.from({ length: n }, () => {
    if (rnd() > 0.7) {
      const w = m < 2 ? [1,2,4,4,1] : m < 5 ? [3,4,2,1,1] : m < 8 ? [5,3,1,1,1] : [2,4,2,2,1];
      let r = rnd() * w.reduce((a, b) => a + b);
      last = w.findIndex(x => (r -= x) < 0);
    }
    return last;
  }));
})();

const svg = (w, h, body, cls = '', label = '') =>
  `<svg class="${cls}" viewBox="0 0 ${w} ${h}" ${label ? `role="img" aria-label="${label}"` : 'aria-hidden="true"'}>${body}</svg>`;

// Year with one column per month. mode: 'colour' | 'pencil'. ink: number of months already inked.
function yearColumns({ w = 300, cell = 0, h = 11, gap = 2, r = 2, mode = 'colour', ink = 12, letters = true, today = null, stroke = 'var(--pencil)', text = 'currentColor', label = '' } = {}) {
  const cw = cell || (w - gap * 11) / 12, top = letters ? 16 : 0;
  let b = '';
  for (let m = 0; m < 12; m++) {
    if (letters) b += `<text x="${m * (cw + gap) + cw / 2}" y="10" text-anchor="middle" font-size="10" fill="${m < ink && mode === 'colour' ? text : mode === 'colour' ? 'var(--pencil-text)' : 'var(--pencil-text)'}">${MONTHS[m]}</text>`;
    for (let d = 0; d < DAYS_IN[m]; d++) {
      const x = (m * (cw + gap)).toFixed(1), y = top + d * (h + gap);
      const future = m === TODAY.m && d + 1 > TODAY.d, isToday = m === TODAY.m && d + 1 === TODAY.d;
      const drawn = mode === 'colour' && m < ink;
      if (isToday && today) b += today(x, y, cw, h);
      else if (drawn && !future && !isToday) b += `<rect x="${x}" y="${y}" width="${cw.toFixed(1)}" height="${h}" rx="${r}" fill="${MOODS[YEAR[m][d]].c}"/>`;
      else b += `<rect x="${(+x + .6).toFixed(1)}" y="${y + .6}" width="${(cw - 1.2).toFixed(1)}" height="${h - 1.2}" rx="${Math.max(0, r - .5)}" fill="none" stroke="${drawn ? 'currentColor' : stroke}" stroke-opacity="${drawn ? .28 : 1}" stroke-width="1.1"/>`;
    }
  }
  return svg(w, top + 31 * (h + gap) - gap, b, 'art', label);
}

// Year as week columns, split in two halves. Fits a wide tile.
function yearWeeks({ cell = 9, gap = 2, r = 1.5, rows = 2, today = -1 } = {}) {
  const flat = YEAR.flat(), cols = Math.ceil(53 / rows); let b = '';
  flat.forEach((v, i) => {
    const wk = Math.floor((i + 3) / 7), row = Math.floor(wk / cols), dow = (i + 3) % 7;
    const x = (wk % cols) * (cell + gap), y = row * (7 * (cell + gap) + 8) + dow * (cell + gap);
    const past = i < 355 || (i === 355 && today >= 0); if (i === 355 && past) v = today;
    b += past ? `<rect x="${x}" y="${y}" width="${cell}" height="${cell}" rx="${r}" fill="${MOODS[v].c}"/>`
      : `<rect x="${x + .5}" y="${y + .5}" width="${cell - 1}" height="${cell - 1}" rx="${r}" fill="none" stroke="currentColor" stroke-opacity="${i === 355 ? 1 : .3}" stroke-width="${i === 355 ? 1.6 : 1}"/>`;
  });
  return svg(cols * (cell + gap) - gap, rows * (7 * (cell + gap) + 8) - 8 - gap, b, 'art');
}

// Twelve small month blocks.
function yearMonths({ w = 300, cols = 3, mode = 'pencil', stroke = 'var(--pencil)', gapX = 16 } = {}) {
  const mw = (w - gapX * (cols - 1)) / cols, c = mw / 7; let b = '';
  let start = 3;
  for (let m = 0; m < 12; m++) {
    const ox = (m % cols) * (mw + gapX), oy = Math.floor(m / cols) * (c * 6 + 24);
    b += `<text x="${ox}" y="${oy + 9}" font-size="10" fill="${mode === 'pencil' ? 'var(--pencil-text)' : 'currentColor'}">${MONTH_NAMES[m].slice(0, 3)}</text>`;
    for (let d = 0; d < DAYS_IN[m]; d++) {
      const p = d + start, x = ox + (p % 7) * c, y = oy + 15 + Math.floor(p / 7) * c;
      b += mode === 'pencil' ? `<rect x="${x + .8}" y="${y + .8}" width="${c - 1.6}" height="${c - 1.6}" fill="none" stroke="${stroke}" stroke-width="1"/>`
        : `<rect x="${x + .6}" y="${y + .6}" width="${c - 1.2}" height="${c - 1.2}" rx="1.5" ${m === 11 && d >= 21 ? 'fill="none" stroke="currentColor" stroke-opacity=".4"' : `fill="${MOODS[YEAR[m][d]].c}"`}/>`;
    }
    start = (start + DAYS_IN[m]) % 7;
  }
  return svg(w, Math.ceil(12 / cols) * (c * 6 + 24), b, 'art');
}

// Year as a coil, January in the middle.
function yearCoil({ w = 300, mode = 'pencil', stroke = 'var(--pencil)' } = {}) {
  const flat = YEAR.flat(), c = w / 2, d = w * .036, pitch = d + 1.7; let b = '', a = 0;
  flat.forEach((v, i) => {
    const rad = w * .09 + pitch * a / 6.283, x = (c + rad * Math.cos(a - 1.57)).toFixed(1), y = (c + rad * Math.sin(a - 1.57)).toFixed(1);
    b += mode === 'pencil' ? `<circle cx="${x}" cy="${y}" r="${(d / 2).toFixed(1)}" fill="none" stroke="${stroke}" stroke-width="1"/>`
      : `<circle cx="${x}" cy="${y}" r="${(d / 2).toFixed(1)}" ${i >= 355 ? 'fill="none" stroke="currentColor" stroke-opacity=".4"' : `fill="${MOODS[v].c}"`}/>`;
    a += (d + 1.3) / rad;
  });
  return svg(w, w, b, 'art');
}

const WAVE = [4,7,12,9,16,24,18,30,38,26,34,44,30,22,36,48,40,28,18,26,34,22,14,20,28,16,10,14,8,12,6,9,5,3];
const wave = ({ w = 150, h = 60, bar = 2.4, c = '#FFB59E', play = 14, off = '#6E5A66' } = {}) => {
  const st = w / WAVE.length;
  return svg(w, h, WAVE.map((v, i) => { const bh = Math.max(3, v / 48 * h); return `<rect x="${(i * st).toFixed(1)}" y="${((h - bh) / 2).toFixed(1)}" width="${bar}" height="${bh.toFixed(1)}" rx="${bar / 2}" fill="${i < play ? c : off}"/>`; }).join(''), 'art');
};

const GARMENTS = {
  coat: '<path d="M37 14 L50 21 L63 14 L78 22 L88 62 L78 65 L73 44 L74 108 L26 108 L27 44 L22 65 L12 62 L22 22Z" fill="#59636E"/><path d="M50 21 L41 15 L38 34 L50 58 L62 34 L59 15Z" fill="#434C56"/><path d="M50 58V108" stroke="#38404A" stroke-width="1.5"/><circle cx="54" cy="68" r="1.8" fill="#D9DDE1"/><circle cx="54" cy="82" r="1.8" fill="#D9DDE1"/><path d="M31 80h12M57 90h12" stroke="#38404A" stroke-width="2"/>',
  trousers: '<path d="M30 12H70L76 108H57L50 40L43 108H24Z" fill="#B99B78"/><path d="M30 12H70L70.6 20H29.4Z" fill="#9C8161"/><path d="M50 20V40" stroke="#8A7053" stroke-width="1.5"/>',
  shoes: '<path d="M14 50 Q16 38 28 40 L42 56 Q60 60 66 70 V78 H14Z" fill="#33302E"/><path d="M12 78H68V84H12Z" fill="#E7E2DA"/><path d="M34 76 Q36 62 48 64 L62 80 Q80 84 86 94 V100 H34Z" fill="#4A4643"/><path d="M32 100H88V106H32Z" fill="#F1EDE6"/>',
  scarf: '<path d="M30 16 Q50 34 70 16 L74 28 Q62 42 58 42 L66 104 H48 L46 44 Q32 38 26 28Z" fill="#B8453A"/><path d="M48 92H65M48 98H65.6" stroke="#8E3229" stroke-width="2"/>',
};
const garment = (k, cls = 'art') => svg(100, 116, GARMENTS[k], cls);

const questMap = () => svg(160, 160, `<rect width="160" height="160" fill="#1E5B45"/><path d="M-10 118 Q40 96 74 118 T170 96 V170 H-10Z" fill="#2F7A5D"/><path d="M-10 40 Q50 66 88 34 T170 40 V-10 H-10Z" fill="#17493A"/><path d="M22 142 C30 110 72 124 74 92 S44 66 72 52 S118 56 122 30" fill="none" stroke="#F6E27A" stroke-width="4" stroke-linecap="round" stroke-dasharray="1 9"/><circle cx="22" cy="142" r="6" fill="#F6E27A"/><path d="M114 14H132V36H114Z" fill="#E2543E"/><circle cx="128" cy="26" r="1.6" fill="#F6E27A"/>`, 'art');
const door = () => svg(60, 60, '<rect width="60" height="60" fill="#1E5B45"/><path d="M18 52V18Q30 4 42 18V52Z" fill="#E2543E"/><path d="M18 52V18Q30 4 42 18V52" fill="none" stroke="#F6E27A" stroke-width="2"/><circle cx="37" cy="34" r="2" fill="#F6E27A"/><path d="M8 53H52" stroke="#F6E27A" stroke-width="2"/>', 'art');
const plant = (stroke = 'var(--pencil)', w = 1.6) => svg(60, 60, `<g fill="none" stroke="${stroke}" stroke-width="${w}" stroke-linejoin="round" stroke-linecap="round"><path d="M18 40H42L39 55H21Z"/><path d="M16 36H44V41H16Z"/><path d="M30 36V16"/><path d="M30 26C20 26 16 19 15 12C24 12 30 17 30 26Z"/><path d="M30 21C31 12 37 7 46 7C46 16 40 21 30 21Z"/></g>`, 'art');

// A drawn "photo" of a paper mood tracker: made here, so there is no image licence to clear.
const journalPhoto = () => {
  let cells = '', s = 11; const rnd = () => ((s = (s * 16807) % 2147483647) / 2147483647);
  const pal = ['#E9B949', '#6BB09A', '#B4B8C2', '#6C7DB8', '#D0705C'];
  for (let m = 0; m < 12; m++) for (let d = 0; d < 14; d++) {
    const x = 34 + m * 13.4, y = 40 + d * 9.6, on = m < 7 || (m === 7 && d < 6);
    if (on) cells += `<path d="M${x + rnd()} ${y + rnd()}l11 ${rnd() - .5}l${rnd() - .5} 7.6l-11 ${rnd() - .5}Z" fill="${pal[Math.floor(rnd() * rnd() * 5)]}" opacity="${.8 + rnd() * .2}"/>`;
    cells += `<rect x="${x}" y="${y}" width="11.6" height="8" fill="none" stroke="#5a5650" stroke-width=".6"/>`;
  }
  return svg(240, 180, `<defs><linearGradient id="jt" x1="0" y1="0" x2="1" y2="1"><stop stop-color="#7b6552"/><stop offset="1" stop-color="#54412f"/></linearGradient><linearGradient id="jp" x1="0" x2="1"><stop stop-color="#e4ddd0"/><stop offset=".08" stop-color="#f7f3ea"/><stop offset="1" stop-color="#ece5d8"/></linearGradient></defs><rect width="240" height="180" fill="url(#jt)"/><path d="M0 40Q120 30 240 46M0 96Q120 88 240 104M0 150Q120 140 240 158" stroke="#4a392a" stroke-width="1" opacity=".5" fill="none"/><g transform="rotate(-5 120 90)"><rect x="25" y="13" width="188" height="190" fill="#2b2018" opacity=".35"/><rect x="20" y="8" width="188" height="190" rx="2" fill="url(#jp)"/><text x="34" y="29" font-family="Bradley Hand,Segoe Script,cursive" font-size="14" fill="#3b3732">my year</text><g font-family="Bradley Hand,cursive" font-size="7" fill="#5a5650">${MONTHS.map((l, m) => `<text x="${37 + m * 13.4}" y="37">${l}</text>`).join('')}</g>${cells}</g><g transform="rotate(38 200 120)"><rect x="150" y="128" width="104" height="8" rx="3" fill="#2b2f36"/><rect x="236" y="128" width="16" height="8" fill="#cfa04a"/><path d="M150 128L138 132L150 136Z" fill="#d8d3c8"/></g>`, 'photo" preserveAspectRatio="xMidYMid slice', 'Photo of a paper journal page with a hand-colored square for each day');
};

// Icons: one 24 px grid, 1.75 stroke, square ends. Drawn for this project.
const ICON = {
  back: '<path d="M20 12H5M11 5.5L4.5 12L11 18.5"/>', close: '<path d="M5.5 5.5L18.5 18.5M18.5 5.5L5.5 18.5"/>',
  plus: '<path d="M12 4.5V19.5M4.5 12H19.5"/>', send: '<path d="M12 20V5M5.5 11L12 4.5L18.5 11"/>',
  mic: '<rect x="9" y="3.5" width="6" height="10.5" rx="3"/><path d="M5.5 11.5A6.5 6.5 0 0 0 18.5 11.5M12 18V21"/>', stop: '<path d="M6.5 6.5H17.5V17.5H6.5Z" fill="currentColor"/>',
  photo: '<path d="M4 5H20V19H4ZM4 16L9.5 11L14 15.5L16.5 13L20 16"/><path d="M15.5 8.5H16.5"/>',
  check: '<path d="M4.5 12.5L10 18L19.5 6.5"/>', undo: '<path d="M8.5 4L4 8.5L8.5 13M4 8.5H14.5A5.25 5.25 0 0 1 14.5 19H8"/>',
  search: '<path d="M4.5 10.5A6 6 0 1 0 16.5 10.5A6 6 0 1 0 4.5 10.5M15 15L20 20"/>', activity: '<path d="M4.6 12.6A7.5 7.5 0 1 0 6.6 6.8L4.5 9M4.5 4.5V9H9M12 8V12.5L15 14.3"/>',
  access: '<path d="M5 10.5H19V20H5ZM8 10.5V7.5A4 4 0 0 1 16 7.5V10.5M12 14V16.5"/>', home: '<path d="M4 11L12 4.5L20 11V19.5H4Z"/>', flip: '<path d="M4 8H18L14.5 4.5M20 16H6L9.5 19.5"/>', next: '<path d="M9 5L16 12L9 19"/>', more: '<path d="M5 12H5.5M12 12H12.5M19 12H19.5"/>',
};
const icon = (n, s = 24) => `<svg class="ic" width="${s}" height="${s}" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.75" stroke-linejoin="miter" aria-hidden="true">${ICON[n]}</svg>`;

const phone = (dir, inner, { bar = '', time = '17:20' } = {}) =>
  `<div class="phone ${dir}"><div class="status ${bar}" aria-hidden="true"><span>${time}</span><span class="sys"><i></i><i></i><i></i><b></b></span></div><div class="scr">${inner}</div><div class="nav" aria-hidden="true"></div></div>`;

// The undo notice. The platform draws it, so its words come from the saved change and never from the mini-app.
const lifeMark = () => svg(44, 44, '<rect width="44" height="44" fill="#FBF8F6"/>' + ['#F0B02E','#79B56A','#C9B08C','#9790CF','#79B56A','#F0B02E','#E07A68','#79B56A','#E3DAD8'].map((c, i) => `<rect x="${6 + i % 3 * 11.5}" y="${6 + Math.floor(i / 3) * 11.5}" width="9" height="9" rx="2" fill="${c}"/>`).join(''), 'art');
const NOTICE = {
  one: { t: 'Set today to Good', w: 'Life in Pixels, with a note' }, many: { t: 'Deleted 3 days', w: 'from Life in Pixels' },
  calm: { t: 'Set today to Calm', w: 'Life in Pixels, with a note' },
  undone1: { t: 'Today is empty again', w: 'in Life in Pixels', done: 1 },
  undone: { t: '3 days are back', w: 'in Life in Pixels', done: 1 }, stuck: { t: 'Couldn’t undo', w: 'Saturday 12 has changed since. Nothing was touched.', b: 'History', act: 'history' },
};
const notice = (k, live = '') => { const n = NOTICE[k]; return `<div class="undo ${n.done ? 'past' : ''}" role="group" aria-label="Last change"><span class="mk">${lifeMark()}</span><p><b>${n.t}</b><span>${n.w}</span></p>${n.done ? '' : `<button data-act="${n.act || 'undo'}" ${live} aria-label="${n.b || `Undo. ${n.t}, ${n.w}`}">${n.b ? '' : icon('undo', 20)}${n.b || 'Undo'}</button>`}</div>`; };

// Other people's apps, invented for the mockups. Used behind the assistant.
const messagesApp = () => `<div class="msgapp"><header>${icon('back')}<b>Noor</b></header>
  <p class="in">Made it home. My boots are still full of river.</p><p class="out">Worth it for that light on the water</p>
  <p class="in">Best walk we've had in months</p><p class="in">Same time next Tuesday?</p><p class="out">Yes. Bringing the flask this time</p><p class="in">Then I'm bringing biscuits</p></div>`;
