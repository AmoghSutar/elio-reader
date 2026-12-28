// Gives the app's PDF viewer its file, and puts the ink on top.
'use strict';
let give;
window.__elioFile = new Promise(r => { give = r; });
// A frame with an origin of its own may only start workers it made itself, and only plain ones, so the module's last line goes.
window.__elioWorker = fetch('../shared/pdf/worker.mjs').then(r => r.text())
  .then(t => new Worker(URL.createObjectURL(new Blob([t.replace(/export\s*\{[^}]*\};?\s*$/, '')], { type: 'text/javascript' }))));
addEventListener('message', function first(e) {
  if (e.source !== parent || !e.data?.pdf) return;
  removeEventListener('message', first);
  const m = e.data;
  window.__elioZoom = m.zoom;
  const layer = elioInk(e.ports[0], m, { zoomed: z => { window.__elioZoom = z; window.__elioLook?.(); } });
  let begun = false;
  window.ElioApp = { layoutChanged() {
    if (!begun) { begun = true; if (m.look?.page) scrollTo(0, __elioTops[m.look.page - 1]); else if (m.place) scrollTo(0, m.place.y); }
    layer.place();
  } };
  // The viewer shows its own message for a damaged file, so the frame is shown either way.
  give(m.pdf);
  layer.begin();
});
parent.postMessage('elio-ready', '*');
