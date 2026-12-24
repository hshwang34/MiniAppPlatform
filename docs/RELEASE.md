# What a public release still needs

**Status:** options and recommendations, written on 2026-12-24. Nothing here is decided or built, and no keys were made. All choices are **Proposed** until the owner confirms them.

Today both apps can be built as a release, but the result isn't useful: it can't install a mini-app, and its assistant has no model. No release build has been tried in an emulator or on a phone.

## 1. Which mini-apps a release accepts

The platform app installs a package only if it knows the key that signed it. A debug build knows the project's development key and your own. In a release `TRUSTED_KEYS` is empty ([`app/build.gradle.kts`](../app/build.gradle.kts)), so every package is refused. The Playground's packages aren't in a release either.

Each person's builder signs with its own key, so no key that we build in could cover them.

| Option | Good | Bad |
|---|---|---|
| **A. Trust a person's own builder when they pair it** | Fits how it works today. No server, and no key that opens every phone | New code. The companion does the pairing, so the platform must ask on its own screen and show which key it is about to trust |
| B. Build one project key into the release | Little code | Only we could sign apps. That needs a signing service, and whoever takes that key can sign for everybody |
| C. Let people turn the signature check off | Little code | Anything could be installed. The gateway's limits would be the only protection left |

**Recommendation: A.** Removing the pairing should also remove the key, and say what happens to apps that it signed. It needs a security review before it ships. A second, separate project key only for Playground apps can come later. The development key in `keys/` must never be trusted by a release.

## 2. How the model files reach the phone

The assistant needs LFM3 (1.44 GB) and, for search by meaning, the embedding model (0.37 GB). Developers copy them with [`push-models.sh`](../phone-agent/android/push-models.sh), which works only with a debuggable app. The platform app has no internet permission and should not get one. It checks the size and checksum of each file already ([`ModelFiles.kt`](../phone-agent/android/src/main/kotlin/dev/miniapp/phonemodel/ModelFiles.kt)).

| Option | Good | Bad |
|---|---|---|
| **A. The companion downloads them and hands them to the platform** | One tap, works without a store, and the platform stays offline | New code: resuming, Wi-Fi only, enough space, and a way to pass a large file between the apps |
| **B. The person downloads them and picks the files** | Smallest change, and nothing new goes between the apps | Several steps, and easy to get wrong |
| C. Google Play delivers them with the app | Google hosts them | Only with Play. A pack may be [1.5 GB compressed](https://developer.android.com/google/play/on-device-ai), so LFM3 just fits |

**Recommendation: B for a first test release, then A.** Both need the same check, so nothing is wasted. Without the files the app says so, and everything but the assistant works.

Two things to settle first:

- **License.** The [LFM Open License](https://www.liquid.ai/lfm-license) gives no commercial rights to companies with $10 million or more in yearly revenue. People should see that before the download. If we host copies ourselves, the license has to go with them.
- **Which phones can run it.** Memory and speed have only been seen on a laptop and in the emulator. Measure a real phone before promising anything.

## 3. Signing the two Android apps

No release signing is set up. Both apps must be signed **with the same key**, because Android then lets only them talk to each other. An app can be updated only with the key it was first signed with, so losing that key ends updates for everybody.

| Option | Good | Bad |
|---|---|---|
| **A. One key, kept offline by the owner, and signing on their computer** | Simple, and nothing online can sign a release | Needs a careful backup, and one person has to be there |
| B. The key as a secret in GitHub Actions | Releases without a person | Whoever can change a workflow could sign an app |
| C. Google Play keeps the key | Google guards it, and a lost upload key can be replaced | Only for Play. Both apps still have to share one key, which has to be checked before the first upload |

**Recommendation: A,** with two backups in different places, and its password somewhere else. Never use `.keys/`: that is for mini-app packages.

## 4. Where people get it

| Option | Good | Bad |
|---|---|---|
| **A. GitHub Releases** | Fits an open-source prototype. Two APKs with checksums | People have to allow the installation, and there are no automatic updates |
| B. Google Play, for testers | Updates by itself | A developer account, a privacy policy, forms and reviews, for two apps |

**Recommendation: A first.** Google also plans to [require verified developers](https://support.google.com/android-developer-console/answer/16561738) for apps from outside Play: in Brazil, Indonesia, Singapore and Thailand from September 2026, and everywhere in 2027. Check how that stands before the first release.

## 5. Versions

Both apps have `versionCode` 1 and `versionName` 0.1, written in two files. There are no tags. Android refuses an update that doesn't have a higher `versionCode`.

| Option | Good | Bad |
|---|---|---|
| **A. One number for both apps, in one file, raised by hand** | Easy to see and review | Can be forgotten |
| B. Made from the git tag | Can't be forgotten | Builds from a copy without tags get a wrong number |

**Recommendation: A,** with a tag such as `v0.2.0` on `main` for each release and a check that the two agree. A person may update one app and not the other, so newer and older versions of the two must be tried together. The connection between them has a version number for this (`version()` in [`IAssistantDoor.aidl`](../assistant/door/src/main/aidl/dev/miniapp/assistant/door/IAssistantDoor.aidl)).

## Before the first release

- [ ] The owner confirmed the choices above.
- [ ] The names `dev.miniapp.platform` and `dev.miniapp.companion` are final. They can't be changed afterwards.
- [ ] A release build of both apps installs, pairs, makes an app, installs it and updates it, on a real phone.
- [ ] A person's saved data survives an update of the platform app from the version before.
- [ ] The apps show the [license notices](../licenses/README.md) that they carry, and the known gaps in those are looked at.
- [ ] `node tools/check.mjs` passes, and the emulator tests pass on the same commit.
