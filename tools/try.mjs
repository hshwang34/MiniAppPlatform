// Gets everything ready to try: a phone or emulator, MiniApps, and the builder on this computer.
//   node tools/try.mjs                         with prepared answers, for free
//   node tools/try.mjs --ai anthropic/claude-opus-5-6 --most 5     with real AI, which costs money
//   add --trace                                with real AI: keeps every step of the agents, with what you write
//   add --place 48.86,2.35                     where the emulator thinks it is
import { spawn, spawnSync } from 'node:child_process';
import { existsSync } from 'node:fs';
import { join, resolve } from 'node:path';
import { parseArgs } from 'node:util';

const root = resolve(import.meta.dirname, '..');
if (spawnSync(process.execPath, [join(root, 'builder/node-version.mjs')], { stdio: 'inherit' }).status !== 0)
  process.exit(1);

const { values } = parseArgs({
  options: {
    ai: { type: 'string' },
    most: { type: 'string' },
    'env-file': { type: 'string', default: join(root, 'builder/.env') },
    avd: { type: 'string' },
    sound: { type: 'boolean', default: false },
    place: { type: 'string' },
    trace: { type: 'boolean', default: false },
  },
});
const stop = (message) => {
  console.error(`\n${message}`);
  process.exit(1);
};
if (values.most !== undefined && !values.ai) stop('--most is the most one app may cost, so it needs --ai.');
if (values.trace && !values.ai) stop('--trace keeps what real AI does, so it needs --ai.');
const [latitude, longitude] = (values.place ?? '52.52,13.41').split(',').map(Number);
if (!(Math.abs(latitude) <= 90 && Math.abs(longitude) <= 180))
  stop('--place needs a latitude and a longitude, for example 48.86,2.35.');

const sdk = process.env.ANDROID_HOME;
if (!sdk || !existsSync(join(sdk, 'platform-tools/adb')))
  stop('Set ANDROID_HOME to an Android SDK with platform-tools.');
if (!process.env.JAVA_HOME || !existsSync(join(process.env.JAVA_HOME, 'bin/java'))) stop('Set JAVA_HOME to JDK 21.');
if (!existsSync(join(root, '.keys/dev-signing.key')))
  stop('Make your signing key first: npm ci --prefix tools && node tools/keygen.mjs');
if (!existsSync(join(root, 'builder/node_modules'))) stop('Prepare the builder first: npm run setup --prefix builder');
const envFile = resolve(values['env-file']);
if (values.ai && !existsSync(envFile))
  stop(
    'Real AI needs a key in builder/.env, or in the file you name with --env-file. Without --ai, prepared answers are free.',
  );

const adbPath = join(sdk, 'platform-tools/adb');
const read = (program, args) => {
  const done = spawnSync(program, args, { encoding: 'utf8' });
  return done.status === 0 ? done.stdout.trim() : undefined;
};
const phones = () =>
  (read(adbPath, ['devices']) ?? '')
    .split('\n')
    .slice(1)
    .filter((line) => line.endsWith('\tdevice'))
    .map((line) => line.split('\t')[0]);

/** Runs a step with its output on screen, and stops everything if it fails. */
function step(title, program, args, hint = '') {
  console.log(`\n${title}`);
  if (spawnSync(program, args, { cwd: root, stdio: 'inherit' }).status !== 0)
    stop(`This step failed: ${title}. ${hint}`);
}

let [phone, ...more] = phones();
if (more.length) stop('More than one phone or emulator is connected. Leave only the one you want to use.');
if (!phone) {
  const emulator = join(sdk, 'emulator/emulator');
  const avd =
    values.avd ??
    read(emulator, ['-list-avds'])
      ?.split('\n')
      .find((name) => /^[\w.-]+$/.test(name));
  if (!avd) stop('Connect a phone with USB debugging, or make an emulator in Android Studio first.');
  console.log(`\nStarting the emulator ${avd}`);
  // It stays open when this ends, like a phone that stays on.
  // Without -no-snapshot-load it may go back to an older saved state, and apps made since then would be gone.
  spawn(emulator, ['-avd', avd, '-no-snapshot-load', '-no-boot-anim', ...(values.sound ? [] : ['-no-audio'])], {
    detached: true,
    stdio: 'ignore',
  }).unref();
  for (const until = Date.now() + 240_000; ; ) {
    [phone] = phones();
    if (phone && read(adbPath, ['-s', phone, 'shell', 'getprop', 'sys.boot_completed']) === '1') break;
    if (Date.now() > until) stop('The emulator did not start within four minutes.');
    await new Promise((done) => setTimeout(done, 2000));
  }
}
const adb = (...args) => ['-s', phone, ...args];

step('Building MiniApps', join(root, 'gradlew'), ['-q', '--console=plain', ':app:assembleDebug']);
// An update keeps all data.
step(
  'Installing MiniApps',
  adbPath,
  adb('install', '-r', join(root, 'app/build/outputs/apk/debug/app-debug.apk')),
  'If Android says the signatures differ, this phone has a copy from another computer. Removing that copy also deletes its mini-apps.',
);
// Until 2026-12-25 Studio and the assistant were an app of their own. Its chats don't move over, so only the person removes it.
if (read(adbPath, adb('shell', 'pm', 'path', 'dev.miniapp.companion'))) {
  console.log(
    '\nThe old app "MiniApps Assistant" is still on this phone, and nothing uses it any more. Removing it deletes its unfinished Studio chats and its pairing. Your mini-apps stay.',
  );
  console.log(`  adb -s ${phone} uninstall dev.miniapp.companion`);
}
step('Connecting the phone to this computer', adbPath, adb('reverse', 'tcp:8737', 'tcp:8737'));
// An emulator has no Wi-Fi or phone masts around it, so it never finds the approximate position that MiniApps asks for.
// It gets a made-up one, through Android's own test position. A real phone is left alone.
let placing;
if (phone.startsWith('emulator-')) {
  const shell = (command) => read(adbPath, adb('shell', command));
  const place = () =>
    shell(
      `cmd location providers set-test-provider-location fused --location ${latitude},${longitude} --accuracy 1500`,
    );
  shell('appops set com.android.shell android:mock_location allow');
  shell('cmd location providers add-test-provider fused');
  shell('cmd location providers set-test-provider-enabled fused true');
  if (place() === undefined)
    console.log('\nThe emulator took no test position. Apps that use your location will say that there is none yet.');
  else {
    console.log(`\nThe emulator thinks it is at ${latitude}, ${longitude}. Choose another place with --place.`);
    // Android forgets a position that is too old.
    placing = setInterval(place, 5 * 60_000);
  }
} else if (values.place) console.log('\n--place is only for an emulator. This phone uses its own location.');
step('Opening MiniApps', adbPath, adb('shell', 'am', 'start', '-W', '-n', 'dev.miniapp.platform/.MainActivity'));

console.log('\nStarting the builder. Tap + in MiniApps, choose your computer, and type the pairing code from below.\n');
const service = values.ai
  ? [
      `--env-file=${envFile}`,
      'src/serve.ts',
      '--agent',
      'pi',
      '--model',
      values.ai,
      ...(values.most ? ['--most', values.most] : []),
      ...(values.trace ? ['--trace'] : []),
    ]
  : ['src/serve.ts'];
const builder = spawn(process.execPath, service, { cwd: join(root, 'builder'), stdio: 'inherit' });
// The builder gets Control-C too and closes by itself. This only waits for it.
for (const signal of ['SIGINT', 'SIGTERM'])
  process.on(signal, () => {
    if (signal === 'SIGTERM') builder.kill(signal);
  });
builder.on('exit', (code) => {
  clearInterval(placing);
  process.exit(code ?? 0);
});
