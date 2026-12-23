// The builder's own Vite build. Generated code supplies only src/.
import { join } from 'node:path';
import tailwind from '@tailwindcss/vite';
import react from '@vitejs/plugin-react';
import { build } from 'vite';

const [root, outDir, cacheDir] = process.argv.slice(2);
await build({
  root, cacheDir, configFile: false, envFile: false, logLevel: 'warn', publicDir: false,
  plugins: [react(), tailwind()],
  css: { postcss: { plugins: [] } },
  build: { outDir, emptyOutDir: true, assetsInlineLimit: 0, modulePreload: { polyfill: false }, rollupOptions: { input: join(root, 'index.html') } },
});
