import { eachDayOfInterval, endOfMonth, format, getDay, parseISO } from 'date-fns';
import { ArrowLeft, ArrowRight } from 'lucide-react';
import { useEffect, useState } from 'react';
import { onRecordsChanged } from './kit/host';
import { Button, Card, IconButton, Notice, Page } from './kit/ui';
import { loadDays, mark, type Amount, type Days } from './rain';

const WORDS: Record<Amount, string> = { dry: 'Dry', light: 'Light rain', heavy: 'Heavy rain' };
const FILLS: Record<Amount, string> = { dry: 'h-0.5', light: 'h-1/2', heavy: 'h-full' };
const iso = (day: Date) => format(day, 'yyyy-MM-dd');
const daysOf = (month: Date) => eachDayOfInterval({ start: month, end: endOfMonth(month) });

export function App() {
  const [days, setDays] = useState<Days>(new Map());
  const [year, setYear] = useState(() => new Date().getFullYear());
  const [month, setMonth] = useState<Date>();
  const [problem, setProblem] = useState('');
  const load = () => loadDays().then(setDays, (e: Error) => setProblem(e.message));
  useEffect(() => {
    void load();
    return onRecordsChanged(() => void load());
  }, []);

  async function save(day: string, amount: Amount) {
    try {
      await mark(days, day, amount);
      await load();
    } catch (e) {
      setProblem((e as Error).message);
    }
  }

  if (month) return <Month month={month} days={days} problem={problem} onSave={save} onBack={() => setMonth(undefined)} />;
  const marked = [...days.keys()].filter((day) => day.startsWith(`${year}-`)).length;
  return (
    <Page title={String(year)} action={(
      <span className="flex gap-2">
        <IconButton label="Earlier year" onClick={() => setYear(year - 1)}><ArrowLeft aria-hidden /></IconButton>
        <IconButton label="Later year" onClick={() => setYear(year + 1)}><ArrowRight aria-hidden /></IconButton>
      </span>
    )}>
      <p>{marked} days marked in {year}. Tap a month to see or mark its days.</p>
      {problem && <Notice>{problem}</Notice>}
      <div className="grid grid-cols-3 gap-2">
        {Array.from({ length: 12 }, (_, i) => new Date(year, i, 1)).map((m) => <MonthPicture key={m.getMonth()} month={m} days={days} onOpen={() => setMonth(m)} />)}
      </div>
    </Page>
  );
}

/** The days are only a picture here. The whole month is one button. */
function MonthPicture({ month, days, onOpen }: { month: Date; days: Days; onOpen: () => void }) {
  const all = daysOf(month);
  const count = all.filter((day) => days.has(iso(day))).length;
  return (
    <button type="button" onClick={onOpen} aria-label={`${format(month, 'MMM yyyy')}, ${count} ${count === 1 ? 'day' : 'days'} marked`} className="min-h-12 rounded-app bg-sheet p-2 text-left">
      <span className="font-semibold">{format(month, 'MMM')}</span>
      <span aria-hidden className="grid grid-cols-7 gap-0.5">
        {all.map((day) => <Fill key={day.getDate()} amount={days.get(iso(day))?.data.amount} className="h-2.5" />)}
      </span>
    </button>
  );
}

const Fill = ({ amount, className }: { amount: Amount | undefined; className: string }) => (
  <span className={`flex items-end bg-sheet-inset ${className}`}>{amount && <span className={`w-full bg-accent ${FILLS[amount]}`} />}</span>
);

function Month({ month, days, problem, onSave, onBack }: {
  month: Date; days: Days; problem: string; onSave: (day: string, amount: Amount) => Promise<void>; onBack: () => void;
}) {
  const [picked, setPicked] = useState<string>();
  const all = daysOf(month);
  const words = (day: string) => (days.has(day) ? WORDS[days.get(day)!.data.amount] : undefined);
  return (
    <Page title={format(month, 'MMMM yyyy')} action={<IconButton label="Back to the year" onClick={onBack}><ArrowLeft aria-hidden /></IconButton>}>
      {problem && <Notice>{problem}</Notice>}
      <div className="-mx-2 grid grid-cols-7">
        {all.map((day, i) => (
          <button key={iso(day)} type="button" aria-pressed={picked === iso(day)} aria-label={`${format(day, 'd MMMM')}, ${words(iso(day))?.toLowerCase() ?? 'not marked'}`}
            style={i ? undefined : { gridColumnStart: getDay(day) + 1 }} onClick={() => setPicked(iso(day))}
            className={`flex min-h-14 flex-col justify-between rounded-app p-1 ${picked === iso(day) ? 'outline-2 -outline-offset-2 outline-ink' : ''}`}>
            <span>{day.getDate()}</span>
            <Fill amount={days.get(iso(day))?.data.amount} className="h-4 w-full" />
          </button>
        ))}
      </div>
      {picked && (
        <Card>
          <h2 className="font-semibold">How was {format(parseISO(picked), 'd MMMM')}?</h2>
          {(Object.keys(WORDS) as Amount[]).map((amount) => <Button key={amount} look="quiet" onClick={() => void onSave(picked, amount)}>{WORDS[amount]}</Button>)}
        </Card>
      )}
      <ul>{all.map(iso).filter((day) => days.has(day)).map((day) => <li key={day}>{format(parseISO(day), 'd MMMM')}: {words(day)}</li>)}</ul>
    </Page>
  );
}
