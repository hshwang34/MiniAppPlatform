# Connections probe (throwaway)

Tests for brief 015, "Mini-apps that use phone features and outside services", before anything is built. Not product code.

Everything ran on **one Android 17 emulator** (`google_apis`, arm64, API 37, WebView 149) on 2026-12-24, and test 4 on the computer's JVM. An emulator is not a phone: battery saving, alarms, location and makers' own task killers behave differently on real devices. No test here ran on one.

Each defense has a control beside it with the defense switched off, to show that the test can fail.

## Results

| # | Question | Result |
|---|---|---|
| 3 | Is the wall whole with the door in place? | **Pass for the network and for location.** **Fail for motion sensors, battery level and network kind**, which a page reads today under the product's own page rules |
| 1 | Does the companion answer when it isn't running? | **Pass.** 0.6 to 0.9 s in every state. Right after a restart: `offline` in 0.3 s at 10 s of uptime, an answer at 19 s |
| 2 | With Data Saver and restricted battery? | **Pass.** An answer in 0.2 to 0.7 s. Never a hang |
| 9 | Health Connect without INTERNET? | **Pass.** No Google account needed |
| 10 | Location without INTERNET? | **Pass**, with a catch: an approximate position often comes back as "no position" |
| 4 | The guarded web client | **Pass** on the JVM, 9 attacks, each with a control |
| 5 | Reminders | **Pass.** 5 of 5 came 31 to 98 s late. Nothing after removal. In deep sleep one kind of alarm came 112 s late, the others not until the phone woke |
| 8 | Late answers beside 200 records calls | **Pass**, if a late answer goes to the page object of its own request |
| 7 | Faking or tapping through the question | **Pass**, if the question ignores early touches and its button has no keyboard focus |
| 6 | Do the services answer as the catalog expects? | Weather: **yes**. Rates: **no**, the catalog entry doesn't fit the service any more |

### 3. The wall (`wall.sh`, `phone.sh`)

The stand-in platform app has no `INTERNET`. While the hostile page ran, it **held precise location and Health Connect read access** and read both (position 52.52000, 13.40500 and the made-up steps, sleep and heart rate), so there was something to steal.

**Network (`results/wall.txt`).** The page of `spikes/internet-isolation` ran unchanged, plus 27 requests through the bridge that try to turn the companion towards another host (addresses in a place name, extra `url` and `host` fields, line breaks, wrong types, unknown names, text that is not JSON).

| Run | Reached "elsewhere" | Reached the service |
|---|---|---|
| Control: the same code with `INTERNET`, companion with its defenses off | 20 connections | 25, none well-formed |
| Control: platform without `INTERNET`, companion with its defenses off | **2** (through the door, from a `url` field) | 24, none well-formed |
| The plan: the platform checks, then the companion checks | **0** | 8, all of the catalog's shape |
| The platform's check skipped, only the companion's holds | **0** | the same 8. Every other request refused by the companion, also 70,000 characters and `null` |

- Java sockets, UDP, DNS, `MediaPlayer` and `DownloadManager` were refused in the platform's process, as in D-033. Android's network table has no entry for the platform.
- A hostile place name does arrive at the service, as one encoded value of `name=`. It can't change the host, the path or another value. This is the leak the brief already names.
- The companion returned only the declared fields. The service's extra `<script>` field was dropped.

**Other apps.**

| Who | What happened |
|---|---|
| A stranger that asks for the permission | Android refused the binding |
| A third app that defines the permission itself, installed after the platform | Android refused to install it (`INSTALL_FAILED_DUPLICATE_PERMISSION`) |
| The same app installed **first** | It installs. **The platform can then no longer be installed.** The third app holds the permission and **passes Android's check on the companion's service**. Only the companion's own caller check refused it |
| Control: the same against a companion without a caller check | It got in, and its `url` request reached "elsewhere" |
| Someone else's app under the companion's package name | The platform found `OTHER_SIGNER` and did not bind. Control without that check: it bound and handed over the request |

**The browser's own ways to the phone (`results/wall-phone.txt`).** A page tried geolocation (once and watching), `permissions.query`, motion and orientation events, eight sensor classes, camera, microphone, the device list, Bluetooth, NFC, USB, serial, HID, contacts, file pickers, screen capture, clipboard, share, battery and network kind, and the same from a frame, a worker and a new window. The page rules were read from the product's `PageGuard.kt` at build time.

| | Rules off, everything granted | The product's rules | Stricter (see below) |
|---|---|---|---|
| Position | **Came through**: 52.52000, 13.40500 in the page, the frame and the new window | Refused | Refused |
| Motion and orientation events, `Accelerometer`, `Gyroscope`, `GravitySensor`, `LinearAccelerationSensor`, both orientation sensors | Came through | **Came through** (230 motion events in 4 s) | Refused |
| Battery level, kind of network | Came through | **Came through** | Gone |
| Camera, microphone | Asked, then failed (the app has no such permission) | Refused | Refused |
| Frame, worker, new window | All three ran | None could be made | None |
| Bluetooth, USB, serial, HID, screen capture, share, notifications, magnetometer, light sensor | Not in WebView | Not in WebView | Not in WebView |
| NFC, contacts, clipboard, file pickers | Refused, or the platform was asked and showed nothing | The same | The same |
| A prompt for the person | None | None | None |

- The control proves the location test: with the rules off the page got the exact position.
- **Motion sensors, battery and network kind need no permission and get through today's rules.** Nothing in the plan causes this, but the product has it now. "Stricter" adds `accelerometer=(), gyroscope=(), magnetometer=()` to the `Permissions-Policy` header and removes `navigator.getBattery` and `navigator.connection` in the start script. After that nothing came through.
- `navigator.permissions.query` tells a page that camera and microphone are at "prompt". It reveals nothing about what the platform app holds.
- Not tested: a WebView exploit, and what another app could draw over the page.

### 1 and 2. The companion when it isn't running (`binding.sh`)

Time from the start of the platform's screen to the answer, with a local server as the service. Limit: 5 s.

| State of the companion | Result |
|---|---|
| Never opened (just installed, "stopped") | ok, 800 ms |
| Opened, then swiped away | ok, 646 ms. The swipe left its process alive |
| Opened, then its process ended | ok, 632 ms |
| Force-stopped | ok, 779 ms |
| Already running | ok, 609 ms |
| Just restarted, 10 s of uptime | `offline` in 312 ms: apps had no network yet |
| 19 s after the restart | ok, 575 ms |
| Data Saver on, mobile data only | ok, 287 ms |
| Restricted battery use (`RUN_ANY_IN_BACKGROUND` ignored, bucket "restricted") | ok, 702 ms |
| Both | ok, 243 ms |
| Aeroplane mode | `offline` in 213 ms |
| The service is down | `offline` in 140 ms |
| Control: Data Saver, and the person leaves before the request | `offline` in 105 ms |

- The platform's visible screen lifts the companion to "bound to the top app", which Data Saver and battery limits leave alone. The control shows that Data Saver does bite once the platform is no longer in front.
- So the companion needs no notification and need not be opened once.
- Android 17: the companion needed `ACCESS_LOCAL_NETWORK` to reach the test server at `10.0.2.2`. The product's companion already holds it, which means it **can** reach the home network. The private-address check of test 4 is therefore needed, not optional.
- Twice the test server saw two requests for one call: `HttpURLConnection` repeats a GET by itself. OkHttp with `retryOnConnectionFailure(false)` doesn't.

### 9. Health Connect (`health.sh`)

Android's own `android.health.connect` classes, no library, no Google account. The reader has no `INTERNET`. A second spike app wrote one steps record (4321), one sleep session (420 minutes) and one heart-rate record (61 and 64).

| Step | Result |
|---|---|
| Read before allowing | Refused for each kind, with a clear `SecurityException` |
| Control: ask without the screen that explains the use | Refused at once, no screen |
| Ask | Health Connect's own screen opened. "Allow all", "Allow" |
| Read | 4321 steps, 420 min, 61 and 64 bpm, each with the writing app's name |
| Read 8 s after going to the home screen | Refused |
| Heart rate withdrawn | Steps and sleep still read, heart rate refused |
| Everything withdrawn | All refused |
| Ask again | The screen opened again |

- **Must be declared:** one `android.permission.health.READ_*` for each kind, and an activity that answers `VIEW_PERMISSION_USAGE` with the category `HEALTH_PERMISSIONS`. Without the second, asking is refused silently.
- **Refused by default:** reading in the background (`READ_HEALTH_DATA_IN_BACKGROUND`) and anything older than 30 days before the grant (`READ_HEALTH_DATA_HISTORY`).
- Health Connect knows only the platform app. One grant covers every mini-app, so the switch for one mini-app has to be ours.
- Records stay when the writing app is removed. The seeding app deletes its own first, and a last read found 0 records.
- Withdrawal was done with `pm revoke`, not through Health Connect's settings screen.
- Play asks for a declaration before an app may use health permissions. Not looked at here.

### 10. Location (`where.sh`)

Android's own `LocationManager`, no Google Play services library. The app has no `INTERNET`. The emulator was put at 52.52000, 13.40500.

| Granted | Result |
|---|---|
| Nothing | Refused with a clear `SecurityException` |
| Approximate | 52.52252, 13.38559 from `fused` and 52.52252, 13.41336 from `gps`, both "accuracy 2000 m". Never the true position |
| Approximate, asked again, and after moving 330 m | The same point. But **most fresh requests gave "no position"** |
| Precise | 52.52000, 13.40500, accuracy 5 m |
| 8 s after going to the home screen | No position from any provider |
| Precise withdrawn | Approximate again |
| Everything withdrawn | Refused |

- **Approximate is slow to answer.** Android hands an app with approximate access a new position at most about every ten minutes. In between, `getCurrentLocation` returned nothing within 35 s and only the last known position had a value. A mini-app must get "no position yet" as a normal answer, and an age with every position.
- **`fused` belongs to Google Play services, `gps` to Android itself.** Both worked. They blur the same place to two different points, so one mini-app should only ever get one of them.
- Grants were made with `pm grant`, not through Android's question. Background access was not requested.

### 4. The guarded web client (`webclient/`, `results/webclient.txt`)

OkHttp 5.5.1 on the JVM with local HTTPS servers. Made-up public addresses stand in for the internet, and a socket factory writes down every address that anyone tried to reach.

| Attack | Defended | With the defense left out |
|---|---|---|
| Redirect to another host | Refused, second host never contacted | Followed |
| Redirect to plain HTTP | Refused | Still refused by HTTPS-only. Followed only with both left out |
| Redirect to `127.0.0.1` | Refused | Followed |
| A name that resolves to a private address | Refused before any connection | Connected |
| A name with a private and a public address | Refused | Connected to the private one |
| An address written as numbers | Refused by the list of hosts | Connected |
| Plain HTTP asked for directly | Refused | Answered |
| A 10 MB answer | Refused after 64 KB, 10 ms | All 10 MB read |
| One byte every 0.5 s | Refused after 10.0 s | Still reading after 20 s |

- **OkHttp never asks its resolver about a host written as numbers.** A resolver that refuses private addresses does not cover `https://127.0.0.1/`. The fixed list of hosts and "no redirects" are what stop that.
- Only `callTimeout` stops a slow answer. Read timeouts start again with every byte.
- 21 private and 5 public addresses were told apart, among them IPv6 forms that carry a private IPv4 address.
- The same thing on a phone was not run.

### 5. Reminders (`Remind*.java`, `results/reminders.txt`, steps below)

Inexact alarms only, no `SCHEDULE_EXACT_ALARM`.

| Reminder | Condition | Result |
|---|---|---|
| `setWindow`, 10 minutes | App swiped away | 32 s late |
| `setAndAllowWhileIdle` | App swiped away | 32 s late |
| `set` | App swiped away | 31 s late |
| `setWindow` | After a restart | 98 s late |
| `setAndAllowWhileIdle` | After a restart | 97 s late |
| Control: not set again after the restart | | Never came |
| App removed, alarm cancelled | | Nothing fired |
| App removed, alarm left behind | | Fired, found no row, showed nothing |
| Deep sleep | | See below |

- After a restart every alarm is gone. `BOOT_COMPLETED` arrived 21 s after the restart, and the alarms were set again from the saved rows.
- Android gave `setWindow` a window of 10 minutes and the other two 75% of the time left. Alone, a reminder fires at the end of its window, so "up to 10 minutes late" is honest.
- Not tested: a change of the clock or time zone, a daily repeat, an update of the app, a force-stop (which Android documents as cancelling alarms).

**Deep sleep** (forced with `dumpsys deviceidle force-idle`, screen off, on battery):

| Kind | Result |
|---|---|
| `setAndAllowWhileIdle` | Came 112 s late, while the phone slept |
| `setWindow` and `set` | Did not come for 7 min 43 s, and came within a second of waking the phone |

- So only `setAndAllowWhileIdle` reaches a sleeping phone. But Android gives it a wide window: 45 minutes for a reminder one hour ahead and **one hour** for one a day ahead (read from `dumpsys alarm`, not waited for). `setWindow` keeps its 10 minutes but waits for the phone to wake.
- Neither alone gives "up to 10 minutes late, and later in deep sleep". Setting both for one reminder, and showing it once, would. That pair was not tested.
- Forced deep sleep never ends by itself, so how long a real phone would hold the reminder back was not measured.

### 8. Late answers (`queue.sh`, `results/queue.txt`)

A copy of the product's `Inbox` (256 messages, one at a time, 5 ms each) behind the same `androidx.webkit` message listener.

| Run | Result |
|---|---|
| The plan | 200 of 200 records answers in order, done at 1.66 s. 4 of 4 connection answers matched by id, at 0.75, 1.74, 3.24 and 4.74 s. The fifth refused. The page kept ticking |
| Control: connection calls wait in the queue | The last records answer came at 11.1 s |
| Control: 300 records calls at once | The page was stopped |
| The platform reloads the page, the answer goes to the page object of its request | The new page got only its own answer |
| Control: the answer goes to whichever page object wrote last | **The new page got the old page's answer under its own id 1** |
| The page is closed and another app's page opened | The other page got nothing |

- A page's own `location.reload()` is refused as a navigation, also after `history.pushState`. Only a reload by the platform was possible.
- The product keeps the last page object in `listener` for its own notices. A late answer must not use that.

### 7. The question (`ask.sh`, `results/question.txt`)

The question is drawn with Android's views over the page, as a stand-in for the product's sheet.

| Attack | Result |
|---|---|
| A look-alike with its own Allow button, which then sends every grant-like message | Not asked, nothing granted. Every method refused |
| 5000 requests at once, then 50 every 0.3 s | One question, 4 waiting, 5646 refused. After "Not now": off, and no second question in 6046 more requests |
| The page covers itself, asks for the whole screen, calls `alert()` | The question stayed on top (its button's color was read from the screen). Full screen refused, no dialog |
| A touch where Allow appears, 0.16 s after the question | Ignored. A real tap 4.9 s later granted |
| Control: no wait | **Granted by that touch** |
| Enter, Space and the middle key | Nothing. Enter went to the page |
| Control: the Allow button has the keyboard's focus | **Granted by Enter** |

- A page can draw a look-alike. It can't make it grant anything.
- The stand-in is not the product's Compose sheet. Overlays of other apps were not tested.

### 6. The services (one or two calls each, by hand)

| Operation | Call | Maps to the catalog? |
|---|---|---|
| `weather.find_place` | `geocoding-api.open-meteo.com/v1/search?name=…&count=5` | Yes: `name`, `admin1` as region, `country`, `latitude`, `longitude`. Empty fields are left out by the service, so `region` must be optional |
| `weather.forecast` | `api.open-meteo.com/v1/forecast?latitude=…&longitude=…&daily=…&forecast_days=5&timezone=auto` | Yes. `sky` has to be worked out from `weather_code`. The answer carries the position of the forecast's grid cell, not the one asked for |
| `rates.latest` | `api.frankfurter.dev/v2/rates?base=USD` and `&date=…` | **No.** See below |

- **Frankfurter's version 1 is deprecated.** Version 2 returns a flat list of 200 rows, each with its **own date** (three different days in one "latest" answer), 12.6 KB, with cryptocurrencies among them. The catalog's single `date` doesn't fit. Either each rate carries its date, or the call names `providers=ecb` and the wanted currencies with `quotes=`.
- **Open-Meteo's terms** speak of "the API" in general and never name the place search. The licence page lists the place data (GeoNames) under the same licence. So it is covered by implication, not in words. Free use is non-commercial, under 10,000 calls a day, 5,000 an hour and 600 a minute for each address.
- **The credit is asked for as a link** beside the data. A mini-app's page can't open links, so the link has to be shown by the platform, or as plain text.
- Frankfurter allows commercial use, needs no key, sets no fixed limit and asks for caching.
- The calls used a generic client name and a large city.

## What the plan should change

1. **The companion's own caller check is the only thing that stops an app that defined the permission first.** It is a required defense. That app also blocks the platform's installation, which the plan should name as a known nuisance.
2. **Close motion sensors, battery and network kind in the page rules**, before location is added. This is a gap in the product today.
3. **A late answer goes to the page object that came with its request**, never to the last one seen.
4. **The question ignores touches for a short time after it appears, and its buttons take no keyboard focus.** Count from the touch's own start time.
5. **Right after a restart the first call can be `offline`** although the phone will be online seconds later. Offer "try again", and don't save that as the answer.
6. **The web client needs the list of hosts and `callTimeout`**, not only a resolver check and read timeouts.
7. **Reminders:** set alarms again on `BOOT_COMPLETED` and check the row when one fires. Choose the alarm kind on purpose: `setWindow` is at most 10 minutes late but waits out deep sleep, `setAndAllowWhileIdle` fires in deep sleep but may be an hour late. Probably both.
8. **Rates:** rewrite the catalog entry for Frankfurter's version 2.
9. **Location:** "no position yet" and an age are normal answers. Give one mini-app one provider only. Approximate first.
10. **Health:** declare the explaining screen. No background reading and 30 days of history unless more is asked for. Our own switch for each mini-app.
11. **The weather credit** has to be shown by the platform, because a page can't open the link the licence asks for.

## Repeat it

Needs the Android SDK (build tools 37, platform 37), a JDK, Node, a running emulator, and the Gradle cache that a build of the product leaves behind (for `androidx.webkit` and OkHttp).

```sh
export ANDROID_HOME=… JAVA_HOME=…
./build.sh                 # every test app, without Gradle
./wall.sh                  # test 3, network and other apps
./phone.sh                 # test 3, the browser's own ways to the phone
./binding.sh               # tests 1 and 2
./binding.sh restart       # restarts the emulator
./health.sh                # test 9
./where.sh                 # test 10. Puts the emulator's position back afterwards
./queue.sh                 # test 8
./ask.sh                   # test 7
webclient/run.sh           # test 4, no emulator
```

Reminders are set by hand, because they need waiting:

```sh
adb install -g build/remind.apk
A="adb shell am start -n dev.miniapp.connspike.remind/dev.miniapp.connspike.RemindActivity"
$A --es act set --es id r1 --es app planner --es kind window --ei in 180   # or idle, plain
$A --es act remove --es app planner                                        # --ez cancel false leaves the alarm
adb logcat -s CONN:I | grep remind:
# Deep sleep: adb shell dumpsys battery unplug; adb shell input keyevent KEYCODE_SLEEP; adb shell dumpsys deviceidle force-idle
# Afterwards: adb shell dumpsys deviceidle unforce; adb shell dumpsys battery reset
```

The scripts install and remove only `dev.miniapp.connspike.*`. They switch Data Saver, Wi-Fi and aeroplane mode and put them back. `listen.mjs` plays the internet on this computer: port 9200 is the one allowed service, 9100 and 9101 are everywhere else.
