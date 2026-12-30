// The files the Playground reads about an app, written from the listing of its finished version. Nothing here is
// typed by hand, and nothing comes from what the person wrote.
import { mkdir, readFile, rm, writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import { listed } from '../app/catalog.ts';
import type { Listing } from '../app/listing.ts';

const read = async (file: string) =>
  JSON.parse(await readFile(file, 'utf8').catch(() => '{}')) as Record<string, string>;
const write = (file: string, all: Record<string, string>) => writeFile(file, JSON.stringify(all, null, 2) + '\n');

/**
 * Puts an app's tagline into taglines.json, its wish into words.json and its two pictures beside them, by package ID.
 * An app that is already there keeps its place, because the Playground shows apps in the order of taglines.json.
 * Returns what to tell whoever ran the script.
 */
export async function toGallery(
  gallery: string,
  appId: string,
  about: { listing?: Listing; pictures: { light?: Uint8Array; dark?: Uint8Array } },
): Promise<string[]> {
  await mkdir(gallery, { recursive: true });
  const said: string[] = [];
  const { listing, pictures } = about;
  for (const [file, text] of [
    ['taglines.json', listing?.tagline],
    ['words.json', listing?.wish],
  ] as const) {
    const all = await read(join(gallery, file));
    if (text) all[appId] = text;
    else delete all[appId];
    await write(join(gallery, file), all);
  }
  said.push(
    listing
      ? `    Tagline: ${listing.tagline}\n    Could be made from: ${listing.wish}${listing.uses ? `\n    Uses: ${listed(listing.uses)}` : ''}`
      : '    This version has no listing, so the Playground shows only its name. Complete it with: npm run make -- <name> listing <file>',
  );
  for (const [look, file] of [
    ['light', `${appId}.png`],
    ['dark', `${appId}-dark.png`],
  ] as const) {
    const png = pictures[look];
    if (png) await writeFile(join(gallery, file), png);
    else await rm(join(gallery, file), { force: true });
    said.push(
      png
        ? `    First screen, ${look}: gallery/${file}`
        : `    No picture of the first screen (${look}) was kept with this version, so gallery/${file} is left out.`,
    );
  }
  return said;
}
