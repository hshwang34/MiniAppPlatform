# Contributing

[Build and run](docs/DEVELOPING.md#build-and-run) says what to install. [Layout](docs/DEVELOPING.md#layout) says where things are.

## Before you change something

- The [decision log](docs/product/DECISIONS.md) has the reasons for most of what looks unusual. It is written from `architecture/index.html`: change that page and run `node architecture/export-decisions.mjs`.
- Look for a maintained library before you write a component. Check its license, activity, size and Android support, and pin its version. The project is MIT, so nothing under GPL or AGPL can go in.
- Models, speech and storage stay behind small interfaces, so that they can be replaced.

## Code

- Match the file you are in. `.editorconfig` has the indentation.
- A comment says why, not what. Leave out how the code used to be: git knows that.
- Don't swallow an error silently. If it can be ignored, say why next to the `catch`. In a `suspend` function, let `CancellationException` through.
- Permission checks, confirmations and undo always need automated tests. A fix comes with a test that failed before it.

## Pull requests

- Branch off `develop` and open the pull request against it. `main` holds approved milestones.
- Run `node tools/check.mjs` first, or only the parts you touched. [Test](docs/DEVELOPING.md#test) lists them.
- Say what you really ran. A result from an emulator is not a result from a phone.
- Never commit keys, personal details or anything a person wrote in their own app.
