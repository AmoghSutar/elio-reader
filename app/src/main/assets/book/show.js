// The same as in elio.js, for the book frame of the computer version. tools/web.sh keeps them equal.
export const { show } = {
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
};
