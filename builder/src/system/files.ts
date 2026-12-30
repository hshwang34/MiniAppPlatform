import { rename, writeFile } from 'node:fs/promises';

/**
 * Replaces a file as a whole, so a crash leaves the old or the new one and never half of one. One caller at a time for
 * each file, because the new one is written beside it under a fixed name.
 */
export async function replaceFile(
  path: string,
  data: string | Uint8Array,
  options: { mode?: number } = {},
): Promise<void> {
  await writeFile(`${path}.new`, data, options);
  await rename(`${path}.new`, path);
}
