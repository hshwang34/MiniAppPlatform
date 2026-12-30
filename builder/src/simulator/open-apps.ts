import type { Question as Asking } from '../app/catalog.ts';
import type { AppDescription } from '../app/manifest.ts';
import { moveDays } from '../app/samples.ts';
import { TODAY } from '../check/places.ts';
import type { Version } from '../deliver/versions.ts';
import { FakeGateway, type Session } from '../gateway/fake.ts';
import { Refused } from './refused.ts';

interface Told {
  /** Something changed that the page around the app shows. */
  changed: () => void;
  /** A message for the app itself. */
  push: (number: number, text: string) => void;
}

/** The finished apps that someone has opened, each with the data it saved. A gateway stands in for the phone. */
export class OpenApps {
  private readonly read: (number: number) => Promise<Version>;
  private readonly told: Told;
  private readonly open = new Map<number, { gateway: FakeGateway; session?: Session }>();

  constructor(read: (number: number) => Promise<Version>, told: Told) {
    [this.read, this.told] = [read, told];
  }

  /** What the platform asks the person for one of the apps. */
  get asking(): (Asking & { number: number }) | undefined {
    const [number, one] = [...this.open].findLast(([, { gateway }]) => gateway.outside.question) ?? [];
    return number && one ? { number, ...one.gateway.outside.question! } : undefined;
  }

  /** Opens an app anew. `keep` goes on with what is saved. */
  async start(number: number, data: 'keep' | 'examples' | 'empty') {
    const before = this.open.get(number) ?? this.open.get(number - 1);
    if (data !== 'keep' || !this.open.has(number)) {
      const version = await this.read(number).catch(() => {
        throw new Refused(400, 'There is no such app.');
      });
      // Blocks answer with made-up data here too. Only the clock and the person's answers are real.
      const gateway = new FakeGateway(version.manifest);
      gateway.outside.onQuestion = this.told.changed;
      // A new version opens with what was saved in the one before, as on the phone.
      if (data === 'keep' && before)
        for (const r of before.gateway.all().reverse()) gateway.seed(r.type, [r.data], () => r.createdAt);
      else if (data !== 'empty') seedExamples(gateway, version);
      this.open.set(number, { gateway });
    }
    const opened = this.open.get(number)!;
    if (opened.session) {
      opened.session.reload();
      opened.session.closed = true;
    }
    opened.session = opened.gateway.openScreen();
    opened.session.push = (text) => this.told.push(number, text);
  }

  answer(number: number, answer: 'allow' | 'not_now', operations?: string[]) {
    const outside = this.open.get(number)?.gateway.outside;
    if (!outside?.question) throw new Refused(400, 'Nothing is asked here any more.');
    outside.person(answer, operations);
  }

  /** Passes on what an app says to the phone, and hands back the answer. */
  receive(number: number, text: string): string | undefined {
    return this.open.get(number)?.session?.receive(text);
  }
}

/** Examples are written around the day our checks pretend it is, so they move to the real one. */
function seedExamples(gateway: FakeGateway, version: Version) {
  const { examples } = JSON.parse(version.source.get('app.json')!.toString()) as AppDescription;
  const days = (Date.parse(new Date().toLocaleDateString('sv')) - Date.parse(TODAY)) / 86_400_000;
  for (const [type, items] of Object.entries(moveDays(examples, days))) {
    gateway.seed(type, items, (i) => Date.now() - (items.length - i) * 60_000);
  }
}
