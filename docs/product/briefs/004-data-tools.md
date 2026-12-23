# 004: Basic data tools for every mini-app

**Status:** done · **Owner:** PM · **PR:** none · **Updated:** 2026-12-22

## Problem
Most requests are simple: add, find, change or delete a saved item. Today each app's own code must provide those tools, so the platform has to start a hidden page first. That is slow, can fail, and pauses the app that is open.

## Who it's for
People who talk to the assistant about their mini-apps, and the coding agent, which no longer has to write these tools for each app.

## What success looks like
"Add a black jacket" works while Closet Agent is closed, without running any of its code. The person still approves the change and can undo it.

## What you'll see
1. **Command screen:** each app has a row of basic tools, and a separate row with the app's own tools.
2. **Find:** results appear as cards with a Change and a Delete button, and Next page when there are more. Changing a filter takes Next page away, because it belongs to the old search.
3. **An open mini-app:** shows a change made by the assistant as soon as it is confirmed or undone.

## Product rules
- Every data type gets the four basic tools unless its app opts out.
- They follow the same rules as an app's own tools: access, preview, confirmation, expiry, history, limits and undo.
- The person can always see whether a tool comes from the platform or the app.
- Two different apps cannot have names that look the same.

## Acceptance criteria
- [x] With an app closed, its items can be found, added, changed and deleted, and none of its code runs.
- [x] Finding needs read access. Adding needs change access. Changing and deleting need both.
- [x] Turning access off while a basic tool runs drops its result, even if access is on again.
- [x] Nothing is saved before confirmation, and every confirmed change can be undone.
- [x] A change or deletion is refused if the item changed since it was found.
- [x] An app can opt a data type out of all or some basic tools. Changing this in an update turns assistant access off.
- [x] An app cannot use the name of a basic tool.
- [x] Items can be filtered by text, number, yes or no, and date, and sorted by one field or by time.
- [x] Reading page by page gives every item that was there all along exactly once in time order, and says when something changed on the way.
- [x] A mini-app can read 366 saved days.
- [x] An open mini-app is not paused by a basic tool, and shows the new data after a confirmed change.
- [x] A different app whose name looks the same as an installed one is refused with a clear reason.
- [x] Packages made before this change still install and work.

Checked on 2026-12-22 in the Android 17 emulator: 117 gateway tests and 60 emulator tests, all passing in one run, plus a try by hand. Not yet tested on a real phone.

## Out of scope
AI and voice, searching across apps, totals and averages, several items in one basic tool call, and searching inside lists and groups.

## Open product questions
None. Proposed decisions are listed in the build report.

## Risks
- An app may have rules for its data that the platform does not know, such as "one entry per day". Its developer has to opt out.
- An app that offers its own tool for an action and forgets to opt out gives the assistant two ways to do it.

## Engineering decisions
- **Made from the manifest, not stored.** The tools for a data type are `find-`, `add-`, `change-` and `delete-` plus its name. An app's own names cannot contain a hyphen, so a clash is impossible and needs no check at install.
- **One write path.** Basic tools use the same session, staging and confirmation as app tools. Only the step that would start a page differs.
- **Opt-out:** `"basicTools": ["find", "add"]` in a data type lists what is allowed, and `[]` allows none. Without it, all four are on. It is part of the data type, so changing it counts as a change to what the person agreed to.
- **One way to do each thing.** An app with its own tool for an action should leave that basic action out. Quick Log does this for add.
- **Changing and deleting also need read access.** Their answers, such as "this would not change anything", would otherwise let a caller test guesses against saved values. The check comes before the item is looked up.
- **No Add tool** when a type requires a field that it never describes, because nobody could fill it in.
- **Too long to approve:** a basic tool refuses an item that is over the preview limit, and says so.
- **Who provides a tool** is shown on the confirmation and in Activity, and starts each description in the assistant's tool list. Changes saved before this was recorded show only the tool's name.
- **Extra inputs** such as `_id`, `_limit` and `price-min` use characters that a field name cannot have.
- **Change** takes only the fields to change. `_remove` empties optional ones. Fields the app did not declare are kept, but cannot be set.
- **Dates:** a text field can now declare `"format": "date"` or `"date-time"`. The platform then checks the value on every save and offers from and to filters. Times are compared as moments, so different time zones work. Text without a format gets no range filter.
- **Finding** looks at each item of the type at most once, within the existing limit of 10,000 items or 8 MB per app. A result holds at most 50 items or 64 KB, and an item is never cut.
- **Text:** equals is exact, and contains ignores capitals. Sorting ignores capitals and uses the first 100 characters.
- **Cursors** hold the values of the last item, not a count, so adding and deleting do not move the next page. They work only for the same request. They are not secret or signed, because they cannot reach anything the request could not reach without them.
- **Changes between pages:** in time order nothing is missed or repeated, because the time an item was added never changes. When sorting by a field, an edited item can move past the cursor. In both cases the result says `changed: true` if anything in the app changed since the first page.
- **Items added in the same millisecond** are ordered by their random id. One session gives its items different times, so they keep their order.
- **Results are untrusted.** The platform's own sentence contains no text from the app. The assistant gets the data unchanged and separately, and the screen shows it in boxes with hidden characters marked. The screen shows at most 12 fields and 300 characters of each, and says how much is left out.
- **Change event:** the page gets `notifications/records/changed` after a confirmed change or an undo in its own app. It does not get one for its own saves, which could cause endless loops, or for other apps, whose use is private.
- **Quick Log** now reads all pages and listens for the event. It is version 2, so that it installs over version 1.
- **Saves reach storage before they are confirmed.** Room's default lost the last entry when the emulator's power was cut. Writes now wait for storage, and so do the files of an installed app. Cutting the power was tried by hand, because no automated test covers it.
- **No free text from the app in basic tools.** Descriptions and defaults are removed from the copied schema, and the tool list says that field names and allowed values come from the mini-app.
