# Plan for the QA agent

For [brief 019](../briefs/019-quality-agent.md). Built in one worktree by one session, and reviewed once at the end.

**Rule for all of it:** an agent only proposes. A result counts when `src/quality/` repeats it without the agent.

| File in `builder/src/quality/` | Does | Used by |
|---|---|---|
| `walk.ts` | `Stage.walk(walk)` opens the app with fresh data and does a list of steps, also in the widget, and with the clock moved | everything below |
| `replay.ts` | `replay(stage, walk)` does a walk twice: `holds`, `breaks` or `unclear` | findings, faults |
| `widget.ts` | Compares the widget with the app without AI. A wrong press is a bug, and a number that differs is a doubt | the free part |
| `faults.ts` | Plants a fault in a copy, asks whether a promise breaks, and whether the builder's tests notice | the agent's second part |
| `session.ts` | The agent's tools, the lock on the files, the limits | the paid part |
| `verdict.ts` | Works, works with problems, broken, or could not tell | the report |
| `corpus.ts` | Finds an app and what was agreed | the command |
| `report.ts`, `run.ts` | The pages, and `npm run qa` | people |
| `planted.ts`, `measure.ts` | Apps with a known fault, and how many of them the agent finds | the measurement |

## What decides
- **A walk breaks** only at a step that expects something, or when the app itself reports an error. A step that can't be
  done, such as a button that isn't there, is a mistake in the walk: `unclear`.
- **A bug or a broken promise** needs a walk that breaks twice at the same step. A kept promise needs one that holds twice.
- **A planted fault counts** when a walk that held on the app breaks on the copy.
- **A fault of the measurement is found** when a walk breaks on the broken app and holds on the good one it was made from.
  So nobody has to judge whether the agent meant the right fault.

## Tests
Without AI and with prepared agents. The slow ones open a browser: `quality-walk`, `quality-session`. The rest are plain.

## Inputs that are easily missed
1. An older app that today's rules refuse: it is still tried from its own built files, and the rule is a note.
2. A browser that dies in the middle: `unclear`, never a bug.
3. An app without a widget, or that saves nothing: those parts say so and count for nothing.
4. An agent that stops, or runs out of money, before it hands anything in: every promise is "could not tell".
5. A limit reached between two apps: the report holds those that are done.
