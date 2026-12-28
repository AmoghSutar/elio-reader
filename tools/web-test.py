"""Opens the computer version in Chromium with a made-up Drive, and checks what a reader would see. Needs: pip install playwright pillow."""
import hashlib, http.server, io, json, math, pathlib, threading, zipfile
from PIL import Image
from playwright.sync_api import sync_playwright

DOCS = pathlib.Path(__file__).parent.parent / 'docs'
SITE = 'https://example.org/'
data = lambda x: x if isinstance(x, bytes) else (x if isinstance(x, str) else json.dumps(x)).encode()


class Server(http.server.SimpleHTTPRequestHandler):
    """Like GitHub Pages: static files that any origin may load."""
    extensions_map = {**http.server.SimpleHTTPRequestHandler.extensions_map, '.js': 'text/javascript', '.mjs': 'text/javascript'}
    def __init__(self, *a, **k): super().__init__(*a, directory=str(DOCS), **k)
    def end_headers(self): self.send_header('Access-Control-Allow-Origin', '*'); super().end_headers()
    def log_message(self, *a): pass


def saved(files):
    out, index = io.BytesIO(), []
    with zipfile.ZipFile(out, 'w', zipfile.ZIP_DEFLATED) as z:
        for n, (path, (body, mime)) in enumerate(files.items(), 1):
            z.writestr(f'f{n}', data(body))
            index.append(dict(url=SITE + path, file=f'f{n}', mime=mime, charset='utf-8' if 'text' in mime else None, status=200, headers={}))
        z.writestr('index.json', json.dumps(dict(format=1, url=SITE, title='T', width=1000, savedAt=1, files=index)))
    return out.getvalue()


def stroke(x, y, marker=False, anchor=None):
    points = []
    for i in range(80): points += [x + i * 3, y + (0 if marker else 18 * math.sin(i / 6)), .5 + .5 * abs(math.sin(i / 20)), i * 6]
    s = dict(color=-8960 if marker else -65536, size=22 if marker else 2.6, points=points)
    if marker: s['highlighter'] = True
    if anchor: s['anchor'] = anchor
    return s


words = 'The quick brown fox jumps over the lazy dog and keeps on reading. ' * 6
paragraphs = ''.join(f'<p id="p{i}">Paragraph {i}. {words}</p>' for i in range(40))
page = f'''<!doctype html><html><head><title>T</title><noscript><img src="https://tracker.example/x"></noscript>
<link rel="stylesheet" href="/a/style.css" integrity="sha256-x" crossorigin><script src="/a/classic.js"></script><script type="module" src="/a/mod.js"></script></head>
<body><h1>Hello</h1><img id="i" srcset="/a/pic.jpg 400w, /a/missing.jpg 900w" src="/a/missing.jpg" width="300"><div id="bg"></div><div id="mod"></div><div id="got"></div>
<a id="out" href="/elsewhere">out</a> <a id="in" href="#p20">in</a>{paragraphs}</body></html>'''
files = {
    '': (page, 'text/html'), 'a/pic.jpg': ((DOCS / 'home.jpg').read_bytes(), 'image/jpeg'), 'a/f.woff2': ((DOCS / 'display.woff2').read_bytes(), 'font/woff2'),
    'a/style.css': ('@font-face{font-family:F;src:url(f.woff2)}h1{font-family:F}#bg{height:60px;background:url("../a/pic.jpg")}', 'text/css'),
    'a/classic.js': ('''document.addEventListener('DOMContentLoaded', () => {
        localStorage.setItem('a', 'b'); const s = document.createElement('script'); s.src = '/a/chunk.js'; document.head.append(s);
        fetch('/a/data.json').then(r => r.json()).then(j => { document.getElementById('got').textContent = j.ok; });
        fetch('https://evil.example/').catch(() => { window.blocked = true; });
        try { window.leak = top.sessionStorage.elioToken; } catch (e) { window.leak = 'denied'; } });''', 'text/javascript'),
    'a/chunk.js': ('window.chunk = document.currentScript.src', 'text/javascript'), 'a/data.json': ('{"ok":"fetched"}', 'application/json'),
    'a/mod.js': ('import { x } from "./dep.js"; const y = await import("./dep2.js"); document.getElementById("mod").textContent = "module " + (x + y.z)', 'text/javascript'),
    'a/dep.js': ('export const x = 1', 'text/javascript'), 'a/dep2.js': ('export const z = 2', 'text/javascript')}
blank = {**files, '': (page.replace('</head>', '<script>addEventListener("load", () => { document.body.textContent = ""; })</script></head>'), 'text/html')}
held = dict(text=f'Paragraph 5. {words}'[:80], n=0, x=8, y=100)
ink = dict(format=2, url=SITE, layoutWidth=1000, strokes=[stroke(60, 115, True, held), stroke(300, 60)],
           notes=[dict(comment=True, x=700, y=100, color=-1, text='A <b>comment</b>'), dict(comment=False, x=500, y=80, color=-65536, text='Typed')])

listing, bodies = [], {}
def add(key, part, body):
    body = data(body); bodies[f'{key}-{part}'] = body
    listing.append(dict(id=f'{key}-{part}', size=str(len(body)), md5Checksum=hashlib.md5(body).hexdigest(), createdTime='1', appProperties=dict(elio='1', key=key, part=part, version='1')))
def meta(url, title, kind='web'):
    return dict(url=url, aliases=[], kind=kind, title=title, added=1, opened=2, favourite=False, status='READING', groups=['Study'], progress=.3, place=None, width=1000)
made = []
def drive(route):
    r, free = route.request, {'Access-Control-Allow-Origin': '*', 'Access-Control-Allow-Headers': '*, authorization', 'Access-Control-Allow-Methods': '*'}
    if r.method == 'OPTIONS': return route.fulfill(status=200, headers=free)
    if '/upload/' in r.url and r.method == 'POST' and 'multipart' in r.url:
        raw, mark = r.post_data_buffer, r.headers['content-type'].split('boundary=')[1].encode()
        parts = raw.split(b'--' + mark)
        about, body = json.loads(parts[1].split(b'\r\n\r\n', 1)[1]), parts[2].split(b'\r\n\r\n', 1)[1][:-2]
        made.append((about, body))
        if 'appProperties' not in about: return route.fulfill(json=dict(id='google-doc'), headers=free)
        p = about['appProperties']; assert about['parents'] == ['folder']
        add(p['key'], p['part'], body)
        return route.fulfill(json=listing[-1], headers=free)
    if r.method == 'DELETE': assert r.url.endswith('/files/google-doc'), 'only its own helper document may be deleted'; return route.fulfill(status=204, headers=free)
    assert r.method == 'GET', f'the computer version may only read and add, but asked for {r.method} {r.url}'
    if '/export' in r.url: return route.fulfill(body=b'%PDF-1.4 converted', headers=free)
    if 'google-apps.folder' in r.url: return route.fulfill(json=dict(files=[dict(id='folder', createdTime='1')]), headers=free)
    if '/about' in r.url: return route.fulfill(json=dict(user=dict(emailAddress='me@example.org'), storageQuota={}), headers=free)
    if 'alt=media' in r.url: return route.fulfill(body=bodies[r.url.split('/files/')[1].split('?')[0]], headers=free)
    route.fulfill(json=dict(files=listing), headers=free)


server = http.server.ThreadingHTTPServer(('127.0.0.1', 0), Server)
threading.Thread(target=server.serve_forever, daemon=True).start()
with sync_playwright() as p:
    browser = p.chromium.launch()
    paper = browser.new_page(); paper.set_content(paragraphs); pdf = paper.pdf(); paper.close()
    add('library', 'groups', [dict(name='Study', colour='lime')])
    add('aa', 'meta', meta(SITE, 'Saved page')); add('aa', 'copy', saved(files)); add('aa', 'ink', ink)
    add('bb', 'meta', meta('https://d' + 'a' * 32 + '.elio.local/', 'A document', 'doc')); add('bb', 'view', pdf); add('bb', 'ink', {**ink, 'strokes': [stroke(100, 400, True)], 'layoutWidth': 900})
    add('cc', 'meta', meta(SITE + 'x', 'Only a link')); add('dd', 'meta', dict(url='x', removedAt=3))
    add('ee', 'meta', meta(SITE + '?e', 'Blanks itself')); add('ee', 'copy', saved(blank))

    context = browser.new_context(viewport=dict(width=1400, height=850)); web = context.new_page()
    context.route('https://www.googleapis.com/**', drive)
    outside = []
    context.on('request', lambda r: outside.append(r.url) if not r.url.startswith(('http://127.0.0.1', 'blob:', 'data:', 'https://www.googleapis.com')) else None)
    home = f'http://127.0.0.1:{server.server_port}/app/'
    web.goto(home); web.wait_for_selector('#welcome:has-text("Continue with Google")')
    web.goto(home + '#access_token=stolen&state=wrong&expires_in=9'); web.reload()
    assert not web.evaluate('sessionStorage.elioToken'), 'a pass nobody asked for was accepted'
    web.evaluate("sessionStorage.elioToken = 'secret'; sessionStorage.elioUntil = Date.now() + 9e6; localStorage.elioEmail = 'me@example.org'")
    web.reload(); web.wait_for_selector('.card'); assert web.locator('.card').count() == 4, 'removed items must not show'

    def read(name):
        web.click(f'.card:has-text("{name}") .open'); web.wait_for_timeout(3000)
        return web.frames[-1]
    def yellow():
        shot = Image.open(io.BytesIO(web.screenshot())).convert('RGB').tobytes()
        return sum(1 for i in range(0, len(shot), 3) if shot[i] > 200 and shot[i + 1] > 180 and shot[i + 2] < 60)

    page_frame = read('Saved page')
    seen = page_frame.evaluate('''() => ({ mod: mod.textContent, got: got.textContent, chunk, blocked: window.blocked, leak, width: innerWidth,
        picture: i.naturalWidth > 0, font: document.fonts.check('60px F'), back: getComputedStyle(bg).backgroundImage.startsWith('url("blob:') })''')
    assert seen == dict(mod='module 3', got='fetched', chunk=SITE + 'a/chunk.js', blocked=True, leak='denied', width=1000, picture=True, font=True, back=True), seen
    assert not outside, f'a saved page reached the internet: {outside}'
    page_frame.evaluate('p5.scrollIntoView({ block: "center" })'); web.wait_for_timeout(400)
    assert yellow() > 1000, 'the highlighter did not follow its paragraph'
    web.click('#ink'); web.wait_for_timeout(300); assert yellow() == 0, 'notes did not hide'; web.click('#ink')
    page_frame.click('#out'); web.wait_for_selector('#link:has-text("example.org/elsewhere")')
    page_frame.click('#in'); web.wait_for_timeout(300); assert abs(page_frame.evaluate('p20.getBoundingClientRect().top')) < 2
    web.keyboard.press('Escape'); web.wait_for_selector('#home', state='visible')
    document = read('A document'); assert 'Paragraph 3.' in document.inner_text('body') and yellow() > 1000
    web.click('#back'); web.wait_for_selector('#home', state='visible')
    web.click('.card:has-text("Only a link") .open'); web.wait_for_selector('#note:has-text("Not saved yet")'); web.click('#back')
    read('Blanks itself'); web.wait_for_timeout(2500); assert len(web.frames[-1].inner_text('body')) > 5000, 'a page that blanks itself must be shown without scripts'
    web.reload(); web.wait_for_selector('#paper iframe'); web.click('#back')
    # Adding: a file into a group, the same file again, a Word file, a link from the bookmark, and something removed before.
    web.click('#add'); web.click('#sheet .row:has-text("Study")')
    with web.expect_file_chooser() as pick: web.click('text=Choose files')
    pick.value.set_files([dict(name='Lecture 1.pdf', mimeType='application/pdf', buffer=pdf), dict(name='Plan.docx', mimeType='', buffer=b'word'), dict(name='x.zip', mimeType='', buffer=b'zip')])
    web.wait_for_selector('.card:has-text("Lecture 1")'); web.wait_for_selector('.card:has-text("Plan")'); web.wait_for_timeout(1500)
    described = [json.loads(b) for a, b in made if a.get('appProperties', {}).get('part') == 'meta']
    url = 'https://d' + hashlib.sha256(pdf).hexdigest()[:32] + '.elio.local/'
    assert described[0]['url'] == url and described[0]['groups'] == ['Study'] and described[0]['doc']['size'] == len(pdf)
    assert [a['appProperties']['part'] for a, b in made if 'appProperties' in a] == ['doc', 'meta', 'doc', 'meta', 'view'], made
    assert made[0][0]['appProperties']['key'] == hashlib.sha256(url.encode()).hexdigest()[:32] and made[0][1] == pdf
    before = len(made)
    web.click('#add')
    with web.expect_file_chooser() as pick: web.click('text=Choose files')
    pick.value.set_files([dict(name='Copy.pdf', mimeType='', buffer=pdf)]); web.wait_for_selector('#toast.on:has-text("Already in your library")'); assert len(made) == before
    lecture = read('Lecture 1'); assert 'Paragraph 3.' in lecture.inner_text('body'); web.click('#back')
    web.evaluate("location.hash = '#add?url=' + encodeURIComponent('https://news.example/a?b=1#part') + '&title=' + encodeURIComponent('A & B')")
    web.wait_for_selector('#sheet:has-text("A & B")'); web.click('#sheet .big.main'); web.wait_for_selector('.card:has-text("A & B"):has-text("waiting for your phone")')
    link = json.loads(made[-1][1]); assert link['url'] == 'https://news.example/a?b=1' and link['wanted'] is True, link
    listing[:] = [f for f in listing if f['appProperties']['key'] != 'dd']
    gone = hashlib.sha256(b'https://gone.example/').hexdigest()[:32]; add(gone, 'meta', dict(url='https://gone.example/', removedAt=5))
    web.reload(); web.wait_for_selector('.card'); web.fill('#search', 'https://gone.example'); web.press('#search', 'Enter'); web.click('#sheet .big.main')
    web.wait_for_selector('.card:has-text("gone.example")'); web.reload(); web.wait_for_selector('.card:has-text("gone.example")')
    web.click('#add'); web.wait_for_timeout(300); web.screenshot(path='/tmp/add.png'); href = web.get_attribute('#sheet a.drag', 'href'); web.keyboard.press('Escape')
    other = context.new_page(); context.route('https://shop.example/**', lambda r: r.fulfill(body='<title>Shop 1</title>', content_type='text/html')); other.goto('https://shop.example/x')
    with other.expect_popup() as up: other.evaluate(href.replace('javascript:', '', 1))
    assert '#add?url=https%3A%2F%2Fshop.example%2Fx&title=Shop%201' in up.value.url, up.value.url
    up.value.close(); other.close()
    web.click('#account'); web.click('text=Sign out'); web.wait_for_selector('#welcome:has-text("Continue with Google")')
    assert web.evaluate('caches.keys().then(k => k.length)') == 0 and not web.evaluate('sessionStorage.elioToken || localStorage.elioEmail')
    browser.close()
print('The computer version works.')
