import { format, parseISO } from 'date-fns';
import { BookOpen } from 'lucide-react';
import { useEffect, useState } from 'react';
import { addBook, allBooks, type SavedBook } from './books';
import { onRecordsChanged } from './kit/host';
import { Button, Card, Empty, Notice, Page, TextField } from './kit/ui';

export function App() {
  const [books, setBooks] = useState<SavedBook[]>();
  const [title, setTitle] = useState('');
  const [problem, setProblem] = useState('');
  const load = () => allBooks().then(setBooks, (e: Error) => setProblem(e.message));
  useEffect(() => void load(), []);
  useEffect(() => onRecordsChanged(() => void load()), []);

  async function add() {
    try {
      await addBook(title.trim());
      setTitle('');
      await load();
    } catch (e) {
      setProblem((e as Error).message);
    }
  }

  return (
    <Page title="Book shelf">
      <Card>
        <TextField label="Title" value={title} onChange={(e) => setTitle(e.target.value)} />
        <Button onClick={() => void add()} disabled={!title.trim()}>Add</Button>
        {problem && <Notice>{problem}</Notice>}
      </Card>
      {books?.length === 0 && <Empty>No books yet.</Empty>}
      {!!books?.length && <p>{books.length} books</p>}
      <ul className="flex flex-col gap-2">
        {books?.map((b) => (
          <li key={b.id} className="flex items-center gap-3 border-b border-line py-3">
            <BookOpen aria-hidden />
            <span><strong>{b.data.title}</strong><br />Added {format(parseISO(b.data.added), 'd MMMM')}</span>
          </li>
        ))}
      </ul>
    </Page>
  );
}
