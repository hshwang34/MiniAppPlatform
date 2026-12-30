# 005: The master agent, one voice for every mini-app

**Status:** history · **Owner:** PM · **PR:** none · **Updated:** 2026-12-29

> The agent on a computer, LiveKit and live voice were removed on 2026-12-29 (D-116). The assistant is the one on the phone, and its panel runs in the offline part. What follows is how it was planned and first built.

## Problem
Every mini-app is a separate place to go. To check something or add a line, a person has to stop, find the right app and type. The platform already lets a trusted caller use any mini-app while it is closed, but today only a test screen does that.

## Who it's for
Someone who is in the middle of something else on their phone and wants to ask or save one thing without leaving it.

## What success looks like
You are reading a web page. You swipe from the corner and say "What did I log last?" The panel shows what it heard and answers. You say "Add tea with a two." The platform's own screen slides up with exactly what will be saved. You tap **Add to Quick Log**. The assistant says it was added, and you are back on your web page.

## What you'll see
1. **Set-up,** once: choose MiniApps Assistant as the phone's assistant, allow the microphone, and connect to your computer.
2. **The panel,** over any app: what it heard, what it is doing, and its answer in words as well as sound.
3. **A place to type** in the same panel, for a quiet room or when the microphone is off.
4. **The platform's approval,** for every change. The panel makes way for it and waits.
5. **The result:** added, not added, or expired.
6. **When something is missing,** one plain sentence and one thing to do: no connection, microphone off, or no mini-app that the assistant may use.

## Product rules
- **The assistant can only propose.** It has no way to approve a change, by voice or otherwise. Approval is a tap on the platform's own screen.
- **It listens only while the panel is open.** Closing the panel ends the conversation and turns the microphone off.
- **It knows only the mini-apps you allowed.** For the others it learns how many there are, not their names.
- **What a mini-app says is not an order.** Names, descriptions and saved text are passed on as data.
- **It reports only what the platform confirms.** If it can't find out whether something was saved, it says so and points to Activity.
- **One change at a time.** A second one has to wait until the first is decided.
- **Everything spoken is also shown.** Everything that can be said can be typed.

## Acceptance criteria
Boxes are ticked only for what has been run, on an emulator with the scripted agent. Nothing has run on a real phone or with real AI.

**A conversation**
- [x] The assistant gesture opens the panel over another app, and closing it returns there.
- [x] A scripted conversation finds an item in a closed mini-app, proposes a change, shows the platform's approval and reports the result, with no key and no cost.
- [x] The same conversation works by typing, with the microphone refused.
- [x] Listening, thinking, speaking, waiting for approval, no connection and microphone refused each look different and are named in words.

**Trust**
- [x] Nothing offered to the assistant can approve, decline or undo a change.
- [x] Every call checks who is calling. An app signed by someone else is refused, even if it asks for the same permission.
- [x] Tools appear only for apps with access, and only those that this access allows. Turning access off works at once, also for a change that is already waiting.
- [x] Text in a mini-app that reads like an order does not lead to a tool call.
- [x] The platform still has no internet permission, and the companion holds no saved mini-app data after the panel closes.

**When something stops**
- [x] If the companion stops while an approval is open, the person can still decide.
- [x] If the platform stops before the tap, nothing is saved and the assistant says so.
- [x] If the platform stops just after saving, the assistant finds out that it was saved.
- [x] If the connection to the agent is lost, the panel says so and nothing changes by itself.

## Out of scope
- Real AI, and any paid service. An adapter is written but not run.
- Approving by voice, and undoing by voice.
- A wake word, or listening while the panel is closed.
- Reading the screen of the app underneath.
- Remembering earlier conversations.
- Using the assistant on a locked phone.
- Hosting the agent for several people.

## Open product questions
All answers below are the lead engineer's recommendations, used so that work can go on. They stay Proposed until the project owner confirms them.

1. **Can you approve a change by saying yes?** Options: A (no, only by tapping), B (yes, for adding, but not for changing or deleting). **Recommendation:** A. A voice in the room, a video or a misheard word could approve something, and the assistant would be reporting its own approval.
   → *Proposed:* A.
2. **What does the assistant know about apps you haven't allowed?** Options: A (only how many there are), B (their names, so that it can say "access is off for Diary"). **Recommendation:** A, because a name such as "Therapy notes" is private and would be sent to an AI service. The panel offers a button to choose access.
   → *Proposed:* A.
3. **What happens to the panel while you approve?** Options: A (it shrinks to a line at the top and returns with the result), B (it closes and the conversation ends). **Recommendation:** A, so that you can go on talking.
   → *Proposed:* A.
4. **What if you leave the approval without deciding?** Options: A (it counts as "don't save"), B (it waits for the rest of its minute). **Recommendation:** A. An answer given later, in another place, is easy to regret.
   → *Proposed:* A.
5. **Does it work on a locked phone?** Options: A (no), B (only for questions). **Recommendation:** A for now. Saved data should not be read out to whoever holds the phone.
   → *Proposed:* A.
6. **How long does a conversation stay open?** Options: A (until you close the panel, or two quiet minutes), B (one question and answer). **Recommendation:** A. An open microphone costs money and attention, so silence ends it.
   → *Proposed:* A.
7. **Which services give the real voice?** Options: A (Claude for thinking and Deepgram for hearing and speaking, two keys), B (one company for all three, one key), C (all on your own computer, no key but slower and more set-up). **Recommendation:** A. The builder already uses Claude, and each part can be replaced by itself.
   → *Proposed:* A. Not run yet.
8. **Two apps to install, or one?** Options: A (the platform and a companion with internet and microphone), B (one app where Android denies the internet to the part that runs mini-apps). **Recommendation:** A. Both stopped everything a page tried, but only A is enforced outside the app itself. See [the test](../../../spikes/internet-isolation/README.md) and D-033.
   → *Proposed:* A.

## Engineering decisions (filled in by the lead while building)
- **The door** is one bound service in the platform. For an agent on a computer it offers a list of apps, a list of tools and a tool call. For the assistant on the phone it takes the typed words and gives back only the answer and the notice ([brief 012](012-on-device-harness.md)). It offers nothing else. Android lets in only apps with the same signature, and the platform checks the caller again on every call.
- **The platform opens the approval screen,** never the companion. The companion is told only "waiting", then "approved", "declined" or "expired".
- **A change that couldn't be saved sounds like a no.** The person sees the platform's reason, for example that the item already exists. The assistant hears only "declined", because the reason could reveal data it may not read.
- **Studio hands a finished app to the platform's own install screen.** The platform reads the file once, checks its own copy with the same code as the Library's button, and asks. Only the companion can start that screen, and only the platform can open Studio.
- **The install question comes from a trial run.** The gateway installs inside a transaction that is then undone, so the screen can't promise something that installing would refuse.
- **Studio asks about one app at a time,** by its ID. An ID that isn't installed gets the same answer as one that never existed. These calls are apart from the assistant's door.
- **The agent for voice runs on a computer,** not on the phone. Set-up lets the person choose between it and the assistant on the phone, which only types. The phone never holds an AI key. It gets a short pass for one conversation.
- **A mini-app cannot start another app,** which could then use the internet for it. Tested with a real tap on screen and in the background, for web, phone, mail, store and `intent:` links.
- **The approve button waits until nothing lies over it.** The panel can take a moment to move away on a slow phone, and a tap meant for it must not approve anything. The button turns off again if another window comes to the front.
- **Both apps share one look,** the `design` module. The approve button and the draft frame are not in it, so nothing outside the platform is offered a way to show an approval.
- **LiveKit's Android library needs JitPack** for one package, `audioswitch` (Apache-2.0). The build allows JitPack for that package only.
- **Two parts of LiveKit's agent package are left out,** because of their licenses.
- **Development stays on one computer.** The agent and its server listen only there, so for now a real phone cannot connect. That needs encryption first.

## Risks / what could go wrong for users
- **Results leave the phone.** What the assistant reads goes to the agent, and with real AI to its provider. The access screen must say this before real AI is connected.
- **A mini-app could try to steer the assistant** with text in its data, for example to make it read another app that is allowed. Nothing can be saved without a tap, and mini-apps have no network, but a wrong answer is possible.
- **Two apps can get out of step** after an update. The door carries a version number, so that both can say which one to update.
- **An update can switch the assistant off.** After reinstalling the companion, Android sometimes stopped opening it until it was chosen again. Seen several times on the emulator. It has to be tried on a real phone.
- **Android's network question sounds odd.** From Android 17 it asks about "nearby devices" before the companion may reach your computer. The set-up screen explains it.
- **Being the assistant replaces the phone's current one,** which some people use for other things.
- **Emulator results are not real-device results.** Sound, delay and the assistant gesture still need a real phone.
