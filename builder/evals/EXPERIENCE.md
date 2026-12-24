# What making an app should feel like

This is what the designer is measured against. `npm run evaluate` lets simulated people make apps in the real page, and a judge reads this file next to what happened.

**In one sentence:** someone with half an idea and a phone in one hand sees something of their own within seconds, shapes it by reacting to it, and knows exactly what they will get before anything is built.

## The flow

| Step | What the person does | What we do | How fast |
|---|---|---|---|
| **1. Begin** | Says a wish in a few words, or shows a photo: a sketch, something they like the look of, or a list on paper | Show that we understood, in their words. Never ask for a "better prompt" | A first reaction within 6 seconds |
| **2. Understand** | Answers with a tap | Ask only what would change the app. None when the wish is clear, usually one, three at most | 6 seconds each |
| **3. Choose a direction** | Looks at a few small examples and taps the one that feels right, or says "surprise me" | Offer approaches that work differently **and** look different, drawn with their own words. A direction is an idea, not a color | 8 seconds |
| **4. See it** | Taps through a draft that already looks finished | Draw what they chose. One thing leads, and it could only be theirs | Something to see within 10 seconds |
| **5. Shape it** | Says or taps what should be different, points at a part, tries another look, goes back | Change only that, and suggest what they may not have thought of | Something to see within 5 seconds |
| **6. Agree** | Reads a short list of what it will do and what we guessed | Say it plainly, with no surprises. They start the build, never we | 6 seconds |

## What we learned from others

- **Questions save rounds when they are about real use.** A reviewer of a phone maker's widget builder praised "should weight be recorded per set, or once per session?". One good question saved a revision.
- **Directions come before details.** Design tools offer different layouts and different moods as one-tap choices, and keep the first idea when someone tries another.
- **The next step is offered, not demanded.** Short suggestions next to a draft help people who don't know what is possible.
- **Approval is a moment of its own.** Plan first, build after a clear yes.
- **What annoys people:** limits they find out about late, wishes that are quietly ignored, a preview that differs from the result, and having to repeat themselves.

## The rules that never bend

1. **Say limits early.** When something can't be done, say so in the first answer that touches it, and offer the nearest thing that works.
2. **Never ask twice,** and never ask what they already said or showed.
3. **Nothing changes that they didn't ask for.**
4. **Plain words.** No technical terms, no flattery, no filler.
5. **There is always a way on:** something to tap, and room to say it in their own words.

## How it is measured

Two kinds of checks, and neither replaces trying it with real people:

- **Measured by the program:** how long each step took, how many questions, repeated questions, failed rounds, and what it cost.
- **Judged by an AI:** yes-or-no questions with proof, about the conversation and the pictures. They are in [`src/evaluate/checks.ts`](../src/evaluate/checks.ts).

Simulated people are politer, more patient and more talkative than real ones, so a good score is a floor and not proof. Three of them are kept back: we never improve the designer by looking at how they fared, only check at the end that it works for them too.
