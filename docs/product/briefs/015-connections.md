# 015: Building blocks: phone features and outside services for mini-apps

**Status:** approved by the owner on 2026-12-24, weather and notifications are built and tried in the emulator · **Owner:** PM · **PR:** none · **Updated:** 2026-12-25

> **Since 2026-12-25 MiniApps is one app** ([D-096](../DECISIONS.md)). Where this brief says "the companion", read "the online process of MiniApps". The signature permission, the version number between the two and the words about a missing or older companion are gone.

The weather with place search, notifications, the questions and the access screen are built. Health and own web addresses are built in part and switched off. The rest is a plan. The owner has made four choices, recorded as Accepted (D-070, D-083, D-084 and D-087). Every other decision is *Proposed* (D-070 to D-088, at the end). The owner approved the plan as a whole on 2026-12-24. Tests 1 to 10 under "Test before building" ran on an emulator on 2026-12-24, none on a real phone. "What the tests found" lists the results and what they changed here. Tests 11 to 15 have not run.

The first draft of this plan was narrow: reminders, weather and exchange rates. The owner asked for more: health data, location and internet APIs, so that people can build experiences around them. This version starts from those experiences. Health data is no longer refused.

## Problem
A mini-app can only keep what a person types into it. It can't know how they slept, where they are or whether it will rain, and it can't remind them of anything. The builder's instructions say so: no internet, camera, location, notification or file. That is safe, and it rules out most of what makes a phone app worth having.

The limit is also the protection. The platform app has no `INTERNET` permission, so generated code can't send saved data anywhere (D-033). This plan adds reach without giving that up.

## Who it's for
- Someone who wishes for an app around their own life: their sleep, their runs, their street, their trip.
- Someone who gets such an app from the Playground and has to decide whether to trust it.

## What people could make
Each experience combines **blocks**: a phone feature or an outside service that an app may ask to use. Notifications are not a block. Every app has them, like saved items.

| # | Experience | Uses | Release |
|---|---|---|---|
| 1 | **Sleep and weather.** Last night's sleep next to the night's temperature and air, to see what a bad night had in common | Health (sleep), weather, air quality | 1 |
| 2 | **Run planner.** Which of the next five days are dry where I am, and a reminder the evening before | Location, weather, notifications | 1 |
| 3 | **Step goal.** Today's steps against my goal, the week as bars, and a nudge at six | Health (steps), notifications | 1 |
| 4 | **Around me.** What is near me worth knowing, as short cards to keep | Location, facts | 1 |
| 5 | **Run log.** Each workout from my watch, with the weather it had | Health (exercise, heart rate), weather | 1 |
| 6 | **Allergy morning.** Pollen and air where I am, with a morning reminder | Location, air quality, notifications | 1 |
| 7 | **Trip budget.** What I spent in yen, in dollars, and which days are holidays there | Rates, holidays | 1 |
| 8 | **Food and weight.** Look up what I ate, and see my weight beside it | Food, health (weight) | 1 |
| 9 | **My own source.** A board for my club's fixtures, from the club's public data | A web service of my own | 1 |
| 10 | **Wardrobe by weather.** Photos of my clothes, and what suits today | Photos, camera, weather | 2 |

**The four built first, from wish to running app:** 1, 2, 3 and 4. Together they use health, location, the internet and notifications, one service that returns only numbers and one that returns text. Experience 9 follows as the fifth, when the block for own web services is in.

A limit to say plainly: in release 1 a notification is fixed words at a fixed time. "Nudge me only if I'm under my goal" needs a check in the background. Release 2 adds that as a rule the platform checks, without app code (see "Notifications").

## What every app has, and the blocks by release

Every block is one entry in a catalog plus one small class. Once the common base stands, each is its own small part.

**Release 1: the base with notifications, two phone blocks, eleven listed services, and other web services**

| Part | What an app gets | What Android needs |
|---|---|---|
| **Notifications** (every app) | A notification at a time, once or every day or week | Notifications, already declared. [Alarms](https://developer.android.com/develop/background-work/services/alarms) are not exact: usually minutes late, and later while the phone lies still or saves battery. Test 5 measures it |
| **Location** (block) | Where the phone is: once, or as it moves while the app is open. Approximate or precise | `ACCESS_COARSE_LOCATION` and `ACCESS_FINE_LOCATION`, [while in use](https://developer.android.com/develop/sensors-and-location/location/permissions) |
| **Health** (block) | Daily summaries of steps, sleep, heart rate, exercise and weight, for the types the person ticked | [Health Connect](https://developer.android.com/health-and-fitness/health-connect/get-started), one read permission for each type, and one more for the distance of a workout |
| **Another web service** (block) | Reading from an address the person approved | Nothing. See its rules below |

| Listed service | Block | Returns | Terms that matter |
|---|---|---|---|
| [Open-Meteo](https://open-meteo.com/en/terms) | `weather` | Forecast and past days, with sunrise and sunset. Numbers | Free tier for non-commercial use, under 10,000 calls a day, CC BY 4.0 |
| Open-Meteo | [`air`](https://open-meteo.com/en/docs/air-quality-api) | Air index, particles, pollen (Europe). Numbers | The same, and credit to its data source |
| Open-Meteo | `places` | A place name to a position. Short text | Whether the free terms cover the place search is not stated: test 6 |
| [Frankfurter](https://frankfurter.dev/) | `rates` | Exchange rates, each with the date it is from. Numbers. Version 2 of the service. If it doesn't fit a simple block, rates are left out of release 1 | No key, commercial use allowed |
| [Nager.Date](https://nagerholidays.com/api) | `holidays` | Public holidays of a country and year. Short text | No rate limit stated. Its terms page is still to be read: test 6 |
| [Open Library](https://openlibrary.org/developers/api) | `books` | Search by title, author or ISBN. Text | 1 request a second, 3 with a contact. Not for heavy commercial use |
| [Open Food Facts](https://openfoodfacts.github.io/openfoodfacts-server/api/) | `food` | A product by barcode number or name. Text | 15 product reads and 10 searches a minute for each address. Open Database License. Wants a contact |
| [Wikipedia](https://www.mediawiki.org/wiki/Wikimedia_APIs/Rate_limits) | `facts` | A summary, "on this day", articles near a position. Text | 200 a minute with a contact, 10 without |
| [USGS](https://earthquake.usgs.gov/fdsnws/event/1/) | `quakes` | Recent earthquakes near a position. Numbers and place text | No key. Licence to confirm: test 6 |
| [The Met](https://metmuseum.github.io/) | `art` | Artworks with pictures in the public domain. Text | No key, CC0, at most 80 a second |
| [Transitous](https://transitous.org/api/) | `transit` | Departures near a position. Text | Only for open-source, non-commercial projects, with a contact. Over 720 plans a day means asking first |

Not used: public OpenStreetMap Nominatim, whose [policy](https://operations.osmfoundation.org/policies/nominatim/) forbids building it into app builders as a general service.

**Release 2: what needs one more piece each**

| Block | The extra piece |
|---|---|
| **Notifications that depend on data** | A declared rule that the platform checks in the background: see "Notifications" |
| **Photos and camera** | A store for files beside the records. The [photo picker](https://developer.android.com/training/data-storage/shared/photo-picker) and the [camera app](https://developer.android.com/media/camera/camera-intents) need no permission |
| **Sharing out** | Text or a picture through Android's share sheet. The platform shows what leaves, every time |
| **Calendar hand-off** | Opens the calendar's own form with the entry filled in. No permission |
| **Contact picker** | The person picks one contact. No permission |
| **Recorded route** | A run with the screen off: see "Location" below |
| **Motion** | Tilt, shake and compass while the app is open, at a capped rate |
| **Notifications set by the assistant** | They can be undone, so D-036 covers them |

**Release 3:** a person's own API key, one sign-in service, writing to Health Connect, notification rules on health data, reading the calendar, receiving a share, reviewed MCP servers, and sending or posting (only after D-075).

**Refused:** background location beyond a recorded route, arrive-at-a-place alerts, background microphone or camera, the whole contact list, photo library or file system, SMS, call log, accessibility, reading other apps' notifications, drawing over other apps, exact alarms, raw Bluetooth and NFC, any intent or package chosen by an app, and mini-app code that runs while the app is closed.

**Release questions, not reasons to leave a block out.** If the platform ships through Google Play, [health permissions need a declaration for each type](https://developer.android.com/health-and-fitness/health-connect/get-started), location for one moment must use the [location button](https://developer.android.com/guide/topics/permissions/private-alternatives/location-button) (still experimental), and interpreted code falls under [its own policy](https://support.google.com/googleplay/android-developer/answer/16559646). Open-source builds are not bound by these.

## Safety design

### The rule
**An app never touches the network or the phone itself.** It names a block and an operation from a catalog that the platform owns, and gives typed values. For a web service outside the list, it may only read below an address the person approved. Generated code stays offline exactly as today: the page rules, the dead-end proxy and the missing `INTERNET` permission don't change.

```mermaid
flowchart LR
  page[Mini-app page<br/>offline] -->|"blocks/call<br/>block, operation, values"| platform[Platform app<br/>no internet]
  platform -->|phone block| android[(Health Connect,<br/>location, alarms)]
  platform -->|"service block:<br/>only name, operation, values"| companion[Companion app<br/>internet]
  companion -->|"fixed host, HTTPS, GET"| service[(Service)]
  companion -->|only the declared fields| platform
  platform -->|data and its age| page
```

| Step | Who | What is checked |
|---|---|---|
| 1 | Platform | The app declared this block and operation. The person allowed it. The call comes from the visible screen. The values fit the catalog. The limits hold |
| 2 | Platform | A phone block is answered here, by the platform's own code. Its answers are never cached, and the log says only that they were read. For a service, a fresh answer in this app's cache is returned without a request |
| 3 | Companion | The caller is the platform, by signature and package name. The values fit the same catalog again |
| 4 | Companion | The address is built in code from fixed hosts. HTTPS only, no redirects, no private or local addresses, no proxy, no cookies, a time and a size limit |
| 5 | Companion | Only the fields the catalog names go back, each checked for type and length. Text is made visible, as saved text is |
| 6 | Platform | Checks the answer again, saves it with its time, and writes one line in the app's request log |

The companion keeps nothing: no log of values, no cache, no app name. It is never told which app asked. The platform never passes health or location to it by itself. An app can: it may put a position into a forecast request, which is what it is for, and a hostile app could hide a health value in a search word. That is why the question names the services an app also uses.

### What a person is asked, and when
- **Before building.** The designer says what the app will use, in the agreed list: "Uses your sleep (30 days), your location and Weather (Open-Meteo)."
- **When adding the app.** The install screen lists the same, with the app's reason. Nothing is allowed yet.
- **At first use of a block**, from the open app. The platform draws the question (D-023), and only the app's call waits. The exact words are below. Android's own question follows when the platform itself has no permission yet.
- **One question at a time**, with the protection of the install screen: no windows of other apps on top, and no button works until the question has stood still for a moment and all of it was seen. Closing it counts as "Not now".
- **Not now** stays until the person switches it on. The app can't ask again by itself.
- **Notifications are never asked for by us.** See below.
- **The sentence about the internet becomes true for each app.** Today the install screen and the access screen say of every app: "It can't use the internet, your files or other mini-apps." That stays for an app without a service. For the others the platform writes it from the manifest: "It can reach only Weather (Open-Meteo) and Wikipedia. It can't reach anything else on the internet, your files or other mini-apps." An own address is named in full: "It can also reach api.example.org, which you approved."
- **Switching off:** each app's access screen gets one switch for each block, health types one by one, one for notifications, and the request log below them. Off takes effect at the next call.
- **Android knows only the platform.** Its grant covers every mini-app at once, so the grant for each app is ours.

### The exact questions
The platform writes every word except the app's name and the line after "The app says". Everything in them comes from the manifest and the catalog, never from the app's code.

**Health**

> **Let Sleep and weather read your health data?**
> ☑ Sleep ☑ Heart rate
> It gets a summary for each day: the last 30 days, and new days when you open the app.
> *Where it can go, one of the lines below.*
> *The app says:* "To compare your nights."
> **Allow** · **Not now**

**Location**

> **Let Run planner use your location?**
> ◉ Approximate, your area ○ Precise, your exact spot
> Only while the app is open.
> *Where it can go, one of the lines below.*
> *The app says:* "To find the forecast for where you are."
> **Allow** · **Not now**

**Where it can go**, in both:

| The app | The line |
|---|---|
| Uses no service | This app has no way to send it anywhere. |
| Uses listed services | This app also uses Weather (Open-Meteo). What it reads can be sent there. |
| Has an own address | No line about the address here: the question about sending follows on its own, once the address is allowed. The line about listed services is still shown when the app uses any, also when the address was refused or not asked yet. The security review found that a made-up address otherwise hid it |

**A listed service**

> **Let Run planner use Weather?**
> It asks Open-Meteo for the forecast. That sends a place or your position, and dates. Open-Meteo also sees your internet address.
> **Allow** · **Not now**

**An own address**

> **Let Club board connect to this address?**
> `https://api.example.org/v1/`
> Anything you save in this app can be sent there. We don't know who runs it or what they do with it.
> *Only when the app wasn't made on this phone, or is a remix:* Someone else chose this address.
> **Connect** · **Not now**

**An own address and private data**, always on its own

> **Let Club runs send your health data and location to this address?**
> `https://api.example.org/v1/`
> This app can read your sleep and your location. It may have saved copies, and those can be sent too.
> We don't know who runs this address. What was sent can't be taken back.
> **Keep them apart** · **Allow sending**

"Keep them apart" is the main button. The title and the second line name only the kinds this app has had. If access was switched off since, the line is: "This app has read your sleep before and may have saved copies."

These words carry much of the safety, so they are tried with a few people before release. The test: after reading, can the person say what could leave the phone, and where it would go?

### Notifications
The owner's choice (D-087): every mini-app can use notifications, as it can save items. There is no declaration and no question of ours for each app. Because nobody is asked, the limits carry the weight.

| Rule | What it means |
|---|---|
| **Android asks once** | For the platform, at the first moment any app really schedules something, never at first launch. If the person says no, apps get `PHONE_SETTING_OFF` and the platform says where to change it |
| **Quiet by default** | Each app has its own channel, without sound or a pop-up over other apps. The person can raise it in Android's settings |
| **Always named** | The title is the app's name, written by the platform. The app writes one line of at most 120 visible characters. It is marked as private, so a phone set to hide private notifications hides the words while it is locked |
| **Easy to stop** | A switch on the app's access screen. A long press on a notification leads to Android's settings for that app's channel, and from there to our access screen |
| **Limited** | At most 20 scheduled for an app, and at most 6 shown a day *(Proposed)*. More are dropped, and the log says so |
| **Only from the open app** | Scheduling works only from the visible screen. So an app added from the Playground schedules nothing before the person opened it, and a trial never does |
| **No app code** | A tap opens the app. Nothing of the app runs when the notification comes (D-077) |
| **Around a time** | A notification comes around its time: mostly within minutes, and up to an hour late on a phone that sleeps. Apps say "around 8" and never promise the minute. The platform asks for no right to exact alarms |
| **The saved row decides** | Android forgets every alarm at a restart, so the platform sets them again from its saved rows. When an alarm fires, the platform shows something only if the row still exists and the app may still notify |

**Three kinds:**

| Kind | Example | Release |
|---|---|---|
| At a time | "Run tomorrow at 7" on Friday evening | 1 |
| Repeating, daily or weekly | "How was your day?" every evening | 1 |
| **Depending on data** | "Rain tomorrow, move your run" or "2,000 steps to go" | 2, health in 3 |

**How the third kind works without app code.** The app declares a rule, and the platform checks it at the set time:

```json
{ "id": "rain", "at": "2026-07-16T19:00", "repeat": "daily", "text": "Rain tomorrow. Move your run?",
  "when": { "block": "weather", "operation": "forecast", "params": { "latitude": 52.52, "longitude": 13.4, "days": 2 },
            "value": "days[1].rainChance", "is": "at_least", "than": 60 } }
```

- One condition on one number, date or fixed word: from an operation the app is already allowed, or a count of its own saved items of one type for today ("nothing logged yet").
- The platform makes the call itself, through the same checks, limits and cache. At most 4 checks a day for an app.
- The words stay fixed. No value from outside is put into the text.
- Rules on listed services and on saved items come in release 2. A rule on health needs Android's permission to read health data in the background, so it waits for release 3. A rule on location stays out.
- The designer and the app builder use a notification where it helps the wish, and never to pull people back into an app. The instructions say so, and the benchmark has a wish that must come out without one.

### Health
- **Where it is.** Health Connect is [part of Android from version 14](https://developer.android.com/health-and-fitness/health-connect/get-started). On Android 12 and 13, which we still support, it is an app from the store. Where it is missing, the block answers `PHONE_UNSUPPORTED` and the platform offers the way to get it.
- **What the platform declares:** `android.permission.health.READ_STEPS`, `READ_SLEEP`, `READ_HEART_RATE`, `READ_EXERCISE`, `READ_WEIGHT` and `READ_DISTANCE`, a screen that explains the use (for `ACTION_SHOW_PERMISSIONS_RATIONALE`, with the alias for `VIEW_PERMISSION_USAGE` on Android 14), and a query for the Health Connect package. The library is `androidx.health.connect:connect-client` (Apache 2.0), pinned to a stable version.
- **What an app gets:** summaries, never raw samples. Steps for each day. Each night's sleep with its start, end and minutes. Heart rate as lowest, average and highest for each day. Exercise sessions with kind, start, minutes and distance. Weight for each day. The distance is a [type of its own](https://developer.android.com/health-and-fitness/health-connect/data-types) in Health Connect, so Exercise asks for two permissions.
- **Period.** Health Connect gives [30 days before the first grant](https://developer.android.com/health-and-fitness/health-connect/read-data), and everything after. Those 30 days count from Android's first yes to the platform, not from the yes to each app, so the platform itself gives an app at most the last 30 days before its own yes. We don't ask for the history permission, or in release 1 for reading in the background. An app that wants a year keeps what it reads as saved items.
- **Steps without a watch.** From Android 14 the phone [counts steps itself](https://developer.android.com/health-and-fitness/health-connect/features/steps) once any app may read them.
- **Test data in the emulator.** Unit tests use the library's [fake client](https://developer.android.com/health-and-fitness/health-connect/test/unit-tests). Emulator tests write their own records: only the test build declares the write permissions. By hand, the [Health Connect Toolbox](https://developer.android.com/health-and-fitness/health-connect/test/health-connect-toolbox) adds records.
- **Writing, later.** One write permission for each type, a question that shows the value, and Undo that deletes the record again, which Health Connect allows for an app's own records.

### Location
- **While the app is open only.** One position, or positions as the phone moves. Updates stop when the app is closed or covered.
- **Approximate by default.** It is accurate to [about 3 square kilometres](https://developer.android.com/develop/sensors-and-location/location/permissions). The person may choose precise for an app, and Android lets them give the platform only approximate, which then holds for all apps.
- **No Google library.** Android's own location service is enough, so open-source builds stay complete.
- **"No position yet" is a normal answer**, and every position comes with its age. With approximate access Android gives a new position only about every ten minutes. The app has to show both.
- **One provider for an app.** Android's providers blur the same place to different points. An app that could ask both would learn more than approximate allows, so the platform picks one for each app and keeps it.
- **Arrive at a place: no.** [Geofencing](https://developer.android.com/develop/sensors-and-location/location/geofencing) needs location "all the time" and a Google library. That grant would cover every mini-app. An app can show "you are near" when it is opened.
- **A recorded route, in release 2.** The one safe narrow form of background location: the person taps Start, the platform shows a lasting notification with Stop, records positions itself for at most 4 hours, and hands the route to the app when it is open again. No app code runs, and Android's "while in use" grant is enough because the recording starts from the open app.

### Another web service
The owner's choice (D-083): apps get the ready-made list, **and** any other web service that the person approves. Such an app shows the address first, and needs a separate yes before it may also use health or location. Briefly, the alternatives: a list alone is safest but can never hold every service, and any address approved once by whoever installs lets a shared app send a diary to its author.

The risk to bound: with a listed service an app sends typed values to a service we chose. With an address of its own, **anything the app holds can be put into the address it asks for**, and so reach that host. An AI wrote the code, so that can also happen by mistake. These rules are proposed to bound it:

1. **Fixed at build time.** At most 3 addresses, each `https://host/path/`, written in the manifest. The designer shows them in the agreed list before Build, and the phone shows them again at first use. An update that changes one asks again.
2. **Read-only.** `GET`, an answer in JSON of at most 100 KB, no key, no cookie, no redirect, no private address. The app adds only a path and a query of together at most 2 KB below the fixed address. The platform takes the address apart and builds it again, so that `..`, a user name, a port or an escaped slash can't lead out of it. An address with letters that look like others is shown in its plain technical form.
3. **A separate yes for private data.** An app with its own address may also declare health, location or, later, contacts, photos or the calendar. Then two things happen. The designer must say so in the agreed list. And on the phone a second question stands alone: "An own address and private data" above.

   "Keep them apart" leaves on what was allowed first and the newer one off. For an app that held private data before, the address stays off. The choice can be changed on the access screen.

   **The question comes whichever was allowed first, and the platform remembers.** An app can save a night's sleep as an item and send that copy later. So the platform keeps a mark for each app, "has held private data", with the kinds, from the first time a private block was allowed. The mark survives updates and switching the block off, and goes only when the app is removed. An app with the mark gets the second question before any own address works, also when an update adds the address a year later. In the same way an app whose address is already allowed gets it before a private block works.
4. **Made here, or asked in stronger words.** The phone records how an app arrived: made in Studio on this phone, from the Playground, or from a file. Every app gets the warning that what is saved in it can be sent there. For anything but "made here", and for every remix, the question adds: "Someone else chose this address." The Playground lists such an app only after we looked at the address, and never one that also holds a private block.
5. **Everything is logged** with the full address, and limited to 60 requests an hour.
6. **Its answers are outside text**, under the rules below.
7. **No assistant writes into such an app.** An assistant can read one app and save into another. Without this rule, a line in an answer from outside could make it copy a diary into the app with the address, which then sends it. So the gateway refuses every change by an assistant in an app that declares an own address, and its switch says why. The assistant may still read it.

What it still risks: the items a person typed into that app, and after "Allow both" their health or position, can leave to that host. The rules bound where it goes and make the person say yes knowingly. They don't stop it.

**Keys and sign-in, designed now and built in release 3.** A key or token belongs to one block or one own address. The person types it into a screen of the companion, which keeps it with the Android Keystore, as it already keeps the pairing token. The companion adds it to the request as a header, never in an address, and never hands it to the platform or the page. Sign-in uses the system browser with PKCE ([RFC 8252](https://datatracker.ietf.org/doc/html/rfc8252)). The catalog entry says `auth`: `none`, `key` or `signin`, and the grant shows whether an account is connected. Nothing in release 1 has to change for it.

### Which data may go where
Four kinds of data, and one rule for each place.

| Kind | In the app's page | Saved as items | Assistant on the phone | Older assistant on the computer (deprecated) | The builder and its cloud AI |
|---|---|---|---|---|---|
| **Numbers and fixed words from a listed service** | Yes | Yes | Like any item | Like any item | Stand-ins only |
| **Outside text**: places, titles, facts, anything from an own address | Yes, as text, never as markup | Yes | Read as data. The app is marked as holding outside text | The same | Stand-ins, or the shape of one answer with made-up values |
| **Health and location**, and every item of an app that has held them | After the grant | If the app saves them | With the app's normal assistant access. It never leaves the phone | **Never** (D-084) | **Never.** Made-up values only |
| **What the person typed** | Yes | Yes | As today | As today | Only what they say in the making chat, as today |

- **The assistant can send nothing out itself.** A tool in the hidden page gets saved data only. Every block call from it is refused, and no question can appear there. The same holds for a page that only draws a tile (D-060). A warning in a prompt is not a defense ([design patterns](https://arxiv.org/html/2506.08837v3), [CaMeL](https://arxiv.org/abs/2503.18813)).
- **It must not carry data to an app that can.** The assistant may read one app and save into another, in one request or in the next. Two rules in the gateway close that. No assistant changes an app with an own address, see above. And once an assistant has read an app with the private mark, whatever other app it changes in the same conversation gets the mark too. What is left: a wrong change, which Undo takes back, and words that a hostile app sends to a listed service.
- **The older assistant on the computer gets nothing of a private app.** It is deprecated, but its code still exists. Whatever it reads leaves the phone through the companion, to the computer and its cloud AI. So for an app that has ever held private data the door it uses answers as if the app weren't installed: no tools, no items and no changes. There is no switch (D-084). The mark is the same one as above, and it covers the whole app, because a saved copy can't be told from the rest. The phone's own assistant keeps its reading on the phone: the companion's panel gets only its answer and must neither keep nor send it, and a notice there leaves out the names of a private app's items.
- **The platform can't follow a value once an app saves it.** So the rules are set for the whole app, from its manifest: an app that declares health or location is a private app, and an app with a text-returning operation or an own address is an outside-text app. When sending blocks arrive, a request that read an outside-text app can't send without confirmation.
- **The builder sees only made-up values.** It builds without a network, from the catalog and its stand-ins. Screenshots in the checks show stand-in data. For an own address, the builder's service on the computer fetches one answer when the person agrees, keeps its field names and types, and replaces every value before the AI sees it. Saved items of a private app are never sent to the builder when an app is changed.

### Where the fetching happens
**The paired computer** as fetcher keeps secrets off the phone, but fails when the computer is off and moves values through it. **Internet inside the platform app**, in its own process, leaked everything in the test behind D-033. The companion works with the computer off and keeps Android's own block on generated code. Comparable products that trusted generated code or configuration were breached that way ([CVE-2025-48757](https://nvd.nist.gov/vuln/detail/CVE-2025-48757), [Base44](https://www.wiz.io/blog/critical-vulnerability-base44)).

### What stays unsafe
- **A service sees what is sent**, with the phone's address: a rounded position, a search word. A hostile app can put saved words into a search or hide a little in numbers. Limits bound it, the log shows it, and it reaches only that service.
- **An own address can receive whatever its app holds**, as said above.
- **A listed service can receive a health value too**, if a hostile app hides it in a search or a position. It then reaches only that service.
- **The companion sees every request and answer.** This widens what passes through the online app (D-048). A bug there is a bug in an app with internet.
- **A private app can show health values to whoever holds the phone**, also in its tile's picture and in its notifications, and save them where the phone's assistant reads them. Its answer about them is shown in the companion's panel, an app with internet.
- **Outside text can reach the assistant** through saved items.
- **A notification's words are written by the app**, and nobody was asked first. The title is always the app's name, but the text can mislead.
- **One Android grant for all mini-apps.** Once Android gave the platform location or health, only our own check stands between that data and each app. If it has a bug, an app reads what another was allowed.
- **A service can be wrong or gone.** We use ordinary HTTPS certificates and don't pin them.
- **Stand-ins prove our code, not the service.** One live call by hand for each operation is needed before a release.
- **Both apps trust one signing key.**

## Contracts

### Catalog
`schema/catalog.json` is the one description of every block. The platform, the companion and the builder all read it. It holds no address: hosts are named for the person and for a test, and the request itself is code.

| Field | Meaning |
|---|---|
| `blocks[].name`, `kind`, `title` | `weather`, `service` or `phone`, "Weather" |
| `service`, `hosts`, `credit`, `auth` | For a service: "Open-Meteo", the hosts for the question and the test, the credit the app must show, and `none` for now |
| `private` | True for health, location and later contacts, photos and calendar |
| `consent` | A number. When it goes up, every grant for the block asks again |
| `operations[].name`, `says` | `forecast`, and one platform sentence for the question: what is sent or read |
| `operations[].params`, `result` | JSON Schemas in the manifest's own subset, both with `additionalProperties: false`. A value marked as a position is rounded as the entry says |
| `operations[].text` | True when the answer holds text from outside |
| `operations[].live` | True when it keeps sending, such as a moving position |
| `operations[].freshFor`, `usableFor`, `perHour`, `perDay` | Seconds an answer is served from the cache, seconds it may still be shown offline, and live requests for each app |

The limits of all apps together stay under each service's own. One phone is one address to a service.

### Manifest, format 2
`formatVersion` may be 1 or 2. Format 2 allows up to 12 items in `access`, of three shapes. The builder writes format 2 only for an app that needs a block, so today's apps don't change, and an older platform refuses what it can't run. Notifications need no item.

```json
"access": [
  { "capability": "records", "reason": "Keeps your nights." },
  { "capability": "block", "name": "health", "operations": ["sleep", "heart_rate"], "days": 30, "reason": "To compare your nights." },
  { "capability": "block", "name": "weather", "operations": ["past_days"], "reason": "Shows how warm each night was." },
  { "capability": "web", "addresses": ["https://api.example.org/v1/"], "reason": "Loads the fixtures." }
]
```

- `name` and every operation must be in the catalog. Otherwise the package is refused with `PACKAGE_BAD_MANIFEST` and "needs a newer version".
- A block appears once. `reason` is one line of visible text.
- `web` beside a block marked `private` is allowed, and leads to the second question.
- `openWorldHint` on a tool still has no effect. It is kept for D-075.

### Bridge
New JSON-RPC methods on the bridge that `records/*` uses. All answer only on the visible screen.

| Method | Params | Result |
|---|---|---|
| `access/list` | none | `access`: `name`, `operations`, `state` (`allowed`, `off`, `not_asked`), and whether notifications are on. Never asks |
| `blocks/call` | `block`, `operation`, `params` | At once: `ticket`. Later, in `notifications/blocks/answer`: `data`, `fetchedAt` (milliseconds), `stale`, or the refusal. For a `live` operation the ticket is also its `watch` |
| `blocks/stop` | `watch` | `watch` |
| `web/get` | `url`, below a declared address | At once: `ticket`. Later: `data`, `fetchedAt`, `stale`, or the refusal |
| `notifications/set` | `id` (chosen by the app), `text` (1 to 120 visible characters, one line), `at` (local time, `2026-07-16T20:00`), `repeat` (`none`, `daily`, `weekly`). From release 2 also `when` | The notification with `nextAt`. The same `id` replaces |
| `notifications/list`, `notifications/cancel` | none, or `id` | `notifications`, or `id` |

- A live operation sends `notifications/blocks/event` with `watch` and `data` until it is stopped, the page closes or the app is covered. At most 2 run at once.
- **Late answers have their own way back.** The page's messages are handled in order, one at a time, and its request numbers start again at 1 after a reload. So a block call can't wait in that line, and a late answer can't be matched by the request number. The platform answers the call at once with a `ticket`: random, made by the platform, and good for one load of the page. The answer follows as `notifications/blocks/answer` with that ticket, sent to the page object that came with the request and never to whichever page listens now. In test 8 a reloaded page otherwise got the old page's answer under its own request number. The ticket always goes first. When the page loads again, the platform cancels what was waiting, and the kit drops any ticket it doesn't know. At most 4 tickets may wait for one page. A fifth call is refused. Closing the page or removing the app cancels them, and before an answer is handed over the platform checks the right, the app's version and the mark again.
- A waiting question holds only its own ticket. Records calls go on.
- A call ends 10 seconds after the person has answered, or after it was made if nothing had to be asked. Values are at most 2 KB, and an answer at most 64 KB, or 100 KB from an own address.
- Offline, an answer younger than `usableFor` is returned with `stale: true`. In release 1 nothing is fetched in the background.

Operations of the first phone blocks:

| Block | Operation | Values in | Answer |
|---|---|---|---|
| `location` | `current` | `accuracy` (`approximate`, `precise`) | `latitude`, `longitude`, `accuracyMeters`, `at`. Rounded to 2 decimals unless the person allowed precise |
| `location` | `watch` (live) | `accuracy`, `everySeconds` (5 or more) | The same, as events |
| `health` | `steps`, `heart_rate`, `weight` | `from`, `to` (days, within the allowed period) | One entry for each day |
| `health` | `sleep`, `exercise` | `from`, `to` | One entry for each night or session |

Refusals use the existing shape, code `-32000` with `data.reason`:

| Reason | When | What the app should do |
|---|---|---|
| `APP_ACCESS_MISSING` (exists) | A block that is not declared in the manifest | A bug. The checks catch it |
| `ACCESS_OFF` | The person said "Not now" or switched it off: a block, a health type, or this app's notifications | Say so, and where to turn it on |
| `NEEDS_SCREEN` | Called from a tool in the hidden page | Use saved data instead |
| `PHONE_SETTING_OFF` | Android's own permission or switch is off: notifications, location, Health Connect access | Show the platform's message |
| `PHONE_UNSUPPORTED` (exists) | This phone has no Health Connect or no such sensor | Say so |
| `OFFLINE` | No network, and nothing usable in the cache | Say so, offer to try again |
| `SERVICE_FAILED` | The companion is missing or older, or the service gave an error, a redirect, too much or something unreadable | The same |
| `LIMIT_REACHED` (exists) | A limit, with `data.retryAfterSeconds` | Wait. Never retry in a loop |
| `INVALID_INPUT` (exists) | Values don't fit the catalog | A bug |

### The grant
One row for each app and block. No row means not asked. Notifications have no grant, only a switch that starts on.

| Field | Meaning |
|---|---|
| `appId`, `block` | The key. An own address is the block `web` |
| `state` | `ALLOWED` or `OFF` |
| `operations` | Those the person allowed. For health, the types they ticked |
| `choice` | For location: `approximate` or `precise` |
| `consent` | The catalog's number when the person answered. A lower number than the catalog's counts as not asked |
| `decidedAt` | When |

Beside it, for each app: how it arrived (made here, Playground or file), whether it was opened yet, the mark "has held private data" with its kinds, and the answer to the second question (`apart` or `both`), the cache, the request log (the last 50 calls: time, operation, outcome, and for a service the values sent) and its notifications with today's count. All in the platform's database, which is offline.

In `core`, small interfaces keep Android out of the rules: `Broker` (sends one request), `PhoneBlock` (answers one phone block), `Notifier` (schedules and shows) and `Asker` (shows the question). The gateway owns the grants and the limits, and tests use fakes.

### Between platform and companion
Today only the companion calls the platform. This is the first call the other way, so it gets its own door, in the module both apps already share.

```aidl
package dev.miniapp.connections.door;

interface IConnectionsDoor {
    /** ConnectionsDoor.VERSION. Never change or remove this method. */
    int version();
    /** request is {"block","operation","params"}. Exactly one reply. */
    oneway void call(String requestId, String request, IConnectionReply reply);
    /** request is {"url","addresses"}. The companion checks the address again. */
    oneway void get(String requestId, String request, IConnectionReply reply);
    oneway void cancel(String requestId);
}
oneway interface IConnectionReply {
    /** {"status":"ok","data":{...}} or {"status":"offline"|"failed"|"limited","retryAfterSeconds":60} */
    void onReply(String reply);
}
```

- The platform defines the signature permission `USE_CONNECTIONS` and holds it, as it does for opening Studio. The companion's `ConnectionsService` requires it and checks the caller again by signature and package name. That second check is required: an app that defined the permission before the platform was installed passes Android's check, and only the companion's own check refused it in test 3. Such an app also stops the platform from being installed, and the README says so.
- The platform binds only to the named class, only after it found the companion signed like itself, and unbinds when the app's page closes.
- A request holds no app name or id. A `call` is at most 64 KB each way, a `get` answer at most 100,000 characters, the limit the other door has. Android gives [1 MB to everything on its way between two apps](https://developer.android.com/reference/android/os/TransactionTooLargeException), so the companion hands over one answer at a time.
- A different `version()`, or an operation the companion doesn't know, is `SERVICE_FAILED` with "Update MiniApps and MiniApps Assistant to the same version."
- The platform still must not gain `INTERNET`. The build check for that stays, and every new library is run through it.

### Stand-ins
Every operation has a stand-in, so that no check, test or benchmark ever goes live or reads real health data.

- `schema/stand-ins/<block>.<operation>.json` holds named cases: `ok` (used for any valid values), `empty`, `offline`, `limited`, `failed`, and `hostile` (the longest allowed values and a line that tries to give orders). Days are written as `$today-1` and filled from the clock.
- **Builder:** the fake gateway answers the new methods from these files. A scenario may set `"access": "refused"` or `"weather": "offline"`, and gets the steps `answerAccess`, `expectNotification` and `moveTo` (a position). For an own address the app's scenarios carry the made-up answers.
- **Checks, whatever the scenarios say:** the app is opened with access refused, with only some health types allowed, with notifications off, offline with an empty cache, at the limit and with the `hostile` case. It must say in words what is wrong, keep what was typed and still show saved items. A screen that shows fetched data must show its age when `stale` and the catalog's `credit`.
- **Emulator tests:** the companion's test build answers from the same files and has no web client. Notifications run against a fake clock, location against a set position, health against records the test wrote.
- **Playground trial:** a trial runs on the stand-ins. It asks nothing, sends nothing, reads nothing real and schedules nothing.
- `builder/contract/bridge-examples.json` gets sessions for every method and refusal. The fake gateway and the Kotlin gateway both run them.

### Removal, updates and the hidden page
- **Removing an app** (D-068) also deletes its grants, cache, request log and notifications in the same transaction. Its alarms, shown notifications, notification channel and running watches go right after, through `KeptForApps`, and again at the next start if that was interrupted.
- **Android's own grants stay**, because other apps may need them. When the last app that used a health type or location is removed, the platform says that the grant can be taken back in Android's settings.
- **Restart and clock changes:** alarms are set again from the database after a restart of the phone, an update of the platform and a change of time or time zone.
- **An update that adds** a block, a health type or an address: the install screen names it as new, and it asks at first use. Existing grants stay. A longer health period or a changed address asks again.
- **An update that drops** one: its grant and cache are deleted. The mark "has held private data" stays, because the saved copies stay.
- **Any change to `access`** already turns the assistant's access off until the person allows it again (D-053). That stays.
- **The hidden page** gets a session marked as a tool run. Every new method answers `NEEDS_SCREEN` there, and in a page that draws a tile. The session decides this, not the page. Its page already refuses every permission, file chooser and dialog.

## Work parts

**The base**, once:

| Part | What | Files | Tests written first |
|---|---|---|---|
| **1. Contracts** | The catalog and its schema, manifest format 2, the stand-in form, bridge examples, the door | `schema/manifest.schema.json`, `schema/catalog.json`, `schema/stand-ins/`, `builder/contract/bridge-examples.json`, `assistant/door/`, new module `catalog/`, `settings.gradle.kts` | Every stand-in fits its `result`. Format 1 manifests still pass. Unknown names fail |
| **2. Rights** | Grants, the question's rules, limits, cache, log, the new bridge methods, live operations, notification rules and limits, the tool-run mark, private apps hidden from the assistant door | `core/`: `Manifest.kt`, `Bridge.kt`, `AppSession.kt`, `Gateway.kt`, `Store.kt`, `Refusal.kt`, new `Access.kt`, `Blocks.kt` and `Notifications.kt`, the fakes | Undeclared, not asked, off, part of the types, hidden page, each limit, the daily notification limit, an app that was never opened, cache ages, tickets that don't block records and don't survive a reload, the mark that survives updates and switching off, the second question in both orders, updates, removal, a raised `consent`, a private app hidden from the assistant door, an assistant that tries to change an app with an own address, the mark that follows what an assistant copied, a right that goes off while a call waits |
| **3. Broker** | The service, the caller check, the guarded web client, the test build's stand-in broker | `companion/`: manifest, new `connections/` package, `src/isolation/`, `src/test/` | A stranger is refused. Redirect, plain HTTP, private address, slow and oversized answers. Only declared hosts are asked. Nothing is written to disk or the log |
| **4. Platform base** | Tables and migration, binding to the companion, the question, switches and log, install screen lines, trial stand-ins, how an app arrived, alarms, channels and the shown notification | `app/`: `AndroidManifest.xml` (`USE_CONNECTIONS`, `RECEIVE_BOOT_COMPLETED`, receivers), `data/`, new `blocks/` and `notifications/` packages, `ui/AccessScreen.kt` and `install/InstallSheet.kt` (also the sentence about the internet), `ui/AppScreen.kt`, new `ui/AccessSheet.kt`, `install/`, `playground/Trials.kt` | In the emulator on stand-ins: allow, not now, switch off, a notification shown quietly and tapped, removal leaves nothing, restart sets alarms again. The network isolation tests pass unchanged, also while the platform holds location and health access, and a hostile page with every grant reaches no listener |
| **5. Builder base** | Format 2, the fake gateway, kit helpers and instructions made from the catalog, checks, scenario steps, listing and card | `builder/src/manifest.ts`, `gateway/fake.ts`, `compat.ts`, `check.ts`, `browser/scenario.ts`, `simulator/`, `listing.ts`, `versions.ts`, `playground/card.ts`, `mockup/chat.ts`, `service/studio.ts`; `builder/template/`: `AGENT.md`, `DESIGN.md`, `MOCKUP.md`, `PLAN.md`, `src/kit/` | A scripted app passes. An app that hides a refusal, ignores offline, omits the credit or uses something it didn't declare fails. The agreed list and `access` must match |

**Then one small part for each block.** Each touches only its own files:

| Block part | Files |
|---|---|
| A phone block: location, health | One catalog entry and its stand-ins. One class in `app/…/blocks/` that implements `PhoneBlock`. Its permissions in `app/AndroidManifest.xml`. For health also the explaining screen and the library in `gradle/libs.versions.toml`. Its emulator test |
| A service block: each of the eleven | One catalog entry and its stand-ins. One connector class in `companion/…/connections/` and one saved real answer for its test |
| Other web services | `web/get` in `core/`, `get` in the companion, the second question in `app/`, the shape-only sample in `builder/src/service/`. Reviewed on its own, last |
| Every block | One wish in `builder/src/benchmark/briefs.ts`, after part 5 |

**What makes the next block cheap.** The catalog entry is the only description. From it come the manifest check, the words of the question, the row in the access screen, the line on the install screen, the limits, the cache, the builder's instructions, the designer's list, the typed helpers in the kit and the checks that run every refusal. There is one bridge method for all blocks. So a new service is an entry, some stand-ins and one class of about a hundred lines, and a new phone block is the same plus its Android permission.

**Order.** Part 1 first, by one person, with the entries for weather and health as the examples. Then parts 2, 3 and 5 in parallel, each against the contracts and fakes. Part 4 starts on fakes and finishes when 2 and 3 land. The block parts start as soon as part 1 is in, and all run in parallel. Other web services come last. Part 5 and the benchmark wishes wait for the other branches that change the builder to merge, whatever else is ready. An independent reviewer reads parts 2, 3, the manifest and binding in part 4, the health and location blocks, and other web services. No test runs or merging by the writers: the lead runs the gate once at the end.

**Last:** the four experiences with real AI, added to the emulator with the real companion and network, and one live call by hand for each operation. This costs money and is asked for first. Then the decisions and progress go into the architecture page.

**What the builder learns** (part 5):
- **Designer:** a short list made from the catalog of what apps can use and what the person will be asked. It names the uses in the agreed list, shows an own address in full, draws with made-up data, and says plainly what no app can do.
- **App builder:** "What mini-apps cannot do" shrinks to what is still true. A section made from the catalog covers declaring `access`, the helpers, every refusal, showing age and credit, working with only some health types, and never retrying in a loop. Notifications are for what the wish needs, never to pull people back. Values the assistant should know are saved as items.
- **Listing and Playground:** the listing gains `uses`, taken from the manifest and never written by the AI. The card shows it to people and it is not embedded.
- **Benchmark:** the ten experiences, one wish that must come out without any notification, and two that must still be declined or reshaped.

New libraries: only `connect-client`. The web client is OkHttp, already pinned. Alarms, notifications and location are Android's own.

## Test before building
Small throwaway tests, each with a clear result. Tests 1 to 8 are from the first draft and are under way.

| # | Question | Pass | Fail |
|---|---|---|---|
| 1 | Can the platform, without internet, get a live answer through a bound service of the companion when the companion was never opened, was swiped away, or the phone just restarted? | An answer within 5 seconds in all three | A hang, a crash, or Android refusing the binding |
| 2 | The same with Data Saver on and with the companion's battery use restricted | An answer, or a clear `OFFLINE` in time | A hang |
| 3 | Is the wall still whole with the door in place, **while Android has really given the platform location and the health reads**? A control run, in a test build that does have internet, must first show that the listener can be reached. The hostile page of `spikes/internet-isolation` runs with no grant of ours. It tries the network, the browser's own location, sensors and permission requests, and every new bridge method. A third app defines the permission first and tries to bind | No connection at any listener. No position, health value or sensor reading in the page. The third app is refused | Anything else |
| 4 | Does the guarded web client refuse a redirect to another host, to plain HTTP and to `127.0.0.1`, a name that resolves to a private address, a 10 MB answer and a slow one? | Each refused in time, and the second host never contacted | Any byte reaches it |
| 5 | Do notifications come in the emulator: with the platform swiped away, after a restart, and never after the app is removed? How late in deep sleep? | 5 of 5 within 10 minutes while the phone is in use. Nothing after removal. The sleep delay is written down for both kinds of inexact alarm, and the better one is used | A missed one, or one after removal |
| 6 | Does each of the eleven services answer as its catalog entry expects, one call each by hand? Do the terms allow this use where the table above says "to confirm"? | The answers map to `result`, and the terms allow it | A field is missing, or the terms forbid it: that service is dropped |
| 7 | Can a page fake or tap through the question? It draws a look-alike, floods the bridge and holds an overlay | A grant only from a tap on the platform's own button | A grant any other way |
| 8 | Do late answers reach the right page while 200 records calls are in the queue, and after a reload in the middle? | Order of records kept, every answer matched by its ticket, the page not stopped, and no answer from before the reload accepted after it | The page is stopped, an answer is lost, or an old answer is taken for a new request |
| 9 | **Health in the emulator.** On an Android 14 or newer image: can a test write sleep, steps, heart rate, exercise and weight, grant the read permissions without a hand, and read the daily summaries back? What does an Android 13 image without the Health Connect app answer? | The summaries match what was written. The older image gives a clean "not available" | No way to grant or seed without a hand, or a crash |
| 10 | **Does the health library keep the wall?** The platform's merged manifest with `connect-client` | No `INTERNET` and no permission beyond the six reads (five types and distance) | Anything more |
| 11 | **Location in the emulator.** With a set position: does Android's own service answer within 10 seconds without a Google library, give a rounded position when only approximate was granted, and stop sending when the app is covered? | All three | No fix without the Google library, or updates after the app is covered |
| 12 | **Is the shape enough?** Given only field names, types and made-up values of one real answer, can a scripted app builder produce an app that then works on the real answer? | Yes for three different public APIs | It needs real values to get it right |
| 13 | **One address for all.** With four apps using the same service at their limits, do we stay under the service's own limit for one address? | Yes for every service, by the numbers in the catalog | A service would block the phone |
| 14 | **A quiet channel and the way back.** Is a new channel silent and without a pop-up, and does a long press lead through Android's settings to a screen of ours for that app? | Both, on Android 12 and on the newest image | Sound or a pop-up by default, or no way back |
| 15 | **A check in the background** (for release 2). From an alarm, with both apps closed: can the platform fetch a forecast through the companion and decide whether to show a notification? | An answer within a minute, 5 of 5, also after a restart | Android refuses the binding or the network from the background |

A failure of 1 or 2 changes the design: the companion would need a visible notification while it fetches. A failure of 3 or 10 stops the plan. A failure of 9 moves health tests to a real phone. A failure of 12 means the person must paste a sample answer themselves. A failure of 15 limits data rules to saved items.

## What the tests found
Tests 1 to 10 ran on one Android 17 emulator on 2026-12-24, and test 4 on the computer. Each defense had a control beside it with the defense switched off. Nothing ran on a real phone. The test code and its report are in `spikes/connections/`.

| # | Result | What it changed here |
|---|---|---|
| 3 | The network wall and the location wall hold, also while the platform held precise location and health access. **Motion sensors, the battery level and the kind of network are readable by a page today**, without any permission | The page rules close them before location is added: `accelerometer`, `gyroscope` and `magnetometer` in `Permissions-Policy`, and `navigator.getBattery` and `navigator.connection` removed. An emulator test with a control goes with it |
| 3 | An app that defined our permission first gets past Android's check on the companion | The companion's own caller check is required |
| 1, 2 | The companion answered in under a second in every state: never opened, swiped away, force-stopped, with Data Saver and with restricted battery use. Ten seconds after a restart the first call was `offline` | No notification while fetching. An `offline` answer is never saved, and the app offers "try again" |
| 4 | Every attack on the web client was refused, and got through with its defense left out. OkHttp never asks its resolver about a host written as numbers | The companion can reach the home network (`ACCESS_LOCAL_NETWORK`). So its client refuses private, loopback and link-local addresses itself, hosts written as numbers included, before any call. The time limit is one limit for the whole call |
| 5 | Five of five reminders came 31 to 98 seconds late. In deep sleep one kind of alarm came, late, and the other waited for the phone to wake. Neither kind is enough alone | "Around a time". The pair of both kinds is used only after its own test, with clock changes and repeats |
| 7 | A look-alike question granted nothing. A touch 0.16 seconds after the question appeared would have granted, and so would Enter with the button in focus | The question ignores early touches and its buttons take no keyboard focus. Only a stand-in was tested, so the real sheet gets its own test, also under another app's overlay |
| 8 | 200 records calls stayed in order beside 4 waiting calls. After a reload the old page's answer reached the new page when it went to the last page seen | Late answers go to the page object that asked |
| 9 | Health Connect works without internet and without a Google account. Reading stops when the app leaves the screen. By default it reaches 30 days back | A screen that explains the use must be declared. An answer may hold fewer days than asked |
| 10 | Location works without internet. Approximate often answers "no position" | See "Location" |
| 6 | Weather fits the catalog. **Rates don't:** version 1 of Frankfurter is deprecated, and version 2 gives each rate its own date | See the list of services. The credit Open-Meteo asks for is a link, which a page can't open, so the platform shows it on the app's details. Open-Meteo's terms cover the place search only by implication: open |

Not proven: everything on a real phone, how long a sleeping phone holds a reminder back, clock and time zone changes, the real question sheet, overlays of other apps, and tests 11 to 15.

## Acceptance criteria
- [ ] The four first experiences each become an app that runs in the emulator: real forecasts and facts, seeded health data, a set position and a real notification.
- [ ] Nothing is read or sent before the person tapped Allow for that block in that app.
- [ ] A person can allow sleep and refuse heart rate, and the app works with that.
- [ ] After "Not now", the app works with a clear message and can't bring the question back.
- [ ] A switch turned off stops the next call, the next notification and a running watch.
- [ ] An app can schedule a notification without any question of ours. It is silent, carries the app's name, and stops after the daily limit.
- [ ] An app that was never opened, and a trial, schedule nothing.
- [ ] Location stops when the app is closed or covered.
- [ ] A hostile app with every grant of ours reaches no host outside the catalog and its approved addresses. The existing isolation tests pass unchanged.
- [ ] While Android has given the platform location and health access, an app without our grant gets no position and no health value, through the bridge or through the browser.
- [ ] An app that once held health data gets the second question before an address added by a later update works, also after health was switched off.
- [ ] An app with its own address reads no health or location before the second question was answered with "Allow both".
- [ ] A tool in the hidden page gets `NEEDS_SCREEN` for every new method.
- [ ] The older assistant on the computer gets nothing from a private app, not even its name.
- [ ] No assistant can change an app that has an own address. An app that an assistant copied private items into carries the mark.
- [ ] Every question shows the exact words of this plan, and no app can change them.
- [ ] Redirects, private addresses, oversized and slow answers are refused.
- [ ] Removing an app leaves no grant, cache, log line, alarm, notification or channel.
- [ ] An update that adds a block or a health type asks for it and keeps the other grants.
- [ ] The builder's checks and the benchmark make no network request and read no real health data or position.
- [ ] The install and access screens never say "can't use the internet" of an app that has a service or an address. They name what it can reach.
- [ ] The platform app still has no `INTERNET` permission.

## Out of scope
- Everything under "Release 2", "Release 3" and "Refused".
- A hosted gateway, webhooks and refreshing data in the background.
- Changing the parked phone assistant, beyond the hidden page's rule and the mark on outside text.
- Release through an app store, with the questions named above.

## Open product questions
The owner has already chosen the ready-made list plus other web services with a separate yes for private data (D-083), and notifications for every app (D-087). Both open questions were answered on 2026-12-24. Everything else was decided by the lead and is listed below.

1. **Under which name do we call the listed services, and may we use those that are free only for non-commercial use?** Several services want a contact, and Open-Meteo and Transitous are free only for non-commercial or open-source projects. Options: A (the project's public repository address as the contact and nothing personal, and those services replaced if the project ever earns money), B (only services that allow commercial use: rates, art and whatever test 6 clears, so no weather at first). **Recommendation:** A. Each service is one class, so replacing one later is cheap.
   → *Answer:* A.
2. **May health and location that an app saved reach the older assistant on the computer, and so its cloud AI?** Options: A (after a switch for each app), B (like any other saved item), C (never).
   → *Answer:* C. The owner calls that assistant a deprecated implementation, so nothing is built for it.

## Decisions

Proposed unless the status says otherwise.

| # | Decision | Rejected | Why |
|---|---|---|---|
| **D-070** · **Accepted**, owner, 2026-12-24 (names and free terms; the rest by the lead) | Listed services go through the companion app, from a catalog the platform owns, called under the project's public repository address | The paired computer as the fetcher. Internet in the platform app. Only services free for commercial use | Generated code never picks a destination, and Android keeps it offline. It works with the computer off |
| D-071 | Release 1 is the base with notifications, location, health reading, eleven listed services and other web services | The narrow first draft: reminders, weather and rates. Everything at once | The owner asked for experiences around health, location and the internet. Photos need a file store first |
| D-072 | Blocks are items in `access`, in manifest format 2 | A separate list beside `access`. Stretching format 1 | `access` is already what the person agrees to and what an update is compared by |
| D-073 | A block asks at first use, for each app, on the visible screen. "Not now" stays until the person switches it on. Notifications are not asked for (D-087) | Allow everything when the app is added. Let apps ask again | It follows Android's habit, and an app can't nag |
| D-074 | A tool in the hidden page gets saved data only | Let read-only tools fetch or read the phone | The assistant then has no way to send anything out |
| D-075 *(owner, before the first sending block)* | What can't be undone outside the phone is shown in full and confirmed first | Send at once, as D-036 does for saved changes | D-036 rests on Undo. Where there is none, D-021 applies again |
| D-076 | Weather, air and places come from Open-Meteo, behind one class each | MET Norway. A paid plan now | No key and no account. Replaced if the project earns money |
| D-077 | Mini-app code never runs in the background. A notification is fixed words that the platform shows | Run the app's code at the notification's time | It keeps one page at a time (D-020) and can't be used to work unseen |
| D-078 | Every operation has a stand-in. Checks never go live, and the builder and its cloud AI see only made-up values or the shape of an answer | Record live answers during a build | Checks stay free and repeatable, and no health value, position or stranger's text reaches the builder |
| D-079 | An update asks only for what is new, and keeps the other grants | Ask for everything again after every update | Fewer questions that people stop reading |
| D-080 | Answers are cached for each app, with their age, and shown when offline | One cache for all apps. No cache | An app must not learn what another one asked |
| D-081 | Health is a block: read through Health Connect, by type, as daily summaries, for the 30 days Android gives and what follows, only while the app is open | Refuse health. Raw samples. The history permission | It is what the owner asked for. Summaries are enough for these apps and keep the amounts small |
| D-082 | Location only while the app is open, approximate unless the person chooses precise. No arrive-at-a-place alerts. A recorded route started by the person comes in release 2 | Location all the time. Geofences | One Android grant covers every mini-app, so "all the time" is too much. A person-started recording with a lasting notice is the narrow safe form |
| **D-083** · **Accepted**, owner, 2026-12-24 | Apps get a ready-made list of services, and any other web service the person approves. Such an app shows the address first, and needs a separate yes before it may also use health or location | The list only. Any address approved once by whoever installs | A list can't hold everything, and the person should know where their data can go |
| **D-084** · **Accepted**, owner, 2026-12-24 | The older assistant on the computer gets nothing of an app that has ever held health or location, and no switch is built for it | A switch for each app. Treat them like any item | That assistant is deprecated. The assistant on the phone reads them without anything leaving |
| D-085 | One catalog and one bridge method for every block | A method and hand-written instructions for each block | Adding a block must not touch the bridge, the builder or the screens |
| D-086 | Keys and sign-in tokens live in the companion, tied to one block or address, and are added there | In the platform app. In the page | The page never sees a secret, and the companion already keeps one in the Keystore. Built in release 3 |
| **D-087** · **Accepted**, owner, 2026-12-24 | Notifications are part of every mini-app, like saved items: no declaration and no question for each app | A block that each app declares and the person allows | The owner: "Obviously notifications will be something that is provided by default" |
| D-088 | How D-083 and D-087 are made safe. An own address is fixed at build time, read-only, logged, and asked in stronger words when the app comes from someone else. No assistant writes into an app that has one, and the private mark follows what an assistant copies. Notifications are quiet, named, limited to 6 a day, switched off per app, and only scheduled from the open app. Notifications that depend on data are one declared rule that the platform checks, from release 2 | Let apps write and send to their address. Sound by default. App code that decides in the background | Nobody is asked about notifications and anything can go to an own address, so the limits carry the weight |
| D-089 | What the emulator tests changed, on 2026-12-24. The page rules also close motion sensors, battery level and network kind. Late answers go to the page object that asked. A notification comes "around" a time, with no right to exact alarms. An `offline` answer is never saved. "No position yet" and a position's age are normal answers, and an app gets one location provider. The platform shows a service's credit link. Rates use Frankfurter version 2 with a date for each rate, or wait | Leave the sensors open. Exact alarms. Treat no position as an error | Each was measured, with a control, in `spikes/connections/` |

## Risks
- **Two apps to install.** A service block fails without the companion. The message says so.
- **Health Connect is empty for many people.** Without a watch or a tracking app there is little but phone steps. Apps must say so kindly, and the designer should ask what the person tracks.
- **More questions for the person.** Up to three for one block: ours, Android's, and Health Connect's. If that tires, the answer is clearer questions, never a silent default.
- **Notifications without a question can annoy.** Quiet channels and the daily limit are the guard. If apps still nag, the limit goes down, and the builder's instructions get stricter.
- **Late notifications.** "Around the time, up to an hour late on a sleeping phone" goes into the app builder's instructions, so that no app promises the minute.
- **A service changes, limits us or changes its terms.** Apps show stale data and then an error. The catalog needs an owner who watches it, and eleven services are eleven things to watch.
- **The shared address.** Every phone is one address to a service, but a popular app is many phones. A service may ask us to stop.
- **An assistant that only reads some apps.** People may wonder why it can't add to an app with an own address. The switch says why. Loosening it needs a way to follow data through a conversation.
- **People say yes.** The second question for an own address beside health is only as good as its words. It needs a try with real people.
- **Store policy** may narrow health, location and interpreted code if the platform ships through a store.

## Sources
[Health Connect: get started](https://developer.android.com/health-and-fitness/health-connect/get-started) · [reading data](https://developer.android.com/health-and-fitness/health-connect/read-data) · [steps](https://developer.android.com/health-and-fitness/health-connect/features/steps) · [unit tests](https://developer.android.com/health-and-fitness/health-connect/test/unit-tests) · [Toolbox](https://developer.android.com/health-and-fitness/health-connect/test/health-connect-toolbox) · [Location permissions](https://developer.android.com/develop/sensors-and-location/location/permissions) · [Geofencing](https://developer.android.com/develop/sensors-and-location/location/geofencing) · [Location button](https://developer.android.com/guide/topics/permissions/private-alternatives/location-button) · [Alarms](https://developer.android.com/develop/background-work/services/alarms) · [Notification permission](https://developer.android.com/develop/ui/views/notifications/notification-permission) · [Photo picker](https://developer.android.com/training/data-storage/shared/photo-picker) · [Open-Meteo terms](https://open-meteo.com/en/terms) · [Open-Meteo air quality](https://open-meteo.com/en/docs/air-quality-api) · [Frankfurter](https://frankfurter.dev/) · [Nager.Date](https://nagerholidays.com/api) · [Open Library](https://openlibrary.org/developers/api) · [Open Food Facts](https://openfoodfacts.github.io/openfoodfacts-server/api/) · [Wikimedia rate limits](https://www.mediawiki.org/wiki/Wikimedia_APIs/Rate_limits) · [USGS earthquakes](https://earthquake.usgs.gov/fdsnws/event/1/) · [The Met collection API](https://metmuseum.github.io/) · [Transitous](https://transitous.org/api/) · [Nominatim policy](https://operations.osmfoundation.org/policies/nominatim/) · [OWASP on server-side request forgery](https://cheatsheetseries.owasp.org/cheatsheets/Server_Side_Request_Forgery_Prevention_Cheat_Sheet.html) · [RFC 8252](https://datatracker.ietf.org/doc/html/rfc8252) · [Design patterns against prompt injection](https://arxiv.org/html/2506.08837v3) · [CaMeL](https://arxiv.org/abs/2503.18813) · [Play policy for permissions](https://support.google.com/googleplay/android-developer/answer/16558241)

## Open points after the first version (25 December)

Found by the reviews and the final runs, and left open on purpose. None lets data leave the phone, changes something without Undo, or deletes data.

- **Phone assistant, frozen.** Its harness got the "data from outside" rules in this version and is otherwise parked. Further findings about it are collected here before anything is changed.
- **Alarms of an app that can no longer be read.** Setting alarms again after a restart still schedules them for such an app. They are dropped when they fire, and nothing is shown.
- **A code typed by hand.** The line an assistant gets about a saved change shows a hand-typed `⟦U+…⟧` code in the strict form, while the item beside it reads correctly. An assistant write that contains such a code is refused for every app, not only for apps that hold outside text.
- **Names on a person's screens.** Making text visible twice is the same as once only for outside text. The rule for names and reasons on screens is unchanged.
- **Tests still owed.** No device test draws the access screen or the question with the shipped catalog; unit tests and the install screen's device test cover it. Only the question has a Tab and Enter key test; the confirm, install and remove sheets share its handle and have a test that the handle can't be pressed.
- **Two tests that failed once.** `ScreenTest` "the next page is forgotten by the next run" timed out in one full device run and passed in three runs after it. `RequestUndoTest` "too many changes in a short time" failed once and passed in every run after it. Both happened while the computer was short on memory. Neither was changed.
- **Health and own web addresses** are built and switched off in the catalog. An installed app that uses one can't be opened or updated until they are released, and it can be removed.
- **Nothing has run on a real phone.** All device results are from an emulator.
