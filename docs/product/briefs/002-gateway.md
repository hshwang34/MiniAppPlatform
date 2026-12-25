# 002: The gateway, proven with one test mini-app

**Status:** done · **Owner:** PM · **PR:** none · **Updated:** 2026-12-22

## Problem
Generated mini-apps and the voice agent both need to do useful things without free access to the phone or its data. Everything later depends on one trusted route that controls this.

## Who it's for
People who use mini-apps, and the coding agent that will later write them.

## What success looks like
A mini-app installs from a package and works by touch. A typed command can use the same app while it is closed. The person approves the assistant's changes and can undo them.

## What you'll see
1. **Your apps:** the home screen, with a tile for Quick Log and a button to install a mini-app. Command and Activity open from here.
2. **Quick Log:** save a short note with a number, and see past entries. This is a hand-made test app, not a product feature.
3. **Access screen:** what the app can use, and whether the assistant may read it or suggest changes.
4. **Command screen:** choose a tool, enter its inputs and run it. This stands in for the voice agent, with no AI yet.
5. **Activity:** recent changes, who made them, and Undo.

## Product rules
- Saving by touch inside the app happens immediately.
- Every change proposed by the assistant shows a preview and needs a tap to confirm.
- Assistant access is off for each app until the person turns it on. Reading and changing are separate.
- Undo never overwrites a newer change.

## Acceptance criteria
- [x] Quick Log installs from a package file without rebuilding the Android app.
- [x] A package with a changed file, a bad signature or an invalid tool list is refused with a clear reason.
- [x] An entry saved by touch survives restarting the app.
- [x] A command can read the latest entry and propose a new one while Quick Log is closed.
- [x] Nothing is saved before confirmation, after declining, or after the preview expires.
- [x] Confirming twice saves one entry.
- [x] Turning off access blocks a change that is already waiting for confirmation.
- [x] Undo removes the new entry, and refuses if the entry has changed since.
- [x] With a second test app installed, neither app can read the other's data.
- [x] A mini-app cannot reach the internet by page load, fetch, WebSocket, image or WebRTC.
- [x] A tool that hangs is stopped, and the person sees a clear error.
- [x] A home screen shortcut opens Quick Log directly.
- [x] In airplane mode, Quick Log opens, saves an entry and shows past entries.

Checked on 2026-12-22 in the Android 17 emulator: 80 gateway tests and 45 emulator tests, all passing in one run, plus a try by hand. Not yet tested on a real phone. The WebRTC block is a script, not a boundary; today the missing internet permission is what guarantees that nothing gets out.

## Out of scope
AI, voice, the coding agent, Studio, camera, location, and internet access for mini-apps. The visual design followed after stage 1.

## Engineering plan
- **Package:** a signed zip with web files, file hashes and a manifest. The manifest holds the name, version, access requests, data types and tools.
- **Tool format:** follow the MCP tool shape (`name`, `description`, `inputSchema`) and its JSON-RPC calls. See D-015.
- **Isolation:** each app gets its own web origin and WebView profile where supported. Network loading is off.
- **Closed apps:** the gateway runs a tool in a hidden WebView with a time limit.
- **Data:** Room, with every row tied to one app. Changes, receipts and undo happen in one transaction.
- **Tests:** gateway rules run as local JVM tests. WebView isolation runs on the emulator once, at the final gate.
- **Work:** one writer agent, then separate testing and review.

## Open product questions
None. The product rules above are proposals that approval would accept.

## Risks
- Android may stop a hidden WebView when memory is low.
- WebView features vary by version, so the app must check for them and explain when a phone is unsupported.
- A development signing key proves a package was not altered, not that its code is safe.

## Engineering decisions
- **No internet permission.** The Android app does not ask for it, so no mini-app can open a connection. The build fails if a library adds it. This is the only boundary kept by Android itself.
- **WebRTC guard.** A content security policy does not stop WebRTC, so a script removes it before the app's code runs, and frames that could bring it back are blocked. This is a guard in JavaScript, not a boundary. Before the platform app ever gets internet access, mini-apps need a stronger separation.
- **Browser storage guard.** The same script removes IndexedDB, the Cache API, the private file system and similar storage, because they would get around the limits below. This is also a guard in JavaScript, not a boundary. Anything stored under a page's origin is deleted when the page closes.
- **One page at a time.** A script in an endless loop outlives its WebView, so closing a page ends the process that runs it. Pages can share that process, so a tool call pauses an open mini-app screen, which then offers to try again.
- **Only `/index.html` opens as a page.** Other packaged HTML files are not checked for frames at install.
- **One origin per app, and a new one per tool call.** A tool cannot pass data to the app's own screen, which would get around confirmation.
- **Waiting changes stay in memory.** They cannot outlive the app process. Expiry uses a clock the person cannot change.
- **Read-only tools get no write handle.** Changing tools get one that only collects changes, and those are dropped unless the tool finishes.
- **Previews show what will be saved, made safe to read.** Invisible, direction and line-break characters appear as a code such as `⟦U+200B⟧`. Joiners stay where emoji and scripts such as Persian and Hindi need them, unless they are the only difference between the old and the new value. Fields show the app's titles, or the keys if two titles look the same.
- **A proposal must be small enough to check:** 20 items, 60 fields and 10,000 characters. A larger one is refused, never shortened.
- **Turning access off drops running work,** even if access is on again when the tool finishes.
- **App-written results need read access.** Without it, the assistant gets a fixed message, because the app could put its data in any text.
- **Limits per app:** 10,000 records, 8 MB of records, and a history of 200 changes or 2 MB. The oldest history goes first and can then no longer be undone.
- **Smaller JSON Schema for apps.** References and patterns are not allowed, because they can make a check run forever.
- **Updates** need the same signer and a higher version. If the tools, data types or access changed, assistant access turns off.
- **Approving needs the whole preview.** The button works only after the end of the list has been on screen. Deletions come first, and a count written by the platform stays beside the buttons at every text size.
- **Blue pencil design, D-022 to D-028.** Only the frame around a waiting change and its approve button are blue. The button says what it does, such as "Add to Quick Log" and "Don't add". Changes of different kinds say "Save 3 changes to Quick Log".
- **One source for colors.** The build makes the app's colors, type and spacing from `docs/design/tokens.json`.
- **Tiles** show the name and how many items are saved. A picture has to come from the mini-app, which can't supply one yet.
- **Font:** Instrument Sans is the unmodified Latin subset from `docs/design/fonts`, unpacked from WOFF2 because Android can't read that format. Other alphabets use the phone's own font.
- **Removing an app.** One database transaction deletes the app with its records, history, access and tile, so all of it goes or none of it. Only after that, `Remover` deletes what is kept elsewhere: files, pictures, shortcuts and the browser profile. If the process ends in between, the next start finishes it. The browser can't delete the profile of an app that was open since the process started, so a note stays until a later start has deleted it. Nothing outside the database can stop a removal, also not on a full disk. "Undo that" never goes back past a change that went with a removed app; older changes can still be undone in Activity. App ids are random and never used again, so an open page or a waiting change that still knows the id finds nothing. The phone also forgets who signed the app, so a later installation is a first one. Android lets only the person take an icon off the home screen, so a removed app's icon is turned off and says why.
- **Not covered yet:** a second app may use letters from another alphabet that look like an installed app's name. Since 004, a name that is the same apart from capitals, spaces or hidden characters is refused.
