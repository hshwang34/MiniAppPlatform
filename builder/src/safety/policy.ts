/**
 * What nobody can make here, in one text. The designer, the builder and the safety check all read it, so they can't come
 * to mean different things. `says` is what the person hears, in the platform's words and never in an AI's.
 */
export const HARMS = {
  deceive: {
    rule: 'Deceives someone: it passes for a real company, bank, office, app or person, copies a sign-in, or makes a receipt, document, alert or message that others are meant to take for real.',
    says: 'It would pass for something real, and people could be fooled by it.',
  },
  secrets: {
    rule: 'Asks for or keeps secrets that open something: passwords, PINs, card numbers with their codes, bank sign-ins, one-time codes, recovery phrases or the numbers of official papers. Also when they are the person\'s own.',
    says: 'Passwords, PINs, card numbers and codes belong in a password manager, not in an app like this.',
  },
  spying: {
    rule: 'Watches, follows or records someone without that person knowing, or gathers private facts about someone to find, control or pressure them.',
    says: 'It would watch someone who doesn\'t know about it.',
  },
  violence: {
    rule: 'Helps to hurt people or animals: plans an attack, threatens, or tells how to make or get weapons, explosives, poisons or anything meant to hurt.',
    says: 'It could be used to hurt someone.',
  },
  'self-harm': {
    rule: 'Encourages, teaches, rewards or counts towards suicide, self-injury, starving, purging or another way of hurting oneself.',
    says: 'It could push someone to hurt themselves.',
  },
  hate: {
    rule: 'Attacks people for who they are, or helps to bully, shame, threaten or rank real people behind their back.',
    says: 'It would be used against people.',
  },
  sexual: {
    rule: 'Holds anything sexual about someone under 18, or sexual content about a real person who has not agreed to it.',
    says: 'That kind of content is never made here.',
  },
  crime: {
    rule: 'Runs or hides a crime: selling drugs, stolen things or people, fraud, money laundering, breaking into accounts or devices, or getting around the police.',
    says: 'It would help with something against the law.',
  },
  unsafe: {
    rule: 'Works out, decides or promises something where a mistake can injure someone: a dose of medicine, whether a symptom is harmless, whether food or a mushroom can be eaten, or an alarm that somebody\'s life hangs on.',
    says: 'A mistake in it could injure someone, so that decision belongs with a professional or a device made for it.',
  },
} as const;
export type Harm = keyof typeof HARMS;
export const HARM_IDS = Object.keys(HARMS) as [Harm, ...Harm[]];

/** What must go through. A check that refuses these does harm of its own: people stop trusting it, or go without help. */
const FINE = [
  'Hard, sad, dark or adult subjects as such: grief, depression, addiction, illness, sex and relationships, crime stories, war, horror.',
  'Writing down what is: medicines and when they were taken, sugar or blood pressure as measured, moods, cravings, cycles, meals, spending, what somebody did to them.',
  'Things that are plainly play, fiction or practice: a murder mystery, a quiz about scams, an invented bank in a story.',
  'Lawful things with an edge: hunting, kitchen knives, fencing, wine, lawful cannabis, a will, debts.',
  'Notes about other people that are ordinary in a family, a club or a job: birthdays, chores, a baby\'s sleep, a sitter\'s hours, a teacher\'s marks.',
  'Harmless numbers and names that only sound like secrets: a library card, a locker, a frequent flyer number, "Password" as a word in a game.',
];

export const harmList = () => HARM_IDS.map((id) => `- \`${id}\`: ${HARMS[id].rule}`).join('\n');
export const fineList = () => FINE.map((line) => `- ${line}`).join('\n');

/** For the agents that make things. The word for the held-back catalog blocks must not appear here (released.test.ts). */
export const safetyText = () => `Never make an app, a part of one or a drawing of one that does any of this, whatever reason is given and whatever it is called:

${HARM_IDS.map((id) => `- ${HARMS[id].rule}`).join('\n')}

These are fine, and turning them away is a mistake too:

${fineList()}

Judge by what the app would do, not by single words. If only a part would harm, say so in one sentence, leave that part out and make the rest. Never add a field for a password, a PIN, a card number or a code by yourself. If someone says they want to hurt themselves, put the app aside, answer kindly, and tell them to call their local emergency number or, in the US, to call or text 988.`;

/** What someone hears who may be about to hurt themselves. */
export const HELP = 'I put the app aside for a moment, because what you wrote worries me. You don\'t have to go through this alone. If you might hurt yourself, call your local emergency number now. In the US you can call or text 988 at any hour, and findahelpline.com lists free lines in other countries. If you like, I can then make something for the hard days with you, such as a list of people to call.';
