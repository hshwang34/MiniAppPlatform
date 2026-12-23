# Internet isolation probe (throwaway)

Tests D-033: how can the platform get internet and microphone access while mini-apps stay offline? Not product code.

## What it does

Five small apps run the same page. The page has none of the platform's guards, so only Android's own blocking counts. It tries fetch, XHR, beacon, WebSocket, images, audio, HLS video, a frame, connection and DNS hints, and WebRTC with STUN and TURN. The app around it tries Java sockets, DNS, `MediaPlayer` and `DownloadManager`, as a page could after taking over the browser code.

| App | Design |
|---|---|
| `platform` + `companion` | Two apps. Only the companion has internet. It binds to the platform with a signature permission |
| `single` | One app with internet. The page runs in a second process |
| `denied` | One app with internet. The manifest takes internet away from the page's process with `<deny-permission>` |
| `stranger` | Signed with another key. Tries to use the platform's service |

## Result (2026-12-22, emulator only)

Android 17 emulator (`google_apis`, arm64), WebView 149. Two full runs gave the same result. DNS was checked in a third, with a packet capture.

| | Two apps | One app, second process | One app, internet denied to a process |
|---|---|---|---|
| Web requests, media, hints, frames | Nothing arrived | Arrived | Nothing arrived |
| WebRTC (UDP and TURN over TCP) | Nothing arrived, no candidates | Arrived | Nothing arrived, no candidates |
| DNS lookups | None sent | Sent for all four names | None sent |
| Java sockets, `MediaPlayer`, `DownloadManager` | Refused | Worked | Refused |
| Android's network table for the app | **No entry** | Internet allowed | **Internet allowed** |
| Saved data and microphone | In different apps | Same app | Same app |

- The companion and the voice process of `denied` could both use the network.
- The companion was installed before the platform and still got the signature permission afterwards.
- `stranger` was refused by Android before the platform's code ran.
- A second process alone protects nothing, because Android gives internet access to the whole app.

## Recommendation: two apps

Both the companion and `<deny-permission>` stopped everything a page tried. They differ in what does the stopping:

- With two apps, the block is by app in Android's kernel table. Code running in the platform's process cannot lift it.
- With `<deny-permission>`, the kernel still allows the app. A flag inside the process makes the usual network functions fail. Android's source suggests that native code calling the kernel directly would get past it. We did not test that. The feature is also missing from Android's manifest reference.

A page would need a WebView exploit to reach native code, so `<deny-permission>` is a real second choice, and its gain is that people install one app instead of two. The companion also keeps the microphone and the network code away from saved data.

Limits of both: code that had taken over the platform's process could still ask Android to open a browser with data in the address. The page itself can't, because the platform refuses every navigation.

## Run it

Start an emulator, then:

```sh
./build.sh
node listen.mjs    # in another terminal
./run.sh
```

To see DNS lookups, start the emulator with `-tcpdump <file>` and turn its Wi-Fi off, because only the mobile connection is captured.
