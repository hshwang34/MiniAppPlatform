# Contributing

[Build and run](docs/DEVELOPING.md#build-and-run) says what to install. [Layout](docs/DEVELOPING.md#layout) says where things are.

## Before you change something

- The [decision log](docs/product/DECISIONS.md) has the reasons for most of what looks unusual. It is written from `architecture/index.html`: change that page and run `node architecture/export-decisions.mjs`.
- Look for a maintained library before you write a component. Check its license, activity, size and Android support, and pin its version. The project is MIT, so nothing under GPL or AGPL can go in.
- Models, speech and storage stay behind small interfaces, so that they can be replaced.

## Code

- `node tools/format.mjs` puts all code in one format, with lines of up to 120 characters: ktlint for Kotlin, Biome for TypeScript and JavaScript, ruff for Python. It needs `npm ci --ignore-scripts --prefix tools` once. Beyond that, match the file you are in.
- What an AI reads is not formatted, and neither is what is signed or has a checksum. `biome.jsonc` names those files. Some tests read source code or compare such texts, so run the tests of what you formatted.
- A file has up to 500 lines, and a function up to 80, without comments and empty lines. `node tools/sizes.mjs` checks it. `tools/sizes.json` lists what was longer already, with its size and why. That may shrink but not grow. Lower the number when it did, and rather split new code than add a line there. A flat layout or a table of data may be listed.
- One commit only changed the format. `git config blame.ignoreRevsFile .git-blame-ignore-revs` makes `git blame` look past it, as GitHub does by itself.
- A comment says why, not what. Leave out how the code used to be: git knows that.
- Don't swallow an error silently. If it can be ignored, say why next to the `catch`. In a `suspend` function, let `CancellationException` through.
- Permission checks, confirmations and undo always need automated tests. A fix comes with a test that failed before it.

## Pull requests

- Branch off `develop` and open the pull request against it. `main` holds approved milestones.
- Run `node tools/check.mjs` first, or only the parts you touched. [Test](docs/DEVELOPING.md#test) lists them.
- Say what you really ran. A result from an emulator is not a result from a phone.
- Never commit keys, personal details or anything a person wrote in their own app.
