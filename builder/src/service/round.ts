import type { Designer } from '../mockup/scripted.ts';
import type { Round } from '../mockup/chat.ts';
import { shortened } from '../mockup/fit.ts';
import type { Direction } from '../mockup/mockup.ts';
import type { EventBody, Picture } from '../contract/events.ts';
import { offerAgain, stop } from './endings.ts';
import { emit, type Entry } from './store.ts';
import { notesOf, proposal } from './words.ts';

export type ShownDraft = Omit<Extract<EventBody, { type: 'draft' }>, 'type' | 'ideas'>;
/** Ideas to choose from. Those in `rest` have no picture. */
export interface Ideas {
  drawn: { name: string; description: string; picture: Picture }[];
  rest: Direction[];
}

interface Told {
  round: Round;
  session: Designer;
  drafts: ShownDraft[];
  ideas: Ideas;
  /** The person said that they are ready. */
  ready: boolean;
}

/** Tells the person how a round with the designer ended, and makes it their turn. */
export function showRound(entry: Entry, told: Told) {
  const { project, work } = entry,
    { round, session, ready } = told;
  delete work.talk;
  project.step = 'designing';
  project.draft = session.current?.id ?? null;
  showNotes(entry, session);
  if (round.outcome === 'asked' && round.ask) {
    if (round.text.trim() !== round.ask.question) say(entry, round.text);
    const choices = round.ask.options.slice(0, 4).map(({ label }, i) => ({ id: `a${i + 1}`, label }));
    emit(entry, { type: 'ask', question: round.ask.question, choices });
  } else if (round.outcome === 'directions') {
    if (told.ideas.drawn.length < 2)
      return stop(entry, 'failed', 'The ideas could not be drawn. Send a message to try again.');
    say(entry, round.text);
    showIdeas(entry, told.ideas);
  } else if (round.outcome === 'similar' && round.similar?.length) {
    say(entry, round.text);
    showSimilar(entry, round.similar);
  } else if (round.outcome === 'shown') {
    say(entry, round.text);
    const next = (round.ideas ?? []).slice(0, 3).map((idea) => idea.slice(0, 120));
    for (const [i, draft] of told.drafts.entries())
      emit(entry, { type: 'draft', ...draft, ideas: i === told.drafts.length - 1 ? next : [] });
  } else if (session.current && (round.outcome === 'ready' || (ready && !['said', 'asked'].includes(round.outcome)))) {
    // The designer checks first, but the person can always build, even when the designer can't be reached.
    propose(entry, round, session);
  } else if (['said', 'asked', 'ready'].includes(round.outcome)) {
    say(entry, round.text);
  } else {
    return stop(
      entry,
      round.outcome === 'limit' ? 'limit' : 'failed',
      round.text || 'Something went wrong. Nothing was changed.',
    );
  }
  project.running = false;
  offerAgain(entry);
}

function say(entry: Entry, words: string) {
  if (words.trim()) emit(entry, { type: 'said', from: 'agent', text: words.trim().slice(0, 4000) });
}

/** What the designer knows by now, when that has changed. */
function showNotes(entry: Entry, session: Designer) {
  const notes = notesOf(session.brief);
  const before = entry.events.findLast((e) => e.type === 'notes');
  if (notes.length && JSON.stringify(before?.type === 'notes' ? before.notes : []) !== JSON.stringify(notes))
    emit(entry, { type: 'notes', notes });
}

function showIdeas(entry: Entry, { drawn, rest }: Ideas) {
  if (rest.length) {
    const more = rest.length > 1 ? 'More ideas' : 'One more idea';
    say(
      entry,
      `${more}, without a picture. Write a name to see it. ${rest.map((d) => `${d.name}: ${d.idea}`).join(' ')}`,
    );
  }
  const layouts = drawn.map((idea, i) => ({ choice: `d${i + 1}`, ...idea }));
  emit(entry, { type: 'layouts', layouts, choices: layouts.map(({ choice, name }) => ({ id: choice, label: name })) });
}

/** Apps that exist already and may be what the person wants. */
function showSimilar(entry: Entry, similar: NonNullable<Round['similar']>) {
  const short = (words: string, most: number) => shortened(words.replace(/\s+/g, ' ').trim(), most);
  const apps = similar.map(({ app, same, different }) => ({
    appId: app.id,
    name: short(app.name, 80),
    about: short(app.about, 300) || app.purpose,
    same,
    different,
  }));
  emit(entry, { type: 'similar', apps, choices: [{ id: 'fresh', label: 'Start fresh' }] });
}

/** The check before a build. */
function propose(entry: Entry, round: Round, session: Designer) {
  const { body, rest } = proposal(session.current!, session.guesses, round.changes ?? session.changes);
  say(entry, round.text);
  for (const line of rest) say(entry, line);
  emit(entry, body);
}
