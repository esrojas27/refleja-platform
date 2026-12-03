// Native vector artwork rendered as PNG for mail clients that do not display SVG.
import { createRequire } from 'node:module';
import { fileURLToPath } from 'node:url';
import { mkdir, copyFile } from 'node:fs/promises';
import path from 'node:path';
const root = fileURLToPath(new URL('../', import.meta.url));
const require = createRequire(path.join(root, 'apps/web/package.json'));
const sharp = require('sharp');
const output = path.join(root, 'apps/web/public/email/welcome-v1');
await mkdir(output, { recursive: true });
await copyFile(path.join(root, 'apps/web/public/brand/RP_LOGO_PNG.png'), path.join(output, 'refleja.png'));
const icons = {
  envelope: '<rect x="23" y="31" width="54" height="39" rx="5"/><path d="m25 34 25 20 25-20"/>',
  lock: '<rect x="29" y="43" width="42" height="36" rx="5"/><path d="M37 43V31a13 13 0 0 1 26 0v12M50 57v9"/>',
  cursor: '<path d="m40 38 8 43 9-17 18 8-35-34Z M31 24l-6-9M47 21V9M62 27l8-10M27 41H15M29 55l-10 7"/>',
  'cursor-white': '<path d="m40 38 8 43 9-17 18 8-35-34Z M31 24l-6-9M47 21V9M62 27l8-10M27 41H15M29 55l-10 7"/>',
  guide: '<circle cx="49" cy="28" r="13"/><path d="M28 71V58a21 21 0 0 1 42 0 M37 52h37l-7 29H30l7-29Z M46 80l-3 9H22"/>',
  support: '<path d="M24 55V43a26 26 0 0 1 52 0v12M24 45h9v24h-9a6 6 0 0 1-6-6V51a6 6 0 0 1 6-6ZM76 45h-9v24h9a6 6 0 0 0 6-6V51a6 6 0 0 0-6-6ZM76 69v8a7 7 0 0 1-7 7H55"/><rect x="44" y="80" width="13" height="8" rx="4"/>',
  fiber: '<path d="m50 17 27 33-27 33-27-33Z"/><circle cx="50" cy="17" r="5"/><circle cx="77" cy="50" r="5"/><circle cx="50" cy="83" r="5"/><circle cx="23" cy="50" r="5"/>'
};
for (const [name, drawing] of Object.entries(icons)) {
  const color = name === 'fiber' ? '#06c5d4' : name === 'cursor-white' ? '#ffffff' : '#082a55';
  const svg = `<svg xmlns="http://www.w3.org/2000/svg" width="200" height="200" viewBox="0 0 100 100">${name === 'fiber' || name === 'cursor-white' ? '' : '<circle cx="50" cy="50" r="49" fill="#c7f0fa"/>'}<g fill="none" stroke="${color}" stroke-width="3.5" stroke-linecap="round" stroke-linejoin="round">${drawing}</g></svg>`;
  await sharp(Buffer.from(svg)).png().toFile(path.join(output, `${name}.png`));
}
const waves = Array.from({length: 18}, (_, index) => {
  const n = index * 8;
  return `<path d="M-90 ${n+55}C55 ${n+80} 58 ${n-110} 280 -30M420 1180C610 ${1100-n} 570 ${840-n} 790 ${810-n}"/>`;
}).join('');
const bg = `<svg xmlns="http://www.w3.org/2000/svg" width="680" height="1080" viewBox="0 0 680 1080"><defs><linearGradient id="bg" x2="0.35" y2="1"><stop stop-color="#ffffff"/><stop offset=".6" stop-color="#f7fdff"/><stop offset="1" stop-color="#c1f1fc"/></linearGradient></defs><path fill="url(#bg)" d="M0 0h680v1080H0z"/><g fill="none" stroke="#78c5df" stroke-width=".55" opacity=".55">${waves}</g><g fill="#01c6d5"><circle cx="118" cy="53" r="6"/><circle cx="610" cy="901" r="6"/></g><g fill="#ff9200"><circle cx="31" cy="44" r="5"/><circle cx="52" cy="970" r="5"/></g><circle cx="642" cy="837" r="7" fill="#b4d900"/></svg>`;
await sharp(Buffer.from(bg)).png().toFile(path.join(output, 'background.png'));
console.log('Generated welcome email artwork.');
