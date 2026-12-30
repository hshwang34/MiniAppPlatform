// What happens in a project, as the phone, the safety check and the service all read it. These follow
// contract/studio-api/schema.json. A test checks every event against it.
export type Step = 'described' | 'designing' | 'layouts' | 'building' | 'preview' | 'approved' | 'ready' | 'stopped';
export type StopReason = 'cancelled' | 'declined' | 'discarded' | 'limit' | 'interrupted' | 'failed';
export interface Picture {
  fileId: string;
  width: number;
  height: number;
  description: string;
}
export interface Choice {
  id: string;
  label: string;
}
export interface DraftPart {
  id: string;
  x: number;
  y: number;
  width: number;
  height: number;
  leadsTo?: string;
  name?: string;
}
export interface DraftScreen {
  id: string;
  title: string;
  picture: Picture;
  parts: DraftPart[];
}
export interface SimilarApp {
  appId: string;
  name: string;
  about: string;
  same: string;
  different: string;
}
export interface Note {
  about: 'for' | 'moment' | 'does' | 'keeps' | 'feel';
  title: string;
  text: string;
  guess: boolean;
}
export interface About {
  version: string;
  screen?: string;
  part?: string;
}
export type EventBody =
  | { type: 'said'; from: 'person' | 'agent'; text: string; photos?: Picture[]; about?: About }
  | { type: 'plan'; summary: string; assumptions: string[]; statements: string[] }
  | {
      type: 'layouts';
      layouts: { choice: string; name: string; description: string; picture: Picture }[];
      choices: Choice[];
    }
  | { type: 'progress'; text: string }
  | {
      type: 'preview';
      name: string;
      version: number;
      pictures: Picture[];
      stores: { title: string; fields: string[] }[];
      /** What kind of app it is, in a few words, as its card will say under the name. Left out when the listing is not complete. */
      tagline?: string;
      /** What the app uses besides saving, in the platform's words and from the manifest, such as "your sleep (30 days)". Left out when that is nothing. */
      uses?: string[];
      tools: { title: string; description: string; changes: boolean }[];
      resetsAccess: boolean;
      choices: Choice[];
    }
  | { type: 'question'; problem: string; question: string; stillWorks: string | null; choices: Choice[] }
  | { type: 'answered'; eventId: number; choice: string | null }
  | {
      type: 'ready';
      name: string;
      appId: string;
      version: number;
      resetsAccess: boolean;
      package: { fileId: string; fileName: string; bytes: number; sha256: string };
      /** Set when the project started from someone else's app. The phone passes it on, and the platform asks in stronger words. */
      remix?: true;
    }
  /** `usedUp`: the app has cost all it may, so a message makes nothing more until the limit is raised where the builder runs. */
  | { type: 'stopped'; reason: StopReason; text: string; stillWorks: string | null; usedUp?: true }
  | { type: 'ask'; question: string; choices: Choice[] }
  /** Apps that exist already. `name` and `about` come from the Playground, and only `same` and `different` from the designer. */
  | { type: 'similar'; apps: SimilarApp[]; choices: Choice[] }
  | {
      type: 'draft';
      version: string;
      from: string | null;
      name: string;
      description: string;
      screens: DraftScreen[];
      ideas: string[];
    }
  | { type: 'notes'; notes: Note[] }
  | {
      type: 'proposal';
      version: string;
      name: string;
      summary: string;
      statements: string[];
      guesses: string[];
      changes: string[];
      choices: Choice[];
    };
/** `yourTurn` is on the last event of an answer: nothing is running, and the next move is the person's. */
export type StudioEvent = { id: number; at: string; step: Step; yourTurn?: true } & EventBody;
