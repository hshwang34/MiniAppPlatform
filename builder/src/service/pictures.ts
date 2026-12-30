import { pngSize } from '../browser/pictures.ts';
import { MAX_PHOTOS } from '../build/request.ts';
import type { Picture } from '../contract/events.ts';
import type { Store, Work } from './store.ts';

/** The photos that came with what the person said. An AI gets the newest. */
export async function photosOf(store: Store, work: Work): Promise<Uint8Array[]> {
  return Promise.all(
    work.said
      .flatMap((s) => s.photos)
      .slice(-MAX_PHOTOS)
      .map((file) => store.file(file)),
  );
}

/** Keeps a picture for the phone to fetch. */
export async function keepPicture(store: Store, png: Uint8Array, description: string): Promise<Picture> {
  return { fileId: await store.putFile(png), ...pngSize(png), description: description.slice(0, 300) };
}
