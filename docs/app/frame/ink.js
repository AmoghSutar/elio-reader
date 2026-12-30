// Draws what was written on the page, and keeps it on the same text. Runs inside the frame, for pages and PDFs.
'use strict';
function elioInk(port, { ink, hidden, url }, { zoomed, other } = {}) {
  const NS = 'http://www.w3.org/2000/svg', send = port.postMessage.bind(port), raf = requestAnimationFrame.bind(window);
  const css = c => { const n = c >>> 0; return `rgb(${n >> 16 & 255} ${n >> 8 & 255} ${n & 255} / ${(n >>> 24) / 255})`; };
  const node = (name, at, ...kids) => { const n = document.createElementNS(NS, name); for (const k in at) n.setAttribute(k, at[k]); n.append(...kids); return n; };
  const span = (v, a, b) => Math.min(1, Math.max(0, (v - a) / (b - a)));

  /** The pen's own points, evened out over 20 milliseconds as the pen library does. */
  function even(p) {
    const raw = []; for (let i = 0; i + 3 < p.length; i += 4) raw.push({ x: p[i], y: p[i + 1], f: p[i + 2], t: p[i + 3] });
    let a = 0, b = 0;
    const out = raw.map((q, i) => {
      if (i === 0 || i === raw.length - 1) return q;
      const w = Math.min(10, q.t - raw[0].t, raw[raw.length - 1].t - q.t);
      while (raw[a].t < q.t - w) a++;
      while (b + 1 < raw.length && raw[b + 1].t <= q.t + w) b++;
      let x = 0, y = 0, f = 0; const n = b - a + 1;
      if (n < 1) return q;
      for (let k = a; k <= b; k++) { x += raw[k].x; y += raw[k].y; f += raw[k].f; }
      return { x: x / n, y: y / n, f: f / n, t: q.t };
    });
    return out.filter((q, i) => !i || Math.hypot(q.x - out[i - 1].x, q.y - out[i - 1].y) > .02);
  }
  const n2 = v => v.toFixed(2);

  /** Pen: wider when pressed hard or moving down, a little thinner at the end. The numbers are those of Android's pressure pen. */
  function pen(stroke) {
    const p = even(stroke.points), len = [0];
    for (let i = 1; i < p.length; i++) len[i] = len[i - 1] + Math.hypot(p[i].x - p[i - 1].x, p[i].y - p[i - 1].y);
    const all = len[p.length - 1];
    let down = 0, hard = 0;
    const r = p.map((q, i) => {
      const o = p[Math.max(0, i - 1)], d = Math.hypot(q.x - o.x, q.y - o.y), dt = Math.max(0, q.t - o.t) / 1000;
      const toDown = d ? span((q.y - o.y) / d, .45, .65) : down, toHard = span(q.f, .8, 1);
      down = i ? down + (toDown - down) * (1 - Math.exp(-dt / .025)) : toDown;
      hard = i ? hard + (toHard - hard) * (1 - Math.exp(-dt / .03)) : toHard;
      return stroke.size / 2 * (1 + .17 * down) * (1 + .5 * hard) * (.75 + .25 * span((all - len[i]) / stroke.size, 0, 3));
    });
    let d = '';
    p.forEach((q, i) => {
      const R = n2(r[i]);
      d += `M${n2(q.x - r[i])} ${n2(q.y)}a${R} ${R} 0 1 1 ${n2(2 * r[i])} 0a${R} ${R} 0 1 1 ${n2(-2 * r[i])} 0z`;
      if (!i) return;
      const o = p[i - 1], l = Math.hypot(q.x - o.x, q.y - o.y) || 1, nx = -(q.y - o.y) / l, ny = (q.x - o.x) / l, s = r[i - 1], e = r[i];
      d += `M${n2(o.x - nx * s)} ${n2(o.y - ny * s)}L${n2(q.x - nx * e)} ${n2(q.y - ny * e)}L${n2(q.x + nx * e)} ${n2(q.y + ny * e)}L${n2(o.x + nx * s)} ${n2(o.y + ny * s)}z`;
    });
    return node('path', { d, fill: css(stroke.color) });
  }

  /** Highlighter: an oval tip, a quarter as wide as it is long, turned by 150 degrees. Drawn as a round one in a squeezed space. */
  function marker(stroke) {
    if (stroke.points.length === 8 && stroke.anchor?.text.startsWith('w:')) {      // a word of a book: a plain bar, so words join without gaps
      const [x, y, , , to] = stroke.points, end = stroke.size * .24;
      return node('rect', { x: x - end, y: y - stroke.size / 2, width: to - x + 2 * end, height: stroke.size, fill: css(stroke.color) });
    }
    const a = 150 * Math.PI / 180, c = Math.cos(a), s = Math.sin(a);
    const p = even(stroke.points).map(q => n2((q.x * c + q.y * s) * 4) + ' ' + n2(-q.x * s + q.y * c));
    if (p.length === 1) p.push(p[0]);
    return node('path', { d: 'M' + p.join('L'), fill: 'none', stroke: css(stroke.color), 'stroke-width': stroke.size, 'stroke-linecap': 'round', 'stroke-linejoin': 'round', transform: 'rotate(150) scale(.25 1)' });
  }

  // Closed, and made before the page's scripts run, so a page has no easy way to read the notes.
  const attach = Element.prototype.attachShadow, make = Document.prototype.createElement;
  const layers = [], marks = [];
  function layer(blend) {
    const host = make.call(document, 'elio-ink'), root = attach.call(host, { mode: 'closed' });
    host.style.cssText = `all:initial!important;position:absolute!important;left:0!important;top:0!important;width:0!important;height:0!important;display:block!important;pointer-events:none!important;z-index:2147483647!important;mix-blend-mode:${blend}!important`;
    const l = { host, root }; layers.push(l); return l;
  }
  function build() {
    const under = layer('multiply'), over = layer('normal');
    const style = make.call(document, 'style');
    style.textContent = `svg{position:absolute;left:0;top:0;width:1px;height:1px;overflow:visible}.t,.c{position:absolute;left:0;top:0}
      .t{font:18px/1.17 Roboto,"Segoe UI",sans-serif;white-space:pre-wrap;overflow-wrap:anywhere;width:max-content;max-width:320px}
      .c{pointer-events:auto;cursor:pointer;width:24px;height:24px;border:0;padding:0;background:none}.c svg{position:static;width:24px;height:24px}
      .c:focus-visible{outline:3px solid #8B6CFF;border-radius:4px}
      .b{position:absolute;left:0;top:28px;width:max-content;max-width:300px;padding:14px 18px;border-radius:18px;background:#121214;color:#F7F5F0;font:16px/1.45 "Segoe UI",Roboto,sans-serif;white-space:pre-wrap;overflow-wrap:anywhere;text-align:start;box-shadow:0 12px 34px rgb(0 0 0/.35);user-select:text;cursor:auto}`;
    over.root.append(style); under.root.append(style.cloneNode(true));
    const svgs = [under, over].map(l => { const s = node('svg', {}); l.root.append(s); return s; });
    const put = (m, el) => marks.push({ el, x: m.x ?? 0, y: m.y ?? 0, anchor: m.anchor, stroke: !!m.points });
    for (const s of ink?.strokes || []) {
      if (!s.points.length) continue;
      const g = node('g', {}, s.highlighter ? marker(s) : pen(s));
      svgs[s.highlighter ? 0 : 1].append(g); put(s, g);
    }
    // Ink can reach below the page's own end. This makes the page scroll that far.
    let low = 0; for (const s of ink?.strokes || []) low = Math.max(low, s.points[1] || 0); for (const n of ink?.notes || []) low = Math.max(low, n.y);
    if (low) { const end = make.call(document, 'div'); end.style.cssText = `position:absolute;left:0;top:${low + 80}px;width:1px;height:1px`; over.root.append(end); }
    for (const n of ink?.notes || []) {
      const e = make.call(document, 'div');
      if (n.comment) {
        e.className = 'c'; e.tabIndex = 0; e.setAttribute('role', 'button'); e.setAttribute('aria-label', 'Comment');
        e.append(node('svg', { viewBox: '0 0 24 24' }, node('path', { d: 'M5 2H19a4 4 0 0 1 4 4v8a4 4 0 0 1-4 4H12L6 23V18H5a4 4 0 0 1-4-4V6a4 4 0 0 1 4-4z', fill: '#F2A51F' }), node('path', { d: 'M6 7H18V8.6H6zM6 11H14V12.6H6z', fill: '#2B2118' })));
        const bubble = make.call(document, 'div'); bubble.className = 'b'; bubble.textContent = n.text; bubble.hidden = true; bubble.style.display = 'none';
        const flip = () => { const on = bubble.style.display === 'none'; bubble.style.display = on ? '' : 'none'; e.style.zIndex = on ? 2 : ''; bubble.style.left = '0'; if (on) { const over = bubble.getBoundingClientRect().right - innerWidth + 12; if (over > 0) bubble.style.left = -over + 'px'; } };
        bubble.hidden = false;
        e.addEventListener('click', x => { if (!bubble.contains(x.composedPath()[0])) flip(); });
        e.addEventListener('keydown', x => { if (x.key === 'Enter') flip(); });
        e.append(bubble);
      } else { e.className = 't'; e.style.color = css(n.color); e.textContent = n.text; }
      over.root.append(e); put(n, e);
    }
  }
  build();

  let shown = !hidden, queued = false;
  /** Asks where the paragraphs are now, and moves the ink with them. */
  function place() {
    if (queued) return;
    queued = true;
    raf(() => {
      queued = false;
      if (!document.documentElement) return;
      for (const l of layers) {
        if (l.host.parentNode !== document.documentElement) document.documentElement.append(l.host);
        l.host.style.setProperty('display', shown ? 'block' : 'none', 'important');
      }
      if (!shown || !marks.length) return;
      // The page's own margins or position must not move the ink.
      for (const l of layers) {
        l.host.style.setProperty('margin', '0', 'important');
        const r = l.host.getBoundingClientRect(), x = r.left + scrollX, y = r.top + scrollY;
        if (x || y) l.host.style.setProperty('margin', `${-y}px 0 0 ${-x}px`, 'important');
      }
      const held = marks.filter(m => m.anchor);
      const now = held.length && window.__elio ? __elio.locate(held.map(m => ({ text: m.anchor.text, n: m.anchor.n }))) : [];
      held.forEach((m, i) => { const at = now[i]; m.gone = at === 'hidden'; if (Array.isArray(at)) { m.dx = at[0] - m.anchor.x; m.dy = at[1] - m.anchor.y; m.k = at[2] || 1; } });
      for (const m of marks) {
        const dx = m.dx || 0, dy = m.dy || 0;
        // In a book the text can have another size than when this was written. Ink grows and shrinks with it, around its word.
        const k = m.k || 1, ax = m.anchor?.x || 0, ay = m.anchor?.y || 0;
        if (m.stroke) m.el.setAttribute('transform', `translate(${ax * (1 - k) + dx} ${ay * (1 - k) + dy}) scale(${k})`);
        else m.el.style.transform = `translate(${ax + (m.x - ax) * k + dx}px,${ay + (m.y - ay) * k + dy}px)`;
        m.el.style.display = m.gone ? 'none' : '';
      }
    });
  }

  let told = false;
  const where = () => {
    if (told) return; told = true;
    raf(() => { told = false; const e = document.documentElement; send({ what: 'at', y: scrollY, view: innerHeight, room: Math.max(0, e.scrollHeight - innerHeight) }); });
  };
  const address = String(url).split('#')[0];
  function begin() {
    const s = make.call(document, 'style'); s.textContent = 'html{scrollbar-width:none!important}'; document.documentElement.append(s);
    addEventListener('scroll', where, { passive: true });
    new ResizeObserver(() => { where(); place(); }).observe(document.documentElement);
    if (document.body) new ResizeObserver(() => { where(); place(); }).observe(document.body);
    addEventListener('keydown', e => { if (e.key === 'Escape' && !e.defaultPrevented) send({ what: 'escape' }); });
    // Links leave through ELIO, which shows where they go first.
    addEventListener('click', e => {
      const a = e.composedPath().find(n => n.localName === 'a' && (n.href || n.getAttribute?.('href')));
      if (!a) return;
      const raw = a.getAttribute('href') || a.getAttribute('xlink:href') || '';
      let to; try { to = new URL(raw, document.baseURI); } catch (x) { e.preventDefault(); return; }
      if (raw.startsWith('#') || to.href.split('#')[0] === address && to.hash) {
        if (e.defaultPrevented) return;
        e.preventDefault();
        const id = decodeURIComponent(raw.startsWith('#') ? raw.slice(1) : to.hash.slice(1));
        const t = document.getElementById(id) || document.getElementsByName(id)[0];
        if (t) t.scrollIntoView(); else if (!id || id === 'top') scrollTo(0, 0);
        return;
      }
      e.preventDefault();
      if (/^(https?|mailto):$/.test(to.protocol)) send({ what: 'link', url: to.href });
    }, true);
    where(); place(); send({ what: 'shown' });
  }
  port.onmessage = ({ data: m }) => {
    other?.(m);
    if (m.what === 'zoom') { zoomed?.(m.zoom); place(); }
    if (m.what === 'ink') { shown = m.on; place(); }
    if (m.what === 'go') scrollTo({ top: m.part * (document.documentElement.scrollHeight - innerHeight), behavior: 'instant' });
  };
  return { place, begin, send };
}
