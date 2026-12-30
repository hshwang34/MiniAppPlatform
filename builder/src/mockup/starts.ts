// Where the ideas begin to look for their design. Dealt by code, so that they never begin in the same corner,
// whatever the model would have chosen by itself. One idea is always the classic look.

const GROUND = [
  'a pale page with a warm or cool tint',
  'a dark page with one glowing color',
  'a page in one strong color',
  'a white page with one loud area',
];
const SHAPES = [
  'sharp corners and straight rules',
  'very round, soft shapes',
  'thin outlines, hardly anything filled',
  'large blocks that touch each other',
];
const ORDER = [
  'one picture of the thing itself fills the screen',
  'large words carry it',
  'unequal pieces, one much larger than the rest',
  'a path that runs down the screen',
];

/** Two starting points that share nothing, the same ones for the same words. The third idea is the classic look. */
export function starts(words: string): string[] {
  let seed = 0;
  for (const c of words) seed = (seed * 31 + c.codePointAt(0)!) >>> 0;
  return [0, 2].map((i) =>
    [GROUND, SHAPES, ORDER].map((axis, at) => axis[((seed >>> (at * 2)) + i) % axis.length]).join('; '),
  );
}
