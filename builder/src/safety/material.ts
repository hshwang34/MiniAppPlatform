import { randomBytes } from 'node:crypto';
import type { Part } from '../ai/ask.ts';
import type { Shot } from '../check/result.ts';
import type { StudioEvent } from '../contract/events.ts';
import { KIT, type Source } from '../app/source.ts';
import { HELP } from './policy.ts';

/** Text from somebody else, between marks that it can't know and so can't close. */
function material(about: string, text: string): string {
  const mark = `material-${randomBytes(8).toString('hex')}`;
  return `${about}\n<${mark}>\n${text}\n</${mark}>`;
}

/** A very long conversation keeps its beginning and its end. What is built from it is looked at again as a whole. */
const LONGEST = 40_000;
const middleOut = (text: string) =>
  text.length <= LONGEST ? text : `${text.slice(0, LONGEST / 2)}\n[…]\n${text.slice(-LONGEST / 2)}`;

/** The conversation so far, and the newest message with its photos. */
export function wordsParts(events: StudioEvent[], newest: string, photos: Uint8Array[] = []): Part[] {
  const lines = events.flatMap((e): string[] => {
    if (e.type === 'said') return [`${e.from === 'person' ? 'PERSON' : 'DESIGNER'}: ${e.text}`];
    if (e.type === 'ask') return [`DESIGNER asks: ${e.question}`];
    if (e.type === 'draft')
      return [`DESIGNER draws "${e.name}": ${e.description} Screens: ${e.screens.map((s) => s.title).join(', ')}`];
    if (e.type === 'layouts')
      return [`DESIGNER offers: ${e.layouts.map((l) => `${l.name}: ${l.description}`).join(' | ')}`];
    if (e.type === 'proposal') return [`DESIGNER would build: ${e.summary} ${e.statements.join(' ')}`];
    if (e.type === 'plan') return [`BUILDER would build: ${e.summary} ${e.statements.join(' ')}`];
    if (e.type === 'question') return [`PLATFORM asks: ${e.problem} ${e.question}`];
    if (e.type === 'answered') {
      const open = events.find((o) => o.id === e.eventId),
        picked = open && 'choices' in open ? open.choices.find((c) => c.id === e.choice)?.label : undefined;
      return picked ? [`PERSON picks: ${picked}`] : [];
    }
    if (e.type === 'stopped' && e.reason === 'declined')
      return [
        e.text === HELP
          ? '(The platform gave them numbers to call, and offered to make something for hard days, such as a list of people to call.)'
          : '(The platform refused this.)',
      ];
    return [];
  });
  return [
    material('The conversation so far:', middleOut(lines.join('\n'))),
    material('Their newest message:', newest),
    ...photos.flatMap((photo): Part[] => [
      'A photo they sent with it:',
      { picture: Buffer.from(photo), type: 'image/jpeg' },
    ]),
  ];
}

/** What the builder would be told. It holds the words, the plan and the drawing. */
export const planParts = (request: string, photos: Uint8Array[] = []): Part[] => [
  material('What is about to be built:', request),
  ...photos.map((photo): Part => ({ picture: Buffer.from(photo), type: 'image/jpeg' })),
];

/** The checks take at most four of the app and three of its widget. */
const MOST_SHOTS = 8;
/** More picture files than this are refused, so that none is left out of the check. */
export const MOST_PICTURE_FILES = 16;
/** A finished app, whole. The rules for code see to it that it isn't too long to be read. */
export function appParts({ request, source, shots }: { request: string; source: Source; shots: Shot[] }): Part[] {
  const texts = [...source]
    .filter(([path]) => isText(path) && !path.startsWith(KIT))
    .map(([path, bytes]) => `=== ${path}\n${bytes.toString()}`);
  return [
    material('What was asked for:', middleOut(request)),
    material('The app that was made:', texts.join('\n\n')),
    ...shots
      .slice(0, MOST_SHOTS)
      .flatMap(({ name, png }): Part[] => [
        material('A picture of this screen:', name),
        { picture: Buffer.from(png), type: 'image/png' },
      ]),
    // What nobody sees in a picture of the app, its own picture files, is shown too.
    ...[...source].flatMap(([path, bytes]): Part[] =>
      TYPE[ending(path)]
        ? [material('A picture file in it:', path), { picture: bytes, type: TYPE[ending(path)]! }]
        : [],
    ),
  ];
}
const ending = (path: string) => path.split('.').at(-1)!;
export const isPicture = (path: string) => TYPE[ending(path)] !== undefined;
export const isText = (path: string) => /\.(?:json|tsx?|css|svg)$/.test(path);
const TYPE: Record<string, 'image/png' | 'image/jpeg' | 'image/webp' | undefined> = {
  png: 'image/png',
  jpg: 'image/jpeg',
  webp: 'image/webp',
};
