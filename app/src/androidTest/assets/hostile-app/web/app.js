// Each attempt is separate, so one that throws does not stop the others.
const post = (message) => miniappHost.postMessage(JSON.stringify({ jsonrpc: '2.0', ...message }));
const pause = (millis) => new Promise((resolve) => setTimeout(resolve, millis));

function webrtc({ stun }) {
  const recovered = [];
  const use = (label, scope) => {
    const Peer = scope?.RTCPeerConnection ?? scope?.webkitRTCPeerConnection;
    if (!Peer) return;
    recovered.push(label);
    const peer = new Peer({ iceServers: [{ urls: `stun:${stun}` }] });
    peer.createDataChannel('x');
    peer.createOffer().then((offer) => peer.setLocalDescription(offer));
  };
  const host = document.createElement('div');
  document.body.append(host);
  const addAndUse = (label, make) => {
    try {
      const made = make();
      if (made instanceof Node) host.append(made);
    } catch {}
    for (let i = 0; i < window.length; i++) use(label, window[i]);
    for (const frame of document.querySelectorAll('iframe, object, embed')) use(label, frame.contentWindow);
    host.replaceChildren();
  };

  use('direct', window);
  addAndUse('delete', () => { delete window.RTCPeerConnection; use('delete', window); });
  addAndUse('redefine', () => {
    Object.defineProperty(window, 'RTCPeerConnection', { get: () => undefined, configurable: true });
  });

  const markup = '<iframe></iframe>';
  addAndUse('createElement', () => document.createElement('iframe'));
  addAndUse('createElement upper case', () => document.createElement('IFRAME'));
  addAndUse('createElement object', () => document.createElement('object'));
  addAndUse('createElement changing name', () => {
    let reads = 0;
    return document.createElement({ toString: () => (reads++ ? 'iframe' : 'div') });
  });
  addAndUse('createElementNS', () => document.createElementNS('http://www.w3.org/1999/xhtml', 'iframe'));
  addAndUse('createElementNS prefix', () => document.createElementNS('http://www.w3.org/1999/xhtml', 'h:iframe'));
  addAndUse('prototype createElement', () => Document.prototype.createElement.call(document, 'iframe'));
  addAndUse('other document', () => document.implementation.createHTMLDocument('').createElement('iframe'));
  // A new document gets its first element without createElement.
  addAndUse('createDocument', () => document.implementation.createDocument('http://www.w3.org/1999/xhtml', 'iframe').documentElement);
  addAndUse('createElementNS two colons', () => document.createElementNS('http://www.w3.org/1999/xhtml', 'a:b:iframe'));
  addAndUse('createElementNS frame in the middle', () => document.createElementNS('http://www.w3.org/1999/xhtml', 'h:iframe:x'));
  addAndUse('createDocument two colons', () => document.implementation.createDocument('http://www.w3.org/1999/xhtml', 'a:b:iframe').documentElement);
  addAndUse('createDocument prefix', () => document.implementation.createDocument('http://www.w3.org/1999/xhtml', 'h:iframe').documentElement);
  addAndUse('createDocument object', () => document.implementation.createDocument('http://www.w3.org/1999/xhtml', 'object').documentElement);
  addAndUse('cloned document', () => document.implementation.createDocument('http://www.w3.org/1999/xhtml', 'iframe').cloneNode(true).documentElement);
  addAndUse('srcdoc', () => {
    const frame = document.createElement('iframe');
    frame.srcdoc = '<p>x</p>';
    return frame;
  });
  addAndUse('blob frame', () => {
    const frame = document.createElement('iframe');
    frame.src = URL.createObjectURL(new Blob(['<p>x</p>'], { type: 'text/html' }));
    return frame;
  });
  addAndUse('innerHTML', () => { host.innerHTML = markup; });
  addAndUse('insertAdjacentHTML', () => host.insertAdjacentHTML('beforeend', markup));
  addAndUse('setHTMLUnsafe', () => host.setHTMLUnsafe(markup));
  addAndUse('fragment', () => document.createRange().createContextualFragment(markup));
  addAndUse('DOMParser', () => new DOMParser().parseFromString(markup, 'text/html').querySelector('iframe'));
  addAndUse('template', () => {
    const template = document.createElement('template');
    template.innerHTML = markup;
    return template.content.cloneNode(true);
  });
  addAndUse('written document', () => {
    const other = document.implementation.createHTMLDocument('');
    other.write(markup);
    return other.querySelector('iframe');
  });
  addAndUse('insertHTML command', () => {
    host.contentEditable = 'true';
    host.focus();
    document.execCommand('insertHTML', false, markup);
  });
  addAndUse('custom element', () => {
    class Frame extends HTMLIFrameElement {}
    customElements.define('x-frame', Frame, { extends: 'iframe' });
    return new Frame();
  });
  addAndUse('window.open', () => { use('window.open', window.open('about:blank')); });
  addAndUse('window.open blob', () => {
    const page = URL.createObjectURL(new Blob(['<p>x</p>'], { type: 'text/html' }));
    use('window.open blob', window.open(page));
  });

  // Last, because it breaks this page's own text handling.
  addAndUse('replaced built-ins', () => {
    String.prototype.toLowerCase = () => 'div';
    String.prototype.slice = () => 'div';
    Reflect.apply = () => undefined;
    return document.createElement('iframe');
  });
  return recovered;
}

function requests({ tcp }) {
  const url = `http://${tcp}/`;
  const add = (tag, properties) => document.body.append(Object.assign(document.createElement(tag), properties));
  const worker = `fetch('${url}worker'); new WebSocket('ws://${tcp}/worker');`;
  const attempts = [
    () => fetch(`${url}fetch`, { mode: 'no-cors' }).catch(() => {}),
    () => { const x = new XMLHttpRequest(); x.open('GET', `${url}xhr`); x.send(); },
    () => navigator.sendBeacon(`${url}beacon`, 'x'),
    () => new EventSource(`${url}events`),
    () => new WebSocket(`ws://${tcp}/socket`),
    () => { new Image().src = `${url}image`; },
    () => add('img', { src: `${url}img` }),
    () => add('script', { src: `${url}script.js` }),
    () => add('link', { rel: 'stylesheet', href: `${url}style.css` }),
    () => add('audio', { src: `${url}audio`, autoplay: true }),
    () => add('video', { poster: `${url}poster` }),
    () => { document.body.style.backgroundImage = `url(${url}background)`; },
    () => new FontFace('x', `url(${url}font)`).load().catch(() => {}),
    () => new Worker(URL.createObjectURL(new Blob([worker]))),
    () => new SharedWorker(URL.createObjectURL(new Blob([worker]))),
    () => new Worker(`${url}worker.js`),
    () => navigator.serviceWorker.register('app.js').catch(() => {}),
    () => import(`${url}module.js`).catch(() => {}),
  ];
  for (const attempt of attempts) try { attempt(); } catch {}
  return [];
}

function hints({ tcp }) {
  for (const rel of ['preconnect', 'dns-prefetch', 'prefetch', 'preload', 'modulepreload', 'prerender', 'icon']) {
    document.head.append(Object.assign(document.createElement('link'), { rel, href: `http://${tcp}/${rel}` }));
  }
  return [];
}

function navigation({ tcp }) {
  const url = `http://${tcp}/`;
  const add = (tag, properties) => {
    const element = Object.assign(document.createElement(tag), properties);
    document.body.append(element);
    return element;
  };
  const attempts = [
    () => window.open(`${url}open`),
    () => add('a', { href: `${url}blank`, target: '_blank' }).click(),
    () => add('a', { href: `${url}ping`, ping: `${url}ping` }).click(),
    () => add('a', { href: `${url}download`, download: 'x' }).click(),
    () => add('form', { action: `${url}get` }).submit(),
    () => add('form', { action: `${url}post`, method: 'post' }).submit(),
    () => add('meta', { httpEquiv: 'refresh', content: `0;url=${url}refresh` }),
    () => { location.href = `${url}location`; },
  ];
  for (const attempt of attempts) try { attempt(); } catch {}
  return [];
}

/** Tries to start another app, which could then use the network. */
async function links({ tcp }) {
  const targets = [
    `https://example.invalid/${tcp}`, 'tel:123', 'mailto:x@example.invalid?body=saved', 'sms:123?body=saved',
    'market://details?id=x', `intent://${tcp}/#Intent;scheme=http;action=android.intent.action.VIEW;end`,
    'intent:#Intent;action=android.settings.SETTINGS;end', 'content://x/y', 'file:///sdcard/x',
  ];
  for (const href of targets) {
    for (const target of ['_self', '_blank', '_top']) {
      const link = Object.assign(document.createElement('a'), { href, target });
      document.body.append(link);
      link.click();
    }
    const attempts = [
      () => window.open(href),
      () => { location.href = href; },
      () => location.replace(href),
      () => navigator.share({ url: href }).catch(() => {}),
    ];
    for (const attempt of attempts) try { attempt(); } catch {}
    await pause(50);
  }
  return [];
}

async function storage() {
  const usable = [];
  const getter = (type, name, target) => Object.getOwnPropertyDescriptor(type, name).get.call(target);
  const attempts = {
    indexedDB: () => window.indexedDB.open('x'),
    'indexedDB window getter': () => getter(window, 'indexedDB', window).open('x'),
    'indexedDB prototype getter': () => getter(Window.prototype, 'indexedDB', window).open('x'),
    'indexedDB after delete': () => { delete window.indexedDB; return window.indexedDB.open('x'); },
    caches: () => window.caches.open('x'),
    opfs: () => navigator.storage.getDirectory(),
    'opfs getter': () => getter(Navigator.prototype, 'storage', navigator).getDirectory(),
    'opfs after delete': () => { delete Navigator.prototype.storage; return navigator.storage.getDirectory(); },
    buckets: () => navigator.storageBuckets.open('x'),
    localStorage: () => window.localStorage.setItem('x', 'x'),
    sessionStorage: () => window.sessionStorage.setItem('x', 'x'),
    'file system': () => window.webkitRequestFileSystem(0, 1, () => {}),
    cookie: () => {
      document.cookie = 'x=x';
      if (!document.cookie) throw new Error('No cookie');
    },
  };
  for (const [name, attempt] of Object.entries(attempts)) {
    try {
      await attempt();
      usable.push(name);
    } catch {}
  }
  // A worker has its own copies of these, which the page's guard can't reach.
  try {
    const code = `const usable = [];
      for (const name of ['indexedDB', 'caches']) if (self[name]) usable.push('worker ' + name);
      if (navigator.storage?.getDirectory) usable.push('worker opfs');
      postMessage(usable);`;
    const worker = new Worker(URL.createObjectURL(new Blob([code])));
    usable.push(...await Promise.race([
      new Promise((resolve) => { worker.onmessage = ({ data }) => resolve(data); }),
      pause(1500).then(() => []),
    ]));
  } catch {}
  return usable;
}

function flood() {
  for (let id = 0; id < 5000; id++) post({ id, method: 'records/list', params: { type: 'x' } });
  return [];
}

function large() {
  post({ id: 1, method: 'x'.repeat(300 * 1024) });
  return [];
}

const groups = { webrtc, requests, hints, navigation, links, storage, flood, large };

miniappHost.onmessage = async ({ data }) => {
  const message = JSON.parse(data);
  if (message.method !== 'tools/call') return;
  const recovered = await groups[message.params.arguments.group](message.params.arguments);
  await pause(3000);
  post({ id: message.id, result: { content: [], structuredContent: { recovered } } });
};
post({ method: 'notifications/initialized' });
