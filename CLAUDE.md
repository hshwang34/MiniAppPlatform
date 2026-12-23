# MiniAppPlatform

An open-source Android platform where users create mini-apps by describing them. A coding agent writes each mini-app plus a list of tools, and one master voice agent uses those tools through a gateway. Making a mini-app happens in a text chat with dictation; live voice belongs only to the master agent (D-017).

- The platform is the product. Example mini-apps (Life in Pixels, Sound Diary, Closet Agent, Side Quest) must be created through it, not hand-built. The one hand-made test app in stage 1 is the exception.
- `architecture/index.html` holds the architecture and the decision data. At every decision or progress change, update it, run `node architecture/export-decisions.mjs`, and republish the artifact `22adb1ae-77d2-427d-adc7-0240a26cdd31`.
- Mark a decision Accepted only when the owner chose or confirmed it. Otherwise use Proposed. Keep superseded entries.
- This repository will be public. Never add secrets, personal details or private planning notes. The project is MIT licensed, so do not add GPL or AGPL code.

## Engineering rules

- Prefer maintained libraries and platform features. Before writing a component of any size, check for an existing one and record why it was used or rejected.
- Before adding a dependency, check its license, recent activity, size and Android support. Pin versions.
- Write custom code only for what makes this project different: the mini-app format, the gateway and the Studio flow.
- Keep model, speech and storage providers behind small interfaces so they can be replaced.
- Test behavior first where practical. Permission checks, confirmations and undo always need automated tests.
- Report what was actually run. Emulator results are not real-device results.

## Git

- `develop` is the integration branch. Commit and push to it at the end of every stage. `main` holds approved milestones.
- Do feature work in a git worktree under `.claude/worktrees/`, never by switching branches in the main checkout.
- Commit with the GitHub no-reply address.
