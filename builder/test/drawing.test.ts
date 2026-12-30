import assert from 'node:assert/strict';
import { test } from 'node:test';
import { widgetProblems } from '../src/check/source.ts';
import { drawingProblems, widgetOfApp } from '../src/build/drawing.ts';
import { readKit } from '../src/app/kit.ts';
import { template, withFiles } from './helpers.ts';

const APP = {
  'src/App.tsx': "import { Shelf } from './Drawing';\nexport const App = () => <Shelf books={3} />;",
  'src/Drawing.tsx':
    'export const Shelf = ({ books }: { books: number }) => <p style={{ color: "#123456" }}>{books}</p>;',
};
const WIDGET = {
  'src/Widget.tsx': "import { Shelf } from './Drawing';\nexport const Widget = () => <Shelf books={3} />;",
  'listing.json': '{"tagline":"Book list"}',
};

test('the drawing is shared: the screen and the widget use it, and the widget brings no color or font of its own', async () => {
  const kit = await readKit(),
    base = withFiles(await template(), { ...APP, ...WIDGET });
  const said = (files: Record<string, string>) =>
    [...drawingProblems(withFiles(base, files)), ...widgetOfApp(withFiles(base, files), kit)]
      .map((p) => p.message)
      .join('\n');
  assert.equal(said({}), '');
  assert.equal(
    said({
      'src/Drawing.tsx': 'export const Shelf = ({ records }: { records: number }) => <p>{records} blocks</p>;',
      'src/App.tsx': APP['src/App.tsx'].replace('books', 'records'),
      'src/Widget.tsx': WIDGET['src/Widget.tsx'].replace('books', 'records'),
    }),
    '',
    'a word is no call',
  );
  assert.match(said({ 'src/App.tsx': 'export const App = () => null;' }), /No part of the screen uses/);
  assert.match(
    said({
      'src/Drawing.tsx': "import { useState } from 'react';\nexport const Shelf = () => { useState(1); return null; };",
    }),
    /uses useState/,
  );
  assert.match(said({ 'src/Widget.tsx': 'export const Widget = () => <p>3</p>;' }), /doesn't use the app's drawing/);
  assert.match(
    widgetProblems(base, { dataTypes: [{}] } as never).join(),
    /reads nothing that is saved/,
    'the drawing alone reads nothing',
  );
  assert.equal(
    said({ 'src/widget.css': '.w { fill: url(#face); mask: url("#bed"); }' }),
    '',
    'the name of a part of a picture is no color',
  );
  assert.match(said({ 'src/widget.css': '.w { color: #ff0000; font-family: Papyrus; }' }), /#ff0000[\s\S]*papyrus/);
  assert.equal(said({ 'src/widget.css': '.w { color: #123456; font-family: var(--text-font); }' }), '');
});
