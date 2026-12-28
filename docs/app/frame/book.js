// Gives the app's book reader its file, and puts the ink on top.
'use strict';
let give;
window.__elioFile = new Promise(r => { give = r; });
// The search mark comes from the script that ELIO runs in web pages.
window.__elio = { resume(place) { const at = place.text && this.locate([place])[0]; scrollTo(0, at ? at[1] + place.offset : place.y); } };
addEventListener('message', function first(e) {
  if (e.source !== parent || !e.data?.book) return;
  removeEventListener('message', first);
  const m = e.data, layer = elioInk(e.ports[0], m, { other: x => {
    if (x.what === 'textSize') layer.send({ what: 'textSize', size: __elioBook.setSize(x.size) });
    if (x.what === 'chapter') __elioBook.go(x.id);
  } });
  window.ElioApp = { layoutChanged: layer.place };
  // The reader starts at the usual text size and changes to the chosen one once.
  window.__elioBookReady = b => { b.setSize(m.textSize); if (m.look) __elio.show(m.look.find, m.look.word); else if (m.place) __elio.resume(m.place); layer.send({ what: 'contents', contents: b.contents }); layer.place(); };
  give(m.book);
  layer.begin();
});
parent.postMessage('elio-ready', '*');
