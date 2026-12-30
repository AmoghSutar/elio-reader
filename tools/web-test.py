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

def epub(locked=False):
    out = io.BytesIO()
    with zipfile.ZipFile(out, 'w', zipfile.ZIP_DEFLATED) as z:
        z.writestr('mimetype', 'application/epub+zip')
        z.writestr('META-INF/container.xml', '<container xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles><rootfile full-path="OEBPS/b.opf"/></rootfiles></container>')
        if locked: z.writestr('META-INF/encryption.xml', '<encryption xmlns:e="http://www.w3.org/2001/04/xmlenc#"><e:EncryptedData><e:EncryptionMethod Algorithm="http://www.w3.org/2001/04/xmlenc#aes128-cbc"/></e:EncryptedData></encryption>')
        z.writestr('OEBPS/b.opf', '<package xmlns="http://www.idpf.org/2007/opf"><metadata xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:title>The Garden</dc:title><dc:language>en</dc:language></metadata><manifest>'
            '<item id="n" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/><item id="s" href="s.css" media-type="text/css"/><item id="p" href="my%20pic.jpg" media-type="image/jpeg"/>'
            + ''.join(f'<item id="c{i}" href="t/c{i}.xhtml" media-type="application/xhtml+xml"/>' for i in range(3)) + '</manifest><spine>' + ''.join(f'<itemref idref="c{i}"/>' for i in range(3)) + '</spine></package>')
        z.writestr('OEBPS/nav.xhtml', '<html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops"><body><nav epub:type="toc"><ol>' + ''.join(f'<li><a href="t/c{i}.xhtml#h">Chapter {i}</a></li>' for i in range(3)) + '</ol></nav></body></html>')
        z.writestr('OEBPS/s.css', 'body{color:rgb(20,30,40);font-size:9px} h1{font-size:32px;color:rgb(200,0,0)} p.a:first-child{font-weight:bold}')
        z.writestr('OEBPS/my pic.jpg', (DOCS / 'home.jpg').read_bytes())
        for i in range(3): z.writestr(f'OEBPS/t/c{i}.xhtml', f'<html xmlns="http://www.w3.org/1999/xhtml"><head><link rel="stylesheet" href="../s.css"/></head><body onload="top.x=1"><h1 id="h">Chapter {i}</h1><script>window.bad=1</script><img src="../my%20pic.jpg" onerror="window.bad=1" width="200"/><p><a href="c2.xhtml#h">to the end</a></p>'
            + ''.join(f'<p>Chapter {i}, paragraph {j}. {words}</p>' for j in range(30)) + '</body></html>')
    return out.getvalue()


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
    add('library', 'groups', [dict(name='Study', colour='lime', folders=[dict(name='Control Theory'), dict(name='Data Science')])])
    add('aa', 'meta', meta(SITE, 'Saved page')); add('aa', 'copy', saved(files)); add('aa', 'ink', ink)
    add('bb', 'meta', meta('https://d' + 'a' * 32 + '.elio.local/', 'A document', 'doc')); add('bb', 'view', pdf); add('bb', 'ink', {**ink, 'strokes': [stroke(100, 400, True)], 'layoutWidth': 900})
    add('cc', 'meta', meta(SITE + 'x', 'Only a link')); add('dd', 'meta', dict(url='x', removedAt=3))
    add('ee', 'meta', meta(SITE + '?e', 'Blanks itself')); add('ee', 'copy', saved(blank))

    context = browser.new_context(viewport=dict(width=1400, height=850)); web = context.new_page()
    context.route('https://www.googleapis.com/**', drive)
    outside = []
    context.on('request', lambda r: outside.append(r.url) if not r.url.startswith(('http://127.0.0.1', 'blob:', 'data:', 'https://www.googleapis.com')) else None)
    def again():
        web.reload(); web.evaluate("(tab = 'all', draw(true))")
    home = f'http://127.0.0.1:{server.server_port}/app/'
    web.goto(home); web.wait_for_selector('#welcome:has-text("Continue with Google")')
    web.goto(home + '#access_token=stolen&state=wrong&expires_in=9'); web.reload()
    assert not web.evaluate('sessionStorage.elioToken'), 'a pass nobody asked for was accepted'
    web.evaluate("sessionStorage.elioToken = 'secret'; sessionStorage.elioUntil = Date.now() + 9e6; localStorage.elioEmail = 'me@example.org'")
    again(); web.wait_for_selector('.card'); assert web.locator('.card').count() == 4, 'removed items must not show'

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
    again(); web.wait_for_selector('#paper iframe'); web.click('#back')
    # A book: chapters, contents, its own style, and ink that stays on its word at another text size.
    add('b1', 'meta', meta('https://d' + 'c' * 32 + '.elio.local/', 'The Garden', 'book')); add('b1', 'doc', epub())
    add('b2', 'meta', meta('https://d' + 'd' * 32 + '.elio.local/', 'Locked', 'book')); add('b2', 'doc', epub(locked=True))
    word = 40; add('b1', 'ink', dict(format=2, url='x', layoutWidth=1000, notes=[], strokes=[dict(color=-8960, size=30, highlighter=True, anchor=dict(text=f'w:{word}@20', n=0, x=100, y=200), points=[100, 215, .5, 0, 180, 215, .5, 90])]))
    again(); web.wait_for_selector('.card:has-text("The Garden")')
    book = read('The Garden')
    look = book.evaluate('[getComputedStyle(document.querySelector("h1")).color, getComputedStyle(document.querySelector("h1")).fontSize, getComputedStyle(document.querySelector("p")).fontSize, window.bad ?? 0, document.querySelector("img").naturalWidth > 0]')
    assert look == ['rgb(200, 0, 0)', '40px', '20px', 0, True], look
    word_now = lambda: book.evaluate("() => { const [x, y, k] = __elio.locate([{ text: 'w:%d@20' }])[0]; return [x - scrollX, y - scrollY, k]; }" % word)
    def patch():
        shot = Image.open(io.BytesIO(web.screenshot())).convert('RGB')
        hits = [(x, y) for y in range(62, shot.height) for x in range(0, shot.width, 2) if (lambda c: abs(c[0] - 255) + abs(c[1] - 221) + c[2] < 24)(shot.getpixel((x, y)))]
        assert hits, 'the highlight is not on the screen'
        return min(h[0] for h in hits), min(h[1] for h in hits), max(h[0] for h in hits)
    first, box = patch(), word_now(); assert abs(first[0] - box[0]) < 12 and abs(first[1] - 60 - box[1]) < 6 and box[2] == 1, (first, box)
    for _ in range(5): web.click('#bigger')
    web.wait_for_timeout(500); larger, box = patch(), word_now()
    assert abs(larger[0] - box[0]) < 16 and abs(larger[1] - 60 - box[1]) < 8 and box[2] == 1.5 and (larger[2] - larger[0]) / (first[2] - first[0]) > 1.35, (first, larger, box)
    marked = book.evaluate("() => { const p = document.querySelectorAll('#c0 p')[3], r = p.getClientRects()[0], y = r.top + scrollY + 20; return __elio.words([[r.left + 5, y], [r.left + r.width / 2, y]]).map(w => w.text); }")
    assert len(marked) > 3 and all(int(b[2:].split('@')[0]) == int(a[2:].split('@')[0]) + 1 for a, b in zip(marked, marked[1:])), marked
    web.click('#chapters'); web.screenshot(path='/tmp/book.png'); web.click('#contents button:has-text("Chapter 2")'); web.wait_for_timeout(300)
    assert abs(book.evaluate('document.getElementById("c2-h").getBoundingClientRect().top')) < 3
    web.click('#back'); assert 'copy protected' in read('Locked').inner_text('body'); web.click('#back')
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
    again(); web.wait_for_selector('.card'); web.fill('#search', 'https://gone.example'); web.press('#search', 'Enter'); web.click('#sheet .big.main')
    web.wait_for_selector('.card:has-text("gone.example")'); again(); web.wait_for_selector('.card:has-text("gone.example")')
    web.click('#add'); web.wait_for_timeout(300); web.screenshot(path='/tmp/add.png'); href = web.get_attribute('#sheet a.drag', 'href'); web.keyboard.press('Escape')
    other = context.new_page(); context.route('https://shop.example/**', lambda r: r.fulfill(body='<title>Shop 1</title>', content_type='text/html')); other.goto('https://shop.example/x')
    with other.expect_popup() as up: other.evaluate(href.replace('javascript:', '', 1))
    assert '#add?url=https%3A%2F%2Fshop.example%2Fx&title=Shop%201' in up.value.url, up.value.url
    up.value.close(); other.close()
    # A folder: numbers count as numbers, and what is added there belongs there.
    for i, n in enumerate((10, 2, 1)): add(f'f{i}', 'meta', {**meta(f'https://d{i:032x}.elio.local/', f'Lecture {n}', 'pdf'), 'groups': ['Study'], 'folders': {'Study': 'Control Theory'}, 'status': 'FINISHED' if n == 1 else 'TO_READ', 'finishedAt': 9 if n == 1 else 0})
    web.reload(); web.wait_for_selector('.group:has-text("Study")'); web.click('.group:has-text("Study")'); web.wait_for_selector('.folder:has-text("3 items · 1 finished")')
    web.click('.folder:has-text("Control Theory")'); web.wait_for_selector('.line')
    assert web.locator('.line h3').all_text_contents() == ['Lecture 1', 'Lecture 2', 'Lecture 10'], web.locator('.line h3').all_text_contents()
    web.click('.pill:has-text("Name")'); web.click('#sheet .row:has-text("Date added")'); web.screenshot(path='/tmp/folder.png')
    web.click('#add'); web.fill('#sheet input[type=url]', 'https://news.example/in-folder'); web.click('#sheet button:has-text("Save link")'); web.wait_for_selector('.line:has-text("in-folder")')
    link = json.loads(made[-1][1]); assert link['groups'] == ['Study'] and link['folders'] == {'Study': 'Control Theory'}, link
    web.keyboard.press('Escape'); assert web.locator('.folder').count() == 2; web.click('.badge'); web.wait_for_selector('.groups')
    # Words inside items, from the text the devices put on Drive, and typed notes.
    add('b1', 'text', '\n'.join(f'Chapter {i}, paragraph {j}. {words}' for i in range(3) for j in range(30)))
    add('bb', 'text', 'first page\fsecond page with zebra stripes\fthird')
    again(); web.wait_for_selector('.card'); web.fill('#search', 'chapter 2, paragraph 17'); web.wait_for_selector('.found button:has-text("The Garden")'); web.click('.found button')
    web.wait_for_timeout(2500); f = web.frames[-1]
    where = f.evaluate("(() => { const p = [...document.querySelectorAll('p')].find(p => p.textContent.startsWith('Chapter 2, paragraph 17.')); return p.getBoundingClientRect().top / innerHeight; })()"); assert .2 < where < .5, where
    web.click('#back'); web.fill('#search', 'zebra'); web.wait_for_selector('.found small:has-text("page 2")'); web.screenshot(path='/tmp/found.png'); web.fill('#search', 'from'); web.fill('#search', '')
    web.click('#account'); web.click('text=Sign out'); web.wait_for_selector('#welcome:has-text("Continue with Google")')
    assert web.evaluate('caches.keys().then(k => k.length)') == 0 and not web.evaluate('sessionStorage.elioToken || localStorage.elioEmail')
    browser.close()
print('The computer version works.')
