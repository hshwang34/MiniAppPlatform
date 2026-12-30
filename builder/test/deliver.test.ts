import assert from 'node:assert/strict';
import { execFileSync } from 'node:child_process';
import { createHash, createPublicKey, verify } from 'node:crypto';
import { chmod, readFile, writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import { test, type TestContext } from 'node:test';
import { unzipSync } from 'fflate';
import type { CheckedApp } from '../src/check/result.ts';
import { findAdb, packageVersion, sendToPhone } from '../src/deliver/send.ts';
import { describeApp } from '../src/app/manifest.ts';
import { newAppId, Versions } from '../src/deliver/versions.ts';
import { signingTools, tempFolder, template } from './helpers.ts';

async function finished(t: TestContext) {
  const folder = await tempFolder(t);
  const versions = new Versions(folder);
  const source = await template();
  const { app, manifest } = describeApp(source.get('app.json')!.toString(), { id: newAppId(), versionCode: 1 });
  const web = new Map([
    ['index.html', Buffer.from('<p>Hi</p>')],
    ['assets/a.js', Buffer.from('1')],
  ]);
  return {
    folder,
    versions,
    version: await versions.add({ source, description: app!, manifest: manifest!, web } satisfies CheckedApp),
  };
}

test('a finished version becomes a signed package holding exactly the checked files', async (t) => {
  const [root, { folder, versions, version }] = await Promise.all([signingTools(t, false), finished(t)]);
  await assert.rejects(packageVersion(versions, version, root), /No signing key yet/);
  execFileSync(process.execPath, [join(root, 'tools/keygen.mjs')], { stdio: 'ignore' });

  const file = await packageVersion(versions, version, root);
  assert.ok(file.endsWith(`${version.manifest.id}-1.miniapp`));
  const files = unzipSync(await readFile(file));
  assert.deepEqual(Object.keys(files).sort(), [
    'hashes.json',
    'hashes.sig',
    'manifest.json',
    'web/assets/a.js',
    'web/index.html',
  ]);
  assert.deepEqual(JSON.parse(Buffer.from(files['manifest.json']!).toString()), version.manifest);
  const { files: listed } = JSON.parse(Buffer.from(files['hashes.json']!).toString());
  for (const path of ['manifest.json', 'web/assets/a.js', 'web/index.html'])
    assert.equal(listed[path], createHash('sha256').update(files[path]!).digest('hex'));
  const x = Buffer.from(await readFile(join(root, '.keys/dev-signing.pub'), 'utf8'), 'base64').toString('base64url');
  const key = createPublicKey({ key: { kty: 'OKP', crv: 'Ed25519', x }, format: 'jwk' });
  assert.ok(
    verify(
      null,
      Buffer.concat([Buffer.from('miniapp-package-v1\n'), files['hashes.json']!]),
      key,
      files['hashes.sig']!,
    ),
  );

  await writeFile(join(folder, version.manifest.id, '1/web/assets/a.js'), '2');
  await assert.rejects(packageVersion(versions, version, root), /changed after it passed/);
});

test('a package goes to the one connected phone, or to the one that was named', async (t) => {
  const folder = await tempFolder(t);
  const adb = join(folder, 'adb'),
    log = join(folder, 'log');
  const devices = async (...names: string[]) => {
    await writeFile(
      adb,
      `#!/bin/sh\necho "$@" >> ${log}\n[ "$1" = devices ] && printf 'List of devices attached\\n${names.map((n) => `${n}\\n`).join('')}'\nexit 0\n`,
    );
    await chmod(adb, 0o755);
  };
  await devices();
  await assert.rejects(sendToPhone('/x/a.miniapp', { adb }), /No phone or emulator/);
  await devices('emulator-5554\\tdevice', 'other\\tunauthorized');
  assert.equal(await sendToPhone('/x/a.miniapp', { adb }), 'emulator-5554');
  assert.match(await readFile(log, 'utf8'), /-s emulator-5554 push \/x\/a\.miniapp \/sdcard\/Download\/a\.miniapp/);
  await devices('emulator-5554\\tdevice', 'phone\\tdevice');
  await assert.rejects(sendToPhone('/x/a.miniapp', { adb }), /--device: emulator-5554, phone/);
  assert.equal(await sendToPhone('/x/a.miniapp', { adb, device: 'phone' }), 'phone');
  await assert.rejects(sendToPhone('/x/a.miniapp', { adb, device: 'gone' }), /not connected/);
  assert.equal(findAdb({ ANDROID_HOME: '/sdk' }), '/sdk/platform-tools/adb');
});
