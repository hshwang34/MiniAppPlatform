// Packs and signs a mini-app: node tools/package.mjs <app folder>
// The folder holds manifest.json and its built web files, in dist/ or web/.
import { createHash, createPrivateKey, sign } from 'node:crypto';
import { existsSync, mkdirSync, readFileSync, readdirSync, writeFileSync } from 'node:fs';
import { dirname, join, relative, resolve, sep } from 'node:path';
import Ajv from 'ajv/dist/2020.js';
import { zipSync } from 'fflate';

const root = resolve(import.meta.dirname, '..');

function fail(message) {
  console.error(message);
  process.exit(1);
}

const [appFolder] = process.argv.slice(2);
if (!appFolder) fail('Usage: node tools/package.mjs <app folder>');

const keyPath = join(root, '.keys/dev-signing.key');
if (!existsSync(keyPath)) fail('No signing key yet. Run: node tools/keygen.mjs');

const manifestBytes = readFileSync(join(appFolder, 'manifest.json'));
const manifest = JSON.parse(manifestBytes);
const schema = JSON.parse(readFileSync(join(root, 'schema/manifest.schema.json')));
const validate = new Ajv({ allErrors: true, strict: false }).compile(schema);
if (!validate(manifest)) {
  fail('manifest.json is not valid:\n' + validate.errors.map((e) => `  ${e.instancePath} ${e.message}`).join('\n'));
}

const web = ['dist', 'web'].map((name) => join(appFolder, name)).find((path) => existsSync(path));
if (!web) fail(`No web files in ${appFolder}. Build the app first.`);

const files = { 'manifest.json': manifestBytes };
for (const entry of readdirSync(web, { recursive: true, withFileTypes: true })) {
  if (!entry.isFile()) continue;
  const path = join(entry.parentPath, entry.name);
  files['web/' + relative(web, path).split(sep).join('/')] = readFileSync(path);
}
if (!files['web/index.html']) fail('The web files have no index.html.');

const hashes = Object.fromEntries(
  Object.keys(files)
    .sort()
    .map((path) => [path, createHash('sha256').update(files[path]).digest('hex')]),
);
const hashList = Buffer.from(JSON.stringify({ files: hashes }, null, 2));
// The prefix must match PackageReader.SIGNING_CONTEXT.
const signed = Buffer.concat([Buffer.from('miniapp-package-v1\n'), hashList]);
const signature = sign(null, signed, createPrivateKey(readFileSync(keyPath)));

const output = join(root, 'build/packages', `${manifest.id}-${manifest.versionCode}.miniapp`);
mkdirSync(dirname(output), { recursive: true });
writeFileSync(
  output,
  zipSync({ ...files, 'hashes.json': hashList, 'hashes.sig': signature }, { mtime: new Date('2000-01-01T00:00:00') }),
);
console.log(relative(process.cwd(), output));
