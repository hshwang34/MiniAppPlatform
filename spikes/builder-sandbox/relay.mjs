// Local relay: takes a throwaway key from the agent and adds the real one.
import { createServer } from 'node:http';

const API = 'https://api.anthropic.com';
const PATHS = new Set(['/v1/messages', '/v1/messages/count_tokens']);

export async function startRelay({ token, upstream }) {
  const seen = [];
  const server = createServer(async (request, response) => {
    // Only the parsed path is checked and forwarded, never the raw address.
    const target = request.url.startsWith('/') && URL.parse(request.url, 'http://relay');
    if (!target || target.host !== 'relay') return response.writeHead(400).end();
    const path = target.pathname;
    const chunks = [];
    for await (const chunk of request) chunks.push(chunk);
    const body = Buffer.concat(chunks).toString();
    const allowed = request.method === 'POST' && PATHS.has(path) && request.headers['x-api-key'] === token;
    seen.push({ method: request.method, path, allowed, body });
    if (!allowed) return response.writeHead(403).end();
    await upstream({ path: path + target.search, body, headers: request.headers, response });
  });
  await new Promise((done) => server.listen(0, '127.0.0.1', done));
  return { port: server.address().port, seen, close: () => { server.closeAllConnections(); server.close(); } };
}

/** Forwards to the real API. Used only with `node live.mjs`, which costs money. */
export function claudeApi(key) {
  return async ({ path, body, headers, response }) => {
    const pass = Object.fromEntries(Object.entries(headers).filter(([name]) => name.startsWith('anthropic-')));
    const target = new URL(path, API);
    if (target.origin !== API) return response.writeHead(403).end();
    const answer = await fetch(target, {
      method: 'POST', redirect: 'error', body, headers: { ...pass, 'content-type': 'application/json', 'x-api-key': key },
    });
    response.writeHead(answer.status, { 'content-type': answer.headers.get('content-type') ?? 'application/json' });
    for await (const chunk of answer.body) response.write(chunk);
    response.end();
  };
}

/** A free stand-in for the API that plays back fixed tool calls. */
export function scriptedApi(steps) {
  return async ({ path, body, response }) => {
    if (path.includes('count_tokens')) {
      return response.writeHead(200, { 'content-type': 'application/json' }).end('{"input_tokens":10}');
    }
    const { messages, model, stream, tools } = JSON.parse(body);
    const done = messages.flatMap((m) => (Array.isArray(m.content) ? m.content : [])).filter((c) => c.type === 'tool_result').length;
    const step = tools?.length ? steps[done] : undefined;
    if (step?.hang) return; // leaves the request open, to test cancelling
    const block = step
      ? { type: 'tool_use', id: `toolu_${done}`, name: step.name, input: step.input }
      : { type: 'text', text: 'Finished.' };
    const stop_reason = step ? 'tool_use' : 'end_turn';
    const message = { id: `msg_${done}`, type: 'message', role: 'assistant', model, stop_sequence: null };
    const usage = { input_tokens: 10, output_tokens: 10 };
    if (!stream) {
      return response.writeHead(200, { 'content-type': 'application/json' })
        .end(JSON.stringify({ ...message, content: [block], stop_reason, usage }));
    }
    response.writeHead(200, { 'content-type': 'text/event-stream' });
    const send = (type, data) => response.write(`event: ${type}\ndata: ${JSON.stringify({ type, ...data })}\n\n`);
    send('message_start', { message: { ...message, content: [], stop_reason: null, usage } });
    send('content_block_start', { index: 0, content_block: step ? { ...block, input: {} } : { type: 'text', text: '' } });
    send('content_block_delta', { index: 0, delta: step
      ? { type: 'input_json_delta', partial_json: JSON.stringify(step.input) }
      : { type: 'text_delta', text: block.text } });
    send('content_block_stop', { index: 0 });
    send('message_delta', { delta: { stop_reason, stop_sequence: null }, usage });
    send('message_stop', {});
    response.end();
  };
}
