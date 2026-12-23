// The mini-app's side of the platform bridge: JSON-RPC 2.0 in both directions.

interface HostPort {
  postMessage(text: string): void;
  onmessage: ((event: MessageEvent<string>) => void) | null;
}

declare global {
  interface Window {
    /** Added by the platform. */
    miniappHost: HostPort;
  }
}

export interface SavedRecord<T> {
  id: string;
  type: string;
  version: number;
  createdAt: number;
  updatedAt: number;
  data: T;
}

/** The MCP tool result shape. */
export interface ToolResult {
  content: { type: 'text'; text: string }[];
  structuredContent?: Record<string, unknown>;
  isError?: boolean;
}

export type ToolHandler = (args: Record<string, unknown>) => Promise<ToolResult>;

interface Message {
  id?: string | number;
  method?: string;
  params?: { name: string; arguments: Record<string, unknown> };
  result?: unknown;
  error?: { message: string };
}

const pending = new Map<number, { resolve: (value: unknown) => void; reject: (error: Error) => void }>();
let tools: Record<string, ToolHandler> = {};
let nextId = 1;

function send(message: object) {
  window.miniappHost.postMessage(JSON.stringify({ jsonrpc: '2.0', ...message }));
}

function request<T>(method: string, params: object): Promise<T> {
  const id = nextId++;
  return new Promise<T>((resolve, reject) => {
    pending.set(id, { resolve: resolve as (value: unknown) => void, reject });
    send({ id, method, params });
  });
}

async function runTool(message: Message) {
  let result: ToolResult;
  try {
    const handler = tools[message.params?.name ?? ''];
    if (!handler) throw new Error('Unknown tool');
    result = await handler(message.params?.arguments ?? {});
  } catch (error) {
    result = { isError: true, content: [{ type: 'text', text: String(error) }] };
  }
  send({ id: message.id, result });
}

function receive(event: MessageEvent<string>) {
  const message = JSON.parse(event.data) as Message;
  if (message.method === 'tools/call') {
    void runTool(message);
    return;
  }
  const waiting = pending.get(Number(message.id));
  if (!waiting) return;
  pending.delete(Number(message.id));
  if (message.error) waiting.reject(new Error(message.error.message));
  else waiting.resolve(message.result);
}

/** Call once at startup. The platform can call tools as soon as this returns. */
export function connect(handlers: Record<string, ToolHandler>) {
  tools = handlers;
  window.miniappHost.onmessage = receive;
  send({ method: 'notifications/initialized' });
}

export const records = {
  async list<T>(type: string, limit = 50): Promise<SavedRecord<T>[]> {
    return (await request<{ records: SavedRecord<T>[] }>('records/list', { type, limit })).records;
  },
  create: <T>(type: string, data: T) => request<SavedRecord<T>>('records/create', { type, data }),
};
