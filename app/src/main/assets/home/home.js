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
  sync: 'M4.5 12a7.5 7.5 0 0 1 13-5l2 2M19.5 4.5V9H15M19.5 12a7.5 7.5 0 0 1-13 5l-2-2M4.5 19.5V15H9', box: 'M4 8h16v12H4ZM3 4h18v4H3ZM10 12h4', out: 'M14 4h5v16h-5M4 12h10M10 8l4 4-4 4', pen: 'M4 20l1-4.5L16.5 4 20 7.5 8.5 19Z'
};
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

let state = null, tab = 'all', group = null, drawn = '';
const TABS = { all: ['All', () => true], favourite: ['Favourites', i => i.favourite], TO_READ: ['To read', i => i.status === 'TO_READ'], READING: ['Reading', i => i.status === 'READING'], FINISHED: ['Finished', i => i.status === 'FINISHED'] };
const KINDS = { web: null, pdf: 'PDF', doc: 'Word', sheet: 'Excel', slides: 'Slides', html: 'HTML', text: 'Text' };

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
  if (!big && item.opened) c.append(bar(item));
  return c;
}
function bar(item) { const b = el('b'); b.style.width = item.percent + '%'; return el('span', { className: 'bar' }, b); }
const plural = (n, w) => `${n} ${w}${n === 1 ? '' : 's'}`;

function card(item, i) {
  const words = [item.kind === 'web' ? item.site : null, item.waiting || (item.offline ? null : 'online only'), item.notes ? plural(item.notes, 'note') : null].filter(Boolean).join(' · ');
  const groups = item.groups.map(g => state.groups.find(x => x.name === g)).filter(Boolean);
  const c = el('article', { className: 'card' },
    el('button', { className: 'open', on: () => { if (!held) act('open', { url: item.url }); } }, cover(item),
      el('h3', {}, item.name),
      el('p', { className: 'meta' }, ...groups.map(g => el('i', { hue: g.colour, title: g.name })), words || 'offline')),
    el('button', { className: 'star' + (item.favourite ? ' on' : ''), ariaLabel: 'Favourite', ariaPressed: String(item.favourite), on: () => act('favourite', { url: item.url }) }, icon('star')),
    el('button', { className: 'more', ariaLabel: 'More', on: () => itemSheet(item.url) }, icon('more')));
  c.style.setProperty('--i', i);
  c.dataset.url = item.url;
  return c;
}

// A long press on a card opens its menu.
let held = false, press = 0;
addEventListener('pointerdown', e => {
  held = false; clearTimeout(press);
  const c = e.target.closest('.card, .group');
  if (c) press = setTimeout(() => { held = true; c.dataset.url ? itemSheet(c.dataset.url) : c.dataset.group && groupSheet(c.dataset.group); }, 480);
});
for (const e of ['pointerup', 'pointercancel', 'scroll']) addEventListener(e, () => clearTimeout(press), true);
addEventListener('contextmenu', e => { if (e.target.tagName !== 'INPUT') e.preventDefault(); });

const address = text => { const t = text.trim(), m = t.match(/https?:\/\/\S+/); return m ? m[0] : /^[\w-]+(\.[\w-]+)+(\/\S*)?$/.test(t) ? 'https://' + t : null; };

function draw(fresh = false) {
  if (!state) return;
  const words = address($('search').value) ? [] : $('search').value.trim().toLowerCase().split(/\s+/).filter(Boolean);
  if (group && !state.groups.some(g => g.name === group)) group = null;
  const items = [...state.items].sort((a, b) => Math.max(b.opened, b.added) - Math.max(a.opened, a.added));
  const seen = items.filter(i => TABS[tab][1](i) && (!group || i.groups.includes(group)) &&
    words.every(w => (i.name + ' ' + i.url + ' ' + i.groups.join(' ')).toLowerCase().includes(w)));
  const main = $('main');
  const now = JSON.stringify([state.items, state.groups, tab, group, words]);
  if (now === drawn && !fresh) return;
  drawn = now;
  main.className = fresh ? '' : 'still';
  const strip = main.querySelector('.groups')?.scrollLeft || 0;
  main.replaceChildren();
  const last = items.find(i => i.opened && i.status !== 'FINISHED');

  if (!items.length) {
    main.append(el('div', { className: 'empty' }, loop('big'), el('h2', {}, 'Nothing here yet'), el('p', {}, 'Tap + to paste a link or import a file. You can also share a page to ELIO from any app.')));
  } else {
    if (last && tab === 'all' && !group && !words.length) main.append(el('section', { className: 'block' },
      el('button', { className: 'hero', on: () => act('open', { url: last.url }) },
        el('span', { className: 'words' }, el('span', { className: 'from' }, last.kind === 'web' ? last.site : KINDS[last.kind]), el('h1', {}, last.name),
          el('span', { className: 'go' }, el('i', {}, icon('go')), last.percent ? `Continue at ${last.percent}%` : 'Continue reading')),
        cover(last, true), bar(last))));
    main.append(el('section', { className: 'block' }, el('div', { className: 'head' }, el('h2', {}, 'Groups')),
      el('div', { className: 'groups' + (group ? ' picked' : '') },
        ...state.groups.map(g => { const b = el('button', { className: 'group' + (group === g.name ? ' on' : ''), hue: g.colour, ariaPressed: String(group === g.name), on: () => { if (!held) { group = group === g.name ? null : g.name; draw(true); } } },
          el('b', {}, g.name), el('span', {}, plural(state.items.filter(i => i.groups.includes(g.name)).length, 'item'))); b.dataset.group = g.name; return b; }),
        el('button', { className: 'group new', on: () => editGroup() }, el('b', {}, 'New group'), icon('group')))));
    main.querySelector('.groups').scrollLeft = strip;
    main.append(el('section', { className: 'block' },
      el('div', { className: 'head' }, el('h2', {}, group || 'Library'), group ? el('button', { on: () => groupSheet(group) }, 'Edit group') : null),
      el('div', { className: 'tabs' }, ...Object.entries(TABS).map(([k, [name]]) => el('button', { className: k === tab ? 'on' : '', ariaPressed: String(k === tab), on: () => { tab = k; draw(true); } }, name))),
      seen.length ? el('div', { className: 'grid' }, ...seen.map(card))
        : el('div', { className: 'empty' }, el('h2', {}, words.length ? 'No match' : 'Nothing here yet'), el('p', {}, words.length ? 'Try fewer or other words.' : group ? 'Open the menu on any item and choose Groups to add it here.' : 'Items appear here as you sort them.'))));
  }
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
      ...state.groups.map(g => el('button', { className: 'row', hue: g.colour, on: () => act('group', { url, name: g.name }) }, el('span', { className: 'blob' }), el('span', {}, g.name), tick(i.groups.includes(g.name)))),
      row('New group', 'group', () => editGroup(null, url)),
      el('h4', {}, 'Item'),
      row('Rename', 'pen', () => rename(i)),
      i.kind === 'web' && row(i.offline ? 'Update offline copy' : 'Save offline', 'save', () => { act('save', { url }); close(); }),
      row('Remove', 'bin', () => confirmRemove(i), null, 'danger')];
  });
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
  let colour = old ? old.colour : COLOURS[state.groups.length % COLOURS.length];
  const f = el('input', { className: 'field', value: old ? old.name : '', placeholder: 'Name, like Study or Leisure', maxLength: 40, autocapitalize: 'sentences' });
  const ok = () => {
    const name = f.value.trim(); if (!name) return f.focus();
    if (state.groups.some(g => g.name.toLowerCase() === name.toLowerCase() && g.name !== old?.name)) return toast('You already have a group with that name');
    if (old && group === old.name) group = name;
    act('editGroup', { old: old?.name || null, name, colour, url: forUrl }); close();
  };
  f.addEventListener('keydown', e => { if (e.key === 'Enter') ok(); });
  const colours = el('div', { className: 'colours' }, ...COLOURS.map(c => el('button', { hue: c, className: c === colour ? 'on' : '', ariaLabel: c, on() { colour = c; for (const b of colours.children) b.className = b === this ? 'on' : ''; } })));
  sheet(() => [el('h2', {}, old ? 'Edit group' : 'New group'), f, colours, el('div', { className: 'pair' }, el('button', { className: 'big', on: close }, 'Cancel'), el('button', { className: 'big main', on: ok }, 'Save'))]);
  sheetOpen = null; if (!old) f.focus();
}
function groupSheet(name) {
  const g = state.groups.find(x => x.name === name); if (!g) return;
  sheet(() => [el('h2', {}, g.name), row('Rename or change colour', 'pen', () => editGroup(g)),
    row('Delete group', 'bin', () => { act('deleteGroup', { name }); close(); }, 'The items in it stay in your library', 'danger')]);
  sheetOpen = null;
}
function addSheet() {
  const f = el('input', { className: 'field', type: 'url', placeholder: 'Paste a link', enterKeyHint: 'go', autocapitalize: 'off' });
  f.addEventListener('keydown', e => { if (e.key === 'Enter') { const u = address(f.value); u ? offer(u) : toast('That does not look like a web address'); } });
  sheet(() => [el('h2', {}, 'Add to ELIO'), f,
    row('Paste from clipboard', 'link', () => act('paste')),
    state.can.import && row('Import files', 'file', () => { act('import'); close(); }, state.can.office ? 'PDF, Word, Excel, PowerPoint, HTML and text' : 'PDF, HTML and text')]);
  sheetOpen = null;
}
function offer(url) {
  sheet(() => [el('h2', {}, 'What would you like to do?'), el('p', {}, url), el('div', { className: 'pair' },
    el('button', { className: 'big', on: () => { act('later', { url }); $('search').value = ''; close(); } }, 'Save for later'),
    el('button', { className: 'big main', on: () => { act('open', { url }); $('search').value = ''; close(); } }, 'Open now'))]);
  sheetOpen = null;
}
function settings() {
  sheet(() => [el('h2', {}, 'Settings'),
    el('h4', {}, 'Look'), choice({ dark: 'Dark', light: 'Light', system: 'Like device' }, state.theme, theme => act('theme', { theme })),
    state.can.sync && el('h4', {}, 'Google Drive'),
    ...(!state.can.sync ? [] : state.account
      ? [el('div', { className: 'row' }, icon('cloud'), el('span', {}, state.account.email, el('small', {}, state.account.space || ''))),
        row(state.sync.busy ? 'Syncing…' : 'Sync now', 'sync', () => act('sync'), state.sync.text),
        row('Sign out', 'out', () => act('signOut'), 'Your library stays on this device')]
      : [row('Continue with Google', 'cloud', () => act('signIn'), state.sync.text || 'Keeps your library the same on all your devices')]),
    el('h4', {}, 'Backup'),
    row('Back up to a file', 'box', () => { act('backUp'); close(); }), row('Restore from a backup', 'save', () => { act('restore'); close(); }, 'Adds to your library and deletes nothing'),
    el('p', { style: 'margin-top:18px' }, 'ELIO ' + state.version)]);
}
function welcome(show) {
  const w = $('welcome');
  if (show === !w.hidden) return;
  w.hidden = !show;
  if (show) w.replaceChildren(loop('mark'), el('div', {}, el('h1', {}, 'Read it. Mark it. Keep it.'), el('p', {}, 'Save web pages and files, write on them with your pen, and pick up on any device.')),
    el('div', { className: 'ways' }, state.can.sync && el('button', { className: 'big main', on: () => act('signIn') }, 'Continue with Google'),
      el('button', { className: 'big' + (state.can.sync ? '' : ' main'), on: () => act('skipWelcome') }, state.can.sync ? 'Use without an account' : 'Start reading')));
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
    $('account').replaceChildren(icon(state.sync.busy ? 'sync' : 'person', state.sync.busy ? 'turn' : ''), state.sync.problem ? el('span', { className: 'dot' }) : '');
    $('saving').hidden = !state.saving; $('saving').textContent = state.saving || '';
    welcome(state.welcome);
    if (sheetOpen) sheet(sheetOpen);
    draw(first);
  },
  offer, toast,
  /** The back gesture. True if there was something to close. */
  back() {
    if (!$('sheet').hidden) { close(); return true; }
    if ($('search').value) { $('search').value = ''; draw(true); return true; }
    if (group || tab !== 'all') { group = null; tab = 'all'; draw(true); return true; }
    return false;
  }
};

$('theme').addEventListener('click', () => act('theme', { theme: document.documentElement.dataset.theme === 'dark' ? 'light' : 'dark' }));
$('account').addEventListener('click', settings);
$('add').addEventListener('click', addSheet);
$('search').addEventListener('input', () => draw());
$('search').addEventListener('keydown', e => { if (e.key === 'Enter') { const u = address(e.target.value); e.target.blur(); if (u) offer(u); } });
if (innerWidth < 520) $('search').placeholder = 'Search';
act('ready');
