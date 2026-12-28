import { format, subDays } from 'date-fns';
import type { WidgetProps } from './kit/host';
import { allWalks } from './walks';

export const world = 'a path in the park';

export async function load() {
  return { walks: await allWalks() };
}

/** The largest size at which the value still fits its column when the phone shows text twice as large. */
const fit = (value: string, most: number) => Math.max(18, Math.min(most, Math.floor(140 / (1.3 * value.length))));

export function Widget({ data, size, now }: WidgetProps<typeof load>) {
  const { walks } = data;
  const count = String(walks.length);
  const unit = walks.length === 1 ? 'walk' : 'walks';
  const last = walks[0];
  // The last seven days, today at the end.
  const week = Array.from({ length: 7 }, (_, i) => format(subDays(now, 6 - i), 'yyyy-MM-dd'));
  const walked = week.filter((day) => walks.some((w) => w.data.day === day)).length;
  const aloud = last ? `${count} ${unit}, ${walked} of the last 7 days. Last: ${last.data.note}` : 'No walks yet';
  return (
    <div className="widget" role="img" aria-label={aloud}>
      <div className="widget-part">
        <div className="widget-label">Walks</div>
        <div className="widget-hero" style={{ fontSize: fit(count, size === 'wide' ? 56 : 44) }}>
          <span>{count}</span>
          <span className="widget-unit">{unit}</span>
        </div>
        <div className="widget-line">{last ? last.data.note : 'No walks yet'}</div>
      </div>
      {size === 'wide' && (
        <div className="widget-part widget-more">
          <div className="widget-label">7 days</div>
          <div className="widget-line">{walked} of 7</div>
          <div className="widget-dots">
            {week.map((day, i) => <i key={day} className={`widget-dot${walks.some((w) => w.data.day === day) ? ' on' : ''}${i === 6 ? ' now' : ''}`} />)}
          </div>
        </div>
      )}
    </div>
  );
}
