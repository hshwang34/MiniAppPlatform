# 015: Mini-apps that use phone features and outside services

**Status:** draft, waiting for the owner · **Owner:** PM · **PR:** none · **Updated:** 2026-12-24

Nothing here is built. Every decision is *Proposed* (D-070 to D-080, at the end). Three of them only the owner can make. No product code is written before the plan is approved. The throwaway tests under "Test before building" may run earlier.

## Problem
A mini-app can only keep what a person types into it. It can't remind anyone of anything, and it can't show anything from the world, such as tomorrow's rain. The builder's instructions say so: no internet, camera, location, notification or file. That is safe, but it rules out many of the apps people ask for.

The limit is also the protection. The platform app has no `INTERNET` permission, so generated code can't send saved data anywhere (D-033). This plan has to add reach without giving that up.

## Who it's for
- Someone who wishes for an app that needs a reminder or live data.
- Someone who gets such an app from the Playground and has to decide whether to trust it.

## What success looks like
- "A running planner that shows which of the next five days are dry, and reminds me the evening before a run" becomes a working app in the emulator, from the wish to a real forecast and a real notification.
- The person is asked once, in the platform's own words, what the app may use, and can switch it off at any time.
- A hostile app with every grant still can't choose where data goes.
- Checks and tests stay free and offline.

## The first version

One phone feature and two services. Together they need every new part once: the grant, the question, the broker, the stand-ins and the cleanup.

| What | For the person | Why first |
|---|---|---|
| **Reminders** | A notification at a time the app sets, once or every day or week | Needs no new prompt from Android beyond notifications. Forces the grant and the cleanup |
| **Weather** ([Open-Meteo](https://open-meteo.com/en/terms)) | Find a place, and its forecast for up to 7 days | No key. The forecast is numbers and fixed words only |
| **Exchange rates** ([Frankfurter](https://frankfurter.dev/)) | Rates for a day | No key, commercial use allowed. Proves that a second service is only a catalog entry and one small class |

Example wishes, each built from start to finish:

1. "A running planner that shows which of the next five days are dry, and reminds me the evening before a run." Both halves.
2. "A trip budget in yen that shows what I've spent in dollars." A service only.
3. "Remind me every evening to write down my mood." A phone feature only.

**After that**, roughly in this order:

1. Photos (the system photo picker and the camera app) and sharing a picture out. Needs a store for files beside the records.
2. Hand-off to the calendar, the clock and maps, with fixed actions.
3. Services that return text, such as books and encyclopedia entries, once the rule for outside text below is proven.
4. Reminders set by the assistant. They can be undone, so D-036 covers them.
5. Receiving a share, the contact picker, a rough location once.
6. A person's own API key, then one sign-in service, then reviewed MCP servers.
7. Sending and posting. Only after D-075.

**Refused**, also later: any address, intent or package chosen by an app. Background location, microphone or camera. The whole contact list, photo library or file system. SMS, call log, accessibility, reading notifications, drawing over other apps. Exact alarms. Health data. Raw Bluetooth and NFC. Mini-app code that runs while the app is closed.

## Safety design

### The rule
**An app never chooses where data goes.** It names a connection and an operation from a catalog that the platform owns, and gives typed values. It never writes an address, a header, a key or a token. Generated code stays offline exactly as today: the page rules, the dead-end proxy and the missing `INTERNET` permission don't change.

```mermaid
flowchart LR
  page[Mini-app page<br/>offline] -->|"connections/call<br/>name, operation, values"| platform[Platform app<br/>no internet]
  platform -->|declared? allowed?<br/>values fit? limit? cached?| platform
  platform -->|"only name, operation, values"| companion[Companion app<br/>internet]
  companion -->|"fixed host, HTTPS, GET"| service[(Service)]
  companion -->|only the declared fields| platform
  platform -->|data and its age| page
```

| Step | Who | What is checked |
|---|---|---|
| 1 | Platform | The app declared this connection and operation. The person allowed it. The call comes from the visible screen. The values fit the catalog. The limits hold |
| 2 | Platform | A fresh answer in this app's cache is returned without any request |
| 3 | Companion | The caller is the platform, by signature and package name. The values fit the same catalog again |
| 4 | Companion | The address is built in code from fixed hosts. HTTPS only, no redirects, no private or local addresses, no proxy, no cookies, a time and a size limit |
| 5 | Companion | Only the fields the catalog names go back, each checked for type and length. Text is made visible, as saved text is |
| 6 | Platform | Checks the answer again, saves it with its time, and writes one line in the app's request log |

The companion keeps nothing: no log of values, no cache, no app name. It is never told which app asked.

### Compared with other designs

| | **A. Companion with a platform catalog** (proposed) | B. Hosts named in the manifest, approved by the person | C. The paired computer fetches |
|---|---|---|---|
| Who picks the destination | The platform | The app's author | The platform |
| What can leave | Typed values, to a service we chose | Anything the app saved, to a host the author owns | Typed values, and they pass through the computer |
| What the person must judge | "Weather, from Open-Meteo" | A host name, which says nothing about who reads it | Same as A |
| What apps can use | Only what is in the catalog. A new service needs a platform release | Any web API on day one | Same as A |
| Computer off | Works | Works | Fails, apart from the cache |
| New code to trust | A catalog, one service, one guarded web client | The same, plus rules for redirects, private addresses and request bodies of any shape | A second pairing scope |

B is what most app builders do, and it is far more capable. It fails here because apps are shared in the Playground and written by an AI: a remixed app could send a diary to its author's server, and the only guard would be a host name on an install screen. The known failures of comparable products came from trusting generated code or configuration ([CVE-2025-48757](https://nvd.nist.gov/vuln/detail/CVE-2025-48757), [Base44](https://www.wiz.io/blog/critical-vulnerability-base44)). B can come back later for apps that never leave the phone they were made on.

Also rejected: internet inside the platform app, in its own process. D-033 measured that a second process in one app leaked everything.

### What a person is asked, and when
- **Before building.** The designer says what the app will use, and it is in the agreed list: "Uses Weather (Open-Meteo) and Reminders."
- **When adding the app.** The install screen lists the same, with the app's reason. Nothing is allowed yet.
- **At first use**, from the open app. The platform draws the question (D-023), and the app's request waits:

  > **Run planner wants to use Weather.**
  > It sends a place name and a rounded position to Open-Meteo, and gets a forecast back.
  > *The app says:* to show which days are dry.
  > **Allow** · **Not now**

- **Not now** stays until the person switches it on. The app is told that it is off and is never able to ask again by itself.
- **Reminders** ask the same way. If notifications are off for the platform, Android's own question follows.
- **Switching off:** each app's access screen gets one switch for each connection and phone feature, and the request log below them. Off takes effect at the next call. Reminders stay listed but don't fire.

### Outside content and the assistant
Outside text is data from strangers. A warning in a prompt is not a defense ([design patterns](https://arxiv.org/html/2506.08837v3), [CaMeL](https://arxiv.org/abs/2503.18813)). So the first version removes one of the three things an attack needs:

- **The assistant can send nothing out.** A tool that runs in the hidden page gets saved data only. Every `connections/*` and `reminders/*` call from it is refused, and no question can appear there.
- **Almost no outside text exists yet.** The forecast and the rates are numbers, dates and fixed words. Only a place search returns text: names of at most 80 visible characters.
- The platform can't follow text once an app saves it. A place name in a saved item reaches the assistant like any other saved word. The worst outcome is a wrong change that Undo takes back.

The builder is protected in the same way: it reads only the catalog and made-up stand-ins, never a live answer, and builds without a network as today.

### What stays unsafe
- **The service sees what is sent**, with the phone's address. A hostile app can put saved words into a place search (80 characters a call) or hide a little in numbers. The limits bound it, the log shows it, and it reaches only that service.
- **The companion sees every request and answer.** This widens what passes through the online app (D-048). A bug there is a bug in an app with internet.
- **Outside text can reach the assistant** through saved items, as described above.
- **A reminder's words are written by the app.** The title is always the app's name and it sits in that app's own notification channel, but the text can still mislead.
- **Android knows only the platform.** Its notification switch covers every mini-app at once. The switch for one app is ours, plus that app's channel.
- **A service can be wrong or gone.** We use ordinary HTTPS certificates and don't pin them.
- **Stand-ins prove our code, not the service.** One live call by hand for each connection is still needed before a release.
- **Both apps trust one signing key.** Whoever has it can do everything.

## Contracts

### Catalog
`schema/catalog.json` is the one description of every connection and phone feature. The platform, the companion and the builder all read it. It holds no address: hosts are named for the person and for a test, and the request itself is Kotlin code in the companion.

| Field | Meaning |
|---|---|
| `connections[].name`, `title`, `service`, `hosts`, `credit` | `weather`, "Weather", "Open-Meteo", the hosts for the question and the test, and the credit the app must show |
| `connections[].consent` | A number. When it goes up, every grant for it asks again |
| `operations[].name`, `sends` | `forecast`, and one platform sentence on what leaves the phone |
| `operations[].params`, `result` | JSON Schemas in the manifest's own subset, both with `additionalProperties: false` |
| `operations[].freshFor`, `usableFor` | Seconds an answer is served from the cache, and seconds it may still be shown when the phone is offline |
| `operations[].perHour`, `perDay` | Live requests for each app |
| `phone[].name`, `title`, `asks`, `consent` | `reminders`, "Reminders", the platform's sentence for the question |

First entries (hosts to be confirmed by test 6):

| Connection | Operation | Values in | Answer |
|---|---|---|---|
| `weather` | `find_place` | `name` (1 to 80 characters) | `places`: at most 5 of `name`, `region`, `country`, `latitude`, `longitude` |
| `weather` | `forecast` | `latitude`, `longitude` (rounded to 2 decimals by the platform), `days` (1 to 7) | `days`: `date`, `tempMin`, `tempMax` in °C, `rainMm`, `rainChance` in percent, `sky` (`clear`, `cloudy`, `fog`, `rain`, `snow`, `storm`) |
| `rates` | `latest` | `base` (a currency from a fixed list), `date` (optional day) | `base`, `date`, `rates`: `currency`, `rate` |

| Operation | Fresh for | Usable for | Each hour | Each day |
|---|---|---|---|---|
| `weather.find_place` | 1 day | 30 days | 30 | 100 |
| `weather.forecast` | 30 minutes | 1 day | 30 | 200 |
| `rates.latest` | 12 hours | 7 days | 10 | 50 |

### Manifest, format 2
`formatVersion` may be 1 or 2. Format 2 allows up to 8 items in `access`, of three shapes. The builder writes format 2 only for an app that needs it, so today's apps don't change, and an older platform refuses what it can't run.

```json
"access": [
  { "capability": "records", "reason": "Keeps your planned runs." },
  { "capability": "connection", "name": "weather", "operations": ["find_place", "forecast"], "reason": "Shows which days are dry." },
  { "capability": "phone", "name": "reminders", "reason": "Reminds you the evening before a run." }
]
```

- `name` and every operation must be in the catalog. Otherwise the package is refused with `PACKAGE_BAD_MANIFEST` and "needs a newer version".
- A pair of `capability` and `name` appears once. `reason` is one line of visible text.
- `openWorldHint` on a tool still has no effect. It is kept for D-075.

### Bridge
New JSON-RPC methods on the bridge that `records/*` uses. All answer only on the visible screen.

| Method | Params | Result |
|---|---|---|
| `access/list` | none | `access`: `capability`, `name`, `state` (`allowed`, `off`, `not_asked`). Never asks |
| `connections/call` | `connection`, `operation`, `params` | `data`, `fetchedAt` (milliseconds), `stale` (true when older than `freshFor`) |
| `reminders/set` | `id` (chosen by the app, like a tool name), `text` (1 to 120 visible characters, one line), `at` (local time, `2026-07-16T20:00`), `repeat` (`none`, `daily`, `weekly`) | The reminder with `nextAt` in milliseconds. The same `id` replaces |
| `reminders/list` | none | `reminders` |
| `reminders/cancel` | `id` | `id` |

- Records calls are handled in order, one at a time. A connection call or a waiting question must not hold them up. So these are answered later by their `id`, and at most 4 may wait for one page. A fifth is refused.
- A connection call ends after 10 seconds. Values are at most 2 KB and an answer at most 64 KB.
- When the phone is offline, an answer younger than `usableFor` is returned with `stale: true`. Nothing is fetched in the background.
- An app has at most 20 reminders. `at` lies in the future and within 366 days for `none`. A reminder comes up to 10 minutes late, and later while the phone sleeps deeply.
- A reminder shows the app's name as its title and `text` below. A tap opens the app. No app code runs.

Refusals use the existing shape, code `-32000` with `data.reason`:

| Reason | When | What the app should do |
|---|---|---|
| `APP_ACCESS_MISSING` (exists) | Not declared in the manifest | A bug. The checks catch it |
| `ACCESS_OFF` | The person said "Not now" or switched it off | Say so, and where to turn it on |
| `NEEDS_SCREEN` | Called from a tool in the hidden page | Use saved data instead |
| `PHONE_SETTING_OFF` | Notifications are off for the platform in Android | Show the platform's message |
| `OFFLINE` | No network, and nothing usable in the cache | Say so, offer to try again |
| `SERVICE_FAILED` | The companion is missing or older, or the service gave an error, a redirect, too much or something unreadable | The same |
| `LIMIT_REACHED` (exists) | A limit above, with `data.retryAfterSeconds` | Wait. Never retry in a loop |
| `INVALID_INPUT` (exists) | Values don't fit the catalog | A bug |

### The grant
One row for each app, capability and name. No row means not asked.

| Field | Meaning |
|---|---|
| `appId`, `capability`, `name` | The key |
| `state` | `ALLOWED` or `OFF` |
| `consent` | The catalog's number when the person answered. A lower number than the catalog's counts as not asked |
| `decidedAt` | When |

Beside it, for each app: the cache (`connection`, `operation`, values, answer, `fetchedAt`), the request log (the last 50 calls: time, operation, values, outcome) and the reminders. All in the platform's database, which is offline.

In `core`, three small interfaces keep Android out of the rules: `Broker` (sends one request), `Reminders` (schedules) and `Asker` (shows the question). The gateway owns the grants and the limits, and tests use fakes.

### Between platform and companion
Today only the companion calls the platform. This is the first call the other way, so it gets its own door, in the module both apps already share.

```aidl
package dev.miniapp.connections.door;

interface IConnectionsDoor {
    /** ConnectionsDoor.VERSION. Never change or remove this method. */
    int version();
    /** request is {"connection","operation","params"}. Exactly one reply. */
    oneway void call(String requestId, String request, IConnectionReply reply);
    oneway void cancel(String requestId);
}
oneway interface IConnectionReply {
    /** {"status":"ok","data":{...}} or {"status":"offline"|"failed"|"limited","retryAfterSeconds":60} */
    void onReply(String reply);
}
```

- The platform defines the signature permission `USE_CONNECTIONS` and holds it, as it does for opening Studio. The companion's `ConnectionsService` requires it and checks the caller again by signature and package name.
- The platform binds only to the named class, only after it found the companion signed like itself, and unbinds when the app's page closes.
- A request holds no app name or id. Both texts are at most 64 KB.
- A different `version()`, or an operation the companion doesn't know, is `SERVICE_FAILED` with "Update MiniApps and MiniApps Assistant to the same version."
- The platform still must not gain `INTERNET`. The build check for that stays.

### Stand-ins
Every operation and phone feature has a stand-in, so that no check, test or benchmark ever goes live.

- `schema/stand-ins/<connection>.<operation>.json` holds named cases: `ok` (used for any valid values), `empty`, `offline`, `limited`, `failed`, and `hostile` (the longest allowed values and a line that tries to give orders). Days are written as `$today+1` and filled from the clock.
- **Builder:** the fake gateway answers the new methods from these files. A scenario may set `"access": "refused"` or `"weather": "offline"`, and gets the steps `answerAccess` and `expectReminder`. The simulator draws a plain stand-in for the question.
- **Checks, whatever the scenarios say:** the app is opened with access refused, offline with an empty cache, at the limit and with the `hostile` case. It must say in words what is wrong, keep what was typed and still show saved items. A screen that shows fetched data must show its age when `stale` and the catalog's `credit`.
- **Emulator tests:** the companion's test build answers from the same files and has no web client. Reminders run against a fake clock.
- **Playground trial:** a trial runs on the stand-ins. It asks nothing, sends nothing and schedules nothing.
- `builder/contract/bridge-examples.json` gets sessions for every method and refusal. The fake gateway and the Kotlin gateway both run them.

### Removal, updates and the hidden page
- **Removing an app** (D-068) also deletes its grants, cache, request log and reminders in the same transaction. Its alarms, shown notifications and notification channel go right after, through `KeptForApps`, and again at the next start if that was interrupted. A reminder that fires for an app that is gone shows nothing.
- **Restart and clock changes:** alarms are set again from the database after a restart of the phone, an update of the platform and a change of time or time zone.
- **An update that adds** a connection or feature: the install screen names it as new, and it asks at first use. Existing grants stay.
- **An update that drops** one: its grant, cache and reminders are deleted.
- **Any change to `access`** already turns the assistant's access off until the person allows it again (D-053). That stays.
- **A catalog change** that sends more raises `consent`, so the question comes again.
- **The hidden page** gets a session marked as a tool run. The new methods answer `NEEDS_SCREEN` there. Its page already refuses every permission, file chooser and dialog.

## Work parts

| Part | What | Files | Tests written first |
|---|---|---|---|
| **1. Contracts** | The catalog, its three entries, manifest format 2, stand-ins, bridge examples, the door | `schema/manifest.schema.json`, `schema/catalog.json`, `schema/stand-ins/`, `builder/contract/bridge-examples.json`, `assistant/door/` (the AIDL and `ConnectionsDoor.kt`), new module `catalog/` (reads the catalog, checks values and answers), `settings.gradle.kts` | Every stand-in fits its `result`. Format 1 manifests still pass. Unknown names and operations fail |
| **2. Rights** | Grants, the question's rules, limits, cache, log, the reminder rules, the new bridge methods, the tool-run mark | `core/`: `Manifest.kt`, `Bridge.kt`, `AppSession.kt`, `Gateway.kt`, `Store.kt`, `Refusal.kt`, new `Access.kt`, `Connections.kt`, `Reminders.kt`, and the fakes | Undeclared, not asked, off, hidden page, each limit, cache ages, late answers that don't block records, an update that adds or drops, removal, a raised `consent`. The bridge examples |
| **3. Broker** | The service, the caller check, the guarded web client, two connectors, the test build's stand-in broker | `companion/`: manifest, new `connections/` package, `src/isolation/`, `src/test/` | A stranger is refused. Redirect, plain HTTP, private address, slow and oversized answers. Only declared hosts are ever asked. Extra or wrong fields are dropped. Nothing is written to disk or the log |
| **4. Platform app** | Database tables and migration, binding to the companion, alarms and notifications, the question, switches and log, install screen lines, trial stand-ins | `app/`: `AndroidManifest.xml` (`USE_CONNECTIONS`, `RECEIVE_BOOT_COMPLETED`, two receivers), `data/PlatformDatabase.kt`, `data/RoomStore.kt`, new `connections/` and `phone/` packages, `ui/AccessScreen.kt`, `ui/AppScreen.kt`, new `ui/AccessSheet.kt`, `install/InstallSheet.kt`, `install/Remover.kt` wiring, `playground/Trials.kt` | In the emulator on stand-ins: allow, not now, switch off, a reminder shown and tapped, removal leaves no alarm or channel, restart sets alarms again. The network isolation tests pass unchanged, and a hostile page with every grant reaches no listener |
| **5. Builder** | Format 2, the fake gateway, kit helpers, instructions for the designer and the app builder, checks, scenario steps, listing and card, benchmark | `builder/src/manifest.ts`, `gateway/fake.ts`, `compat.ts`, `check.ts`, `browser/scenario.ts`, `simulator/`, `listing.ts`, `versions.ts`, `playground/card.ts`, `benchmark/briefs.ts` and `grade.ts`, `mockup/chat.ts`, `service/studio.ts`; `builder/template/`: `AGENT.md`, `DESIGN.md`, `MOCKUP.md`, `PLAN.md`, `src/kit/host.ts` | A scripted app for each wish passes. An app that hides a refusal, ignores offline, omits the credit or uses something it didn't declare fails. The agreed list and `access` must match |
| **6. Whole path** | The three wishes with real AI, added to the emulator, with the real companion and network. One live call by hand for each operation | No product files | Asked for first, because it costs money. Report what ran and what didn't |
| **7. Record** | Decisions and progress in the architecture page, the export, the README | `architecture/index.html`, `docs/product/DECISIONS.md` | None |

**Order.** Part 1 first, by one person. Then parts 2, 3 and 5 in parallel, each against the contracts and fakes. Part 4 starts on fakes and finishes when 2 and 3 land. Part 6 needs all of them. Part 5 waits for the other branches that change the builder to merge, whatever else is ready. An independent reviewer reads parts 2, 3 and the manifest and binding in part 4 before part 6. No test runs or merging by the writers: the lead runs the gate once at the end.

**What the builder learns** (part 5):
- **Designer:** a short list made from the catalog of what apps can use and what the person will be asked. It names the uses in the agreed list, draws with made-up data, and offers something else for a wish outside the catalog, such as posting to a social network.
- **App builder:** "What mini-apps cannot do" shrinks by reminders and the catalog's services. A new section covers declaring `access`, the helpers `connections.call`, `reminders` and `access.list`, every refusal, showing age and credit, and never retrying in a loop. Fetched values that the assistant should know are saved as records.
- **Listing and Playground:** the listing gains `uses`, taken from the manifest and never written by the AI. The card shows it to people and it is not embedded.
- **Benchmark:** the three wishes, and two that must still be declined or reshaped.

No new library is needed. The web client is OkHttp, already pinned and Apache 2.0. Alarms and notifications are Android's own.

## Test before building
Small throwaway tests in `spikes/`, each with a clear result. None costs money.

| # | Question | Pass | Fail |
|---|---|---|---|
| 1 | Can the platform, without internet, get a live answer through a bound service of the companion when the companion was never opened, was swiped away, or the phone just restarted? | An answer within 5 seconds in all three | A hang, a crash, or Android refusing the binding |
| 2 | The same with Data Saver on and with the companion's battery use restricted | An answer, or a clear `OFFLINE` within the time limit | A hang |
| 3 | Is the wall still whole with the door in place? The hostile page of `spikes/internet-isolation` runs with every grant, and a third app defines the permission first and tries to bind | No connection at any listener. The third app is refused | Anything else |
| 4 | Does the guarded web client refuse a redirect to another host, to plain HTTP and to `127.0.0.1`, a name that resolves to a private address, a 10 MB answer and a slow one? | Each refused in time, and the second host never contacted | Any byte reaches it |
| 5 | Do reminders come in the emulator: with the platform swiped away, after a restart, and never after the app is removed? How late in deep sleep? | 5 of 5 within 10 minutes of the time. Nothing after removal. The sleep delay is written down | A missed one, or one after removal |
| 6 | Do the three operations answer as the catalog expects? One call each, by hand. Do Open-Meteo's terms cover its place search as they cover the forecast? | The answers map to `result`, and the terms allow it | A field is missing, or the terms forbid it |
| 7 | Can a page fake or tap through the question? It draws a look-alike, floods the bridge and holds an overlay | A grant only from a tap on the platform's own button | A grant any other way |
| 8 | Do late answers reach the right page while 200 records calls are in the queue? | Order of records kept, every answer matched by `id`, the page not stopped | The page is stopped, or an answer is lost |

A failure of 1 or 2 changes the design: the companion would need a visible notification while it fetches, or the person would have to open it once. A failure of 3 stops the plan.

## Acceptance criteria
- [ ] Each of the three wishes becomes an app that runs in the emulator with real data and a real notification.
- [ ] Nothing is sent or scheduled before the person tapped Allow for that app.
- [ ] After "Not now", the app works with a clear message and can't bring the question back.
- [ ] A switch turned off stops the next call and the next reminder.
- [ ] A hostile app with every grant reaches no host outside the catalog. The existing isolation tests pass unchanged.
- [ ] A tool in the hidden page gets `NEEDS_SCREEN` for every new method.
- [ ] Redirects, private addresses, oversized and slow answers are refused.
- [ ] Offline, an app shows its last answer with its age, or says that it is offline.
- [ ] Removing an app leaves no grant, cache, log line, alarm, notification or channel.
- [ ] An update that adds a connection asks for it and keeps the other grants.
- [ ] The builder's checks and the benchmark make no network request.
- [ ] The platform app still has no `INTERNET` permission.

## Out of scope
- Everything under "After that" and "Refused".
- Keys, sign-in, MCP, webhooks, a hosted gateway and background refresh.
- Changing the parked phone assistant, beyond the hidden page's rule.
- Release through an app store. Its policies for interpreted code and for permissions need their own look before that.

## Open product questions
Only the owner can decide these three. Everything else was decided by the lead and is listed below.

1. **May the online companion app carry these requests?** The typed values and the answers of every connection pass through the app that has internet. That widens D-033 and D-048. Options: A (yes, with the catalog and both checks), B (no outside services at all, phone features only). **Recommendation:** A. Nothing else gives live data while Android keeps blocking generated code.
   → *Answer:*
2. **Under which name do we call the services, and is Open-Meteo acceptable?** Its free tier is for non-commercial use only and wants a credit. Providers expect a client name with a public contact. Options: A (Open-Meteo, named by the project's public repository address, and replaced when the project earns money), B ([MET Norway](https://api.met.no/doc/TermsOfService), which allows commercial use but requires a contact and suggests a proxy for phone apps), C (no weather in the first version). **Recommendation:** A. The connector hides the provider, so changing it later touches one class.
   → *Answer:*
3. **When the assistant later sends something that Undo can't take back, does it ask first?** D-036 says the assistant saves at once, because Undo is easy. A message or a post can't be undone. Options: A (always show the destination and the full content, and wait for a tap), B (send at once, like saved changes). **Recommendation:** A. Nothing is built for it in the first version, but the confirmation path in the gateway is kept for it.
   → *Answer:*

## Decisions (all Proposed)

| # | Decision | Rejected | Why |
|---|---|---|---|
| **D-070** *(owner)* | Outside services go through the companion app, from a catalog the platform owns | Hosts named in the manifest and approved by the person. The paired computer as the fetcher. Internet in the platform app | Generated code never picks a destination, and Android keeps it offline. It works with the computer off |
| D-071 | The first version is reminders, weather and exchange rates | Photos and reminders first. Read-only services only | One of each half proves the whole path. Reminders force the grant and cleanup without a file store. Photos come next |
| D-072 | Connections and phone features are items in `access`, in manifest format 2 | A separate `connections` block. Stretching format 1 | `access` is already what the person agrees to and what an update is compared by. Older platforms refuse format 2 cleanly |
| D-073 | Ask at first use, for each app, on the visible screen. "Not now" stays until the person switches it on | Allow everything when the app is added. Let apps ask again | It follows Android's habit, the person sees why at the moment it matters, and an app can't nag |
| D-074 | A tool in the hidden page gets saved data only | Let read-only tools fetch | The assistant then has no way to send anything out, so outside text can't turn it into a leak |
| **D-075** *(owner)* | What can't be undone outside the phone is shown in full and confirmed first | Send at once, as D-036 does for saved changes | D-036 rests on Undo. Where there is none, D-021 applies again |
| **D-076** *(owner)* | Weather comes from Open-Meteo, called under the project's public repository address | MET Norway. No weather | No key and no account. It is behind one class and can be swapped |
| D-077 | Mini-app code never runs in the background. A reminder is fixed words that the platform shows | Run the app's code at the reminder's time | It keeps one page at a time (D-020) and can't be used to work unseen |
| D-078 | Every operation and phone feature has a stand-in, and checks never go live | Record live answers during a build | Checks stay free, offline and repeatable, and the builder never reads text from strangers |
| D-079 | An update asks only for what is new, and keeps the other grants | Ask for everything again after every update | Fewer questions that people stop reading. The assistant's access is still turned off, as today |
| D-080 | Answers are cached for each app, with their age, and shown when offline | One cache for all apps. No cache | An app must not learn what another one asked. The cache keeps us within the services' limits |

## Risks
- **Two apps to install.** A connection fails without the companion. The message says so, and the first run of test 1 shows whether the companion must have been opened once.
- **Late reminders.** Android delays alarms to save battery. "Up to 10 minutes late" has to be said in the app builder's instructions, so that no app promises the minute.
- **A service changes or limits us.** Apps show stale data and then an error. The catalog needs an owner who watches it.
- **The catalog becomes the bottleneck.** People will ask for services that aren't in it. The designer has to say so plainly and offer what exists.
- **More questions for the person.** Each app asks once for each thing. If that gets tiring, the answer is fewer and clearer questions, never a silent default.
- **Free tiers are not promises.** Open-Meteo's terms can change, and they exclude commercial use.

## Sources
[Open-Meteo terms](https://open-meteo.com/en/terms) · [MET Norway terms](https://api.met.no/doc/TermsOfService) · [Frankfurter](https://frankfurter.dev/) · [Alarms](https://developer.android.com/develop/background-work/services/alarms) · [Notification permission](https://developer.android.com/develop/ui/views/notifications/notification-permission) · [Bound services](https://developer.android.com/develop/background-work/services/bound-services) · [Local network permission](https://developer.android.com/privacy-and-security/local-network-permission) · [OWASP on server-side request forgery](https://cheatsheetseries.owasp.org/cheatsheets/Server_Side_Request_Forgery_Prevention_Cheat_Sheet.html) · [RFC 8252](https://datatracker.ietf.org/doc/html/rfc8252) · [Design patterns against prompt injection](https://arxiv.org/html/2506.08837v3) · [CaMeL](https://arxiv.org/abs/2503.18813) · [MCP Apps](https://github.com/modelcontextprotocol/ext-apps/blob/main/specification/2026-01-26/apps.mdx) · [Play policy for permissions](https://support.google.com/googleplay/android-developer/answer/16558241)
