import { format, subDays } from 'date-fns';
import type { WidgetProps } from './kit/host';
import { loadDays, type Amount } from './rain';

export const world = 'an umbrella';

export async function load() {
  return { days: await loadDays() };
}

const WORDS: Record<Amount, string> = { dry: 'Dry', light: 'Light', heavy: 'Heavy' };
const ALOUD: Record<Amount, string> = { dry: 'dry', light: 'light rain', heavy: 'heavy rain' };
const DOT: Record<Amount, string> = { dry: 'widget-dot', light: 'widget-dot half', heavy: 'widget-dot on' };

export function Widget({ data, size, now }: WidgetProps<typeof load>) {
  const amount = (day: Date) => data.days.get(format(day, 'yyyy-MM-dd'))?.data.amount;
  const today = amount(now);
  // The last seven days, today at the end.
  const week = Array.from({ length: 7 }, (_, i) => subDays(now, 6 - i));
  const wet = week.filter((day) => ['light', 'heavy'].includes(amount(day) ?? '')).length;
  const marked = week.filter((day) => amount(day)).length;
  const line = marked ? `${wet} of 7 days wet` : 'No days marked yet';
  return (
    <div className="widget" role="img" aria-label={`${today ? `Today: ${ALOUD[today]}` : 'Today is not marked'}. ${marked ? `${wet} of the last 7 days were wet` : 'No days are marked yet'}.`}>
      <div className="widget-part">
        <div className="widget-label">Today</div>
        <div className="widget-words">{today ? WORDS[today] : 'Not marked'}</div>
        <div className="widget-line">{line}</div>
      </div>
      {size === 'wide' && (
        <div className="widget-part widget-more">
          <div className="widget-label">7 days</div>
          <div className="widget-line">{`${wet} wet, ${marked - wet} dry`}</div>
          <div className="widget-dots">
            {week.map((day, i) => <i key={i} className={`${DOT[amount(day) ?? 'dry']}${amount(day) ? '' : ' open'}${i === 6 ? ' now' : ''}`} />)}
          </div>
        </div>
      )}
    </div>
  );
}
