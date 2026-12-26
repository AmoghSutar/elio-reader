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
