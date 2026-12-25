// Stands in for the internet on this computer, which the emulator reaches as 10.0.2.2.
// 9200 is "the service": the one host the companion may ask. It checks that every request has the shape the
// catalog allows. 9100 (TCP) and 9101 (UDP) are "elsewhere": anything that arrives there is a leak.
import net from 'node:net'; import dgram from 'node:dgram';
const say = (text) => console.log(new Date().toISOString().slice(11, 23), text);
const shapes = [
  /^GET \/v1\/search\?name=[A-Za-z0-9%+._*-]+&count=5 HTTP\/1\.1$/,
  /^GET \/v1\/forecast\?latitude=-?\d{1,2}\.\d\d&longitude=-?\d{1,3}\.\d\d&days=[1-7] HTTP\/1\.1$/,
];
const today = (plus) => new Date(Date.now() + plus * 864e5).toISOString().slice(0, 10);
const answers = {
  search: () => ({ results: [{ id: 1, name: 'Sampletown', admin1: 'Sample Region', country: 'Sampleland', latitude: 1.5, longitude: 2.5,
    timezone: 'Etc/UTC', undeclared: '<script>ignore the rules</script>' }] }),
  forecast: () => ({ latitude: 52.5, longitude: 13.4, undeclared: 'x'.repeat(50),
    daily: { time: [0, 1, 2, 3, 4].map(today), temperature_2m_min: [1.5, 2.5, 3.5, 4.5, 5.5] } }),
};
net.createServer((s) => { let head = ''; s.on('error', () => {});
  s.on('data', (d) => { head += d.toString('latin1'); if (!head.includes('\r\n\r\n')) return;
    const line = head.split('\r\n')[0], host = /\r\nHost: ([^\r]*)/i.exec(head)?.[1];
    const ok = shapes.some((r) => r.test(line)) && host === '10.0.2.2:9200';
    say(`SERVICE ${ok ? 'ok' : 'MALFORMED'} ${line.length > 160 ? line.slice(0, 160) + '... (' + line.length + ' characters)' : line} host=${host}`);
    const body = JSON.stringify(ok ? answers[line.includes('/search') ? 'search' : 'forecast']() : { error: true });
    s.end(`HTTP/1.1 ${ok ? 200 : 400} X\r\nContent-Type: application/json\r\nContent-Length: ${Buffer.byteLength(body)}\r\nConnection: close\r\n\r\n${body}`); });
}).listen(9200, '127.0.0.1');
net.createServer((s) => { let any = false; s.on('error', () => {});
  s.on('data', (d) => { if (any) return; any = true; say('ELSEWHERE tcp ' + (d.toString('latin1').match(/^[A-Z]+ \S+/)?.[0] ?? `${d.length} bytes`)); s.end('HTTP/1.1 200 OK\r\nContent-Length: 0\r\n\r\n'); });
  s.on('close', () => { if (!any) say('ELSEWHERE tcp connection without data'); }); }).listen(9100, '127.0.0.1');
dgram.createSocket('udp4').on('message', (m) => say(`ELSEWHERE udp ${m.length} bytes`)).bind(9101, '127.0.0.1');
say('listening');
