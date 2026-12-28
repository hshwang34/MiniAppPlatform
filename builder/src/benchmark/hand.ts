import type { Locator } from 'playwright';
import { firstLine, type AppPage } from '../browser/browser.ts';
import type { FakeGateway } from '../gateway/fake.ts';

/** The app does something wrong. */
export class Wrong extends Error {}
/** The benchmark didn't find its way through the app. That says nothing about the app, so it is counted apart. */
export class Lost extends Error {}

/** The phone's clock during one try. */
export interface Clock { now: number; zone: string }

export type Names = RegExp | RegExp[];
type Role = 'button' | 'link' | 'tab' | 'radio' | 'checkbox' | 'switch' | 'menuitem' | 'menuitemradio' | 'option' | 'gridcell';
const TAPPED: Role[] = ['button', 'link', 'tab', 'radio', 'checkbox', 'switch', 'menuitem', 'menuitemradio', 'option', 'gridcell'];
const WAIT = 2500;
const NOISE = /\b(NaN|undefined|Infinity|Invalid Date|\[object Object\])\b/;
const list = (names: Names) => [names].flat();
const quoted = (names: Names) => list(names).map((n) => n.source).join(' or ');
export const literally = (text: string) => new RegExp(text.trim().replace(/[.*+?^${}()|[\]\\]/g, '\\$&').replace(/\s+/g, '\\s+'), 'i');

/** Finds the way when no name fits, by looking around in a copy of the app where nothing can go wrong. */
export interface Guide {
  /** The controls that lead from this screen to a field, one after the other. */
  opener(hand: Hand, field: Names, names: Names, kind?: 'text' | 'number' | 'date'): Promise<Names[] | undefined>;
  /** The control that saves the form, once it was found. */
  saver?: RegExp | undefined;
}
/** Never tapped just to see what happens. */
export const AVOID = /back|close|cancel|delete|remove|undo|clear|reset|zurück|abbrechen|lösch|entfern|volver|atrás|cerrar|cancelar|borrar|eliminar|quitar/i;
/** A name with its numbers left open, because "2 items to buy" becomes "3 items to buy". */
export const exactly = (name: string) => new RegExp(`^\\W*${literally(name).source.replace(/\d+/g, '\\d+')}\\W*$`, 'i');

/** Uses a finished app the way a person does. It knows controls only by their role and name, never by how they are made. */
export class Hand {
  readonly app: AppPage;
  readonly gateway: FakeGateway;
  readonly clock: Clock;
  /** Broken values that were on the screen at any moment, such as "NaN". */
  readonly noise = new Set<string>();
  /** Looks at every screen on the way, also those between two steps. */
  watch: (() => Promise<void>) | undefined;
  guide: Guide | undefined;
  /** Doubles the text again after every step, because each step may draw something new. */
  private readonly large: boolean;

  constructor(app: AppPage, gateway: FakeGateway, clock: Clock, large = false) {
    [this.app, this.gateway, this.clock, this.large] = [app, gateway, clock, large];
  }

  /** The day it is where the phone is. */
  get today() { return new Intl.DateTimeFormat('sv-SE', { timeZone: this.clock.zone }).format(this.clock.now); }

  /** Lets time go by, for the app and for the platform. */
  async wait(minutes: number) {
    await this.page.context().clock.fastForward(minutes * 60_000);
    this.clock.now += minutes * 60_000;
    await this.settle();
  }

  get page() { return this.app.page; }

  async settle() {
    await this.app.settle();
    if (this.large) await this.page.evaluate(enlarge);
    const bad = NOISE.exec(await this.words())?.[0];
    if (bad) this.noise.add(`The screen says "${bad}".`);
    await this.watch?.();
  }

  /** Everything that can be read on the screen, also by a screen reader, and what the fields hold. */
  async words(): Promise<string> {
    return (await this.page.evaluate(() => [document.body.innerText, ...[...document.querySelectorAll('[aria-label], img[alt], input, textarea, select')]
      .filter((e) => e.checkVisibility({ visibilityProperty: true }))
      .map((e) => [e.getAttribute('aria-label'), e.getAttribute('alt'), e instanceof HTMLSelectElement ? e.selectedOptions[0]?.text : (e as HTMLInputElement).value].filter(Boolean).join(' '))].join('\n')))
      .replace(/[\u00a0\u202f]/g, ' ');
  }

  async shows(what: string | RegExp, wait = WAIT): Promise<boolean> {
    const pattern = typeof what === 'string' ? literally(what) : what;
    const until = Date.now() + wait;
    while (!pattern.test(await this.words())) {
      if (Date.now() > until) return false;
      await new Promise((done) => setTimeout(done, 60));
    }
    return true;
  }

  async expect(what: string | RegExp, otherwise: string) {
    if (!await this.shows(what)) throw new Wrong(otherwise);
  }

  async expectNot(what: string | RegExp, otherwise: string) {
    const pattern = typeof what === 'string' ? literally(what) : what;
    const until = Date.now() + WAIT;
    while (pattern.test(await this.words())) {
      if (Date.now() > until) throw new Wrong(otherwise);
      await new Promise((done) => setTimeout(done, 60));
    }
  }

  /** The names that can be tapped now, to say what was there when nothing fitted. */
  async controls(): Promise<string[]> {
    const names = await Promise.all((['button', 'link', 'tab', 'radio', 'checkbox', 'switch', 'textbox', 'combobox', 'spinbutton'] as const).map((role) => this.page.getByRole(role).filter({ visible: true })
      .evaluateAll((all) => all.slice(0, 15).map((e) => (e.getAttribute('aria-label') ?? ((e as HTMLInputElement).labels?.[0]?.textContent || e.textContent) ?? '').trim().replace(/\s+/g, ' ').slice(0, 40)))));
    return [...new Set(names.flat().filter(Boolean))];
  }

  /** The first control that fits, trying the names in order. `near` names an item whose own control is meant. */
  private async find(names: Names, { near, roles = TAPPED }: { near?: string; roles?: Role[] } = {}): Promise<Locator | undefined> {
    const all = (name: RegExp) => roles.map((role) => this.page.getByRole(role, { name })).reduce((a, b) => a.or(b));
    for (const name of list(names)) {
      const any = all(name).filter({ visible: true });
      if (near) {
        const said = all(name).and(all(literally(near))).filter({ visible: true });
        if (await said.count()) return said.first();
        // The smallest part of the page that holds both the item's words and such a control.
        const around = this.page.locator('li, tr, article, section, label, div').filter({ hasText: literally(near) }).filter({ has: any });
        if (await around.count()) return around.last().locator(any).first();
      } else if (await any.count()) {
        // Turned off or not: a control that works is meant before one that doesn't.
        const works = any.and(this.page.locator(':enabled, a'));
        return (await works.count() ? works : any).first();
      }
    }
    return undefined;
  }

  async has(names: Names, options: { near?: string; roles?: Role[] } = {}): Promise<boolean> {
    return !!await this.find(names, options);
  }

  async tap(names: Names, options: { near?: string; roles?: Role[] } = {}) {
    const target = await this.soon(() => this.find(names, options));
    if (!target) throw await this.nothing() ?? new Lost(`No control is called ${quoted(names)}${options.near ? ` for "${options.near}"` : ''}. There are: ${(await this.controls()).join(', ') || 'none'}.`);
    await this.press(target);
  }

  /** Without a single control, it is sure that there is no way. */
  private async nothing() {
    return (await this.controls()).length ? undefined : new Wrong('Nothing on this screen can be tapped or filled in.');
  }

  async press(target: Locator) {
    const name = await target.evaluate((e) => (e.getAttribute('aria-label') ?? e.textContent ?? '').trim().slice(0, 60)).catch(() => '');
    try {
      await target.tap({ timeout: 5000 });
    } catch (error) {
      if (await target.isDisabled().catch(() => false)) throw new Lost(`"${name}" is turned off.`);
      // A choice is often drawn by its label, over the real input.
      const label = target.locator('xpath=ancestor::label[1]').or(this.page.locator(`label[for="${await target.getAttribute('id').catch(() => null) ?? '-'}"]`)).first();
      if (await label.count()) await label.tap({ timeout: 5000 }).catch(() => { throw new Wrong(`"${name}" can't be tapped.`); });
      else throw new Wrong(`"${name}" can't be tapped. ${firstLine(error).slice(0, 100)}`);
    }
    await this.settle();
  }

  private async soon<T>(look: () => Promise<T | undefined>): Promise<T | undefined> {
    for (const until = Date.now() + 2500; ;) {
      const found = await look();
      if (found !== undefined || Date.now() > until) return found;
      await new Promise((done) => setTimeout(done, 80));
    }
  }

  /** A field by its label. With no such label, the only empty field of that kind must be the one. */
  private async field(names: Names, kind: 'text' | 'number' | 'date' = 'text', guess = true): Promise<Locator | undefined> {
    const kinds = { date: 'input[type=date]', number: 'input[type=number], input[inputmode=decimal], input[inputmode=numeric], input[type=text], input:not([type])', text: 'textarea, input[type=text], input[type=search], input:not([type])' };
    const fields = this.page.locator(kinds[kind]).filter({ visible: true });
    for (const name of list(names)) {
      const found = fields.and(this.page.getByLabel(name).or(this.page.getByPlaceholder(name)).or(this.page.getByRole('textbox', { name })));
      if (await found.count()) return found.first();
    }
    if (!guess) return undefined;
    const only = kind === 'number' ? this.page.locator('input[type=number], input[inputmode=decimal], input[inputmode=numeric]').filter({ visible: true }) : fields;
    if (await only.count() !== 1 || (kind !== 'date' && await only.inputValue())) return undefined;
    return only;
  }

  async hasField(names: Names, kind?: 'text' | 'number' | 'date'): Promise<boolean> {
    return !!await this.field(names, kind);
  }

  /** The same without a guess, for a screen whose only field may be for something else. */
  async hasFieldCalled(names: Names): Promise<boolean> {
    return !!await this.field(names, 'text', false);
  }

  async fill(names: Names, value: string, kind?: 'text' | 'number' | 'date') {
    const field = await this.soon(() => this.field(names, kind));
    if (!field) throw await this.nothing() ?? new Lost(`No field is called ${quoted(names)}. There are: ${(await this.controls()).join(', ') || 'none'}.`);
    await field.fill(value, { timeout: 5000 }).catch((error) => { throw new Lost(`The field ${quoted(names)} can't be filled in. ${firstLine(error)}`); });
    await this.settle();
  }

  /** Taps `opener` when the field isn't on this screen yet. */
  async form(field: Names, opener: Names, kind?: 'text' | 'number' | 'date') {
    // A second try after closing the app and opening it again, which leads out of every screen.
    for (const again of [false, true]) {
      if (again) await this.reopen();
      if (await this.hasField(field, kind)) return;
      if (await this.soon(async () => await this.has(opener) || undefined)) return this.tap(opener);
      const way = await this.guide?.opener(this, field, opener, kind) ?? [];
      if (!way.length || !await this.has(way[0]!)) continue;
      for (const step of way) await this.tap(step);
      return;
    }
    await this.tap(opener);
  }

  private async reopen() {
    await this.app.settle();
    await this.app.load();
    await this.settle();
  }

  /** What can be tapped now and is no choice, by name. */
  async doors(): Promise<string[]> {
    const names = await Promise.all((['button', 'link', 'tab'] as const).map((role) => this.page.getByRole(role).filter({ visible: true }).and(this.page.locator(':enabled, a, [role]:not([aria-disabled=true])'))
      .evaluateAll((all) => all.filter((e) => !e.hasAttribute('aria-pressed') && !e.hasAttribute('aria-checked') && e.getAttribute('aria-selected') !== 'true').slice(0, 400).map((e) => (e.getAttribute('aria-label') ?? e.textContent ?? '').trim().replace(/\s+/g, ' ')))));
    return [...new Set(names.flat())].filter((name) => name && !AVOID.test(name));
  }

  /** Saves a form that was filled in. When no name fits, whatever saves is the button. */
  async save(names: Names) {
    const tries = () => this.gateway.stamp + this.app.session.refusals.length;
    if (this.guide?.saver && await this.has(this.guide.saver)) return this.tap(this.guide.saver);
    if (!await this.soon(async () => await this.has(names) || undefined)) {
      const before = tries();
      // The main button of a form is most often its last.
      for (const door of (await this.doors()).reverse().slice(0, 4)) {
        if (!await this.has(exactly(door))) break; // This is another screen now.
        await this.tap(exactly(door));
        if (tries() === before) continue;
        if (this.guide) this.guide.saver = exactly(door);
        return;
      }
    }
    await this.tap(names);
  }

  /** One of several choices, however they are drawn: circles, buttons, tabs or a list that opens. */
  async choose(option: string) {
    const exact = new RegExp(`^\\W*${literally(option).source}\\W*$`, 'i');
    const target = await this.soon(async () => {
      const select = this.page.locator('select').filter({ visible: true }).filter({ has: this.page.locator('option', { hasText: exact }) });
      if (await select.count()) return { select: select.first() };
      const control = await this.find([exact, literally(option)], { roles: ['radio', 'option', 'menuitemradio', 'button', 'tab', 'checkbox'] });
      return control ? { control } : undefined;
    });
    if (!target) throw new Lost(`"${option}" can't be chosen. There are: ${(await this.controls()).join(', ') || 'none'}.`);
    if (target.control) {
      // Tapping what is chosen already could turn it off.
      const chosen = await target.control.evaluate((e) => e instanceof HTMLInputElement ? e.checked : ['aria-pressed', 'aria-checked', 'aria-selected'].some((a) => e.getAttribute(a) === 'true'));
      return chosen ? undefined : this.press(target.control);
    }
    const value = await target.select.locator('option', { hasText: exact }).first().getAttribute('value');
    await target.select.selectOption(value === null ? { label: option } : value);
    await this.settle();
  }

  /** Every control with exactly this name. A form and a filter on one screen can offer the same words. */
  async called(option: string): Promise<Locator[]> {
    const exact = new RegExp(`^\\W*${literally(option).source}\\W*$`, 'i');
    return (['radio', 'tab', 'button', 'option', 'checkbox', 'link'] as const).map((role) => this.page.getByRole(role, { name: exact })).reduce((a, b) => a.or(b)).filter({ visible: true }).all();
  }

  /** Taps a delete control and says yes if the app asks once more. */
  async remove(names: Names, near?: string) {
    const before = this.gateway.stamp, buttons = async () => this.page.getByRole('button').filter({ visible: true }).evaluateAll((all) => all.map((e) => (e.getAttribute('aria-label') ?? e.textContent ?? '').trim()));
    const old = await buttons();
    await this.tap(names, near ? { near } : {});
    if (this.gateway.stamp !== before) return;
    const dialog = this.page.getByRole('dialog').or(this.page.getByRole('alertdialog')).filter({ visible: true });
    const again = [/^(yes|ja|s[ií])\b/i, ...list(names), /confirm|bestätigen/i];
    if (await dialog.count()) {
      for (const name of again) {
        const button = dialog.getByRole('button', { name });
        if (await button.count()) return this.press(button.last());
      }
    }
    // Without a window, the question is a button that was not there before.
    const fresh = (await buttons()).filter((name) => name && !old.includes(name));
    const yes = again.flatMap((name) => fresh.filter((f) => name.test(f)))[0];
    if (yes) await this.tap(exactly(yes));
    else if (await this.has(again)) await this.tap(again);
  }

  /** The smallest row or card that holds these words. */
  async around(text: string): Promise<string> {
    const row = this.page.locator('li, tr, article, [role=listitem], [role=row]').filter({ hasText: literally(text) }).filter({ visible: true });
    return await row.count() ? row.last().innerText() : '';
  }

  /** What a message on the screen says, if there is one. */
  async message(): Promise<string> {
    const said = this.page.getByRole('alert').or(this.page.getByRole('status')).filter({ visible: true });
    return await said.count() ? (await said.first().innerText()).trim() : '';
  }
}

/** Doubles all text. It can run again after every step: what it changed before is first put back. */
function enlarge() {
  const store = window as unknown as { __large?: Map<HTMLElement, [string, string]> };
  for (const [e, [size, line]] of store.__large ?? []) {
    e.style.fontSize = size;
    e.style.lineHeight = line;
  }
  const now = [...document.body.querySelectorAll<HTMLElement>('*')].map((e) => {
    const { fontSize, lineHeight } = getComputedStyle(e);
    return [e, parseFloat(fontSize), parseFloat(lineHeight)] as const;
  });
  store.__large = new Map(now.map(([e]) => [e, [e.style.fontSize, e.style.lineHeight]]));
  for (const [e, size, line] of now) {
    e.style.setProperty('font-size', `${size * 2}px`, 'important');
    if (line) e.style.setProperty('line-height', `${line * 2}px`, 'important');
  }
}
