// ELIO on a computer: the library from Google Drive, to read and to add to. The phone and tablet do all the writing.
import * as drive from './drive.js';
import { unzip } from './shared/book/unzip.js';
import { search } from './search.js';
import { ACCEPT, OFFICE, describeFile, describeLink, pageKey } from './add.js';

const $ = id => document.getElementById(id), home = window.home, PDF_WIDTH = 900;
const keep = (k, v) => { try { v === undefined ? localStorage.removeItem(k) : localStorage.setItem(k, v); } catch (e) { /* private window */ } };
const night = matchMedia('(prefers-color-scheme: dark)');

let files = new Map(), items = [], groups = [], profile = null, account = null, loaded = false;
const sync = { busy: false, text: null, problem: false };

function show() {
  if (!loaded && drive.signedIn()) return;
  home.update({
    viewOnly: true, theme: localStorage.elioTheme || 'dark', night: night.matches, items, groups, profile, version: '', update: {}, saving: adding, bookmark: BOOKMARK,
    can: { sync: true, import: true, office: true, add: true }, sync, welcome: !drive.signedIn() && !loaded,
    account: account && { email: account.email, space: account.limit ? `${size(account.used)} of ${size(account.limit)} used` : '' }
  });
}
night.addEventListener('change', show);
const size = n => { const u = ['bytes', 'KB', 'MB', 'GB', 'TB']; let i = 0; while (n >= 1000 && i < 4) { n /= 1000; i++; } return (n < 10 && i ? n.toFixed(1) : Math.round(n)) + ' ' + u[i]; };

// ---- library ----

async function load() {
  if (sync.busy) return;
  Object.assign(sync, { busy: true, problem: false });
  $('start').hidden = loaded; show();
  try {
    files = await drive.list();
    const json = async id => files.has(id) ? JSON.parse(await (await drive.read(files.get(id))).text()) : null;
    [groups, profile] = [await json('library/groups') || [], await json('library/profile')];
    const keys = [...files.keys()].filter(k => k.endsWith('/meta')).map(k => k.slice(0, -5));
    const found = await each(keys, async key => {
      const all = await Promise.all(files.get(key + '/meta').all.map(async f => JSON.parse(await (await drive.read(f)).text())))
        .catch(e => { if (e instanceof drive.NeedsSignIn) throw e; return []; });
      const when = m => Math.max(m.changedAt || 0, m.notedAt || 0, m.added || 0), gone = Math.max(0, ...all.map(m => m.removedAt || 0));
      const m = all.filter(m => !m.removedAt).sort((a, b) => when(b) - when(a))[0];
      return m && when(m) > gone && { key, meta: m };
    });
    items = (await each(found.filter(Boolean), ({ key, meta }) => item(key, meta, json)));
    loaded = true;
    Object.assign(sync, { busy: false, text: 'Up to date at ' + new Date().toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' }) });
    show(); route(); fromBookmark();
    drive.tidy(files);
    if (!account) { account = await drive.account(); keep('elioEmail', account.email); show(); }
  } catch (e) {
    sync.busy = false;
    if (e instanceof drive.NeedsSignIn) return renew();
    Object.assign(sync, { problem: true, text: e.message });
    $('start').textContent = e.message;
    if (loaded) { show(); home.toast(e.message); }
  }
}

/** The pass lasts an hour. Google gives a new one without questions while its own sign-in still holds. */
function renew() {
  if (localStorage.elioEmail) drive.goSignIn(true); else { loaded = false; show(); }
}

/** Runs [work] for all of [list], six at a time. */
async function each(list, work) {
  const out = new Array(list.length); let next = 0;
  await Promise.all(Array.from({ length: 6 }, async () => { while (next < list.length) { const i = next++; out[i] = await work(list[i], i); } }));
  return out;
}

const covers = new Map();
async function cover(file) {
  if (!file) return null;
  if (!covers.has(file.md5)) covers.set(file.md5, URL.createObjectURL(new Blob([await drive.read(file)], { type: 'image/jpeg' })));
  return covers.get(file.md5);
}

/** A highlight in a book is stored word by word, but words in a row are one highlight. */
function countNotes(ink) {
  const words = new Set(), of = s => s.highlighter && /^w:(\d+)@/.exec(s.anchor?.text || '')?.[1];
  let n = (ink.notes || []).length;
  for (const s of ink.strokes) { const w = of(s); if (w) words.add(+w); else n++; }
  for (const w of words) if (!words.has(w - 1)) n++;
  return n;
}
const partFor = kind => kind === 'web' ? 'copy' : ['doc', 'sheet', 'slides'].includes(kind) ? 'view' : 'doc';
async function item(key, m, json) {
  const soft = e => { if (e instanceof drive.NeedsSignIn) throw e; return null; };
  const [ink, picture] = await Promise.all([json(key + '/ink').catch(soft), cover(files.get(key + '/cover')).catch(soft)]);
  const kind = m.kind || 'web';
  return {
    key, url: m.url, kind, name: (m.title || '').trim() || m.url.split('://').pop().replace(/\/$/, ''),
    site: kind === 'web' ? m.url.split('://').pop().split('/')[0].replace(/^www\./, '') : '',
    favourite: !!m.favourite, status: ['TO_READ', 'READING', 'FINISHED'].includes(m.status) ? m.status : 'TO_READ', groups: m.groups || [], folders: m.folders || {}, noted: m.notedAt || 0, started: m.startedAt || 0, finished: m.finishedAt || 0,
    percent: Math.round((m.progress || 0) * 100), opened: m.opened || 0, added: m.added || 0,
    typed: (ink?.notes || []).map(n => n.text).join('\n'),
    notes: ink ? countNotes(ink) : 0, offline: files.has(key + '/' + partFor(kind)), cover: picture,
    aliases: m.aliases || [], waiting: m.wanted && !files.has(key + '/copy') ? 'waiting for your phone or tablet' : null, size: m.doc?.size ? size(m.doc.size) : null, place: m.place || null, width: m.width || 0, inkWidth: ink?.layoutWidth || 0
  };
}

// ---- reader ----

let lookFor = null;    // a search result that was chosen: where to go once the page is there
let open = null;       // { item, frame, port, width, scripts }

function route() {
  const key = location.hash.match(/^#read\/([0-9a-f]+)$/)?.[1];
  if (!key) return shut();
  const it = items.find(i => i.key === key);
  if (it) { if (open?.item.key !== key) start(it); } else if (loaded) { history.replaceState(null, '', location.pathname); shut(); }
}
addEventListener('hashchange', route);
addEventListener('hashchange', fromBookmark);

function shut() {
  if (!open) return;
  open.port?.close(); open = null;
  $('reader').hidden = true; $('home').hidden = false; $('paper').replaceChildren();
  document.title = 'ELIO';
  scrollTo(0, scrolled);
}
let scrolled = 0;
const leave = () => { location.hash ? history.length > 1 && cameFromHome ? history.back() : location.hash = '' : shut(); };
let cameFromHome = false;

function tell(title, text, ...more) {
  const h = document.createElement('h2'), p = document.createElement('p');
  h.textContent = title; p.textContent = text;
  $('note').replaceChildren(h, p, ...more); $('note').hidden = false;
}
function linkTo(url, words) {
  const a = document.createElement('a');
  Object.assign(a, { href: url, target: '_blank', rel: 'noopener noreferrer', textContent: words });
  return a;
}
const isWeb = url => /^https?:\/\//.test(url);

async function start(it, scripts = true) {
  if ($('reader').hidden) scrolled = scrollY;
  open?.port?.close();
  const me = open = { item: it, scripts, asked: false };
  document.title = it.name + ' · ELIO';
  $('home').hidden = true; $('reader').hidden = false; $('link').hidden = $('track').hidden = $('chapters').hidden = $('contents').hidden = true;
  $('title').textContent = it.name;
  $('original').hidden = it.kind !== 'web'; if (it.kind === 'web' && isWeb(it.url)) $('original').href = it.url;
  $('paper').replaceChildren();
  const main = files.get(it.key + '/' + partFor(it.kind));
  if (!main) {
    if (it.kind === 'web') return tell('Not saved yet', 'ELIO has the link but no copy of this page. Open it on your phone or tablet and save it offline. After the next sync you can read it here with your notes.', linkTo(it.url, 'Open the original'));
    return tell('Not here yet', partFor(it.kind) === 'view' ? 'Your phone or tablet has not turned this file into a PDF yet. That happens at its next sync.' : 'This file has not arrived from your phone or tablet yet. That happens at its next sync.');
  }
  tell('Opening', main.size > 3e6 ? size(main.size) + ' to load the first time' : '');
  try {
    const [blob, ink] = await Promise.all([drive.read(main), files.has(it.key + '/ink') ? drive.read(files.get(it.key + '/ink')).then(b => b.text()).then(JSON.parse) : null]);
    if (open !== me) return;
    const place = (() => { try { return JSON.parse(it.place); } catch (e) { return null; } })();
    const wanted = lookFor; lookFor = null;
    const message = { ink, look: wanted, place: wanted ? null : place, url: it.url, scripts, hidden: $('ink').getAttribute('aria-pressed') === 'false' };
    const pdf = partFor(it.kind) === 'view' || it.kind === 'pdf', book = it.kind === 'book';
    if (book) Object.assign(message, { book: await blob.arrayBuffer(), textSize: textSize() });
    else if (pdf) message.pdf = await blob.arrayBuffer();
    else if (it.kind === 'web') message.files = await unzip(blob);
    else if (it.kind === 'text') message.text = await blob.text();
    else message.html = await blob.arrayBuffer();
    if (!pdf && !book) message.script = await (await fetch('shared/elio.js')).text();
    if (open !== me) return;
    me.width = pdf ? PDF_WIDTH : it.inkWidth || it.width || 1100;
    me.pdf = pdf; me.book = book;
    frame(me, message);
  } catch (e) {
    if (open !== me) return;
    if (e instanceof drive.NeedsSignIn) return renew();
    tell('This did not open', e.message);
  }
}

/**
 * The page runs in a frame with an origin of its own. Its scripts can work, but they cannot reach this page,
 * the Google pass, the library or the internet.
 */
function frame(me, message) {
  const f = document.createElement('iframe');
  f.setAttribute('sandbox', me.pdf ? 'allow-scripts allow-modals' : 'allow-scripts');
  f.referrerPolicy = 'no-referrer';
  f.title = me.item.name;
  f.src = me.book ? 'frame/book.html' : me.pdf ? 'frame/pdf.html' : 'frame/page.html';
  me.frame = f; me.message = message;
  $('paper').append(f);
  fit();
}

addEventListener('message', e => {
  const me = open;
  if (!me?.frame || e.source !== me.frame.contentWindow || e.data !== 'elio-ready') return;
  if (me.asked) return me.scripts && !me.pdf && !me.book ? start(me.item, false) : undefined;    // the page reloaded itself: show it without its scripts
  me.asked = true;
  const { port1, port2 } = new MessageChannel();
  me.port = port1;
  port1.onmessage = ({ data }) => { if (open === me) heard(me, data); };
  e.source.postMessage({ ...me.message, zoom: me.zoom }, '*', [port2]);
  me.message = null;
});

function heard(me, m) {
  if (m.what === 'shown') { $('note').hidden = true; me.frame.focus(); }
  if (m.what === 'failed' && !me.scripts) tell('This did not open', m.why);
  if ((m.what === 'empty' || m.what === 'failed') && me.scripts) start(me.item, false);
  if (m.what === 'at') { me.at = m; thumb(); }
  if (m.what === 'escape') leave();
  if (m.what === 'textSize') { keep('elioTextSize', m.size); fit(); }
  if (m.what === 'contents') { me.contents = m.contents; $('chapters').hidden = !m.contents.length; }
  if (m.what === 'link' && typeof m.url === 'string' && /^(https?|mailto):/i.test(m.url)) {
    const s = document.createElement('span'); s.textContent = m.url.replace(/^https?:\/\//, '');
    $('link').replaceChildren(s, linkTo(m.url, 'Open')); $('link').hidden = false;
    clearTimeout(me.linkTimer); me.linkTimer = setTimeout(() => { $('link').hidden = true; }, 8000);
  }
}
$('link').addEventListener('click', e => { if (e.target.tagName === 'A') $('link').hidden = true; });

/** The page keeps the width it had when it was written on, so every line breaks in the same place. Size is only a magnifier. */
function fit() {
  if (!open?.frame) return;
  const stage = $('stage');
  if (open.book) {      // the text itself changes size, so the page is simply as wide as the window
    open.zoom = 1; $('paper').style.width = '100%';
    Object.assign(open.frame.style, { width: '100%', height: '100%', transform: '' });
    $('size').textContent = Math.round(textSize() * 5) + '%';
    return thumb();
  }
  const kind = open.pdf ? 'elioSizePdf' : 'elioSizePage';
  const normal = Math.min(stage.clientWidth / open.width, open.pdf ? 1.15 : 1), by = Number(localStorage[kind]) || 1, z = open.zoom = normal * by;
  $('paper').style.width = open.width * z + 'px';
  Object.assign(open.frame.style, { width: open.width + 'px', height: stage.clientHeight / z + 'px', transform: `scale(${z})` });
  $('size').textContent = Math.round(by * 100) + '%';
  open.port?.postMessage({ what: 'zoom', zoom: z });
  thumb();
}
const textSize = () => Number(localStorage.elioTextSize) || 20;
function resize(step) {
  if (open.book) return open.port?.postMessage({ what: 'textSize', size: step ? textSize() + Math.sign(step) * 2 : 20 });
  const kind = open.pdf ? 'elioSizePdf' : 'elioSizePage', now = Number(localStorage[kind]) || 1;
  keep(kind, step ? Math.min(3, Math.max(.5, Math.round((now + step) * 10) / 10)) : undefined);
  fit();
}
addEventListener('resize', fit);

// A scroll bar outside the page, because one inside would make the page narrower and move its lines.
function thumb() {
  const a = open?.at, t = $('track');
  t.hidden = !a || a.room <= 1;
  if (t.hidden) return;
  const h = t.clientHeight, tall = Math.max(40, h * a.view / (a.room + a.view));
  Object.assign(t.firstElementChild.style, { height: tall + 'px', top: (h - tall) * Math.min(1, a.y / a.room) + 'px' });
}
$('track').addEventListener('pointerdown', e => {
  const t = $('track'), i = t.firstElementChild, tall = i.offsetHeight, grip = e.target === i ? e.clientY - i.getBoundingClientRect().top : tall / 2;
  const go = e => open?.port?.postMessage({ what: 'go', part: Math.min(1, Math.max(0, (e.clientY - t.getBoundingClientRect().top - grip) / (t.clientHeight - tall))) });
  t.setPointerCapture(e.pointerId); t.classList.add('held'); go(e);
  t.onpointermove = go; t.onpointerup = t.onpointercancel = () => { t.onpointermove = null; t.classList.remove('held'); };
});

function press(b, on) { b.setAttribute('aria-pressed', String(on)); }
function dark(on) { press($('night'), on); $('paper').classList.toggle('night', on); }
dark(localStorage.elioNight === '1');
$('back').addEventListener('click', leave);
$('ink').addEventListener('click', () => { const on = $('ink').getAttribute('aria-pressed') === 'false'; press($('ink'), on); open?.port?.postMessage({ what: 'ink', on }); });
$('night').addEventListener('click', () => { const on = $('night').getAttribute('aria-pressed') === 'false'; dark(on); keep('elioNight', on ? '1' : '0'); });
$('chapters').addEventListener('click', () => {
  const box = $('contents');
  if (!box.hidden) { box.hidden = true; return; }
  box.replaceChildren(...open.contents.map(c => {
    const b = document.createElement('button'); b.textContent = c.title; b.style.paddingLeft = 18 + c.depth * 20 + 'px';
    b.addEventListener('click', () => { open.port.postMessage({ what: 'chapter', id: c.id }); box.hidden = true; open.frame.focus(); }); return b;
  }));
  box.hidden = false;
});
$('smaller').addEventListener('click', () => resize(-.1));
$('bigger').addEventListener('click', () => resize(.1));
$('size').addEventListener('click', () => resize(0));
addEventListener('keydown', e => {
  if (e.key === 'Escape') { if (open) leave(); else home.back(); }
  if (e.key === '/' && !open && e.target.tagName !== 'INPUT') { e.preventDefault(); $('search').focus(); }
});

// ---- adding ----

// Opens a small ELIO window that asks what to do with the page the reader is on.
const BOOKMARK = "javascript:void open('" + location.origin + location.pathname + "#add?url='+encodeURIComponent(location.href)+'&title='+encodeURIComponent(document.title),'elio-add','width=520,height=640')";
const small = window.name === 'elio-add' || location.hash.startsWith('#add?') || (sessionStorage.elioAt || '').startsWith('#add?');
let adding = null, line = Promise.resolve();

function fromBookmark() {
  if (!location.hash.startsWith('#add?') || !loaded) return;
  const q = new URLSearchParams(location.hash.slice(5)), url = q.get('url') || '';
  history.replaceState(null, '', location.pathname);
  if (/^https?:\/\//.test(url)) home.offer(pageKey(url), q.get('title')); else home.toast('This page has no web address that can be saved.');
}

/** One thing after the other, so progress stays readable and nothing is added twice. */
function inLine(name, work) {
  return line = line.then(async () => {
    adding = 'Adding ' + name; show();
    try { return await work(part => { adding = `Adding ${name} · ${Math.round(part * 100)}%`; show(); }); }
    catch (e) {
      if (e instanceof drive.NeedsSignIn) { home.toast('Google wants you to sign in again. Then add it once more.'); setTimeout(renew, 1800); } else home.toast(e.message);
    } finally { adding = null; show(); }
  });
}
const json = o => new Blob([JSON.stringify(o)]);

/** The description comes last: an item appears on the other devices only once its file is complete. */
async function put({ key, meta, blob, type }, progress) {
  const there = items.find(i => i.key === key || i.aliases.includes(meta.url));
  if (there) { home.toast('Already in your library: ' + there.name); return false; }
  const again = files.has(key + '/meta');                    // it was removed before. A device clears such files, so say first that it is back
  if (again) await drive.add(key, 'meta', 0, json(meta), 'application/json');
  if (blob && !files.has(key + '/doc') || blob && again) await drive.add(key, 'doc', 1, blob, type, progress);
  if (!again) await drive.add(key, 'meta', 0, json(meta), 'application/json');
  files = await drive.list();
  items = items.filter(i => i.key !== key).concat(await item(key, meta, async id => files.has(id) ? JSON.parse(await (await drive.read(files.get(id))).text()) : null));
  show();
  return true;
}

function addFiles(list, groups = [], folders = {}) {
  for (const file of list) inLine(file.name, async progress => {
    const it = await describeFile(file, groups, folders);
    if (!await put(it, progress)) return;
    home.toast('Added: ' + it.meta.title);
    if (!OFFICE.includes(it.meta.kind)) return;
    adding = `Turning ${file.name} into a PDF`; show();
    // If this does not work here, the phone or tablet tries again.
    const pdf = await drive.convert(it.blob, file.name, it.meta.kind, it.type).catch(e => { if (e instanceof drive.NeedsSignIn) throw e; return null; });
    if (!pdf) return;
    await drive.add(it.key, 'view', 1, pdf, 'application/pdf');
    files = await drive.list();
    items = items.map(i => i.key === it.key ? { ...i, offline: true } : i);
  });
}

function addLink(url, title, groups = [], folders = {}) {
  inLine(title || url.replace(/^https?:\/\//, ''), async () => {
    const done = await put(await describeLink(url, title, groups, folders));
    if (done) home.toast('Saved. Your phone or tablet keeps a copy of the page at its next sync.');
    if (small) setTimeout(closeWindow, 1600);
  });
}

// Files and links can be dropped or pasted anywhere on the library.
let over = 0;
const drop = document.getElementById('drop'), ready = () => loaded && !open;
addEventListener('dragenter', e => { if (ready()) { e.preventDefault(); over++; drop.hidden = false; } });
addEventListener('dragleave', () => { if (--over <= 0) { over = 0; drop.hidden = true; } });
addEventListener('dragover', e => { if (ready()) { e.preventDefault(); e.dataTransfer.dropEffect = 'copy'; } });
addEventListener('drop', e => { over = 0; drop.hidden = true; if (!ready()) return; e.preventDefault(); take(e.dataTransfer); });
addEventListener('paste', e => { if (ready() && e.target.tagName !== 'INPUT' && take(e.clipboardData)) e.preventDefault(); });
function take(data) {
  if (data.files.length) { addFiles([...data.files], ...home.place()); return true; }
  const url = (data.getData('text/uri-list') || data.getData('text/plain')).split(/\s+/).find(t => /^https?:\/\//.test(t));
  if (url && !url.startsWith(location.origin + location.pathname)) home.offer(url);
  return !!url;
}
addEventListener('beforeunload', e => { if (adding) e.preventDefault(); });

// ---- what the home screen asks for ----

const does = {
  import: ({ groups, folders }) => { const pick = document.createElement('input'); Object.assign(pick, { type: 'file', multiple: true, accept: ACCEPT }); pick.onchange = () => addFiles([...pick.files], groups, folders); pick.click(); },
  add: ({ url, title, groups, folders }) => addLink(url, title, groups, folders),
  find: async ({ text }) => {
    const soft = e => { if (e instanceof drive.NeedsSignIn) throw e; return ''; };
    try {
      const texts = await each(items, async i => ({ url: i.url, notes: i.typed, text: files.has(i.key + '/text') ? await drive.read(files.get(i.key + '/text')).then(b => b.text()).catch(soft) : '' }));
      home.found(text, search(text, texts));
    } catch (e) { renew(); }
  },
  notNow: () => { if (small) closeWindow(); },
  open: ({ url, find, word, page }) => { const it = items.find(i => i.url === url); lookFor = find ? { find, word, page } : null; if (it) { cameFromHome = true; location.hash = 'read/' + it.key; } },
  theme: ({ theme }) => { keep('elioTheme', theme); show(); },
  signIn: () => drive.goSignIn(false),
  signOut: async () => { await drive.forget(); location.replace(location.pathname); },
  sync: load
};
const waiting = ElioHome.waiting;
ElioHome.act = message => { const m = JSON.parse(message); does[m.what]?.(m); };
waiting.forEach(m => does[m.what]?.(m));

// Look again when the reader comes back to this tab after a while.
let looked = Date.now();
document.addEventListener('visibilitychange', () => { if (!document.hidden && !open && loaded && Date.now() - looked > 60_000) { looked = Date.now(); load(); } });

const trouble = sessionStorage.elioError; delete sessionStorage.elioError;
document.documentElement.dataset.theme = localStorage.elioTheme === 'light' || localStorage.elioTheme === 'system' && !night.matches ? 'light' : 'dark';
if (drive.signedIn()) load();
else if (localStorage.elioEmail && !trouble) drive.goSignIn(true);
else {
  show();
  if (trouble === 'no_drive') home.toast('Please tick the box that lets ELIO use its own files on Google Drive.');
}
