# Studio and the builder service

`schema.json` describes every request, answer and event. `examples.json` holds a full conversation that both sides test against. The service refuses request fields it doesn't know. The phone ignores event types and fields it doesn't know.

- **Address:** `http://127.0.0.1:8737`. The emulator reaches it with `adb reverse tcp:8737 tcp:8737`.
- **Every request** needs `Authorization: Bearer <pairing token>`. A `POST` also needs `Content-Type: application/json`. Requests with an `Origin` header are refused, because only web pages send one.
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
