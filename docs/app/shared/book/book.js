// Shows an EPUB as one long page, chapter after chapter, and holds every note on the word it was written at.
// A book never changes, so "the 5,120th word" means the same word at any text size and on any screen.
import { openEpub, Protected } from './epub.js';

const $ = id => document.getElementById(id), book = $('book');
let size = Number(window.__elioBookSize) || 20;
document.documentElement.style.setProperty('--size', size + 'px');

let done; const ready = new Promise(r => { done = r; });
function say(text) { $('message').textContent = text; $('message').hidden = false; done(); }

// ---- the chapters ----

async function open() {
  const epub = await openEpub(await (window.__elioFile || fetch('/file.epub').then(r => r.arrayBuffer())));
  document.title = epub.title; if (epub.language) book.lang = epub.language;
  const blobs = new Map(), sheets = new Map(), at = (href, base) => { try { return epub.at(href, base); } catch (e) { return null; } };
  const local = (href, base) => {
    if (/^(data|blob):/i.test(href)) return href;
    const path = at(href.split('#')[0], base); if (!path) return null;
    if (!blobs.has(path)) { const b = epub.file(path); blobs.set(path, b ? URL.createObjectURL(b) : null); }
    return blobs.get(path);
  };
  const urls = (css, base) => css.replace(/url\(\s*["']?([^"')]+)["']?\s*\)/g, (_, u) => `url("${local(u, base) || 'data:,'}")`);
  /** The book's own style, kept to its chapters. Sizes follow the reader's text size. */
  function style(css, base) {
    const fonts = [];
    css = css.replace(/\/\*[\s\S]*?\*\//g, '').replace(/@(import|charset|namespace)[^;]*;/g, '').replace(/@page[^{]*\{[^}]*\}/g, '')
      .replace(/@font-face\s*\{[^}]*\}/g, f => { fonts.push(urls(f, base)); return ''; });
    css = urls(css, base).replace(/(^|[\s,}>])(?:html|body)(?=[\s,{.#:>[])/gi, '$1:scope')
      .replace(/font-size\s*:\s*([\d.]+)(px|pt|rem)/gi, (_, n, u) => `font-size:calc(var(--size) * ${(n / { px: 16, pt: 12, rem: 1 }[u.toLowerCase()]).toFixed(3)})`)
      .replace(/position\s*:\s*(fixed|absolute|sticky)/gi, 'position:static');
    return [fonts.join('\n'), css];
  }
  const head = document.createElement('style'); let fontText = '', cssText = '';
  const numberOf = new Map(epub.chapters.map((p, i) => [p, i])), id = (n, name) => `c${n}-${name}`;

  epub.chapters.forEach((path, n) => {
    const text = epub.text(path).replace(/^\uFEFF/, '');
    let page = new DOMParser().parseFromString(text, 'application/xhtml+xml');
    if (page.getElementsByTagName('parsererror').length) page = new DOMParser().parseFromString(text, 'text/html');
    const own = [];
    for (const l of page.querySelectorAll('link[href], style')) {
      if (l.localName === 'link' && !/stylesheet/i.test(l.getAttribute('rel') || '')) continue;
      const from = l.localName === 'link' ? at(l.getAttribute('href'), path) : `${path}#${own.length}`;
      if (!from) continue;
      if (!sheets.has(from)) {
        const name = 's' + sheets.size, css = l.localName === 'link' ? epub.text(from) : l.textContent;
        sheets.set(from, name);
        if (css) { const [f, c] = style(css, l.localName === 'link' ? from : path); fontText += f; cssText += `@scope (.${name}) {\n${c}\n}\n`; }
      }
      own.push(sheets.get(from));
    }
    const section = document.createElement('section'), body = page.body || page.documentElement;
    section.className = ['chapter', ...own, ...(body.getAttribute('class') || '').split(/\s+/)].filter(Boolean).join(' ');
    section.id = 'c' + n;
    for (const e of [...body.querySelectorAll('*')]) {
      if (/^(script|style|link|meta|base|iframe|object|embed|form|audio|video)$/i.test(e.localName)) { e.remove(); continue; }
      for (const a of [...e.attributes]) {
        const name = a.localName.toLowerCase();
        if (name.startsWith('on') || name === 'srcset') e.removeAttributeNode(a);
        else if (name === 'id') e.setAttribute('id', id(n, a.value));
        else if (name === 'style') e.setAttribute('style', urls(a.value, path).replace(/position\s*:[^;]+/gi, ''));
        else if (name === 'src' || name === 'href' && e.localName === 'image') { const to = local(a.value, path); if (to) a.value = to; else e.removeAttributeNode(a); }
        else if (name === 'href') {
          if (/^(https?|mailto):/i.test(a.value)) continue;
          const [file, part] = a.value.split('#'), to = file ? numberOf.get(at(file, path)) : n;
          if (to === undefined || /^\w+:/.test(a.value)) e.removeAttributeNode(a); else a.value = '#' + (part ? id(to, part) : 'c' + to);
        }
      }
    }
    for (const c of [...body.childNodes]) section.append(document.importNode(c, true));
    book.append(section);
  });
  head.textContent = fontText + cssText; document.head.append(head);
  number();

  const contents = epub.contents.map(c => { const [file, part] = (c.to || '').split('#'), n = numberOf.get(file); return n === undefined ? null : { title: c.title || '…', depth: c.depth, id: part ? id(n, part) : 'c' + n }; }).filter(Boolean);
  api.contents = contents.length ? contents : epub.chapters.map((_, n) => ({ title: $('c' + n).querySelector('h1,h2,h3')?.textContent.trim() || 'Part ' + (n + 1), depth: 0, id: 'c' + n }));
  await Promise.race([document.fonts.ready, new Promise(r => setTimeout(r, 1500))]);
  done(); window.ElioApp?.layoutChanged(); window.__elioBookReady?.(api);
}

// ---- words ----

let nodes = [], starts = [], total = 0;
function number() {
  nodes = []; starts = []; total = 0;
  const walk = document.createTreeWalker(book, NodeFilter.SHOW_TEXT);
  while (walk.nextNode()) { const c = walk.currentNode.data.match(/\S+/g)?.length; if (c) { nodes.push(walk.currentNode); starts.push(total); total += c; } }
}
const order = new WeakMap();
const placeOf = node => { if (!order.has(node)) nodes.forEach((n, i) => order.set(n, i)); return order.get(node); };
function rangeOf(word) {
  let a = 0, b = nodes.length - 1;
  while (a < b) { const m = (a + b + 1) >> 1; if (starts[m] <= word) a = m; else b = m - 1; }
  const re = /\S+/g; let m; for (let i = starts[a]; i <= word; i++) m = re.exec(nodes[a].data);
  const r = document.createRange(); r.setStart(nodes[a], m.index); r.setEnd(nodes[a], m.index + m[0].length);
  return r;
}
/** Where a word is on the page. A word broken over two lines counts where it begins. */
function boxOf(word) {
  const r = rangeOf(word).getClientRects()[0];
  return r && { word, x: r.left + scrollX, y: r.top + scrollY, w: r.width, h: r.height };
}
function wordIn(node, offset) {
  const n = placeOf(node); if (n === undefined) return null;
  const c = node.data.slice(0, offset + 1).match(/\S+/g)?.length || 1;
  return starts[n] + c - 1;
}
const caret = (x, y) => { if (document.caretPositionFromPoint) { const p = document.caretPositionFromPoint(x, y); return p && [p.offsetNode, p.offset]; } const r = document.caretRangeFromPoint(x, y); return r && [r.startContainer, r.startOffset]; };
const gap = (b, x, y) => { const dx = Math.max(b.x - x, 0, x - b.x - b.w), dy = Math.max(b.y - y, 0, y - b.y - b.h); return dx * dx + dy * dy * 4; };

/** The word nearest to a point on the page. */
function near(x, y) {
  const hit = caret(x - scrollX, y - scrollY);
  let best = null, least = Infinity;
  const consider = w => { if (w < 0 || w >= total) return; const b = boxOf(w); if (b) { const d = gap(b, x, y); if (d < least) { least = d; best = b; } } };
  if (hit?.[0].nodeType === 3) { const w = wordIn(...hit); if (w !== null) for (const n of [w - 1, w, w + 1]) consider(n); }
  if (least < 900) return best;
  // Between paragraphs, on a picture or in the margin: the nearest text decides.
  let node = -1, close = Infinity;
  const view = [scrollY - innerHeight, scrollY + 2 * innerHeight], seen = new Map();
  nodes.forEach((t, i) => {
    const p = t.parentElement; if (!seen.has(p)) { const r = p.getBoundingClientRect(); seen.set(p, { x: r.left + scrollX, y: r.top + scrollY, w: r.width, h: r.height }); }
    const b = seen.get(p); if (b.y > view[1] || b.y + b.h < view[0]) return;
    const d = gap(b, x, y); if (d < close) { close = d; node = i; }
  });
  if (node >= 0) for (let i = starts[node], e = starts[node + 1] ?? total; i < e; i++) consider(i);
  return best;
}

/** The words a highlighter line runs over, each up to where the next one begins, so the colour has no gaps. */
function under(points) {
  const lines = new Map();
  let last = null;
  const touch = (x, y) => {
    const b = near(x, y);
    if (!b || y < b.y - b.h * .25 || y > b.y + b.h * 1.25 || x < b.x - b.h || x > b.x + b.w + b.h) return;
    const line = [...lines.keys()].find(k => Math.abs(k - b.y) < b.h * .6) ?? b.y, l = lines.get(line) || [b.word, b.word];
    lines.set(line, [Math.min(l[0], b.word), Math.max(l[1], b.word)]);
  };
  for (const [x, y] of points) {
    const steps = last ? Math.max(1, Math.ceil(Math.hypot(x - last[0], y - last[1]) / (size * .7))) : 1;
    for (let i = 1; i <= steps; i++) touch(last ? last[0] + (x - last[0]) * i / steps : x, last ? last[1] + (y - last[1]) * i / steps : y);
    last = [x, y];
  }
  const out = new Map();
  for (const [a, b] of lines.values()) for (let w = a; w <= b; w++) {
    const box = boxOf(w), next = w < b && boxOf(w + 1);
    if (box) out.set(w, { ...box, w: next && Math.abs(next.y - box.y) < box.h * .5 && next.x > box.x ? next.x - box.x : box.w });
  }
  return [...out.values()].map(b => ({ text: `w:${b.word}@${size}`, n: 0, x: b.x, y: b.y, w: b.w, h: b.h }));
}

// In the app, elio.js has this already. The computer's book frame runs without it.
if (window.__elio && !window.__elio.show) window.__elio.show = (await import('./show.js')).show;
const elio = window.__elio, resume = elio?.resume;
Object.assign(elio || (window.__elio = {}), {
  find(x, y) { const b = total ? near(x, y) : null; return b && { text: `w:${b.word}@${size}`, n: 0, x: b.x, y: b.y }; },
  /** Where each word is now, and how much larger the text is than when the note was made. */
  locate: list => list.map(a => { const m = /^w:(\d+)@([\d.]+)$/.exec(a.text || ''), b = m && +m[1] < total && boxOf(+m[1]); return b ? [b.x, b.y, size / m[2]] : total ? null : 'hidden'; }),
  words: under,
  resume(place) { ready.then(() => resume?.call(this, place)); },
  text: () => ready.then(() => book.innerText)
});

const api = window.__elioBook = {
  contents: [], get size() { return size; },
  /** Changes the text size and keeps the reader at the same word. */
  setSize(to) {
    to = Math.min(44, Math.max(12, Math.round(to))); if (to === size) return size;
    const x = innerWidth / 2, here = total && near(x, scrollY + 80), off = here ? here.y - scrollY : 0;
    size = to; document.documentElement.style.setProperty('--size', size + 'px');
    if (here) scrollTo({ top: boxOf(here.word).y - off, behavior: 'instant' });
    window.ElioApp?.layoutChanged();
    return size;
  },
  go(id) { document.getElementById(id)?.scrollIntoView({ block: 'start', behavior: 'instant' }); }
};
open().catch(e => { console.error(e); say(e instanceof Protected ? 'This book is copy protected (DRM). ELIO cannot open it. It stays readable in the shop’s own app.' : 'This book could not be opened. The file may be damaged.'); });
