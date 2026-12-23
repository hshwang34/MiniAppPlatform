# Live widgets on the Board

**Status:** proposed, not started · **Decision:** D-039 · **Updated:** 2026-12-22

The owner wants each tile to be a widget that the app itself makes, that always matches the app's state, and that can be touched later. No widget may affect another. This starts after the Board without widgets is merged.

## How many run
- **At most four at once**, each in its own Android process. In the emulator each used about 78 MB, so four are about 310 MB and eight would be about 620 MB. These are **not phone numbers**. The limit is set again after testing on a real phone, and is lower on phones that Android reports as low on memory.
- Widgets on the screen run first. When more than four are visible, the ones nearest the middle run and the others show their last picture.
- While a mini-app or an assistant tool is running, no widget runs.
- The number of processes is fixed when the platform is built, because Android needs them listed in the manifest.

## What a tile shows when its widget isn't running
| Situation | Tile shows |
|---|---|
| Off screen, or over the limit | Its last picture, until it runs again |
| Android ended the process | Its last picture. The platform starts it again when the tile is visible, with no error |
| Its data changed since the picture, or dark mode or the text size did | The plain tile until the widget has drawn again. Never an outdated picture |
| It got stuck or crashed | Restarted once. If that fails, the plain tile until the app is updated or the Board is opened again |
| First start | The plain tile |

The plain tile is today's Board tile: name, saved items and the access button. The name and access button always come from the platform, outside the widget.

## Keeping it up to date
The platform tells a widget that its data changed, with the same message an open app gets today. This includes changes by the assistant and undo. A widget doesn't have to keep asking. The platform also redraws it when the day changes. A stopped widget is marked as outdated by the same change, so its old picture isn't shown.

## Limits
- Every limit of a mini-app page holds: no internet (D-019), only its own app's data, no phone features, and no way to reach another widget.
- **Read only.** The platform refuses every write from a widget. Otherwise, opening the homepage could change data. This needs automated tests.
- At first a tap anywhere opens the app. Buttons in widgets are a later decision, together with who may save what.

## Changes to D-020
D-020 allows one mini-app page at a time, because pages can share a process. A mini-app on the screen and an assistant's tool still follow that rule. Widgets don't share a process with each other or with those pages, so several may run.

## Apps with and without a widget
- An app without one, such as the Life in Pixels installed today, keeps the plain tile. Nothing else changes for it.
- The manifest gets an optional widget entry: its page, and which sizes it supports.
- The builder adds a widget to each new app. Its checks cover both sizes, light and dark, large text, an app with nothing saved, and a refused write. The preview the person approves shows the widget too.
- An existing app gets one when it is next changed through Studio.

## To test before accepting the limit
A real phone: memory, start time, battery and scrolling. Also the page guards in a separate process, a widget killed by Android under pressure, and a screen reader inside a widget. If separate processes don't work well on phones, the fallback is to run one widget at a time and show the results.
