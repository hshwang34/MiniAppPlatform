// Where each of the three ideas begins to look for its design. Dealt by code, so that three ideas never begin in the
// same corner, whatever the model would have chosen by itself.

const GROUND = [
  'a pale page with a warm or cool tint',
  'a dark page',
  'a page in one strong color',
  'a white page with one loud area',
];
const SHAPES = [
  'sharp corners and straight rules',
  'very round, soft shapes',
  'thin outlines, hardly anything filled',
  'large blocks that touch each other',
];
const LETTERS = ['a serif leads', 'a mono leads', 'a round sans leads', 'a plain sans, very large against very small'];
const ORDER = [
  'one picture of the thing itself fills the screen',
  'large words carry it',
  'unequal pieces, one much larger than the rest',
  'a strip or a path to move along',
];

/** Three starting points that share nothing, the same ones for the same words. */
export function starts(words: string): string[] {
  let seed = 0;
  for (const c of words) seed = (seed * 31 + c.codePointAt(0)!) >>> 0;
  return [0, 1, 2].map((i) =>
    [GROUND, SHAPES, LETTERS, ORDER].map((axis, at) => axis[((seed >>> (at * 2)) + i) % axis.length]).join('; '),
  );
}
