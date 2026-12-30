import { basename } from 'node:path';

/** What writing a file means, for the person, so without file names. Tools of the job report their own progress. */
export function working(path: string): string {
  const file = basename(path);
  if (file === 'app.json') return 'Deciding what the app saves';
  if (file === 'scenario.json') return 'Writing down how to try it out';
  if (file === 'tools.ts') return 'Working on what the assistant can do';
  return file.endsWith('.css')
    ? 'Working on how it looks'
    : file.endsWith('.tsx')
      ? 'Working on the screen'
      : 'Working on the app';
}
