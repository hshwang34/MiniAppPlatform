import type { Browser } from 'playwright';

/**
 * Stand-ins for photos from someone's phone. They are drawn here, so no real person's picture is needed and everyone
 * can use them. They are tidier than real photos.
 */
const hand = "font-family:'Bradley Hand','Segoe Print','Comic Sans MS',cursive";
const PHOTOS = {
  /** A drawing of a screen, on paper, on a table. */
  sketch: `<body style="margin:0;background:#8a6a4c"><div style="position:absolute;left:70px;top:60px;width:560px;height:850px;background:#f6f3ea;rotate:-2.5deg;box-shadow:8px 14px 30px #0007;filter:url(#w)">
<svg width="560" height="850" fill="none" stroke="#23314f" stroke-width="4" style="${hand}"><defs><filter id="w"><feTurbulence baseFrequency=".018" numOctaves="2" seed="4"/><feDisplacementMap in="SourceGraphic" scale="7"/></filter></defs>
<rect x="95" y="45" width="370" height="745" rx="36"/><g fill="#23314f" stroke="none"><text x="140" y="105" font-size="30">you get back</text><text x="150" y="190" font-size="84">18.40</text><text x="330" y="235" font-size="22">(BIG!)</text>
<text x="130" y="290" font-size="27">Ada owes you 12.10</text><text x="130" y="330" font-size="27">Sam owes you 6.30</text><text x="130" y="405" font-size="27">milk + eggs</text><text x="370" y="405" font-size="27">5.20</text><text x="130" y="430" font-size="19">Luca paid</text>
<text x="130" y="485" font-size="27">toilet paper</text><text x="370" y="485" font-size="27">7.90</text><text x="130" y="510" font-size="19">Ada paid</text><text x="130" y="565" font-size="27">pasta, wine</text><text x="370" y="565" font-size="27">14.00</text><text x="130" y="590" font-size="19">Luca paid</text><text x="165" y="727" font-size="34">+ add shopping</text></g>
<path d="M115 355H445M115 448H445M115 528H445"/><rect x="125" y="680" width="310" height="72" rx="30"/></svg></div></body>`,
  /** Something whose look someone loves. */
  flyer: `<body style="margin:0;background:#d9d7d2"><div style="position:absolute;left:80px;top:55px;width:540px;height:840px;background:#f4d62b;rotate:1.8deg;box-shadow:4px 10px 22px #0006;overflow:hidden;font-family:Impact,'Arial Narrow',sans-serif;color:#d3301f">
<div style="font-size:178px;line-height:.86;padding:26px 24px 0;letter-spacing:-3px">BINGO<br>NIGHT</div><div style="position:absolute;left:-40px;top:372px;width:640px;height:92px;background:#d3301f;color:#f4d62b;rotate:-5deg;font-size:62px;text-align:center;line-height:92px">EVERY FRIDAY! 8 PM</div>
<div style="position:absolute;left:36px;bottom:40px;width:270px;height:270px;border-radius:50%;background:#1c4fa1;color:#f4d62b;font-size:190px;text-align:center;line-height:270px">9</div><div style="position:absolute;right:34px;bottom:58px;font-size:52px;line-height:1;text-align:right;color:#1c4fa1">LOSERS<br>BUY THE<br>DRINKS</div></div>
<div style="position:absolute;left:320px;top:28px;width:70px;height:70px;border-radius:50%;background:#3b3b3b;box-shadow:3px 6px 9px #0008"></div></body>`,
  /** A handwritten list. */
  list: `<body style="margin:0;background:#5d6b64"><div style="position:absolute;left:60px;top:50px;width:580px;height:860px;background:repeating-linear-gradient(#fbfaf3 0 53px,#b9cbe0 53px 55px);rotate:2deg;box-shadow:6px 12px 26px #0007;${hand};color:#1f2a44;filter:url(#w)"><svg width="0" height="0"><filter id="w"><feTurbulence baseFrequency=".02" numOctaves="2" seed="9"/><feDisplacementMap in="SourceGraphic" scale="5"/></filter></svg>
<div style="font-size:33px;line-height:55px;padding:0 0 0 62px"><b>To read in 2027</b><br><br>Middlemarch<br>The Left Hand of Darkness<br>Pedro Páramo<br>Beloved<br>The Summer Book<br>Austerlitz<br>Things Fall Apart<br>The Waves</div></div></body>`,
} as const;
export type PhotoName = keyof typeof PHOTOS;

export async function takePhoto(browser: Browser, name: PhotoName): Promise<Buffer> {
  const page = await browser.newPage({ viewport: { width: 700, height: 960 } });
  try {
    await page.setContent(`<!doctype html><meta charset="utf-8">${PHOTOS[name]}`);
    return await page.screenshot({ type: 'jpeg', quality: 82 });
  } finally {
    await page.close();
  }
}
