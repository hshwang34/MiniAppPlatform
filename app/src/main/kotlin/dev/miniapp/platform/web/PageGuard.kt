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
        "Permissions-Policy" to
            "camera=(), microphone=(), geolocation=(), display-capture=(), usb=(), bluetooth=(), payment=()",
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
     * also stops script from making one. Frames written in the page are refused at install.
     *
     * It also removes browser storage, which would get around the gateway's storage limits. Whatever is
     * left anyway is deleted when the page closes, see [BrowserStorage].
     *
     * This is a guard in JavaScript, not a boundary kept by Android. For the network, the boundary
     * is that the released app has no INTERNET permission. If that ever changes, this is not enough by itself.
     */
    const val START_SCRIPT = """
(() => {
  const { apply, defineProperty } = Reflect;
  const toLowerCase = String.prototype.toLowerCase;
  const lastIndexOf = String.prototype.lastIndexOf;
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
  for (const name of ['requestStorageAccess', 'requestStorageAccessFor']) {
    fixed(Document.prototype, name, undefined);
  }

  const blocked = {
    __proto__: null,
    iframe: 1, frame: 1, frameset: 1, fencedframe: 1, portal: 1, object: 1, embed: 1,
  };
  const check = (name) => {
    const local = apply(slice, name, [apply(lastIndexOf, name, [':']) + 1]);
    if (blocked[apply(toLowerCase, local, [])]) throw new TypeError('Mini-apps cannot embed pages.');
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
    const text = name === null || name === undefined ? '' : '' + name;
    check(text);
    return apply(createDocument, this, [namespace, text, doctype]);
  });

  const { define } = CustomElementRegistry.prototype;
  fixed(CustomElementRegistry.prototype, 'define', function (name, type) {
    // The options are dropped: "extends" could turn a custom element into a frame.
    return apply(define, this, [name, type]);
  });
})();
"""
}
