import react from '@vitejs/plugin-react';
import { defineConfig } from 'vite';

export default defineConfig({
  base: './',
  plugins: [react()],
  // The preload helper uses fetch, which mini-apps cannot use.
  build: { modulePreload: false, assetsInlineLimit: 0 },
});
