import './world.css';
import { Art, boxOf, brief, Press, Print, Scene, sized, World } from './kit/draw';
import { records, type Saved, type WidgetProps } from './kit/host';

export const world = 'the page where the ribbon lies';

interface Book { title: string; pages: number; page?: number; status?: 'waiting' | 'reading' | 'finished' }
const pageOf = (book: Book) => (book.status === 'finished' ? book.pages : book.page ?? 0);
const sorted = (books: Saved<Book>[]) => ({ current: books.find((b) => b.data.status === 'reading'), waiting: books.filter((b) => (b.data.status ?? 'waiting') === 'waiting') });

export async function load() {
  return { books: await records.all<Book>('book') };
}

/** Ten pages further in the book being read. */
export async function press() {
  const { current } = sorted(await records.all<Book>('book'));
  if (!current) throw new Error('No book is open.');
  const page = Math.min(current.data.pages, pageOf(current.data) + 10);
  await records.update(current, { ...current.data, page, status: page >= current.data.pages ? 'finished' : 'reading' });
}

const LONG = [1, 0.96, 1, 0.98, 0.62, 1, 0.94, 1, 0.97, 0.44];

/** The lines of a page. They are black as far as you have read in the book. */
const Lines = ({ x, y, w, part, short, step = 9.6 }: { x: number; y: number; w: number; part: number; short?: boolean; step?: number }) => (
  <>{LONG.map((long, i) => <rect key={i} className={i < Math.round(part * LONG.length) ? 'line read' : 'line'} x={x} y={y + i * step} width={(w - (i * step < 50 && short ? 40 : 0)) * long} height={2.4} rx={1} />)}</>
);
const Ribbon = ({ x, to }: { x: number; to: number }) => <path d={`M${x - 16}-500H${x + 16}V${to}l-16-12l-16 12z`} fill="#C9341B" />;

/** The page, with the ribbon hanging in it. Pull it for ten more. Wide is the open book. */
export function Widget({ data, size }: WidgetProps<typeof load>) {
  const { current, waiting } = sorted(data.books), book = current?.data, at = book ? pageOf(book) : 0;
  const says = book ? `Page ${at} of ${book.pages}, ${book.title}` : data.books.length ? `No book open, ${waiting.length} waiting` : 'No books yet';
  const part = book ? at / book.pages : 0, title = book?.title ?? (data.books.length ? 'Pick the next one' : 'No books yet');
  const words = brief(title, 34).split(' '), rows: string[] = [];
  for (const word of words) { const last = rows.at(-1); if (last !== undefined && `${last} ${word}`.length <= 13) rows[rows.length - 1] = `${last} ${word}`; else rows.push(word); }
  const lines = rows.slice(0, 3).map((row, i) => brief(i === 2 && rows.length > 3 ? `${row}…` : row, 14)), type = sized(lines.reduce((a, b) => (a.length > b.length ? a : b)), 138, 26, 0.5);
  const [, h] = boxOf('small');
  if (size === 'small') return (
    <World says={says} className="page">
      <Scene h={h}>
        <Art h={h}>
          <Lines step={(h - 74) / 10} x={20} y={36} w={130} part={part} short={!!book} />
          {book && <Ribbon x={132} to={84} />}
        </Art>
        {book ? <Print x={132} y={48} size={16} color="#FFFFFF" className="more">+10</Print> : null}
        <Print x={book ? 20 : 85} y={20} size={13} align={book ? 'left' : 'middle'}>{brief(title, book ? 14 : 20)}</Print>
        {book && <Print x={85} y={h - 19} size={22}>{at}</Print>}
        {book && <Press name="read" does="Read 10 pages" x={132} y={44} w={48} h={88} />}
      </Scene>
    </World>
  );
  return (
    <World says={says} className="page">
      <Scene w={360} h={176}>
        <Art w={360} h={176}>
          <path className="fold" d="M180-500V676" />
          <Lines x={206} y={34} w={132} part={part} short={!!book} />
          {book && <Ribbon x={318} to={88} />}
        </Art>
        {lines.map((row, i) => <Print key={i} x={90} y={76 + (i - (lines.length - 1) / 2) * type * 1.15} size={type}>{row}</Print>)}
        {book && <><Print x={90} y={150} size={13} className="soft">of {book.pages}</Print><Print x={272} y={150} size={22}>{at}</Print><Print x={318} y={48} size={16} color="#FFFFFF" className="more">+10</Print><Press name="read" does="Read 10 pages" x={318} y={44} w={48} h={88} /></>}
      </Scene>
    </World>
  );
}
