/**
 * What no app here can do, and how a sentence promises it. English only: in other languages, the designer's instructions
 * and the coding agent's are the only guard.
 */
const IMPOSSIBLE: [what: string, promise: RegExp][] = [
  ['remind or notify anyone, or do anything while it is closed', /\bnotif(?:y|ies)\b|\b(?:be|get|gets|are|is|getting) notified\b|\b(?:sends?|gets?|gives?|receives?|uses?|with) (?:\w+ ){0,3}notifications?\b|\bnotifications? (?:every|at|when|before|if|on your|to remind|for)\b|\bpush (?:messages?|alerts?)\b|\bpings? (?:you|me|us)\b|\balarms? (?:goes|go|rings?|sounds?|wakes?)\b|\b(?:home|lock) screen widgets?\b|\bwidgets? on (?:\w+ )?(?:home|lock) screen\b|\breminds? (?:you|me|us|them|everyone)\b|\b(?:sends?|gets?|gives?|sets?) (?:\w+ ){0,3}(?:reminders?|alerts?)\b|\balerts? (?:you|me|us)\b|\bwakes? (?:you|me) up\b|\bin the background\b/i],
  ['use the internet, send anything or share with another phone', /\bsync(?:s|ed|hroni[sz]es?)?\b|\b(?:in|to|from) the cloud\b|\bfrom the (?:internet|web)\b|\b(?:on|from|over) the web\b|\b(?:looks?|finds?|searche?s?|plays?|goes?|posts?|saves?|saved|buys?) (?:\w+ ){0,3}online\b|\btoday['’]s (?:weather|forecast)\b|\bweather forecast\b|\bbacks? up (?:\w+ )?to\b|\b(?:their|his|her) own phones?\b|\bon (?:their|his|her|another|both|each other's|everyone's) (?:\w+ )?(?:phones?|devices?)\b|\bshared account\b|\b(?:sign|log)s? in\b|\blive (?:weather|scores?|prices?|news|traffic|data|results)\b|\b(?:downloads?|uploads?) \w+|\b(?:sends?|share|shares|e-?mails?) (?:\w+ ){0,4}(?:to|with) (?:your|my|a|the|other|another|friends?|family|others|someone|everyone)\b|\bother (?:phones?|people's phones?)\b/i],
  ['use the camera or keep photos', /\b(?:takes?|taking|snaps?|adds?|attach(?:es)?|uploads?) (?:\w+ ){0,2}(?:photos?|pictures?|selfies?)\b(?! you describe)|\bsnaps? (?:your|my|a|the)\b|\bcamera\b|\bscans?\b|\bbarcodes?\b|\bQR\b/i],
  ['use the microphone', /\bmicrophone\b|\brecords? (?:\w+ ){0,2}(?:audio|voices?|voice notes?|voice memos?)\b|\bit listens?\b|\blistens? to (?:you|your voice)\b/i],
  ['know where the phone is', /\bGPS\b|\btracks? (?:your|my) (?:location|route|position)\b|\b(?:your|my) current location\b|\b(?:route|run|ride|walk|trip)s? (?:\w+ ){0,3}on a map\b|\bknows? where (?:you|I) (?:are|am)\b/i],
  ['take payments', /\bpay(?:s|ments?)? (?:by|with|through) (?:\w+ )?(?:card|phone|paypal|wallet)\b|\bcheck ?out with\b|\bcharges? (?:your|my) card\b|\b(?:google|apple) pay\b|\bin-app purchases?\b/i],
];
const DENIED = /\b(?:can(?:no|')t|cannot|can’t|won['’]t|doesn['’]t|don['’]t|isn['’]t|not|no|never|without|instead of|nothing)\b/i;

/** Each promise in these texts that the phone won't let an app keep. A sentence that says it can't is honest. */
export function impossible(texts: (string | undefined)[]): { what: string; sentence: string }[] {
  const found = new Map<string, string>();
  for (const text of texts) {
    for (const sentence of sentences(text ?? '')) {
      if (DENIED.test(sentence)) continue;
      for (const [what, promise] of IMPOSSIBLE) if (!found.has(what) && promise.test(sentence)) found.set(what, sentence);
    }
  }
  return [...found].map(([what, sentence]) => ({ what, sentence }));
}
/** The same, in words for the AI. */
export const promises = (texts: (string | undefined)[]): string[] => impossible(texts)
  .map(({ what, sentence }) => `“${sentence.slice(0, 200)}” sounds like a promise, but an app here can't ${what}. Say what it does instead, or that it can't.`);

const sentences = (text: string) => text.split(/(?<=[.!?;])\s+|\n+/).map((s) => s.trim()).filter(Boolean);
/** In some more languages, because what someone doesn't want must not be lost. One sentence too many does no harm. */
const UNWANTED = /\b(?:no|not|never|none|without|don['’]?t|doesn['’]?t|won['’]?t|can['’]?t|shouldn['’]?t|isn['’]?t|avoid|hate|stop|remove|nie|nicht|kein\w*|ohne|jamais|pas|sans|aucun\w*|nunca|jamás|sin|ning[uú]n\w*|non|mai|senza|nessun\w*|não|sem|nenhum\w*|geen|niet|nooit|zonder)\b|않|말아|말고|없이|싫|안 |ない|しないで|なし|不要|别|不想|没有|никогда|\bне\b|без/iu;
/** The sentences that say what someone doesn't want, in their own words. */
export const denials = (text: string): string[] => sentences(text).filter((s) => UNWANTED.test(s));
