package io.github.amoghsutar.elio

import android.annotation.SuppressLint
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.webkit.JavascriptInterface
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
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
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.ink.authoring.InProgressStrokesView
import androidx.webkit.ScriptHandler
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.io.File
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.roundToInt

class MainActivity : ComponentActivity(), InkWebView.Listener {

    lateinit var web: InkWebView
        private set
    private lateinit var address: EditText
    private lateinit var store: InkStore
    private val main = Handler(Looper.getMainLooper())
    private val saver = Executors.newSingleThreadExecutor()
    private val history = History()
    private val erasing = mutableListOf<InkStroke>()
    private var script: ScriptHandler? = null
    private var locatePending = false

    /** Null while no page is open, or while its ink file cannot be read. Then nothing is ever saved. */
    var document: InkDocument? = null
        private set
    private var key: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The app is always light, so the clock and battery icons must be dark.
        val bars = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
        enableEdgeToEdge(bars, bars)
        setContentView(R.layout.main)
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.root)) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            v.updatePadding(bars.left, bars.top, bars.right, bars.bottom)
            WindowInsetsCompat.CONSUMED
        }
        store = InkStore(File(filesDir, "ink"))
        address = findViewById(R.id.address)
        setUpPage()
        setUpTools()
        onBackPressedDispatcher.addCallback(this) { if (web.canGoBack()) web.goBack() else finish() }

        val start = addressFrom(intent) ?: getPreferences(MODE_PRIVATE).getString(LAST, null) ?: FIRST_PAGE
        // Wait for the first layout: the page width is needed before loading.
        web.post { open(start) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        addressFrom(intent)?.let(::open)
    }

    override fun onDestroy() {
        web.destroy()
        saver.shutdown()
        super.onDestroy()
    }

    private fun addressFrom(intent: Intent): String? =
        intent.getStringExtra(Intent.EXTRA_TEXT)?.let(InkStore::toAddress)

    // ---- the page ----

    @SuppressLint("SetJavaScriptEnabled")
    private fun setUpPage() {
        val wetInk = InProgressStrokesView(this)
        web = InkWebView(this, wetInk)
        web.listener = this
        web.settings.apply {
            javaScriptEnabled = true      // needed for charts and scroll effects
            domStorageEnabled = true
            useWideViewPort = true
            loadWithOverviewMode = true
            builtInZoomControls = true
            displayZoomControls = false
            allowFileAccess = false
            allowContentAccess = false
        }
        // The page can only say "my layout changed". It gets no access to ink or files.
        web.addJavascriptInterface(object {
            @JavascriptInterface
            fun layoutChanged() { main.post { locateInk() } }
        }, "ElioApp")
        web.webViewClient = object : WebViewClient() {
            override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) = showInkFor(url)
            override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) = showInkFor(url)
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) =
                request.url.scheme != "https" && request.url.scheme != "http"
            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (request.isForMainFrame) toast(getString(R.string.load_failed, error.description))
            }
        }
        findViewById<FrameLayout>(R.id.page).apply {
            addView(web, 0, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            addView(wetInk, 1, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        }
    }

    fun open(url: String) {
        val viewWidth = (web.width / resources.displayMetrics.density).roundToInt()
        // A page keeps the width it was first opened with, even after the screen is turned.
        val width = runCatching { store.load(InkStore.pageKey(url)) }.getOrNull()?.layoutWidth ?: viewWidth
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            val source = assets.open("elio.js").bufferedReader().use { it.readText() }
                .replace("__WIDTH__", width.toString())
                .replace("__SCALE__", String.format(Locale.ROOT, "%.4f", viewWidth.toFloat() / width))
            script?.remove()
            script = WebViewCompat.addDocumentStartJavaScript(web, source, setOf("*"))
        }
        layoutWidth = width
        web.loadUrl(url)
    }

    private var layoutWidth = 0

    private fun showInkFor(url: String) {
        if (!url.startsWith("http")) return
        address.setText(url)
        val newKey = InkStore.pageKey(url)
        if (newKey == key) return
        key = newKey
        history.clear()
        erasing.clear()
        getPreferences(MODE_PRIVATE).edit().putString(LAST, url).apply()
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
                            text = note.anchor?.text
                            maxLines = 1
                            ellipsize = TextUtils.TruncateAt.END
                        }
                    }
            }
            setOnItemClickListener { _, _, i, _ -> show(notes[i]) }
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
        saver.execute {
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
        web.penColor = PEN_COLOURS[1]
        web.highlighterColor = HIGHLIGHTER_COLOURS[0]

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
                    setColorFilter(getColor(R.color.ink))
                    isEnabled = sized
                    alpha = if (sized) 1f else 0.3f
                    isSelected = sized && if (marker) web.highlighterSize == HIGHLIGHTER_SIZES[i] else web.penSize == PEN_SIZES[i]
                }
            }
        }
        tools.forEach { (id, tool) -> findViewById<View>(id).setOnClickListener { web.tool = tool; show() } }
        swatches.forEachIndexed { i, id -> findViewById<View>(id).setOnClickListener {
            if (web.tool == Tool.HIGHLIGHTER) web.highlighterColor = HIGHLIGHTER_COLOURS[i] else web.penColor = PEN_COLOURS[i]
            show()
        } }
        sizes.forEachIndexed { i, id -> findViewById<View>(id).setOnClickListener {
            if (web.tool == Tool.HIGHLIGHTER) web.highlighterSize = HIGHLIGHTER_SIZES[i] else web.penSize = PEN_SIZES[i]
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
        findViewById<View>(R.id.open).setOnClickListener { openTyped() }
        address.setOnEditorActionListener { _, _, _ -> openTyped(); true }
    }

    private fun openTyped() {
        val url = InkStore.toAddress(address.text.toString()) ?: return toast(getString(R.string.bad_address))
        getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(address.windowToken, 0)
        address.clearFocus()
        open(url)
    }

    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()

    companion object {
        const val FIRST_PAGE = "https://ai-2027.com/"
        private const val LAST = "last_page"
        val PEN_COLOURS = intArrayOf(0xFF1A1A1A.toInt(), 0xFF1F4FD8.toInt(), 0xFFD0281E.toInt())
        val HIGHLIGHTER_COLOURS = intArrayOf(0xFFFFE95C.toInt(), 0xFFB4F0A0.toInt(), 0xFFFFBCD6.toInt())
        val PEN_SIZES = floatArrayOf(1.6f, 2.6f, 4.5f)
        val HIGHLIGHTER_SIZES = floatArrayOf(14f, 22f, 32f)
    }
}
