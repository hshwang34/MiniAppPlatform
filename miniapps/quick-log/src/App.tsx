import { useCallback, useEffect, useState, type SubmitEvent } from 'react';
import { onRecordsChanged, records, type SavedRecord } from './host';

export interface Entry {
  note: string;
  value: number;
}

export function App() {
  const [entries, setEntries] = useState<SavedRecord<Entry>[]>([]);
  const [note, setNote] = useState('');
  const [value, setValue] = useState('');
  const [saving, setSaving] = useState(false);
  const [problem, setProblem] = useState('');

  const refresh = useCallback(async () => {
    try {
      setEntries(await records.all<Entry>('entry'));
    } catch (error) {
      // Also expected in the hidden page that runs tools, where reading may be turned off.
      setProblem((error as Error).message);
    }
  }, []);

  useEffect(() => {
    onRecordsChanged(() => void refresh());
    void refresh();
  }, [refresh]);

  async function save(event: SubmitEvent) {
    event.preventDefault();
    const number = Number(value);
    if (!note.trim() || !value.trim() || !Number.isFinite(number)) {
      setProblem('Enter a note and a number.');
      return;
    }
    setSaving(true);
    setProblem('');
    try {
      await records.create<Entry>('entry', { note: note.trim(), value: number });
      setNote('');
      setValue('');
      await refresh();
    } catch (error) {
      setProblem((error as Error).message);
    } finally {
      setSaving(false);
    }
  }

  return (
    <main>
      <form onSubmit={save} noValidate>
        <label>
          Note
          <input name="note" value={note} maxLength={200} onChange={(e) => setNote(e.target.value)} />
        </label>
        <label>
          Number
          <input name="value" value={value} inputMode="decimal" onChange={(e) => setValue(e.target.value)} />
        </label>
        <button disabled={saving}>{saving ? 'Saving…' : 'Save'}</button>
        <p role="alert">{problem}</p>
      </form>
      <h2>Entries</h2>
      {entries.length === 0 && <p>Nothing logged yet.</p>}
      <ul>
        {entries.map((entry) => (
          <li key={entry.id}>
            <span>{entry.data.note}</span>
            <strong>{entry.data.value}</strong>
            <time>{new Date(entry.createdAt).toLocaleString()}</time>
          </li>
        ))}
      </ul>
    </main>
  );
}
