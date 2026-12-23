import { AxeBuilder } from '@axe-core/playwright';
import type { Page } from 'playwright';

/** Problems with the screen as it looks now. */
export async function layoutProblems(page: Page, options: { axe?: boolean } = {}): Promise<string[]> {
  const problems = await page.evaluate(() => {
    const found: string[] = [];
    const name = (e: Element) => `${e.tagName.toLowerCase()} "${(e.getAttribute('aria-label') ?? e.textContent ?? '').trim().replace(/\s+/g, ' ').slice(0, 40)}"`;
    const shown = (e: Element) => e.checkVisibility({ opacityProperty: true, visibilityProperty: true }) && e.getClientRects().length > 0;
    const width = document.documentElement.clientWidth;

    if (document.documentElement.scrollWidth > width + 1) {
      const wide = [...document.body.querySelectorAll('*')].filter((e) => shown(e) && e.getBoundingClientRect().right > width + 1);
      found.push(`The page is ${document.documentElement.scrollWidth - width}px wider than the screen${wide.length ? `, because of ${name(wide.at(-1)!)}` : ''}.`);
    }

    // Small cells are fine in a dense grid, which should offer a larger control for the same thing.
    const targets = document.querySelectorAll('button, a[href], input:not([type=hidden]), select, textarea, [role=button], [role=link], [role=checkbox], [role=radio], [role=switch], [role=tab]');
    let small = 0;
    for (const target of targets) {
      if (!shown(target) || target.closest('[role=grid]')) continue;
      let box = target.getBoundingClientRect();
      const label = target.closest('label') ?? (target instanceof HTMLInputElement && /^(checkbox|radio)$/.test(target.type) ? target.labels?.[0] : undefined);
      if (label) box = label.getBoundingClientRect();
      if ((box.width < 47.5 || box.height < 47.5) && ++small <= 5) {
        found.push(`${name(target)} is ${Math.round(box.width)} by ${Math.round(box.height)}. Controls need at least 48 by 48.`);
      }
    }
    return found;
  });
  if (options.axe) {
    // Legacy mode keeps axe on this page. Otherwise it opens a second one.
    const { violations } = await new AxeBuilder({ page }).setLegacyMode(true).options({ resultTypes: ['violations'] }).analyze();
    for (const v of violations) {
      if (v.impact !== 'serious' && v.impact !== 'critical') continue;
      problems.push(`${v.help}: ${v.nodes.slice(0, 2).map((n) => n.html.slice(0, 120)).join(' and ')}`);
    }
  }
  return problems;
}
