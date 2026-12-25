// Import this first in a test that needs health or an address of the app's own. The catalog holds those back until
// they are finished and tested, and their rules must stay proven meanwhile. The catalog is read when it is first
// imported, so this line has to stand before every import that reaches it.
process.env.MINIAPP_CATALOG = 'everything';
