/** Whose turn it is. One project at a time, in the order they came. */
export class Queue {
  private readonly turn: (id: string, signal: AbortSignal) => Promise<void>;
  private readonly failed: (error: unknown) => void;
  private readonly waiting: string[] = [];
  private current?: { id: string; stop: AbortController; done: Promise<void> };
  /** The service is stopping, so nobody gets a turn any more. */
  closing = false;

  constructor(turn: (id: string, signal: AbortSignal) => Promise<void>, failed: (error: unknown) => void) {
    [this.turn, this.failed] = [turn, failed];
  }

  get length() {
    return this.waiting.length;
  }

  /** The work that is running was told to stop. */
  get stopped() {
    return !!this.current?.stop.signal.aborted;
  }

  add(id: string) {
    this.waiting.push(id);
    this.next();
  }

  /** Takes a project out before its turn. False when it wasn't waiting. */
  drop(id: string): boolean {
    const place = this.waiting.indexOf(id);
    if (place >= 0) this.waiting.splice(place, 1);
    return place >= 0;
  }

  /** It is this project's turn, and nobody has stopped it yet. */
  running(id: string): boolean {
    return this.current?.id === id && !this.current.stop.signal.aborted;
  }

  stop(reason?: unknown) {
    this.current?.stop.abort(reason);
  }

  /** Whether a project that is added now has to wait for another one. */
  behind(id: string): boolean {
    return (!!this.current && this.current.id !== id) || this.waiting.length > 0;
  }

  /** Stops the work and waits for its programs to end. */
  async close() {
    this.closing = true;
    // The reason tells a shutdown from the person's own cancel, so that what they just said is kept for the next start.
    this.stop('closing');
    await this.current?.done;
  }

  private next() {
    if (this.current || this.closing) return;
    const id = this.waiting.shift();
    if (!id) return;
    const stopper = new AbortController();
    const done = this.turn(id, stopper.signal)
      .catch((error) => this.failed(error))
      .then(() => {
        this.current = undefined;
        this.next();
      });
    this.current = { id, stop: stopper, done };
  }
}
