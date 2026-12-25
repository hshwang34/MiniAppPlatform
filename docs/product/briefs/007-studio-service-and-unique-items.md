# 007: The service behind Studio, layouts, photos, and one item per value

**Status:** built and used with real Claude in the emulator, waiting for product answers · **Owner:** PM · **PR:** none · **Updated:** 2026-12-24

## Problem
The builder could only be used from the command line. Studio needs to start an app, show choices and a preview, and carry on after a lost connection. Apps such as a mood diary also need a promise that a day has one entry, whoever saves it.

## Who it's for
People who make a mini-app from their phone, and people who add to their apps by voice.

## What success looks like
- A person describes an app, picks one of two or three pictures, sees the finished app and approves it. Only then is it signed.
- Closing Studio or restarting the service loses no project.
- A second mood for the same day is refused, and the assistant can offer to change the first.

## Acceptance criteria
- [x] The service answers only this computer, needs its token, and refuses web pages.
- [x] The phone can check the service before it sends its token. An impostor that passes the check on, or takes the port later, gets nothing. Tested with a stand-in for the phone, not on Android.
- [x] A new code ends the old pairing and closes open event streams.
- [x] An app is signed only after its checks pass and the person approves the preview.
- [x] Stopping works while waiting and while building. It never interrupts signing.
- [x] Photos are drawn again before anyone else sees them, so location and other hidden data are gone.
- [x] Claude runs in the sandbox, and every request goes through the relay and its spending limit.
- [x] The unique rule holds for screens, tools, waiting changes and undo.
- [x] An assistant without read access can't find out whether a value is taken. The person is told on the approval.
- [x] A person can delete a project with its photos.
- [ ] The approval screen with a taken value, in the emulator. *Its test is `ScreenTest.aValueThatIsTakenCanOnlyBeClosed`. No record names a run of it. Since D-036 the assistant's changes save at once, so few people would still see this screen.*
- [x] A real AI model makes an app. *Record: [013](013-one-real-app.md), tried by hand on 2026-12-24 with real Claude.*
- [ ] The whole flow from Studio on a phone. *It works in the emulator ([013](013-one-real-app.md)). No real phone has been tried.*

## Out of scope
Photos inside a finished app, more than one build at a time, and building anywhere but on the person's own computer.

## Open product questions
Each has a default that is built now. All are **Proposed**.

1. **How much may one attempt cost?** Default: $5, of which layouts may use $1. A follow-up message is a new attempt with a new limit.
2. **Do changes to an existing app show layouts first?** Default: no, only a new app does.
3. **What does a message at a preview do?** Default: it changes the app that is waiting for approval.
4. **What does Discard drop?** Default: the unapproved app, the picked layout, and the words and photos that asked for them. The conversation still shows them, but the agent no longer gets them. Finished versions stay. After discarding a first app, the next message starts from nothing.
5. **How many photos does the agent see?** Default: the newest four of a project.
6. **How many apps may wait?** Default: ten, built one after another.
7. **What happens after a restart?** Default: an approved app is still signed. Other interrupted work stops and says so, and a message starts it again, because starting alone could cost money.
8. **When an update adds a unique rule, what happens to older duplicates?** Default: they stay and can be edited or deleted. Only a new duplicate is refused. The other choice, refusing the update, would block the person for something they did earlier.
9. **How long are photos kept?** Default: as long as their project, on this computer only. The original is never stored, only the cleaned copy. `npm run app -- delete-project <id>` deletes the conversation, photos, pictures, packages and unfinished work. Finished versions of the app stay, and hold no photos. Photos of a request that failed are removed when the service starts, once they are an hour old.
10. **What counts as the same value?** Default: exactly the same text, so "Dune" and "dune" differ. This fits days and choices.

## Engineering decisions
- **Claude is opt-in.** `npm run serve` uses a free stand-in. `npm run serve:claude` costs money and needs a key.
- **A refused key or an empty account stops the run at once.** The agent program would otherwise try again for minutes.
- **The unique rule** is `"unique": ["day"]` in a data type, with one to three required text fields. They count together. Times are not allowed, because one moment can be written in several ways.
- **It is checked on the final result of a change,** inside the same transaction as the save, so one tool call may delete an item and add its replacement.
- **Two texts for one refusal.** `Refusal.message` is for the person. `Refusal.forAssistant` is the only text an assistant may be given. It names the existing item only with read access. Refusal codes are not for the assistant either.
- **HTTPS with a certificate that the phone keeps (Proposed).** Checking only the code would leave a gap: another app can take the port after the check, or pass the check on to the real service. A test showed both. Signing every request was rejected, because it would not hide the words and photos. `@peculiar/x509` (MIT) makes the certificate, with `reflect-metadata` (Apache-2.0), which it needs. `selfsigned` wraps an older version of the same library, and `node-forge` has no support for this kind of key.
- **What pairing doesn't stop.** Another program on the computer can keep the service busy while it runs, but gets nothing from it.
- **A new version is compared with the one that was delivered.** A version that could not be signed keeps its number but never counts as something the person has.
- **Adding or changing the rule turns assistant access off,** like any other change to a data type.
- **Every save that needs the check reads all items of that type.** That is fine for years of days. An index would be needed if apps grow far larger.

## Risks / what could go wrong for users
- The agent may add the rule where a second item makes sense. Its instructions warn against that, and an update can remove the rule.
- Undo is refused when a new item has taken the place of the old one. The message says why, and undo works again once the new item is deleted.
