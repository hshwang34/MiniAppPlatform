import assert from 'node:assert/strict';
import { test } from 'node:test';
import { codeLines, judge, kotlinFunctions, nameOf } from './sizes.mjs';

test('a function of Kotlin ends with its closing bracket or its last deeper line', () => {
  const found = kotlinFunctions(`class A {
    private suspend fun first(
        a: Int,
    ): Int {
        // Said why.
        return a

    }

    @Test fun \`a long name\`() = check(
        "x",
    )

    override fun <T> List<T>.short() = size
    fun chained() =
        listOf(1)
            .first()

    val other = 1
    fun text() = """
{
no indentation here
""".trim()
    fun last() = 1
}`);
  assert.deepEqual(found, [
    { name: 'first', lines: 5 },
    { name: 'a long name', lines: 3 },
    { name: 'short', lines: 1 },
    { name: 'chained', lines: 3 },
    { name: 'text', lines: 4 },
    { name: 'last', lines: 1 },
  ]);
});

test('comments and empty lines are not counted', () => {
  assert.equal(codeLines(['a', '', ' // b', ' /** c', '  * d', '  */', 'e']), 2);
});

test('a function of TypeScript gets a name that a person finds again', () => {
  assert.equal(nameOf("test('it works', async (t) => {"), 'it works');
  assert.equal(nameOf('export async function run(options) {'), 'run');
  assert.equal(nameOf('  const draw = async () => {'), 'draw');
  assert.equal(nameOf('  private async look(at) {'), 'look');
  assert.equal(nameOf('  async *steps(job) {'), 'steps');
  assert.equal(nameOf('    await locked(folder, async () => {'), 'locked');
  assert.equal(nameOf('  return screens.map(async (id) => {'), 'screens.map');
});

test('what is listed may shrink but not grow, and what is new keeps to the limit', () => {
  const listed = { old: [100, 'A list'] };
  assert.deepEqual(judge({ old: 100, short: 80 }, listed, 80), []);
  assert.deepEqual(judge({ old: 90 }, listed, 80), []);
  assert.match(judge({ old: 101 }, listed, 80)[0], /may only shrink/);
  assert.match(judge({ old: 100, fresh: 81 }, listed, 80)[0], /fresh has 81 lines. The limit is 80/);
  assert.match(judge({ old: 80 }, listed, 80)[0], /Take it off/);
  assert.match(judge({}, listed, 80)[0], /Take it off/);
});
