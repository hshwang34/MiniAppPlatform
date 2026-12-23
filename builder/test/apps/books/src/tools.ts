import { addBook, allBooks } from './books';
import { answer, type Tools } from './kit/host';

export const tools: Tools = {
  async list_books() {
    const books = await allBooks();
    return answer(books.length ? books.map((b) => `${b.data.title} (${b.data.status})`).join('\n') : 'The shelf is empty.', { count: books.length });
  },
  async add_book(args) {
    await addBook(String(args.title));
    return answer(`Add "${String(args.title)}" to the shelf.`);
  },
};
