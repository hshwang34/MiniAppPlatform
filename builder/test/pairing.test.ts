import assert from 'node:assert/strict';
import { X509Certificate } from 'node:crypto';
import { readFileSync } from 'node:fs';
import { readdir, stat, writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import { test } from 'node:test';
import {
  fingerprint,
  loadPairing,
  newPairing,
  prove,
  readCode,
  savePairing,
  showCode,
} from '../src/service/pairing.ts';
import { tempFolder } from './helpers.ts';

const vectors = JSON.parse(readFileSync(join(import.meta.dirname, '../contract/studio-api/pairing.json'), 'utf8')) as {
  codes: {
    accepted: { name: string; typed: string; token: string }[];
    refused: { name: string; typed: string; problem: string }[];
  };
  certificates: Record<string, { der: string; fingerprint: string }>;
  hello: { name: string; token: string; nonce: string; certificate: string; proof: string; accept: boolean }[];
};

test('codes, fingerprints and proofs match the vectors in the contract', () => {
  for (const { name, typed, token } of vectors.codes.accepted) assert.deepEqual(readCode(typed), { token }, name);
  for (const { name, typed, problem } of vectors.codes.refused) assert.deepEqual(readCode(typed), { problem }, name);
  for (const { der, fingerprint: expected } of Object.values(vectors.certificates))
    assert.equal(fingerprint(Buffer.from(der, 'base64')), expected);
  for (const { name, token, nonce, certificate, proof, accept } of vectors.hello) {
    assert.equal(
      prove(token, nonce, Buffer.from(vectors.certificates[certificate]!.der, 'base64')) === proof,
      accept,
      name,
    );
  }
});

test('every single wrong character and every swap of two is noticed', async () => {
  const { token } = await newPairing();
  const letters = '0123456789ABCDEFGHJKMNPQRSTVWXYZ';
  assert.deepEqual(readCode(showCode(token).toLowerCase()), { token });
  for (let i = 0; i < token.length; i++) {
    for (const letter of letters)
      if (letter !== token[i])
        assert.deepEqual(readCode(token.slice(0, i) + letter + token.slice(i + 1)), { problem: 'check' });
    for (let j = i + 1; j < token.length; j++) {
      if (token[i] === token[j]) continue;
      const swapped = [...token];
      [swapped[i], swapped[j]] = [swapped[j]!, swapped[i]!];
      assert.deepEqual(readCode(swapped.join('')), { problem: 'check' });
    }
  }
});

test('a pairing is new each time, long-lived, and only its owner can read it', async (t) => {
  const path = join(await tempFolder(t), 'pairing.json');
  assert.equal(await loadPairing(path), undefined);
  const [one, two] = [await newPairing(), await newPairing()];
  assert.ok(one.token !== two.token && one.key !== two.key);
  const certificate = new X509Certificate(one.certificate);
  assert.equal(certificate.publicKey.asymmetricKeyDetails!.namedCurve, 'prime256v1');
  assert.ok(certificate.checkIP('127.0.0.1') && certificate.checkHost('localhost') && !certificate.ca);
  assert.ok(certificate.validToDate.getTime() > Date.now() + 25 * 365 * 86_400_000);
  await savePairing(path, one);
  await savePairing(path, two);
  assert.deepEqual(await loadPairing(path), two);
  assert.equal((await stat(path)).mode & 0o777, 0o600);
  assert.deepEqual(await readdir(join(path, '..')), ['pairing.json']);
  for (const broken of ['{', JSON.stringify({ ...one, key: two.key }), JSON.stringify({ ...one, token: 'x' })]) {
    await writeFile(path, broken);
    await assert.rejects(
      loadPairing(path),
      (error: Error) => /damaged/.test(error.message) && !error.message.includes(one.token),
    );
  }
});
