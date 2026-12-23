package dev.repos.client

import android.net.Uri
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl

class SessionEnded : Exception("Please log in to GitHub again.")

/**
 * The github.com login that the picture upload needs, because GitHub does not accept the token for it.
 * Its cookies are stored encrypted, go to github.com and to no other host, and are removed on sign-out.
 */
class WebSession(private val store: TokenStore, val site: HttpUrl = "https://github.com".toHttpUrl()) : CookieJar {
    private val cookies = LinkedHashMap<String, String>()

    init { store.load()?.let(::read) }

    val active get() = synchronized(cookies) { "user_session" in cookies }

    private fun read(header: String) = synchronized(cookies) {
        header.split(";").map { it.trim() }.filter { '=' in it }.forEach { cookies[it.substringBefore('=')] = it.substringAfter('=') }
    }

    /** Takes over a finished login. Returns false while the person has not logged in yet. */
    fun accept(header: String?): Boolean {
        if (header == null || !Regex("(^|; ?)user_session=[^;]").containsMatchIn(header)) return false
        synchronized(cookies) { cookies.clear() }
        read(header)
        save()
        return true
    }

    fun save() = store.save(synchronized(cookies) { cookies.entries.joinToString("; ") { "${it.key}=${it.value}" } })

    fun clear() {
        synchronized(cookies) { cookies.clear() }
        store.clear()
    }

    fun ours(url: HttpUrl) = url.host == site.host && url.scheme == site.scheme && url.port == site.port

    override fun loadForRequest(url: HttpUrl): List<Cookie> = if (!ours(url)) emptyList() else synchronized(cookies) {
        cookies.map { (name, value) -> Cookie.Builder().name(name).value(value).hostOnlyDomain(url.host).path("/").build() }
    }

    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        if (!ours(url)) return
        synchronized(this.cookies) {
            cookies.forEach { if (it.expiresAt < System.currentTimeMillis()) this.cookies.remove(it.name) else this.cookies[it.name] = it.value }
        }
    }
}

private fun forgetBrowserData() {
    CookieManager.getInstance().removeAllCookies(null)
    WebStorage.getInstance().deleteAllData()
}

/** GitHub's own login page. The app never sees the password; it only keeps the session that GitHub hands out afterwards. */
@Composable
fun WebLoginScreen() {
    val app = LocalApp.current
    var host by remember { mutableStateOf("github.com") }
    var view by remember { mutableStateOf<WebView?>(null) }
    var finished by remember { mutableStateOf(false) }
    BackHandler { view?.takeIf { it.canGoBack() }?.goBack() ?: app.back() }
    Page("Log in to GitHub", host, flat = true, onBack = app::back) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            Small("Only this once. GitHub does not let the token change your picture.", Modifier.padding(20.dp, 0.dp, 20.dp, 10.dp))
            AndroidView({ context ->
                forgetBrowserData()
                WebView(context).apply {
                    // GitHub's login page needs scripts. Nothing of this app is exposed to them.
                    @Suppress("SetJavaScriptEnabled")
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.allowFileAccess = false
                    settings.allowContentAccess = false
                    webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = request.url.scheme != "https"

                        override fun onPageFinished(view: WebView, url: String) {
                            host = Uri.parse(url).host ?: url
                            if (finished || host != "github.com" || !app.web.accept(CookieManager.getInstance().getCookie("https://github.com/"))) return
                            finished = true
                            app.back()
                        }
                    }
                    loadUrl("https://github.com/login?return_to=%2Fsettings%2Fprofile")
                    view = this
                }
            }, Modifier.fillMaxSize(), onRelease = {
                it.stopLoading()
                it.clearCache(true)
                it.clearFormData()
                it.destroy()
                forgetBrowserData()
            })
        }
    }
}
