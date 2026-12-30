// What `make <name> gallery` writes for the Playground, from the listing of the finished version alone.
import assert from 'node:assert/strict';
import { existsSync } from 'node:fs';
import { readFile, writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import { test } from 'node:test';
import { toGallery } from '../src/deliver/gallery.ts';
import type { Listing } from '../src/app/listing.ts';
import { tempFolder } from './helpers.ts';

const LISTING: Listing = {
  tagline: 'Mood diary',
  card: {
    purpose: 'Remember how each day felt',
    action: 'Pick one mood for today',
    keeps: 'One mood for each day',
    words: ['mood', 'feelings', 'diary', 'journal', 'how was my day', 'mood log', 'year in moods', 'emotions'],
  },
  wish: 'A diary with one mood for every day of the year',
  asks: [],
};
const json = async (file: string) => JSON.parse(await readFile(file, 'utf8')) as Record<string, string>;

test('the tagline, the wish and both pictures are written from the listing, and other apps keep their place', async (t) => {
  const gallery = await tempFolder(t);
  await writeFile(
    join(gallery, 'taglines.json'),
    JSON.stringify({ 'app.first': 'Sleep tracking', 'app.mood': 'Old words', 'app.last': 'Plant care' }),
  );
  await writeFile(
    join(gallery, 'words.json'),
    JSON.stringify({ 'app.mood': 'I am Robin and I want my moods, call me on 555 0100' }),
  );
  const said = await toGallery(gallery, 'app.mood', {
    listing: LISTING,
    pictures: { light: Buffer.from('light'), dark: Buffer.from('dark') },
  });
  assert.deepEqual(Object.entries(await json(join(gallery, 'taglines.json'))), [
    ['app.first', 'Sleep tracking'],
    ['app.mood', 'Mood diary'],
    ['app.last', 'Plant care'],
  ]);
  assert.deepEqual(
    await json(join(gallery, 'words.json')),
    { 'app.mood': 'A diary with one mood for every day of the year' },
    "never the person's own message",
  );
  assert.equal(await readFile(join(gallery, 'app.mood.png'), 'utf8'), 'light');
  assert.equal(await readFile(join(gallery, 'app.mood-dark.png'), 'utf8'), 'dark');
  assert.match(said.join('\n'), /Mood diary/);
});

test('without a listing nothing is made up: the app is left out of both files, and the script says what to do', async (t) => {
  const gallery = await tempFolder(t);
  await writeFile(join(gallery, 'taglines.json'), JSON.stringify({ 'app.mood': 'Old words' }));
  await writeFile(join(gallery, 'app.mood-dark.png'), 'old');
  const said = await toGallery(gallery, 'app.mood', { pictures: { light: Buffer.from('light') } });
  assert.deepEqual(await json(join(gallery, 'taglines.json')), {});
  assert.deepEqual(await json(join(gallery, 'words.json')), {});
  assert.ok(
    existsSync(join(gallery, 'app.mood.png')) && !existsSync(join(gallery, 'app.mood-dark.png')),
    'a picture of another version does not stay',
  );
  assert.match(said.join('\n'), /no listing.*listing <file>/s);
});
