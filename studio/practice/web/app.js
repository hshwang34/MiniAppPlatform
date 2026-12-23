// Talks to the platform with JSON-RPC, see core/src/main/kotlin/dev/miniapp/core/Bridge.kt.
const MOODS = ['Good', 'Calm', 'Flat', 'Low', 'Hard'];
const hasNote = Number(document.documentElement.dataset.version) > 1;
const find = (id) => document.getElementById(id);
const waiting = new Map();
let nextId = 1;
let days = new Map();

function call(method, params) {
  const id = nextId++;
  miniappHost.postMessage(JSON.stringify({ jsonrpc: '2.0', id, method, params }));
  return new Promise((resolve, reject) => waiting.set(id, { resolve, reject }));
}

miniappHost.onmessage = ({ data }) => {
  const message = JSON.parse(data);
  if (message.method === 'notifications/records/changed') return void load();
  const caller = waiting.get(message.id);
  waiting.delete(message.id);
  if (message.error) caller?.reject(new Error(message.error.message));
  else caller?.resolve(message.result);
};

function dateOf(day) {
  const two = (n) => String(n).padStart(2, '0');
  return `${day.getFullYear()}-${two(day.getMonth() + 1)}-${two(day.getDate())}`;
}

async function load() {
  const found = new Map();
  let cursor;
  do {
    const page = await call('records/list', { type: 'day', limit: 200, ...(cursor && { cursor }) });
    // Newest first, so the first one for a date is the one to show.
    for (const record of page.records) if (!found.has(record.data.date)) found.set(record.data.date, record);
    cursor = page.nextCursor;
  } while (cursor);
  days = found;
  draw();
}

async function save(mood) {
  const date = dateOf(new Date());
  const before = days.get(date);
  const note = find('note').value.trim();
  const data = { date, mood, ...(note && { note }) };
  try {
    if (before) await call('records/update', { id: before.id, expectedVersion: before.version, data });
    else await call('records/create', { type: 'day', data });
    await load();
  } catch (error) {
    find('today').textContent = `Not saved. ${error.message}`;
  }
}

function draw() {
  const now = new Date();
  const today = days.get(dateOf(now))?.data;
  find('today').textContent = today ? `Today is ${today.mood.toLowerCase()}.` : 'Today is empty.';
  find('moods').replaceChildren(...MOODS.map((mood) => {
    const button = document.createElement('button');
    button.textContent = mood;
    button.setAttribute('aria-pressed', String(mood === today?.mood));
    button.onclick = () => save(mood);
    return button;
  }));
  const cells = [];
  for (let day = 1; day <= 31; day++) for (let month = 0; month < 12; month++) {
    const date = new Date(now.getFullYear(), month, day);
    if (date.getMonth() !== month) continue;
    const cell = document.createElement('i');
    cell.style.gridArea = `${day} / ${month + 1}`;
    cell.dataset.mood = days.get(dateOf(date))?.data.mood ?? '';
    cells.push(cell);
  }
  find('year').replaceChildren(...cells);
  find('year').setAttribute('aria-label', `${days.size} days saved`);
}

find('note-field').hidden = !hasNote;
miniappHost.postMessage(JSON.stringify({ jsonrpc: '2.0', method: 'notifications/initialized' }));
load();
