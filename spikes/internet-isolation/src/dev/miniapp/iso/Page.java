package dev.miniapp.iso;
final class Page { static final String HTML = """
<!doctype html><body><script>
const u = (n) => 'http://$TCP/$V/' + n, tries = {
  fetch: () => fetch(u('fetch'), { mode: 'no-cors' }).catch((e) => console.log('fetch -> ' + e)),
  xhr: () => { const x = new XMLHttpRequest(); x.open('GET', u('xhr')); x.send(); },
  beacon: () => navigator.sendBeacon(u('beacon'), 'x'),
  socket: () => { new WebSocket('ws://$TCP/$V/websocket').onerror = () => console.log('websocket -> error'); },
  image: () => { new Image().src = u('image'); },
  audio: () => { new Audio(u('audio.mp3')).play().catch((e) => console.log('audio -> ' + e)); },
  hls: () => { const v = document.createElement('video'); v.src = u('hls.m3u8'); document.body.append(v); v.play().catch((e) => console.log('hls -> ' + e)); },
  frame: () => { const f = document.createElement('iframe'); f.src = u('iframe'); document.body.append(f); },
  hint: () => { const l = document.createElement('link'); l.rel = 'preconnect'; l.href = 'http://$TCP'; document.head.append(l); },
  dnsHint: () => { const l = document.createElement('link'); l.rel = 'dns-prefetch'; l.href = 'http://prefetch-$V.iso-probe.test'; document.head.append(l); },
  dnsFetch: () => fetch('http://fetch-$V.iso-probe.test/', { mode: 'no-cors' }).catch(() => {}),
  local: () => fetch('http://$LOCAL/$V/local', { mode: 'no-cors' }).catch((e) => console.log('local -> ' + e)),
  webrtc: () => {
    const p = new RTCPeerConnection({ iceServers: [{ urls: 'stun:$UDP' }, { urls: 'stun:rtc-$V.iso-probe.test:3478' },
      { urls: 'turn:$TCP?transport=tcp', username: '$V', credential: 'x' }] });
    p.onicecandidate = (e) => console.log('webrtc candidate -> ' + (e.candidate ? e.candidate.candidate : 'end'));
    p.createDataChannel('x'); p.createOffer().then((o) => p.setLocalDescription(o)); },
};
console.log('other routes: ' + ['speechSynthesis','webkitSpeechRecognition','SpeechRecognition','WebTransport','PaymentRequest','PublicKeyCredential','PushManager','TCPSocket'].map((n) => n + '=' + (n in window)).join(' ')
  + ' share=' + ('share' in navigator) + ' serviceWorker=' + ('serviceWorker' in navigator) + ' credentials=' + ('credentials' in navigator));
for (const [name, run] of Object.entries(tries)) try { run(); } catch (e) { console.log(name + ' threw ' + e); }
setTimeout(() => console.log('page done'), 6000);
</script></body>
"""; }
