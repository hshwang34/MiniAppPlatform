# Arranging the Board

**Status:** proposed, not started · **Decision:** D-037 · **Updated:** 2026-12-22

The owner wants people to change the Board by pressing a tile. Each app's place and size is already saved. This adds the way to change them.

## What a person does
1. **Press and hold a tile.** The Board goes into arranging, with a light vibration, and that tile can be dragged at once without lifting the finger.
2. **Drag** to move it. The other tiles make room.
3. **Tap a tile** to select it. A bar at the bottom, in place of "Make an app", offers **Earlier**, **Later** and **Wide** or **Small**. This does everything that dragging does.
4. **Done** or Back leaves arranging. **Undo** in the same bar takes back the last step.

While arranging, a tap never opens an app, and the access buttons are hidden. Double-press is not used: with it, every single tap would have to wait to see whether a second one follows.

Holding a button of a widget does the same, and does not press the button. There was an "Arrange" button next to Activity until 2026-12-28. It was removed to keep Home quiet, because holding a tile already does this.

## Without dragging
- **TalkBack and Switch Access:** each tile has the actions Move earlier, Move later, Make wide and Make small, without entering arranging. After each one, the new place is spoken: "Sound Diary, 2 of 5, small".
- **Large text and narrow screens:** every tile already has the full width, so Wide and Small are hidden, and the saved size is kept.
- **Keyboard:** the bar's buttons can be reached and pressed.
- With animations off, tiles move at once.

## Code
| Part | Change |
|---|---|
| `core/Board.kt` | Pure functions `move(tiles, appId, to)` and `resize(tiles, appId, size)` |
| `Gateway` | `moveTile` and `resizeTile`. Each changes the board as it is saved now, inside one transaction, so an app installed in the meantime is never lost. An unknown app is refused |
| `LibraryScreen` | Arranging, the bar, and the TalkBack actions |
| Database | None |

Only the person can arrange. The assistant and mini-apps get no way to do it.

A drag is saved once, when the finger lifts. Each step is saved at once, so closing the app loses nothing. Undo covers this visit only.

## Dragging: use a library
| | |
|---|---|
| **[Reorderable](https://github.com/Calvin-LL/Reorderable) 3.1.0** (recommended) | Apache-2.0, released April 2026, supports items of different sizes, and scrolls at the edges |
| Own code | No dependency, but scrolling at the edges and moving between rows are easy to get wrong |

The library needs Compose's own grid, and the Board lays out its rows itself so that tiles in a row are equally high. **First step, a small test:** use the grid only while arranging, with one fixed height for each size, and see whether the change between the two looks smooth. If it doesn't, build the bar and the TalkBack actions first, which need no library, and add dragging after.

## Tests
- Core: move to the start, the end and the same place. Resize. An unknown app. An install between two steps.
- Storage: the new order survives a restart. Two changes at the same time are both kept.
- Screen: long press starts arranging and doesn't open the app. The bar moves and resizes. Undo. Back leaves arranging and not the platform. The TalkBack actions work. Every action is reachable at 200% text.
- By hand: a drag across rows and to the edge of a long Board, and TalkBack on a real phone.

## Not in this piece
Folders, more sizes, removing apps, arranging by voice, and widgets (D-039). With widgets, tiles show their last picture while arranging.
