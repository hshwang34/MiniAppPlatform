# Apps in the Playground

Every signed `.miniapp` file in this folder goes into debug builds of the platform app, where people can try it and add it. The files are not in the repository, because each developer signs with their own key. Without any, the Playground shows only ideas to make.

`taglines.json` has a tagline for each app, by package ID: what kind of app it is, in two or three words, such as "Sleep tracking". A card shows the name and the tagline. The Playground shows the apps in the order of this file, and apps that aren't in it come last, with only their name.

`words.json` has the sentence that an app was made from, by package ID. The Playground's search looks in it and the first launch shows it, but a card never does. Leave an app out if it wasn't made from a sentence.

`<package ID>.png` and `<package ID>-dark.png` show an app's first screen, for light and for dark. They may hold example data, because the Playground shows what an app is like and not what someone saved. An app without them shows only its name. They are not in the repository either.

`<package ID>-widget.png` shows its small widget with example data, five wide and four high. A card in the Playground shows it instead of the first screen, because that has the app's name in it and the card says the name below. An app without a widget can have a piece of its first screen here.
