import { createRoot } from 'react-dom/client';
import { App, type Entry } from './App';
import { connect, records } from './host';
import './style.css';

connect({
  async latest_entry() {
    const [latest] = await records.list<Entry>('entry', 1);
    return {
      content: [{ type: 'text', text: latest ? `${latest.data.note}: ${latest.data.value}` : 'No entries yet.' }],
      structuredContent: { entry: latest?.data ?? null },
    };
  },
  async add_entry(args) {
    // The platform has already checked the arguments against the manifest.
    const entry: Entry = { note: String(args.note), value: Number(args.value) };
    await records.create('entry', entry);
    return { content: [{ type: 'text', text: `Proposed ${entry.note}: ${entry.value}` }] };
  },
});

createRoot(document.getElementById('root')!).render(<App />);
