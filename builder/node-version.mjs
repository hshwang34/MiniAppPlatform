// Plain JavaScript, so that an older Node can run it and say what is wrong.
const version = process.argv[2] ?? process.versions.node;
const [major, minor] = version.split('.').map(Number);
if (major < 24 || (major === 24 && minor < 16)) {
  console.error(
    `This needs Node 24.16 or later, but Node ${version} is active. Switch first, for example with: nvm install 24.16`,
  );
  process.exit(1);
}
