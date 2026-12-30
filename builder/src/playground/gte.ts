import { createHash } from 'node:crypto';
import { existsSync } from 'node:fs';
import { mkdir, rename, writeFile } from 'node:fs/promises';
import { dirname, join } from 'node:path';
import type { Embedder } from './playground.ts';

/**
 * gte-small, the embedding model that Supabase offers inside its own functions, run on this computer. So cards made
 * here can later be compared with wishes on the server. MIT licensed.
 */
const MODELS = join(import.meta.dirname, '../../.models');
const MODEL = 'Supabase/gte-small';
/** One exact version of the files, so that a card always gets the same numbers. */
const FROM = `https://huggingface.co/${MODEL}/resolve/93b36ff09519291b77d6000d2e86bd8565378086`;
const FILES: Record<string, string> = {
  'config.json': '00273cdfb3e05c7304d180270bdef8adae45023e7bdfc396338bdd815943dc59',
  'tokenizer.json': 'da0e79933b9ed51798a3ae27893d3c5fa4a201126cef75586296df9b4d2c62a0',
  'tokenizer_config.json': '73687f47b47aedc8bfa8712f7e6616450058f1f1bb3d5e5861f8a92964d6467a',
  'special_tokens_map.json': 'b6d346be366a7d1d48332dbc9fdf3bf8960b5d879522b7799ddba59e76237ee3',
  'onnx/model.onnx': '398a29991324e0b383afa13375d681ced3079c83e097fb1ebd9290d7498523b3',
};
/**
 * How close two apps must be to count as alike with this model. In the test it kept all 20 right apps and dropped 12 of 20
 * lookalikes and 19 of 20 that had nothing to do with it. The designer judges the rest, so it leans towards showing.
 */
export const GTE_LEAST = 0.86;

export const hasGte = () => Object.keys(FILES).every((file) => existsSync(join(MODELS, MODEL, file)));

/** Gets the 133 MB of the model once. A file that isn't exactly the expected one is refused. */
export async function downloadGte(): Promise<void> {
  for (const [file, sha256] of Object.entries(FILES)) {
    const path = join(MODELS, MODEL, file);
    if (existsSync(path)) continue;
    const answer = await fetch(`${FROM}/${file}`);
    if (!answer.ok) throw new Error(`Could not get ${file}: ${answer.status}`);
    const bytes = Buffer.from(await answer.arrayBuffer());
    if (createHash('sha256').update(bytes).digest('hex') !== sha256)
      throw new Error(`${file} is not the expected file.`);
    await mkdir(dirname(path), { recursive: true });
    await writeFile(`${path}.part`, bytes);
    await rename(`${path}.part`, path);
  }
}

export async function gteSmall(): Promise<Embedder> {
  if (!hasGte())
    throw new Error('The embedding model is not on this computer yet. Get it with: npm run playground -- model');
  const { env, pipeline } = await import('@huggingface/transformers');
  Object.assign(env, { allowRemoteModels: false, localModelPath: MODELS });
  const run = await pipeline('feature-extraction', MODEL, { dtype: 'fp32', device: 'cpu' });
  return {
    id: 'gte-small',
    embed: async (texts) => {
      const all: number[][] = [];
      // One at a time, as on the server. In one lot, padding changes the numbers a little.
      for (const text of texts)
        all.push(((await run(text, { pooling: 'mean', normalize: true })).tolist() as number[][])[0]!);
      return all;
    },
  };
}
