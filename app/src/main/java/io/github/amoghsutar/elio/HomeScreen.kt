package io.github.amoghsutar.elio

import android.annotation.SuppressLint
import android.app.Activity
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.WebViewAssetLoader
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.math.roundToInt

/**
 * The home screen. Its look lives in assets/home, a small page that ships inside the app and never loads anything else.
 * It receives the whole library as one JSON object and answers with short action messages.
 */
@SuppressLint("SetJavaScriptEnabled", "ViewConstructor")
class HomeScreen(activity: Activity, covers: File, private val onAction: (JSONObject) -> Unit) : WebView(activity) {

    private val main = Handler(Looper.getMainLooper())
    private var ready = false
    private var waiting = mutableListOf<String>()

    init {
        val files = WebViewAssetLoader.Builder()
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(activity))
            .addPathHandler("/covers/", WebViewAssetLoader.InternalStoragePathHandler(activity, covers))
            .build()
        settings.javaScriptEnabled = true
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        settings.textZoom = 100
        setBackgroundColor(Color.TRANSPARENT)
        isVerticalScrollBarEnabled = false
        webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest) = files.shouldInterceptRequest(request.url)
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true
        }
        addJavascriptInterface(object {
            @JavascriptInterface
            fun act(message: String) { main.post { receive(JSONObject(message)) } }
        }, "ElioHome")
        loadUrl(START)
    }

    private fun receive(message: JSONObject) {
        if (message.getString("what") == "ready") {
            ready = true
            waiting.forEach { evaluateJavascript(it, null) }
            waiting.clear()
        } else onAction(message)
    }

    private fun run(js: String) { if (ready) evaluateJavascript(js, null) else waiting += js }

    fun show(state: JSONObject) = run("home.update($state)")
    fun offer(url: String) = run("home.offer(${JSONObject.quote(url)})")
    fun found(text: String, list: JSONArray) = run("home.found(${JSONObject.quote(text)}, $list)")
    fun toast(text: String) = run("home.toast(${JSONObject.quote(text)})")
    /** The first screen, whatever was open. */
    fun top() = run("home.top()")
    fun back(then: (Boolean) -> Unit) = evaluateJavascript("home.back()") { then(it == "true") }

    companion object {
        const val START = "https://appassets.androidplatform.net/assets/home/index.html"

        fun item(p: Page, waiting: String?, size: String?, here: Boolean): JSONObject = JSONObject()
            .put("url", p.url).put("name", p.name).put("site", p.site).put("kind", p.kind).put("favourite", p.favourite)
            .put("status", p.status.name).put("groups", JSONArray(p.groups)).put("percent", (p.progress * 100).roundToInt())
            .put("opened", p.opened).put("added", p.added).put("notes", p.notes)
            .put("folders", JSONObject(p.folders.toMap())).put("noted", p.notedAt).put("started", p.startedAt).put("finished", p.finishedAt).put("saved", if (p.kind == "web") p.savedAt else 0).put("offline", here)
            .put("cover", if (p.coverAt > 0) "/covers/${p.key}.jpg?${p.coverAt}" else null).put("waiting", waiting).put("size", size)
    }
}
