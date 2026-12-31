import { build } from 'esbuild'; import fs from 'node:fs';
fs.rmSync('dist', { recursive: true, force: true }); fs.cpSync('static', 'dist', { recursive: true }); fs.rmSync('dist/icon.svg');
const o = { bundle: true, outdir: 'dist', target: 'chrome130', charset: 'utf8', logLevel: 'warning', legalComments: 'linked', define: { global: 'globalThis' }, alias: { crypto: './src/empty.js' } };
await build({ ...o, entryPoints: ['background', 'menu', 'popup', 'app'].map((x) => `src/${x}.js`), format: 'esm' });
await build({ ...o, entryPoints: ['src/content.js', 'src/offscreen.js'], format: 'iife' });
