import { isOutside } from '../app/catalog.ts';
import { withoutDuplicates, type DataType, type JsonObject, type Manifest } from '../app/manifest.ts';
import { leastItem, manyFrom, sampleValue } from '../app/samples.ts';
import type { Web } from '../app/bundle.ts';
import { toUtc, type AppBrowser, type AppPage, type Look } from '../browser/browser.ts';
import { conditionsOf, type Scenario } from '../browser/scenario.ts';
import { FakeGateway } from '../gateway/fake.ts';
import type { Conditions, WebAnswer } from '../gateway/outside.ts';
import { PLACES } from './places.ts';
import type { Shot } from './result.ts';

/** The first screens, and the widget in its three boxes. */
export const MAX_SHOTS = 7;

export type Saved = Record<string, JsonObject[]>;

interface About {
  browser: AppBrowser;
  web: Web;
  manifest: Manifest;
  examples: Saved;
  list: Scenario[];
  /** The data types that only keep what a service said last. The rules for what a person saves are not for these. */
  copies: Set<string>;
}

/** One app on trial: opens it with the data, the time and the answers from outside that a check asks for. */
export class Trial {
  readonly browser: AppBrowser;
  readonly web: Web;
  readonly manifest: Manifest;
  readonly examples: Saved;
  /** The scenarios of the app. */
  readonly list: Scenario[];
  readonly copies: Set<string>;
  readonly shots: Shot[] = [];

  constructor({ browser, web, manifest, examples, list, copies }: About) {
    [this.browser, this.web, this.manifest, this.examples, this.list, this.copies] = [
      browser,
      web,
      manifest,
      examples,
      list,
      copies,
    ];
  }

  /** What the checks take for granted: all is allowed and works, and an address answers as the scenarios say. */
  get usual(): Conditions {
    const web: Record<string, WebAnswer> = {};
    for (const scenario of this.list) {
      for (const [url, answer] of Object.entries(scenario.web ?? {}))
        if ('data' in answer && !(url in web)) web[url] = answer;
    }
    return {
      grants: Object.fromEntries(
        this.manifest.access
          .filter(isOutside)
          .map((a) => [a.capability === 'web' ? 'web' : a.name, 'allowed' as const]),
      ),
      web,
    };
  }

  conditions(scenario: Scenario): Conditions {
    const own = conditionsOf(scenario, this.manifest);
    return { ...own, web: { ...this.usual.web, ...own.web } };
  }

  /** What is saved when a scenario begins. */
  savedFor(scenario: Scenario): Saved {
    return scenario.data === 'empty' ? {} : scenario.data === 'many' ? this.many() : this.examples;
  }

  gateway(saved: Saved, look: Look, conditions: Conditions = this.usual): FakeGateway {
    const now = toUtc(look);
    const gateway = new FakeGateway(this.manifest, { now: () => now, zone: look.zone, conditions });
    for (const [type, items] of Object.entries(saved))
      gateway.seed(type, items, (i) => now - (items.length - i) * 60_000);
    return gateway;
  }

  many(): Saved {
    return Object.fromEntries(
      Object.entries(this.examples).map(([name, items]) => [
        name,
        manyFrom(
          items,
          this.manifest.dataTypes.find((t) => t.name === name),
        ),
      ]),
    );
  }

  /** The platform's Add and Change tools follow the data type but not the app's own habits, such as one item a day without `unique`. */
  addedByAssistant(): Saved {
    return Object.fromEntries(
      this.manifest.dataTypes
        .filter((t) => ['add', 'change'].some((a) => t.basicTools?.includes(a as 'add') ?? true))
        .map((type) => {
          const full = sampleValue(type.schema, type.unique ? 1 : 0) as JsonObject;
          return [type.name, withoutDuplicates(type, [leastItem(type.schema), full, full])];
        }),
    );
  }

  /** What the person saves, without copies of what a service said. */
  get own(): DataType[] {
    return this.manifest.dataTypes.filter((type) => !this.copies.has(type.name));
  }

  async screen(gateway: FakeGateway, look: Look, work: (page: AppPage) => Promise<string[]>): Promise<string[]> {
    const page = await this.browser.open(this.web, gateway.openScreen(), look);
    try {
      const found = page.problems.length ? [] : await work(page);
      return [
        ...page.problems,
        ...found,
        ...page.session.refusals
          .filter((r) => ['INVALID_INPUT', 'APP_ACCESS_MISSING'].includes(r.reason))
          .map((r) => `The app sent something the platform refused: ${r.message}`),
      ];
    } finally {
      await page.close();
    }
  }

  /** Opens a page for work that hands back something other than problems. */
  async look<T>(
    saved: Saved,
    work: (app: AppPage, gateway: FakeGateway) => Promise<T>,
    scenario?: Scenario,
  ): Promise<T | undefined> {
    const gateway = this.gateway(saved, PLACES[0]!, scenario && this.conditions(scenario));
    const app = await this.browser.open(this.web, gateway.openScreen(), PLACES[0]!);
    try {
      return app.problems.length ? undefined : await work(app, gateway);
    } finally {
      await app.close();
    }
  }

  async textOf(app: AppPage) {
    return (
      await app.page
        .locator('#root')
        .innerText({ timeout: 3000 })
        .catch(() => '')
    ).toLowerCase();
  }

  async shoot(app: AppPage, name: string) {
    this.shots.push({ name, png: await app.page.screenshot({ timeout: 5000 }) });
  }
}
