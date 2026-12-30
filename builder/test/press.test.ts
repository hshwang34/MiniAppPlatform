import assert from 'node:assert/strict';
import { test } from 'node:test';
import { effectProblems } from '../src/check/source.ts';

test('an effect that returns what scrolling returns is refused', () => {
  const says = (code: string) => effectProblems(new Map([['src/App.tsx', Buffer.from(code)]]));
  assert.equal(says('useEffect(() => window.scrollTo(0, 0), [later]);').length, 1);
  assert.equal(says('useEffect(() => ref.current?.scrollIntoView(), []);').length, 1);
  for (const fine of [
    'useEffect(() => { window.scrollTo(0, 0); }, [later]);',
    'useEffect(() => void window.scrollTo(0, 0), []);',
    'useEffect(() => onRecordsChanged(() => scrollTo(0, 0)), []);',
  ])
    assert.deepEqual(says(fine), [], fine);
});
