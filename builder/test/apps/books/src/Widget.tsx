import { allBooks } from './books';
import type { WidgetProps } from './kit/host';

export const world = 'a dot for each book';

export async function load() {
  return { books: await allBooks() };
}

/** The largest size at which the value still fits its column when the phone shows text twice as large. */
const fit = (value: string, most: number) => Math.max(18, Math.min(most, Math.floor(140 / (1.3 * value.length))));
const DOTS = 12;

export function Widget({ data, size }: WidgetProps<typeof load>) {
  const { books } = data;
  const count = String(books.length);
  const done = books.filter((b) => b.data.status === 'done').length;
  const reading = books.find((b) => b.data.status === 'reading');
  const line = !books.length ? 'No books yet' : reading ? `Reading ${reading.data.title}` : `${done} read`;
  const aloud = !books.length ? 'No books on the shelf yet'
    : `${count} ${books.length === 1 ? 'book' : 'books'} on the shelf, ${done} read${reading ? `. Reading ${reading.data.title}` : ''}`;
  // One dot for each book up to twelve. Beyond that the dots show the share that is read.
  const dots = Math.min(books.length, DOTS);
  const filled = books.length ? Math.round(done / books.length * dots) : 0;
  return (
    <div className="widget" role="img" aria-label={aloud}>
      <div className="widget-part">
        <div className="widget-label">Shelf</div>
        <div className="widget-hero" style={{ fontSize: fit(count, size === 'wide' ? 56 : 44) }}>
          <span>{count}</span>
          <span className="widget-unit">{books.length === 1 ? 'book' : 'books'}</span>
        </div>
        <div className="widget-line">{line}</div>
      </div>
      {size === 'wide' && (
        <div className="widget-part widget-more">
          <div className="widget-label">Read</div>
          <div className="widget-line">{books.length ? `${done} of ${count}` : 'None so far'}</div>
          <div className="widget-dots">
            {Array.from({ length: dots }, (_, i) => <i key={i} className={i < filled ? 'widget-dot on' : 'widget-dot'} />)}
          </div>
        </div>
      )}
    </div>
  );
}
