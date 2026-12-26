// Prints every connection and packet that reaches this computer. Ports: 9100 TCP, 9101 to 9103 UDP.
const on = process.env.LISTEN ?? '127.0.0.1'; // 0.0.0.0 for a phone on the same Wi-Fi.
import net from 'node:net'; import dgram from 'node:dgram';
const say = (text) => console.log(new Date().toISOString().slice(11, 23), text);
net.createServer((s) => { let any = false; s.on('error', () => {});
  s.on('data', (d) => { any = true; say('TCP ' + (d.toString('latin1').match(/^[A-Z]+ \S+/)?.[0] ?? `${d.length} bytes ${d.toString('hex').slice(0, 40)}`)); s.end('HTTP/1.1 200 OK\r\nContent-Length: 0\r\n\r\n'); });
  s.on('close', () => { if (!any) say('TCP connection without data'); }); }).listen(9100, on);
for (const port of [9101, 9102, 9103]) dgram.createSocket('udp4').on('message', (m) => say(`UDP ${port} ${m.length} bytes`)).bind(port, on);
say('listening');
