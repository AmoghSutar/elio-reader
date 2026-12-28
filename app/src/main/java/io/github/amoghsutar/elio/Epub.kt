package io.github.amoghsutar.elio

import java.io.File
import java.net.URLDecoder
import java.util.zip.ZipFile

/** The few things ELIO wants to know about an EPUB before it is opened. Reading it is the work of assets/book. */
class Epub(private val file: File) {

    class Protected : Exception()

    private fun <T> zip(work: (ZipFile) -> T): T = ZipFile(file).use(work)
    private fun ZipFile.text(path: String) = getEntry(path)?.let { e -> getInputStream(e).use { String(it.readBytes()).removePrefix("\uFEFF") } }

    private class Item(val path: String, val type: String, val is_: String)
    private class Contents(val opf: String, val items: Map<String, Item>)

    private fun ZipFile.contents(): Contents {
        val at = Regex("""full-path\s*=\s*["']([^"']+)""").find(text("META-INF/container.xml") ?: error("not an EPUB"))!!.groupValues[1]
        val opf = text(at) ?: error("not an EPUB")
        val items = tags(opf, "item").associate { attribute(it, "id") to Item(resolve(at, attribute(it, "href")), attribute(it, "media-type"), attribute(it, "properties")) }
        return Contents(opf, items)
    }

    /** Throws if this is no EPUB, or [Protected] if a shop locked it. */
    fun check() = zip { z ->
        z.contents()
        val locks = z.text("META-INF/encryption.xml") ?: return@zip
        // Hidden fonts are harmless. Anything else is copy protection.
        if (Regex("""EncryptionMethod[^>]*Algorithm\s*=\s*["']([^"']+)""").findAll(locks).any { "obfuscation" !in it.groupValues[1].lowercase() && !it.groupValues[1].endsWith("RC") }) throw Protected()
    }

    fun title(): String? = runCatching { zip { z -> Regex("""<(?:\w+:)?title\b[^>]*>([^<]+)<""").find(z.contents().opf)?.groupValues?.get(1)?.let(::plain)?.trim()?.ifEmpty { null } } }.getOrNull()

    fun cover(): ByteArray? = runCatching {
        zip { z ->
            val c = z.contents()
            val named = tags(c.opf, "meta").find { attribute(it, "name") == "cover" }?.let { attribute(it, "content") }
            val images = c.items.filterValues { it.type.startsWith("image/") && "svg" !in it.type }
            val item = images.values.find { "cover-image" in it.is_ } ?: images[named] ?: images.entries.find { "cover" in it.key.lowercase() || "cover" in it.value.path.lowercase() }?.value
            item?.let { z.getEntry(it.path) }?.let { e -> z.getInputStream(e).use { it.readBytes() } }
        }
    }.getOrNull()

    /** All words, in reading order. */
    fun text(): String = zip { z ->
        val c = z.contents()
        tags(c.opf, "itemref").mapNotNull { c.items[attribute(it, "idref")]?.path?.let { p -> z.text(p) } }.joinToString("\n", transform = ::words)
    }

    companion object {
        private fun tags(xml: String, name: String) = Regex("""<(?:\w+:)?$name\b[^>]*>""").findAll(xml).map { it.value }.toList()
        private fun attribute(tag: String, name: String) = Regex("""\s$name\s*=\s*(?:"([^"]*)"|'([^']*)')""").find(tag)?.let { plain(it.groupValues[1] + it.groupValues[2]) }.orEmpty()
        private fun resolve(base: String, href: String): String {
            val out = ArrayDeque(base.split('/').dropLast(1))
            for (part in URLDecoder.decode(href.substringBefore('#').replace("+", "%2B"), "UTF-8").split('/')) when (part) { "", "." -> Unit; ".." -> out.removeLastOrNull(); else -> out.addLast(part) }
            return out.joinToString("/")
        }

        private val ENTITIES = mapOf("amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'", "nbsp" to " ", "ndash" to "–", "mdash" to "—",
            "hellip" to "…", "lsquo" to "‘", "rsquo" to "’", "ldquo" to "“", "rdquo" to "”", "auml" to "ä", "ouml" to "ö", "uuml" to "ü", "Auml" to "Ä", "Ouml" to "Ö", "Uuml" to "Ü", "szlig" to "ß", "eacute" to "é", "shy" to "")
        fun plain(text: String) = Regex("""&(?:#(\d+)|#[xX]([0-9a-fA-F]+)|(\w+));""").replace(text) { m ->
            val code = m.groupValues[1].toIntOrNull() ?: m.groupValues[2].toIntOrNull(16)
            if (code != null) runCatching { String(Character.toChars(code)) }.getOrDefault("") else ENTITIES[m.groupValues[3]] ?: m.value
        }

        /** What a web page says, without its code. Good enough to search in. */
        fun words(html: String): String {
            val body = html.replace(Regex("""(?is)<(script|style|noscript|template|svg|head)\b.*?</\1\s*>"""), " ").replace(Regex("(?s)<!--.*?-->"), " ")
            return plain(body.replace(Regex("""(?i)</?(p|div|li|h[1-6]|br|tr|section|article|blockquote|td|dt|dd)\b[^>]*>"""), "\n").replace(Regex("<[^>]+>"), ""))
                .replace(Regex("[ \\t\\u00A0]+"), " ").replace(Regex("\\s*\\n\\s*"), "\n").trim()
        }
    }
}
