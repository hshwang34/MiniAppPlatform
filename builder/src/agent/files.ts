import { mkdir, readdir, readFile, writeFile } from 'node:fs/promises';
import { dirname, join } from 'node:path';
import { z } from 'zod';
import { isAppFile, KIT } from '../app/source.ts';
import type { HostTool, ToolReply } from './types.ts';

const usable = (name: string) => isAppFile(name) && /\.(tsx?|css|svg|json)$/.test(name);
const path = z.string().describe('Such as "src/App.tsx".');
const shapes = {
  list: z.strictObject({}),
  read: z.strictObject({ path }),
  write: z.strictObject({ path, content: z.string() }),
  edit: z.strictObject({
    path,
    edits: z
      .array(
        z.strictObject({ old: z.string().min(1).describe('Text that is in the file exactly once.'), new: z.string() }),
      )
      .min(1)
      .max(40),
  }),
};

/**
 * Lets an agent without a program of its own work on an app. These run in the builder and not in a sandbox. That is
 * safe because they take only the names an app may have, and because nothing here can make a link: the folder holds
 * only what the builder and these tools wrote.
 */
export function fileTools(folder: string, mayWrite: (path: string) => boolean | string = () => true): HostTool[] {
  const tool = <S extends z.ZodObject>(
    name: string,
    description: string,
    input: S,
    run: (value: z.infer<S>) => Promise<ToolReply>,
  ): HostTool => ({
    name,
    description,
    input,
    async run(value) {
      const read = input.safeParse(value);
      if (!read.success) return wrong(z.prettifyError(read.error));
      // The computer's own message names its folders, and the answer goes to the AI service.
      return run(read.data).catch((error: NodeJS.ErrnoException) =>
        wrong(
          error.code === 'ENOENT'
            ? 'There is no file with this name.'
            : 'This file could not be used. Try another name.',
        ),
      );
    },
  });
  const save = async (name: string, content: string): Promise<ToolReply> => {
    // The check refuses comments in .css files, and models write them anyway. What is saved here is what gets checked
    // and built, so leaving them out is safe, and it saves a failed check.
    const kept = name.endsWith('.css') ? content.replace(/ *\/\*[\s\S]*?\*\/\n?/g, '') : content;
    if (name.endsWith('.css') && kept.includes('/*'))
      return wrong('A comment in this file is never closed. Nothing was saved. Write .css files without comments.');
    await mkdir(dirname(join(folder, name)), { recursive: true });
    await writeFile(join(folder, name), kept);
    return { text: kept === content ? 'Saved.' : 'Saved without its comments. A .css file here holds no comments.' };
  };
  const refusal = (name: string) => {
    if (!usable(name)) return REFUSED;
    if (name.startsWith(KIT)) return 'The supplied files can be read but not changed.';
    const may = mayWrite(name);
    return may === true ? undefined : may || `${name} is not part of your job. You can read it but not change it.`;
  };

  return [
    tool('list_files', 'Lists the files of the app.', shapes.list, async () => {
      const entries = await readdir(folder, { recursive: true, withFileTypes: true });
      return {
        text:
          entries
            .filter((e) => e.isFile())
            .map((e) => join(e.parentPath, e.name).slice(folder.length + 1))
            .filter(isAppFile)
            .sort()
            .join('\n') || 'There are no files yet.',
      };
    }),
    tool('read_file', 'Reads a file of the app.', shapes.read, async ({ path: name }) => {
      return usable(name) ? { text: await readFile(join(folder, name), 'utf8') } : wrong(REFUSED);
    }),
    tool(
      'write_file',
      'Writes a whole file. Use it for new files, and edit_file for changes.',
      shapes.write,
      async ({ path: name, content }) => {
        const no = refusal(name);
        return no ? wrong(no) : save(name, content);
      },
    ),
    tool(
      'edit_file',
      'Changes a file by replacing exact pieces of text, one after another. If one does not fit, nothing changes.',
      shapes.edit,
      async ({ path: name, edits }) => {
        const no = refusal(name);
        if (no) return wrong(no);
        let text = await readFile(join(folder, name), 'utf8');
        const problems: string[] = [];
        for (const [i, edit] of edits.entries()) {
          const found = text.split(edit.old).length - 1;
          // A function, because "$&" in the new text would otherwise mean something.
          if (found === 1) text = text.replace(edit.old, () => edit.new);
          else problems.push(`Edit ${i + 1}: the old text is there ${found} times. It must be there exactly once.`);
        }
        return problems.length ? wrong(`Nothing was changed.\n${problems.join('\n')}`) : save(name, text);
      },
    ),
  ];
}

const REFUSED =
  "This name can't be used. An app has app.json, scenario.json, and .ts, .tsx, .css and .svg files in src/ with simple names.";
const wrong = (text: string): ToolReply => ({ isError: true, text });
