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

    @Test fun damagedFileIsReportedNotReplaced() {
        val store = InkStore(temp.root)
        store.save("u", "{broken")
        assertThrows(Exception::class.java) { store.load("u") }
    }

    @Test fun eraserHitsBetweenSamplesAndFollowsMovedInk() {
        val s = line()
        assertTrue(s.touches(50f, 3f, 5f))
        assertFalse(s.touches(50f, 20f, 5f))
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
