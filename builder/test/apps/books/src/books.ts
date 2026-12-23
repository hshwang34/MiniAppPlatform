import { format } from 'date-fns';
import { records, type Saved } from './kit/host';

export interface Book { title: string; added: string; status: 'want' | 'reading' | 'done' }
export type SavedBook = Saved<Book>;

export const allBooks = () => records.all<Book>('book');
export const addBook = (title: string) => records.create<Book>('book', { title, added: format(new Date(), 'yyyy-MM-dd'), status: 'want' });
