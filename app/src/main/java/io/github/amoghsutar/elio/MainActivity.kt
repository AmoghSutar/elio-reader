package io.github.amoghsutar.elio

import android.app.AlertDialog
import android.animation.ValueAnimator
import android.app.UiModeManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color
import android.net.ConnectivityManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.format.DateFormat
import android.text.format.Formatter
import android.text.InputType
import android.text.TextUtils
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.WindowManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.addCallback
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.IntentCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.ink.authoring.InProgressStrokesView
import androidx.webkit.ScriptHandler
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.io.File
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.FutureTask
import kotlin.concurrent.thread
import kotlin.math.roundToInt

class MainActivity : ComponentActivity(), InkWebView.Listener {

    lateinit var web: InkWebView
        private set
    private val palette get() = findViewById<ToolPalette>(R.id.palette)
    private lateinit var store: InkStore
    private val main = Handler(Looper.getMainLooper())
    /** Everything that touches files runs here, in order. */
    private val disk = Executors.newSingleThreadExecutor()
    private val history = History()
    private val erasing = mutableListOf<InkStroke>()
    private var script: ScriptHandler? = null
    private var locatePending = false

    /** Null while no page is open, or while its ink file cannot be read. Then nothing is ever saved. */
    var document: InkDocument? = null
        private set
    private var key: String? = null

    lateinit var library: Library
        private set
    lateinit var home: HomeScreen
        private set
    private lateinit var covers: Covers
    private lateinit var docs: Docs
    private val texts by lazy { TextIndex(File(filesDir, "text")) }
    /** Reading words out of items and searching them. */
    private val reading = Executors.newSingleThreadExecutor()
    private val pickFiles = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { importFiles(it, openAfter = false) }

    // Google Drive
    private val google by lazy { GoogleAccount(this) }
    private val googleScreen = registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { signedIn(google.finish(it.data)) }
    /** Syncing and backups run here, one at a time. */
    private val cloud = Executors.newSingleThreadExecutor()
    private lateinit var deviceFiles: DeviceFiles
    private var syncBusy = false
    private var syncAgain = false
    private var syncText: String? = null
    private var syncProblem = false
    private val syncTick = Runnable { syncNow() }
    private val email get() = settings.getString(ACCOUNT, null)
    /** Pages always load light, as their authors made them. The night button darkens them afterwards. */
    private lateinit var pageContext: Context
    private val settings by lazy { getSharedPreferences("settings", MODE_PRIVATE) }
    private lateinit var pageSaver: PageSaver
    private val queue = ArrayDeque<Page>()
    private var saving: Page? = null
    private val rememberPlace = Runnable { rememberPlace() }
    /** The offline copy that answers the current page's requests. Used by WebView's own threads. */
    @Volatile private var serving: OfflineCopy? = null
    private var resumeAt: String? = null

    private val createBackup = registerForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { it?.let(::writeBackup) }
    private val openBackup = registerForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(::readBackup) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        applyTheme()
        val bars = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT)
        enableEdgeToEdge(bars, bars)
        setContentView(R.layout.main)
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.root)) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            v.updatePadding(bars.left, bars.top, bars.right, bars.bottom)
            // The home screen makes room for the keyboard. A page does not, or its notes would jump.
            val keyboard = insets.getInsets(WindowInsetsCompat.Type.ime()).bottom - bars.bottom
            findViewById<View>(R.id.library).updatePadding(bottom = keyboard.coerceAtLeast(0))
            WindowInsetsCompat.CONSUMED
        }
        store = InkStore(File(filesDir, "ink"))
        covers = Covers(File(filesDir, "covers"))
        docs = Docs(applicationContext, File(filesDir, "docs"))
        pageContext = ContextThemeWrapper(this, R.style.Theme_Elio_Page).apply {
            applyOverrideConfiguration(Configuration().apply { uiMode = Configuration.UI_MODE_NIGHT_NO })
        }
        setUpPage()
        setUpTools()
        val copies = File(filesDir, "pages")
        library = Library(File(filesDir, "library.json"), copies).apply { load(store, System.currentTimeMillis()) }
        deviceFiles = DeviceFiles(library, store, filesDir).apply {
            owner = ::whenIdle
            openDocument = { document }
            onOpenDocument = ::replaceDocument
            saveLibrary = ::keepLibrary
        }
        pageSaver = PageSaver(pageContext, findViewById(R.id.workshop), copies, covers)
        home = HomeScreen(this, File(filesDir, "covers"), ::onHome)
        findViewById<FrameLayout>(R.id.library).addView(home, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        showLibrary()
        onBackPressedDispatcher.addCallback(this) {
            when {
                inLibrary -> home.back { if (!it) moveTaskToBack(true) }
                findViewById<View>(R.id.panel).visibility == View.VISIBLE -> showNotes(false)
                web.canGoBack() -> web.goBack()
                else -> showLibrary()
            }
        }
        // Wait for the first layout: the page width is needed before loading.
        val before = savedInstanceState?.getString(OPEN_PAGE)
        web.post {
            // Switching between dark and light restarts the screen, so the intent may already be done.
            if (savedInstanceState?.getBoolean(HANDLED) != true) handle(intent)
            else before?.let(::open)
            handled = true
            queue += library.pages.filter { it.wantsCopy }
            saveNext()
        }
        addMissingCovers()
        readTexts()
        Updater.onStopped = { why -> main.post { updateStopped(why) } }
        tellAboutUpdate()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (!inLibrary) outState.putString(OPEN_PAGE, key)
        outState.putBoolean(HANDLED, handled)
    }

    override fun onStart() {
        super.onStart()
        syncSoon(1500)
        lookForUpdate(asked = false)
    }

    override fun onStop() {
        rememberPlace()
        main.removeCallbacks(syncTick)
        syncNow()
        super.onStop()
    }

    override fun onDestroy() {
        main.removeCallbacksAndMessages(null)
        pageSaver.close()
        editor?.dismiss()
        // Off the screen first. A page that is destroyed while a frame of it is being drawn takes the app down.
        for (w in listOf(web, home)) { (w.parent as? ViewGroup)?.removeView(w); w.destroy() }
        disk.shutdown()
        cloud.shutdownNow()
        reading.shutdownNow()
        super.onDestroy()
    }

    /** A file from another app is imported. A link gets a choice. */
    private fun handle(intent: Intent) {
        val files = when (intent.action) {
            Intent.ACTION_VIEW -> listOfNotNull(intent.data)
            Intent.ACTION_SEND -> listOfNotNull(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java))
            Intent.ACTION_SEND_MULTIPLE -> IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
            else -> emptyList()
        }.filter { it.scheme == "content" }
        if (files.isNotEmpty()) return importFiles(files, openAfter = files.size == 1)
        val url = intent.getStringExtra(Intent.EXTRA_TEXT)?.let(InkStore::toAddress) ?: return
        if (intent.action == Intent.ACTION_SEND) offerLink(url) else open(url)
    }

    /** Late answers from a page can arrive after the screen has closed. */
    private fun onDisk(work: () -> Unit) { if (!disk.isShutdown) disk.execute(work) }

    // ---- the library ----

    val inLibrary get() = findViewById<View>(R.id.library).visibility == View.VISIBLE

    private fun showLibrary() {
        rememberPlace()
        findViewById<View>(R.id.library).visibility = View.VISIBLE
        findViewById<View>(R.id.reader).visibility = View.INVISIBLE      // keeps its size, stops drawing
        refreshHome()
    }

    fun importFiles(files: List<Uri>, openAfter: Boolean) {
        if (files.isEmpty()) return
        importing = getString(R.string.importing)
        if (inLibrary) refreshHome()
        thread {
            for (file in files) {
                val result = runCatching {
                    docs.import(file).also { d -> docs.firstPage(d.url)?.let { covers.write(InkStore.nameFor(d.url), it) } }
                }
                main.post { if (!isDestroyed) imported(result, openAfter) }
            }
            main.post { importing = null; if (!isDestroyed && inLibrary) refreshHome() }
        }
    }

    private fun imported(result: Result<Docs.Imported>, openAfter: Boolean) = result.onSuccess { d ->
        val now = System.currentTimeMillis()
        val isNew = library.find(d.url) == null
        val page = library.add(d.url, now)
        if (isNew) page.apply { kind = d.kind; title = d.title }
        putWhere(page, importInto, now)
        if (covers.fileFor(page.key).exists()) page.coverAt = now
        libraryChanged()
        readTexts()
        if (openAfter) open(d.url) else toast(getString(if (isNew) R.string.imported else R.string.already_there, page.name))
    }.onFailure {
        toast(if (it is Epub.Protected) getString(R.string.book_locked) else if (it is Docs.UnknownKind) getString(R.string.unknown_kind, it.name) else getString(R.string.import_failed, it.message))
    }

    private var importing: String? = null
    private var savingText: String? = null
    private var handled = false

    /** Sends the home screen everything it shows. */
    private fun refreshHome() {
        val items = JSONArray()
        for (p in library.pages) {
            val missing = if (p.kind == "web") null else docs.missing(p.url)
            val waiting = when {
                isWaiting(p) -> R.string.state_waiting
                missing == Docs.Missing.FILE -> R.string.state_file
                missing == Docs.Missing.REFUSED -> R.string.state_refused
                missing == Docs.Missing.PDF -> if (email == null) R.string.state_sign_in else R.string.state_converting
                else -> null
            }
            items.put(HomeScreen.item(p, waiting?.let(::getString), sizeOf(p), if (p.kind == "web") p.savedAt > 0 else missing == null))
        }
        val groups = JSONArray()
        for (g in library.groups) groups.put(g.toJson())
        home.show(JSONObject().put("items", items).put("groups", groups)
            .put("theme", theme).put("night", resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES)
            .put("saving", savingText ?: importing).put("welcome", !settings.getBoolean(WELCOMED, false))
            .put("account", email?.let { JSONObject().put("email", it).put("space", settings.getString(SPACE, null)) })
            .put("sync", JSONObject().put("busy", syncBusy).put("problem", syncProblem).put("text", syncText))
            .put("version", version).put("profile", deviceFiles.profile)
            .put("update", JSONObject().put("version", update?.version).put("notes", update?.notes).put("busy", updateBusy).put("text", updateText))
            .put("can", JSONObject().put("sync", true).put("import", true).put("office", true)))
    }

    private val sizes = HashMap<String, String?>()

    /** For the item menu. */
    private fun sizeOf(page: Page): String? = if (page.kind == "web") null else sizes.getOrPut(page.url) {
        docs.folderFor(page.url)?.let(docs::info)?.optLong("size")?.let { Formatter.formatShortFileSize(this, it) }
    }

    /** The same as tapping something on the home screen. */
    fun homeAction(what: String) = onHome(JSONObject().put("what", what))

    /** Where a new item belongs, if a group or folder was open when it was added. */
    private var importInto: JSONObject? = null
    private var openInto: JSONObject? = null
    private fun putWhere(page: Page, message: JSONObject?, now: Long) {
        if (message == null || message.isNull("group")) return
        val group = message.optString("group")
        if (library.groups.any { it.name == group }) library.move(page, group, if (message.isNull("folder")) null else message.optString("folder"), now)
    }

    /** The items a message is about, when it is about several. */
    private fun many(message: JSONObject): List<Page> = message.optJSONArray("urls")?.let { a -> List(a.length()) { a.getString(it) }.mapNotNull(library::find) }.orEmpty()

    private fun onHome(message: JSONObject) {
        val now = System.currentTimeMillis()
        val page = if (message.isNull("url")) null else library.find(message.getString("url"))
        fun change(work: Page.() -> Unit) { page?.apply { work(); changedAt = now }; libraryChanged() }
        when (message.getString("what")) {
            "open" -> {
                lookFor = if (message.isNull("find") || !message.has("find")) null else message
                openInto = message.takeIf { page == null }
                open(message.getString("url"))
            }
            "find" -> find(message.getString("text"))
            "later" -> library.add(message.getString("url"), now).let { putWhere(it, message, now); saveOffline(it) }
            "save" -> page?.let(::saveOffline)
            "favourite" -> change { favourite = !favourite }
            "status" -> change { mark(Status.valueOf(message.getString("status")), now) }
            "rename" -> change { title = message.getString("name"); renamed = true }
            "group" -> change { message.getString("name").let { if (groups.remove(it)) folders.remove(it) else groups += it } }
            "editGroup" -> {
                val name = message.getString("name")
                library.editGroup(if (message.isNull("old")) null else message.getString("old"), name, message.getString("colour"), now, message.optString("cover"))
                if (page != null) change { groups += name } else libraryChanged()
            }
            "deleteGroup" -> { library.deleteGroup(message.getString("name"), now); libraryChanged() }
            "editFolder" -> {
                val group = message.getString("group")
                library.editFolder(group, if (message.isNull("old")) null else message.getString("old"), message.getString("name"), now)
                for (p in many(message)) library.move(p, group, message.getString("name"), now)
                libraryChanged()
            }
            "deleteFolder" -> { library.deleteFolder(message.getString("group"), message.getString("name"), now); libraryChanged() }
            "look" -> { library.look(message.getString("group"), if (message.isNull("folder")) null else message.getString("folder"), message.getJSONObject("look")); libraryChanged() }
            "move" -> { for (p in many(message)) library.move(p, message.getString("group"), if (message.isNull("folder")) null else message.getString("folder"), now); libraryChanged() }
            "statusOf" -> { for (p in many(message)) { p.mark(Status.valueOf(message.getString("status")), now); p.changedAt = now }; libraryChanged() }
            "removeAll" -> for (p in many(message)) remove(p)
            "remove" -> page?.let(::remove)
            "import" -> { importInto = message; pickFiles.launch(Docs.mimes(office = true)) }
            "paste" -> {
                val text = getSystemService(ClipboardManager::class.java).primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)
                val url = text?.toString()?.let(InkStore::toAddress)
                if (url != null) home.offer(url) else home.toast(getString(R.string.no_link_copied))
            }
            "theme" -> { settings.edit().putString(THEME, message.getString("theme")).apply(); applyTheme(); refreshHome() }
            "skipWelcome" -> { settings.edit().putBoolean(WELCOMED, true).apply(); refreshHome() }
            "signIn" -> google.signIn({ googleScreen.launch(IntentSenderRequest.Builder(it).build()) }, ::signedIn)
            "signOut" -> signOut()
            "avatar" -> {
                deviceFiles.profile = JSONObject().put("emoji", message.getString("emoji")).put("colour", message.getString("colour")).put("at", now)
                refreshHome()
                syncSoon()
            }
            "lookForUpdate" -> lookForUpdate(asked = true)
            "update" -> installUpdate()
            "sync" -> syncNow()
            "backUp" -> createBackup.launch("ELIO backup ${java.time.LocalDate.now()}.zip")
            "restore" -> openBackup.launch(arrayOf("application/zip", "application/octet-stream"))
        }
    }

    // ---- updates ----

    private val version get() = packageManager.getPackageInfo(packageName, 0).versionName.orEmpty()
    private var update: Release? = null
    private var updateBusy = false
    private var updateText: String? = null
    private val allowUpdates = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (packageManager.canRequestPackageInstalls()) installUpdate()
    }

    private fun newer(json: String?) = json?.let { runCatching { Release.from(it) }.getOrNull() }?.takeIf { Release.isNewer(it.version, version) }

    /** Looks by itself a few times a day, or right away when [asked]. */
    private fun lookForUpdate(asked: Boolean) {
        if (updateBusy) return
        if (update == null) update = newer(settings.getString(UPDATE, null))
        if (!asked && System.currentTimeMillis() - settings.getLong(UPDATE_CHECKED, 0) < 3 * 3_600_000L) return
        if (asked) { updateText = getString(R.string.update_checking); refreshHome() }
        thread(isDaemon = true) {
            val answer = runCatching { Updater(applicationContext).latestJson() }
            main.post {
                if (isDestroyed || updateBusy) return@post
                answer.onSuccess {
                    settings.edit().putString(UPDATE, it).putLong(UPDATE_CHECKED, System.currentTimeMillis()).apply()
                    update = newer(it)
                    updateText = if (update == null && asked) getString(R.string.update_none) else null
                }.onFailure { updateText = if (asked) getString(R.string.update_offline) else null }
                if (inLibrary) refreshHome()
            }
        }
    }

    private fun installUpdate() {
        val release = update ?: return
        if (updateBusy) return
        if (!packageManager.canRequestPackageInstalls()) {
            Toast.makeText(this, R.string.update_allow, Toast.LENGTH_LONG).show()
            allowUpdates.launch(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")))
            return
        }
        fun say(text: String) { updateText = text; if (inLibrary) refreshHome() }
        updateBusy = true
        say(getString(R.string.update_loading, 0))
        thread {
            val updater = Updater(applicationContext)
            val result = runCatching {
                val file = updater.download(release) { percent -> main.post { if (!isDestroyed && updateBusy) say(getString(R.string.update_loading, percent)) } }
                main.post { say(getString(R.string.update_installing)) }
                disk.submit {}.get()        // every note is on disk before Android closes the app
                updater.install(file)
            }
            main.post { result.onFailure { updateStopped(it.message.orEmpty()) } }
        }
    }

    private fun updateStopped(why: String?) {
        if (isDestroyed) return
        updateBusy = false
        updateText = if (why == null) getString(R.string.update_stopped) else getString(R.string.update_failed, why)
        toast(updateText!!)
        if (inLibrary) refreshHome()
    }

    /** The first start after an update says so. */
    private fun tellAboutUpdate() {
        val before = settings.getString(SEEN_VERSION, null)
        if (before == version) return
        settings.edit().putString(SEEN_VERSION, version).apply()
        if (before != null) home.toast(getString(R.string.updated, version))
    }

    // ---- Google Drive ----

    private fun signedIn(result: Result<String>) {
        result.onFailure { e ->
            if (GoogleAccount.isCancelled(e)) return
            syncProblem = true
            syncText = explain(e)
            toast(syncText!!)
            refreshHome()
        }.onSuccess { token ->
            syncText = getString(R.string.signing_in)
            refreshHome()
            cloud.execute {
                val account = runCatching { DriveClient({ token }).account() }
                main.post {
                    if (isDestroyed) return@post
                    account.onSuccess {
                        settings.edit().putString(ACCOUNT, it.email).putBoolean(WELCOMED, true).putString(SPACE, spaceOf(it)).apply()
                        syncProblem = false
                        syncText = null
                        toast(getString(R.string.signed_in, it.email))
                        syncNow()
                    }.onFailure { syncProblem = true; syncText = explain(it); toast(syncText!!) }
                    refreshHome()
                }
            }
        }
    }

    private fun spaceOf(a: DriveClient.Account) = if (a.limit <= 0) null else
        getString(R.string.space, Formatter.formatShortFileSize(this, a.used), Formatter.formatShortFileSize(this, a.limit))

    private fun signOut() {
        settings.edit().remove(ACCOUNT).remove(SPACE).apply()
        google.forget()
        syncText = null
        syncProblem = false
        // Forget what was agreed, so another account starts fresh. The library itself stays.
        cloud.execute { File(filesDir, "sync").deleteRecursively() }
        refreshHome()
    }

    private fun syncSoon(delay: Long = 12_000) {
        if (email == null) return
        main.removeCallbacks(syncTick)
        main.postDelayed(syncTick, delay)
    }

    private fun syncNow() {
        val account = email ?: return
        if (syncBusy) { syncAgain = true; return }
        val network = getSystemService(ConnectivityManager::class.java)
        if (network.activeNetwork == null && remoteForTests == null) {
            syncText = getString(R.string.sync_offline)
            if (inLibrary) refreshHome()
            return syncSoon(60_000)
        }
        val large = !network.isActiveNetworkMetered
        syncBusy = true
        syncAgain = false
        if (inLibrary) refreshHome()
        cloud.execute {
            var changed = false
            val result = runCatching {
                val drive = remoteForTests ?: DriveClient({ renew -> google.token(account, renew) })
                val engine = SyncEngine(deviceFiles, drive, File(filesDir, "sync"))
                try {
                    engine.run(large, progress = { name -> main.post { syncText = getString(R.string.sync_moving, name); if (inLibrary) refreshHome() } },
                        stop = { cloud.isShutdown })
                } finally { changed = engine.changedHere }
                (drive as? DriveClient)?.account()
            }
            main.post {
                if (isDestroyed) return@post
                syncBusy = false
                result.onSuccess {
                    syncProblem = false
                    it?.let { a -> settings.edit().putString(SPACE, spaceOf(a)).apply() }
                    val time = DateFormat.getTimeFormat(this).format(java.util.Date())
                    syncText = getString(if (large) R.string.sync_done else R.string.sync_done_metered, time)
                }.onFailure { syncProblem = it !is java.io.IOException || it is DriveClient.DriveProblem; syncText = explain(it) }
                if (changed) { sizes.clear(); library.changed(); addMissingCovers(); readTexts() }
                if (result.isSuccess) saveWanted()
                if (inLibrary) refreshHome()
                syncSoon(if (syncAgain) 3_000 else 60_000)
            }
        }
    }

    private fun explain(e: Throwable): String {
        val cause = generateSequence(e) { it.cause }.toList()
        return when {
            cause.any(GoogleAccount::isSetupMissing) -> getString(R.string.setup_missing)
            cause.any { it is GoogleAccount.NeedsSignIn } -> getString(R.string.sign_in_again)
            cause.any { it is DriveClient.DriveProblem && it.reason == "accessNotConfigured" } -> getString(R.string.drive_off)
            cause.any { it is DriveClient.DriveProblem && it.reason == "storageQuotaExceeded" } -> getString(R.string.drive_full)
            cause.any { it is java.io.IOException && it !is DriveClient.DriveProblem } -> getString(R.string.sync_offline)
            else -> getString(R.string.sync_failed, cause.last().message ?: cause.last().javaClass.simpleName)
        }
    }

    /** For the sync: runs [work] on the main thread, but never in the middle of a stroke or while a note is being typed. */
    private fun whenIdle(work: () -> Unit) {
        // Already on the main thread, inside an earlier step. Waiting for it here would freeze the app.
        if (Looper.myLooper() == Looper.getMainLooper()) return work()
        val task = FutureTask { disk.submit {}.get(); work() }
        fun attempt() {
            if (isDestroyed) task.cancel(false)
            else if (web.isWriting || erasing.isNotEmpty() || editor?.isShowing == true) main.postDelayed(::attempt, 300)
            else task.run()
        }
        main.post(::attempt)
        task.get()
    }

    /** Notes from another device arrived for the page that is open. */
    private fun replaceDocument(merged: InkDocument) {
        val url = key ?: return
        if (merged.layoutWidth != inkWidth(url)) {      // its lines wrap differently now, so it has to load again
            library.find(url)?.place?.let { resumeAt = it }
            key = null
            document = null
            if (inLibrary) web.loadUrl("about:blank") else open(url)
            return
        }
        document = merged
        merged.marks.forEach { it.hidden = it.anchor != null }
        history.clear()
        refresh()
        locateInk()
    }

    private val theme get() = settings.getString(THEME, "dark")!!

    /** Android keeps this choice and restarts the screen if it changes anything. */
    private fun applyTheme() {
        if (theme == appliedTheme) return       // once per start, so this can never go round in circles
        appliedTheme = theme
        if (Build.VERSION.SDK_INT >= 31) getSystemService(UiModeManager::class.java).setApplicationNightMode(when (theme) {
            "dark" -> UiModeManager.MODE_NIGHT_YES
            "light" -> UiModeManager.MODE_NIGHT_NO
            else -> UiModeManager.MODE_NIGHT_AUTO
        })
    }

    /** Pages from before 0.4 have no cover yet. */
    private fun addMissingCovers() {
        val missing = library.pages.filter { it.coverAt == 0L && (it.savedAt > 0 || docs.hasPicture(it.url)) }.map { Triple(it.url, it.key, copyFolder(it.url)) }
        if (missing.isEmpty()) return
        thread(isDaemon = true) {
            for ((url, key, folder) in missing) {
                val made = if (Docs.isDoc(url)) docs.firstPage(url)?.let { covers.write(key, it) } == true else covers.fromCopy(key, url, folder)
                if (made) main.post { gotCover(url) }
            }
        }
    }

    private fun gotCover(url: String) {
        if (isDestroyed) return
        library.find(url)?.coverAt = System.currentTimeMillis()
        libraryChanged()
    }

    private fun showReader() {
        findViewById<View>(R.id.library).visibility = View.GONE
        findViewById<View>(R.id.reader).visibility = View.VISIBLE
    }

    /** A link from another app: the home screen asks what to do with it. */
    private fun offerLink(url: String) {
        showLibrary()
        home.offer(url)
    }

    fun isWaiting(page: Page) = page === saving || page in queue

    /** Something the reader did changed the library: store it, show it, and tell Drive soon. */
    fun libraryChanged() {
        keepLibrary()
        if (syncBusy) syncAgain = true      // what changes during a sync should not wait for the next minute
        syncSoon()
    }

    private fun keepLibrary() {
        library.changed()
        val json = library.toJson()
        onDisk {
            try { library.write(json) } catch (e: Exception) { main.post { toast(getString(R.string.save_failed, e.message)) } }
        }
        findViewById<View>(R.id.keep).isSelected = key?.let(library::find)?.savedAt?.let { it > 0 } == true
        if (inLibrary) refreshHome()
    }

    fun saveOffline(page: Page) {
        if (!isWaiting(page)) queue += page
        page.wantsCopy = true
        libraryChanged()
        saveNext()
    }

    private val triedWanted = mutableSetOf<String>()

    /** Links added on a computer: the first device that sees one saves the page. Once per start, so a page that is gone is not asked for forever. */
    private fun saveWanted() = library.pages.filter { it.wanted && it.savedAt == 0L && it.kind == "web" && triedWanted.add(it.url) }.forEach(::saveOffline)

    private fun saveNext() {
        if (saving != null) return
        val page = queue.removeFirstOrNull() ?: return
        saving = page
        fun progress(files: Int) {
            savingText = getString(R.string.saving, page.name, files)
            if (inLibrary) refreshHome()
        }
        progress(0)
        val width = widthFor(page.url)
        pageSaver.save(page.url, width, script(width), ::progress) { result ->
            saving = null
            savingText = null
            page.wantsCopy = false
            result.onSuccess { saved ->
                // It may have been removed from the library in the meantime.
                if (page in library.pages) library.moved(page, saved.url, System.currentTimeMillis()).apply {
                    if (saved.title.isNotBlank() && !renamed) title = saved.title
                    if (saved.cover) coverAt = System.currentTimeMillis()
                    savedAt = System.currentTimeMillis()
                    if (wanted) { wanted = false; changedAt = savedAt }
                    this.width = saved.width
                    toast(getString(R.string.saved, name))
                } else onDisk { copyFolder(saved.url).deleteRecursively() }
            }.onFailure { toast(getString(R.string.save_page_failed, page.name, it.message)) }
            libraryChanged()
            readTexts()
            saveNext()
        }
    }

    private fun copyFolder(url: String) = File(filesDir, "pages/${InkStore.nameFor(url)}")

    fun remove(page: Page) {
        library.remove(page, System.currentTimeMillis())
        queue -= page
        if (key == page.url) closePage()
        libraryChanged()
        onDisk {
            store.delete(page.url)
            copyFolder(page.url).deleteRecursively()
            covers.fileFor(page.key).delete()
            texts.fileFor(page.key).delete()
            docs.folderFor(page.url)?.deleteRecursively()
        }
    }

    /** Forgets the open page, so nothing in memory can overwrite the files. */
    private fun closePage() {
        main.removeCallbacks(rememberPlace)
        key = null
        document = null
        serving = null
        web.loadUrl("about:blank")
        refresh()
    }

    private fun backup() = Backup(filesDir, File(cacheDir, "restore"))

    fun writeBackup(to: Uri) = cloud.execute {
        disk.submit {}.get()
        val result = runCatching { contentResolver.openOutputStream(to, "wt")!!.use { backup().write(it) } }
        main.post { toast(result.fold({ getString(R.string.backed_up) }, { getString(R.string.backup_failed, it.message) })) }
    }

    fun readBackup(from: Uri) {
        closePage()
        cloud.execute {
            disk.submit {}.get()
            val result = runCatching { contentResolver.openInputStream(from)!!.use { backup().restore(it) } }
            main.post {
                result.onSuccess { restored ->
                    library.include(restored.library) { url -> copyFolder(url).exists() }
                    for (p in library.pages) p.notes = runCatching { store.load(p.url)?.count }.getOrNull() ?: p.notes
                    libraryChanged()
                    toast(if (restored.notCombined == 0) getString(R.string.restored) else getString(R.string.restored_partly, restored.notCombined))
                }.onFailure {
                    toast(getString(R.string.backup_failed, if (it is Backup.NotABackup) getString(R.string.not_a_backup) else it.message))
                }
            }
        }
    }

    // ---- where the reader stopped ----

    override fun onScrolled() {
        main.removeCallbacks(rememberPlace)
        main.postDelayed(rememberPlace, 700)
    }

    private fun rememberPlace() {
        main.removeCallbacks(rememberPlace)
        val page = key?.let(library::find) ?: return
        if (inLibrary || resumeAt != null) return
        val at = key
        web.evaluateJavascript("window.__elio && document.body ? __elio.where() : null") { result ->
            val place = JSONTokener(result).nextValue() as? JSONObject ?: return@evaluateJavascript
            if (key != at || isDestroyed) return@evaluateJavascript
            page.place = place.toString()
            page.progress = place.optDouble("progress", page.progress)
            libraryChanged()
        }
    }

    // ---- the page ----

    private fun setUpPage() {
        val wetInk = InProgressStrokesView(this)
        web = InkWebView(pageContext, wetInk)
        web.listener = this
        PageSaver.setUp(web)
        // The page can only say "my layout changed". It gets no access to ink or files.
        web.addJavascriptInterface(object {
            @JavascriptInterface
            fun layoutChanged() { main.post { locateInk(); findPageTops() } }
        }, "ElioApp")
        web.webViewClient = object : WebViewClient() {
            override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) = showInkFor(url)
            override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
                if (clearHistoryOnce) { view.clearHistory(); clearHistoryOnce = false }
                showInkFor(url)
            }
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                val url = request.url.toString()
                if (request.url.host?.endsWith("." + Docs.HOST) == true) return docs.respond(request.url)
                if (request.isForMainFrame) serving = library.folderFor(url)?.let { runCatching { OfflineCopy(it) }.getOrNull() }
                return if (request.method == "GET") serving?.respond(url) else null
            }
            override fun onPageFinished(view: WebView, url: String) {
                named(url, view.title)
                val wanted = lookFor
                if (wanted != null) showFound(wanted) else resumeAt?.let { view.evaluateJavascript("window.__elio?.resume($it)", null) }
                resumeAt = null
                main.postDelayed({ rememberText(url) }, 4000)
                main.postDelayed({ coverFromReader(url) }, 2500)
            }
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) =
                request.url.scheme != "https" && request.url.scheme != "http"
            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (request.isForMainFrame) toast(getString(R.string.load_failed, error.description))
            }
        }
        web.webChromeClient = object : WebChromeClient() {
            override fun onReceivedTitle(view: WebView, title: String?) = named(view.url, title)
        }
        findViewById<FrameLayout>(R.id.page).apply {
            addView(web, 0, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            addView(wetInk, 1, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        }
    }

    private fun coverFromReader(url: String) {
        val page = library.find(url) ?: return
        if (page.coverAt > 0 || page.url != key || inLibrary) return
        web.hideInk = true
        val picture = runCatching { Covers.picture(web) }.getOrNull()
        web.hideInk = false
        Covers.ask(web) { addresses ->
            thread(isDaemon = true) {
                if (covers.download(page.key, addresses) || picture != null && covers.write(page.key, picture)) main.post { gotCover(page.url) }
            }
        }
    }

    private fun named(url: String?, title: String?) {
        if (url != null && InkStore.pageKey(url) == key) main.post { showTitle() }
        val page = url?.let(library::find) ?: return
        if (page.renamed || page.kind != "web" && page.kind != "html" || title.isNullOrBlank() || title == page.title || title.startsWith("http") || url.contains(title)) return
        page.title = title
        libraryChanged()
    }

    private fun viewWidth() = (web.width / resources.displayMetrics.density).roundToInt()

    /** A page keeps the width it was first opened with, even after the screen is turned. */
    private fun widthFor(url: String): Int = if (docs.pdfFor(url) != null) Docs.PDF_WIDTH else if (docs.isBook(url)) viewWidth() else runCatching { store.load(InkStore.pageKey(url)) }.getOrNull()?.layoutWidth
        ?: library.find(url)?.width?.takeIf { it > 0 } ?: viewWidth()

    private fun script(width: Int) = assets.open("elio.js").bufferedReader().use { it.readText() }
        .replace("__WIDTH__", width.toString())
        .replace("__SCALE__", String.format(Locale.ROOT, "%.4f", viewWidth().toFloat() / width)) + "\nwindow.__elioBookSize = ${settings.getInt(BOOK_SIZE, 20)};"

    /** In a book, notes hold on to words. So its text may be as wide as each screen likes, and all devices write down the same number. */
    private fun inkWidth(url: String) = if (docs.isBook(url)) BOOK_WIDTH else layoutWidth

    fun open(url: String) {
        rememberPlace()
        val target = library.find(url)?.url ?: url
        if (InkStore.pageKey(target) == key) {      // still open behind the library
            library.find(target)?.opened = System.currentTimeMillis()
            showReader()
            lookFor?.let(::showFound)
            libraryChanged()
            return
        }
        val width = widthFor(target)
        script?.remove()
        script = PageSaver.inject(web, script(width))
        layoutWidth = width
        showReader()
        // Back should lead to the library, not to the page that was open before.
        clearHistoryOnce = true
        web.loadUrl(target)
    }

    private var clearHistoryOnce = false

    private var layoutWidth = 0

    private fun showInkFor(url: String) {
        if (!url.startsWith("http")) return
        findViewById<View>(R.id.keep).visibility = if (Docs.isDoc(url)) View.GONE else View.VISIBLE
        findViewById<View>(R.id.contents).visibility = if (docs.isBook(url)) View.VISIBLE else View.GONE
        pageTops = null
        val newKey = InkStore.pageKey(url)
        if (newKey == key) return
        key = newKey
        showTitle()
        showBar(true)
        history.clear()
        erasing.clear()
        val page = library.find(newKey)
        resumeAt = page?.place
        if (page != null) {
            page.opened = System.currentTimeMillis()
            if (page.startedAt == 0L && page.status != Status.FINISHED) page.startedAt = page.opened
            if (page.status == Status.TO_READ) page.mark(Status.READING, page.opened)
        }
        libraryChanged()
        document = try {
            store.load(newKey) ?: InkDocument(newKey, inkWidth(newKey))
        } catch (e: Exception) {
            toast(getString(R.string.ink_unreadable))
            null
        }
        // Not drawn until the page says where each paragraph is.
        document?.marks?.forEach { it.hidden = it.anchor != null }
        refresh()
        locateInk()
    }

    // ---- ink ----

    /** Every change goes through here: the page, undo and the saved file always agree. */
    private fun apply(removed: List<Mark>, added: List<Mark>) {
        val doc = document ?: return toast(getString(R.string.ink_unreadable))
        doc.marks.removeAll(removed.toSet())
        doc.marks.addAll(added)
        history.did(Change(removed, added))
        refresh()
        save()
        added.filter { it.anchor == null }.forEach { attach(doc, it) }
        // Notes are worth little without the page, so the first one also saves the page.
        if (library.find(doc.url) == null) keepOpenPage()
    }

    /** Puts the open page into the library and saves it, or updates its copy. */
    private fun keepOpenPage() {
        val url = key ?: return
        val now = System.currentTimeMillis()
        val isNew = library.find(url) == null
        val page = library.add(url, now).apply {
            opened = now
            if (status == Status.TO_READ) mark(Status.READING, now)
            notes = document?.count ?: 0
        }
        if (isNew && openInto?.optString("url")?.let(InkStore::pageKey) == url) putWhere(page, openInto, now)
        named(url, web.title)
        saveOffline(page)
        rememberPlace()
    }

    /** Remembers which paragraph a new mark belongs to. */
    private fun attach(doc: InkDocument, mark: Mark) {
        val js = String.format(Locale.ROOT, "window.__elio ? __elio.find(%f, %f) : null", mark.x, mark.y)
        web.evaluateJavascript(js) { result ->
            val a = JSONTokener(result).nextValue() as? JSONObject ?: return@evaluateJavascript
            mark.anchor = Anchor(a.getString("text"), a.getInt("n"), a.getDouble("x").toFloat(), a.getDouble("y").toFloat())
            if (document === doc) save()
        }
    }

    override fun onPen(down: Boolean) = palette.penIsDown(down)
    override fun onFingerMoved(up: Boolean) = showBar(!up)

    override fun onStrokeDrawn(stroke: InkStroke) {
        val doc = document
        if (!stroke.highlighter || doc == null || !docs.isBook(doc.url)) return apply(emptyList(), listOf(stroke))
        // In a book a highlight belongs to its words, one by one, so it stays on them at any text size.
        val step = maxOf(1, stroke.points.size / 60)
        val line = JSONArray().also { a -> (stroke.points.filterIndexed { i, _ -> i % step == 0 } + stroke.points.last()).forEach { a.put(JSONArray().put(it.x.toDouble()).put(it.y.toDouble())) } }
        web.evaluateJavascript("window.__elio?.words ? __elio.words($line) : null") { r ->
            if (document !== doc) return@evaluateJavascript
            val words = runCatching { JSONArray(r) }.getOrNull()
            val marks = List(words?.length() ?: 0) { i ->
                val w = words!!.getJSONObject(i)
                fun n(name: String) = w.getDouble(name).toFloat()
                val high = n("h") * .94f
                val end = high * InkWebView.WORD_END
                val y = n("y") + n("h") / 2
                val from = n("x") + end
                InkStroke(stroke.color, high, listOf(InkPoint(from, y, .5f, 0), InkPoint(maxOf(from + 1, n("x") + n("w") - end), y, .5f, 60)), Anchor(w.getString("text"), 0, n("x"), n("y")), highlighter = true)
            }
            apply(emptyList(), marks.ifEmpty { listOf(stroke) })
        }
    }

    override fun onSelected(marks: Set<Mark>) {
        findViewById<View>(R.id.selection).visibility = if (marks.isEmpty()) View.GONE else View.VISIBLE
        findViewById<TextView>(R.id.selected).text = resources.getQuantityString(R.plurals.selected, InkDocument("", 0, marks.toMutableList()).count, InkDocument("", 0, marks.toMutableList()).count)
    }

    override fun onSelectionMoved(marks: Set<Mark>, byX: Float, byY: Float) = replaceSelection(marks, marks.map { it.moved(byX, byY) })

    private fun replaceSelection(old: Set<Mark>, new: List<Mark>) {
        apply(old.toList(), new)
        web.select(new.toSet())
    }

    override fun onTap(note: Note?, pageX: Float, pageY: Float) {
        if (note != null) return edit(note, note.comment, note.x, note.y)
        edit(null, web.tool == Tool.COMMENT, pageX, pageY)
    }

    override fun onNoteMoved(note: Note, byX: Float, byY: Float) = apply(listOf(note), listOf(note.moved(byX, byY)))

    /** Opens the box for a new note, or for [old]. */
    private fun edit(old: Note?, comment: Boolean, x: Float, y: Float) {
        if (document == null) return toast(getString(R.string.ink_unreadable))
        if (editor?.isShowing == true) return
        val doc = document
        val input = EditText(this).apply {
            id = R.id.note_input
            setText(old?.text)
            setSelection(length())
            minLines = 3
            maxLines = 10
            gravity = Gravity.TOP
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        }
        val margin = (20 * resources.displayMetrics.density).roundToInt()
        val box = FrameLayout(this).apply { setPadding(margin, margin / 2, margin, 0); addView(input) }
        editor = AlertDialog.Builder(this)
            .setTitle(if (comment) R.string.write_comment else R.string.write_text)
            .setView(box)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.save) { _, _ ->
                val text = input.text.toString().trim()
                if (document !== doc || text == old?.text.orEmpty()) return@setPositiveButton
                val removed = listOfNotNull(old)
                val added = if (text.isEmpty()) emptyList()
                    else listOf(Note(comment, x, y, old?.color ?: web.penColor, text, old?.anchor).also {
                        it.dx = old?.dx ?: 0f
                        it.dy = old?.dy ?: 0f
                        it.k = old?.k ?: 1f
                    })
                apply(removed, added)
            }
            .apply { if (old != null) setNeutralButton(R.string.delete) { _, _ -> if (document === doc) apply(listOf(old), emptyList()) } }
            .create()
            .also {
                it.setCanceledOnTouchOutside(false)     // a stray palm must not throw away typing
                it.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE or WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
                it.show()
            }
        input.requestFocus()
    }

    var editor: AlertDialog? = null
        private set

    override fun onErase(pageX: Float, pageY: Float, radius: Float) {
        val doc = document ?: return
        val hit = doc.strokes.filter { it.touches(pageX, pageY, radius) }
        if (hit.isEmpty()) return
        doc.marks.removeAll(hit.toSet())
        erasing += hit
        refresh()
    }

    override fun onEraseEnd() {
        if (erasing.isEmpty()) return
        history.did(Change(erasing.toList(), emptyList()))
        erasing.clear()
        save()
    }

    private fun step(back: Boolean) {
        val doc = document ?: return
        if (!(if (back) history.undo(doc.marks) else history.redo(doc.marks))) return
        refresh()
        locateInk()
        save()
    }

    private fun refresh() {
        web.marks = document?.marks?.toList().orEmpty()
        val notes = document?.notes.orEmpty().sortedBy { it.nowY(it.y) }
        findViewById<View>(R.id.empty).visibility = if (notes.isEmpty()) View.VISIBLE else View.GONE
        findViewById<ListView>(R.id.list).apply {
            adapter = object : ArrayAdapter<Note>(this@MainActivity, android.R.layout.simple_list_item_2, android.R.id.text1, notes) {
                override fun getView(position: Int, convertView: View?, parent: ViewGroup): View =
                    super.getView(position, convertView, parent).also {
                        val note = notes[position]
                        it.findViewById<TextView>(android.R.id.text1).text = note.text
                        it.findViewById<TextView>(android.R.id.text2).apply {
                            text = note.anchor?.text ?: pageOf(note)?.let { p -> getString(R.string.page_number, p) }
                            maxLines = 1
                            ellipsize = TextUtils.TruncateAt.END
                        }
                    }
            }
            setOnItemClickListener { _, _, i, _ -> show(notes[i]) }
        }
    }

    /** Where each page of an open PDF begins. */
    private var pageTops: List<Double>? = null
    private fun pageOf(note: Note): Int? = pageTops?.let { tops -> tops.indexOfLast { it <= note.y }.coerceAtLeast(0) + 1 }

    private fun findPageTops() {
        if (pageTops != null || key?.let(Docs::isDoc) != true) return
        val at = key
        web.evaluateJavascript("window.__elioTops || null") { r ->
            val tops = runCatching { JSONArray(r) }.getOrNull() ?: return@evaluateJavascript
            if (key != at) return@evaluateJavascript
            pageTops = List(tops.length()) { tops.getDouble(it) }
            refresh()
        }
    }

    private fun show(note: Note) {
        if (note.hidden) return toast(getString(R.string.inside_closed))
        web.evaluateJavascript(String.format(Locale.ROOT, "scrollTo(0, %f - innerHeight / 3)", note.nowY(note.y)), null)
    }

    /** Asks the page where the anchored paragraphs are now, and moves the ink with them. */
    private fun locateInk() {
        val doc = document ?: return
        val anchored = doc.marks.filter { it.anchor != null }
        if (anchored.isEmpty() || locatePending) return
        locatePending = true
        val wanted = JSONArray()
        anchored.forEach { wanted.put(JSONObject().put("text", it.anchor!!.text).put("n", it.anchor!!.occurrence)) }
        web.evaluateJavascript("window.__elio && document.body ? __elio.locate($wanted) : null") { result ->
            locatePending = false
            if (document !== doc) return@evaluateJavascript locateInk()
            val places = JSONTokener(result).nextValue() as? JSONArray ?: return@evaluateJavascript
            anchored.forEachIndexed { i, mark ->
                val anchor = mark.anchor!!
                when (val place = places.get(i)) {
                    is JSONArray -> {
                        mark.dx = place.getDouble(0).toFloat() - anchor.x
                        mark.dy = place.getDouble(1).toFloat() - anchor.y
                        mark.k = place.optDouble(2, 1.0).toFloat()
                        mark.hidden = false
                    }
                    "hidden" -> mark.hidden = true      // inside a closed section
                    else -> mark.hidden = false         // text changed: show it where it was drawn
                }
            }
            web.invalidate()
        }
    }

    private fun save() {
        val doc = document ?: return
        val json = doc.toJson()
        library.find(doc.url)?.let { it.notes = doc.count; it.notedAt = System.currentTimeMillis(); libraryChanged() }
        onDisk {
            try {
                store.save(doc.url, json)
            } catch (e: Exception) {
                main.post { toast(getString(R.string.save_failed, e.message)) }
            }
        }
    }

    // ---- toolbar ----

    private fun setUpTools() {
        val tools = mapOf(R.id.pen to Tool.PEN, R.id.highlighter to Tool.HIGHLIGHTER, R.id.text to Tool.TEXT,
            R.id.comment to Tool.COMMENT, R.id.eraser to Tool.ERASER, R.id.lasso to Tool.LASSO, R.id.hand to Tool.HAND)
        val swatches = listOf(R.id.colour1, R.id.colour2, R.id.colour3)
        val sizes = listOf(R.id.size1, R.id.size2, R.id.size3)
        web.penColor = settings.getInt("pen_colour", PEN_COLOURS[1])
        web.penSize = settings.getFloat("pen_size", PEN_SIZES[1])
        web.highlighterColor = settings.getInt("highlighter_colour", HIGHLIGHTER_COLOURS[0])
        web.highlighterSize = settings.getFloat("highlighter_size", HIGHLIGHTER_SIZES[1])
        fun remember() = settings.edit().putInt("pen_colour", web.penColor).putFloat("pen_size", web.penSize)
            .putInt("highlighter_colour", web.highlighterColor).putFloat("highlighter_size", web.highlighterSize).apply()

        fun show() {
            val marker = web.tool == Tool.HIGHLIGHTER
            val coloured = marker || web.tool == Tool.PEN || web.tool == Tool.TEXT || web.tool == Tool.LASSO
            val sized = marker || web.tool == Tool.PEN
            tools.forEach { (id, tool) -> findViewById<View>(id).isSelected = web.tool == tool }
            val chosen = findViewById<ImageButton>(tools.entries.first { it.value == web.tool }.key).drawable.constantState!!.newDrawable(resources).mutate()
            findViewById<ImageButton>(R.id.current).apply {
                isSelected = true
                setImageDrawable(chosen)
            }
            swatches.forEachIndexed { i, id ->
                val c = (if (marker) HIGHLIGHTER_COLOURS else PEN_COLOURS)[i]
                findViewById<ImageButton>(id).apply {
                    setColorFilter(c)
                    isEnabled = coloured
                    alpha = if (coloured) 1f else 0.3f
                    isSelected = coloured && web.tool != Tool.LASSO && c == (if (marker) web.highlighterColor else web.penColor)
                }
            }
            sizes.forEachIndexed { i, id ->
                findViewById<ImageButton>(id).apply {
                    isEnabled = sized
                    alpha = if (sized) 1f else 0.3f
                    isSelected = sized && if (marker) web.highlighterSize == HIGHLIGHTER_SIZES[i] else web.penSize == PEN_SIZES[i]
                }
            }
        }
        tools.forEach { (id, tool) -> findViewById<View>(id).setOnClickListener { web.tool = tool; show() } }
        swatches.forEachIndexed { i, id -> findViewById<View>(id).setOnClickListener {
            if (web.tool == Tool.LASSO) {       // gives the selection another colour. Highlights take the marker's own colours
                val old = web.selected.filter { it !is Note || !it.comment }.toSet()
                fun colour(m: Mark) = if (m is InkStroke && m.highlighter) HIGHLIGHTER_COLOURS[i] else PEN_COLOURS[i]
                if (old.isNotEmpty()) replaceSelection(old, old.map { m -> m.moved(0f, 0f, colour(m)) })
                return@setOnClickListener
            }
            if (web.tool == Tool.HIGHLIGHTER) web.highlighterColor = HIGHLIGHTER_COLOURS[i] else web.penColor = PEN_COLOURS[i]
            remember()
            show()
        } }
        sizes.forEachIndexed { i, id -> findViewById<View>(id).setOnClickListener {
            if (web.tool == Tool.HIGHLIGHTER) web.highlighterSize = HIGHLIGHTER_SIZES[i] else web.penSize = PEN_SIZES[i]
            remember()
            show()
        } }
        show()

        findViewById<View>(R.id.delete_selection).setOnClickListener { apply(web.selected.toList(), emptyList()); web.select(emptySet()) }
        findViewById<View>(R.id.copy_selection).setOnClickListener {
            val copies = web.selected.map { it.moved(24f, 24f) }
            apply(emptyList(), copies)
            web.select(copies.toSet())
        }
        findViewById<View>(R.id.end_selection).setOnClickListener { web.select(emptySet()) }
        findViewById<View>(R.id.contents).setOnClickListener { showContents() }
        findViewById<View>(R.id.export).setOnClickListener { export() }
        findViewById<View>(R.id.undo).setOnClickListener { step(back = true) }
        findViewById<View>(R.id.redo).setOnClickListener { step(back = false) }
        findViewById<View>(R.id.notes).setOnClickListener { showNotes(!it.isSelected) }
        findViewById<View>(R.id.close_notes).setOnClickListener { showNotes(false) }
        fun rememberPalette() = settings.edit().putString(PALETTE_EDGE, palette.edge.name).putFloat(PALETTE_ALONG, palette.along).putBoolean(PALETTE_FOLDED, palette.folded).apply()
        palette.topInset = barHeight
        palette.restore(ToolPalette.Edge.entries.find { it.name == settings.getString(PALETTE_EDGE, null) } ?: ToolPalette.Edge.BOTTOM,
            settings.getFloat(PALETTE_ALONG, .5f), settings.getBoolean(PALETTE_FOLDED, false))
        palette.onChanged = ::rememberPalette
        findViewById<View>(R.id.fold).setOnClickListener { palette.folded = true; rememberPalette() }
        findViewById<View>(R.id.current).setOnClickListener { palette.folded = false; rememberPalette() }
        val night = findViewById<View>(R.id.night)
        fun showNight() { web.night = settings.getBoolean(NIGHT_PAGES, false); night.isSelected = web.night }
        night.setOnClickListener { settings.edit().putBoolean(NIGHT_PAGES, !web.night).apply(); showNight() }
        showNight()
        findViewById<View>(R.id.home).setOnClickListener { showLibrary() }
        findViewById<View>(R.id.logo).setOnClickListener { showLibrary(); home.top() }
        // A phone has no room for both. Its back gesture does what the arrow does.
        if (resources.configuration.screenWidthDp < 600) findViewById<View>(R.id.home).visibility = View.GONE
        findViewById<View>(R.id.keep).setOnClickListener { keepOpenPage() }
        findViewById<View>(R.id.title_box).setOnClickListener { editLink() }
    }

    private fun showNotes(open: Boolean) {
        findViewById<View>(R.id.notes).isSelected = open
        findViewById<View>(R.id.panel).apply {
            (layoutParams as FrameLayout.LayoutParams).gravity = if (palette.edge == ToolPalette.Edge.RIGHT) Gravity.START else Gravity.END
            visibility = if (open) View.VISIBLE else View.GONE
            requestLayout()
        }
    }

    // ---- books ----

    /** The chapters, and larger or smaller text. */
    private fun showContents() {
        web.evaluateJavascript("window.__elioBook ? [__elioBook.size, __elioBook.contents] : null") { r ->
            val a = runCatching { JSONArray(r) }.getOrNull() ?: return@evaluateJavascript
            val chapters = a.getJSONArray(1).let { c -> List(c.length()) { c.getJSONObject(it) } }
            val dp = resources.displayMetrics.density
            val label = TextView(this).apply { textSize = 17f; gravity = Gravity.CENTER; setTextColor(getColor(R.color.ink)); text = getString(R.string.text_size, a.getInt(0) * 5) }
            fun step(by: Int, sign: String, name: Int) = android.widget.Button(this).apply {
                text = sign; textSize = 20f; contentDescription = getString(name)
                setOnClickListener { setTextSize(by) { label.text = getString(R.string.text_size, it * 5) } }
            }
            val sizes = android.widget.LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding((16 * dp).roundToInt(), (12 * dp).roundToInt(), (16 * dp).roundToInt(), 0)
                addView(step(-2, "A−", R.string.smaller_text))
                addView(label, android.widget.LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                addView(step(2, "A+", R.string.larger_text))
            }
            editor = AlertDialog.Builder(this).setCustomTitle(sizes)
                .setItems(chapters.map { "\u2003".repeat(it.optInt("depth").coerceAtMost(4)) + it.getString("title") }.toTypedArray()) { _, i ->
                    web.evaluateJavascript("__elioBook.go(${JSONObject.quote(chapters[i].getString("id"))})", null)
                }.setPositiveButton(R.string.close, null).show()
        }
    }

    fun setTextSize(by: Int, then: (Int) -> Unit = {}) = web.evaluateJavascript("__elioBook.setSize(__elioBook.size + $by)") { r ->
        val size = r.toDoubleOrNull()?.toInt() ?: return@evaluateJavascript
        settings.edit().putInt(BOOK_SIZE, size).apply()
        then(size)
        locateInk()
    }

    // ---- searching inside ----

    /** A search result that was tapped: where to go once the page is there. */
    private var lookFor: JSONObject? = null

    private fun showFound(what: JSONObject) {
        lookFor = null
        val page = what.optInt("page")
        val at = key ?: return
        if (docs.pdfFor(at) != null && page > 0) web.evaluateJavascript(
            "(function go(n) { if (window.__elioTops) scrollTo(0, __elioTops[$page - 1]); else if (n) setTimeout(go, 300, n - 1); })(60)", null)
        else web.evaluateJavascript("window.__elio?.show(${JSONObject.quote(what.getString("find"))}, ${JSONObject.quote(what.optString("word"))})", null)
    }

    /** Notes come first: what the reader wrote matters more than what the page says. */
    private fun find(text: String) {
        val pages = library.pages.associate { it.key to it.url }
        reading.execute {
            val hits = texts.find(text, pages.keys.toList()) { key -> runCatching { store.load(pages.getValue(key))?.notes?.joinToString("\n") { it.text } }.getOrNull().orEmpty() }
            val list = JSONArray()
            for (h in hits) list.put(JSONObject().put("url", pages[h.key]).put("before", h.before).put("match", h.match).put("after", h.after).put("exact", h.exact).put("count", h.count).put("page", h.page))
            main.post { if (!isDestroyed) home.found(text, list) }
        }
    }

    /** Collects the words of items that have none yet. */
    private fun readTexts() {
        val missing = library.pages.filter { it.kind != "web" || it.savedAt > 0 }.map { Triple(it.key, it.url, it.kind) }
        if (!reading.isShutdown) reading.execute {
            for ((key, url, kind) in missing) if (!texts.fileFor(key).exists()) texts.extract(url, kind, copyFolder(url), docs)?.takeIf { it.isNotBlank() }?.let { texts.put(key, it) }
        }
    }

    /** Many pages write their text with scripts, so what is on the screen can be more than what is in the file. */
    private fun rememberText(url: String) {
        val page = library.find(url)?.takeIf { it.url == key } ?: return
        fun keep(r: String) {
            val text = runCatching { JSONTokener(r).nextValue() as? String }.getOrNull() ?: return
            if (!reading.isShutdown) reading.execute { if (text.length > texts.fileFor(page.key).length() * 1.2) texts.put(page.key, text) }
        }
        if (page.kind == "web" || page.kind == "html") web.evaluateJavascript("document.body?.innerText", ::keep)
        else if (Build.VERSION.SDK_INT < 35 && docs.pdfFor(url) != null && !texts.fileFor(page.key).exists()) web.evaluateJavascript("window.__elioReadText?.()") {
            fun wait(n: Int) { if (key == page.url && n > 0) web.evaluateJavascript("window.__elioText ?? null") { r -> if (r == "null") main.postDelayed({ wait(n - 1) }, 1000) else keep(r) } }
            wait(60)
        }
    }

    // ---- a PDF with the notes on it ----

    private var exporting = false
    private var exported: File? = null
    private val saveExport = registerForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { to ->
        val file = exported
        if (to != null && file != null) thread {
            val result = runCatching { contentResolver.openOutputStream(to, "wt")!!.use { out -> file.inputStream().use { it.copyTo(out) } } }
            main.post { if (!isDestroyed) toast(result.fold({ getString(R.string.exported) }, { getString(R.string.export_failed, it.message) })) }
        }
    }

    private fun export() = exportTo { result ->
        result.onSuccess { file ->
            val name = file.name
            editor = AlertDialog.Builder(this).setTitle(name).setItems(arrayOf(getString(R.string.export_save), getString(R.string.export_share))) { _, i ->
                if (i == 0) saveExport.launch(name) else {
                    val uri = androidx.core.content.FileProvider.getUriForFile(this, "$packageName.files", file)
                    startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("application/pdf").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), null))
                }
            }.setNegativeButton(R.string.cancel, null).show()
        }.onFailure { toast(if (it is Exporter.Protected) getString(R.string.export_locked) else getString(R.string.export_failed, it.message)) }
    }

    fun exportTo(done: (Result<File>) -> Unit) {
        val url = key ?: return
        if (exporting) return
        exporting = true
        web.select(emptySet())
        val wait = AlertDialog.Builder(this).setMessage(R.string.exporting).setCancelable(false).show()
        val name = findViewById<TextView>(R.id.title).text.toString().replace(Regex("[^\\p{L}\\p{N} ._-]"), " ").replace(Regex("\\s+"), " ").trim().take(80).ifEmpty { "ELIO" }
        Exporter(pageContext, findViewById(R.id.workshop), File(cacheDir, "export")).run(web, docs.pdfFor(url), name) { result ->
            exporting = false
            if (isDestroyed) return@run
            wait.dismiss()
            done(result.mapCatching { from -> File(from.parentFile, "$name.pdf").also { check(from.renameTo(it)) { "storage" } } }.onSuccess { exported = it })
        }
    }

    // ---- the bar with the title ----

    private val barHeight get() = ToolPalette.BAR_DP * resources.displayMetrics.density
    private var barShown = true
    private var barMove: ValueAnimator? = null

    /** Slides the bar away and the page up after it. The page keeps its size, so nothing on it moves. */
    private fun showBar(show: Boolean) {
        if (show == barShown || !show && web.isWriting) return
        barShown = show
        barMove?.cancel()
        val bar = findViewById<View>(R.id.bar)
        barMove = ValueAnimator.ofFloat(bar.translationY, if (show) 0f else -barHeight).apply {
            duration = 180
            addUpdateListener {
                val at = it.animatedValue as Float
                bar.translationY = at
                findViewById<View>(R.id.page).translationY = barHeight + at
                palette.topInset = barHeight + at
                findViewById<View>(R.id.selection).translationY = barHeight + at
            }
            start()
        }
    }

    private fun showTitle() {
        val url = key ?: return
        val doc = Docs.isDoc(url)
        val page = library.find(url)
        findViewById<TextView>(R.id.title).text = page?.name ?: web.title?.takeIf { it.isNotBlank() && !it.startsWith("http") } ?: Uri.parse(url).host
        findViewById<TextView>(R.id.site).apply {
            text = Uri.parse(url).host?.removePrefix("www.")
            visibility = if (doc) View.GONE else View.VISIBLE
        }
        findViewById<View>(R.id.title_box).apply {
            isClickable = !doc
            contentDescription = if (doc) null else getString(R.string.change_link)
        }
    }

    /** The web address can only be changed here, in a window of its own. */
    private fun editLink() {
        val url = key ?: return
        if (Docs.isDoc(url) || editor?.isShowing == true) return
        val input = EditText(this).apply {
            id = R.id.link_input
            setText(url)
            isSingleLine = true
            setSelectAllOnFocus(true)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        }
        val margin = (20 * resources.displayMetrics.density).roundToInt()
        editor = AlertDialog.Builder(this)
            .setTitle(R.string.link_title)
            .setView(FrameLayout(this).apply { setPadding(margin, margin / 2, margin, 0); addView(input) })
            .setNegativeButton(R.string.cancel, null)
            .setNeutralButton(R.string.copy_link) { _, _ ->
                getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(url, url))
                if (Build.VERSION.SDK_INT < 33) toast(getString(R.string.link_copied))      // newer Android says so itself
            }
            .setPositiveButton(R.string.open) { _, _ ->
                val to = InkStore.toAddress(input.text.toString())
                if (to == null) toast(getString(R.string.bad_address)) else open(to)
            }
            .show()
    }

    private fun toast(message: String) =
        if (inLibrary) home.toast(message) else Toast.makeText(this, message, Toast.LENGTH_LONG).show()

    companion object {
        private const val OPEN_PAGE = "open_page"
        private const val HANDLED = "handled"
        private const val THEME = "theme"
        private var appliedTheme: String? = null
        private const val WELCOMED = "welcomed_google"
        private const val ACCOUNT = "account"
        private const val SPACE = "space"
        private const val UPDATE = "update_answer"
        private const val UPDATE_CHECKED = "update_checked"
        private const val SEEN_VERSION = "seen_version"
        private const val PALETTE_EDGE = "palette_edge"
        private const val PALETTE_ALONG = "palette_along"
        private const val PALETTE_FOLDED = "palette_folded"
        /** The emulator tests sync with a stand-in for Google Drive. */
        @Volatile var remoteForTests: Remote? = null
        private const val BOOK_SIZE = "book_size"
        private const val BOOK_WIDTH = 1000
        private const val NIGHT_PAGES = "night_pages"
        val PEN_COLOURS = intArrayOf(0xFF1A1A1A.toInt(), 0xFF1F4FD8.toInt(), 0xFFD0281E.toInt())
        val HIGHLIGHTER_COLOURS = intArrayOf(0xFFFFE95C.toInt(), 0xFFB4F0A0.toInt(), 0xFFFFBCD6.toInt())
        val PEN_SIZES = floatArrayOf(1.6f, 2.6f, 4.5f)
        val HIGHLIGHTER_SIZES = floatArrayOf(14f, 22f, 32f)
    }
}
