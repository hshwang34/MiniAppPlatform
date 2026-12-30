// A stand-in for the key relay that only talks to a scripted API. It never sees a real key and has no way to use one.
// The relay for real requests is builder/src/agent/relay.ts.
import { createServer } from 'node:http';

const TARGETS = new Set(['/v1/messages', '/v1/messages?beta=true', '/v1/messages/count_tokens', '/v1/messages/count_tokens?beta=true']);

export async function startScriptedRelay({ token, upstream }) {
  const seen = [];
  const server = createServer(async (request, response) => {
    const allowed = request.method === 'POST' && TARGETS.has(request.url) && request.headers['x-api-key'] === token;
    const entry = { method: request.method, path: request.url, allowed, body: '' };
    seen.push(entry);
    if (!allowed) return response.writeHead(403, { connection: 'close' }).end();
    for await (const chunk of request.setEncoding('utf8')) entry.body += chunk;
    await upstream({ url: request.url, body: entry.body, response });
  });
  await new Promise((done) => server.listen(0, '127.0.0.1', done));
  return { port: server.address().port, seen, close: () => { server.closeAllConnections(); server.close(); } };
}

/** A free stand-in for the API that plays back fixed tool calls. */
export function scriptedApi(steps) {
  return async ({ url, body, response }) => {
    if (url.includes('count_tokens')) {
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
