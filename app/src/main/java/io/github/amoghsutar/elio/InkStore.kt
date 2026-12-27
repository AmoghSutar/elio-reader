package io.github.amoghsutar.elio

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

/** One small JSON file per page, in the app's private storage. */
class InkStore(private val folder: File) {

    /** Null if there is no ink yet. Throws if a file exists but cannot be read, so it never gets overwritten by mistake. */
    fun load(url: String): InkDocument? {
        val file = fileFor(url)
        return if (file.exists()) InkDocument.fromJson(file.readText()) else null
    }

    /** Writes a new file first and then swaps it in, so a crash cannot leave half a file. */
    fun save(url: String, json: String) {
        folder.mkdirs()
        val target = fileFor(url)
        val temp = File(folder, target.name + ".tmp")
        temp.writeText(json)
        Files.move(temp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }

    fun delete(url: String) { fileFor(url).delete() }

    /** Addresses of all pages with readable ink. */
    fun all(): List<InkDocument> = folder.listFiles { f -> f.extension == "json" }.orEmpty()
        .mapNotNull { runCatching { InkDocument.fromJson(it.readText()) }.getOrNull() }

    private fun fileFor(url: String) = File(folder, nameFor(url) + ".json")

    companion object {
        /** The same article with a different #section is still the same page. */
        fun pageKey(url: String) = url.substringBefore('#').let { if (Regex("https?://[^/]+").matches(it)) "$it/" else it }

        /** A short, safe file name for an address. */
        fun nameFor(url: String): String = MessageDigest.getInstance("SHA-256").digest(url.toByteArray())
            .take(16).joinToString("") { "%02x".format(it) }

        /** Turns what was typed or shared into a web address, or null. */
        fun toAddress(input: String): String? {
            Regex("""https?://\S+""").find(input)?.let { return it.value }
            val text = input.trim()
            return if (Regex("""[\w-]+(\.[\w-]+)+(/\S*)?""").matches(text)) "https://$text" else null
        }
    }
}
