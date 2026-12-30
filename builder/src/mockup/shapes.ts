import { z } from 'zod';
import { planShape, usesShape } from '../app/plan.ts';
import { COLORS, THEMES, type ColorName, type ThemeName } from './looks.ts';

// What the designer's AI may send, tool by tool. The descriptions are part of its instructions.

/** One screen of a mockup. `data-go="id"` on anything in it leads to another screen. An `id` makes it a part that can be changed alone. */
export const screen = z.strictObject({
  id: z.string().regex(/^[a-z][a-z0-9-]{0,30}$/, 'Use small letters, digits and dashes.'),
  title: z.string().min(1).max(40),
  html: z.string().min(1).max(20_000).describe('The content of the page body, with realistic example text.'),
});
const css = z
  .string()
  .max(20_000)
  .describe(
    'Only the rules for the app\'s own objects, whose class names begin with "x-". Empty when the parts are enough.',
  );
const design = z
  .string()
  .min(1)
  .max(500)
  .describe(
    "Your idea, before you draw it, in a few words each: the one large thing, light or dark, which layout and instruments, the app's own objects if any (at most three), and what the mark of color means.",
  );
const theme = z
  .enum(Object.keys(THEMES) as [ThemeName, ...ThemeName[]])
  .optional()
  .describe('Leave it out. Your own `css` is the design.');
const color = z
  .enum(Object.keys(COLORS) as [ColorName, ...ColorName[]])
  .optional()
  .describe('Only together with `theme`.');
const name = z.string().trim().min(1).max(40).describe('Two or three plain words, such as "Year first".');
const description = z
  .string()
  .trim()
  .min(1)
  .max(300)
  .describe('What is special about it as it is now, with one honest drawback.');
const say = z.string().trim().min(1).max(400).describe('One or two short sentences to the person.');

export const app = z.strictObject({
  summary: planShape.shape.summary,
  statements: planShape.shape.statements
    .min(3)
    .describe(
      '3 to 8 things that will be true and can be checked by using the app. They become the lines s1, s2 and so on.',
    ),
  assumptions: planShape.shape.assumptions.describe('They become the lines a1, a2 and so on.'),
  uses: usesShape.optional(),
});
/** The same as the AI writes it. One line that is too long must not send all of it back, so lengths are checked once it is kept. */
export const wholeApp = z
  .strictObject({
    summary: z.string().min(1).describe('What the app is, in plain words for the person, in at most 600 characters.'),
    statements: z
      .array(z.string().min(1))
      .describe(
        '3 to 8 things that will be true and can be checked by using the app, each in at most 200 characters. They become the lines s1, s2 and so on.',
      ),
    assumptions: z
      .array(z.string().min(1))
      .describe('At most 8 guesses, each in at most 200 characters. They become the lines a1, a2 and so on.'),
    uses: usesShape.optional(),
  })
  .describe(
    'What the whole app will do. Send it when nothing is written down yet. After that, send only `lines` and `uses`.',
  );

/** What the designer must know before a build. The person sees this list fill up. */
export const ABOUT = {
  for: "What it's for",
  moment: 'When you use it',
  does: 'What you do in it',
  keeps: 'What it remembers',
  feel: 'How it feels',
} as const;
export type About = keyof typeof ABOUT;
export type Brief = Partial<Record<About, { text: string; guess?: boolean }>>;
const learned = z
  .array(
    z.strictObject({
      about: z.enum(Object.keys(ABOUT) as [About, ...About[]]),
      text: z
        .string()
        .trim()
        .min(1)
        .max(160)
        .describe('One short line in plain words, such as "In bed, before sleeping".'),
      guess: z.boolean().optional().describe("True when they didn't say it and you filled it in."),
    }),
  )
  .max(5)
  .describe('What is new or different since you last wrote it down. Leave out what stayed the same.');

const question = z.strictObject({
  question: z.string().trim().min(1).max(160).describe('One question, in everyday words, about one thing.'),
  options: z
    .array(
      z.strictObject({
        label: z.string().trim().min(1).max(40),
        detail: z.string().max(90).optional().describe('What that would mean for the app.'),
      }),
    )
    .min(2)
    .max(4)
    .describe(
      "Real alternatives that lead to different apps, the likeliest first. They can also type their own answer or let you choose, so don't add those.",
    ),
  several: z.boolean().optional().describe('True if more than one can be picked.'),
});
export type Question = z.infer<typeof question>;
export const askShape = question.extend({ learned: learned.optional() });

// Models write fields in this order. The picture comes before what is said about it, so each can be shown early.
export const directionsShape = z.strictObject({
  say: say.describe('One short sentence that shows you understood, and asks which one is closest.'),
  directions: z
    .array(
      z.strictObject({
        name,
        idea: z
          .string()
          .trim()
          .min(1)
          .max(110)
          .describe('What you do in it and why someone would want it, in one short sentence.'),
        design,
        css: z
          .string()
          .max(4000)
          .describe('Only the rules for its own objects, whose class names begin with "x-". Often empty.'),
        html: z
          .string()
          .min(1)
          .max(4000)
          .describe(
            'The most telling part of its first screen, with their own words. Few elements, each one drawn well.',
          ),
        theme,
        color,
      }),
    )
    .max(4)
    .describe(
      'They work differently and look different. Three are usually right, and two are the fewest. When some are kept already, only the others.',
    ),
  learned: learned.optional(),
});

const lines = z
  .array(
    z.strictObject({
      line: z.string().describe('"summary", a line such as "s3" or "a1", "new-statement" or "new-assumption".'),
      text: z.string().max(600).describe('The whole new line. Empty removes it.'),
    }),
  )
  .max(20);

/** The app's name and words come from the Playground, so only what is compared is written here. */
export const offerShape = z.strictObject({
  say: say.describe('One short sentence: there is already an app like this.'),
  apps: z
    .array(
      z.strictObject({
        id: z.string().max(200).describe('Exactly as find_similar gave it.'),
        same: z.string().trim().min(1).max(120).describe('What it does that they asked for, in one short sentence.'),
        different: z
          .string()
          .trim()
          .min(1)
          .max(120)
          .describe('One real difference from what they asked for, in one short sentence.'),
      }),
    )
    .min(1)
    .max(2),
  learned: learned.optional(),
});

export const buildShape = z.strictObject({
  say: say.describe('One or two short sentences that sum up what they are about to get.'),
  app: wholeApp.optional(),
  changes: z
    .array(z.string().min(1).max(200))
    .max(10)
    .optional()
    .describe('Only when the real app exists: everything that will be different in it, each in one short sentence.'),
  uses: usesShape
    .optional()
    .describe(
      'Only when what the app uses changes: all of it as it will be. An empty object when it uses nothing any more.',
    ),
  lines: lines
    .optional()
    .describe(
      'What the list of the app still lacks, such as a guess about something that is open. Nothing that needs another drawing.',
    ),
  learned: learned.optional(),
});

const ideas = z
  .array(z.string().trim().min(1).max(44))
  .min(1)
  .max(3)
  .optional()
  .describe(
    'Two or three things they may want next, as they would say them, such as "Let it droop when it\'s thirsty". They tap one to get it.',
  );

// The order matters. Models write fields in this order, and a draft is shown as soon as its drawing is whole.
export const showShape = z.strictObject({
  say,
  mockups: z
    .array(z.strictObject({ name, description, design, css, screens: z.array(screen).min(1).max(5), theme, color }))
    .min(1)
    .max(3),
  ideas,
  learned: learned.optional(),
});

export const step = z.strictObject({
  screen: z.string().describe('The id of the screen.'),
  part: z.string().min(1).describe('The id of the element.'),
  do: z
    .enum(['replace', 'remove', 'before', 'after', 'end'])
    .describe('"before", "after" and "end" (inside it, at the end) add something and keep the part.'),
  html: z.string().max(20_000).optional().describe('Not for "remove". When you replace a part, keep its id.'),
});

const drawing = {
  // Required, because models write required fields first. A draft can be seen as soon as this is whole.
  parts: z
    .array(step)
    .max(40)
    .describe('The smallest parts that do the job, one after the other. Empty if only the CSS changes.'),
  addScreens: z.array(screen).max(4).optional(),
  removeScreens: z.array(z.string()).max(4).optional(),
  css: css.optional().describe('Rules to add. They win over earlier ones, so never repeat what is there.'),
  wholeCss: css
    .optional()
    .describe('Only when you were told that the css itself is wrong: all of it, in place of the old css.'),
  theme: theme.describe('Only for a version that wears a ready-made theme.'),
  color: color.describe('Only for a version that wears a ready-made theme.'),
};

export const changeShape = z.strictObject({
  from: z.string().describe('The version to change, such as "v2".'),
  say,
  ...drawing,
  name: name.optional().describe('Only when the old name no longer fits.'),
  description,
  ideas,
  learned: learned.optional(),
});
/** The part of a change that can be drawn before the rest has arrived. */
export const drawingShape = z.object(drawing);
