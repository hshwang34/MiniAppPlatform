# Building the whole structure

**Status:** in progress · **Owner:** PM · **Updated:** 2026-12-22

On 2026-12-22 the project owner asked for the whole structure first, without waiting for tests with a real AI model. Every part is built and tested against a scripted stand-in. Real models are connected at the end.

## The pieces
| Workstream | Owns these folders | Delivers |
|---|---|---|
| **A. Builder service** | `builder/`, `spikes/builder-sandbox/`, and the "one item per value" rule in `core/` | The Claude adapter, layouts to choose from, photos, and a local service that Studio talks to |
| **B. Voice** | `assistant/` (Android), `voice-agent/` (server), and the gateway's door for the assistant in `app/.../assistant/` | The master agent in the assistant panel, using mini-app tools through the gateway |
| **C. Studio** | `studio/` (Android) and its entry in the Library | The chat with typing, dictation and photos, up to installing the app |
| **Lead** | `architecture/`, shared docs, `settings.gradle.kts` conflicts, merges | Reviews, the full test run and the emulator try |

A piece that needs a change in another's folder asks its owner. New Android code goes into its own Gradle module, so that `app/` changes stay small.

## Rules that every piece keeps
- Nothing is saved without the platform's own approval screen (D-021, D-023). The voice agent and the builder can only propose.
- Mini-app code can never reach the network, even though parts of the platform now need it. See "Internet access".
- Tool results and mini-app text are untrusted. They never become instructions for an agent.
- Real services sit behind an interface with a scripted version beside it. Tests and the default setup need no key and cost nothing.
- Keys stay on the computer. The phone never holds an AI key.

## Internet access (D-033, proposed)
Today Android itself blocks mini-apps, because the platform has no internet permission. Voice and Studio need that permission. The proposal is a second Android app, the **companion**, with internet and microphone access. The platform keeps the gateway, saved data, mini-app pages and approvals, and still has no internet permission. The two talk through a bound service that only an app with the same signature can use. Workstream B tested this in the emulator on 2026-12-22, and it held even without the platform's own page guards. Voice and Studio therefore live in the companion. Studio hands a finished package to the platform, which checks the signature and shows its own install screen.

## Studio and the builder service
The service runs on the person's computer, listens only on that computer, and needs a pairing token on every request. It uses HTTPS. The phone checks the service with the pairing code before it sends anything, and then accepts only that service's certificate. The emulator reaches it through `adb reverse`. Requests are JSON. The exact shapes are in [`builder/contract/studio-api/`](../../../builder/contract/studio-api/README.md), and both sides test against the examples there.

| Request | Purpose |
|---|---|
| `GET /v1/status` | Check the connection, the token and whether the agent is only the scripted stand-in |
| `POST /v1/projects` | Start an app from `{text, photos?}`. Returns `{projectId}` |
| `GET /v1/projects`, `GET /v1/projects/{id}` | List projects, or read one with its current step |
| `POST /v1/projects/{id}/messages` | Say something: `{text, photos?}`. Asks for other layouts at that step, and for a change once there is a preview |
| `POST /v1/projects/{id}/choices` | Answer an open question: `{eventId, choice}` |
| `POST /v1/projects/{id}/cancel` | Stop the current work |
| `GET /v1/projects/{id}/events?after=N` | Server-sent events, numbered from 1, so a lost connection continues where it stopped |
| `GET /v1/files/{fileId}` | A picture or a signed package named in an event |

Every write takes a `requestId`, so that sending it twice does the work once. Each answer names the last event, and errors share one format.

Every event also holds its number, the time and the project's step.

| Event | Holds |
|---|---|
| `said` | Text from the person or the agent |
| `plan` | Summary, assumptions, and statements that can be checked |
| `layouts` | Two or three pictures to choose from (D-024) |
| `progress` | A short line in plain words |
| `preview` | Pictures of the checked app, what it stores and can do, and whether assistant access will be reset. Waits for `approve` or `discard` |
| `question` | One decision with its options (D-025), such as a closer version of an impossible request |
| `answered` | Which choice was closed and how, so that a phone that reconnects knows |
| `ready` | Version number, package file, and whether assistant access will be reset |
| `stopped` | Why, in plain words, and what still works |

The order is: described, layouts, building, preview, approved, ready. An app is signed only after its checks pass **and** the person approves the preview.

## Voice and the gateway
The voice agent reads the tool list from the gateway for apps with assistant access. It calls a tool through the companion, which passes the call to the gateway as the assistant. A read returns data. A change returns "waiting for approval", and the platform shows its approval screen over whatever is open. The agent is then told: approved, declined or expired. It never confirms by voice in this version. The tool list and results are the same whether the caller is the scripted agent, the Command screen or a live voice.

## One item per value (D-032, proposed)
A data type can name fields that must be unique together, such as `"unique": ["day"]`. The gateway checks this on every save. An assistant that tries to add a second item is told which item exists, if it has read access, so that it can offer to change it. Without read access, its answer is the same whether or not the value is taken: the change is waiting. Only the person sees, on the approval, that it can't be saved. The assistant then hears that the change was not approved, and no reason (D-030).

## Order of joining
A's contract, then B's internet proof, then A, C and B. The lead runs the full tests once at the end and tries the whole flow by hand in the emulator.
