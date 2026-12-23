# 002: The gateway, proven with one test mini-app

**Status:** approved · **Owner:** PM · **PR:** none · **Updated:** 2026-12-22

## Problem
Generated mini-apps and the voice agent both need to do useful things without free access to the phone or its data. Everything later depends on one trusted route that controls this.

## Who it's for
People who use mini-apps, and the coding agent that will later write them.

## What success looks like
A mini-app installs from a package and works by touch. A typed command can use the same app while it is closed. The person approves the assistant's changes and can undo them.

## What you'll see
1. **Library:** a list with one app, Quick Log, and an Install button.
2. **Quick Log:** save a short note with a number, and see past entries. This is a hand-made test app, not a product feature.
3. **Access screen:** what the app can use, and whether the assistant may read it or propose changes.
4. **Command box:** choose a tool, enter its inputs and run it. This stands in for the voice agent, with no AI yet.
5. **Activity:** recent changes, who made them, and Undo.

## Product rules
- Saving by touch inside the app happens immediately.
- Every change proposed by the assistant shows a preview and needs a tap to confirm.
- Assistant access is off for each app until the person turns it on. Reading and changing are separate.
- Undo never overwrites a newer change.

## Acceptance criteria
- [ ] Quick Log installs from a package file without rebuilding the Android app.
- [ ] A package with a changed file, a bad signature or an invalid tool list is refused with a clear reason.
- [ ] An entry saved by touch survives restarting the app.
- [ ] A command can read the latest entry and propose a new one while Quick Log is closed.
- [ ] Nothing is saved before confirmation, after Cancel, or after the preview expires.
- [ ] Confirming twice saves one entry.
- [ ] Turning off access blocks a change that is already waiting for confirmation.
- [ ] Undo removes the new entry, and refuses if the entry has changed since.
- [ ] With a second test app installed, neither app can read the other's data.
- [ ] A mini-app cannot reach the internet by page load, fetch, WebSocket, image or WebRTC.
- [ ] A tool that hangs is stopped, and the person sees a clear error.
- [ ] A home screen shortcut opens Quick Log directly.
- [ ] In airplane mode, Quick Log opens, saves an entry and shows past entries.

## Out of scope
AI, voice, the coding agent, Studio, camera, location, internet access for mini-apps, and polished visual design.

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
