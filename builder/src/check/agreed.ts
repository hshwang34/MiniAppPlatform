import { KIT, type Source } from '../app/source.ts';
import { drawnScreens } from '../browser/draft.ts';
import type { Seen } from './scenarios.ts';

/** `css` is src/design.css as it was handed over, and `html` the screens of the draft. */
export interface Agreed {
  css: string;
  html?: string;
}
export const DESIGN = 'src/design.css';

export function designProblems(source: Source, agreed: Agreed): string[] {
  if (source.get(DESIGN)?.toString() !== agreed.css) {
    return [
      `${DESIGN} is not the design the person agreed to. Leave that file exactly as it was given to you, and put rules of your own into another .css file.`,
    ];
  }
  const imported = [...source].some(
    ([path, bytes]) =>
      !path.startsWith(KIT) && /\.tsx?$/.test(path) && /import\s+['"][^'"]*\/design\.css['"]/.test(bytes.toString()),
  );
  return imported
    ? []
    : [
        `The agreed design is not used: no file imports ./design.css. Import it in src/App.tsx and build the screens from its classes, as in the draft.`,
      ];
}

/** The headings and buttons of the draft are in the app, on screens that the checks reach. */
export function drawnProblems(agreed: Agreed, seen: Seen[]): string[] {
  if (!agreed.html) return [];
  const reached = seen
    .flatMap((s) => [...s.texts, ...s.names])
    .join('\n')
    .replace(/\s+/g, ' ');
  const said = (labels: string[]) => labels.map((l) => `"${l}"`).join(', ');
  return drawnScreens(agreed.html).flatMap(({ title, labels }, i) => {
    const missing = labels.filter((label) => !reached.includes(label.toLowerCase()));
    if (i === 0 && missing.length * 2 > labels.length) {
      return [
        `The first screen of the draft the person agreed to shows ${said(missing)}, and no screen that the checks reach does. Build what was drawn, with the same words on headings and buttons.`,
      ];
    }
    if (i > 0 && labels.length && missing.length === labels.length) {
      return [
        `The draft the person agreed to has the screen "${title}" with ${said(labels)}. No screen that the checks reach shows any of that. Build that screen as drawn, and add a scenario that opens it.`,
      ];
    }
    return [];
  });
}
