package io.github.amoghsutar.elio

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.util.Collections
import kotlin.concurrent.thread
import kotlin.random.Random

/** A stand-in for Google Drive that lives in memory. */
class FakeDrive : Remote {
    class Stored(val file: RemoteFile, val body: ByteArray)
    val files = LinkedHashMap<String, Stored>()
    var writes = 0
    var failAfter = Int.MAX_VALUE
    private var n = 0
    private fun write() { if (++writes > failAfter) throw java.io.IOException("connection lost") }
    override fun list() = files.values.map { it.file }.reversed()
    override fun read(file: RemoteFile) = files.getValue(file.id).body
    override fun download(file: RemoteFile, to: File) = to.writeBytes(read(file))
    override fun create(key: String, part: String, version: Long, body: File): RemoteFile {
        write()
        val f = RemoteFile("id${++n}", key, part, version, SyncEngine.md5(body), "2027-01-01T00:00:%05d".format(n))
        files[f.id] = Stored(f, body.readBytes())
        return f
    }
    override fun update(file: RemoteFile, version: Long, body: File): RemoteFile {
        write()
        val f = file.copy(version = version, md5 = SyncEngine.md5(body))
        files[f.id] = Stored(f, body.readBytes())
        return f
    }
    override fun trash(file: RemoteFile) { files.remove(file.id) }
    override fun convert(source: File, name: String, mime: String, kind: String, to: File) {
        if ("protected" in name) throw SyncEngine.ConversionRefused("no")
        to.writeText("%PDF- made from " + source.readText())
    }
}

class SyncTest {
    @get:Rule val temp = TemporaryFolder()

    private inner class Device(name: String, val drive: Remote) {
        val root: File = temp.newFolder(name)
        val ink = InkStore(File(root, "ink"))
        val library = Library(File(root, "library.json"), File(root, "pages")).apply { load(ink, 0) }
        val files = DeviceFiles(library, ink, root)
        fun sync() = SyncEngine(files, drive, File(root, "sync")).also { it.run(large = true) }
        fun page(url: String, now: Long, edit: Page.() -> Unit = {}) = library.add(url, now).apply { edit(); changedAt = now }
        fun marks(url: String) = ink.load(url)?.marks.orEmpty()
        fun write(url: String, now: Long, width: Int = 800, edit: (MutableList<Mark>) -> Unit) {
            val doc = ink.load(url) ?: InkDocument(url, width)
            edit(doc.marks)
            ink.save(url, doc.toJson())
            library.find(url)!!.apply { notes = doc.marks.size; notedAt = now }
        }
        fun copy(url: String, text: String, version: Long) {
            val p = library.find(url)!!
            val f = File(root, "pages/${p.key}").apply { deleteRecursively(); mkdirs() }
            File(f, "index.json").writeText("{}"); File(f, "f1").writeText(text)
            p.savedAt = version
        }
        /** Everything that should be the same on all devices. */
        fun view() = library.pages.sortedBy { it.url }.joinToString("\n") { p ->
            listOf(p.url, p.title, p.favourite, p.status, p.groups.sorted(), p.progress, p.place, p.opened, p.notes, p.savedAt, p.coverAt,
                marks(p.url).map(InkDocument::identity).sorted(), ink.load(p.url)?.layoutWidth,
                File(root, "pages/${p.key}/f1").takeIf { it.exists() }?.readText()).toString()
        } + library.groups.sortedBy { it.name } + files.profile
        fun avatar(emoji: String, now: Long) { files.profile = JSONObject().put("emoji", emoji).put("colour", "sky").put("at", now) }
    }

    private val u = "https://x.org/"
    private fun note(text: String, anchor: Anchor? = null) = Note(true, 1.5f, 2.25f, -1, text, anchor)

    @Test fun wordsTravelAndHighlightsCountOnce() {
        val drive = FakeDrive()
        val a = Device("a", drive); val b = Device("b", drive)
        a.page(u, 5); File(a.root, "text").mkdirs(); File(a.root, "text/${InkStore.nameFor(u)}.txt").writeText("Seeds wait\nunder the snow until\u000cthe second page")
        a.sync(); b.sync()
        val index = TextIndex(File(b.root, "text"))
        val hit = index.find("the  SNOW until", listOf(InkStore.nameFor(u))) { "" }.single()
        assertEquals(listOf("under ", "the snow until", "", 1), listOf(hit.before, hit.match, hit.after, hit.page))
        assertEquals(2, index.find("second", listOf(InkStore.nameFor(u))) { "my own words" }.single().page)
        assertEquals(0, index.find("own words", listOf(InkStore.nameFor(u))) { "my own words" }.single().page)
        assertTrue(index.find("winter", listOf(InkStore.nameFor(u))) { "" }.isEmpty())
        fun word(n: Int) = InkStroke(-1, 20f, listOf(InkPoint(n.toFloat(), 1f, .5f, 0)), Anchor("w:$n@20", 0, 1f, 2f), highlighter = true)
        assertEquals(3, InkDocument(u, 1, mutableListOf(word(4), word(5), word(6), word(9), note("x"))).count)
        a.library.remove(a.library.find(u)!!, 9); a.sync(); b.sync()
        assertFalse(File(b.root, "text/${InkStore.nameFor(u)}.txt").exists()); assertEquals(0, drive.files.values.count { it.file.part == "text" })
    }

    @Test fun epubDetails() {
        val f = temp.newFile("b.epub")
        java.util.zip.ZipOutputStream(f.outputStream()).use { z -> for ((n, t) in mapOf("META-INF/container.xml" to "<rootfile full-path='a/b.opf'/>",
            "a/b.opf" to "<opf:package><dc:title id='t'>Tom &amp; J&#246;rg</dc:title><opf:item id='i' href='../img/c%20c.png' media-type='image/png' properties='cover-image'/><opf:item href='x.xhtml' id='x' media-type='application/xhtml+xml'/><opf:itemref idref='x'/></opf:package>",
            "img/c c.png" to "PIC", "a/x.xhtml" to "<html><head><title>no</title></head><body><p>One <b>two</b>&nbsp;three</p><p>Four</p></body></html>")) { z.putNextEntry(java.util.zip.ZipEntry(n)); z.write(t.toByteArray()); z.closeEntry() } }
        Epub(f).run { check(); assertEquals("Tom & Jörg", title()); assertEquals("PIC", String(cover()!!)); assertEquals("One two three\nFour", text()) }
    }

    /** What docs/app/add.js uploads must be understood, and saved by a device exactly once. */
    @Test fun addedOnAComputer() {
        val drive = FakeDrive()
        val a = Device("a", drive); val b = Device("b", drive)
        a.sync(); b.sync()
        val key = InkStore.nameFor(u)
        fun put(part: String, version: Long, text: String) = drive.create(key, part, version, temp.newFile().apply { writeText(text) })
        put("meta", 0, """{"url":"$u","aliases":[],"kind":"web","title":"X","renamed":false,"added":50,"opened":0,"favourite":false,"status":"TO_READ","groups":["Study"],"progress":0,"width":0,"changedAt":50,"notedAt":0,"wanted":true}""")
        a.sync()
        assertTrue(a.library.find(u)!!.wanted && "Study" in a.library.find(u)!!.groups)
        a.copy(u, "page", 60); a.library.find(u)!!.apply { wanted = false; changedAt = 60 }
        a.sync(); b.sync()
        assertFalse(b.library.find(u)!!.wanted)
        assertEquals(a.view(), b.view())
        // Removed on a device, then added again on the computer: a second description next to the tombstone.
        a.library.remove(a.library.find(u)!!, 70); a.sync(); b.sync()
        assertNull(b.library.find(u))
        put("meta", 0, """{"url":"$u","aliases":[],"kind":"web","title":"Again","added":80,"changedAt":80,"wanted":true}""")
        b.sync(); a.sync()
        assertEquals("Again", a.library.find(u)?.title); assertEquals(a.view(), b.view())
        assertEquals(1, drive.files.values.count { it.file.part == "meta" })
    }

    @Test fun aNewDeviceGetsEverything() {
        val drive = FakeDrive()
        val a = Device("a", drive); val b = Device("b", drive)
        a.page(u, 5) { title = "X"; favourite = true; groups += "Study"; progress = .42; place = "{\"y\":3}"; opened = 6 }
        a.write(u, 7) { it += note("hello", Anchor("P", 0, 1f, 2f)); it += InkStroke(-2, 22f, listOf(InkPoint(.1f, .2f, .3f, 4)), highlighter = true) }
        a.copy(u, "page body", 9)
        a.library.editGroup(null, "Robots", "sky", 5, cover = "tech")
        a.avatar("🦊", 5)
        File(a.root, "covers").mkdirs(); File(a.root, "covers/${InkStore.nameFor(u)}.jpg").writeText("jpg"); a.library.find(u)!!.coverAt = 11
        a.sync(); b.sync()
        assertEquals(a.view(), b.view())
        assertEquals("page body", File(b.root, "pages/${InkStore.nameFor(u)}/f1").readText())
        assertEquals("P", b.marks(u).single { it is Note }.anchor!!.text)
        assertEquals("tech", b.library.groups.single { it.name == "Robots" }.cover)
        assertEquals("🦊", b.files.profile!!.getString("emoji"))
        b.avatar("🤖", 9); b.sync(); a.sync()
        assertEquals("the latest avatar wins", "🤖", a.files.profile!!.getString("emoji"))
        // Nothing changed, so nothing may be uploaded any more.
        val before = drive.writes
        repeat(3) { a.sync(); b.sync() }
        assertEquals("quiet when nothing changed", before, drive.writes)
        assertFalse(b.sync().changedHere)
    }

    @Test fun notesFromBothDevicesAreKept() {
        val drive = FakeDrive(); val a = Device("a", drive); val b = Device("b", drive)
        a.page(u, 1); a.write(u, 2) { it += note("one"); it += note("two") }
        a.sync(); b.sync()
        a.write(u, 3) { it += note("from a"); it.removeAll { m -> (m as Note).text == "one" } }
        b.write(u, 4) { it += note("from b") }
        a.sync(); b.sync(); a.sync()
        assertEquals(setOf("two", "from a", "from b"), a.marks(u).map { (it as Note).text }.toSet())
        assertEquals(a.view(), b.view())
    }

    @Test fun deletingTravelsButNeverBeatsNewerNotes() {
        val drive = FakeDrive(); val a = Device("a", drive); val b = Device("b", drive)
        a.page(u, 1); a.write(u, 2) { it += note("n") }; a.copy(u, "c", 3); a.page("https://y.org/", 1)
        a.sync(); b.sync()
        a.library.remove(a.library.find(u)!!, 10); a.sync(); b.sync()
        assertNull(b.library.find(u)); assertTrue(b.marks(u).isEmpty())
        assertTrue("only the marker is left on Drive", drive.files.values.none { it.file.key == InkStore.nameFor(u) && it.file.part != "meta" })
        assertNotNull(b.library.find("https://y.org/"))
        // Deleted on one device, written on afterwards on the other: the page stays.
        a.library.remove(a.library.find("https://y.org/")!!, 20)
        b.write("https://y.org/", 30) { it += note("still using this") }
        a.sync(); b.sync(); a.sync()
        assertEquals("still using this", (a.marks("https://y.org/").single() as Note).text)
        assertEquals(a.view(), b.view())
        // Adding a deleted page again works.
        b.page(u, 40) { title = "back" }; b.sync(); a.sync()
        assertEquals("back", a.library.find(u)!!.title)
    }

    @Test fun twoDevicesStartingAtOnceLeaveNoDuplicates() {
        val drive = FakeDrive(); val a = Device("a", drive); val b = Device("b", drive)
        a.page(u, 1) { title = "X" }; a.write(u, 2) { it += note("a") }
        b.page(u, 1) { title = "X" }; b.write(u, 2, width = 400) { it += note("b") }
        a.sync()
        val fromA = drive.files.toMap(); drive.files.clear()
        b.sync()
        drive.files.putAll(fromA.mapKeys { "z" + it.key }.mapValues { (k, v) -> FakeDrive.Stored(v.file.copy(id = k), v.body) })
        repeat(2) { a.sync(); b.sync() }
        assertEquals(setOf("a", "b"), a.marks(u).map { (it as Note).text }.toSet())
        assertEquals(a.view(), b.view())
        assertEquals(drive.files.size, drive.files.values.map { it.file.key to it.file.part }.toSet().size)
    }

    @Test fun officeFilesAreConvertedOnceAndRefusalsAreRemembered() {
        val drive = FakeDrive(); val a = Device("a", drive); val b = Device("b", drive)
        fun doc(hash: Char, name: String) = "https://d${hash.toString().repeat(32)}.elio.local/".also { url ->
            a.page(url, 1) { kind = "doc"; title = name }
            File(a.root, "docs/${hash.toString().repeat(32)}").apply { mkdirs(); File(this, "source").writeText("words"); File(this, "info.json").writeText("""{"name":"$name","mime":"application/msword","kind":"doc","size":5}""") }
        }
        doc('a', "plan.docx"); doc('b', "protected.docx")
        a.sync(); b.sync()
        assertEquals("%PDF- made from words", File(b.root, "docs/${"a".repeat(32)}/view.pdf").readText())
        assertEquals("words", File(b.root, "docs/${"b".repeat(32)}/source").readText())
        assertTrue(File(a.root, "docs/${"b".repeat(32)}/refused").exists())
        assertEquals("plan.docx", JSONObject(File(b.root, "docs/${"a".repeat(32)}/info.json").readText()).getString("name"))
    }

    @Test fun damagedFilesOnDriveAreLeftAlone() {
        val drive = FakeDrive(); val a = Device("a", drive)
        a.page(u, 1); a.write(u, 2) { it += note("mine") }; a.sync()
        val ink = drive.files.values.single { it.file.part == "ink" }.file
        drive.files[ink.id] = FakeDrive.Stored(ink.copy(md5 = "new"), """{"format":99}""".toByteArray())
        a.write(u, 3) { it += note("more") }; a.sync()
        assertEquals("""{"format":99}""", String(drive.files.getValue(ink.id).body))
        assertEquals(2, a.marks(u).size)
    }

    /** Three devices, random edits, random lost connections. In the end all agree and no surviving note is lost. */
    @Test fun randomChangesAlwaysEndUpTheSame() {
        repeat(400) { seed ->
            val random = Random(seed); val drive = FakeDrive()
            val devices = listOf("a", "b", "c").map { Device("$it$seed", drive) }
            var now = 100L
            val urls = (1..4).map { "https://site$it.org/" }
            val written = mutableSetOf<String>(); val erased = mutableSetOf<String>(); val removed = mutableSetOf<String>()
            repeat(60) { step ->
                now++
                val d = devices.random(random); val url = urls.random(random); val p = d.library.find(url)
                when (random.nextInt(11)) {
                    0 -> d.page(url, now) { title = "t$step" }
                    1 -> p?.apply { favourite = !favourite; changedAt = now }
                    2 -> p?.apply { groups += listOf("A", "B", "C").random(random); changedAt = now }
                    3, 4 -> if (p != null) { val t = "$seed-$step"; written += "$url $t"; d.write(url, now, if (d === devices[0]) 400 else 800) { it += note(t) } }
                    5 -> if (p != null && d.marks(url).isNotEmpty()) d.write(url, now) { m -> erased += "$url " + (m.removeAt(random.nextInt(m.size)) as Note).text }
                    6 -> if (p != null && random.nextInt(3) == 0) { d.library.remove(p, now); d.ink.delete(url); removed += url }
                    7 -> d.avatar("e$step", now)
                    8 -> d.library.editGroup(null, listOf("A", "B", "C").random(random), "sky", now, listOf("", "code", "art").random(random))
                    else -> {
                        if (random.nextInt(4) == 0) drive.failAfter = drive.writes + random.nextInt(3)
                        runCatching { d.sync() }
                        drive.failAfter = Int.MAX_VALUE
                    }
                }
            }
            repeat(3) { devices.forEach { it.sync() } }
            assertEquals("seed $seed", devices[0].view(), devices[1].view())
            assertEquals("seed $seed", devices[0].view(), devices[2].view())
            val here = devices[0].library.pages.flatMap { p -> devices[0].marks(p.url).map { "${p.url} ${(it as Note).text}" } }.toSet()
            val lost = written.filter { it !in erased && it.substringBefore(' ') !in removed && it !in here }
            assertTrue("seed $seed lost $lost", lost.isEmpty())
            // If a page was deleted on one device while an offline one still used it, that device's whole version is kept on purpose.
            val back = erased.filter { it in here && it.substringBefore(' ') !in removed }
            assertTrue("seed $seed: erased notes came back $back", back.isEmpty())
            val before = drive.writes
            devices.forEach { it.sync() }
            assertEquals("seed $seed settles", before, drive.writes)
        }
    }

    /** The real client against a small web server that behaves like Drive where it matters. */
    @Test fun driveClientSpeaksDrive() {
        val seen = Collections.synchronizedList(mutableListOf<String>())
        val stored = LinkedHashMap<String, Pair<JSONObject, ByteArray>>()
        val server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        val base = "http://127.0.0.1:${server.localPort}"
        var busyOnce = true; var expiredOnce = true
        thread(isDaemon = true) {
            while (!server.isClosed) runCatching {
                server.accept().use { s ->
                    val input = s.getInputStream().buffered()
                    fun line(): String { val b = StringBuilder(); while (true) { val c = input.read(); if (c < 0 || c == '\n'.code) break; if (c != '\r'.code) b.append(c.toChar()) }; return b.toString() }
                    val (method0, path) = line().split(' ')
                    val headers = HashMap<String, String>()
                    while (true) { val l = line(); if (l.isEmpty()) break; headers[l.substringBefore(':').lowercase()] = l.substringAfter(':').trim() }
                    val body = input.readNBytes(headers["content-length"]?.toInt() ?: 0)
                    val method = headers["x-http-method-override"] ?: method0
                    seen += "$method ${path.substringBefore('?')}"
                    fun answer(code: Int, text: ByteArray, extra: String = "") { s.getOutputStream().write("HTTP/1.1 $code X\r\nContent-Length: ${text.size}\r\nConnection: close\r\n$extra\r\n".toByteArray() + text); s.getOutputStream().flush() }
                    fun keep(id: String, about: JSONObject, content: ByteArray): ByteArray {
                        val o = stored[id]?.first ?: JSONObject().put("id", id).put("createdTime", "t")
                        for (k in about.keys()) o.put(k, about.get(k))
                        val f = File(temp.root, "md5").apply { writeBytes(content) }
                        o.put("md5Checksum", SyncEngine.md5(f)); stored[id] = o to content
                        return o.toString().toByteArray()
                    }
                    val id = path.substringBefore('?').substringAfterLast('/')
                    when {
                        headers["authorization"] == "Bearer old" && expiredOnce -> { expiredOnce = false; answer(401, """{"error":{"code":401}}""".toByteArray()) }
                        headers["authorization"] != "Bearer new" -> answer(401, """{"error":{"code":401}}""".toByteArray())
                        busyOnce -> { busyOnce = false; answer(403, """{"error":{"code":403,"message":"slow down","errors":[{"reason":"userRateLimitExceeded"}]}}""".toByteArray()) }
                        "about" in path -> answer(200, """{"user":{"emailAddress":"a@b.c"},"storageQuota":{"limit":"1099511627776","usage":"5"}}""".toByteArray())
                        path.startsWith("/session/") -> answer(200, keep(id, JSONObject(), body))
                        "uploadType=resumable" in path -> { val n = "big${stored.size}"; stored[n] = JSONObject(String(body)).put("id", n).put("createdTime", "t") to ByteArray(0); answer(200, ByteArray(0), "Location: $base/session/$n\r\n") }
                        "uploadType=multipart" in path -> {
                            val text = String(body, Charsets.ISO_8859_1); val mark = "--" + headers.getValue("content-type").substringAfter("boundary=")
                            val parts = text.split(mark); val about = JSONObject(parts[1].substringAfter("\r\n\r\n")); val content = parts[2].substringAfter("\r\n\r\n").removeSuffix("\r\n")
                            answer(200, keep(if (method == "PATCH") id else "f${stored.size}", about, content.toByteArray(Charsets.ISO_8859_1)))
                        }
                        "/export" in path -> answer(200, "%PDF-1".toByteArray())
                        method == "DELETE" -> { stored.remove(id); answer(204, ByteArray(0)) }
                        method == "PATCH" -> { stored.remove(id); answer(200, "{}".toByteArray()) }
                        "alt=media" in path -> answer(200, stored.getValue(id).second)
                        method == "POST" -> answer(200, """{"id":"folder"}""".toByteArray())
                        else -> answer(200, JSONObject().put("files", org.json.JSONArray(stored.values.map { it.first })).toString().toByteArray())
                    }
                }
            }
        }
        var token = "old"
        val drive = DriveClient({ renew -> if (renew) token = "new"; token }, base)
        assertEquals(DriveClient.Account("a@b.c", 5, 1099511627776), drive.account())
        val small = temp.newFile().apply { writeText("""{"x":"ä"}""") }
        val made = drive.create("k", "ink", 0, small)
        assertEquals("k", made.key); assertEquals(SyncEngine.md5(small), made.md5)
        assertEquals("""{"x":"ä"}""", String(drive.read(made)))
        small.writeText("{}")
        assertEquals(SyncEngine.md5(small), drive.update(made, 0, small).md5)
        val large = temp.newFile().apply { writeBytes(Random(1).nextBytes(5_000_000)) }
        val big = drive.create("k", "copy", 7, large)
        val back = temp.newFile(); drive.download(big, back)
        assertEquals(SyncEngine.md5(large), SyncEngine.md5(back))
        assertEquals(setOf("ink", "copy"), drive.list().map { it.part }.toSet())
        val pdf = temp.newFile(); drive.convert(small, "a.docx", "", "doc", pdf)
        assertEquals("%PDF-1", pdf.readText())
        drive.trash(made)
        assertEquals(listOf("copy"), drive.list().map { it.part })
        assertTrue("the temporary Google file is deleted: $seen", seen.any { it.startsWith("DELETE") })
        server.close()
    }

    @Test fun releasesAreReadAndCompared() {
        assertTrue(Release.isNewer("0.10.0", "0.9.1"))
        assertTrue(Release.isNewer("1.0", "0.9.9"))
        assertFalse(Release.isNewer("0.7.0", "0.7.0"))
        assertFalse(Release.isNewer("0.6.9", "0.7"))
        val r = Release.from("""{"tag_name":"v0.8.0","body":"- Ebooks","assets":[{"name":"notes.txt","browser_download_url":"x"},
            {"name":"ELIO-0.8.0.apk","browser_download_url":"https://h/e.apk","size":7,"digest":"sha256:ab"}]}""")!!
        assertEquals(listOf("0.8.0", "- Ebooks", "https://h/e.apk", 7L, "ab"), listOf(r.version, r.notes, r.url, r.size, r.sha256))
        assertNull("nothing to install", Release.from("""{"tag_name":"v0.8.0","assets":[]}"""))
        assertNull("not finished", Release.from("""{"tag_name":"v0.8.0","draft":true,"assets":[{"name":"a.apk","browser_download_url":"x"}]}"""))
    }

    @Test fun foldersTravel() {
        val drive = FakeDrive()
        val a = Device("tablet", drive); val b = Device("phone", drive)
        val url = "https://a.b/"; val other = "https://a.b/2"
        a.library.editGroup(null, "Study", "lime", 1)
        a.library.editFolder("Study", null, "Control", 1)
        a.page(url, 1); a.page(other, 1)
        a.library.move(a.library.find(url)!!, "Study", "Control", 2)
        a.library.find(url)!!.run { mark(Status.READING, 3); mark(Status.FINISHED, 9) }
        a.sync(); b.sync()
        b.library.find(url)!!.run { assertEquals(mapOf("Study" to "Control"), folders.toMap()); assertEquals(3, startedAt); assertEquals(9, finishedAt) }
        assertEquals(listOf("Control"), b.library.groups.single { it.name == "Study" }.folders.map { it.name })
        // Both change the same group at once: a new folder here, another one and a new order there.
        a.library.editFolder("Study", null, "Vision", 4)
        b.library.editFolder("Study", null, "Data", 4)
        b.library.look("Study", "Control", JSONObject("""{"sort":"own","order":["x","y"]}"""))
        a.sync(); b.sync(); a.sync()
        for (d in listOf(a, b)) {
            val g = d.library.groups.single { it.name == "Study" }
            assertEquals(listOf("Control", "Data", "Vision"), g.folders.map { it.name }.sorted())
            assertTrue("own" in g.folders.single { it.name == "Control" }.look)
        }
        val writes = drive.writes; a.sync(); b.sync(); assertEquals("quiet once both agree", writes, drive.writes)
        // Renaming takes the items along, deleting leaves them in the group.
        b.library.editFolder("Study", "Control", "Control Theory", 20); b.sync(); a.sync()
        assertEquals("Control Theory", a.library.find(url)!!.folders["Study"])
        a.library.deleteFolder("Study", "Control Theory", 30); a.sync(); b.sync()
        b.library.find(url)!!.run { assertTrue(folders.isEmpty()); assertEquals(setOf("Study"), groups.toSet()) }
        // An older ELIO knows nothing about folders. What it leaves out is not gone.
        b.library.move(b.library.find(other)!!, "Study", "Data", 40)
        val mine = JSONObject("""{"url":"u","changedAt":50,"groups":["Study"]}"""); val theirs = JSONObject("""{"url":"u","changedAt":40,"groups":["Study"],"folders":{"Study":"Data"}}""")
        assertEquals("Data", Merge.entry(null, mine, theirs).getJSONObject("folders").getString("Study"))
    }
}
