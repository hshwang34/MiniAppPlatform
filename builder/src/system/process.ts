import { spawn, type ChildProcess } from 'node:child_process';

export interface Finished {
  code: number | null;
  output: string;
  ended: 'exit' | 'timeout' | 'stopped';
}

export interface Command {
  argv: string[];
  cwd: string;
  /** Always explicit. The builder's own environment may hold keys. */
  env: Record<string, string>;
}

const MAX_OUTPUT = 200_000;
/** How long output may still arrive after a program has ended. */
const LAST_OUTPUT_MS = 1000;
const running = new Set<ChildProcess>();

/** Ends a program and everything it started. Each one leads its own process group. */
export function end(child: ChildProcess) {
  if (!child.pid) return;
  try {
    process.kill(-child.pid, 'SIGKILL');
  } catch {
    // Already gone.
  }
}

// Covers a builder that exits early, for example when its terminal closes.
process.on('exit', () => running.forEach(end));

export function start(command: Command, stdin: 'ignore' | 'pipe' = 'ignore'): ChildProcess {
  const [file, ...args] = command.argv;
  const child = spawn(file!, args, {
    cwd: command.cwd,
    env: command.env,
    detached: true,
    stdio: [stdin, 'pipe', 'pipe'],
  });
  running.add(child);
  child.once('exit', () => {
    // Whatever the program left running in its group ends with it.
    end(child);
    // Something that left the group can hold the output open, and `close` would wait for it.
    const timer = setTimeout(() => {
      child.stdout?.destroy();
      child.stderr?.destroy();
    }, LAST_OUTPUT_MS);
    child.once('close', () => clearTimeout(timer));
  });
  child.on('close', () => running.delete(child));
  return child;
}

export function run(command: Command, options: { timeoutMs: number; signal?: AbortSignal }): Promise<Finished> {
  return new Promise((resolve, reject) => {
    if (options.signal?.aborted) return resolve({ code: null, output: '', ended: 'stopped' });
    const child = start(command);
    let output = '';
    let ended: Finished['ended'] = 'exit';
    const stop = (why: 'timeout' | 'stopped') => {
      ended = why;
      end(child);
    };
    const timer = setTimeout(stop, options.timeoutMs, 'timeout');
    const abort = () => stop('stopped');
    options.signal?.addEventListener('abort', abort, { once: true });
    const collect = (data: Buffer) => {
      if (output.length < MAX_OUTPUT) output += data.toString();
    };
    child.stdout!.on('data', collect);
    child.stderr!.on('data', collect);
    const settle = () => {
      clearTimeout(timer);
      options.signal?.removeEventListener('abort', abort);
    };
    child.on('error', (error) => {
      settle();
      reject(error);
    });
    child.on('close', (code) => {
      settle();
      resolve({ code, output: output.slice(0, MAX_OUTPUT), ended });
    });
  });
}
