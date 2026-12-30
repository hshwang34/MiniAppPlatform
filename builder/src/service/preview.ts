import { LISTING, readListing } from '../app/listing.ts';
import type { Manifest } from '../app/manifest.ts';
import type { CheckedApp } from '../check/result.ts';
import type { Choice, Picture } from '../contract/events.ts';
import { emit, type Entry } from './store.ts';
import { abilities, shownText, unlistedText } from './words.ts';

const PREVIEW: Choice[] = [
  { id: 'approve', label: 'Approve' },
  { id: 'discard', label: 'Discard' },
];

/** The listing of a checked app, read here once more, because only a listing without any problem may be shown or kept. */
export const listingOf = (app: CheckedApp, said: string[]) =>
  readListing(app.source.get(LISTING)?.toString(), app.manifest, { examples: app.description.examples, said });

type Listed = ReturnType<typeof listingOf>;

export interface Ready {
  manifest: Manifest;
  /** Its card for others, or what is wrong with it. */
  listed: Listed;
  pictures: Picture[];
  /** What the app no longer does, because the change asked for something else. */
  replaced: { scenario: string; because: string }[];
  /** The app works, and its widget doesn't. */
  noWidget: boolean;
  /** The assistant has to ask again before it uses the app. */
  resetsAccess: boolean;
}

/** Shows a checked app to the person, who approves it or throws it away. */
export function showPreview(entry: Entry, { manifest, listed, pictures, replaced, noWidget, resetsAccess }: Ready) {
  const { project, work } = entry;
  const say = (text: string) => emit(entry, { type: 'said', from: 'agent', text });
  project.name = manifest.name;
  project.step = 'preview';
  // The words are the build agent's, so they are shown as text and cut short.
  for (const { scenario, because } of replaced)
    say(`The app no longer does this: ${shownText(scenario, 120)}. ${shownText(because, 300)}`);
  if (work.left?.length)
    say(
      `Left out, as you chose: ${work.left
        .slice(0, 5)
        .map((part) => shownText(part, 120))
        .join('; ')}.`,
    );
  delete work.left;
  if (noWidget)
    say('The app works, but its widget didn’t turn out well, so it has none yet. Ask for a widget to try again.');
  if (!listed.listing) say(unlistedText(listed.problems));
  emit(entry, {
    type: 'preview',
    name: manifest.name,
    version: manifest.versionCode,
    pictures,
    ...abilities(manifest),
    ...(listed.listing ? { tagline: listed.listing.tagline } : {}),
    resetsAccess,
    choices: PREVIEW,
  });
  project.running = false;
}
