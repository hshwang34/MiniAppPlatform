// The parts of the QA agent that decide what counts. No browser, no AI.
import assert from 'node:assert/strict';
import { test } from 'node:test';
import { agreedPlan } from '../src/quality/corpus.ts';
import { plant } from '../src/quality/faults.ts';
import { mark } from '../src/quality/measure.ts';
import { ALL, MEASURED, PRACTICE } from '../src/quality/planted.ts';
import { judge } from '../src/quality/replay.ts';
import { overview, page, type Result } from '../src/quality/report.ts';
import { verdict, type Bug, type Judged } from '../src/quality/verdict.ts';
import type { Walk, Walked } from '../src/quality/walk.ts';
import { counts, differences } from '../src/quality/widget.ts';

const WALK: Walk = { data: 'empty', steps: [{ do: 'expectText', text: 'Emma' }] };
const went = (stopped?: Walked['stopped']): Walked => ({ steps: [], shows: '', ...(stopped ? { stopped } : {}) });
const all = (more: Partial<Judged> = {}): Judged => ({
  checks: { passed: true, problems: [] },
  promises: [{ promise: 'It adds', says: 'kept' }],
  bugs: [],
  widget: [],
  faults: [],
  ...more,
});
const bug = (more: Partial<Bug> = {}): Bug => ({
  title: 'The total is wrong',
  severity: 'serious',
  about: 'app',
  because: 'Rule: x',
  says: 'confirmed',
  found: 'by using it',
  ...more,
});

test('only what fails twice at the same expectation breaks', () => {
  const at = (step: number, kind: 'expect' | 'do' | 'app') => went({ step, kind, why: 'Why' });
  assert.equal(judge(went(), went(), WALK).says, 'holds');
  assert.equal(judge(at(1, 'expect'), at(1, 'expect'), WALK).says, 'breaks');
  assert.equal(judge(at(1, 'app'), at(1, 'app'), WALK).says, 'breaks');
  assert.equal(judge(at(1, 'expect'), went(), WALK).says, 'unclear');
  assert.equal(judge(at(1, 'expect'), at(2, 'expect'), WALK).says, 'unclear');
  assert.equal(
    judge(at(1, 'do'), at(1, 'do'), WALK).says,
    'unclear',
    'a button that is not there is a mistake in the walk',
  );
  for (const steps of [
    [],
    [{ do: 'reload' }],
    [
      { do: 'expectText', text: 'Water' },
      { do: 'tap', role: 'button', name: 'Add' },
    ],
    [{ do: 'callTool', tool: 'add', input: {} }],
  ] as Walk['steps'][]) {
    assert.equal(
      judge(went(), went(), { data: 'empty', steps }).says,
      'unclear',
      'a walk that expects nothing at its end proves nothing',
    );
  }
});

test('the verdict comes only from what was repeated', () => {
  assert.equal(verdict(all()).verdict, 'works');
  assert.equal(verdict(all({ promises: [{ promise: 'It adds', says: 'broken' }] })).verdict, 'broken');
  assert.equal(verdict(all({ bugs: [bug()] })).verdict, 'broken');
  assert.equal(verdict(all({ bugs: [bug({ says: 'note' })] })).verdict, 'works', 'a note changes nothing');
  assert.equal(verdict(all({ bugs: [bug({ severity: 'small' })] })).verdict, 'works with problems');
  assert.equal(
    verdict(all({ bugs: [bug({ about: 'widget' })] })).verdict,
    'works with problems',
    'a wrong widget does not make the app unusable',
  );
  assert.equal(
    verdict(all({ widget: [{ state: 'A press', says: 'wrong', why: 'Twice' }] })).verdict,
    'works with problems',
  );
  assert.equal(
    verdict(all({ widget: [{ state: 'Empty', says: 'differs', why: '5, 6' }] })).verdict,
    'works',
    'a number that differs is only a doubt',
  );
  assert.equal(
    verdict(
      all({
        promises: [
          { promise: 'It adds', says: 'kept' },
          { promise: 'It reminds', says: 'could not tell' },
        ],
      }),
    ).verdict,
    'could not tell',
  );
  assert.equal(verdict(all({ unfinished: 'No agent' })).verdict, 'could not tell');
  assert.equal(verdict(all({ promises: [] })).verdict, 'could not tell');
  assert.equal(
    verdict(all({ checks: { passed: false, group: 'rules', problems: ['A new rule'] } })).verdict,
    'works',
    'an older app may miss a rule of today',
  );
  assert.equal(
    verdict(all({ checks: { passed: false, group: 'data', problems: ['It crashes with 400 items'] } })).verdict,
    'works with problems',
  );
  assert.equal(verdict(all({ checks: { passed: false, group: 'start', problems: ['It crashes'] } })).verdict, 'broken');
});

test('numbers are compared only when both count the same thing', () => {
  assert.deepEqual(
    [...counts('5 of 8 glasses today\n3/8 glasses')],
    [['glass', new Set(['5 of 8', '3 of 8'])]].map(([k, v]) => [k === 'glass' ? 'glasse' : k, v]),
  );
  assert.equal(counts('15 July 2026, 09:30 am, 3 Jul').size, 0);
  assert.equal(differences({ text: '5 books', label: '' }, '6 books on the shelf').length, 1);
  assert.equal(differences({ text: '6 books', label: '' }, 'Shelf\n6 books').length, 0);
  assert.equal(differences({ text: '1 book', label: '' }, '1 books').length, 0);
  assert.equal(differences({ text: '5 books', label: '' }, '6 days').length, 0);
});

test('a fault is one exact change in a file of the app, in a copy', () => {
  const source = new Map([
    ['src/App.tsx', Buffer.from('const a = 1;\nconst b = 2;\nconst c = 2;')],
    ['src/kit/ui.tsx', Buffer.from('x')],
  ]);
  const made = plant(source, { path: 'src/App.tsx', old: 'a = 1', new: 'a = $&' });
  assert.ok(typeof made !== 'string');
  assert.match(made.get('src/App.tsx')!.toString(), /^const a = \$&;/);
  assert.match(source.get('src/App.tsx')!.toString(), /a = 1/, 'the app itself stays as it was');
  for (const [fault, why] of [
    [{ path: 'src/App.tsx', old: '= 2', new: '3' }, /2 times/],
    [{ path: 'src/kit/ui.tsx', old: 'x', new: 'y' }, /can hold a fault/],
    [{ path: '../x.ts', old: 'x', new: 'y' }, /can hold a fault/],
    [{ path: 'src/App.tsx', old: 'a = 1', new: 'a = 1' }, /same/],
  ] as const) {
    assert.match(plant(source, fault) as string, why);
  }
});

test('the plan is the last one before the app was ready', () => {
  const said = (id: number, s: string) => ({ id, type: 'proposal', statements: [s] });
  const chose = (eventId: number, choice: string) => ({ id: eventId + 100, type: 'answered', eventId, choice });
  const ready = (version: number) => ({ id: 200 + version, type: 'ready', version });
  const events = [
    said(1, 'first'),
    chose(1, 'build'),
    said(2, 'turned down'),
    chose(2, 'not-yet'),
    ready(1),
    said(3, 'second'),
    chose(3, 'build'),
    ready(2),
    said(4, 'a later draft'),
  ];
  assert.deepEqual(agreedPlan({ events }, 1)?.statements, ['first']);
  assert.deepEqual(agreedPlan({ events }, 2), { statements: ['second'], summary: '' });
  assert.equal(agreedPlan({ events }, 7)?.olderThan, 2, 'and it says so');
  assert.deepEqual(
    agreedPlan({ events }, 7)?.statements,
    ['second'],
    'a version that was made elsewhere has the last plan before it',
  );
  assert.equal(
    agreedPlan({ events: [said(1, 'x'), chose(1, 'not-yet')] }),
    undefined,
    'what nobody agreed to is no promise',
  );
  assert.deepEqual(agreedPlan({ events: [], work: { plan: { statements: ['a'], summary: 's' } } }), {
    statements: ['a'],
    summary: 's',
  });
  assert.equal(agreedPlan({ events: [] }), undefined);
});

test('the mark needs 10 of 12 faults and at most one false bug', () => {
  const broken = (n: number) => Array.from({ length: 12 }, (_, i) => ({ id: `b${i}`, fault: 'x', found: i < n }));
  const good = (n: number) => Array.from({ length: 4 }, (_, i) => ({ id: `g${i}`, falseBugs: i < n ? ['x'] : [] }));
  assert.equal(mark([...broken(10), ...good(1)]).reached, true);
  assert.equal(mark([...broken(9), ...good(0)]).reached, false);
  assert.equal(mark([...broken(12), ...good(2)]).reached, false);
  assert.equal(
    mark([...broken(12), ...good(0).map((g) => ({ ...g, unfinished: 'no money' }))]).reached,
    false,
    'a good app that was not tried is no proof',
  );
  assert.equal(mark(broken(12)).reached, false, 'without good apps nothing is known of false alarms');
  const about = (ids: string[]) => ids.map((id) => ALL.find((p) => p.id === id)!);
  assert.equal(about(MEASURED).filter((p) => p.fault).length, 12);
  assert.equal(about(MEASURED).filter((p) => !p.fault).length, 4);
  assert.deepEqual(
    MEASURED.filter((id) => PRACTICE.includes(id)),
    [],
    'the agent is never tuned on what measures it',
  );
  assert.equal(new Set(ALL.map((p) => p.id)).size, ALL.length);
});

test('nothing an agent or an app wrote becomes markup in the report', () => {
  const bad = '<img src=x onerror=alert(1)>';
  const result: Result = {
    ...all({ unfinished: bad }),
    promises: [
      { promise: bad, says: 'broken', why: bad, walk: { data: 'empty', steps: [{ do: 'expectText', text: bad }] } },
    ],
    bugs: [bug({ title: bad, why: bad }) as Result['bugs'][number]],
    widget: [{ state: bad, says: 'differs', why: bad }],
    faults: [{ says: 'missed', why: bad, promise: bad }],
    looks: [{ question: 'calm', answer: 'no', shows: bad }],
    tests: [{ promise: bad, test: bad, why: bad }],
    usd: 0.5,
    walks: 3,
    seconds: 60,
    pictures: [{ name: bad, png: 'pictures/a.png' }],
    id: 'a',
    name: bad,
    where: bad,
    guessed: true,
    at: '',
    verdict: 'broken',
    because: bad,
  };
  for (const html of [page(result), overview([result], bad)]) {
    assert.doesNotMatch(html, /<img src=x/);
    assert.match(html, /&lt;img src=x/);
  }
});
