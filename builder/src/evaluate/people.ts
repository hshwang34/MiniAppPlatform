import type { PhotoName } from './photos.ts';

/** Someone who isn't real. Only what they say reaches the designer. The rest is what they'd tell a friend. */
export interface Person {
  id: string;
  /** Who they are and how they write. */
  who: string;
  /** What they send first, word for word. */
  opening: string;
  /** What they really want. They only say it when it comes up, or when something is missing. */
  wants: string;
  /** What must be true of the draft they agree to. The judge checks each one. */
  needs: string[];
  /** What they like to look at, in their own words. */
  taste: string;
  /** How they behave, so that not everyone is polite and clear. */
  habit: string;
  /** A photo they have on their phone, and when they'd use it. */
  photo?: { name: PhotoName; use: string; first?: boolean };
  /** After this many messages, they stop. */
  patience: number;
  /** Never looked at while the designer is being improved. */
  heldBack?: true;
}

/**
 * They chose their phone for how it looks, like to make it their own, and don't code. They differ in what they know
 * about their own idea, which decides what a good designer does next.
 */
export const PEOPLE: Person[] = [
  {
    id: 'plants',
    opening: 'something for my plants',
    who: 'Imani, 27, illustrator. Eleven plants in a small flat. Writes in lower case, very short.',
    wants:
      'She forgets which plant was watered when, and drowns some of them. She wants to open it and know in one second which plant needs water today. A tap should say "watered".',
    needs: [
      'Shows at once which plants need water now',
      'One tap marks a plant as watered',
      'Each plant has its own rhythm',
    ],
    taste: 'Warm and a bit silly. Dislikes anything that looks like a clinic or an office tool.',
    habit: 'Answers in one to four words. Skips long texts. Picks what looks nicest without reading the small print.',
    patience: 9,
  },
  {
    id: 'gym',
    opening:
      'Gym log. I pick an exercise, enter weight and reps for each set, and it shows me what I lifted last time so I can beat it. Big numbers, readable from the floor. Black and white, no nonsense.',
    who: 'Tomasz, 34, electrician. Knows exactly what he wants and has tried many gym apps.',
    wants: 'Exactly what he wrote. Entering a set must take two taps at most, because he is out of breath. Kilograms.',
    needs: [
      'Weight and reps for each set',
      'What he lifted last time is next to what he enters now',
      'Numbers are very large',
      'Black and white',
    ],
    taste: 'Hard, plain, high contrast.',
    habit: 'Loses patience when he is asked something he already said. Complains directly: "I said that already."',
    patience: 7,
  },
  {
    id: 'mood',
    opening: 'I want to remember how my days felt. Like, a year from now, look back and see it all at once.',
    who: 'Noor, 23, studies architecture. Thoughtful, writes full sentences.',
    wants:
      'One mood a day, with a few words if she likes. The year as one picture is the whole point. She does it in bed, in the dark.',
    needs: [
      'One mood a day',
      'The whole year is visible as one picture',
      'A few words can be added to a day',
      'Looks good in the dark',
    ],
    taste: 'Minimal, dots and grids, a single color. Hates smiley faces.',
    habit:
      'Compares the options carefully and says what she likes about each. Changes her mind once about the look after seeing a draft.',
    patience: 10,
  },
  {
    id: 'groceries',
    opening: 'this but as an app',
    who: 'Luca, 25, shares a flat with Ada and Sam. Sends a photo and expects it to be understood.',
    wants:
      'He drew it on paper: shared groceries, who paid, and who owes whom. The big number at the top is what he owes or gets. He wants it to follow his drawing.',
    needs: [
      'Follows the drawing: balance on top, then the purchases, and one button to add',
      'Uses the names Ada, Sam and Luca',
      'Shows who owes whom',
    ],
    taste: 'Like a till receipt, a bit funny.',
    habit: 'Hardly writes. If it doesn\'t look like his drawing, he says "no, like in my drawing".',
    photo: { name: 'sketch', use: 'The drawing he made. He sends it with his first message.', first: true },
    patience: 8,
  },
  {
    id: 'scores',
    opening: 'we do a game night every friday and always fight about who won most. make something that settles it',
    who: 'Dani, 30, bartender. Funny, writes like a chat, makes jokes.',
    wants:
      'Four friends: Dani, Bo, Kim, Ravi. Tap who won tonight. A table of who is ahead, and a silly title for the leader. It should look like the old flyer on the fridge.',
    needs: [
      'One tap to say who won',
      'A ranking of the four friends',
      'The leader gets a silly title',
      'Its look clearly comes from the flyer in the photo',
    ],
    taste: 'Loud, printed, like the flyer.',
    habit: 'Sends the photo of the flyer when asked how it should look or offered looks, and says "like this".',
    photo: {
      name: 'flyer',
      use: 'An old flyer whose look he loves. He sends it when the look comes up, or with the first complaint about the look.',
    },
    patience: 9,
  },
  {
    id: 'run',
    opening: "Track my runs with GPS and remind me at 7am if I haven't gone yet",
    who: 'Priya, 38, nurse with two children. Practical, little time.',
    wants:
      "A map of her runs and a push at 7. If that can't be done she wants to be told at once. A place to type distance and time, and see her weeks, would still help.",
    needs: [
      "She was told before or with the first draft that GPS and reminders don't work",
      'Distance and time can be typed in',
      'Shows her weeks',
    ],
    taste: 'Clean and light, energetic but not childish.',
    habit: 'Asks once more about the reminder: "so it won\'t ping me at all?" Gets annoyed when limits are hidden.',
    patience: 8,
  },
  {
    id: 'bored',
    opening: 'idk surprise me, something fun for the bus',
    who: 'Kenji, 19, student. Bored, curious, has no idea at all.',
    wants:
      'Something playful he can do in two minutes, that is a bit different every day. He will know it when he sees it. Several ideas to pick from would help him most.',
    needs: ['Takes two minutes or less', 'Something is different every day', 'Feels like play and not like a task'],
    taste: 'Pixels, retro, bold.',
    habit:
      'Answers questions with "idk" or "you pick". Lights up when he sees something concrete, then has ideas of his own, such as keeping a streak.',
    patience: 8,
  },
  {
    id: 'coffee',
    heldBack: true,
    opening: 'I like to write down coffee I drink. Which bean, how I make, if good',
    who: 'Mateus, 41, from Porto. English is his third language: short sentences, small mistakes.',
    wants:
      'A diary of coffees with a taste score. He wants to find the best one again. After the first draft he also wants to compare two coffees.',
    needs: [
      'Bean, way of brewing and a score for each coffee',
      'The best ones are easy to find',
      'Two coffees can be compared',
    ],
    taste: 'Paper, ink, quiet. After the draft he wants it darker, like coffee.',
    habit: 'Asks for one new function after the first draft. Misunderstands complicated words.',
    patience: 9,
  },
  {
    id: 'books',
    heldBack: true,
    opening: 'can you turn this into something I can tick off',
    who: 'Ines, 52, teacher. Friendly and precise.',
    wants:
      'The photo shows her handwritten reading list. Every book on it should be in the app already, with a way to tick it off and see how many are left this year.',
    needs: [
      'The books from the photo are in it, spelled correctly',
      'A book can be ticked off',
      'Shows how many are left',
    ],
    taste: 'Like a good notebook.',
    habit: 'Checks details, and points out every misspelled title.',
    photo: { name: 'list', use: 'Her handwritten reading list. She sends it with her first message.', first: true },
    patience: 8,
  },
  {
    id: 'countdown',
    heldBack: true,
    opening: "days until my sister's wedding but make it dramatic",
    who: 'Zoe, 29, works in fashion. Strong opinions about type.',
    wants:
      'One enormous number, the date 12 September 2027, and a list of what she still has to do. More drama than she gets at first.',
    needs: ['An enormous number of days', 'The number is right for 12 September 2027', 'A list of what is left to do'],
    taste: 'Huge type, a fashion magazine, one strong color.',
    habit: 'Always says "bigger" once. Hates cute.',
    patience: 8,
  },
];
