# Studio and the builder service

`schema.json` describes every request, answer and event. `examples.json` holds a full conversation and `pairing.json` holds the pairing vectors. Both sides test against them. The service refuses request fields it doesn't know. The phone ignores event types and fields it doesn't know.

- **Address:** `https://127.0.0.1:8737`, TLS 1.3 only. There is no plain HTTP. The emulator reaches it with `adb reverse tcp:8737 tcp:8737`.
- **Pairing** comes first, see below. The phone sends nothing but a nonce until it knows that the right service answers.
- **Every request except hello** needs `Authorization: Bearer <pairing token>`. A `POST` also needs `Content-Type: application/json`. Requests with an `Origin` header are refused, because only web pages send one.
- **Pictures and packages** come from `GET /v1/files/{fileId}` as plain bytes. A file never changes, so it can be kept.
- **After losing the connection,** ask for events after the last one you showed. Events are saved before they are sent.
- **One project is worked on at a time.** Others wait, with `running` true and a `progress` event that says so.
- **Three events open a choice:** `layouts`, `preview` and `question`. Answer with the event's ID and one of its `choices`. It is closed once an `answered` event names it.
- **Messages** need `running` to be false. After a picked layout, or once there is an app, a message changes the app. Before that it asks for other layouts.
- **If signing fails,** the same preview opens again as a new event.
- **Nothing is signed** until the person chooses `approve` on a `preview`. Installing still goes through the phone's own screen.

| Step | What the person sees |
|---|---|
| `described` | The request, then the plan |
| `layouts` | Two or three pictures to choose from |
| `building` | Progress, or a question when a check can't be passed |
| `preview` | The finished app, waiting for approval |
| `approved` | Signing |
| `ready` | An app to install |
| `stopped` | Why, and what still works |

## Pairing

Any app on the phone can take port 8737, for example after the cable is unplugged. So the phone first checks who answers, and then accepts only that service's certificate. `pairing.json` holds test vectors for everything here.

### The code

The service shows a code when it starts, such as `KVN V6B 6NH 0X5 ARW E8G YMG M2J 6S7`: 27 characters in 9 groups of 3. The first 26 are random (130 bits), and the last one checks the others. The characters are `0123456789ABCDEFGHJKMNPQRSTVWXYZ`, without I, L, O and U. Each stands for its place in that text, from 0 to 31.

To turn what the person typed or pasted into the token, in this order:

1. Remove spaces, tabs, line breaks (CR and LF), U+00A0, and the dashes U+002D, U+2010 to U+2015 and U+2212.
2. Change only the letters a to z to A to Z. Don't use the phone's language, because Turkish turns `i` into another letter.
3. Change `O` to `0`, and `I` and `L` to `1`.
4. Any other character is refused (`character`). Then a length other than 27 is refused (`length`).
5. Start with 0. For each of the 27 characters: double the number, if it is now 32 or more XOR it with 37, then XOR it with the character's value. A result other than 0 is refused (`check`). This finds every single wrong character and every two swapped ones.

The **pairing token** is the 27 characters that are left, without groups. As a key, it is those 27 ASCII bytes. A code that is refused is never used for anything, and nothing is sent.

### The first connection

1. Connect with a client that is used only for this. It accepts any certificate, follows no redirect, and can send nothing but `POST /v1/hello`. It has its own `SSLContext`, so that a later connection can't resume its TLS session.
2. Send `{"nonce": …}`, with 32 new random bytes, and no `Authorization`.
3. Take the certificate that this same connection showed. Its **fingerprint** is the SHA-256 of the whole certificate (DER), in base64url without padding.
4. The expected proof is HMAC-SHA256 with the token as the key, over the ASCII text `miniapp-builder:hello:v1:<nonce>:<fingerprint>`, in base64url without padding.
5. Compare it with the `proof` in the answer in constant time. If they differ, stop. Send no token, and keep nothing.
6. If they match, keep the token and the fingerprint together.

An impostor that passes the nonce on to the real service gets a proof for the real certificate, not for its own.

### Every later connection

Accept only a certificate with the kept fingerprint, and check it during the TLS handshake, before anything is sent. Its dates don't matter. Never fall back to another certificate, to hello or to HTTP on your own. If the certificate or the token (`401`) is refused, ask the person for the code again.

A new code always comes with a new certificate. It ends the old pairing and closes every open connection.

### Limits

Hello bodies are at most 1 KB. When there are too many, hello answers `429 too_many` for at most a second after they stop. Paired phones don't need hello, so this never affects them.
