# MiniAppPlatform

**Describe a small app, and AI makes it for your phone. Then an assistant uses it for you, offline.**

You say "Track my daily stretching with one tap". A few minutes later the app is on your phone, tested and private. And you can ask your phone about it, or let it make changes, without opening the app.

<table>
  <tr>
    <td width="25%"><img src="docs/images/home.webp" alt="Screenshot: Home in dark mode, with a year of moods as colored squares, a sound diary, clothes for today and a red door"></td>
    <td width="25%"><img src="docs/images/life-in-pixels.webp" alt="Screenshot: Life in Pixels, a year of days as colored squares, with the button How was today?"></td>
    <td width="25%"><img src="docs/images/coin-jar.webp" alt="Screenshot: Coin Jar, a drawn jar with gold coins and $95 on its label"></td>
    <td width="25%"><img src="docs/images/suitcase.webp" alt="Screenshot: Suitcase, a packing list drawn as an open suitcase with 1 of 3 things in"></td>
  </tr>
</table>

*Real screenshots from the Android emulator, with sample data. The AI builder made every one of these apps.*

> **Status:** a working prototype. It runs in the Android emulator, and has not been tried on a real phone yet.

## Three agents, one job each

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/images/diagrams/overview-dark.svg">
  <img src="docs/images/diagrams/overview-light.svg" width="100%" alt="Diagram: the designer and the builder run on your computer. On the phone, Studio is in the online part. The assistant, the mini-apps and the saved items are in the offline part, behind the gateway.">
</picture>

| | Its job | Where it runs | Who has the last word |
| --- | --- | --- | --- |
| **Designer** | Finds out what you want, and draws it | Your computer, with Claude Sonnet | You |
| **Builder** | Writes the app, and proves that it works | Your computer, with Claude Opus | Automatic checks, then you |
| **Assistant** | Uses your apps for you | **On the phone, with no internet** | Fixed rules, and an Undo button |

**The main idea: AI proposes, and ordinary code decides.** No agent can approve its own work.

### 1. The designer

<table>
  <tr>
    <td width="30%"><img src="docs/images/designer.webp" alt="Screenshot: the designer's drawing of a weather app with a moon, and below it what it understood and an idea to add"></td>
    <td>

**It draws the app before anyone writes code**, because changing a drawing is quick and cheap.

- Asks a few short questions, and never more than three before the first drawing
- Shows ideas and drawings that you change by talking: "Make it dark"
- Says what it guessed, so you can correct it
- Ends with a short list of promises, such as "One tap marks today". You agree to them before the app is built

</td>
  </tr>
</table>

### 2. The builder

<table>
  <tr>
    <td width="30%"><img src="docs/images/builder.webp" alt="Screenshot: the finished Stretching app in the chat, with the words It's ready and the button Open Stretching"></td>
    <td>

**It writes the tests first, then the app.** The tests come from what you agreed to, and then they are locked, so the builder can't quietly make them easier.

- Every version is opened and tried in a real browser. Problems go back to the builder to fix
- A second AI looks for harmful apps, such as a fake bank sign-in
- Nothing is installed until you approve it
- Every app has a spending limit, and a build that breaks off can go on where it stopped

</td>
  </tr>
</table>

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/images/diagrams/builder-dark.svg">
  <img src="docs/images/diagrams/builder-light.svg" width="100%" alt="Diagram: tests, then the app, then the widget. Code checks each step and sends problems back. Then a safety check follows, and you approve.">
</picture>

### 3. The assistant

<table>
  <tr>
    <td width="30%"><img src="docs/images/assistant.webp" alt="Screenshot: the assistant is asked How much is saved in Coin Jar? and answers There is $95 in the jar, and no goal yet"></td>
    <td>

**It runs entirely on the phone.** What you type and what you saved never go to an AI company.

- A model small enough for a phone makes mistakes. So it only picks an action, and code does the rest: finding the right item, working out dates and checking the values
- It can use an app only after you allow it
- If a request is unclear, it asks
- Every change is recorded and can be undone

</td>
  </tr>
</table>

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/images/diagrams/assistant-dark.svg">
  <img src="docs/images/diagrams/assistant-light.svg" width="100%" alt="Diagram: a request goes through the tool search, the model, the checks and the gateway, and is saved. A wrong call goes back to the model once.">
</picture>

## What we measured

| | Result | Good to know |
| --- | --- | --- |
| **Builder** | 6 of 6 test apps finished, for $0.62 to $1.83 each | Two weather apps made earlier ran into their spending limit |
| **Assistant** | 40 of 40 new requests right, in about 5 seconds each | Plainly worded requests, on a laptop. It is slower in the emulator |
| **Offline apps** | Android blocked every way out to the internet that we tried | Tested on Android 12 and 17 emulators |

These are small tests. They show a direction, not a proof. [All results, also the weak ones](docs/HOW-IT-WORKS.md#where-it-stands).

## Built with

- **Phone:** Kotlin, Jetpack Compose, and LFM3 1.7B, a small AI model that runs on the device with LiteRT-LM.
- **Builder:** TypeScript, Node.js and Claude. The mini-apps are written in React.

## Read more

- **[How it works](docs/HOW-IT-WORKS.md)**: the technical side of each agent, security, and where to start in the code
- **[Decisions](docs/product/DECISIONS.md)**: every choice, with the options we turned down
- **[Build and run it](docs/DEVELOPING.md)**: what to install, how to test, and where things are
- **[How we work](docs/product/README.md)**: the owner decides what and why, and AI agents write the code. To change something yourself, start with [CONTRIBUTING](CONTRIBUTING.md)

## License

[MIT](LICENSE). The assistant's AI models and a few other parts have [their own licenses](docs/DEVELOPING.md#licenses).
