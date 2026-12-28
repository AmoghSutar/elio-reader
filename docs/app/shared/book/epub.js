// Opens an EPUB: a zip of small web pages, the order to read them in, and a table of contents.
import { unzip } from './unzip.js';

const at = (path, base) => decodeURIComponent(new URL(path, 'http://book/' + base.split('/').map(encodeURIComponent).join('/')).pathname.slice(1));
const xml = bytes => new DOMParser().parseFromString(new TextDecoder().decode(bytes).replace(/^\uFEFF/, ''), 'application/xml');
/** Elements by name, whatever their namespace prefix. */
const all = (node, name) => [...node.getElementsByTagNameNS('*', name)];

export class Protected extends Error {}

export async function openEpub(file) {
  const files = await unzip(new Blob([file]));
  const get = path => files.get(path) || files.get([...files.keys()].find(k => k.toLowerCase() === path.toLowerCase()));
  if (!get('META-INF/container.xml')) throw new Error('This is not an EPUB file.');
  const locks = get('META-INF/encryption.xml');
  // Hidden fonts are harmless. Anything else is copy protection.
  if (locks && all(xml(locks), 'EncryptedData').some(d => !/obfuscation|RC$/i.test(all(d, 'EncryptionMethod')[0]?.getAttribute('Algorithm') || ''))) throw new Protected();
  const opfPath = all(xml(get('META-INF/container.xml')), 'rootfile')[0].getAttribute('full-path');
  const opf = xml(get(opfPath)), items = new Map();
  for (const i of all(opf, 'item')) items.set(i.getAttribute('id'), { path: at(i.getAttribute('href'), opfPath), type: i.getAttribute('media-type') || '', is: (i.getAttribute('properties') || '').split(/\s+/) });
  const chapters = all(opf, 'itemref').map(r => items.get(r.getAttribute('idref'))).filter(i => i && /html|xml/.test(i.type) && get(i.path));
  if (!chapters.length) throw new Error('This book has no readable chapters.');
  const types = new Map([...items.values()].map(i => [i.path, i.type]));

  function contents() {
    const nav = [...items.values()].find(i => i.is.includes('nav'));
    if (nav && get(nav.path)) {
      const page = xml(get(nav.path)), navs = all(page, 'nav'), list = navs.find(n => (n.getAttributeNS('http://www.idpf.org/2007/ops', 'type') || n.getAttribute('epub:type')) === 'toc') || navs[0], out = [];
      const walk = (ol, depth) => { for (const li of ol?.children || []) { const a = [...li.children].find(c => c.localName === 'a' && c.getAttribute('href')), name = [...li.children].find(c => /^(a|span)$/.test(c.localName));
        if (name) out.push({ title: name.textContent.replace(/\s+/g, ' ').trim(), depth, to: a ? at(a.getAttribute('href'), nav.path) + (a.getAttribute('href').match(/#.*/)?.[0] || '') : null });
        walk([...li.children].find(c => c.localName === 'ol'), depth + 1); } };
      if (list) walk(all(list, 'ol')[0], 0);
      if (out.some(o => o.to)) return out;
    }
    const ncx = [...items.values()].find(i => i.type.includes('ncx'));
    if (!ncx || !get(ncx.path)) return [];
    const out = [], walk = (node, depth) => { for (const p of node.children) if (p.localName === 'navPoint') {
      const src = [...p.children].find(c => c.localName === 'content')?.getAttribute('src') || '';
      out.push({ title: ([...p.children].find(c => c.localName === 'navLabel')?.textContent || '').replace(/\s+/g, ' ').trim(), depth, to: src ? at(src, ncx.path) + (src.match(/#.*/)?.[0] || '') : null });
      walk(p, depth + 1);
    } };
    const map = all(xml(get(ncx.path)), 'navMap')[0]; if (map) walk(map, 0);
    return out;
  }
  return {
    title: all(opf, 'title')[0]?.textContent.trim() || '', language: all(opf, 'language')[0]?.textContent.trim() || '',
    chapters: chapters.map(c => c.path), contents: contents(),
    text: path => { const b = get(path); return b && new TextDecoder().decode(b); },
    file: path => { const b = get(path); return b && new Blob([b], { type: types.get(path) || '' }); },
    at
  };
}
