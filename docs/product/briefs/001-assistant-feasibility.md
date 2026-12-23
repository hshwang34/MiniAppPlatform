# 001: Assistant feasibility test

**Status:** passed in the emulator · **Owner:** PM · **PR:** none · **Updated:** 2026-12-22

## Problem
The main experience depends on opening one voice agent from any screen. We don't yet know whether an emulator can show that reliably.

## What success looks like
We know whether the default assistant and the Mac's microphone work in the emulator, with screenshots and logs as evidence.

## Acceptance criteria
- [x] A throwaway app can be selected as the phone's default assistant.
- [x] The assistant gesture opens its panel over at least two other apps.
- [x] Speech or sound from the Mac's microphone produces a changing input level in the panel.
- [x] The panel closes and returns to the previous app.
- [x] The emulator's memory use on the 16 GB Mac is recorded.

## Out of scope
Real voice AI, mini-apps, the gateway and visual design. The code is throwaway.

## Open product questions
1. **Should the default assistant be the final way to summon the agent?** Decide after this test. The alternative is a floating button.

## Risks
- Emulator behavior may differ from a real phone, so a pass here is not proof for every device.

## Result (2026-12-22, emulator only)
- Android 17 emulator, `google_apis` arm64 image, on a 16 GB Apple silicon Mac.
- The corner gesture opened the panel over Settings and Clock. The assistant key also opened it from the home screen. Closing it returned to the same app.
- Median microphone level, silence then speech, in three runs: 55 and 121, 27 and 121, 25 and 205.
- The emulator needs `adb emu avd hostmicon` after it starts. `-allow-host-audio` alone gave a flat level.
- The emulator process used about 2.6 GB, and the Mac began using 2 GB of swap.
- The assistant role was set with `adb`, not through the phone's settings screen.
- Not tested: a real phone, live voice AI, or speech input in other apps while this is the assistant.
