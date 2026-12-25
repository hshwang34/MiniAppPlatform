# Studio and the builder service

`schema.json` describes every request, answer and event. `examples.json` holds a full conversation and `pairing.json` holds the pairing vectors. Both sides test against them. The service refuses request fields it doesn't know. The phone ignores event types and fields it doesn't know.

- **Address:** `https://127.0.0.1:8737`, TLS 1.3 only. There is no plain HTTP. The emulator reaches it with `adb reverse tcp:8737 tcp:8737`.
- **Pairing** comes first, see below. The phone sends nothing but a nonce until it knows that the right service answers.
- **Every request except hello** needs `Authorization: Bearer <pairing token>`. A `POST` also needs `Content-Type: application/json`. Requests with an `Origin` header are refused, because only web pages send one.
- **Pictures and packages** come from `GET /v1/files/{fileId}` as plain bytes. A file never changes, so it can be kept.
- **After losing the connection,** ask for events after the last one you showed. Events are saved before they are sent.
- **One project is worked on at a time.** Others wait, with `running` true and a `progress` event that says so.
- **Some events open a choice:** `layouts`, `preview` and `question`, and in the design conversation also `ask`, `similar` and `proposal`. Answer with the event's ID and one of its `choices`. It is closed once an `answered` event names it.
- **Messages** need `running` to be false. After a picked layout, or once there is an app, a message changes the app. Before that it asks for other layouts.
- **If signing fails,** the same preview opens again as a new event.
- **Nothing is signed** until the person chooses `approve` on a `preview`. Installing still goes through the phone's own screen.

| Step | What the person sees |
|---|---|
| `designing` | Questions, ideas and drafts. Nothing is built |
| `described` | The request, then the plan |
| `layouts` | Two or three pictures to choose from |
| `building` | Progress, or a question when a check can't be passed |
| `preview` | The finished app, waiting for approval |
| `approved` | Signing |
| `ready` | An app to install |
| `stopped` | Why, and what still works |

## The design conversation

When `GET /v1/status` says `"flow": "design"`, a project starts with a conversation that shapes the app, at the step `designing`. `examples.json` holds one whole history of it under `design`. The older start, with a plan and layouts, is `"flow": "plan"`: start the service with `--flow plan` to get it. The service without a key (`npm run serve`) leads the whole conversation with prepared answers, for tests: one question, two ideas, a draft of a shelf of books, and a new draft for every message. A request with `[problem]` in it fails a check once.

| What happens | Event | What the person can do |
|---|---|---|
| The designer asks something | `ask` | Pick one of its `choices`, or answer in a message |
| Apps that exist already and do the same | `similar` | Open one on the phone, pick `fresh`, or send a message |
| Two or three different ideas | `layouts` | Pick one, or send a message for others |
| A drawing of the app | `draft` | Send a message to change it, or say they are ready |
| What the designer knows so far | `notes` | Read it. A `guess` is something they never said |
| The check before the build | `proposal` | `build` starts the real build, `not-yet` goes on |
| The build | `progress`, `question`, `preview`, `ready` | As before: one decision at a time, then approve |

- **Going back.** Every draft has a `version`, such as `v3`, and never changes. The newest `draft` event is the draft in front, and `project.draft` names it. A message with `about.version` set to an older draft puts that one in front and changes it.
- **Similar apps.** `similar` comes at most once in a project, before anything is drawn, and only when the builder has a Playground to look in. The builder doesn't know which of the apps a phone has, so the phone shows a button only for one that it can open. Opening one is not reported, and the choice stays open.
- **Pointing.** A message may say what the person was looking at: `about.screen`, and `about.part` with a part's `id`.
- **Ready.** `POST /v1/projects/{id}/ready` asks for the check before the build. It builds nothing. Only choosing `build` on a `proposal` starts a build, and only `approve` on a `preview` signs.
- **A failed check** arrives as a `question`, with one decision.
- **Changing a finished app.** After `ready`, a message goes to the designer again. The step returns to `designing`, a new draft follows, and its `proposal` lists the `changes`. The installed app stays as it is until a new one is approved.
- **Which `layouts` is which.** At the step `designing` they are directions and lead to a draft. At the step `layouts` they lead to a build.

Three optional fields make the conversation easier to show. A phone that doesn't know them loses nothing.

- **`yourTurn`** is true on the last event of each answer, when nothing is running and the next move is the person's. Until an event has it, more is coming. `running` in the project says the same, but only when asked.
- **`about` on `said`** repeats what the person was looking at when they wrote: the draft, and the screen or part if they sent one. So the history shows which draft a message was about.
- **`name` on a part** is a short name for a screen reader, such as the label of a button. It is plain text of at most 60 characters. A part without words has none; say its place or leave it out.

### Showing a draft safely

The AI writes a draft as markup. **That markup never reaches the phone.** The service draws it in its own closed browser and sends only:

- **Pictures:** PNG files from `GET /v1/files/{fileId}`, at most 1648 by 3660 pixels and 4 MB each. Decode them as bitmaps, with the size checked first. Never open one in a web view or hand it to another app.
- **Words:** names, descriptions, questions, ideas and notes. Show them as plain text. Don't read them as markup, don't turn addresses in them into links, and never use one as a file name or a command. The AI wrote them, and it wrote them from what a person typed or photographed.
- **Numbers:** each screen's `parts` are rectangles in the picture's pixels, some with the screen that a tap leads to. Use them to move between a draft's pictures and to know what was tapped. Ignore a part that reaches outside its picture or names a screen the draft doesn't have.

Nothing in a draft is code, and nothing in it runs on the phone. The first thing that runs is the signed package, after the person approved it and went through the phone's own install screen.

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
