import type { Manifest } from '../manifest.ts';
import type { StudioEvent } from '../service/contract.ts';
import type { AppFacts, Card } from './card.ts';
import type { Entry } from './playground.ts';

type Of<T extends StudioEvent['type']> = Extract<StudioEvent, { type: T }>;

/** What had been said and agreed by the time this version was signed. Later talk belongs to the next version. */
function upTo(manifest: Manifest, events: StudioEvent[]) {
  const end = events.findLastIndex((e) => e.type === 'ready' && e.appId === manifest.id && e.version === manifest.versionCode);
  if (end < 0) throw new Error(`Version ${manifest.versionCode} of ${manifest.name} has not been signed yet.`);
  const before = events.slice(0, end);
  const last = <T extends StudioEvent['type']>(type: T, fits: (e: Of<T>) => boolean = () => true) =>
    before.findLast((e): e is Of<T> => e.type === type && fits(e as Of<T>));
  const agreed = last('proposal', (p) => before.some((e) => e.type === 'answered' && e.eventId === p.id && e.choice === 'build'));
  const notes = Object.fromEntries((last('notes')?.notes ?? []).map((n) => [n.about, n.text])) as AppFacts['notes'];
  return { notes, statements: agreed?.statements ?? [], sha256: (events[end] as Of<'ready'>).package.sha256 };
}

/** What a card is written from. The person's own messages are left out, because they can hold anything. */
export function factsOf(manifest: Manifest, events: StudioEvent[]): AppFacts {
  const { notes, statements } = upTo(manifest, events);
  const saved = manifest.dataTypes.map((type) => {
    const fields = (type.schema as { properties?: Record<string, { title?: string }> }).properties ?? {};
    return `${type.title}: ${Object.entries(fields).map(([name, field]) => field.title ?? name).join(', ')}`;
  });
  return { name: manifest.name, about: manifest.about ?? '', notes, statements, saved };
}

export function entryOf({ manifest, events, card, ...choices }: { manifest: Manifest; events: StudioEvent[]; card: Card } & Pick<Entry, 'author' | 'state' | 'mayRemix'>): Entry {
  const { notes, statements, sha256 } = upTo(manifest, events);
  return {
    ...choices, id: manifest.id, name: manifest.name, version: manifest.versionCode, manifest, statements, sha256,
    about: manifest.about ?? '', moment: notes.moment ?? '', feel: notes.feel ?? '', card,
  };
}
