import { CATALOG, OR_ADDRESS, type Uses } from '../app/catalog.ts';

/**
 * What no app here can do, and how a sentence promises it. English only: in other languages, the designer's instructions
 * and the coding agent's are the only guard.
 */
const outside = (uses: Uses) =>
  !!uses.addresses?.length ||
  !!uses.blocks?.some((b) => CATALOG.some((c) => c.name === b.name && c.kind === 'service'));
const IMPOSSIBLE: [what: string, promise: RegExp, unless?: (uses: Uses) => boolean][] = [
  // Every app has a widget on Home, the platform's own first screen, so that may be promised. The phone's own screens are out of reach.
  [
    "do anything while it is closed, wake anyone or put something on the phone's own home screen or lock screen, only on Home inside the platform",
    /\block screen widgets?\b|\bwidgets? on (?:\w+ )?lock screen\b|\b(?:android|launcher) (?:home screen )?widgets?\b|\bwidgets? (?:on|for|in) (?:\w+ ){0,2}(?:android|launcher)\b|\bphone['’]s (?:own )?home screen\b|\bwakes? (?:you|me) up\b|\bin the background\b|\bpush (?:messages?|alerts?)\b/i,
  ],
  [
    'notify anyone at an exact time, only around it',
    /\b(?:notifi\w+|reminds?|reminders?|nudges?|alerts?|pings?)\b[^.!?]{0,80}\bat (?:exactly |precisely )?(?:\d|one\b|two\b|three\b|four\b|five\b|six\b|seven\b|eight\b|nine\b|ten\b|eleven\b|twelve\b|noon\b|midnight\b)|\b(?:timer|countdown|alarm)s?\b[^.!?]{0,60}\b(?:rings?|sounds?|wakes?|goes off|go off|buzz(?:es)?|notif\w+|reminds?|alerts?)\b|\balarm clock\b/i,
  ],
  // A notification has fixed words and a fixed time. It can't wait for something to happen.
  [
    'notify anyone when something happens, only at a time set beforehand',
    /\b(?:notif(?:y|ies)|reminds?|alerts?|pings?) (?:you|me|us) (?:when|if|as soon as|once|unless) (?:the (?:weather|price|temperature)|it (?:rains?|snows?|gets)|you(?:'re| are)? (?:arrive|leave|near|get to|haven't|have not|forget|forgot)|someone|your (?:friend|partner))\b/i,
  ],
  [
    'send anything or share with another phone',
    /\bsync(?:s|ed|hroni[sz]es?)?\b|\b(?:in|to|from) the cloud\b|\b(?:posts?|saves?|saved|buys?|plays?) (?:\w+ ){0,3}online\b|\bbacks? up (?:\w+ )?to\b|\b(?:their|his|her) own phones?\b|\bon (?:their|his|her|another|both|each other's|everyone's) (?:\w+ )?(?:phones?|devices?)\b|\bshared account\b|\b(?:sign|log)s? in\b|\buploads? \w+|\b(?:sends?|share|shares|e-?mails?) (?:\w+ ){0,4}(?:to|with) (?:your|my|a|the|other|another|friends?|family|others|someone|everyone)\b|\bother (?:phones?|people's phones?)\b/i,
  ],
  [
    `get anything from the internet unless \`uses\` names the block${OR_ADDRESS} it comes from`,
    /\bfrom the (?:internet|web)\b|\b(?:on|from|over) the web\b|\b(?:looks?|finds?|searche?s?|goes?) (?:\w+ ){0,3}online\b|\btoday['’]s (?:weather|forecast)\b|\bweather forecast\b|\blive (?:weather|scores?|prices?|news|traffic|data|results)\b|\bdownloads? \w+/i,
    outside,
  ],
  [
    'use the camera or keep photos',
    /\b(?:takes?|taking|snaps?|adds?|attach(?:es)?|uploads?) (?:\w+ ){0,2}(?:photos?|pictures?|selfies?)\b(?! you describe)|\bsnaps? (?:your|my|a|the)\b|\bcamera\b|\bscans?\b|\bbarcodes?\b|\bQR\b/i,
  ],
  [
    'use the microphone',
    /\bmicrophone\b|\brecords? (?:\w+ ){0,2}(?:audio|voices?|voice notes?|voice memos?)\b|\bit listens?\b|\blistens? to (?:you|your voice)\b/i,
  ],
  [
    'know where the phone is',
    /\bGPS\b|\btracks? (?:your|my) (?:location|route|position)\b|\b(?:your|my) current location\b|\b(?:route|run|ride|walk|trip)s? (?:\w+ ){0,3}on a map\b|\bknows? where (?:you|I) (?:are|am)\b/i,
    (uses) => !!uses.blocks?.some((b) => b.name === 'location'),
  ],
  [
    'take payments',
    /\bpay(?:s|ments?)? (?:by|with|through) (?:\w+ )?(?:card|phone|paypal|wallet)\b|\bcheck ?out with\b|\bcharges? (?:your|my) card\b|\b(?:google|apple) pay\b|\bin-app purchases?\b/i,
  ],
];
const DENIED =
  /\b(?:can(?:no|')t|cannot|can’t|won['’]t|doesn['’]t|don['’]t|isn['’]t|not|no|never|without|instead of|nothing)\b/i;

/** Each promise in these texts that the phone won't let an app keep. A sentence that says it can't is honest. */
export function impossible(texts: (string | undefined)[], uses: Uses = {}): { what: string; sentence: string }[] {
  const found = new Map<string, string>();
  for (const text of texts) {
    for (const sentence of sentences(text ?? '')) {
      if (DENIED.test(sentence)) continue;
      for (const [what, promise, unless] of IMPOSSIBLE)
        if (!found.has(what) && !unless?.(uses) && promise.test(sentence)) found.set(what, sentence);
    }
  }
  return [...found].map(([what, sentence]) => ({ what, sentence }));
}
/** The same, in words for the AI. */
export const promises = (texts: (string | undefined)[], uses: Uses = {}): string[] =>
  impossible(texts, uses).map(
    ({ what, sentence }) =>
      `“${sentence.slice(0, 200)}” sounds like a promise, but an app here can't ${what}. Say what it does instead, or that it can't.`,
  );

const sentences = (text: string) =>
  text
    .split(/(?<=[.!?;])\s+|\n+/)
    .map((s) => s.trim())
    .filter(Boolean);
/** In some more languages, because what someone doesn't want must not be lost. One sentence too many does no harm. */
const UNWANTED =
  /\b(?:no|not|never|none|without|don['’]?t|doesn['’]?t|won['’]?t|can['’]?t|shouldn['’]?t|isn['’]?t|avoid|hate|stop|remove|nie|nicht|kein\w*|ohne|jamais|pas|sans|aucun\w*|nunca|jamás|sin|ning[uú]n\w*|non|mai|senza|nessun\w*|não|sem|nenhum\w*|geen|niet|nooit|zonder)\b|않|말아|말고|없이|싫|안 |ない|しないで|なし|不要|别|不想|没有|никогда|\bне\b|без/iu;
/** The sentences that say what someone doesn't want, in their own words. */
export const denials = (text: string): string[] => sentences(text).filter((s) => UNWANTED.test(s));
