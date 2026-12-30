/** Only the letters and digits, so that capitals and punctuation make no difference when two texts are compared. */
export const bare = (text: string) =>
  text
    .toLowerCase()
    .replace(/[^\p{L}\p{N}]+/gu, ' ')
    .trim();
