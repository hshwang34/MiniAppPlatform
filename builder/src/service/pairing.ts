import 'reflect-metadata'; // @peculiar/x509 needs this first.
import { createHash, createHmac, createPrivateKey, randomBytes, webcrypto, X509Certificate } from 'node:crypto';
import { unwatchFile, watchFile } from 'node:fs';
import { readFile, rename, rm, writeFile } from 'node:fs/promises';
import { connect } from 'node:tls';
import {
  BasicConstraintsExtension,
  PemConverter,
  SubjectAlternativeNameExtension,
  X509CertificateGenerator,
} from '@peculiar/x509';

// The rules are in contract/studio-api/README.md, with test vectors in pairing.json.
const LETTERS = '0123456789ABCDEFGHJKMNPQRSTVWXYZ';
const LENGTH = 27;

/** What a phone is paired with: the code it was given, and the certificate that goes with it. */
export interface Pairing {
  token: string;
  /** Both are PEM. */
  key: string;
  certificate: string;
}

/** The last character makes this 0. Doubling and XOR are arithmetic in the field of 32 elements. */
const remainder = (text: string) =>
  [...text].reduce((sum, letter) => {
    const twice = sum * 2;
    return (twice >= 32 ? twice ^ 37 : twice) ^ LETTERS.indexOf(letter);
  }, 0);

function newToken(): string {
  const random = [...randomBytes(LENGTH - 1)].map((byte) => LETTERS[byte & 31]).join('');
  return random + LETTERS[remainder(`${random}0`)];
}

/** The code as it is shown to the person. */
export const showCode = (token: string) => token.match(/.{3}/g)!.join(' ');

/** Turns what a person typed into the token, or says what is wrong with it. */
export function readCode(typed: string): { token: string } | { problem: 'character' | 'length' | 'check' } {
  const token = typed
    .replace(/[ \t\r\n\u00a0\u002d\u2010-\u2015\u2212]/g, '')
    .replace(/[a-z]/g, (letter) => letter.toUpperCase())
    .replace(/O/g, '0')
    .replace(/[IL]/g, '1');
  if ([...token].some((letter) => !LETTERS.includes(letter))) return { problem: 'character' };
  if (token.length !== LENGTH) return { problem: 'length' };
  return remainder(token) ? { problem: 'check' } : { token };
}

/** Of a certificate in DER. */
export const fingerprint = (certificate: Uint8Array) => createHash('sha256').update(certificate).digest('base64url');

/** Shows that whoever answers knows the token and owns the certificate of the connection. */
export const prove = (token: string, nonce: string, certificate: Uint8Array) =>
  createHmac('sha256', token)
    .update(`miniapp-builder:hello:v1:${nonce}:${fingerprint(certificate)}`)
    .digest('base64url');

export async function newPairing(): Promise<Pairing> {
  const algorithm = { name: 'ECDSA', namedCurve: 'P-256', hash: 'SHA-256' };
  const keys = await webcrypto.subtle.generateKey(algorithm, true, ['sign', 'verify']);
  const now = new Date();
  const certificate = await X509CertificateGenerator.createSelfSigned({
    name: 'CN=miniapp-builder',
    keys: keys as CryptoKeyPair,
    signingAlgorithm: algorithm,
    // A phone's clock can be behind. The phone goes by the fingerprint, so a long life costs nothing.
    notBefore: new Date(now.getTime() - 86_400_000),
    notAfter: new Date(Date.UTC(now.getUTCFullYear() + 30, 0)),
    extensions: [
      new BasicConstraintsExtension(false, undefined, true),
      new SubjectAlternativeNameExtension([
        { type: 'ip', value: '127.0.0.1' },
        { type: 'dns', value: 'localhost' },
      ]),
    ],
  });
  const key = await webcrypto.subtle.exportKey('pkcs8', keys.privateKey);
  return { token: newToken(), key: PemConverter.encode(key, 'PRIVATE KEY'), certificate: certificate.toString('pem') };
}

/** Replaces the file as a whole. Only its owner may read it, because it holds the code and the private key. */
export async function savePairing(path: string, pairing: Pairing) {
  const draft = `${path}.${randomBytes(6).toString('hex')}`;
  try {
    await writeFile(draft, JSON.stringify(pairing), { mode: 0o600, flag: 'wx' });
    await rename(draft, path);
  } catch (error) {
    await rm(draft, { force: true });
    throw error;
  }
}

/** Undefined when there is no pairing yet. */
export async function loadPairing(path: string): Promise<Pairing | undefined> {
  const text = await readFile(path, 'utf8').catch((error: NodeJS.ErrnoException) => {
    if (error.code === 'ENOENT') return undefined;
    throw error;
  });
  if (text === undefined) return undefined;
  try {
    const { token, key, certificate } = JSON.parse(text) as Pairing;
    const code = readCode(token);
    if (
      !('token' in code) ||
      code.token !== token ||
      !new X509Certificate(certificate).checkPrivateKey(createPrivateKey(key))
    )
      throw new Error();
    return { token, key, certificate };
  } catch {
    // The cause could quote the file, so it is left out.
    throw new Error('The saved pairing is damaged. Make a new code: npm run app -- new-code');
  }
}

/** Calls `changed` after another program saved a new pairing. Returns a function that stops this. */
export function followPairing(
  path: string,
  changed: (pairing: Pairing) => void,
  failed: (error: unknown) => void,
  intervalMs = 500,
) {
  const look = () => void loadPairing(path).then((pairing) => pairing && changed(pairing), failed);
  watchFile(path, { interval: intervalMs, persistent: false }, look);
  return () => unwatchFile(path, look);
}

/** Whether the program on this port has the pairing's certificate and its key. Sends nothing. */
export const answersAs = (port: number, { certificate }: Pairing) =>
  new Promise<boolean>((done) => {
    const socket = connect({ host: '127.0.0.1', port, ca: certificate, minVersion: 'TLSv1.3', timeout: 2_000 });
    const end = (answer: boolean) => {
      socket.destroy();
      done(answer);
    };
    socket
      .on('secureConnect', () => end(true))
      .on('error', () => end(false))
      .on('timeout', () => end(false));
  });
