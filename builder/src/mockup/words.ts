// How words are read here, and how they are set in for the AI.

/** The browser itself failed, not the drawing. */
export const HICCUP =
  /\btoo slow\b|\btimeout \d+ ?ms exceeded|\b(?:target|browser|page|context)\b.{0,40}\b(?:closed|crashed)/i;
/** Words that were meant for a tool, or for us. */
export const CODE =
  /```|<\/?[a-z][a-z0-9]*(?:\s[^>]*)?>|\b(?:show_mockups|change_mockup|offer_directions|propose_build|read_version|find_similar|offer_existing)\b/i;
export const QUESTION = /[?？؟](?:\s|["”’)]|$)/;
/** Their words, set in, so that no line of theirs can pass for one of ours. */
export const theirs = (text: string) => text.replace(/\r\n?|[\u2028\u2029\v\f\u0085]/g, '\n').replace(/\n/g, '\n    ');
/** Goes back, or names no draft but means an older one. */
export const BACK =
  /\b(?:back|undo|undone|revert|restore|earlier|previous(?:ly)?|before|original(?:ly)?|old(?:er)?|first|second|third|used to|again|instead|v\d+)\b/i;
/** Words that say something was drawn or changed. Without a drawing they are not true. English only. */
export const CLAIM =
  /\b(?:done|all set)\b[.!]|\bI(?:['’]ve| have| just)? (?:just |now |also )?(?:made|added|changed|moved|removed|updated|turned|put|replaced|redrew|drew|drawn|fixed|gave|given)\b|\b(?:is|are|looks?|shows?|has|have) now\b|\bnow (?:is|are|has|have|shows?|looks?|says?|opens?)\b|\bhere(?:['’]s| is| are) (?:the|your|a|an) (?:new|updated|first|draft|app|version|picture|design)\b/i;
export const listed = (words: string[]) => words.map((w) => `"${w}"`).join(', ');
