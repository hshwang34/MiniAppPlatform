# 006: Studio, where people make mini-apps on the phone

**Status:** built and used with real Claude in the emulator, screen tests need a recorded run · **Owner:** PM · **PR:** none · **Updated:** 2026-12-24

## Problem
The builder can make, check and sign a mini-app, but only from a command line on a computer. The people this platform is for have an idea and a phone. They need one place to describe the idea, see it take shape, say yes, and ask for changes later.

## Who it's for
Someone with an idea for a small personal app and no wish to code. They may be on a bus with one hand free, so every step can be left and picked up again.

## What success looks like
You tap **Make an app** and write "My whole year as one picture. One square a day, coloured by how I felt." You pick one of three layouts, look at pictures of the finished app, approve it and install it. A week later you open the same conversation and write "Add a note to each day". Your saved days stay.

## What you'll see
1. **Library:** a **Make an app** button that opens Studio. Studio lists the apps you are making, with what each one is waiting for.
2. **A chat:** type, dictate or add photos. Nothing is sent until you tap Send.
3. **The plan:** what will be made and what was assumed.
4. **Layouts:** two or three rough drafts with a name and one honest trade-off each.
5. **Progress:** one plain line about what is happening now, and **Stop building**.
6. **One question,** if something isn't possible or a check can't be passed, with a few answers to choose from.
7. **The preview:** pictures of the finished app, what it stores, and what the assistant could do with it if you allow that.
8. **Installing:** the platform checks the signed package itself and shows its own screen. You tap Install.
9. **Changes:** the same chat, for as long as you keep the app.

## Product rules
- **Blue is a draft, ink is real.** Layouts, the preview and words being dictated are blue. Buttons are ink, except Stop while dictating.
- **Nothing happens without a tap.** Studio never sends, approves or installs by itself.
- **The builder's words are only words.** They are shown as plain text in the builder's own message or card, with hidden characters made visible. They never appear on a main button or on the install screen.
- **The platform installs, not Studio.** Studio hands over the package. The platform checks the signature and asks on its own screen, using only the signed package.
- **A stand-in never passes for real AI.** While the builder says its agent is scripted, Studio shows "Demo, not real AI" at the top, and marks everything it wrote, also later. The demo is offered only while no computer is paired, and a demo conversation never moves to the computer.
- **Your computer proves itself first.** Studio sends the pairing code to nothing that has not just proved that it knows it.
- **Only what you approved here can be installed.** The phone records your approval itself. A change can only replace the app from the same conversation, and Studio says so first if a new app would replace one from elsewhere.
- **Nothing is done twice.** Each thing you do is saved on the phone first and carries its own number, so sending it again after a lost connection has no second effect.
- **You can always leave.** The conversation, unsent words and photos survive closing the app or restarting the phone.
- **Photos lose their location and other hidden details** before they leave Studio, and the screen says where they go.

## Acceptance criteria
Since this was written, Studio shapes a new app in a conversation with drafts instead of offering finished layouts first ([010](010-own-builder-harness.md), D-050, Proposed). It was tried by hand with real Claude in the emulator on 2026-12-24 ([013](013-one-real-app.md)).

A box is ticked only if a test that runs without a phone, or a written record, shows all of it, and the line names it. The screen tests are in `studio/src/androidTest` and `companion/src/androidTest`. Brief 013 says that all tests passed on 2026-12-24, but doesn't say whether that includes these. So a line that only they cover stays open, with the name of its test. Nothing was tried on a real phone.

**Making an app**
- [x] From one sentence, a person can pick a layout, approve the preview, install the app and open it. *Record: 013, by hand in the emulator, with a drawing instead of a layout.*
- [x] A person can ask for a change to the installed app and install the new version, and the saved data stays. *Record: 013, by hand in the emulator.*
- [ ] An impossible request is explained, with a closer version to accept or refuse. *`StudioScreenTest.anImpossibleRequestOffersTheClosestVersion`.*
- [ ] A failed check asks one question, and the chosen answer leads on to a preview. *`StudioScreenTest.aFailedCheckAsksOneQuestion`.*
- [ ] Stop building stops the work and says what still works. *`StudioScreenTest.stoppingSaysWhatHappened`.*
- [x] A package that is altered, badly signed or not the app that was approved is refused with a reason, and nothing is installed. *Tests: `InstallQuestionTest`, "anUntrustedSignatureIsRefused" and "anotherIdOrVersionThanAskedForIsRefused"; in Studio, "only the draft that was approved on this phone can be installed".*

**Not losing anything**
- [x] After a lost connection, Studio continues with the next event and shows nothing twice.
- [x] A message sent twice because the reply was lost starts the work once.
- [ ] After the app is closed and opened again, the conversation, an open question, unsent words and unsent photos are still there. *`StudioScreenTest.everythingIsThereAfterARestart`. The stored part is tested without a phone in `ProjectStoreTest`.*

**Trust**
- [ ] Builder text with links, markup or hidden characters is shown as plain, visible text. *`StudioScreenTest.theBuildersWordsAreOnlyWords`.*
- [ ] A scripted builder is named as one before anything is sent, and on everything it wrote. *`PairingScreenTest.theDemoIsMarkedAndStaysADemoAfterPairing`.*
- [ ] Studio installs nothing itself, and shows whether the platform installed, declined or refused. *`HandOverTest` in the companion, and `StudioScreenTest.aRefusedPackageSaysWhy`.*

**Pairing**
- [ ] A person can enter or paste the code that the computer shows, and a typing mistake is caught before anything is contacted. *`PairingScreenTest.fromNotPairedToARealApp`. The mistake is tested without a phone: `PairingTest`, "a typing mistake contacts nothing".*
- [ ] A wrong code, a computer that isn't found, something else that answers and a new code on the computer are each explained, with what to do. *`PairingScreenTest.aComputerThatIsNotThereIsExplained` and `aNewCodeIsAskedForAndNothingIsLost`.*
- [ ] The code is kept only after the computer proved that it knows it, encrypted, outside backups, and gone after unpairing. *`KeystoreTokensTest`, and without a phone `PairingTest`, "a code that wasn't proved is not kept".*
- [ ] A new code or unpairing loses no conversation. *`PairingScreenTest.aNewCodeIsAskedForAndNothingIsLost`.*

**Dictation and photos**
- [ ] Dictated words are blue until Stop, then become text that can be edited. They are never sent by themselves. *`DictationTest.dictatedWordsCanBeEditedAndAreNeverSentByThemselves`.*
- [ ] With no speech service, or with the microphone refused, Studio says so and typing still works. *`DictationTest.withoutASpeechServiceTypingStillWorks` and `aRefusedMicrophoneSaysWhereToAllowIt`.*
- [ ] A photo with a location in it leaves Studio without the location, and is at most 1,600 pixels long. *`PhotosTest`.*

**Everyone**
- [ ] Every action is at least 48 dp and has a name for screen readers. *`StudioScreenTest.everyActionIsLargeEnough`.*
- [ ] At 200% text, every action can still be reached. *`StudioScreenTest.largeTextKeepsEveryAction` and `MakingChatTest.largeTextKeepsTheTalkAndEveryAction`.*

## Out of scope
- Real AI. *(It came later, with [013](013-one-real-app.md).)*
- Live voice in Studio (D-017).
- Changing single parts of a layout by hand, which the design flow shows as "Change one part".
- Notifications when a build is done. Studio catches up when you open it.
- Going back to an earlier version of an app from the phone.
- Making a photo part of the finished app. Photos only help to describe it.

## Open product questions
All answers below are the lead engineer's recommendations, used so that work can go on. They stay Proposed until the project owner confirms them.

1. **Is approving the preview the same as installing?** Options: A (two taps: approve the draft, then install the signed app), B (one tap does both). **Recommendation:** A, because only a signed package can be checked by the platform, so only the second screen can be trusted fully.
   → *Proposed:* A.
2. **What does the phone say while it can't reach the computer?** Options: A (keep everything readable, say that it is trying again, and keep what you sent in line), B (block the screen until it is back). **Recommendation:** A.
   → *Proposed:* A.
3. **Where do started apps live?** Options: A (in the Library, above the finished apps), B (on Studio's own first screen). **Recommendation:** B, because Studio lives in the companion app (D-033) and the Library then needs nothing from it.
   → *Proposed:* B.
4. **How do you change a finished app?** Options: A (open its conversation again), B (a Change button on each tile as well). **Recommendation:** A now, B once tiles are redesigned.
   → *Proposed:* A.
5. **May dictation use a speech service that needs the internet?** Options: A (on the phone when possible, otherwise the phone's own speech service, with a line that says it may send your voice to its maker), B (only on the phone). **Recommendation:** A, because many phones have no on-device speech yet.
   → *Proposed:* A.
6. **How many photos, and how large?** Options: A (up to 4 per message, 1,600 pixels long), B (one, full size). **Recommendation:** A. It is enough to read handwriting and small enough to send quickly.
   → *Proposed:* A.
7. **What does Studio show before a real computer is connected?** Options: A (pairing, and beside it a demo that says what it is), B (only pairing). **Recommendation:** A in development builds and B in a release, which has no demo app yet.
   → *Proposed:* A.

## Engineering decisions (filled in by the lead while building)
- **Studio is a library for the companion app** (D-033). `studio/` holds the screens, with `StudioApp` as its one entry, and knows nothing about `app/`. `studio/connection/` is plain Kotlin with the requests, the events and the scripted builder. `studio/http/` is the real connection, tested against `builder/contract/studio-api/`.
- **The platform app holds only a button.** It opens the companion by package name and sends nothing along.
- **Installing is behind `AppInstaller`:** whether one named app is installed, `install`, which answers installed, declined or refused with a reason, and `open`. Studio never learns which other mini-apps a person has. What was handed over is noted first, so an install that finishes while Studio is stopped is still recognised.
- **OkHttp 5.5.1 for the real connection,** with its event stream part. Apache 2.0, released in October 2026, under 1 MB, made for Android. Android's built-in `HttpURLConnection` was rejected because it has no event stream reader and stopping a read that is waiting is unreliable. OkHttp adds no code of ours to keep.
- **Only this device.** The real connection refuses any address other than the phone itself, which `adb reverse` or the companion leads to the computer. Any app on the phone can answer at that address, so the first connection asks for a proof that covers the certificate it was shown, as in the contract. From then on, only that certificate is accepted, and this is checked during the TLS handshake, before anything is sent.
- **The client for the first connection** accepts any certificate, so it can send nothing but a random number, is used once, and shares nothing with the other client. A test shows that it refuses every other request.
- **Only a refused certificate or token asks for a new code.** A computer that is off, or a cable without a builder behind it, is "not found" and changes nothing. If something else answered for a while, the kept pairing goes on once the right computer is back.
- **okhttp-tls 5.5.1, only in tests,** makes certificates for a test server. Apache 2.0, from the same project as OkHttp.
- **The pairing token** and the certificate's fingerprint are kept together, encrypted with a key that stays in Android's Keystore, in the folder that Android never backs up. Android's own parts are enough, so there is no new library. A failed check never deletes them.
- **A project's key says whether it is a demo,** so it can't be sent to another builder by mistake.
- **Projects are files, not a database.** Each project is one JSON file, replaced in one step, beside its pictures. It is always read and written whole, so a database would add tables and migrations for nothing.
- **Android's own parts for the rest:** `SpeechRecognizer`, the system photo picker and `ImageDecoder`. No new library.
- **Studio needs the microphone permission** for dictation. Mini-app pages still can't use it: the platform refuses every page's request.
- **Photos are drawn again,** not copied, so nothing of the original file is kept. A second step then removes every part of the new file that isn't needed to draw it.
- **The demo has one app.** A second demo project offers the same app again, so it can be refused as an older version. Real projects each have their own.
- **The practice package** is a small test page signed during a debug build with your own key in `.keys/`. It is a stand-in for testing, not an example app, and a release build doesn't contain it.

## Risks / what could go wrong for users
- **A picture can lie.** The builder supplies the preview's pictures, and one could imitate a platform screen. They stay inside a blue draft frame and can't be tapped. The install screen has no pictures.
- **The demo can look like magic.** It ignores what you wrote. The screen says so the whole time.
- **Words can be misheard.** That is why they must be sent by hand.
- **The builder signs apps.** If the computer is taken over, a harmful app could carry a good signature. The gateway's limits still apply to it.
