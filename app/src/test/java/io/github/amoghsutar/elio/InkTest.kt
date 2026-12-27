package io.github.amoghsutar.elio

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class InkTest {
    @get:Rule val temp = TemporaryFolder()

    private fun line() = InkStroke(-1, 2f, listOf(InkPoint(0f, 0f, .5f, 0), InkPoint(100f, 0f, .7f, 8)), Anchor("Hi \"there\"", 1, 5f, 6f))

    @Test fun inkSurvivesSaveAndLoad() {
        val store = InkStore(temp.root)
        store.save("https://a.b/", InkDocument("https://a.b/", 800, mutableListOf(line())).toJson())
        val back = store.load("https://a.b/")!!
        assertEquals(800, back.layoutWidth)
        assertEquals(line().points, back.strokes.single().points)
        assertEquals(line().anchor, back.strokes.single().anchor)
        assertNull(store.load("https://other/"))
    }

    @Test fun notesAndHighlighterSurvive() {
        val marks = mutableListOf<Mark>(InkStroke(-1, 22f, line().points, highlighter = true),
            Note(true, 3f, 4f, -1, "Why?\nSee \"page 2\"", Anchor("P", 0, 1f, 2f)), Note(false, 5f, 6f, -2, "नोट"))
        val back = InkDocument.fromJson(InkDocument("u", 800, marks).toJson())
        assertTrue(back.strokes.single().highlighter)
        assertEquals(listOf("Why?\nSee \"page 2\"", "नोट"), back.notes.map { it.text })
        assertEquals(listOf(true, false), back.notes.map { it.comment })
        assertEquals(Anchor("P", 0, 1f, 2f), back.notes[0].anchor)
    }

    @Test fun filesFromTheFirstVersionStillOpen() {
        val old = """{"format":1,"url":"u","layoutWidth":800,"strokes":[{"color":-1,"size":2.6,"points":[1,2,0.5,0]}]}"""
        val doc = InkDocument.fromJson(old)
        assertEquals(1, doc.strokes.size)
        assertFalse(doc.strokes[0].highlighter)
        assertTrue(doc.notes.isEmpty())
    }

    @Test fun undoAndRedo() {
        val a = Note(true, 0f, 0f, 0, "a"); val b = Note(true, 0f, 0f, 0, "b")
        val marks = mutableListOf<Mark>(b)
        val h = History().apply { did(Change(emptyList(), listOf(a))); did(Change(listOf(a), listOf(b))) }
        assertTrue(h.undo(marks)); assertEquals(listOf<Mark>(a), marks)
        assertTrue(h.undo(marks)); assertTrue(marks.isEmpty()); assertFalse(h.undo(marks))
        assertTrue(h.redo(marks)); assertTrue(h.redo(marks)); assertEquals(listOf<Mark>(b), marks)
        assertFalse(h.redo(marks))
    }

    @Test fun mergingNeverLosesNotes() {
        fun doc(width: Int, vararg names: String) = InkDocument("u", width, names.map { Note(true, 1f, 2f, 0, it) as Mark }.toMutableList())
        assertEquals(listOf("a", "b", "c"), doc(800, "a", "b").mergedWith(doc(800, "b", "c"))!!.notes.map { it.text })
        assertNull("different widths cannot be combined", doc(800, "a").mergedWith(doc(400, "b")))
        assertEquals(400, doc(800).mergedWith(doc(400, "b"))!!.layoutWidth)
        assertEquals(1, doc(800, "a").mergedWith(doc(400))!!.marks.size)
    }

    private fun library() = Library(java.io.File(temp.root, "library.json"), java.io.File(temp.root, "pages"))

    @Test fun libraryKeepsEverything() {
        val a = library()
        a.editGroup(null, "Robots", "sky", 1)
        a.add("https://x.org", 5).apply { title = "X"; favourite = true; status = Status.FINISHED; groups += "Robots"; progress = .4; place = "{\"y\":3}"; savedAt = 9 }
        a.write(a.toJson())
        val b = library().apply { load(InkStore(temp.root), 0) }
        val p = b.find("https://x.org/#part")!!
        assertEquals(a.toJson(), b.toJson())
        assertTrue(p.favourite); assertEquals(Status.FINISHED, p.status); assertEquals("{\"y\":3}", p.place)
        assertNotNull(b.folderFor("https://x.org/"))
    }

    @Test fun categoriesFromTheLastVersionBecomeGroups() {
        java.io.File(temp.root, "library.json").writeText("""{"format":1,"categories":["Robots","study"],"pages":[{"url":"https://x.org/","categories":["Robots"],"title":"X","added":4}]}""")
        val l = library().apply { load(InkStore(temp.root), 0) }
        assertEquals(listOf("Leisure", "Work", "Robots", "study"), l.groups.map { it.name })
        assertEquals(setOf("Robots"), l.pages.single().groups)
        l.editGroup("Robots", "Machines", "pink", 9)
        assertEquals(setOf("Machines"), l.pages.single().groups); assertEquals(9, l.pages.single().changedAt)
        l.deleteGroup("Machines", 10)
        assertTrue(l.pages.single().groups.isEmpty()); assertEquals(3, l.groups.size)
    }

    @Test fun aShortLinkAndItsPageAreOneEntry() {
        val l = library()
        val short = l.add("https://t.co/1", 1).apply { groups += "A" }
        val full = l.add("https://x.org/a", 2)
        assertSame(full, l.moved(short, "https://x.org/a", 3))
        assertEquals(1, l.pages.size)
        assertSame(full, l.find("https://t.co/1"))
        assertTrue("A" in full.groups)
    }

    @Test fun notesFromOlderVersionsAppearAndDamageIsKept() {
        val ink = InkStore(java.io.File(temp.root, "ink"))
        ink.save("https://x.org/", InkDocument("https://x.org/", 800, mutableListOf(line())).toJson())
        java.io.File(temp.root, "library.json").writeText("{broken")
        val l = library().apply { load(ink, 7) }
        assertEquals(1, l.find("https://x.org/")!!.notes)
        assertEquals("{broken", java.io.File(temp.root, "library-damaged-7.json").readText())
    }

    @Test fun backupRoundTripAddsButNeverReplaces() {
        val from = temp.newFolder("from"); val to = temp.newFolder("to"); val u = "https://x.org/"
        val name = InkStore.nameFor(u)
        fun fill(root: java.io.File, note: String, page: String) {
            Library(java.io.File(root, "library.json"), java.io.File(root, "pages")).apply { add(u, 1).savedAt = 1; write(toJson()) }
            InkStore(java.io.File(root, "ink")).save(u, InkDocument(u, 800, mutableListOf(Note(true, 0f, 0f, 0, note))).toJson())
            java.io.File(root, "pages/$name").mkdirs()
            java.io.File(root, "pages/$name/index.json").writeText("{}")
            java.io.File(root, "pages/$name/f1").writeText(page)
        }
        fill(from, "old", "old page"); fill(to, "mine", "my page")
        val zip = java.io.ByteArrayOutputStream().also { Backup(from, temp.newFolder("s1")).write(it) }.toByteArray()
        val r = Backup(to, temp.newFolder("s2")).restore(zip.inputStream())
        assertEquals(0, r.notCombined)
        assertEquals(setOf("mine", "old"), InkStore(java.io.File(to, "ink")).load(u)!!.notes.map { it.text }.toSet())
        assertEquals("my page", java.io.File(to, "pages/$name/f1").readText())
        assertThrows(Backup.NotABackup::class.java) { Backup(to, temp.newFolder("s3")).restore("nonsense".byteInputStream()) }
    }

    @Test fun damagedFileIsReportedNotReplaced() {
        val store = InkStore(temp.root)
        store.save("u", "{broken")
        assertThrows(Exception::class.java) { store.load("u") }
    }

    @Test fun eraserHitsBetweenSamplesAndFollowsMovedInk() {
        val s = line()
        assertTrue(s.touches(50f, 3f, 5f))
        assertFalse(s.touches(50f, 20f, 5f))
        assertTrue("a wide highlighter is easier to hit", InkStroke(-1, 30f, s.points, highlighter = true).touches(50f, 18f, 5f))
        s.dy = 200f
        assertTrue(s.touches(50f, 203f, 5f))
        assertFalse(s.touches(50f, 3f, 5f))
    }

    @Test fun addresses() {
        assertEquals("https://ai-2027.com", InkStore.toAddress(" ai-2027.com "))
        assertEquals("https://x.org/a", InkStore.toAddress("Read this https://x.org/a"))
        assertNull(InkStore.toAddress("hello world"))
        assertEquals("https://x.org/a", InkStore.pageKey("https://x.org/a#part-2"))
    }
}
