// Builds one app. The builder always runs this in a sandbox: node build.mjs <app folder> <output> <cache>
import { appendFileSync, existsSync, readFileSync } from 'node:fs';
import { dirname, join, resolve, sep } from 'node:path';
import tailwind from '@tailwindcss/vite';
import react from '@vitejs/plugin-react';
import { build } from 'vite';

const [root, outDir, cacheDir] = process.argv.slice(2);
const src = root + sep + 'src' + sep;
// The app's page, and the page of its widget when the app has one.
const pages = ['index.html', 'widget.html'].map((name) => join(root, name)).filter((path) => existsSync(path));
const LIBRARIES = new Set(['react', 'react-dom', 'react/jsx-runtime', 'date-fns', 'lucide-react']);

/** Gives the agent clear errors about imports. The sandbox is what really keeps files private. */
const imports = {
  name: 'app-imports',
  enforce: 'pre',
  resolveId(source, importer) {
    const from = importer?.split('?')[0];
    if (!from?.startsWith(src) || source.startsWith('\0')) return null;
    if (LIBRARIES.has(source)) return null;
    if (from.startsWith(src + 'kit' + sep) && source === 'react-dom/client') return null;
    if (/[?#]/.test(source)) this.error(`"${source}" can't be imported with a "?" or "#" ending.`);
    if (/^\.\.?\//.test(source) && resolve(dirname(from), source).startsWith(src)) return null;
    this.error(`"${source}" can't be imported. Use your own files in src/ or: ${[...LIBRARIES].join(', ')}.`);
  },
  transform(code, id) {
    if (id.startsWith(src) && /\.tsx?$/.test(id) && /\bimport\s*\.\s*meta\b/.test(code))
      this.error("import.meta can't be used in a mini-app.");
  },
};

try {
  await build({
    root,
    cacheDir,
    base: './',
    configFile: false,
    envFile: false,
    publicDir: false,
    logLevel: 'error',
    plugins: [...(process.env.APP_RULES === 'off' ? [] : [imports]), react(), tailwind()],
    css: { postcss: { plugins: [] } },
    build: {
      outDir,
      emptyOutDir: true,
      target: 'es2022',
      assetsInlineLimit: 0,
      reportCompressedSize: false,
      // The preload helper uses fetch, which mini-apps cannot use.
      modulePreload: false,
      // The default name starts with a dot, which packages refuse.
      license: { fileName: 'licenses.md' },
      rolldownOptions: { input: pages },
    },
  });
  // The font's license must travel with the font.
  appendFileSync(
    join(outDir, 'licenses.md'),
    '\n## Instrument Sans\n\n' + readFileSync(join(src, 'kit/instrument-sans-OFL.txt'), 'utf8'),
  );
} catch (error) {
  console.error(error.message);
  process.exit(1);
}
