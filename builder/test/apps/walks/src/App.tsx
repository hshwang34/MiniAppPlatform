import { format, subDays } from 'date-fns';
import { useEffect, useState } from 'react';
import { blocks, credits, notifications, type Answer } from './kit/blocks';
import { onRecordsChanged, PlatformError } from './kit/host';
import { Button, Card, Empty, Notice, Page, TextField } from './kit/ui';
import { addWalk, allWalks, type SavedWalk } from './walks';

const PLACE = { latitude: 52.52, longitude: 13.4 };
const iso = (day: Date) => format(day, 'yyyy-MM-dd');
const week = () => ({ from: iso(subDays(new Date(), 6)), to: iso(new Date()) });

/** One answer from outside, with everything that can become of it. */
function Outside<T>({ title, ask, show, credit }: { title: string; ask: () => Promise<Answer<T>>; show: (data: T) => string; credit?: string }) {
  const [answer, setAnswer] = useState<Answer<T>>();
  const [problem, setProblem] = useState<PlatformError>();
  const load = () => ask().then((a) => { setAnswer(a); setProblem(undefined); }, (e: PlatformError) => setProblem(e));
  useEffect(() => void load(), []);
  const lasting = ['ACCESS_OFF', 'PHONE_SETTING_OFF', 'PHONE_UNSUPPORTED'].includes(problem?.reason ?? '');
  return (
    <Card>
      <h2>{title}</h2>
      {problem && <Notice>{problem.message}</Notice>}
      {problem && !lasting && <Button onClick={() => void load()}>Try again</Button>}
      {answer && <p>{show(answer.data)}</p>}
      {answer?.stale && <p>From {format(answer.fetchedAt, 'HH:mm')}, because there is no internet</p>}
      {answer && credit && <p>{credit}</p>}
    </Card>
  );
}

export function App() {
  const [walks, setWalks] = useState<SavedWalk[]>();
  const [note, setNote] = useState('');
  const [problem, setProblem] = useState('');
  const [reminder, setReminder] = useState('');
  const load = () => allWalks().then(setWalks, (e: Error) => setProblem(e.message));
  useEffect(() => void load(), []);
  useEffect(() => onRecordsChanged(() => void load()), []);

  async function add() {
    try {
      await addWalk(note.trim());
      setNote('');
      setProblem('');
      await load();
    } catch (e) {
      setProblem((e as Error).message);
    }
  }
  async function remind() {
    try {
      await notifications.set({ id: 'evening', text: 'Time for a walk', at: `${iso(new Date())}T19:00`, repeat: 'daily' });
      setReminder('A reminder comes every day around 19:00.');
    } catch (e) {
      setReminder((e as Error).message);
    }
  }

  return (
    <Page title="Walks">
      <Card>
        <TextField label="Where to" value={note} onChange={(e) => setNote(e.target.value)} />
        <Button onClick={() => void add()} disabled={!note.trim()}>Add</Button>
        {problem && <Notice>{problem}</Notice>}
      </Card>
      {walks?.length === 0 && <Empty>No walks yet.</Empty>}
      <ul>{walks?.map((w) => <li key={w.id}>{w.data.note}, {w.data.day}</li>)}</ul>
      <Outside title="Steps" ask={() => blocks.call('health', 'steps', week())}
        show={({ days }) => (days.length ? `${days.reduce((sum, d) => sum + d.steps, 0)} steps in ${days.length} days` : 'No steps were counted yet')} />
      <Outside title="Sleep" ask={() => blocks.call('health', 'sleep', week())}
        show={({ nights }) => (nights.length ? `${nights.reduce((sum, n) => sum + n.minutes, 0)} minutes asleep` : 'No night was measured yet')} />
      <Outside title="Tomorrow" ask={() => blocks.call('weather', 'forecast', { ...PLACE, days: 2 })} credit={credits.weather}
        show={({ days }) => (days[1] ? `Up to ${days[1].high} degrees` : 'No forecast yet')} />
      <Button onClick={() => void remind()}>Remind me</Button>
      {reminder && <Notice>{reminder}</Notice>}
    </Page>
  );
}
