// Runs inside every page ELIO opens, before the page's own scripts.
// 1. Locks the layout width, so lines wrap the same way each time.
// 2. Finds the text block nearest to a stroke, and says where that block is now.
(function () {
  if (window !== window.top && !window.__elioFrame || window.__elio) return;     // the computer version shows a page in a frame
  const WIDTH = __WIDTH__, SCALE = __SCALE__;
  const wanted = `width=${WIDTH}, initial-scale=${SCALE}, minimum-scale=0.1, maximum-scale=6, user-scalable=yes`;

  function lockWidth() {
    if (!document.head) return;
    let metas = document.querySelectorAll('meta[name="viewport" i]');
    if (!metas.length) {
      const meta = document.createElement('meta');
      meta.name = 'viewport';
      document.head.append(meta);
      metas = [meta];
    }
    for (const meta of metas) if (meta.content !== wanted) meta.content = wanted;
  }

  // Saved pages are served by ELIO, so a site's own offline worker would only get in the way.
  if (navigator.serviceWorker) {
    const never = new Promise(() => {});
    Object.defineProperty(navigator, 'serviceWorker', { value: {
      register: () => never, ready: never, controller: null,
      getRegistration: async () => undefined, getRegistrations: async () => [],
      addEventListener() {}, removeEventListener() {}, startMessages() {}
    } });
  }

  const BLOCKS = 'p,h1,h2,h3,h4,h5,h6,li,blockquote,pre,figcaption,summary,td,dt,dd';
  const textOf = el => el.textContent.trim().replace(/\s+/g, ' ').slice(0, 80);

  // Things that stay put while the page scrolls make bad anchors.
  function floats(el, seen) {
    if (!el || el === document.documentElement) return false;
    if (!seen.has(el)) {
      const pos = getComputedStyle(el).position;
      seen.set(el, pos === 'sticky' || pos === 'fixed' || floats(el.parentElement, seen));
    }
    return seen.get(el);
  }

  function blocks() {
    const seen = new Map(), counts = new Map(), out = [];
    for (const el of document.querySelectorAll(BLOCKS)) {
      const text = textOf(el);
      if (!text) continue;
      const n = counts.get(text) || 0;
      counts.set(text, n + 1);
      const r = el.getBoundingClientRect();
      const visible = r.width > 0 && r.height > 0 && el.checkVisibility?.() !== false;
      out.push({ el, text, n, visible, x: r.left + scrollX, y: r.top + scrollY, w: r.width, h: r.height, seen });
    }
    return out;
  }

  window.__elio = {
    // Page point in, nearest visible text block out.
    find(px, py) {
      let best = null, bestDistance = Infinity;
      for (const b of blocks()) {
        if (!b.visible) continue;
        const dx = Math.max(b.x - px, 0, px - b.x - b.w);
        const dy = Math.max(b.y - py, 0, py - b.y - b.h);
        const d = dx * dx + dy * dy * 4;   // prefer the block on the same line
        if (d < bestDistance && !floats(b.el, b.seen)) { best = b; bestDistance = d; }
      }
      return best && { text: best.text, n: best.n, x: best.x, y: best.y };
    },
    // [{text, n}] in; for each: [x, y], 'hidden' or null if the block is gone.
    locate(wantedBlocks) {
      const index = new Map(blocks().map(b => [b.n + '|' + b.text, b]));
      return wantedBlocks.map(a => {
        const b = index.get(a.n + '|' + a.text);
        return !b ? null : b.visible ? [b.x, b.y] : 'hidden';
      });
    },
    // Where the reader is: the paragraph at the top, and how far through the page.
    where() {
      const room = document.documentElement.scrollHeight - innerHeight;
      const a = this.find(innerWidth * 0.3, scrollY + 60);
      return { y: scrollY, progress: room > 0 ? Math.min(1, scrollY / room) : 1,
               text: a?.text, n: a?.n, offset: a ? scrollY - a.y : 0 };
    },
    // Goes back there, and keeps correcting while the page settles, until the reader touches it.
    resume(place) {
      const end = performance.now() + 4000;
      let touched = false, wanted = null, reached = 0;
      for (const e of ['touchstart', 'pointerdown', 'wheel', 'keydown'])
        addEventListener(e, () => { touched = true; }, { once: true, capture: true, passive: true });
      const go = () => {
        if (touched || performance.now() > end) return;
        const at = place.text && this.locate([place])[0];
        const y = Array.isArray(at) ? at[1] + place.offset : place.y;
        // The paragraph has not moved but the view has: someone went elsewhere on purpose.
        if (wanted !== null && Math.abs(y - wanted) < 2 && Math.abs(scrollY - reached) > 2) return;
        if (Math.abs(scrollY - y) > 2) scrollTo({ top: y, behavior: 'instant' });
        wanted = y;
        reached = scrollY;
        setTimeout(go, 250);
      };
      go();
    },
    text: () => document.body.innerText,
    // Goes to a piece of text and marks it for a moment. The page may still be loading, so it tries for a while.
    show(exact, short, tries = 0) {
      const spots = [], walk = document.createTreeWalker(document.body, NodeFilter.SHOW_TEXT);
      let all = '', space = true;
      while (walk.nextNode()) {
        const n = walk.currentNode; if (/^(SCRIPT|STYLE|NOSCRIPT)$/.test(n.parentNode.nodeName)) continue;
        for (let i = 0; i < n.data.length; i++) {
          const blank = /\s/.test(n.data[i]); if (blank && space) continue;
          all += blank ? ' ' : n.data[i]; space = blank; spots.push([n, i]);
        }
      }
      const low = all.toLowerCase(), look = exact.toLowerCase();
      let at = low.length === all.length ? low.indexOf(look) : -1;
      if (at < 0 && tries > 8) at = low.indexOf(short.toLowerCase());
      if (at < 0) { if (tries < 20) setTimeout(() => this.show(exact, short, tries + 1), 300); return; }
      const a = spots[at], b = spots[Math.min(spots.length, at + short.length) - 1], r = document.createRange();
      r.setStart(a[0], a[1]); r.setEnd(b[0], b[1] + 1);
      for (let d = a[0].parentElement; d; d = d.parentElement) if (d.localName === 'details') d.open = true;
      const go = () => { const box = r.getBoundingClientRect(); scrollTo({ top: box.top + scrollY - innerHeight / 3, behavior: 'instant' }); };
      go(); setTimeout(go, 700);
      if (window.Highlight && CSS.highlights) {
        const s = document.createElement('style'); s.textContent = '::highlight(elio-found){background-color:#D9FF43;color:#121214}'; document.head.append(s);
        CSS.highlights.set('elio-found', new Highlight(r)); setTimeout(() => { CSS.highlights.delete('elio-found'); s.remove(); }, 6000);
      }
    },
    // For the PDF: shows the page as it looks on screen, one piece at a time, and puts everything back afterwards.
    paper: {
      undo: [],
      style(el, name, value) { const old = [el.style.getPropertyValue(name), el.style.getPropertyPriority(name)]; this.undo.push(() => el.style.setProperty(name, ...old)); el.style.setProperty(name, value, 'important'); },
      media(list) {
        const swap = m => { const t = m.mediaText, to = /\bnot\s+print\b/.test(t) ? 'all' : /\bprint\b/.test(t) && !/\bscreen\b/.test(t) ? 'not all' : t.replace(/\b(only\s+)?screen\b/g, 'all').replace(/\bprint\b/g, 'all'); if (to !== t) { this.undo.push(() => { m.mediaText = t; }); m.mediaText = to; } };
        for (const r of list) { if (r.media?.mediaText) swap(r.media); let inner = null; try { inner = r.cssRules || r.styleSheet?.cssRules; } catch (e) { /* from another site */ } if (inner?.length && !(r instanceof CSSStyleRule)) this.media(inner); }
      },
      start(longest) {
        scrollTo({ top: 0, behavior: 'instant' });
        this.media([...document.styleSheets]);
        for (const el of document.querySelectorAll('body *')) { const p = getComputedStyle(el).position; if (p === 'sticky') this.style(el, 'position', 'relative'), this.style(el, 'top', 'auto'); else if (p === 'fixed') this.style(el, 'position', 'absolute'); }
        const probe = [...document.querySelectorAll(BLOCKS)].find(e => e.getBoundingClientRect().height > 0), before = probe?.getBoundingClientRect().top;
        const html = document.documentElement, body = document.body, high = Math.ceil(Math.max(html.scrollHeight, body.scrollHeight));
        this.style(body, 'height', high + 'px'); this.style(body, 'min-height', '0'); this.style(body, 'max-height', 'none'); this.style(body, 'overflow', 'hidden');
        this.style(html, 'min-height', '0'); this.style(html, 'height', Math.min(high, longest) + 'px'); this.style(html, 'overflow', 'hidden');
        // Margins that used to melt together no longer do. Take the difference back, so everything is where it was.
        const slid = probe ? probe.getBoundingClientRect().top - before : 0;
        if (slid) this.style(body, 'margin-top', parseFloat(getComputedStyle(body).marginTop) - slid + 'px');
        const cuts = [0];
        while (high - cuts.at(-1) > longest) cuts.push(this.cut(cuts.at(-1) + longest));
        cuts.push(high);
        window.ElioApp?.layoutChanged();
        return { width: html.clientWidth, cuts };
      },
      /** A height just above [y] where no line of text and no picture is cut. */
      cut(y) {
        for (let tries = 0; tries < 12; tries++) {
          let up = y;
          for (const el of document.querySelectorAll(BLOCKS + ',img,svg,canvas,tr')) {
            const r = el.getBoundingClientRect(), top = r.top + scrollY, bottom = r.bottom + scrollY;
            if (top >= y || bottom <= y || !r.width) continue;
            if (/^(img|svg|canvas|tr)$/i.test(el.nodeName)) { if (r.height < 3000) up = Math.min(up, top); continue; }
            const range = document.createRange(); range.selectNodeContents(el);
            for (const l of range.getClientRects()) if (l.height < 400 && l.top + scrollY < y && l.bottom + scrollY > y) up = Math.min(up, l.top + scrollY);
          }
          if (up === y) break;
          y = Math.floor(up) - 1;
        }
        return y;
      },
      slice(y, height) { this.style(document.documentElement, 'height', height + 'px'); this.style(document.body, 'transform', y ? `translateY(${-y}px)` : 'none'); },
      end() { while (this.undo.length) this.undo.pop()(); window.ElioApp?.layoutChanged(); }
    },
    // Used while saving: visits the whole page once, so images that load on demand get loaded.
    async tour() {
      for (let i = 0; i < 400; i++) {
        const before = scrollY;
        scrollBy({ top: innerHeight * 0.8, behavior: 'instant' });
        await new Promise(r => setTimeout(r, 70));
        if (scrollY <= before + 1) break;
      }
      for (const img of document.images) if (img.loading === 'lazy') img.loading = 'eager';
      window.__elioToured = true;
    }
  };

  let queued = false;
  function layoutChanged() {
    if (queued) return;
    queued = true;
    requestAnimationFrame(() => { queued = false; window.ElioApp?.layoutChanged(); });
  }

  new MutationObserver(lockWidth).observe(document, { childList: true, subtree: true });
  lockWidth();
  addEventListener('DOMContentLoaded', () => {
    lockWidth();
    const watch = new ResizeObserver(layoutChanged);
    watch.observe(document.documentElement);
    watch.observe(document.body);
    layoutChanged();
  });
  addEventListener('load', layoutChanged);
  addEventListener('resize', layoutChanged);
  addEventListener('toggle', layoutChanged, true);
  addEventListener('transitionend', layoutChanged, true);
})();
