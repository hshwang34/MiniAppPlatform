import assert from 'node:assert/strict';
import { access, readFile } from 'node:fs/promises';
import { join } from 'node:path';
import { test } from 'node:test';
import { wcagContrast } from 'culori';
import { KIT_FOLDER } from '../src/browser/pictures.ts';
import { COLORS, dressed, isLook, paint, THEMES, type ColorName, type ThemeName } from '../src/mockup/looks.ts';

const themes = Object.keys(THEMES) as ThemeName[],
  colors = Object.keys(COLORS) as ColorName[];

test('every theme can be read in every color, by day and by night', () => {
  const weak: string[] = [];
  for (const theme of themes)
    for (const color of colors)
      for (const mode of ['light', 'dark'] as const) {
        const c = paint({ theme, color }, mode);
        const need = (least: number, front: string, ...backs: string[]) => {
          for (const back of backs) {
            const found = wcagContrast(c[front]!, c[back]!);
            if (!(found >= least))
              weak.push(`${theme} ${color} ${mode}: ${front} on ${back} is ${found.toFixed(2)}, not ${least}`);
          }
        };
        const grounds = ['board', 'sheet', ...(c.glow ? ['glow'] : [])];
        need(4.5, 'ink', ...grounds, 'c1', 'c2', 'c3', 'c4', 'c5', 'c6');
        need(4.5, 'ink-soft', ...grounds);
        need(4.5, 'link', ...grounds);
        need(4.5, 'danger', ...grounds);
        need(4.5, 'on-accent', 'accent');
        need(3, 'control', ...grounds);
      }
  assert.deepEqual(weak, []);
});

test('each theme brings its own CSS and font, in a form the real app may use too', async () => {
  for (const theme of themes) {
    const css = await dressed({}, { theme, color: THEMES[theme].color });
    const { font } = THEMES[theme] as { font?: string };
    if (font) {
      assert.ok(css.includes(`font-${font}.woff2`), theme);
      await access(join(KIT_FOLDER, `font-${font}.woff2`));
      assert.match(await readFile(join(KIT_FOLDER, `font-${font}-OFL.txt`), 'utf8'), /SIL Open Font License/);
    }
    assert.ok(!/https?:/.test(css), theme);
  }
  assert.ok(isLook({ theme: 'plain', color: 'gray' }));
  assert.ok(!isLook({ theme: 'constructor', color: 'gray' }) && !isLook({ theme: 'plain', color: 'nope' }));
});
