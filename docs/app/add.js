// Works out what a file or link becomes in the library. The rules are those of Docs.kt and InkStore.kt in the app.
const KINDS = { pdf: 'pdf', epub: 'book', html: 'html', htm: 'html', txt: 'text', md: 'text', doc: 'doc', docx: 'doc', odt: 'doc', rtf: 'doc',
  xls: 'sheet', xlsx: 'sheet', ods: 'sheet', csv: 'sheet', ppt: 'slides', pptx: 'slides', odp: 'slides' };
const TYPES = { pdf: 'application/pdf', epub: 'application/epub+zip', html: 'text/html', htm: 'text/html', txt: 'text/plain', md: 'text/markdown', csv: 'text/csv', rtf: 'application/rtf',
  doc: 'application/msword', docx: 'application/vnd.openxmlformats-officedocument.wordprocessingml.document', odt: 'application/vnd.oasis.opendocument.text',
  xls: 'application/vnd.ms-excel', xlsx: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet', ods: 'application/vnd.oasis.opendocument.spreadsheet',
  ppt: 'application/vnd.ms-powerpoint', pptx: 'application/vnd.openxmlformats-officedocument.presentationml.presentation', odp: 'application/vnd.oasis.opendocument.presentation' };
export const ACCEPT = Object.keys(KINDS).map(k => '.' + k).join(',');
export const OFFICE = ['doc', 'sheet', 'slides'];

const hex = async bytes => [...new Uint8Array(await crypto.subtle.digest('SHA-256', bytes))].slice(0, 16).map(b => b.toString(16).padStart(2, '0')).join('');
export const keyOf = url => hex(new TextEncoder().encode(url));
/** The same article with a different #section is still the same page. */
export const pageKey = url => { const u = url.split('#')[0]; return /^https?:\/\/[^/]+$/.test(u) ? u + '/' : u; };

const about = (url, kind, title, groups, folders, now) => ({ url, aliases: [], kind, title, renamed: false, added: now, opened: 0, favourite: false, status: 'TO_READ', groups: [...groups].sort(), progress: 0, width: 0, changedAt: now, notedAt: 0,
  ...(Object.keys(folders).some(g => groups.includes(g)) ? { folders: Object.fromEntries(Object.entries(folders).filter(([g]) => groups.includes(g))) } : {}) });

export async function describeFile(file, groups, folders = {}) {
  const bytes = await file.arrayBuffer(), end = file.name.split('.').pop().toLowerCase(), start = new TextDecoder('latin1').decode(bytes.slice(0, 5));
  // A real PDF says so itself, whatever its name.
  const kind = start === '%PDF-' ? 'pdf' : KINDS[end] === 'pdf' ? null : KINDS[end];
  if (!kind || !bytes.byteLength) throw new Error(bytes.byteLength ? `ELIO cannot read this kind of file yet: ${file.name}` : `${file.name} is empty`);
  const url = `https://d${await hex(bytes)}.elio.local/`, type = kind === 'pdf' ? TYPES.pdf : TYPES[end];
  const meta = about(url, kind, file.name.replace(/\.[^.]+$/, '') || file.name, groups, folders, Date.now());
  meta.doc = { name: file.name, mime: type, kind, size: bytes.byteLength };
  return { key: await keyOf(url), meta, type, blob: new Blob([bytes]) };
}

export async function describeLink(address, title, groups, folders = {}) {
  const url = pageKey(address), meta = about(url, 'web', (title || '').trim().slice(0, 300), groups, folders, Date.now());
  meta.wanted = true;      // a phone or tablet saves the page at its next sync
  return { key: await keyOf(url), meta };
}
