import { format, parseISO } from 'date-fns';
import { useEffect, useState } from 'react';
import { blocks, credits, notifications, type Answer, type Data } from './kit/blocks';
import { onRecordsChanged, PlatformError } from './kit/host';
import { Button, Card, Empty, Notice, Page, TextField } from './kit/ui';
import { choose, chosenPlace, where, type Place, type SavedPlace } from './runs';

type Places = Data<'weather', 'find_place'>;
type Forecast = Data<'weather', 'forecast'>;
const SKY: Record<Forecast['days'][number]['sky'], string> = {
  clear: 'Clear', partly_cloudy: 'Partly cloudy', cloudy: 'Cloudy', fog: 'Fog', drizzle: 'Drizzle', rain: 'Rain', showers: 'Showers', snow: 'Snow', thunder: 'Thunder',
};
const DAYS = 5;
/** Asking again changes nothing for these. The person has to turn something on first. */
const LASTING = ['ACCESS_OFF', 'PHONE_SETTING_OFF', 'PHONE_UNSUPPORTED'];

/** One question to the outside. An older answer stays on the screen while a newer one is refused. */
function useOutside<T>() {
  const [answer, setAnswer] = useState<Answer<T>>();
  const [problem, setProblem] = useState<PlatformError>();
  return {
    answer, problem,
    ask: (question: () => Promise<Answer<T>>) => question().then((a) => { setAnswer(a); setProblem(undefined); }, (e: PlatformError) => setProblem(e)),
    clear: () => { setAnswer(undefined); setProblem(undefined); },
  };
}

/** What became of a question: the refusal in words, a way to ask once more, the age of an older answer and the credit. */
function Outcome({ answer, problem, onAgain }: { answer: Answer<unknown> | undefined; problem: PlatformError | undefined; onAgain: () => void }) {
  return (
    <>
      {problem && <Notice>{problem.message}</Notice>}
      {problem && !LASTING.includes(problem.reason ?? '') && <Button look="quiet" onClick={onAgain}>Try again</Button>}
      {answer?.stale && <p>From {format(answer.fetchedAt, 'HH:mm')}, because there is no internet</p>}
      {answer && <p className="text-ink-soft">{credits.weather}</p>}
    </>
  );
}

export function App() {
  const [place, setPlace] = useState<SavedPlace | null>();
  const [name, setName] = useState('');
  const [problem, setProblem] = useState('');
  const [reminder, setReminder] = useState<{ text: string; failed?: boolean }>();
  const search = useOutside<Places>();
  const forecast = useOutside<Forecast>();
  const load = () => chosenPlace().then((p) => setPlace(p ?? null), (e: Error) => setProblem(e.message));
  useEffect(() => {
    void load();
    return onRecordsChanged(() => void load());
  }, []);

  const position = place ? { latitude: place.data.latitude, longitude: place.data.longitude } : undefined;
  const askForecast = () => (position ? forecast.ask(() => blocks.call('weather', 'forecast', { ...position, days: DAYS })) : undefined);
  // Asked once for each position, and never again by itself.
  useEffect(() => {
    forecast.clear();
    void askForecast();
  }, [position?.latitude, position?.longitude]);

  const find = () => search.ask(() => blocks.call('weather', 'find_place', { name: name.trim() }));
  async function pick(found: Place) {
    try {
      await choose(found);
      search.clear();
      setName('');
      setProblem('');
      await load();
    } catch (e) {
      setProblem((e as Error).message);
    }
  }
  async function remind() {
    try {
      await notifications.set({ id: 'run', text: 'Time for a run', at: `${format(new Date(), 'yyyy-MM-dd')}T07:00`, repeat: 'daily' });
      setReminder({ text: 'A reminder comes every morning around 7.' });
    } catch (e) {
      setReminder({ text: (e as Error).message, failed: true });
    }
  }

  const days = forecast.answer?.data.days ?? [];
  return (
    <Page title="Run planner">
      {problem && <Notice>{problem}</Notice>}
      {place === null && <Empty>Search the place where you run.</Empty>}
      {place && (
        <Card>
          <h2 className="font-semibold break-words">{where(place.data)}</h2>
          {forecast.answer && days.length === 0 && <p>There is no forecast for this place yet.</p>}
          <ul>
            {days.map((d) => <li key={d.day} className="py-1">{format(parseISO(d.day), 'EEE d MMM')}: {SKY[d.sky]}, {Math.round(d.low)} to {Math.round(d.high)} degrees, rain {d.rainChance}%</li>)}
          </ul>
          <Outcome answer={forecast.answer} problem={forecast.problem} onAgain={() => void askForecast()} />
        </Card>
      )}
      <Card>
        <TextField label="Town or place" value={name} maxLength={80} onChange={(e) => setName(e.target.value)} />
        <Button onClick={() => void find()} disabled={!name.trim()}>Search</Button>
        {search.answer?.data.places.length === 0 && <p>No place has that name.</p>}
        {search.answer?.data.places.map((found) => (
          <Button key={`${found.latitude} ${found.longitude} ${found.name}`} look="quiet" className="h-auto w-full py-2 text-left break-words" onClick={() => void pick(found)}>{where(found)}</Button>
        ))}
        <Outcome answer={search.answer} problem={search.problem} onAgain={() => void find()} />
      </Card>
      <Button look="quiet" onClick={() => void remind()}>Remind me</Button>
      {reminder && (reminder.failed ? <Notice>{reminder.text}</Notice> : <p>{reminder.text}</p>)}
    </Page>
  );
}
