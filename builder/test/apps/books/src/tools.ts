import { addBook, allBooks } from './books';
import { answer, type Tools } from './kit/host';

export const tools: Tools = {
  async count_books() {
    const books = await allBooks();
    return answer(books.length ? ['want', 'reading', 'done'].map((status) => `${books.filter((b) => b.data.status === status).length} ${status}`).join(', ') : 'The shelf is empty.', { count: books.length });
  },
  async add_book(args) {
    await addBook(String(args.title));
    return answer(`Add "${String(args.title)}" to the shelf.`);
  },
};
