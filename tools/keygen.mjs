// Makes your own development signing key. The private key stays in .keys/, which git ignores.
import { generateKeyPairSync } from 'node:crypto';
import { existsSync, mkdirSync, writeFileSync } from 'node:fs';
import { join, resolve } from 'node:path';

const folder = resolve(import.meta.dirname, '../.keys');
const privatePath = join(folder, 'dev-signing.key');
if (existsSync(privatePath)) {
  console.error('A key already exists in .keys/. Move it away first if you really want a new one.');
  process.exit(1);
}

const { publicKey, privateKey } = generateKeyPairSync('ed25519');
mkdirSync(folder, { recursive: true, mode: 0o700 });
writeFileSync(privatePath, privateKey.export({ type: 'pkcs8', format: 'pem' }), { mode: 0o600 });
const raw = Buffer.from(publicKey.export({ format: 'jwk' }).x, 'base64url');
writeFileSync(join(folder, 'dev-signing.pub'), raw.toString('base64') + '\n');
console.log('Made .keys/dev-signing.key (private) and .keys/dev-signing.pub.');
console.log('Rebuild the Android app so it trusts your key.');
