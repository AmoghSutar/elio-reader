// Reads the reader's ELIO folder on Google Drive. Nothing in here can change or delete anything.
const CLIENT = '389929899203-h5hvfej7vctikmmisclbkbelnp5u794l.apps.googleusercontent.com';
const API = 'https://www.googleapis.com/drive/v3/';
const STORE = 'elio-files';

export const signedIn = () => !!sessionStorage.elioToken && Date.now() < Number(sessionStorage.elioUntil);

/** Leaves for Google. [quiet]: only come back with a new pass if Google needs to ask nothing. */
export function goSignIn(quiet) {
  sessionStorage.elioState = crypto.randomUUID();
  sessionStorage.elioAt = location.hash;
  const ask = { client_id: CLIENT, redirect_uri: location.origin + location.pathname, response_type: 'token',
    scope: 'https://www.googleapis.com/auth/drive.file', state: sessionStorage.elioState };
  if (quiet) ask.prompt = 'none';
  if (localStorage.elioEmail) ask.login_hint = localStorage.elioEmail; else ask.prompt = 'select_account';
  location.assign('https://accounts.google.com/o/oauth2/v2/auth?' + new URLSearchParams(ask));
}

/** Forgets the pass and every file kept in this browser. The permission itself stays, because the phone and tablet use it too. */
export async function forget() {
  for (const k of ['elioToken', 'elioUntil', 'elioError']) delete sessionStorage[k];
  delete localStorage.elioEmail;
  await caches.delete(STORE);
}

export class NeedsSignIn extends Error {}

const wait = ms => new Promise(r => setTimeout(r, ms));
async function get(path) {
  for (let tries = 0; ; tries++) {
    if (!signedIn()) throw new NeedsSignIn();
    let r;
    try { r = await fetch(API + path, { headers: { Authorization: 'Bearer ' + sessionStorage.elioToken } }); }
    catch (e) { if (tries < 2) { await wait(700); continue; } throw new Error('Google Drive cannot be reached. Check your internet connection.'); }
    if (r.ok) return r;
    if (r.status === 401) { delete sessionStorage.elioToken; throw new NeedsSignIn(); }
    const error = (await r.json().catch(() => null))?.error;
    const busy = r.status === 429 || r.status >= 500 || r.status === 403 && /ateLimit/.test(error?.errors?.[0]?.reason);
    if (busy && tries < 4) { await wait(700 * 2 ** tries + Math.random() * 300); continue; }
    throw new Error(error?.message || `Google Drive answered with error ${r.status}`);
  }
}

export async function account() {
  const a = await (await get('about?fields=user(emailAddress),storageQuota(limit,usage)')).json();
  return { email: a.user.emailAddress, used: Number(a.storageQuota?.usage || 0), limit: Number(a.storageQuota?.limit || 0) };
}

/** Everything in the library: a map from "key/part" to the file on Drive. */
export async function list() {
  const all = [];
  let page = '';
  do {
    const o = await (await get('files?' + new URLSearchParams({ pageSize: 1000, spaces: 'drive', q: "trashed = false and appProperties has { key='elio' and value='1' }",
      fields: 'nextPageToken,files(id,size,appProperties,md5Checksum,createdTime)', ...(page && { pageToken: page }) }))).json();
    all.push(...o.files); page = o.nextPageToken;
  } while (page);
  const files = new Map();
  all.sort((a, b) => a.createdTime < b.createdTime ? -1 : 1);
  for (const f of all) {
    const id = f.appProperties.key + '/' + f.appProperties.part, version = Number(f.appProperties.version || 0), old = files.get(id);
    if (!old || version > old.version) files.set(id, { id: f.id, md5: f.md5Checksum, size: Number(f.size), version });
  }
  return files;
}

const place = file => new URL('kept/' + file.md5, location.href).href;
const store = () => caches.open(STORE).catch(() => null);

/** A file's content. Kept in this browser by its checksum, so it is only downloaded again after it changed. */
export async function read(file) {
  const kept = await store(), hit = await kept?.match(place(file)).catch(() => null);
  if (hit) return hit.blob();
  const blob = await (await get(`files/${file.id}?alt=media`)).blob();
  await kept?.put(place(file), new Response(blob)).catch(() => {});       // no room is no problem
  return blob;
}

/** Drops kept files that are no longer in the library. */
export async function tidy(files) {
  const kept = await store(); if (!kept) return;
  const now = new Set([...files.values()].map(place));
  for (const r of await kept.keys()) if (!now.has(r.url)) await kept.delete(r);
}
