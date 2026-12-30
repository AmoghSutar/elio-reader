// ELIO's home screen. The app sends the whole state with home.update(); taps go back through act().
'use strict';
const COLOURS = ['lime', 'violet', 'coral', 'sky', 'pink', 'amber'];
const LOOP = 'M15 42C27 44 50 37 50 26C50 18 43 15 37 15C26 15 21 25 21 36C21 49 29 57 39 57C48 57 54 52 58 45';
const ICON = {
  sun: 'M12 8a4 4 0 1 0 0 8 4 4 0 0 0 0-8ZM12 2.5v2M12 19.5v2M2.5 12h2M19.5 12h2M5.3 5.3l1.4 1.4M17.3 17.3l1.4 1.4M18.7 5.3l-1.4 1.4M6.7 17.3l-1.4 1.4',
  moon: 'M20 14.5A8.5 8.5 0 0 1 9.5 4a8.5 8.5 0 1 0 10.5 10.5Z',
  person: 'M12 4a4 4 0 1 0 0 8 4 4 0 0 0 0-8ZM4.5 20c.8-3.6 3.8-5.5 7.5-5.5s6.7 1.9 7.5 5.5',
  star: 'M12 3.5 14.6 9l5.9.7-4.4 4.1 1.2 6L12 16.8l-5.3 3 1.2-6L3.5 9.7 9.4 9Z',
  more: 'M12 5.5v.1M12 12v.1M12 18.5v.1', go: 'M5 12h14M13 6l6 6-6 6', tick: 'M5 12.5 10 17l9-10',
  link: 'M10 14a4 4 0 0 0 5.7 0l3-3A4 4 0 0 0 13 5.3l-1 1M14 10a4 4 0 0 0-5.7 0l-3 3A4 4 0 0 0 11 18.7l1-1',
  file: 'M6 3h8l4 4v14H6ZM14 3v4h4', save: 'M12 4v11M7.5 10.5 12 15l4.5-4.5M4 16v4h16v-4', bin: 'M5 7h14M10 7V4h4v3M7 7l1 13h8l1-13',
  group: 'M4 5h6v6H4ZM14 5h6v6h-6ZM4 15h6v5H4ZM14 15h6v5h-6Z', cloud: 'M7 18a4 4 0 0 1-.5-8A6 6 0 0 1 18 9.5 4.3 4.3 0 0 1 17.5 18Z',
  folder: 'M3 6.5h6.5l2 2.5H21v10H3Z', back: 'M19 12H5M11 6l-6 6 6 6', sort: 'M4 7h12M4 12h8M4 17h5M17 10v9M14 16.5l3 3 3-3', rows: 'M4 6h16M4 12h16M4 18h16', grip: 'M9 6v.1M15 6v.1M9 12v.1M15 12v.1M9 18v.1M15 18v.1', clock: 'M12 3.5a8.5 8.5 0 1 0 0 17 8.5 8.5 0 0 0 0-17ZM12 7.5V12l3 2',
  sync: 'M4.5 12a7.5 7.5 0 0 1 13-5l2 2M19.5 4.5V9H15M19.5 12a7.5 7.5 0 0 1-13 5l-2-2M4.5 19.5V15H9', box: 'M4 8h16v12H4ZM3 4h18v4H3ZM10 12h4', out: 'M14 4h5v16h-5M4 12h10M10 8l4 4-4 4', pen: 'M4 20l1-4.5L16.5 4 20 7.5 8.5 19Z'
};

/**
 * Wallpapers for groups, drawn in the group's own colour. Letters are how strong a filled shape is: a faint, b soft, c clear.
 * l is a line, t a thick line. All sit at the lower right, because the name is at the upper left.
 */
const WALLS = {
  study: ['Desk lamp', /stud|learn|school|uni|lectur|exam|course|class|homework|lern/, 'a M158 42L112 130H214Z|t M176 130V78L146 44|c M130 50A24 24 0 0 1 164 26L152 58Z|c M150 124H200V130H150Z|b M86 116H138V130H86Z|c M92 102H132V116H92Z|b M88 88H124V102H88Z'],
  leisure: ['Hills', /leisure|fun|relax|weekend|hobb|free|chill|freizeit/, 'c M168 26A19 19 0 1 1 130 26A19 19 0 1 1 168 26Z|a M30 130C70 82 112 72 146 100S190 86 220 74V130Z|b M70 130C108 98 146 98 172 116S206 108 220 104V130Z|c M120 130C146 116 176 116 220 126V130Z'],
  work: ['City', /work|job|office|business|career|client|arbeit|compan|startup/, 'a M84 78H112V130H84Z|b M108 52H138V130H108Z|a M134 88H158V130H134Z|c M154 34H186V130H154Z|b M182 66H214V130H182Z|k M162 46H168V54H162ZM173 46H179V54H173ZM162 64H168V72H162ZM173 64H179V72H173ZM162 82H168V90H162ZM173 82H179V90H173Z'],
  tech: ['Circuit', /tech|robot|ai\b|machine|electr|engineer|data|automat|ml\b/, 'l M80 130V104L104 80H150|l M108 130V112L122 98H168V66|l M150 80V44L170 24H214|l M136 130V120H190V92L214 68|c M150 73a7 7 0 1 0 .1 0Z|c M168 59a7 7 0 1 0 .1 0Z|b M190 85a7 7 0 1 0 .1 0Z|b M104 73a7 7 0 1 0 .1 0Z'],
  code: ['Code', /code|coding|program|software|dev\b|web/, 't M116 58L84 90L116 122|t M176 58L208 90L176 122|u M160 46L132 134'],
  science: ['Orbits', /scien|physic|chem|math|space|astro|bio|research|paper/, 'c M148 68a14 14 0 1 0 .1 0Z|l M68 82a80 30 0 1 0 160 0a80 30 0 1 0 -160 0|m M108 14a80 30 60 1 0 80 138a80 30 60 1 0 -80 -138|b M84 58a7 7 0 1 0 .1 0Z|b M196 104a6 6 0 1 0 .1 0Z'],
  read: ['Open book', /read|book|article|essay|novel|story|blog|liter/, 'b M142 64C122 50 96 50 74 58V124C96 116 122 116 142 130Z|a M142 64C162 50 188 50 210 58V124C188 116 162 116 142 130Z|l M88 74C102 70 116 71 128 77M88 90C102 86 116 87 128 93M156 77C168 71 182 70 196 74M156 93C168 87 182 86 196 90'],
  travel: ['Route', /travel|trip|holiday|vacation|reise|urlaub|flight|countr/, 'a M56 130L108 66L160 130Z|b M108 130L156 48L212 130Z|c M156 48L141 74L151 82L158 74L167 82L171 71Z|d M40 116C70 60 104 28 150 22|c M168 20L146 12L151 23L143 33Z'],
  food: ['Bowl', /food|cook|recipe|kitchen|baking|meal|essen|coffee/, 'c M84 84H204C204 112 184 130 144 130S84 112 84 84Z|t M120 68C112 58 128 50 120 38|t M144 68C136 58 152 50 144 38|t M168 68C160 58 176 50 168 38'],
  health: ['Rings', /health|fit|gym|sport|run|workout|medic|body|yoga/, 't M92 126A58 58 0 1 1 204 126|u M110 126A40 40 0 1 1 186 126|t M128 126A22 22 0 0 1 168 126'],
  money: ['Rising line', /money|financ|invest|market|econom|stock|budget|geld/, 'a M60 118L98 92L128 102L172 52L214 30V130H60Z|t M60 118L98 92L128 102L172 52L214 30|c M172 44a8 8 0 1 0 .1 0Z|b M98 85a7 7 0 1 0 .1 0Z'],
  music: ['Sound', /music|song|guitar|piano|audio|podcast|sound/, 't M76 96V106|t M94 80V122|t M112 60V130|t M130 86V116|t M148 40V130|t M166 70V126|t M184 52V130|t M202 84V118'],
  art: ['Brush', /art|design|draw|paint|photo|creativ|film|movie|architect/, 'w M60 112C96 60 118 140 150 90S190 40 220 62|b M176 20a16 16 0 1 0 .1 0Z|c M150 34a9 9 0 1 0 .1 0Z'],
  nature: ['Leaves', /nature|garden|plant|animal|environment|climate|outdoor/, 'b M150 130C104 116 92 74 104 40C142 52 162 86 150 130Z|c M156 130C150 92 172 64 210 58C214 96 194 124 156 130Z|l M150 130C142 96 128 70 110 48M156 130C168 102 184 82 204 66'],
  home: ['House', /home|house|famil|room|interior|haus|personal|private/, 'b M92 84L148 40L204 84V130H92Z|t M80 92L148 38L216 92|k M136 98H160V130H136Z|c M196 14a10 10 0 1 0 .1 0Z'],
  circles: ['Circles', /^$/, 'a M196 62a50 50 0 1 0 -100 0a50 50 0 1 0 100 0Z|b M226 100a44 44 0 1 0 -88 0a44 44 0 1 0 88 0Z|c M140 108a20 20 0 1 0 -40 0a20 20 0 1 0 40 0Z'],
  waves: ['Waves', /^$/, 't M50 76C80 52 104 100 134 76S186 52 216 76|u M50 98C80 74 104 122 134 98S186 74 216 98|t M50 120C80 96 104 144 134 120S186 96 216 120']
};
const plain = ['circles', 'waves'];
const wallOf = g => WALLS[g.cover] ? g.cover : Object.keys(WALLS).find(k => WALLS[k][1].test(g.name.toLowerCase())) || plain[hash(g.name) % plain.length];
function wall(name) {
  const s = document.createElementNS('http://www.w3.org/2000/svg', 'svg');
  s.setAttribute('viewBox', '0 0 214 130'); s.setAttribute('class', 'wall'); s.setAttribute('preserveAspectRatio', 'xMaxYMax slice');
  for (const part of WALLS[name][2].split('|')) { const p = document.createElementNS(s.namespaceURI, 'path'); p.setAttribute('class', part[0]); p.setAttribute('d', part.slice(2)); s.append(p); }
  return s;
}

const $ = id => document.getElementById(id);
const act = (what, data = {}) => window.ElioHome ? ElioHome.act(JSON.stringify({ what, ...data })) : console.log('act', what, data);

/** Builds elements. Titles from web pages only ever go in as text. */
function el(tag, props = {}, ...children) {
  const e = document.createElement(tag);
  for (const [k, v] of Object.entries(props)) {
    if (k === 'on') e.addEventListener('click', v);
    else if (k === 'hue') e.style.setProperty('--c', `var(--${v})`);
    else if (k in e && k !== 'role') e[k] = v; else e.setAttribute(k, v);
  }
  e.append(...children.filter(c => c !== null && c !== undefined && c !== false));
  return e;
}
function icon(name, cls = '') {
  const s = document.createElementNS('http://www.w3.org/2000/svg', 'svg'), p = document.createElementNS(s.namespaceURI, 'path');
  s.setAttribute('viewBox', '0 0 24 24'); if (cls) s.setAttribute('class', cls);
  p.setAttribute('d', ICON[name]); s.append(p); return s;
}
function loop(cls) {
  const s = document.createElementNS('http://www.w3.org/2000/svg', 'svg'), p = document.createElementNS(s.namespaceURI, 'path');
  s.setAttribute('viewBox', '4 4 66 66'); s.setAttribute('class', cls); p.setAttribute('d', LOOP); s.append(p); return s;
}
const hash = text => [...text].reduce((h, c) => (h * 31 + c.codePointAt(0)) >>> 0, 7);
const hueOf = item => COLOURS[hash(item.site + item.kind) % COLOURS.length];

let state = null, tab = 'recent', group = null, folder = null, drawn = '';
const TABS = { recent: ['Recent', () => true], all: ['All', () => true], favourite: ['Favourites', i => i.favourite], TO_READ: ['To read', i => i.status === 'TO_READ'], READING: ['Reading', i => i.status === 'READING'], FINISHED: ['Finished', i => i.status === 'FINISHED'] };
const KINDS = { web: null, pdf: 'PDF', doc: 'Word', sheet: 'Excel', slides: 'Slides', html: 'HTML', text: 'Text', book: 'Book' };

/** A cover: the page's own picture, or a drawn one in the site's colour. */
function cover(item, big) {
  const c = el('span', { className: 'cover', hue: hueOf(item) });
  const s = document.createElementNS('http://www.w3.org/2000/svg', 'svg'), h = hash(item.url);
  s.setAttribute('class', 'art'); s.setAttribute('viewBox', '0 0 400 300'); s.setAttribute('preserveAspectRatio', 'xMidYMid slice');
  const shape = (d, o) => { const p = document.createElementNS(s.namespaceURI, 'path'); p.setAttribute('d', d); p.setAttribute('fill', '#121214'); p.setAttribute('fill-opacity', o); s.append(p); };
  const x = 120 + h % 90, y = 104 + (h >> 4) % 24, r = 100 + (h >> 8) % 40;
  if (h % 3 === 0) { shape(`M${x - r} ${y}a${r} ${r} 0 1 0 ${2 * r} 0a${r} ${r} 0 1 0 ${-2 * r} 0`, .12); shape(`M${x - r / 2} ${y}a${r / 2} ${r / 2} 0 1 0 ${r} 0a${r / 2} ${r / 2} 0 1 0 ${-r} 0`, .88); }
  else if (h % 3 === 1) for (let i = 0; i < 4; i++) shape(`M${60 + i * 90 + h % 40} -20l70 0l-190 340l-70 0Z`, i % 2 ? .12 : .06);
  else { shape(`M400 0V${r + 60}A${r + 60} ${r + 60} 0 0 1 ${340 - r} 0Z`, .88); shape(`M400 0V${r + 120}A${r + 120} ${r + 120} 0 0 1 ${280 - r} 0Z`, .1); }
  c.append(s, el('span', { className: 'word' }, item.kind === 'web' ? item.site.split('.')[0] || item.site : item.name));
  if (item.cover) c.append(el('img', { src: item.cover, alt: '', loading: 'lazy', decoding: 'async', onerror() { this.remove(); } }));
  if (KINDS[item.kind]) c.append(el('span', { className: 'kind' }, KINDS[item.kind]));
  if (!big && item.status === 'FINISHED') c.append(el('span', { className: 'done', title: 'Finished' }, icon('tick')));
  else if (!big && item.opened) c.append(bar(item));
  return c;
}
function bar(item) { const b = el('b'); b.style.width = item.percent + '%'; return el('span', { className: 'bar' }, b); }
const plural = (n, w) => `${n} ${w}${n === 1 ? '' : 's'}`;

function card(item, i) {
  const words = [item.kind === 'web' ? item.site : null, item.waiting || (item.offline ? null : 'online only'), item.notes ? plural(item.notes, 'note') : null].filter(Boolean).join(' · ');
  const groups = item.groups.map(g => state.groups.find(x => x.name === g)).filter(Boolean);
  const c = el('article', { className: 'card' + (picked?.has(item.url) ? ' picked' : '') },
    el('button', { className: 'open', on: () => tapped(item) }, cover(item),
      el('h3', {}, item.name),
      el('p', { className: 'meta' }, ...groups.map(g => el('i', { hue: g.colour, title: g.name })), words || 'offline')),
    state.viewOnly ? (item.favourite ? el('span', { className: 'star on', title: 'Favourite' }, icon('star')) : null) : el('button', { className: 'star' + (item.favourite ? ' on' : ''), ariaLabel: 'Favourite', ariaPressed: String(item.favourite), on: () => act('favourite', { url: item.url }) }, icon('star')),
    state.viewOnly ? null : el('button', { className: 'more', ariaLabel: 'More', on: () => itemSheet(item.url) }, icon('more')));
  c.style.setProperty('--i', i);
  c.dataset.url = item.url;
  return c;
}

// ---- dates ----
const day = t => { const d = new Date(t); d.setHours(0, 0, 0, 0); return d.getTime(); };
/** today, yesterday, on Monday, on 3 Dec, on 3 Dec 2025 */
function ago(t) {
  const n = Math.round((day(Date.now()) - day(t)) / 864e5), d = new Date(t);
  if (n <= 0) return 'today'; if (n === 1) return 'yesterday';
  if (n < 7) return 'on ' + d.toLocaleDateString('en-GB', { weekday: 'long' });
  return 'on ' + d.toLocaleDateString('en-GB', { day: 'numeric', month: 'short', ...(d.getFullYear() === new Date().getFullYear() ? {} : { year: 'numeric' }) });
}
/** The one date that matters for an item right now. */
function whenOf(i, sort) {
  if (sort === 'added') return 'Added ' + ago(i.added);
  if (sort === 'noted') return i.noted ? 'Notes ' + ago(i.noted) : 'No notes';
  if (i.status === 'FINISHED') return i.finished ? 'Finished ' + ago(i.finished) : 'Finished';
  if (!i.opened || i.status === 'TO_READ') return 'Added ' + ago(i.added);
  return i.noted > i.opened - 36e5 ? 'Notes ' + ago(i.noted) : 'Opened ' + ago(i.opened);
}

// ---- sorting ----
const names = new Intl.Collator(undefined, { numeric: true, sensitivity: 'base' });      // Lecture 2 before Lecture 10
const used = i => Math.max(i.opened, i.added), tag = url => hash(url).toString(36);
const SORTS = { name: 'Name', opened: 'Last opened', added: 'Date added', noted: 'Last written on', finished: 'Date finished', own: 'My own order' };
function sorted(items, sort, order = []) {
  const at = new Map(order.map((k, i) => [k, i])), place = i => at.get(tag(i.url)) ?? 1e9;
  const by = { name: (a, b) => names.compare(a.name, b.name), opened: (a, b) => used(b) - used(a), added: (a, b) => b.added - a.added, noted: (a, b) => (b.noted || 0) - (a.noted || 0),
    finished: (a, b) => (b.finished || 0) - (a.finished || 0) || (b.status === 'FINISHED') - (a.status === 'FINISHED'), own: (a, b) => place(a) - place(b) || a.added - b.added }[sort];
  return [...items].sort((a, b) => by(a, b) || names.compare(a.name, b.name));
}
/** Settings of the place that is open. On a computer, and for the whole library, they last until the page closes. */
const local = {};
const pathOf = () => JSON.stringify([group, folder]);
const groupNow = () => state.groups.find(g => g.name === group);
const lookOf = () => local[pathOf()] || (folder ? groupNow()?.folders?.find(f => f.name === folder) : groupNow())?.look || {};
function setLook(change) {
  const look = { ...lookOf(), ...change };
  if (state.viewOnly || !group) { local[pathOf()] = look; draw(true); } else act('look', { group, folder, look });
}
/** Files with numbers in their names are usually a course: by name. Everything else: what was used last. */
const sortOf = items => lookOf().sort || (group && items.length > 2 && items.filter(i => i.kind !== 'web' && /\d/.test(i.name)).length > items.length / 2 ? 'name' : 'opened');
const viewOf = items => lookOf().view || (group && (folder || items.length > 8) ? 'rows' : 'covers');

// ---- choosing several ----
let picked = null;
function tapped(item) {
  if (held) return;
  if (!picked) return act('open', { url: item.url });
  picked.has(item.url) ? picked.delete(item.url) : picked.add(item.url);
  if (!picked.size) picked = null;
  draw(true);
}
function pick(url) { picked = new Set(url ? [url] : []); close(); draw(true); }
function pickBar() {
  const box = $('pick') || document.body.appendChild(el('div', { id: 'pick' }));
  box.hidden = !picked; if (!picked) return;
  const urls = [...picked], b = (name, ic, on) => el('button', { on: () => urls.length ? on() : toast('Tap the items first') }, icon(ic), el('span', {}, name));
  box.replaceChildren(el('b', {}, urls.length ? urls.length + ' chosen' : 'Tap items'), b('Move', 'folder', () => moveSheet(urls)), b('Finished', 'tick', () => { act('statusOf', { urls, status: 'FINISHED' }); picked = null; draw(true); }),
    b('Remove', 'bin', () => confirmRemoveAll(urls)), el('button', { on: () => { picked = null; draw(true); } }, el('span', {}, 'Done')));
}

/** One line for each item: more of them fit on a screen. */
function line(item, i, sort) {
  const meta = [whenOf(item, sort), item.notes ? plural(item.notes, 'note') : null, item.waiting || (item.offline ? null : 'online only')].filter(Boolean).join(' · ');
  const c = el('article', { className: 'card line' + (picked?.has(item.url) ? ' picked' : '') + (item.status === 'FINISHED' ? ' read' : '') },
    el('button', { className: 'open', on: () => tapped(item) }, cover(item, true), el('span', { className: 'about' }, el('h3', {}, item.name), el('p', { className: 'meta' }, meta)),
      item.status === 'FINISHED' ? el('span', { className: 'ring full', title: 'Finished' }, icon('tick')) : item.opened && item.percent ? ring(item.percent) : null),
    state.viewOnly ? null : sort === 'own' && !picked ? el('span', { className: 'grip', title: 'Drag to move' }, icon('grip')) : el('button', { className: 'more', ariaLabel: 'More', on: () => itemSheet(item.url) }, icon('more')));
  c.style.setProperty('--i', i); c.dataset.url = item.url;
  return c;
}
function ring(percent) {
  const s = document.createElementNS('http://www.w3.org/2000/svg', 'svg'); s.setAttribute('viewBox', '0 0 36 36'); s.setAttribute('class', 'ring'); s.setAttribute('role', 'img'); s.setAttribute('aria-label', percent + '% read');
  for (const [cls, part] of [['', 100], ['on', percent]]) { const p = document.createElementNS(s.namespaceURI, 'path'); p.setAttribute('class', cls); p.setAttribute('d', 'M18 3a15 15 0 1 1 0 30 15 15 0 1 1 0-30'); p.setAttribute('pathLength', 100); p.setAttribute('stroke-dasharray', part + ' 100'); s.append(p); }
  return s;
}
// Dragging a line by its grip.
let dragging = null;
addEventListener('pointerdown', e => { const g = e.target.closest?.('.grip'); if (g) { dragging = g.closest('.line'); dragging.classList.add('lifted'); g.setPointerCapture(e.pointerId); e.preventDefault(); } }, true);
addEventListener('pointermove', e => {
  if (!dragging) return;
  const over = [...dragging.parentElement.children].find(c => { const r = c.getBoundingClientRect(); return c !== dragging && e.clientY > r.top && e.clientY < r.bottom && e.clientX > r.left && e.clientX < r.right; });
  if (over) { const r = over.getBoundingClientRect(), after = dragging.compareDocumentPosition(over) & 4; if (after ? e.clientY > r.top + r.height * .4 : e.clientY < r.top + r.height * .6) over[after ? 'after' : 'before'](dragging); }
  if (e.clientY > innerHeight - 90) scrollBy(0, 12); else if (e.clientY < 90) scrollBy(0, -12);
});
for (const n of ['pointerup', 'pointercancel']) addEventListener(n, () => {
  if (!dragging) return;
  const order = [...dragging.parentElement.children].map(c => tag(c.dataset.url)); dragging.classList.remove('lifted'); dragging = null;
  setLook({ sort: 'own', order });
});

// A long press on a card opens its menu.
let held = false, press = 0;
addEventListener('pointerdown', e => {
  held = false; clearTimeout(press);
  const c = e.target.closest('.card, .group, .folder');
  if (c && !state?.viewOnly && !picked && !e.target.closest('.grip')) press = setTimeout(() => { held = true; c.dataset.url ? itemSheet(c.dataset.url) : c.dataset.folder ? folderSheet(group, c.dataset.folder) : c.dataset.group && groupSheet(c.dataset.group); }, 480);
});
for (const e of ['pointerup', 'pointercancel', 'scroll']) addEventListener(e, () => clearTimeout(press), true);
addEventListener('contextmenu', e => { if (e.target.tagName !== 'INPUT' && !state?.viewOnly) e.preventDefault(); });

const address = text => { const t = text.trim(), m = t.match(/https?:\/\/\S+/); return m ? m[0] : /^[\w-]+(\.[\w-]+)+(\/\S*)?$/.test(t) ? 'https://' + t : null; };

// What the words are found in, besides titles. The answer comes a moment later.
let found = { text: '', list: [] }, asking = 0;
function ask() {
  clearTimeout(asking);
  const text = $('search').value.trim();
  if (text.length < 3 || address(text)) { found = { text: '', list: [] }; return; }
  asking = setTimeout(() => act('find', { text }), 260);
}
function insides(words) {
  if (!words.length || !found.list.length) return null;
  return el('section', { className: 'block' }, el('div', { className: 'head' }, el('h2', {}, 'Inside your pages and files')),
    el('div', { className: 'found' }, ...found.list.map(f => { const i = state.items.find(x => x.url === f.url); return i && el('button', { on: () => act('open', { url: f.url, find: f.exact, word: f.match, page: f.page }) },
      el('b', {}, i.name), el('span', {}, f.before, el('mark', {}, f.match), f.after), el('small', {}, [f.page && ['pdf', 'doc', 'sheet', 'slides'].includes(i.kind) ? 'page ' + f.page : null, f.count > 1 ? f.count + ' times' : null].filter(Boolean).join(' · '))); }).filter(Boolean)));
}

const empty = (title, text) => el('div', { className: 'empty' }, el('h2', {}, title), el('p', {}, text));
const pill = (ic, name, on) => el('button', { className: 'pill', on }, icon(ic), name);
/** Items as covers or as lines, with the buttons to change that. */
function shelf(items, title) {
  const sort = sortOf(items), view = viewOf(items), list = sorted(items, sort, lookOf().order);
  return [el('div', { className: 'head' }, el('h2', {}, title), el('span', { className: 'pills' }, state.viewOnly || picked || !items.length ? null : pill('tick', 'Select', () => pick()), items.length < 2 ? null : pill('sort', SORTS[sort], () => sortSheet(sort)),
    items.length ? el('button', { className: 'pill', ariaLabel: view === 'rows' ? 'Show covers' : 'Show a list', on: () => setLook({ view: view === 'rows' ? 'covers' : 'rows' }) }, icon(view === 'rows' ? 'group' : 'rows')) : null)),
    el('div', { className: view === 'rows' ? 'lines' : 'grid' }, ...list.map((x, i) => view === 'rows' ? line(x, i, sort) : card(x, i)))];
}
function sortSheet(now) {
  sheet(() => [el('h2', {}, 'Sort by'), ...Object.entries(SORTS).filter(([k]) => k !== 'own' || !state.viewOnly && group).map(([k, name]) => el('button', { className: 'row', on: () => { setLook(k === 'own' ? { sort: k, view: 'rows' } : { sort: k }); close(); } },
    el('span', {}, name, k === 'own' && el('small', {}, 'Drag the lines where you want them')), tick(k === now)))]);
  sheetOpen = null;
}

/** A group or a folder, on a page of its own. */
function drawPlace(main) {
  const g = groupNow(), all = state.items.filter(i => i.groups.includes(group)), inIt = f => all.filter(i => i.folders?.[group] === f), folders = [...(g.folders || [])].sort((a, b) => names.compare(a.name, b.name));
  const here = folder ? inIt(folder) : all.filter(i => !folders.some(f => f.name === i.folders?.[group]));
  const last = [...(folder ? here : all)].sort((a, b) => b.opened - a.opened).find(i => i.opened && i.status !== 'FINISHED');
  main.append(el('section', { className: 'block place', hue: g.colour }, wall(wallOf(g)),
    el('button', { className: 'round', id: 'up', ariaLabel: 'Back', on: () => home.back() }, icon('back')),
    el('div', { className: 'words' }, folder ? el('small', {}, group) : null, el('h1', {}, folder || group), el('span', {}, [plural((folder ? here : all).length, 'item'), !folder && folders.length ? plural(folders.length, 'folder') : null, (folder ? here : all).filter(i => i.status === 'FINISHED').length + ' finished'].filter(Boolean).join(' · '))),
    state.viewOnly ? null : el('button', { className: 'round', ariaLabel: 'Change', on: () => folder ? folderSheet(group, folder) : groupSheet(group) }, icon('more'))));
  if (last && (folder ? here : all).length > 2) main.append(el('button', { className: 'resume', on: () => tapped(last) }, el('i', {}, icon('go')), el('span', {}, el('b', {}, last.name), el('small', {}, (last.percent ? `Continue at ${last.percent}%` : 'Continue reading')))));
  if (!folder && (folders.length || !state.viewOnly)) main.append(el('section', { className: 'block' }, el('div', { className: 'folders' },
    ...folders.map(f => { const n = inIt(f.name), b = el('button', { className: 'folder', hue: g.colour, on: () => { if (!held) { folder = f.name; draw(true); scrollTo(0, 0); } } }, icon('folder'), el('b', {}, f.name), el('small', {}, plural(n.length, 'item') + (n.some(i => i.status === 'FINISHED') ? ` · ${n.filter(i => i.status === 'FINISHED').length} finished` : ''))); b.dataset.folder = f.name; return b; }),
    state.viewOnly ? null : el('button', { className: 'folder new', on: () => editFolder(group) }, icon('folder'), el('b', {}, 'New folder')))));
  main.append(el('section', { className: 'block' }, ...(here.length ? shelf(here, folder ? 'In this folder' : folders.length ? 'Not in a folder' : 'Everything')
    : folder || !folders.length ? [empty('Nothing here yet', state.viewOnly ? 'Press + to add something here.' : folder ? 'Tap + to add something here, or choose Move on any item.' : 'Tap + to add something here, or open the menu on any item and choose Groups.')] : [])));
}

function draw(fresh = false) {
  if (!state) return;
  const words = address($('search').value) ? [] : $('search').value.trim().toLowerCase().split(/\s+/).filter(Boolean);
  if (group && !groupNow()) group = folder = null;
  if (folder && !groupNow().folders?.some(f => f.name === folder)) folder = null;
  if (picked) { for (const u of picked) if (!state.items.some(i => i.url === u)) picked.delete(u); }
  const items = [...state.items].sort((a, b) => used(b) - used(a));
  const main = $('main');
  const now = JSON.stringify([state.items, state.groups, tab, group, folder, local, picked && [...picked], words, words.length ? found : 0]);
  if (now === drawn && !fresh || dragging) return;
  drawn = now;
  main.className = fresh ? '' : 'still';
  const strip = main.querySelector('.groups')?.scrollLeft || 0;
  main.replaceChildren();
  pickBar();
  if (!items.length && !group) {
    main.append(el('div', { className: 'empty' }, loop('big'), el('h2', {}, 'Nothing here yet'), el('p', {}, state.viewOnly ? 'Press + to add files or a link. What you add on your phone or tablet shows up here after it syncs.' : 'Tap + to paste a link or import a file. You can also share a page to ELIO from any app.')));
    return;
  }
  if (words.length) {
    const seen = items.filter(i => words.every(w => (i.name + ' ' + i.url + ' ' + i.groups.join(' ') + ' ' + Object.values(i.folders || {}).join(' ')).toLowerCase().includes(w))), more = insides(words);
    main.append(el('section', { className: 'block' }, el('div', { className: 'head' }, el('h2', {}, 'Library')), seen.length ? el('div', { className: 'grid' }, ...seen.map(card)) : more ? null : empty('No match', 'Try fewer or other words.')));
    if (more) main.append(more);
    return;
  }
  if (group) return drawPlace(main);
  const last = items.find(i => i.opened && i.status !== 'FINISHED'), hero = last && (tab === 'recent' || tab === 'all');
  if (hero) main.append(el('section', { className: 'block' },
    el('button', { className: 'hero', on: () => act('open', { url: last.url }) },
      el('span', { className: 'words' }, el('span', { className: 'from' }, last.kind === 'web' ? last.site : KINDS[last.kind]), el('h1', {}, last.name),
        el('span', { className: 'go' }, el('i', {}, icon('go')), last.percent ? `Continue at ${last.percent}%` : 'Continue reading')),
      cover(last, true), bar(last))));
  main.append(el('section', { className: 'block' }, el('div', { className: 'head' }, el('h2', {}, 'Groups')),
    el('div', { className: 'groups' },
      ...state.groups.map(g => { const b = el('button', { className: 'group', hue: g.colour, on: () => { if (!held) { group = g.name; folder = null; draw(true); scrollTo(0, 0); } } },
        wall(wallOf(g)), el('b', {}, g.name), el('span', {}, plural(state.items.filter(i => i.groups.includes(g.name)).length, 'item'))); b.dataset.group = g.name; return b; }),
      state.viewOnly ? '' : el('button', { className: 'group new', on: () => editGroup() }, el('b', {}, 'New group'), icon('group')))));
  main.querySelector('.groups').scrollLeft = strip;
  const tabs = el('div', { className: 'tabs' }, ...Object.entries(TABS).map(([k, [name]]) => el('button', { className: k === tab ? 'on' : '', ariaPressed: String(k === tab), on: () => { tab = k; draw(true); } }, name)));
  const box = el('section', { className: 'block' });
  if (tab === 'recent') {
    // The large card above already shows the very last one.
    const five = items.filter(i => i !== last || items.length === 1).slice(0, 5);
    box.append(el('div', { className: 'head' }, el('h2', {}, 'Library')), tabs, el('div', { className: 'grid five' }, ...five.map(card)),
      items.length > 6 ? el('button', { className: 'all', on: () => { tab = 'all'; draw(true); } }, `Show all ${items.length}`, icon('go')) : '');
  } else {
    const seen = items.filter(TABS[tab][1]);
    const [head, ...rest] = seen.length ? shelf(seen, 'Library') : [el('div', { className: 'head' }, el('h2', {}, 'Library')), empty('Nothing here yet', 'Items appear here as you sort them.')];
    box.append(head, tabs, ...rest);
  }
  main.append(box);
}

// ---- sheets ----
let sheetOpen = null;
function sheet(render) {
  sheetOpen = render;
  const s = $('sheet');
  s.replaceChildren(...render().filter(Boolean));
  if (s.hidden) { s.hidden = false; $('veil').hidden = false; }
}
function close() { sheetOpen = null; $('sheet').hidden = $('veil').hidden = true; document.activeElement?.blur(); }
$('veil').addEventListener('click', close);
const row = (name, ic, on, small, cls = '') => el('button', { className: 'row ' + cls, on }, ic && icon(ic), el('span', {}, name, small && el('small', {}, small)));
const choice = (options, now, on) => el('div', { className: 'choice' }, ...Object.entries(options).map(([k, name]) => el('button', { className: k === now ? 'on' : '', ariaPressed: String(k === now), on: () => on(k) }, name)));
const tick = on => el('span', { className: 'tick' + (on ? ' on' : '') }, icon('tick'));

function itemSheet(url) {
  sheet(() => {
    const i = state.items.find(x => x.url === url);
    if (!i) { setTimeout(close); return []; }
    return [el('h2', {}, i.name), el('p', {}, i.kind === 'web' ? i.url : [KINDS[i.kind], i.size].filter(Boolean).join(' · ')),
      choice({ TO_READ: 'To read', READING: 'Reading', FINISHED: 'Finished' }, i.status, status => act('status', { url, status })),
      el('h4', {}, 'Groups'),
      ...state.groups.map(g => el('button', { className: 'row', hue: g.colour, on: () => act('group', { url, name: g.name }) }, el('span', { className: 'blob' }), el('span', {}, g.name, i.folders?.[g.name] && el('small', {}, i.folders[g.name])), tick(i.groups.includes(g.name)))),
      row('Move to a folder', 'folder', () => moveSheet([url]), Object.entries(i.folders || {}).map(([g, f]) => `${g} › ${f}`).join(', ') || null),
      row('New group', 'group', () => editGroup(null, url)),
      el('h4', {}, 'Item'),
      row('Choose several', 'tick', () => pick(url)),
      row('Rename', 'pen', () => rename(i)),
      i.kind === 'web' && row(i.offline ? 'Update offline copy' : 'Save offline', 'save', () => { act('save', { url }); close(); }),
      row('Remove', 'bin', () => confirmRemove(i), null, 'danger'),
      el('h4', {}, 'Details'), details(i)];
  });
}
function details(i) {
  const at = t => new Date(t).toLocaleDateString('en-GB', { day: 'numeric', month: 'short', year: 'numeric' }) + ', ' + new Date(t).toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' });
  const rows = [['Added', i.added], ['Started', i.started], ['Last opened', i.opened], ['Last written on', i.noted], ['Finished', i.finished], ['Offline copy from', i.saved]].filter(r => r[1]).map(([n, t]) => [n, at(t)]);
  if (i.opened) rows.push(['Read so far', i.percent + '%']);
  return el('dl', {}, ...rows.flatMap(([n, t]) => [el('dt', {}, n), el('dd', {}, t)]));
}
/** Groups with their folders, to put one or several items into. */
function moveSheet(urls) {
  const go = (g, f) => { act('move', { urls, group: g, folder: f }); picked = null; close(); toast(`${urls.length === 1 ? 'Moved' : plural(urls.length, 'item') + ' moved'} to ${f || g}`); draw(true); };
  sheet(() => [el('h2', {}, urls.length === 1 ? 'Move to' : `Move ${urls.length} items to`), ...state.groups.flatMap(g => [
    el('button', { className: 'row', hue: g.colour, on: () => go(g.name, null) }, el('span', { className: 'blob' }), el('span', {}, g.name)),
    ...[...(g.folders || [])].sort((a, b) => names.compare(a.name, b.name)).map(f => el('button', { className: 'row inner', on: () => go(g.name, f.name) }, icon('folder'), el('span', {}, f.name))),
    el('button', { className: 'row inner soft', on: () => editFolder(g.name, null, urls) }, icon('folder'), el('span', {}, 'New folder in ' + g.name))])]);
  sheetOpen = null;
}
function editFolder(inGroup, old = null, urls = []) {
  const f = el('input', { className: 'field', value: old || '', placeholder: 'Name, like Control Theory', maxLength: 60, autocapitalize: 'sentences' });
  const ok = () => {
    const name = f.value.trim(); if (!name) return f.focus();
    if (state.groups.find(g => g.name === inGroup)?.folders?.some(x => x.name.toLowerCase() === name.toLowerCase() && x.name !== old)) return toast('There is already a folder with that name');
    if (old && folder === old) folder = name;
    act('editFolder', { group: inGroup, old, name, urls }); picked = null; close();
  };
  f.addEventListener('keydown', e => { if (e.key === 'Enter') ok(); });
  sheet(() => [el('h2', {}, old ? 'Rename folder' : 'New folder in ' + inGroup), f, el('div', { className: 'pair' }, el('button', { className: 'big', on: close }, 'Cancel'), el('button', { className: 'big main', on: ok }, 'Save'))]);
  sheetOpen = null; f.focus();
}
function folderSheet(inGroup, name) {
  sheet(() => [el('h2', {}, name), row('Rename', 'pen', () => editFolder(inGroup, name)),
    row('Delete folder', 'bin', () => { act('deleteFolder', { group: inGroup, name }); close(); }, 'The items in it stay in ' + inGroup, 'danger')]);
  sheetOpen = null;
}
function confirmRemoveAll(urls) {
  const notes = state.items.filter(i => urls.includes(i.url)).reduce((n, i) => n + i.notes, 0);
  sheet(() => [el('h2', {}, `Remove ${plural(urls.length, 'item')}?`), el('p', {}, (notes ? `This also deletes your ${plural(notes, 'note')} on them` : 'This deletes the saved copies') + (state.account ? ', on all your devices.' : ' from this device.')),
    el('div', { className: 'pair' }, el('button', { className: 'big', on: close }, 'Keep them'), el('button', { className: 'big red', on: () => { act('removeAll', { urls }); picked = null; close(); } }, 'Remove'))]);
  sheetOpen = null;
}
function rename(i) {
  const f = el('input', { className: 'field', value: i.name, maxLength: 200 });
  const ok = () => { if (f.value.trim()) act('rename', { url: i.url, name: f.value.trim() }); close(); };
  f.addEventListener('keydown', e => { if (e.key === 'Enter') ok(); });
  sheet(() => [el('h2', {}, 'Rename'), f, el('div', { className: 'pair' }, el('button', { className: 'big', on: close }, 'Cancel'), el('button', { className: 'big main', on: ok }, 'Save'))]);
  sheetOpen = null; f.focus();
}
function confirmRemove(i) {
  sheet(() => [el('h2', {}, `Remove “${i.name}”?`), el('p', {}, (i.notes ? `This also deletes your ${plural(i.notes, 'note')} on it` : 'This deletes the saved copy') + (state.account ? ', on all your devices.' : ' from this device.')),
    el('div', { className: 'pair' }, el('button', { className: 'big', on: close }, 'Keep it'), el('button', { className: 'big red', on: () => { act('remove', { url: i.url }); close(); } }, 'Remove'))]);
  sheetOpen = null;
}
function editGroup(old = null, forUrl = null) {
  let cover = old?.cover || '';
  let colour = old ? old.colour : COLOURS[state.groups.length % COLOURS.length];
  const f = el('input', { className: 'field', value: old ? old.name : '', placeholder: 'Name, like Study or Leisure', maxLength: 40, autocapitalize: 'sentences' });
  const ok = () => {
    const name = f.value.trim(); if (!name) return f.focus();
    if (state.groups.some(g => g.name.toLowerCase() === name.toLowerCase() && g.name !== old?.name)) return toast('You already have a group with that name');
    if (old && group === old.name) group = name;
    act('editGroup', { old: old?.name || null, name, colour, cover, url: forUrl }); close();
  };
  f.addEventListener('keydown', e => { if (e.key === 'Enter') ok(); });
  const colours = el('div', { className: 'colours' }, ...COLOURS.map(c => el('button', { hue: c, className: c === colour ? 'on' : '', ariaLabel: c, on() { colour = c; for (const b of colours.children) b.className = b === this ? 'on' : ''; walls.style.setProperty('--c', `var(--${c})`); } })));
  // The first choice follows the name while it is being typed.
  const walls = el('div', { className: 'walls', hue: colour }, ...['', ...Object.keys(WALLS)].map(k => { const b = el('button', { className: 'wallpick' + (k === cover ? ' on' : ''), ariaLabel: k ? WALLS[k][0] : 'Fits the name', on() { cover = k; for (const o of walls.children) o.classList.toggle('on', o === this); } }, wall(k || wallOf({ name: f.value })), k ? null : el('span', {}, 'Auto')); return b; }));
  f.addEventListener('input', () => walls.firstChild.firstChild.replaceWith(wall(wallOf({ name: f.value }))));
  sheet(() => [el('h2', {}, old ? 'Edit group' : 'New group'), f, el('h4', {}, 'Colour'), colours, el('h4', {}, 'Wallpaper'), walls, el('div', { className: 'pair' }, el('button', { className: 'big', on: close }, 'Cancel'), el('button', { className: 'big main', on: ok }, 'Save'))]);
  sheetOpen = null; if (!old) f.focus();
}
function groupSheet(name) {
  const g = state.groups.find(x => x.name === name); if (!g) return;
  sheet(() => [el('h2', {}, g.name), row('Change name, colour or wallpaper', 'pen', () => editGroup(g)),
    row('New folder', 'folder', () => editFolder(name)),
    row('Delete group', 'bin', () => { act('deleteGroup', { name }); close(); }, 'The items in it stay in your library', 'danger')]);
  sheetOpen = null;
}
/** On a computer: rows to choose the groups of something that is being added. */
let into = [];
const here = () => folder ? { [group]: folder } : {};      // what is added while a folder is open goes into it
const intoRows = again => state.groups.length ? [el('h4', {}, 'Put it in'), ...state.groups.map(g => el('button', { className: 'row', hue: g.colour, ariaPressed: String(into.includes(g.name)),
  on: () => { into = into.includes(g.name) ? into.filter(x => x !== g.name) : [...into, g.name]; again(); } }, el('span', { className: 'blob' }), el('span', {}, g.name), tick(into.includes(g.name))))] : [];
function addHere(typed = '') {
  const f = el('input', { className: 'field', type: 'url', placeholder: 'Paste a link', autocomplete: 'off', value: typed });
  const ok = () => { const u = address(f.value); if (!u) return toast('That does not look like a web address'); act('add', { url: u, groups: into, folders: here() }); close(); };
  f.addEventListener('keydown', e => { if (e.key === 'Enter') ok(); });
  sheet(() => [el('h2', {}, 'Add to ELIO'), el('button', { className: 'big main', on: () => { act('import', { groups: into, folders: here() }); close(); } }, 'Choose files'),
    el('p', {}, 'PDF, ebooks (EPUB), Word, Excel, PowerPoint, HTML and text. You can also drop files or links anywhere on this page.'),
    el('div', { className: 'pair' }, f, el('button', { className: 'big', on: ok }, 'Save link')), ...intoRows(() => addHere(f.value)),
    el('h4', {}, 'While you browse'), el('p', {}, 'Drag this button to your bookmarks bar (Ctrl+Shift+B shows the bar). Click it there on any page to save that page.'),
    el('a', { className: 'big drag', href: state.bookmark, on: e => { e.preventDefault(); toast('Drag it up to your bookmarks bar'); } }, 'Save to ELIO')]);
  sheetOpen = null;
}
function addSheet() {
  if (state.viewOnly) { into = group ? [group] : []; return addHere(); }
  const f = el('input', { className: 'field', type: 'url', placeholder: 'Paste a link', enterKeyHint: 'go', autocapitalize: 'off' });
  f.addEventListener('keydown', e => { if (e.key === 'Enter') { const u = address(f.value); u ? offer(u) : toast('That does not look like a web address'); } });
  sheet(() => [el('h2', {}, 'Add to ELIO'), f,
    row('Paste from clipboard', 'link', () => act('paste')),
    state.can.import && row('Import files', 'file', () => { act('import', { group, folder }); close(); }, state.can.office ? 'PDF, ebooks (EPUB), Word, Excel, PowerPoint, HTML and text' : 'PDF, ebooks (EPUB), HTML and text')]);
  sheetOpen = null;
}
function offer(url, title = null, fresh = true) {
  if (state.viewOnly) {
    if (fresh) into = group ? [group] : [];
    sheet(() => [el('h2', {}, title || 'Save this link?'), el('p', {}, url), ...intoRows(() => offer(url, title, false)), el('div', { className: 'pair' },
      el('button', { className: 'big', on: () => { close(); act('notNow'); } }, 'Cancel'), el('button', { className: 'big main', on: () => { act('add', { url, title, groups: into, folders: here() }); $('search').value = ''; close(); } }, 'Save'))]);
    sheetOpen = null; return;
  }
  sheet(() => [el('h2', {}, 'What would you like to do?'), el('p', {}, url), el('div', { className: 'pair' },
    el('button', { className: 'big', on: () => { act('later', { url, group, folder }); $('search').value = ''; close(); } }, 'Save for later'),
    el('button', { className: 'big main', on: () => { act('open', { url, group, folder }); $('search').value = ''; close(); } }, 'Open now'))]);
  sheetOpen = null;
}
const FACES = ['🦊', '🐼', '🦉', '🐙', '🐝', '🦋', '🐢', '🐧', '🦁', '🐸', '🐺', '🦄', '😎', '🤓', '🥳', '😴', '🤖', '👾', '👻', '🧠', '🚀', '🌙', '⚡', '🔥', '🌵', '🌻', '🍄', '🍉', '🥑', '☕', '🎧', '🎸', '🎨', '📚', '✏️', '🏔️', '🌊', '🪐', '🏍️', '🏀'];
const face = p => el('span', { className: 'face', hue: p?.colour || 'violet' }, p ? p.emoji : icon('person'));
/** The first whole emoji of what was typed. Letters do not count. */
function firstEmoji(text) {
  const parts = window.Intl?.Segmenter ? [...new Intl.Segmenter().segment(text)].map(x => x.segment) : [...text];
  return parts.find(x => /\p{Extended_Pictographic}|\p{Regional_Indicator}/u.test(x)) || null;
}
function avatar() {
  let { emoji, colour } = state.profile || { emoji: FACES[0], colour: 'violet' };
  const big = el('span', { className: 'face large', hue: colour }, emoji);
  const show = () => { big.textContent = emoji; big.style.setProperty('--c', `var(--${colour})`); for (const b of faces.children) b.className = b.textContent === emoji ? 'on' : ''; for (const b of hues.children) b.className = b.ariaLabel === colour ? 'on' : ''; };
  const faces = el('div', { className: 'faces' }, ...FACES.map(x => el('button', { on: () => { emoji = x; show(); } }, x)));
  const hues = el('div', { className: 'colours' }, ...COLOURS.map(c => el('button', { hue: c, ariaLabel: c, on: () => { colour = c; show(); } })));
  const own = el('input', { className: 'field', placeholder: 'Or type any emoji', autocomplete: 'off' });
  own.addEventListener('input', () => { const x = firstEmoji(own.value); if (x) { emoji = x; show(); } });
  show();
  sheet(() => [el('h2', {}, 'Your avatar'), el('div', { className: 'stage' }, big), hues, faces, own,
    el('div', { className: 'pair' }, el('button', { className: 'big', on: settings }, 'Cancel'), el('button', { className: 'big main', on: () => { act('avatar', { emoji, colour }); close(); } }, 'Save'))]);
  sheetOpen = null;
}
function settings() {
  sheet(() => [el('h2', {}, 'Settings'),
    !state.viewOnly && el('button', { className: 'row me', on: avatar }, face(state.profile), el('span', {}, state.profile ? 'Change your avatar' : 'Choose an avatar', el('small', {}, state.account ? 'The same on all your devices' : 'Any emoji you like'))),
    el('h4', {}, 'Look'), choice({ dark: 'Dark', light: 'Light', system: 'Like device' }, state.theme, theme => act('theme', { theme })),
    state.can.sync && el('h4', {}, 'Google Drive'),
    ...(!state.can.sync ? [] : state.account
      ? [el('div', { className: 'row' }, icon('cloud'), el('span', {}, state.account.email, el('small', {}, state.account.space || ''))),
        row(state.sync.busy ? 'Syncing…' : state.viewOnly ? 'Look for changes' : 'Sync now', 'sync', () => act('sync'), state.sync.text),
        row('Sign out', 'out', () => act('signOut'), state.viewOnly ? 'Forgets your library on this computer. Your devices keep it' : 'Your library stays on this device')]
      : [row('Continue with Google', 'cloud', () => act('signIn'), state.sync.text || 'Keeps your library the same on all your devices')]),
    ...(state.viewOnly ? [] : [el('h4', {}, 'Backup'),
    row('Back up to a file', 'box', () => { act('backUp'); close(); }), row('Restore from a backup', 'save', () => { act('restore'); close(); }, 'Adds to your library and deletes nothing'),
    el('h4', {}, 'ELIO ' + state.version),
    state.update.version ? row('Update to ' + state.update.version, 'save', () => act('update'), state.update.text || 'Your library and notes stay as they are')
      : row('Look for a new version', 'sync', () => act('lookForUpdate'), state.update.text)])]);
}
/** The strip above everything when a newer ELIO exists. */
function updateStrip() {
  const u = state.update, box = $('update');
  box.hidden = !u.version || later === u.version;
  if (box.hidden) return;
  const news = (u.notes || '').split('\n').map(l => l.replace(/^[-*#\s]+/, '').trim()).filter(Boolean)[0];
  box.replaceChildren(el('div', {}, el('b', {}, 'ELIO ' + u.version + ' is ready'), el('span', {}, u.text || news || 'Your library and notes stay as they are.')),
    ...(u.busy ? [] : [el('button', { className: 'not', on: () => { later = u.version; updateStrip(); } }, 'Later'), el('button', { className: 'yes', on: () => act('update') }, 'Update')]));
}
let later = null;
function welcome(show) {
  const w = $('welcome');
  if (show === !w.hidden) return;
  w.hidden = !show;
  if (show) w.replaceChildren(loop('mark'), el('div', {}, el('h1', {}, 'Read it. Mark it. Keep it.'), el('p', {}, state.viewOnly ? 'Your ELIO library on your computer, with everything you wrote on it. Sign in with the Google account you use on your phone or tablet.' : 'Save web pages and files, write on them with your pen, and pick up on any device.')),
    el('div', { className: 'ways' }, state.can.sync && el('button', { className: 'big main', on: () => act('signIn') }, 'Continue with Google'),
      state.viewOnly ? el('a', { className: 'big', href: '../', style: 'text-decoration:none' }, 'What is ELIO?') : el('button', { className: 'big' + (state.can.sync ? '' : ' main'), on: () => act('skipWelcome') }, state.can.sync ? 'Use without an account' : 'Start reading')));
}

let toastTimer = 0;
function toast(text) { const t = $('toast'); t.textContent = text; t.className = 'on'; clearTimeout(toastTimer); toastTimer = setTimeout(() => { t.className = ''; }, 3600); }

const home = window.home = {
  update(next) {
    const first = !state;
    state = next;
    document.documentElement.dataset.theme = state.theme === 'system' ? (state.night ? 'dark' : 'light') : state.theme;
    const dark = document.documentElement.dataset.theme === 'dark';
    $('theme').replaceChildren(icon(dark ? 'sun' : 'moon'));
    $('account').className = 'round' + (state.profile ? ' own' + (state.sync.busy ? ' busy' : '') : '');
    $('account').style.setProperty('--c', `var(--${state.profile?.colour || 'violet'})`);
    updateStrip();
    $('account').replaceChildren(state.profile ? state.profile.emoji : icon(state.sync.busy ? 'sync' : 'person', state.sync.busy ? 'turn' : ''), state.sync.problem ? el('span', { className: 'dot' }) : '');
    $('saving').hidden = !state.saving; $('saving').textContent = state.saving || '';
    welcome(state.welcome);
    if (sheetOpen) sheet(sheetOpen);
    $('add').hidden = state.viewOnly && !state.can.add;
    if (state.viewOnly && !state.can.add) $('search').placeholder = 'Search';
    draw(first);
  },
  offer, toast,
  /** The group and folder that are open, for what is dropped here. */
  place: () => [group ? [group] : [], here()],
  found(text, list) { if ($('search').value.trim() === text) { found = { text, list }; draw(); } },
  /** The back gesture. True if there was something to close. */
  back() {
    if (!$('sheet').hidden) { close(); return true; }
    if ($('search').value) { $('search').value = ''; draw(true); return true; }
    if (picked) { picked = null; draw(true); return true; }
    if (folder) { folder = null; draw(true); return true; }
    if (group || tab !== 'recent') { if (group) group = null; else tab = 'recent'; draw(true); return true; }
    return false;
  },
  /** The first screen, whatever was open. */
  top() { close(); picked = null; group = folder = null; tab = 'recent'; $('search').value = ''; draw(true); scrollTo({ top: 0, behavior: 'smooth' }); }
};

document.querySelector('.badge').addEventListener('click', () => home.top());
$('theme').addEventListener('click', () => act('theme', { theme: document.documentElement.dataset.theme === 'dark' ? 'light' : 'dark' }));
$('account').addEventListener('click', settings);
$('add').addEventListener('click', addSheet);
$('search').addEventListener('input', () => { ask(); draw(); });
$('search').addEventListener('keydown', e => { if (e.key === 'Enter') { const u = address(e.target.value); e.target.blur(); if (u && (!state.viewOnly || state.can.add)) offer(u); } });
if (innerWidth < 520) $('search').placeholder = 'Search';
act('ready');
