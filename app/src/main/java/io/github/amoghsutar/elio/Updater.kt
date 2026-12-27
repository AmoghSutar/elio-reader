package io.github.amoghsutar.elio

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.IntentCompat
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/** A newer ELIO, as listed on the project's GitHub page. */
class Release(val version: String, val notes: String, val url: String, val size: Long, val sha256: String?) {
    companion object {
        /** Null if the answer has no app file in it. */
        fun from(json: String): Release? {
            val o = JSONObject(json)
            if (o.optBoolean("draft") || o.optBoolean("prerelease")) return null
            val files = o.optJSONArray("assets") ?: return null
            val apk = (0 until files.length()).map(files::getJSONObject).find { it.getString("name").endsWith(".apk") } ?: return null
            return Release(o.getString("tag_name").removePrefix("v"), o.optString("body").trim(), apk.getString("browser_download_url"),
                apk.optLong("size"), apk.optString("digest").takeIf { it.startsWith("sha256:") }?.substringAfter(':'))
        }

        /** 0.10.0 is newer than 0.9.1. */
        fun isNewer(version: String, than: String): Boolean {
            fun parts(v: String) = v.substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }
            val a = parts(version)
            val b = parts(than)
            for (i in 0 until maxOf(a.size, b.size)) a.getOrElse(i) { 0 }.compareTo(b.getOrElse(i) { 0 }).let { if (it != 0) return it > 0 }
            return false
        }
    }
}

/** Fetches a newer ELIO and hands it to Android, which only accepts it if it is signed with the same key. Not for the main thread. */
class Updater(private val context: Context) {

    class WrongFile(message: String) : IOException(message)

    fun latestJson(): String = open(feedForTests ?: FEED).run {
        setRequestProperty("Accept", "application/vnd.github+json")
        if (responseCode != 200) throw IOException("GitHub answered $responseCode")
        inputStream.bufferedReader().use { it.readText() }
    }

    private fun open(url: String) = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 15_000
        readTimeout = 30_000
        setRequestProperty("User-Agent", "ELIO")
    }

    fun download(r: Release, progress: (Int) -> Unit): File {
        val folder = File(context.cacheDir, "update")
        val file = File(folder, "ELIO-${r.version.filter { it.isLetterOrDigit() || it == '.' }}.apk")
        if (file.exists() && runCatching { check(file, r) }.isSuccess) return file
        folder.deleteRecursively()
        folder.mkdirs()
        val temp = File(folder, "arriving")
        val from = open(r.url)
        if (from.responseCode != 200) throw IOException("the download answered ${from.responseCode}")
        var shown = -1
        from.inputStream.use { i -> temp.outputStream().use { o ->
            val b = ByteArray(65536)
            var done = 0L
            while (true) {
                val n = i.read(b)
                if (n < 0) break
                o.write(b, 0, n)
                done += n
                val percent = if (r.size > 0) (done * 100 / r.size).toInt().coerceAtMost(100) else 0
                if (percent != shown) { shown = percent; progress(percent) }
            }
        } }
        try { check(temp, r) } catch (e: Exception) { temp.delete(); throw e }
        temp.renameTo(file)
        return file
    }

    private fun check(file: File, r: Release) {
        if (r.size > 0 && file.length() != r.size) throw WrongFile("the download is incomplete")
        if (r.sha256 != null) {
            val d = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { i -> val b = ByteArray(65536); while (true) { val n = i.read(b); if (n < 0) break; d.update(b, 0, n) } }
            if (d.digest().joinToString("") { "%02x".format(it) } != r.sha256) throw WrongFile("the download is damaged")
        }
        val packages = context.packageManager
        val new = packages.getPackageArchiveInfo(file.path, PackageManager.GET_SIGNING_CERTIFICATES)
        if (new?.packageName != context.packageName) throw WrongFile("this is not ELIO")
        val mine = packages.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES).signingInfo?.apkContentsSigners?.toSet()
        val theirs = new.signingInfo?.apkContentsSigners?.toSet()
        if (theirs != null && mine != theirs) throw WrongFile("it is not signed by the same person")
    }

    /** Android closes ELIO when it succeeds. If it wants to ask first, [UpdateReceiver] shows its question. */
    fun install(file: File) {
        val installer = context.packageManager.packageInstaller
        val how = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            setSize(file.length())
            if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val id = installer.createSession(how)
        installer.openSession(id).use { session ->
            session.openWrite("elio", 0, file.length()).use { o -> file.inputStream().use { it.copyTo(o) }; session.fsync(o) }
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
            session.commit(PendingIntent.getBroadcast(context, id, Intent(context, UpdateReceiver::class.java), flags).intentSender)
        }
    }

    companion object {
        const val FEED = "https://api.github.com/repos/AmoghSutar/elio-reader/releases/latest"
        @Volatile var feedForTests: String? = null
        /** Told when Android did not install it. Null means the reader said no. */
        @Volatile var onStopped: ((String?) -> Unit)? = null
    }
}

/** Android's answers about an update that is being installed. */
class UpdateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_SUCCESS -> Unit
            PackageInstaller.STATUS_PENDING_USER_ACTION ->
                IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java)?.let { context.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            PackageInstaller.STATUS_FAILURE_ABORTED -> Updater.onStopped?.invoke(null)
            else -> Updater.onStopped?.invoke(intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty())
        }
    }
}
