package io.github.amoghsutar.elio

import android.app.AlertDialog
import android.app.UiModeManager
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.format.Formatter
import android.text.InputType
import android.text.TextUtils
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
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
import kotlin.concurrent.thread
import kotlin.math.roundToInt

class MainActivity : ComponentActivity(), InkWebView.Listener {

    lateinit var web: InkWebView
        private set
    private lateinit var address: EditText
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
    private val pickFiles = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { importFiles(it, openAfter = false) }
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
        address = findViewById(R.id.address)
        covers = Covers(File(filesDir, "covers"))
        docs = Docs(applicationContext, File(filesDir, "docs"))
        pageContext = ContextThemeWrapper(this, R.style.Theme_Elio_Page).apply {
            applyOverrideConfiguration(Configuration().apply { uiMode = Configuration.UI_MODE_NIGHT_NO })
        }
        setUpPage()
        setUpTools()
        val copies = File(filesDir, "pages")
        library = Library(File(filesDir, "library.json"), copies).apply { load(store, System.currentTimeMillis()) }
        pageSaver = PageSaver(pageContext, findViewById(R.id.workshop), copies, covers)
        home = HomeScreen(this, File(filesDir, "covers"), ::onHome)
        findViewById<FrameLayout>(R.id.library).addView(home, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        showLibrary()
        onBackPressedDispatcher.addCallback(this) {
            when {
                inLibrary -> home.back { if (!it) moveTaskToBack(true) }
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

    override fun onStop() {
        rememberPlace()
        super.onStop()
    }

    override fun onDestroy() {
        main.removeCallbacksAndMessages(null)
        pageSaver.close()
        web.destroy()
        home.destroy()
        disk.shutdown()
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
        if (covers.fileFor(page.key).exists()) page.coverAt = now
        libraryChanged()
        if (openAfter) open(d.url) else toast(getString(if (isNew) R.string.imported else R.string.already_there, page.name))
    }.onFailure {
        toast(if (it is Docs.UnknownKind) getString(R.string.unknown_kind, it.name) else getString(R.string.import_failed, it.message))
    }

    private var importing: String? = null
    private var savingText: String? = null
    private var handled = false

    /** Sends the home screen everything it shows. */
    private fun refreshHome() {
        val items = JSONArray()
        for (p in library.pages) items.put(HomeScreen.item(p, if (isWaiting(p)) getString(R.string.state_waiting) else null, sizeOf(p)))
        val groups = JSONArray()
        for (g in library.groups) groups.put(JSONObject().put("name", g.name).put("colour", g.colour))
        home.show(JSONObject().put("items", items).put("groups", groups)
            .put("theme", theme).put("night", resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES)
            .put("saving", savingText ?: importing).put("welcome", !settings.getBoolean(WELCOMED, false) && library.pages.isEmpty())
            .put("account", null).put("sync", JSONObject().put("busy", false).put("problem", false))
            .put("version", packageManager.getPackageInfo(packageName, 0).versionName)
            .put("can", JSONObject().put("sync", false).put("import", true).put("office", false)))
    }

    private val sizes = HashMap<String, String?>()

    /** For the item menu. */
    private fun sizeOf(page: Page): String? = if (page.kind == "web") null else sizes.getOrPut(page.url) {
        docs.folderFor(page.url)?.let(docs::info)?.optLong("size")?.let { Formatter.formatShortFileSize(this, it) }
    }

    private fun onHome(message: JSONObject) {
        val now = System.currentTimeMillis()
        val page = if (message.isNull("url")) null else library.find(message.getString("url"))
        fun change(work: Page.() -> Unit) { page?.apply { work(); changedAt = now }; libraryChanged() }
        when (message.getString("what")) {
            "open" -> open(message.getString("url"))
            "later" -> saveOffline(library.add(message.getString("url"), now))
            "save" -> page?.let(::saveOffline)
            "favourite" -> change { favourite = !favourite }
            "status" -> change { status = Status.valueOf(message.getString("status")) }
            "rename" -> change { title = message.getString("name"); renamed = true }
            "group" -> change { message.getString("name").let { if (!groups.remove(it)) groups += it } }
            "editGroup" -> {
                val name = message.getString("name")
                library.editGroup(if (message.isNull("old")) null else message.getString("old"), name, message.getString("colour"), now)
                if (page != null) change { groups += name } else libraryChanged()
            }
            "deleteGroup" -> { library.deleteGroup(message.getString("name"), now); libraryChanged() }
            "remove" -> page?.let(::remove)
            "import" -> pickFiles.launch(Docs.mimes(office = false))
            "paste" -> {
                val text = getSystemService(ClipboardManager::class.java).primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)
                val url = text?.toString()?.let(InkStore::toAddress)
                if (url != null) home.offer(url) else home.toast(getString(R.string.no_link_copied))
            }
            "theme" -> { settings.edit().putString(THEME, message.getString("theme")).apply(); applyTheme(); refreshHome() }
            "skipWelcome" -> { settings.edit().putBoolean(WELCOMED, true).apply(); refreshHome() }
            "backUp" -> createBackup.launch("ELIO backup ${java.time.LocalDate.now()}.zip")
            "restore" -> openBackup.launch(arrayOf("application/zip", "application/octet-stream"))
        }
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
        val missing = library.pages.filter { it.coverAt == 0L && it.savedAt > 0 }.map { Triple(it.url, it.key, copyFolder(it.url)) }
        if (missing.isEmpty()) return
        thread(isDaemon = true) {
            for ((url, key, folder) in missing) if (covers.fromCopy(key, url, folder)) main.post { gotCover(url) }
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

    fun libraryChanged() {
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
                if (page in library.pages) library.moved(page, saved.url).apply {
                    if (saved.title.isNotBlank() && !renamed) title = saved.title
                    if (saved.cover) coverAt = System.currentTimeMillis()
                    savedAt = System.currentTimeMillis()
                    this.width = saved.width
                    toast(getString(R.string.saved, name))
                } else onDisk { copyFolder(saved.url).deleteRecursively() }
            }.onFailure { toast(getString(R.string.save_page_failed, page.name, it.message)) }
            libraryChanged()
            saveNext()
        }
    }

    private fun copyFolder(url: String) = File(filesDir, "pages/${InkStore.nameFor(url)}")

    fun remove(page: Page) {
        library.pages -= page
        queue -= page
        if (key == page.url) closePage()
        libraryChanged()
        onDisk {
            store.delete(page.url)
            copyFolder(page.url).deleteRecursively()
            covers.fileFor(page.key).delete()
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

    fun writeBackup(to: Uri) = onDisk {
        val result = runCatching { contentResolver.openOutputStream(to, "wt")!!.use { backup().write(it) } }
        main.post { toast(result.fold({ getString(R.string.backed_up) }, { getString(R.string.backup_failed, it.message) })) }
    }

    fun readBackup(from: Uri) {
        closePage()
        onDisk {
            val result = runCatching { contentResolver.openInputStream(from)!!.use { backup().restore(it) } }
            main.post {
                result.onSuccess { restored ->
                    library.include(restored.library) { url -> copyFolder(url).exists() }
                    for (p in library.pages) p.notes = runCatching { store.load(p.url)?.marks?.size }.getOrNull() ?: p.notes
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
                resumeAt?.let { view.evaluateJavascript("window.__elio?.resume($it)", null) }
                resumeAt = null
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
        val page = url?.let(library::find) ?: return
        if (page.renamed || page.kind != "web" && page.kind != "html" || title.isNullOrBlank() || title == page.title || title.startsWith("http") || url.contains(title)) return
        page.title = title
        libraryChanged()
    }

    private fun viewWidth() = (web.width / resources.displayMetrics.density).roundToInt()

    /** A page keeps the width it was first opened with, even after the screen is turned. */
    private fun widthFor(url: String): Int = if (docs.pdfFor(url) != null) Docs.PDF_WIDTH else runCatching { store.load(InkStore.pageKey(url)) }.getOrNull()?.layoutWidth
        ?: library.find(url)?.width?.takeIf { it > 0 } ?: viewWidth()

    private fun script(width: Int) = assets.open("elio.js").bufferedReader().use { it.readText() }
        .replace("__WIDTH__", width.toString())
        .replace("__SCALE__", String.format(Locale.ROOT, "%.4f", viewWidth().toFloat() / width))

    fun open(url: String) {
        rememberPlace()
        val target = library.find(url)?.url ?: url
        if (InkStore.pageKey(target) == key) {      // still open behind the library
            library.find(target)?.opened = System.currentTimeMillis()
            showReader()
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
        address.setText(if (Docs.isDoc(url)) library.find(url)?.name ?: "" else url)
        findViewById<View>(R.id.keep).visibility = if (Docs.isDoc(url)) View.GONE else View.VISIBLE
        pageTops = null
        val newKey = InkStore.pageKey(url)
        if (newKey == key) return
        key = newKey
        history.clear()
        erasing.clear()
        val page = library.find(newKey)
        resumeAt = page?.place
        if (page != null) {
            page.opened = System.currentTimeMillis()
            if (page.status == Status.TO_READ) page.status = Status.READING
        }
        libraryChanged()
        document = try {
            store.load(newKey) ?: InkDocument(newKey, layoutWidth)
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
        val page = library.add(url, now).apply {
            opened = now
            if (status == Status.TO_READ) status = Status.READING
            notes = document?.marks?.size ?: 0
        }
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

    override fun onStrokeDrawn(stroke: InkStroke) = apply(emptyList(), listOf(stroke))

    override fun onTap(note: Note?, pageX: Float, pageY: Float) {
        if (note != null) return edit(note, note.comment, note.x, note.y)
        edit(null, web.tool == Tool.COMMENT, pageX, pageY)
    }

    override fun onNoteMoved(note: Note, byX: Float, byY: Float) = apply(listOf(note),
        listOf(Note(note.comment, note.x + note.dx + byX, note.y + note.dy + byY, note.color, note.text)))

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
        val notes = document?.notes.orEmpty().sortedBy { it.y + it.dy }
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
        web.evaluateJavascript(String.format(Locale.ROOT, "scrollTo(0, %f - innerHeight / 3)", note.y + note.dy), null)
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
        library.find(doc.url)?.let { if (it.notes != doc.marks.size) { it.notes = doc.marks.size; libraryChanged() } }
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
            R.id.comment to Tool.COMMENT, R.id.eraser to Tool.ERASER, R.id.hand to Tool.HAND)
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
            val coloured = marker || web.tool == Tool.PEN || web.tool == Tool.TEXT
            val sized = marker || web.tool == Tool.PEN
            tools.forEach { (id, tool) -> findViewById<View>(id).isSelected = web.tool == tool }
            swatches.forEachIndexed { i, id ->
                val c = (if (marker) HIGHLIGHTER_COLOURS else PEN_COLOURS)[i]
                findViewById<ImageButton>(id).apply {
                    setColorFilter(c)
                    isEnabled = coloured
                    alpha = if (coloured) 1f else 0.3f
                    isSelected = coloured && c == (if (marker) web.highlighterColor else web.penColor)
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

        findViewById<View>(R.id.undo).setOnClickListener { step(back = true) }
        findViewById<View>(R.id.redo).setOnClickListener { step(back = false) }
        findViewById<View>(R.id.notes).setOnClickListener {
            val panel = findViewById<View>(R.id.panel)
            val open = panel.visibility != View.VISIBLE
            panel.visibility = if (open) View.VISIBLE else View.GONE
            it.isSelected = open
        }
        val night = findViewById<View>(R.id.night)
        fun showNight() { web.night = settings.getBoolean(NIGHT_PAGES, false); night.isSelected = web.night }
        night.setOnClickListener { settings.edit().putBoolean(NIGHT_PAGES, !web.night).apply(); showNight() }
        showNight()
        findViewById<View>(R.id.home).setOnClickListener { showLibrary() }
        findViewById<View>(R.id.keep).setOnClickListener { keepOpenPage() }
        findViewById<View>(R.id.open).setOnClickListener { openTyped() }
        address.setOnEditorActionListener { _, _, _ -> openTyped(); true }
    }

    private fun openTyped() {
        val url = InkStore.toAddress(address.text.toString()) ?: return toast(getString(R.string.bad_address))
        getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(address.windowToken, 0)
        address.clearFocus()
        open(url)
    }

    private fun toast(message: String) =
        if (inLibrary) home.toast(message) else Toast.makeText(this, message, Toast.LENGTH_LONG).show()

    companion object {
        private const val OPEN_PAGE = "open_page"
        private const val HANDLED = "handled"
        private const val THEME = "theme"
        private var appliedTheme: String? = null
        private const val WELCOMED = "welcomed"
        private const val NIGHT_PAGES = "night_pages"
        val PEN_COLOURS = intArrayOf(0xFF1A1A1A.toInt(), 0xFF1F4FD8.toInt(), 0xFFD0281E.toInt())
        val HIGHLIGHTER_COLOURS = intArrayOf(0xFFFFE95C.toInt(), 0xFFB4F0A0.toInt(), 0xFFFFBCD6.toInt())
        val PEN_SIZES = floatArrayOf(1.6f, 2.6f, 4.5f)
        val HIGHLIGHTER_SIZES = floatArrayOf(14f, 22f, 32f)
    }
}
