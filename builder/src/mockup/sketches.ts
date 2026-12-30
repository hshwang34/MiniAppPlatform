import type { Limits } from './house.ts';
import { mistakes } from './mistakes.ts';
import type { Direction } from './mockup.ts';
import { tidyCss, tidyHtml } from './tidy.ts';

/** An idea that was sent already, and its picture once it is drawn. */
export interface Sketch {
  idea: Direction;
  picture?: Buffer;
  clean?: boolean;
}

/** Tidies the ideas that were sent, and says what is wrong with them before anything is drawn. */
export function readyToDraw(offered: Sketch[], limits: Limits) {
  const drawings = new Set<string>();
  return offered.map((sketch) => {
    const { css, ...given } = sketch.idea;
    const idea: Direction = {
      ...given,
      html: tidyHtml(given.html),
      ...(css ? { css: tidyCss(css, given.look.theme === 'own', limits) } : {}),
    };
    const screens = [{ id: 'idea', title: idea.name, html: idea.html }];
    const same = JSON.stringify([idea.html, idea.css, idea.look]);
    const problems = drawings.has(same)
      ? ['It is the same drawing as another one.']
      : !idea.html.replace(/<[^>]*>/g, '').trim()
        ? [`The picture of "${idea.name}" shows no text.`]
        : sketch.clean
          ? []
          : mistakes({ screens, css: idea.css, look: idea.look });
    drawings.add(same);
    return { sketch, idea, screens, problems };
  });
}
