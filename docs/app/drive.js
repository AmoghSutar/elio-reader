// Reads the reader's ELIO folder on Google Drive and adds new files to it. Nothing in here changes or deletes what is already there.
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
  // Google's list can be a few seconds behind what was just added here.
  for (const f of fresh) if (!all.some(x => x.id === f.id)) all.push(f);
  all.sort((a, b) => a.createdTime < b.createdTime ? -1 : 1);
  for (const f of all) {
    const id = f.appProperties.key + '/' + f.appProperties.part, version = Number(f.appProperties.version || 0), old = files.get(id);
    const file = { id: f.id, md5: f.md5Checksum, size: Number(f.size), version };
    // Something removed and added again has two descriptions until a device has merged them.
    file.all = [...(old?.all || []), file];
    if (!old || version > old.version) files.set(id, file); else old.all = file.all;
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

// ---- adding ----

const FIELDS = 'id,size,appProperties,md5Checksum,createdTime', UPLOAD = 'https://www.googleapis.com/upload/drive/v3/files';
const fresh = [];

/** Sends one request with a body. XMLHttpRequest, because it can say how far an upload is. */
function send(method, url, headers, body, progress) {
  return new Promise((done, fail) => {
    const x = new XMLHttpRequest();
    x.open(method, url);
    x.setRequestHeader('Authorization', 'Bearer ' + sessionStorage.elioToken);
    for (const [k, v] of Object.entries(headers)) x.setRequestHeader(k, v);
    if (progress) x.upload.onprogress = e => { if (e.lengthComputable) progress(e.loaded / e.total); };
    x.onload = () => done(x);
    x.onerror = () => fail(new Error('Google Drive cannot be reached. Check your internet connection.'));
    x.send(body);
  });
}
async function post(method, url, headers, body, progress) {
  for (let tries = 0; ; tries++) {
    if (!signedIn()) throw new NeedsSignIn();
    const x = await send(method, url, headers, body, progress);
    if (x.status >= 200 && x.status < 300) return x;
    if (x.status === 401) { delete sessionStorage.elioToken; throw new NeedsSignIn(); }
    let error = null; try { error = JSON.parse(x.responseText).error; } catch (e) { /* no reason given */ }
    const reason = error?.errors?.[0]?.reason || '';
    if ((x.status === 429 || x.status >= 500 || /ateLimit/.test(reason)) && tries < 3) { await wait(900 * 2 ** tries); continue; }
    throw new Error(reason === 'storageQuotaExceeded' ? 'Your Google Drive is full.' : error?.message || `Google Drive answered with error ${x.status}`);
  }
}
async function upload(about, blob, type, progress) {
  if (blob.size < 4e6) {
    const mark = 'elio' + crypto.randomUUID();
    const body = new Blob([`--${mark}\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n${JSON.stringify(about)}\r\n--${mark}\r\nContent-Type: ${type}\r\n\r\n`, blob, `\r\n--${mark}--`]);
    return JSON.parse((await post('POST', `${UPLOAD}?uploadType=multipart&fields=${FIELDS}`, { 'Content-Type': 'multipart/related; boundary=' + mark }, body, progress)).responseText);
  }
  const start = await post('POST', `${UPLOAD}?uploadType=resumable&fields=${FIELDS}`, { 'Content-Type': 'application/json; charset=UTF-8', 'X-Upload-Content-Type': type }, JSON.stringify(about));
  const to = start.getResponseHeader('Location');
  if (!to || !to.startsWith('https://www.googleapis.com/')) throw new Error('Google Drive did not start the upload.');
  return JSON.parse((await post('PUT', to, { 'Content-Type': type }, blob, progress)).responseText);
}

let folder = null;
/** The ELIO folder, made on the first use like the app does. */
async function home() {
  if (folder) return folder;
  const o = await (await get('files?' + new URLSearchParams({ spaces: 'drive', q: "trashed = false and mimeType = 'application/vnd.google-apps.folder' and appProperties has { key='elio' and value='folder' }", fields: 'files(id,createdTime)' }))).json();
  const old = o.files.sort((a, b) => a.createdTime < b.createdTime ? -1 : 1)[0];
  folder = old?.id || JSON.parse((await post('POST', API + 'files?fields=id', { 'Content-Type': 'application/json; charset=UTF-8' },
    JSON.stringify({ name: 'ELIO', mimeType: 'application/vnd.google-apps.folder', appProperties: { elio: 'folder' } }))).responseText).id;
  return folder;
}

const ENDS = { cover: 'jpg', view: 'pdf', doc: 'file', copy: 'zip' };
/** Adds one new file to the library. */
export async function add(key, part, version, blob, type, progress) {
  const f = await upload({ name: `${key}.${part}.${ENDS[part] || 'json'}`, parents: [await home()], appProperties: { elio: '1', key, part, version: String(version) } }, blob, type, progress);
  fresh.push(f);
  await (await store())?.put(place({ md5: f.md5Checksum }), new Response(blob)).catch(() => {});
}

/** Lets Google Drive turn an Office file into a PDF. The Google document it needs for that is deleted right away. */
export async function convert(blob, name, kind, type) {
  const google = { sheet: 'spreadsheet', slides: 'presentation' }[kind] || 'document';
  const made = await upload({ name: 'ELIO is converting ' + name, mimeType: 'application/vnd.google-apps.' + google, parents: [await home()] }, blob, type);
  try { return await (await get(`files/${made.id}/export?mimeType=application/pdf`)).blob(); }
  finally { await send('DELETE', API + 'files/' + made.id, {}, null).catch(() => {}); }
}
