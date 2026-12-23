package dev.repos.client

import android.annotation.SuppressLint
import android.net.Uri
import android.view.ViewGroup
import android.webkit.MimeTypeMap
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.runBlocking

private fun Color.css() = "#%06X".format(toArgb() and 0xFFFFFF)

/** Wraps HTML that GitHub rendered in a page with the app's colors. */
@Composable
fun page(body: String): String {
    val c = MaterialTheme.colorScheme
    return """<!doctype html><meta name="viewport" content="width=device-width,initial-scale=1"><style>
        body{margin:0;padding:16px;color:${c.onSurface.css()};font:15px/1.55 sans-serif;overflow-wrap:anywhere}
        a{color:${c.primary.css()}} img,video,svg{max-width:100%;height:auto} a.anchor{display:none}
        h1,h2,h3{line-height:1.25;margin:1.1em 0 .5em} h1{font-size:1.5em} h2{font-size:1.25em} h3{font-size:1.1em}
        pre,table{display:block;overflow-x:auto} pre{background:${c.surfaceContainerHighest.css()};padding:12px;border-radius:12px;overflow-wrap:normal}
        code{font:12.5px monospace;background:${c.surfaceContainerHighest.css()};padding:2px 5px;border-radius:6px} pre code{padding:0}
        td,th{border:1px solid ${c.outlineVariant.css()};padding:6px 10px} table{border-collapse:collapse}
        blockquote{margin:0;padding-left:12px;border-left:3px solid ${c.outlineVariant.css()};color:${c.onSurfaceVariant.css()}}
        hr{border:0;border-top:1px solid ${c.outlineVariant.css()}} .task-list-item{list-style:none}
        .post{background:${c.surfaceBright.css()};border-radius:20px;padding:14px 16px;margin-bottom:8px} .who{font-weight:600;color:inherit;text-decoration:none} .when{color:${c.onSurfaceVariant.css()};font-size:13px}
        .head{display:flex;align-items:center;gap:12px;margin-bottom:12px;line-height:1.35} .head>div{flex:1;min-width:0} .head>a{text-decoration:none}
        .face{position:relative;display:flex;align-items:center;justify-content:center;width:40px;height:40px;border-radius:50%;overflow:hidden;background:${c.secondaryContainer.css()};color:${c.onSecondaryContainer.css()};font-size:17px}
        .face i{position:absolute;inset:0;background-size:cover}
        .here{box-shadow:inset 0 0 0 2px ${c.primary.css()}}
        .post>*:last-child{margin-bottom:0} .event{color:${c.onSurfaceVariant.css()};padding:2px 16px 10px;font-size:13px}
        .reply{margin-left:24px} .foot{display:flex;flex-wrap:wrap;gap:6px;margin-top:12px}
        .pill{padding:4px 12px;border-radius:16px;background:${c.surfaceContainerHighest.css()};color:${c.onSurfaceVariant.css()};font-size:13px;text-decoration:none} .on{background:${c.primaryContainer.css()};color:${c.onPrimaryContainer.css()}}
        </style><body>$body"""
}

/** Shows HTML without running any script in it. Files it refers to are read from the repo with the user's own access. */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun HtmlView(body: String, repo: String, ref: String = "HEAD", folder: String = "", modifier: Modifier = Modifier, action: (Uri) -> Unit = {}) {
    val app = LocalApp.current
    val html = page(body)
    val root = "https://raw.githubusercontent.com/$repo/$ref/"
    fun inRepo(uri: Uri): String? {
        val address = Uri.decode(uri.buildUpon().clearQuery().fragment(null).build().toString())
        return address.takeIf { it.startsWith(root) }?.removePrefix(root)?.trim('/')?.takeIf { it.isNotEmpty() }
    }
    key(html) {
        AndroidView(modifier = modifier.fillMaxWidth(), factory = { context ->
            WebView(context).apply {
                layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                settings.javaScriptEnabled = false
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                setBackgroundColor(0)
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                        val file = inRepo(request.url)
                        if (request.url.scheme == "app" && request.url.host == "user") app.open(UserView(request.url.lastPathSegment.orEmpty()))
                        else if (request.url.scheme == "app") action(request.url)
                        else if (isGitHub(request.url)) app.follow(request.url) { context.browse(request.url.toString()) }
                        else if (file != null) app.open(FileView(repo, ref, file))
                        else if (request.url.scheme == "https" || request.url.scheme == "http") context.browse(request.url.toString())
                        return true
                    }

                    override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                        val file = inRepo(request.url) ?: return null
                        val api = app.api ?: return null
                        val bytes = runCatching {
                            runBlocking { api.get(path("/repos/", repo) + "/contents/" + path(file) + "?ref=" + q(ref), Api.RAW).bytes }
                        }.getOrNull() ?: return null
                        val type = MimeTypeMap.getSingleton().getMimeTypeFromExtension(file.substringAfterLast('.').lowercase())
                        return WebResourceResponse(type ?: "application/octet-stream", null, bytes.inputStream())
                    }
                }
                loadDataWithBaseURL(root + folder.let { if (it.isEmpty()) "" else "$it/" }, html, "text/html", "utf-8", null)
            }
        }, onRelease = { it.destroy() })
    }
}
