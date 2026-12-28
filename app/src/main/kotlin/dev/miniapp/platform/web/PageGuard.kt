package dev.miniapp.platform.web

/** What every mini-app page is served with and what runs in it before the app's own code. */
internal object PageGuard {
    val headers = mapOf(
        "Content-Security-Policy" to listOf(
            "default-src 'none'",
            "script-src 'self'",
            "style-src 'self'",
            "img-src 'self' data: blob:",
            "font-src 'self'",
            "connect-src 'none'",
            "worker-src 'none'",
            "child-src 'none'",
            "frame-src 'none'",
            "object-src 'none'",
            "base-uri 'none'",
            "form-action 'none'",
            // Stops script from turning text into elements, which would get around the script below.
            "require-trusted-types-for 'script'",
            "trusted-types 'none'",
            "sandbox allow-scripts allow-same-origin allow-forms",
        ).joinToString("; "),
        // The motion sensors too: a page that could read them would learn how the phone moves, and nobody was asked.
        // One string, because the builder copies these rules for its test browser by reading this file.
        "Permissions-Policy" to
            "camera=(), microphone=(), geolocation=(), display-capture=(), usb=(), bluetooth=(), payment=(), accelerometer=(), gyroscope=(), magnetometer=()",
        "Referrer-Policy" to "no-referrer",
        "X-Content-Type-Options" to "nosniff",
        "X-DNS-Prefetch-Control" to "off",
        "Cache-Control" to "no-store",
    )

    /**
     * Removes WebRTC and browser storage.
     * WebRTC works in spite of a content security policy and `blockNetworkLoads`.
     *
     * An empty frame would bring a fresh copy back, and `frame-src` does not cover empty frames, so this
     * also stops script from making one. Frames written in the page are refused at install. The editing command
     * that turns text into elements is refused too: it is one more way to a frame, and no page here needs it.
     *
     * It also removes browser storage, which would get around the gateway's storage limits. Whatever is
     * left anyway is deleted when the page closes, see [BrowserStorage].
     *
     * The battery and the kind of network go as well. They are small, but they tell one phone from another and say
     * something about where the person is, and a mini-app gets such things only through the gateway.
     *
     * This is a guard in JavaScript, not a boundary kept by Android. For the network, the boundary
     * is that the released app has no INTERNET permission. If that ever changes, this is not enough by itself.
     */
    const val START_SCRIPT = """
(() => {
  const { apply, defineProperty } = Reflect;
  const toLowerCase = String.prototype.toLowerCase;
  const indexOf = String.prototype.indexOf;
  const slice = String.prototype.slice;
  const fixed = (target, name, value) =>
    defineProperty(target, name, { value, writable: false, configurable: false });

  for (const name of [
    'RTCPeerConnection', 'webkitRTCPeerConnection', 'mozRTCPeerConnection', 'RTCIceTransport',
    'RTCIceGatherer', 'RTCQuicTransport', 'XSLTProcessor',
  ]) fixed(window, name, undefined);

  for (const name of [
    'indexedDB', 'webkitIndexedDB', 'caches', 'localStorage', 'sessionStorage', 'cookieStore', 'openDatabase',
    'requestFileSystem', 'webkitRequestFileSystem', 'webkitResolveLocalFileSystemURL', 'webkitStorageInfo',
    'sharedStorage',
  ]) fixed(window, name, undefined);
  for (const name of [
    'storage', 'storageBuckets', 'webkitTemporaryStorage', 'webkitPersistentStorage', 'serviceWorker',
  ]) fixed(Navigator.prototype, name, undefined);
  for (const name of ['getBattery', 'connection', 'mozConnection', 'webkitConnection']) {
    fixed(Navigator.prototype, name, undefined);
  }
  for (const name of ['requestStorageAccess', 'requestStorageAccessFor']) {
    fixed(Document.prototype, name, undefined);
  }

  const blocked = {
    __proto__: null,
    iframe: 1, frame: 1, frameset: 1, fencedframe: 1, portal: 1, object: 1, embed: 1,
  };
  // Every piece between colons is looked at alone, so it does not matter where a browser splits a name.
  // Chrome 158 makes a frame of h:iframe:x.
  const check = (name) => {
    let rest = name, next;
    do {
      next = apply(indexOf, rest, [':']);
      const piece = next < 0 ? rest : apply(slice, rest, [0, next]);
      if (blocked[apply(toLowerCase, piece, [])]) throw new TypeError('Mini-apps cannot embed pages.');
      rest = apply(slice, rest, [next + 1]);
    } while (next >= 0);
  };
  const { createElement, createElementNS } = Document.prototype;
  fixed(Document.prototype, 'createElement', function (name, options) {
    const text = '' + name;
    check(text);
    return apply(createElement, this, [text, options]);
  });
  fixed(Document.prototype, 'createElementNS', function (namespace, name, options) {
    const text = '' + name;
    check(text);
    return apply(createElementNS, this, [namespace, text, options]);
  });

  // A new document gets its first element without either of the two above.
  const { createDocument } = DOMImplementation.prototype;
  fixed(DOMImplementation.prototype, 'createDocument', function (namespace, name, doctype) {
    const text = name === null ? '' : '' + name;
    check(text);
    return apply(createDocument, this, [namespace, text, doctype]);
  });

  // In a field that can be edited, this command turns text into elements, a frame among them.
  const { execCommand } = Document.prototype;
  fixed(Document.prototype, 'execCommand', function (command, showUi, value) {
    // Read once, so that it can't be one name when it is looked at and another when it is used.
    const name = apply(toLowerCase, '' + command, []);
    if (name === 'inserthtml') throw new TypeError('Mini-apps cannot insert HTML.');
    return apply(execCommand, this, [name, showUi, value]);
  });

  const { define } = CustomElementRegistry.prototype;
  fixed(CustomElementRegistry.prototype, 'define', function (name, type) {
    // The options are dropped: "extends" could turn a custom element into a frame.
    return apply(define, this, [name, type]);
  });
})();
"""
}
