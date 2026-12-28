package io.github.amoghsutar.elio

import android.graphics.pdf.PdfRenderer
import android.os.Build
import android.os.ParcelFileDescriptor
import java.io.File

/** The words of every item, one plain file each, so the whole library can be searched without a connection. */
class TextIndex(private val folder: File) {

    fun fileFor(key: String) = File(folder, "$key.txt")

    fun put(key: String, text: String) {
        folder.mkdirs()
        val temp = File(folder, "$key.tmp")
        temp.writeText(text)
        temp.renameTo(fileFor(key))
    }

    /** Reads the words out of an item. Null if that is not possible here. The pages of a PDF are divided by form feeds. */
    fun extract(url: String, kind: String, copy: File, docs: Docs): String? = runCatching {
        val source = docs.folderFor(url)?.let { File(it, "source") }
        when (kind) {
            "web" -> OfflineCopy(copy).respond(url)?.run { data.use { Epub.words(String(it.readBytes(), runCatching { charset(encoding ?: "utf-8") }.getOrDefault(Charsets.UTF_8))) } }
            "html" -> Epub.words(source!!.readText())
            "text" -> source!!.readText()
            "book" -> Epub(source!!).text()
            else -> if (Build.VERSION.SDK_INT >= 35) docs.pdfFor(url)?.let { pdf(it) } else null
        }
    }.getOrNull()

    @androidx.annotation.RequiresApi(35)
    private fun pdf(file: File) = PdfRenderer(ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)).use { r ->
        (0 until r.pageCount).joinToString("\u000c") { n -> r.openPage(n).use { p -> p.textContents.joinToString(" ") { it.text } } }
    }

    /** [exact] is the text to look for on the page, and [page] the page of a PDF, from 1. */
    class Hit(val key: String, val count: Int, val before: String, val match: String, val after: String, val exact: String, val page: Int)

    fun find(query: String, keys: List<String>, extra: (String) -> String): List<Hit> {
        val whole = query.trim().replace(Regex("\\s+"), " ")
        val words = whole.lowercase().split(' ').filter { it.isNotEmpty() }
        if (words.isEmpty() || whole.length < 3) return emptyList()
        return keys.mapNotNull { key ->
            val text = extra(key) + "\n" + runCatching { fileFor(key).readText() }.getOrDefault("")
            if (words.any { !text.contains(it, ignoreCase = true) }) null else hit(key, text, extra(key).length + 1, whole, words)
        }.sortedByDescending { it.first }.take(40).map { it.second }
    }

    /** The whole phrase counts most, then how often the longest word comes up. */
    private fun hit(key: String, text: String, start: Int, whole: String, words: List<String>): Pair<Int, Hit> {
        val phrase = Regex(words.joinToString("\\s+") { Regex.escape(it) }, RegexOption.IGNORE_CASE)
        val word = words.maxBy { it.length }
        val at = phrase.find(text)?.range ?: text.indexOf(word, ignoreCase = true).let { it until it + word.length }
        val count = (if (words.size > 1) phrase.findAll(text).take(500).count() else 0).takeIf { it > 0 } ?: Regex(Regex.escape(word), RegexOption.IGNORE_CASE).findAll(text).take(500).count()
        val from = text.lastIndexOfAny(charArrayOf('\n', '\u000c'), at.first).coerceAtLeast(maxOf(0, at.first - 60) - 1) + 1
        val to = text.indexOfAny(charArrayOf('\n', '\u000c'), at.last).let { if (it < 0) text.length else it }.coerceAtMost(at.last + 110)
        fun clean(s: String) = s.replace(Regex("\\s+"), " ")
        val exact = clean(text.substring(at.first, minOf(to, at.last + 40).coerceAtLeast(at.last + 1)))
        val page = if (at.first >= start) text.substring(start, at.first).count { it == '\u000c' } + 1 else 0
        val isPhrase = text.substring(at.first, at.last + 1).length >= whole.length
        return count + (if (isPhrase) 1000 else 0) to Hit(key, count, clean(text.substring(from.coerceAtMost(at.first), at.first)), clean(text.substring(at.first, at.last + 1)), clean(text.substring(at.last + 1, to.coerceAtLeast(at.last + 1))), exact, page)
    }
}
