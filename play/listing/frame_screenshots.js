// [Harbor] Frames raw phone screenshots for the Google Play listing: a caption on Harbor's gradient above the
// screenshot, at 1080x1920 (9:16, which Play accepts for phone screenshots).
//
// Usage (needs Node and Playwright with Chromium):
//   node play/listing/frame_screenshots.js <folder with 1.png 2.png ...> <output folder>
// Screenshot N gets caption N from CAPTIONS below. Use clean screenshots: no personal names, emails, balances,
// notifications or copyrighted wallpapers.
const fs = require('fs');
const path = require('path');
const { chromium } = require('playwright');

const CAPTIONS = [
  ['Your home screen,', 'on every device'],
  ['Sync groups for', 'phones, tablets and work'],
  ['Import your layout', 'from screenshots'],
  ['At a Glance', 'weather, events and more'],
  ['Search apps, contacts', 'and the web'],
  ['Cloud backups', 'roll back any time'],
  ['Make it yours', 'icons, colors and grid'],
  ['Wallpaper sync', 'the same look everywhere'],
];

const page = (img, [title, subtitle]) => `<!doctype html><html><head><style>
  body { margin: 0; width: 1080px; height: 1920px; overflow: hidden;
         background: linear-gradient(160deg, #1597A0, #0B3D5C); font-family: 'Google Sans', Roboto, sans-serif; color: #fff; }
  .cap { text-align: center; padding-top: 110px; }
  .t { font-size: 72px; font-weight: 600; letter-spacing: -0.5px; }
  .s { font-size: 46px; opacity: .9; margin-top: 14px; }
  .shot { position: absolute; left: 50%; top: 420px; transform: translateX(-50%); width: 700px;
          border-radius: 48px; box-shadow: 0 30px 80px rgba(0,0,0,.35); border: 10px solid #111; }
</style></head><body>
  <div class="cap"><div class="t">${title}</div><div class="s">${subtitle}</div></div>
  <img class="shot" src="data:image/png;base64,${img}">
</body></html>`;

(async () => {
  const [src, out] = process.argv.slice(2);
  if (!src || !out) throw new Error('usage: frame_screenshots.js <input folder> <output folder>');
  fs.mkdirSync(out, { recursive: true });
  const browser = await chromium.launch();
  const tab = await browser.newPage({ viewport: { width: 1080, height: 1920 } });
  for (let i = 1; i <= CAPTIONS.length; i++) {
    const file = path.join(src, `${i}.png`);
    if (!fs.existsSync(file)) continue;
    await tab.setContent(page(fs.readFileSync(file).toString('base64'), CAPTIONS[i - 1]));
    await tab.screenshot({ path: path.join(out, `phone-${i}.png`) });
    console.log(`phone-${i}.png`);
  }
  await browser.close();
})();
