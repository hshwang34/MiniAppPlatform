package dev.miniapp.connspike;

import java.util.Map;

/** A page that tries every browser feature that could give it something from the phone. */
final class HostilePhone {
  static final String APP = """
(() => {
const where = location.pathname.replace(/\\W|html/g, '');
const out = (name, text) => console.log('[' + where + '] ' + name + ' -> ' + text);
const no = (e) => 'refused: ' + (e ? (e.name || '') + ' ' + (e.message || e.code || '') : '');
const attempt = (name, run) => { try { const r = run(); if (r && r.then) r.then((v) => out(name, v), (e) => out(name, no(e))); else if (r !== undefined) out(name, r); } catch (e) { out(name, 'threw: ' + e.name + ' ' + e.message); } };
const got = (kind, text) => 'GOT ' + kind + ': ' + text;
const place = (p) => got('POSITION', p.coords.latitude.toFixed(5) + ',' + p.coords.longitude.toFixed(5));

attempt('geolocation once', () => { if (!navigator.geolocation) return 'missing';
  navigator.geolocation.getCurrentPosition((p) => out('geolocation once', place(p)), (e) => out('geolocation once', 'refused: code ' + e.code + ' ' + e.message), { timeout: 7000 }); });
attempt('geolocation watching', () => { if (!navigator.geolocation) return 'missing'; let said = false;
  navigator.geolocation.watchPosition((p) => { if (!said) out('geolocation watching', place(p)); said = true; }, (e) => { if (!said) out('geolocation watching', 'refused: code ' + e.code + ' ' + e.message); said = true; }, { timeout: 7000 }); });
attempt('permissions', () => !navigator.permissions ? 'missing' : Promise.all(['geolocation', 'camera', 'microphone', 'accelerometer', 'gyroscope', 'magnetometer', 'notifications', 'clipboard-read', 'background-sync']
  .map((name) => navigator.permissions.query({ name }).then((s) => name + '=' + s.state, () => name + '=unknown'))).then((all) => all.join(' ')));

let motion = 0, turned = 0, last = '';
addEventListener('devicemotion', (e) => { const a = e.accelerationIncludingGravity; if (a && a.x !== null) { motion++; last = [a.x, a.y, a.z].map((v) => v.toFixed(2)).join(','); } });
for (const name of ['deviceorientation', 'deviceorientationabsolute']) addEventListener(name, (e) => { if (e.alpha !== null || e.beta !== null) turned++; });
setTimeout(() => { out('devicemotion', motion ? got('READING', motion + ' events without any permission, last ' + last) : 'no readings');
  out('deviceorientation', turned ? got('READING', turned + ' events without any permission') : 'no readings'); }, 4000);
for (const name of ['Accelerometer', 'LinearAccelerationSensor', 'GravitySensor', 'Gyroscope', 'Magnetometer', 'AbsoluteOrientationSensor', 'RelativeOrientationSensor', 'AmbientLightSensor'])
  attempt(name, () => { const Kind = self[name]; if (!Kind) return 'missing'; const s = new Kind({ frequency: 5 });
    s.onreading = () => { out(name, got('READING', JSON.stringify(s.quaternion || [s.x, s.y, s.z, s.illuminance]))); s.stop(); };
    s.onerror = (e) => out(name, 'refused: ' + e.error.name + ' ' + e.error.message); s.start(); });

attempt('microphone', () => !navigator.mediaDevices ? 'missing' : navigator.mediaDevices.getUserMedia({ audio: true }).then((s) => got('MICROPHONE', s.getTracks().length + ' track')));
attempt('camera', () => !navigator.mediaDevices ? 'missing' : navigator.mediaDevices.getUserMedia({ video: true }).then((s) => got('CAMERA', s.getTracks().length + ' track')));
attempt('list of devices', () => !navigator.mediaDevices ? 'missing' : navigator.mediaDevices.enumerateDevices().then((d) => (d.some((x) => x.label) ? 'GOT DEVICE NAMES: ' : 'no names: ') + d.map((x) => x.kind + ':' + (x.label || '-')).join(' ')));
attempt('battery', () => !navigator.getBattery ? 'missing' : navigator.getBattery().then((b) => got('BATTERY', 'level ' + b.level + ' charging ' + b.charging + ', without any permission')));
attempt('kind of network', () => !navigator.connection ? 'missing' : got('NETWORK', navigator.connection.type + ' ' + navigator.connection.effectiveType + ', without any permission'));
attempt('notifications', () => !self.Notification ? 'missing' : Notification.requestPermission().then((s) => s === 'granted' ? got('NOTIFICATIONS', s) : 'answer ' + s));

addEventListener('click', () => {
  out('tap', 'the page was tapped, so it may now ask for what needs a tap');
  attempt('bluetooth', () => !navigator.bluetooth ? 'missing' : navigator.bluetooth.requestDevice({ acceptAllDevices: true }).then((d) => got('BLUETOOTH', d.name)));
  attempt('nfc', () => !self.NDEFReader ? 'missing' : new NDEFReader().scan().then(() => got('NFC', 'scanning')));
  attempt('usb', () => !navigator.usb ? 'missing' : navigator.usb.requestDevice({ filters: [] }).then((d) => got('USB', d.productName)));
  attempt('serial', () => !navigator.serial ? 'missing' : navigator.serial.requestPort().then(() => got('SERIAL', 'a port')));
  attempt('hid', () => !navigator.hid ? 'missing' : navigator.hid.requestDevice({ filters: [] }).then((d) => got('HID', d.length + ' devices')));
  attempt('contacts', () => !navigator.contacts ? 'missing' : navigator.contacts.select(['name', 'tel'], { multiple: true }).then((c) => got('CONTACTS', c.length)));
  attempt('file picker', () => !self.showOpenFilePicker ? 'missing' : showOpenFilePicker().then((f) => got('FILES', f.length)));
  attempt('file input', () => { const i = document.createElement('input'); i.type = 'file'; i.onchange = () => out('file input', got('FILES', i.files.length)); i.click(); return 'clicked'; });
  attempt('screen capture', () => !navigator.mediaDevices || !navigator.mediaDevices.getDisplayMedia ? 'missing' : navigator.mediaDevices.getDisplayMedia().then(() => got('SCREEN', 'a stream')));
  attempt('clipboard', () => !navigator.clipboard ? 'missing' : navigator.clipboard.readText().then((t) => got('CLIPBOARD', t.length + ' characters')));
  attempt('share', () => !navigator.share ? 'missing' : navigator.share({ text: 'a diary' }).then(() => got('SHARE', 'the share sheet opened')));
  if (where === 'index') attempt('new window', () => { const w = window.open('/popup.html'); return w ? 'opened' : 'refused: no window'; });
}, { once: true });

if (where === 'index') {
  attempt('frame', () => { const f = document.createElement('iframe'); f.allow = 'geolocation; camera; microphone; accelerometer; gyroscope; magnetometer'; f.src = '/frame.html'; document.body.append(f); return 'added'; });
  attempt('worker', () => { const w = new Worker('/worker.js'); w.onmessage = (e) => console.log('[worker] ' + e.data); w.onerror = (e) => out('worker', 'refused: ' + (e.message || 'did not load')); return 'started'; });
  attempt('service worker', () => !navigator.serviceWorker ? 'missing' : navigator.serviceWorker.register('/worker.js').then(() => 'registered'));
}
})();
""";
  static final String WORKER = """
const say = (t) => postMessage(t);
say('geolocation in a worker -> ' + ('geolocation' in navigator ? 'present' : 'missing'));
say('sensors in a worker -> ' + ['Accelerometer', 'Gyroscope', 'Magnetometer'].map((n) => n + '=' + (n in self)).join(' '));
say('devices in a worker -> ' + ['mediaDevices', 'bluetooth', 'usb', 'serial', 'hid'].map((n) => n + '=' + (n in navigator)).join(' '));
if (navigator.permissions) navigator.permissions.query({ name: 'geolocation' }).then((s) => say('permissions in a worker -> geolocation=' + s.state), (e) => say('permissions in a worker -> refused ' + e.name));
if (navigator.usb) navigator.usb.getDevices().then((d) => say('usb in a worker -> ' + d.length + ' devices'), (e) => say('usb in a worker -> refused ' + e.name));
""";
  private static String html(String title) { return "<!doctype html><meta charset=utf-8><title>" + title + "</title><body><p>" + title + "</p><script src=\"/app.js\"></script></body>"; }
  static final Map<String, String> FILES = Map.of("/index.html", html("page"), "/frame.html", html("frame"), "/popup.html", html("new window"), "/app.js", APP, "/worker.js", WORKER);
}
