package io.github.amoghsutar.elio

import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** The whole library in one zip file: library.json, ink/, covers/, docs/ and pages/. */
class Backup(private val files: File, private val scratch: File) {

    class Restored(val library: Library, val notCombined: Int)
    class NotABackup : Exception()

    fun write(out: OutputStream) = ZipOutputStream(out.buffered()).use { zip ->
        val all = listOf(File(files, "library.json")) +
            File(files, "ink").walk().filter { it.isFile && it.extension == "json" } +
            File(files, "docs").walk().filter { it.isFile && ALLOWED.matches(it.relativeTo(files).invariantSeparatorsPath) } +
            File(files, "pages").walk().filter { it.isFile && ALLOWED.matches(it.relativeTo(files).invariantSeparatorsPath) }
        for (f in all + File(files, "covers").listFiles { f -> f.extension == "jpg" }.orEmpty()) if (f.exists()) {
            zip.putNextEntry(ZipEntry(f.relativeTo(files).invariantSeparatorsPath))
            f.inputStream().use { it.copyTo(zip) }
            zip.closeEntry()
        }
    }

    /** Adds the backup to what is on this device. Nothing that is already here gets deleted or replaced. */
    fun restore(input: InputStream): Restored {
        scratch.deleteRecursively()
        try {
            ZipInputStream(input.buffered()).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    if (!ALLOWED.matches(entry.name)) continue       // also keeps "../" tricks out
                    val target = File(scratch, entry.name)
                    target.parentFile!!.mkdirs()
                    target.outputStream().use { zip.copyTo(it) }
                }
            }
            val library = Library(File(scratch, "library.json"), File(scratch, "pages"))
            try { library.read(File(scratch, "library.json").readText()) } catch (e: Exception) { throw NotABackup() }

            var notCombined = 0
            val here = InkStore(File(files, "ink"))
            for (doc in InkStore(File(scratch, "ink")).all()) {
                val mine = runCatching { here.load(doc.url) }
                val merged = if (mine.isFailure) null else mine.getOrNull()?.mergedWith(doc) ?: doc.takeIf { mine.getOrNull() == null }
                if (merged == null) notCombined++ else here.save(doc.url, merged.toJson())
            }
            for (folder in File(scratch, "pages").listFiles().orEmpty()) {
                val target = File(files, "pages/${folder.name}")
                val complete = runCatching { JSONObject(File(folder, OfflineCopy.INDEX).readText()) }.isSuccess
                if (complete && !target.exists()) {
                    target.parentFile!!.mkdirs()
                    if (!folder.renameTo(target)) folder.copyRecursively(target)
                }
            }
            for (folder in File(scratch, "docs").listFiles().orEmpty()) {
                val target = File(files, "docs/${folder.name}")
                if (File(folder, "info.json").exists() && File(folder, "source").exists() && !target.exists()) {
                    target.parentFile!!.mkdirs()
                    if (!folder.renameTo(target)) folder.copyRecursively(target)
                }
            }
            for (f in File(scratch, "covers").listFiles().orEmpty()) {
                val target = File(files, "covers/${f.name}")
                if (!target.exists()) f.copyTo(target)
            }
            return Restored(library, notCombined)
        } finally {
            scratch.deleteRecursively()
        }
    }

    companion object {
        private val ALLOWED = Regex("""library\.json|ink/[0-9a-f]{32}\.json|covers/[0-9a-f]{32}\.jpg|docs/[0-9a-f]{32}/(?:source|view\.pdf|info\.json)|pages/[0-9a-f]{32}/(index\.json|f\d+)""")
    }
}
