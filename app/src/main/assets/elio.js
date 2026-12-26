// Runs inside every page ELIO opens, before the page's own scripts.
// 1. Locks the layout width, so lines wrap the same way each time.
// 2. Finds the text block nearest to a stroke, and says where that block is now.
(function () {
  if (window !== window.top || window.__elio) return;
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
    }
  };

  let queued = false;
  function layoutChanged() {
    if (queued) return;
    queued = true;
    requestAnimationFrame(() => { queued = false; ElioApp.layoutChanged(); });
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
