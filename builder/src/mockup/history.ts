import { usesLines } from '../app/catalog.ts';
import { bare } from '../app/text.ts';
import type { App, Version } from './mockup.ts';
import type { Built, Talk } from './saved.ts';

// Reads what was said and drawn so far. Nothing here changes it.

/** Tells whether words belong to the version `current`. Words about one of several drafts shown together belong to all of them. */
export function onTheWay(versions: Version[], talk: Talk[], current: Version | undefined): (t: Talk) => boolean {
  const way = new Set<string>();
  for (let at = current; at && !way.has(at.id); at = versions.find((v) => v.id === (at!.from ?? at!.after)))
    way.add(at.id);
  const near = new Set([...way, ...talk.flatMap((t) => (t.made?.some((id) => way.has(id)) ? t.made : []))]);
  return ({ made, at }) => (made?.length ? made.some((id) => way.has(id)) : !at || near.has(at));
}

/** A version and all that it was made from, the latest first. */
export function cameFrom(versions: Version[], id: string | undefined): string[] {
  const chain: string[] = [];
  for (
    let at = versions.find((v) => v.id === id);
    at && !chain.includes(at.id);
    at = versions.find((v) => v.id === at!.from)
  )
    chain.push(at.id);
  return chain;
}

/** Every line of the app that is not what was built, whatever the AI says about it, and then what else it says. */
export function differences(built: Built | undefined, versions: Version[], app: App, more: string[]): string[] {
  const old = built && (built.app ?? versions.find((v) => v.id === built.from)?.app);
  if (!old) return more;
  const had = new Set(old.statements.map((l) => l.text)),
    now = new Set(app.statements.map((l) => l.text)),
    ids = new Set(app.statements.map((l) => l.id));
  const used = usesLines(old.uses),
    uses = usesLines(app.uses);
  const lines = [
    ...app.statements.filter((l) => !had.has(l.text)).map((l) => l.text),
    ...uses.filter((l) => !used.includes(l)),
    ...used.filter((l) => !uses.includes(l)).map((l) => `No longer: ${l}`),
    ...old.statements.filter((l) => !now.has(l.text) && !ids.has(l.id)).map((l) => `No longer: ${l.text}`),
  ];
  const told = new Set(lines.map(bare));
  return [...lines, ...more.filter((m) => !told.has(bare(m)))];
}
