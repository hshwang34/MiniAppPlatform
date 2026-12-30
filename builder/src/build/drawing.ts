import { posix } from 'node:path';
import { DRAWING, WIDGET_CSS } from './instructions.ts';
import { KIT, WIDGET, type Problem, type Source } from '../app/source.ts';

const IMPORTS = /(?:from|import)\s+['"](\.[^'"]+)['"]/g;
const text = (source: Source, path: string) => source.get(path)?.toString() ?? '';

/** Every file of the app that is loaded with this one. */
export function reaches(source: Source, from: string): Set<string> {
  const seen = new Set<string>(),
    todo = [from];
  for (let path = todo.pop(); path; path = todo.pop()) {
    if (seen.has(path) || !source.has(path)) continue;
    seen.add(path);
    for (const [, name] of text(source, path).matchAll(IMPORTS)) {
      const whole = posix.join(posix.dirname(path), name!);
      todo.push(...[whole, `${whole}.tsx`, `${whole}.ts`]);
    }
  }
  return seen;
}

const as = (group: Problem['group'], messages: string[]): Problem[] => messages.map((message) => ({ group, message }));

/** The main drawing is there, it only draws, and the screen uses it. The widget is made from it later. */
export function drawingProblems(source: Source): Problem[] {
  const drawing = text(source, DRAWING).replace(/\/\*[\s\S]*?\*\/|\/\/.*$/gm, '');
  if (!drawing.trim())
    return as('rules', [
      `${DRAWING} is missing. Put the drawing the app is recognized by there, as a component that only draws, and use it on the screen. The widget is made from it later.`,
    ]);
  const active =
    /\b(?:useState|useEffect|useReducer|useLayoutEffect|setInterval|setTimeout)\b|\b(?:records|blocks)\s*\.\s*(?:all|list|create|update|remove|delete|call)\b/.exec(
      drawing,
    )?.[0];
  return as('rules', [
    ...(active
      ? [`${DRAWING} uses ${active}. It only draws: it gets everything it shows as props. Keep the rest in the screen.`]
      : []),
    ...(reaches(source, 'src/App.tsx').has(DRAWING)
      ? []
      : [
          `No part of the screen uses ${DRAWING}. The screen shows the same drawing that the widget will use, so import it there.`,
        ]),
  ]);
}

const COLOR = /#[0-9a-f]{3,8}\b|\b(?:rgba?|hsla?|oklch|oklab|lab|lch|hwb)\([^)]*\)/gi;
const FAMILY = /font-?family['"]?\s*:\s*([^;}\n]+)/gi;
const color = (value: string) => {
  const plain = value.toLowerCase().replace(/\s+/g, '');
  return /^#[0-9a-f]{3,4}$/.test(plain) ? `#${[...plain.slice(1)].map((c) => c + c).join('')}` : plain;
};
const family = (value: string) => value.replace(/['"`]/g, '').split(',')[0]!.trim().toLowerCase();

/** The widget belongs to its app: it uses the app's drawing, and no color or font that the app doesn't have. */
export function widgetOfApp(source: Source, kit: Source): Problem[] {
  if (!source.has(DRAWING) || !source.has(WIDGET)) return [];
  const widget = text(source, WIDGET),
    own = `${widget}\n${text(source, WIDGET_CSS)}`;
  const names = [
    ...widget.matchAll(/import\s*(?:type\s*)?\{([^}]*)\}\s*from\s*['"]\.\/Drawing(?:\.tsx)?['"]/g),
  ].flatMap(([, list]) =>
    list!.split(',').map(
      (n) =>
        n
          .trim()
          .split(/\s+as\s+/)
          .at(-1)!,
    ),
  );
  const theirs = [...source, ...kit]
    .filter(([path]) => path !== WIDGET && path !== WIDGET_CSS && /\.(?:css|tsx?|svg)$/.test(path))
    .map(([path, bytes]) => (path.startsWith(KIT) && !path.endsWith('.css') ? '' : bytes.toString()))
    .join('\n');
  const known = new Set([...theirs.matchAll(COLOR)].map(([value]) => color(value)));
  // A part of a picture is named with the same sign as a color, such as url(#face).
  const plain = own.replace(/url\(\s*['"]?#[^)]*\)|href\s*=\s*(?:\{\s*)?['"`]#[^'"`]*/gi, '');
  const strange = [...new Set([...plain.matchAll(COLOR)].map(([value]) => value))].filter(
    (value) => !known.has(color(value)),
  );
  const fonts = [...new Set([...own.matchAll(FAMILY)].map(([, value]) => family(value!)))].filter(
    (name) => name && !/^(?:var\(|inherit)/.test(name) && !theirs.toLowerCase().includes(name),
  );
  return as('widget', [
    ...(names.some((name) => new RegExp(`<${name.replace(/[^\w$]/g, '')}\\b`).test(widget))
      ? []
      : [
          `${WIDGET} doesn't use the app's drawing. Import it with import { … } from './Drawing' and draw the widget from it, so that people recognize the app.`,
        ]),
    ...(strange.length
      ? [
          `The widget has colors that the app doesn't: ${strange.slice(0, 8).join(', ')}. Take them from the app's own class names, variables or values.`,
        ]
      : []),
    ...(fonts.length ? [`The widget has a font that the app doesn't: ${fonts.join(', ')}. Use the app's own.`] : []),
  ]);
}
