import { CATALOG, isOutside } from '../app/catalog.ts';
import type { Manifest } from '../app/manifest.ts';
import { KIT, WIDGET, type Source } from '../app/source.ts';

const AS_MARKUP =
  /dangerouslySetInnerHTML|\b(?:innerHTML|outerHTML|insertAdjacentHTML|srcdoc)\b|\bdocument\s*\.\s*write(?:ln)?\b|\bcreateContextualFragment\b|\bDOMParser\b/;

/** A widget that reads nothing shows nothing true. The starting widget is one of these, and so is a drawing that never changes. */
export function widgetProblems(source: Source, manifest: Manifest): string[] {
  // Without its comments, which may name `records` and read nothing.
  const widget = source
    .get(WIDGET)
    ?.toString()
    .replace(/\/\*[\s\S]*?\*\/|\/\/.*$/gm, '');
  // It may read through one of the app's own files, which this doesn't follow. The drawing reads nothing.
  if (
    widget === undefined ||
    !manifest.dataTypes.length ||
    /\brecords\b/.test(widget) ||
    /from\s+['"]\.\/(?!kit\/|Drawing(?:\.tsx)?['"])/.test(widget)
  )
    return [];
  return [
    `${WIDGET} reads nothing that is saved, so it would show the same on every day. In \`load\`, read what the widget needs with \`records\`, and draw this app's one answer from it, as "The widget" says.`,
  ];
}

/** In a new Chrome, scrolling answers with a promise. An effect that hands it back to React crashes when it is cleaned up. */
export function effectProblems(source: Source): string[] {
  return [...source]
    .filter(([path]) => /^src\/.*\.tsx?$/.test(path) && !path.startsWith(KIT))
    .flatMap(([path, content]) => {
      const found = /use(?:Layout)?Effect\(\s*\(\)\s*=>\s*(?!void\b)[\w$.?!()[\]]*\bscroll(?:To|By|IntoView)?\(/.exec(
        content.toString(),
      );
      return found
        ? [
            `${path} has an effect that returns what scrolling returns, and the app crashes when the effect ends. Put it in braces: useEffect(() => { … }, […]).`,
          ]
        : [];
    });
}

/**
 * An app that gets text someone outside wrote never puts text into its page as markup. The platform writes hidden
 * characters as codes, but it can't tell a tag from a place name: only showing it as text keeps a tag from working.
 * The kit is ours and is not read here.
 */
export function markupProblems(source: Source, manifest: Manifest): string[] {
  const outside = manifest.access.some(
    (a) =>
      isOutside(a) &&
      (a.capability === 'web' ||
        a.operations.some(
          (name) => CATALOG.find((b) => b.name === a.name)?.operations.find((o) => o.name === name)?.text,
        )),
  );
  if (!outside) return [];
  return [...source]
    .filter(([path]) => /^src\/.*\.[cm]?[jt]sx?$/.test(path) && !path.startsWith('src/kit/'))
    .flatMap(([path, content]) => {
      const found = AS_MARKUP.exec(content.toString())?.[0];
      return found
        ? [
            `${path} uses ${found.replace(/\s+/g, '')}. This app gets text from outside, and that would run it as markup. Show every text as text: {value} in JSX, or textContent.`,
          ]
        : [];
    });
}
