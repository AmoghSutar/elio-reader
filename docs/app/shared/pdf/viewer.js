// Shows one PDF as a single long page, always 900 units wide, so ink stays where it was drawn on every device.
import * as pdfjs from './pdf.mjs';
pdfjs.GlobalWorkerOptions.workerSrc = new URL('./worker.mjs', import.meta.url).href;

const WIDTH = 900, KEEP = 6;             // pages kept drawn around the visible ones
const box = document.getElementById('pages'), where = document.getElementById('where');
const pages = [];                        // { el, page, width, height, scale, task }

function say(text) { const m = document.getElementById('message'); m.textContent = text; m.hidden = false; }

async function open() {
  const data = await (window.__elioFile || fetch('/file.pdf').then(r => r.arrayBuffer()));
  if (window.__elioWorker) pdfjs.GlobalWorkerOptions.workerPort = await window.__elioWorker;
  const task = pdfjs.getDocument({ data, cMapUrl: new URL('./cmaps/', import.meta.url).href, cMapPacked: true, standardFontDataUrl: new URL('./standard_fonts/', import.meta.url).href, useWorkerFetch: false, isEvalSupported: false });
  let tries = 0;
  task.onPassword = (use, reason) => {
    const word = prompt(tries++ ? 'That password is not right. Try again:' : 'This PDF is protected. Password:');
    if (word === null) { task.destroy(); say('This PDF needs its password.'); } else use(word);
  };
  const pdf = await task.promise;
  // Every page gets its final height before anything is drawn, so nothing moves later.
  for (let n = 1; n <= pdf.numPages; n += 40) {
    const some = await Promise.all(Array.from({ length: Math.min(40, pdf.numPages - n + 1) }, (_, i) => pdf.getPage(n + i)));
    for (const page of some) {
      const v = page.getViewport({ scale: 1 }), el = document.createElement('div');
      el.className = 'page';
      el.style.height = Math.round(v.height * WIDTH / v.width) + 'px';
      pages.push({ el, page, fit: WIDTH / v.width, scale: 0, task: null });
      box.append(el);
    }
  }
  window.__elioTops = pages.map(p => p.el.offsetTop);
  where.hidden = false;
  addEventListener('scroll', later, { passive: true });
  visualViewport.addEventListener('resize', later);
  visualViewport.addEventListener('scroll', later);
  where.addEventListener('click', () => {
    const n = parseInt(prompt(`Go to page (1 to ${pages.length})`), 10);
    if (n >= 1 && n <= pages.length) scrollTo(0, window.__elioTops[n - 1]);
  });
  window.__elioGo = dest => go(pdf, dest);
  window.__elioLook = later;
  // For searching, on Android versions that cannot read a PDF's words themselves.
  window.__elioReadText = async () => {
    const all = [];
    for (const p of pages) all.push((await p.page.getTextContent()).items.map(i => i.str + (i.hasEOL ? ' ' : '')).join(''));
    window.__elioText = all.join('\f');
  };
  look();
  window.ElioApp?.layoutChanged();
}

let timer = 0;
function later() { clearTimeout(timer); timer = setTimeout(look, 90); count(); }

function visible() {
  const top = scrollY, bottom = top + innerHeight, tops = window.__elioTops;
  let a = 0, b = pages.length - 1;       // binary search, for very long files
  while (a < b) { const m = (a + b + 1) >> 1; tops[m] <= top ? a = m : b = m - 1; }
  let last = a;
  while (last + 1 < pages.length && tops[last + 1] < bottom) last++;
  return [a, last];
}
function count() {
  const [a, b] = visible(), mid = scrollY + innerHeight / 2;
  let n = a; while (n < b && window.__elioTops[n + 1] < mid) n++;
  where.textContent = `${n + 1} / ${pages.length}`;
}

function look() {
  count();
  const [a, b] = visible();
  const sharp = Math.min(devicePixelRatio * visualViewport.scale * (window.__elioZoom || 1), 6);
  pages.forEach((p, i) => { if ((i < a - KEEP || i > b + KEEP) && p.scale) clear(p); });
  const order = []; for (let i = a; i <= b; i++) order.push(i); order.push(b + 1, a - 1, b + 2);
  run(order.filter(i => pages[i]).map(i => [pages[i], i >= a && i <= b ? sharp : Math.min(sharp, 2)]));
}

let turn = 0;
async function run(list) {
  const mine = ++turn;
  for (const [p, scale] of list) {
    if (mine !== turn) return;
    if (p.scale < scale * 0.95 || p.scale > scale * 2.5) await draw(p, scale).catch(e => { if (e?.name !== 'RenderingCancelledException') console.error(e); });
  }
}
function clear(p) { p.task?.cancel(); p.task = null; p.scale = 0; p.el.replaceChildren(); }

async function draw(p, scale) {
  // Stay below what a tablet can hold: about 16 million pixels a page.
  const height = p.el.offsetHeight;
  scale = Math.min(scale, Math.sqrt(16e6 / (WIDTH * height)));
  const canvas = document.createElement('canvas');
  canvas.width = Math.round(WIDTH * scale); canvas.height = Math.round(height * scale);
  p.task?.cancel();
  p.task = p.page.render({ canvasContext: canvas.getContext('2d', { alpha: false }), viewport: p.page.getViewport({ scale: p.fit * scale }) });
  await p.task.promise;
  p.task = null;
  const old = p.el.querySelector('canvas');
  if (old) { old.replaceWith(canvas); old.width = 0; } else p.el.prepend(canvas);
  const first = !p.scale;
  p.scale = scale;
  if (first) await extras(p);
}

/** Selectable text and working links. */
async function extras(p) {
  const viewport = p.page.getViewport({ scale: p.fit });
  const text = document.createElement('div');
  text.className = 'text';
  text.style.setProperty('--scale-factor', p.fit);
  p.el.append(text);
  await new pdfjs.TextLayer({ textContentSource: p.page.streamTextContent(), container: text, viewport }).render();
  for (const a of await p.page.getAnnotations()) {
    if (a.subtype !== 'Link' || !(a.url || a.dest)) continue;
    const [x1, y1, x2, y2] = pdfjs.Util.normalizeRect(viewport.convertToViewportRectangle(a.rect)), link = document.createElement('a');
    Object.assign(link.style, { left: x1 + 'px', top: y1 + 'px', width: x2 - x1 + 'px', height: y2 - y1 + 'px' });
    if (a.url) link.href = a.url; else { link.href = '#'; link.addEventListener('click', e => { e.preventDefault(); window.__elioGo(a.dest); }); }
    p.el.append(link);
  }
}

async function go(pdf, dest) {
  const d = typeof dest === 'string' ? await pdf.getDestination(dest) : dest;
  if (!d) return;
  const n = typeof d[0] === 'number' ? d[0] : await pdf.getPageIndex(d[0]);
  const p = pages[n]; if (!p) return;
  const y = d[1]?.name === 'XYZ' && d[3] ? p.page.getViewport({ scale: p.fit }).convertToViewportPoint(0, d[3])[1] : 0;
  scrollTo(0, window.__elioTops[n] + y - 20);
}

open().catch(e => { if (!pages.length) say(e?.name === 'InvalidPDFException' ? 'This file is damaged or is not a PDF.' : 'This PDF could not be opened: ' + (e?.message || e)); });
