const waiting = new Map();
let nextId = 1;
const post = (message) => miniappHost.postMessage(JSON.stringify({ jsonrpc: '2.0', ...message }));
const request = (method, params) => new Promise((resolve) => {
  const id = nextId++;
  waiting.set(id, resolve);
  post({ id, method, params });
});

const tools = {
  send: ({ method, params }) => request(method, params),
  origin: () => ({ origin: location.origin }),
  answer_then_loop: () => {
    // Late enough for the answer to leave the page first.
    setTimeout(() => { for (;;); }, 20);
    return { answered: true };
  },
  async stage_then_hang() {
    await request('records/create', { type: 'entry', data: { note: 'staged', value: 1 } });
    for (;;);
  },
};

miniappHost.onmessage = async ({ data }) => {
  const message = JSON.parse(data);
  if (message.method !== 'tools/call') return waiting.get(message.id)?.(message);
  const reply = await tools[message.params.name](message.params.arguments);
  post({ id: message.id, result: { content: [], structuredContent: reply } });
};
post({ method: 'notifications/initialized' });
