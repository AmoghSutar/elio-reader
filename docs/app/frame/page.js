// Shows a saved page inside its own locked frame: every file it asks for comes from the saved copy, nothing from the internet.
// A frame like this has no address of its own to answer from, so files become blob: addresses and requests are redirected to them.
'use strict';
(() => {
  const up = parent;
  const later = setTimeout.bind(window), encode = new TextEncoder();
  const plainSet = Element.prototype.setAttribute, plainGet = Element.prototype.getAttribute;
  const put = (e, name, value) => plainSet.call(e, name, value);
  addEventListener('message', function first(e) {
    if (e.source !== up || !e.data?.url || !e.ports[0]) return;
    removeEventListener('message', first);
    try { show(e.data, e.ports[0]); } catch (x) { console.error(x); e.ports[0].postMessage({ what: 'failed', why: String(x?.message || x) }); }
  });

  function show(m, port) {
    const files = new Map(), loose = new Map(), blobs = new Map(), names = new Map();
    let page = null, address = m.url.split('#')[0];
    if (m.files) {
      const index = JSON.parse(new TextDecoder().decode(m.files.get('index.json')));
      address = index.url;
      for (const f of index.files) {
        if (!m.files.has(f.file)) continue;
        files.set(f.url, f);
        const bare = f.url.split('?')[0]; loose.set(bare, loose.has(bare) ? null : f);
      }
      const main = files.get(address);
      page = decode(m.files.get(main.file), main.charset);
    } else if (m.html) page = decode(m.html, null);
    else page = asPage(m.text);

    function decode(bytes, charset) {
      const head = new TextDecoder('latin1').decode(bytes.slice(0, 2048));
      const name = charset || /<meta[^>]+charset=["']?([\w-]+)/i.exec(head)?.[1] || 'utf-8';
      try { return new TextDecoder(name).decode(bytes); } catch (e) { return new TextDecoder().decode(bytes); }
    }
    function asPage(text) {
      const safe = text.replace(/&/g, '&amp;').replace(/</g, '&lt;');
      return `<!doctype html><meta charset="utf-8"><style>body{max-width:44em;margin:48px auto;padding:0 28px;font:19px/1.65 serif;color:#1b1b1d;background:#fffffb}p{white-space:pre-wrap;overflow-wrap:anywhere;margin:0 0 1.1em}</style>`
        + safe.split(/\r?\n\s*\r?\n/).map(p => `<p>${p}</p>`).join('');
    }

    // ---- addresses ----
    const known = url => { const u = url.split('#')[0]; const f = files.get(u) || loose.get(u.split('?')[0]); return f && f.status < 400 ? f : null; };
    const full = (url, base) => { try { return new URL(url, base || document.baseURI).href; } catch (e) { return null; } };
    /** The blob: address for a saved file, or null if it was not saved. */
    function local(url, base) {
      if (typeof url !== 'string') url = String(url ?? '');
      if (!url || /^(data|blob|about|javascript|mailto):/i.test(url.trim())) return null;
      const at = full(url.trim(), base), f = at && known(at);
      if (!f) return null;
      if (!blobs.has(f.url)) {
        blobs.set(f.url, 'about:blank');            // in case a style sheet asks for itself
        const bytes = m.files.get(f.file), type = f.mime || '';
        let body = bytes;
        if (type.includes('css')) body = encode.encode(css(decode(bytes, f.charset), f.url));
        else if (/javascript|ecmascript/.test(type) || /\.m?js(\?|$)/.test(f.url)) body = encode.encode(code(decode(bytes, f.charset), f.url));
        const b = URL.createObjectURL(new Blob([body], { type: type.includes('css') ? 'text/css;charset=utf-8' : /javascript/.test(type) || /\.m?js(\?|$)/.test(f.url) ? 'text/javascript;charset=utf-8' : type }));
        blobs.set(f.url, b); names.set(b, f.url);
      }
      const hash = at.indexOf('#');
      return blobs.get(f.url) + (hash > 0 ? at.slice(hash) : '');
    }
    const css = (text, base) => text
      .replace(/url\(\s*(?:"([^"]*)"|'([^']*)'|([^)"']*))\s*\)/g, (all, a, b, c) => { const l = local(a ?? b ?? c, base); return l ? `url("${l}")` : all; })
      .replace(/(@import\s+)(?:"([^"]*)"|'([^']*)')/g, (all, i, a, b) => { const l = local(a ?? b, base); return l ? `${i}"${l}"` : all; });
    /** Modules name each other by relative addresses, which mean nothing to a blob:. */
    const code = (text, base) => {
      if (!/\bimport\b/.test(text)) return text;
      const b = JSON.stringify(base);
      return text.replace(/\bimport\.meta\.url\b/g, b)
        .replace(/(^|[^.\w$])import\s*\((?!\s*\))/g, `$1__elioImport(${b},`)
        .replace(/((?:^|[;\s}])(?:import|export)\s*[\w$*\s{},]*?from\s*|(?:^|[;\s}])import\s*)(["'])((?:\.{0,2}\/|https?:)[^"']+)\2/g, (all, i, q, u) => { const l = local(u, base); return l ? i + q + l + q : all; });
    };
    const set = (text, base) => {
      // Only sizes that were saved. If none was, src is used.
      const good = text.split(/,\s+|,(?=https?:|\/)/).map(c => c.trim().split(/\s+/)).map(([u, w]) => [local(u, base), w]).filter(([u]) => u);
      return good.map(([u, w]) => w ? u + ' ' + w : u).join(', ');
    };

    // ---- the page before it runs ----
    if (m.scripts) page = page.replace(/<noscript\b[\s\S]*?<\/noscript\s*>/gi, '');
    const doc = new DOMParser().parseFromString(page, 'text/html');
    const words = doc.body ? doc.body.cloneNode(true) : null;
    words?.querySelectorAll('script,style,template,svg').forEach(e => e.remove());
    const before = words ? words.textContent.replace(/\s+/g, ' ').trim().length : 0;
    const baseTag = doc.querySelector('base[href]'), base = baseTag ? new URL(baseTag.getAttribute('href'), address).href : address;
    doc.querySelectorAll('base,meta[http-equiv="content-security-policy" i],meta[http-equiv="refresh" i],link[rel~="preload"],link[rel~="modulepreload"],link[rel~="prefetch"],link[rel~="preconnect"],link[rel~="dns-prefetch"],link[rel~="manifest"]').forEach(e => e.remove());
    if (!m.scripts) doc.querySelectorAll('script').forEach(e => e.remove());
    fix(doc);
    for (const s of doc.querySelectorAll('script:not([src])')) {
      const type = (s.getAttribute('type') || '').toLowerCase();
      if (!type || type === 'module' || type.includes('javascript')) { if (/\bimport\b/.test(s.textContent)) s.textContent = code(s.textContent, base); }
    }
    for (const s of doc.querySelectorAll('style')) s.textContent = css(s.textContent, base);

    function fix(root) {
      const all = s => root.querySelectorAll(s);
      const swap = (e, name) => { const v = e.getAttribute(name), l = v && local(v, base); if (l) { put(e, name, l); return true; } return false; };
      for (const e of all('img,source,video,audio,input[type=image],embed,track')) {
        const had = swap(e, 'src'), ss = e.getAttribute('srcset');
        if (e.poster !== undefined) swap(e, 'poster');
        if (ss) {
          const l = ss.includes('blob:') ? ss : set(ss, base);
          if (l) put(e, 'srcset', l); else e.removeAttribute('srcset');
          // The picture was saved in one size only, and src names another one.
          if (l && !had && e.localName === 'img' && !(e.getAttribute('src') || '').startsWith('blob:')) put(e, 'src', l.split(' ')[0]);
        }
      }
      for (const e of all('picture > source')) if (!e.getAttribute('srcset')) e.remove();
      for (const e of all('script[src],link[href]')) { swap(e, e.localName === 'link' ? 'href' : 'src'); e.removeAttribute('integrity'); e.removeAttribute('crossorigin'); }
      for (const e of all('image,use')) { swap(e, 'href'); swap(e, 'xlink:href'); }
      for (const e of all('[style*="url("]')) { const v = e.getAttribute('style'), n = css(v, base); if (n !== v) put(e, 'style', n); }
      for (const e of all('iframe,object,frame')) {
        put(e, 'srcdoc', '<style>body{margin:0;height:100vh;display:grid;place-items:center;background:#8883;font:15px sans-serif;color:#777}</style>Only online');
        e.removeAttribute('src'); e.removeAttribute('data');
      }
    }

    // ---- while the page runs ----
    const quiet = (o, name, value) => { try { Object.defineProperty(o, name, value); } catch (e) { /* the page has to do without */ } };
    function memory() {
      const kept = new Map();
      return new Proxy({
        getItem: k => kept.has(String(k)) ? kept.get(String(k)) : null, setItem: (k, v) => { kept.set(String(k), String(v)); },
        removeItem: k => { kept.delete(String(k)); }, clear: () => kept.clear(), key: i => [...kept.keys()][i] ?? null, get length() { return kept.size; }
      }, { get: (t, k) => k in t ? t[k] : kept.get(String(k)), set: (t, k, v) => { kept.set(String(k), String(v)); return true; }, deleteProperty: (t, k) => { kept.delete(String(k)); return true; } });
    }
    quiet(window, '__elioFrame', { value: true });
    for (const s of ['localStorage', 'sessionStorage']) quiet(window, s, { value: memory(), configurable: true });
    quiet(Document.prototype, 'cookie', { get: () => '', set() {}, configurable: true });
    quiet(Document.prototype, 'referrer', { get: () => '', configurable: true });
    quiet(navigator, 'serviceWorker', { value: { addEventListener() {}, register: () => new Promise(() => {}), ready: new Promise(() => {}), getRegistrations: async () => [], getRegistration: async () => undefined, controller: null }, configurable: true });
    for (const f of ['pushState', 'replaceState']) history[f] = () => {};
    for (const n of ['RTCPeerConnection', 'webkitRTCPeerConnection', 'WebTransport']) quiet(window, n, { value: undefined });
    quiet(window, 'parent', { value: window }); quiet(window, 'frameElement', { value: null });
    window.open = () => null;
    navigator.sendBeacon = () => true;
    window.__elioImport = (from, to) => import(local(String(to), from) || full(String(to), from));

    const real = window.fetch.bind(window);
    window.fetch = async (what, how) => {
      const url = full(what instanceof Request ? what.url : String(what)), l = local(url), f = l && known(url);
      if (!l) throw new TypeError('Failed to fetch');
      const r = await real(l);
      const answer = new Response(await r.arrayBuffer(), { status: f.status === 204 ? 200 : f.status, headers: f.headers });
      quiet(answer, 'url', { value: url });
      return answer;
    };
    const open = XMLHttpRequest.prototype.open;
    XMLHttpRequest.prototype.open = function (how, url, ...rest) { return open.call(this, 'GET', local(url) || 'data:,', ...(rest.length ? [rest[0]] : [])); };
    XMLHttpRequest.prototype.setRequestHeader = () => {};
    const send = XMLHttpRequest.prototype.send;
    XMLHttpRequest.prototype.send = function () { return send.call(this); };

    // Scripts that add pictures, styles or more scripts.
    const watched = [[HTMLImageElement, 'src'], [HTMLImageElement, 'srcset'], [HTMLSourceElement, 'src'], [HTMLSourceElement, 'srcset'], [HTMLScriptElement, 'src'], [HTMLLinkElement, 'href'], [HTMLMediaElement, 'src'], [HTMLVideoElement, 'poster']];
    const changed = (name, v) => name === 'srcset' ? set(String(v), base) : local(v) || v;
    for (const [type, name] of watched) {
      const d = Object.getOwnPropertyDescriptor(type.prototype, name);
      Object.defineProperty(type.prototype, name, { ...d,
        get() { const v = d.get.call(this); return names.get(v) || v; },
        set(v) { d.set.call(this, changed(name, v)); } });
    }
    const cares = (e, name) => watched.some(([t, n]) => n === name && e instanceof t);
    Element.prototype.setAttribute = function (name, v) {
      const n = String(name).toLowerCase();
      if (n === 'integrity' || n === 'crossorigin' && !(this instanceof HTMLImageElement)) return;
      plainSet.call(this, name, cares(this, n) ? changed(n, v) : v);
    };
    Element.prototype.getAttribute = function (name) { const v = plainGet.call(this, name); return v && v.startsWith('blob:') ? names.get(v) || v : v; };
    for (const t of [HTMLScriptElement, HTMLLinkElement]) for (const n of ['integrity', 'crossOrigin']) quiet(t.prototype, n, { get: () => null, set() {}, configurable: true });
    const insert = CSSStyleSheet.prototype.insertRule;
    CSSStyleSheet.prototype.insertRule = function (rule, i) { return insert.call(this, css(String(rule), base), i); };

    document.open();
    // Opening the document again drops every listener, so they come after it.
    const layer = elioInk(port, { ink: m.ink, hidden: m.hidden, url: address });
    window.ElioApp = { layoutChanged: layer.place };
    new MutationObserver(list => {
      for (const c of list) {
        if (c.type === 'attributes') { const v = plainGet.call(c.target, 'style'); if (v?.includes('url(')) { const n = css(v, base); if (n !== v) put(c.target, 'style', n); } continue; }
        if (document.readyState === 'loading') continue;     // these came with the page and are done
        for (const n of c.addedNodes) {
          if (n.nodeType === 3 && n.parentNode?.localName === 'style') { const t = css(n.data, base); if (t !== n.data) n.data = t; }
          if (n.nodeType !== 1 || n.localName === 'elio-ink') continue;
          if (n.localName === 'style') { const t = css(n.textContent, base); if (t !== n.textContent) n.textContent = t; }
          else if (n.children.length || /^(iframe|object)$/.test(n.localName)) fix({ querySelectorAll: s => [...(n.matches(s) ? [n] : []), ...n.querySelectorAll(s)] });
        }
      }
    }).observe(document, { subtree: true, childList: true, attributes: true, attributeFilter: ['style'] });

    // A picture that was never saved leaves its space empty, without the broken picture sign.
    addEventListener('error', e => { if (e.target instanceof HTMLImageElement) e.target.style.setProperty('opacity', '0', 'important'); }, true);
    addEventListener('load', e => { if (e.target instanceof HTMLImageElement) e.target.style.removeProperty('opacity'); }, true);
    addEventListener('DOMContentLoaded', () => {
      layer.begin();
      if (m.look) __elio.show(m.look.find, m.look.word); else if (m.place) __elio.resume(m.place);
      // A page whose scripts insist on the internet can end up blank. Then it is shown as it arrived.
      if (m.scripts && before > 400) for (const t of [2500, 7000]) later(() => {
        const text = document.body ? document.body.innerText.replace(/\s+/g, ' ').trim().length : 0;
        if (text < before * .3) port.postMessage({ what: 'empty' });
      }, t);
    });
    const script = m.script.replace('__WIDTH__', String(innerWidth)).replace('__SCALE__', '1').replace(/<\/script/gi, '<\\/script');
    const start = `<base href="${base.replace(/&/g, '&amp;').replace(/"/g, '&quot;')}"><script>${script}<\/script>`;
    const html = doc.documentElement.outerHTML.replace(/<head[^>]*>/i, all => all + start);
    document.write((doc.compatMode === 'CSS1Compat' ? '<!doctype html>' : '') + html);
    document.close();
  }
  up.postMessage('elio-ready', '*');
})();
