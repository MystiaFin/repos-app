package dev.repos.client

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.net.Uri
import android.webkit.WebSettings
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

/**
 * Changes the profile picture with the same requests as github.com/settings/profile. GitHub has no public API for it,
 * so this can stop working when they change the page. Every token is read from the page right before it is used.
 */
class PictureUpload(private val web: WebSession, private val agent: String) {
    private class Answer(val code: Int, val text: String, val location: String?) {
        val json get() = runCatching { JSONObject(text) }.getOrNull()
    }

    private val client = OkHttpClient.Builder().cookieJar(web).followRedirects(false).readTimeout(60, TimeUnit.SECONDS).writeTimeout(60, TimeUnit.SECONDS).build()
    private val profile = web.site.resolve("/settings/profile")!!

    /** Returns true when GitHub's page shows the new picture, false when GitHub took it but still shows the old one. */
    suspend fun send(login: String, picture: ByteArray, side: Int): Boolean = runInterruptible(Dispatchers.IO) {
        try {
            val page = page("1", profile.toString())
            val owner = page.selectFirst("meta[name=user-login], meta[name=octolytics-actor-login]")?.attr("content").orEmpty()
            if (owner.isNotEmpty() && !owner.equals(login, true)) {
                web.clear()
                throw ApiError(0, "You logged in as $owner, but this app is signed in as $login. Try again and log in as $login.")
            }
            val before = shown(page)

            val policy = policy(page, picture)
            val stored = store(policy, picture)
            val confirmed = confirm(policy)
            val id = listOfNotNull(confirmed, stored, policy).firstNotNullOfOrNull { it.str("id") ?: it.at("asset")?.str("id") }?.takeIf { it.all(Char::isDigit) }
                ?: changed("3", "no picture number")
            crop(id, side, (stored?.str("cropped_dimensions") ?: stored?.at("asset")?.str("cropped_dimensions")))

            // The picture is saved at this point, so a problem with looking at it again is not a failure.
            runCatching { shown(page("6", profile.toString())) }.getOrNull().let { it != null && it != before }
        } finally {
            if (web.active) web.save()
        }
    }

    private fun policy(page: Document, picture: ByteArray): JSONObject {
        val box = page.selectFirst("file-attachment[data-upload-policy-url*=avatars]") ?: changed("1", "no upload box")
        val token = box.selectFirst("input[data-csrf=true]")?.attr("value").orEmpty()
        val nonce = page.selectFirst("meta[name=fetch-nonce]")?.attr("content").orEmpty()
        if (token.isEmpty() && nonce.isEmpty()) changed("1", "no form token")
        val body = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("name", NAME).addFormDataPart("size", "${picture.size}").addFormDataPart("content_type", TYPE)
        if (token.isNotEmpty()) body.addFormDataPart("authenticity_token", token)
        body.addFormDataPart("owner_type", box.attr("data-alambic-owner-type").ifEmpty { "User" })
        box.attr("data-alambic-owner-id").takeIf { it.isNotEmpty() }?.let { body.addFormDataPart("owner_id", it) }
        val request = own(box.attr("data-upload-policy-url")).script(nonce).post(body.build())
        return ask("2", request).json ?: changed("2", "no upload address")
    }

    /** Sends the picture itself. The address is often not github.com, so it gets the picture and nothing about the login. */
    private fun store(policy: JSONObject, picture: ByteArray): JSONObject? {
        val url = policy.str("upload_url")?.let { web.site.resolve(it) } ?: changed("2", "no upload address")
        if (web.site.isHttps && !url.isHttps) changed("2", "unsafe upload address")
        val body = MultipartBody.Builder().setType(MultipartBody.FORM)
        if (policy.optBoolean("same_origin") && (web.ours(url) || url.host.endsWith(".github.com"))) policy.str("upload_authenticity_token")?.let { body.addFormDataPart("authenticity_token", it) }
        policy.at("form")?.let { form -> form.keys().forEach { key -> form.str(key)?.let { body.addFormDataPart(key, it) } } }
        body.addFormDataPart("file", NAME, picture.toRequestBody(TYPE.toMediaType()))
        val request = Request.Builder().url(url).header("User-Agent", agent)
        policy.at("header")?.let { all -> all.keys().forEach { key -> all.str(key)?.let { request.header(key, it) } } }
        return ask("3", request.post(body.build())).json
    }

    private fun confirm(policy: JSONObject): JSONObject? {
        val address = policy.str("asset_upload_url") ?: return null
        val token = policy.str("asset_upload_authenticity_token") ?: return null
        val body = MultipartBody.Builder().setType(MultipartBody.FORM).addFormDataPart("authenticity_token", token).build()
        return ask("4", own(address).script("").put(body)).json
    }

    private fun crop(id: String, side: Int, suggested: String?) {
        val address = "/settings/avatars/$id"
        val page = page("5", web.site.resolve(address)!!.toString())
        val form = page.selectFirst("form#avatar-crop-form") ?: page.selectFirst("form[action*=/settings/avatars/]") ?: changed("5", "no save form")
        // The picture is already cut to a square here, so GitHub is asked to keep all of it.
        val area = suggested?.split(",")?.mapNotNull { it.trim().toDoubleOrNull()?.toInt() }?.takeIf { it.size == 4 && it[2] > 0 && it[3] > 0 } ?: listOf(0, 0, side, side)
        val values = LinkedHashMap<String, String>()
        form.select("input[name]").filter { it.attr("type") !in setOf("submit", "button", "file") }.forEach { values[it.attr("name")] = it.attr("value") }
        if (values["authenticity_token"].isNullOrEmpty()) changed("5", "no form token")
        values += listOf("cropped_x", "cropped_y", "cropped_width", "cropped_height").zip(area.map { "$it" })
        values["op"] = "save"
        val body = FormBody.Builder().apply { values.forEach { (k, v) -> add(k, v) } }.build()
        val request = own(form.attr("action").ifEmpty { address }).header("Accept", "text/html").post(body)
        page.selectFirst("input[data-csrf=true]")?.attr("value")?.takeIf { it.isNotEmpty() }?.let { request.header("X-CSRF-Token", it) }
        ask("5", request)
    }

    private fun shown(page: Document): String? = page.select(".avatar-upload-container img, img.avatar-user, img[src*=avatars.githubusercontent.com]").firstOrNull { it.attr("src").isNotEmpty() }?.attr("src")

    private fun page(step: String, url: String): Document = Jsoup.parse(ask(step, own(url).header("Accept", "text/html").get()).text, url)

    /** A request to github.com itself, and never to an address elsewhere, because the login goes with it. */
    private fun own(address: String): Request.Builder {
        val url = web.site.resolve(address) ?: changed("1", "bad address")
        if (!web.ours(url)) changed("1", "address outside GitHub")
        return Request.Builder().url(url).header("User-Agent", agent).header("Referer", "$profile").header("Origin", web.site.toString().trimEnd('/'))
    }

    private fun Request.Builder.script(nonce: String) = apply {
        header("Accept", "application/json")
        header("X-Requested-With", "XMLHttpRequest")
        header("GitHub-Verified-Fetch", "true")
        if (nonce.isNotEmpty()) header("X-Fetch-Nonce", nonce)
    }

    private fun ask(step: String, request: Request.Builder): Answer {
        val answer = client.newCall(request.build()).execute().use { Answer(it.code, it.body.string(), it.header("Location")) }
        val toLogin = answer.location?.let { web.site.resolve(it) }?.encodedPath.orEmpty()
        if (toLogin == "/login" || toLogin.startsWith("/session") || (step == "1" && answer.code in setOf(302, 401, 403, 404))) {
            web.clear()
            throw SessionEnded()
        }
        if (answer.code >= 400) throw ApiError(0, "GitHub did not take the picture (step $step, code ${answer.code}). Your picture was not changed.")
        return answer
    }

    private fun changed(step: String, what: String): Nothing =
        throw ApiError(0, "GitHub's page works differently now (step $step, $what), so this needs an update. Your picture was not changed.")

    companion object {
        private const val NAME = "picture.jpg"
        private const val TYPE = "image/jpeg"
    }
}

/** What part of the photo is inside the round frame. All sizes are in the pixels of the frame. */
class Framing(private val width: Int, private val height: Int) {
    var zoom by mutableFloatStateOf(1f)
    var shift by mutableStateOf(Offset.Zero)

    private fun scale(frame: Float) = frame / minOf(width, height) * zoom

    fun move(frame: Float, pan: Offset, by: Float) {
        zoom = (zoom * by).coerceIn(1f, 8f)
        val x = ((width * scale(frame) - frame) / 2).coerceAtLeast(0f)
        val y = ((height * scale(frame) - frame) / 2).coerceAtLeast(0f)
        shift = Offset((shift.x + pan.x).coerceIn(-x, x), (shift.y + pan.y).coerceIn(-y, y))
    }

    fun target(frame: Float): RectF {
        val w = width * scale(frame)
        val h = height * scale(frame)
        val left = (frame - w) / 2 + shift.x
        val top = (frame - h) / 2 + shift.y
        return RectF(left, top, left + w, top + h)
    }

    fun cut(photo: Bitmap, frame: Float, side: Int): ByteArray {
        val out = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
        val k = side / frame
        val to = target(frame).let { RectF(it.left * k, it.top * k, it.right * k, it.bottom * k) }
        val canvas = Canvas(out)
        canvas.drawColor(android.graphics.Color.WHITE)
        canvas.drawBitmap(photo, Rect(0, 0, photo.width, photo.height), to, Paint(Paint.FILTER_BITMAP_FLAG))
        // GitHub accepts pictures below 1 MB.
        for (quality in listOf(92, 80, 60)) {
            val bytes = ByteArrayOutputStream().also { out.compress(Bitmap.CompressFormat.JPEG, quality, it) }.toByteArray()
            if (bytes.size < 1_000_000 || quality == 60) return bytes
        }
        error("unreachable")
    }
}

@Composable
fun PictureScreen(screen: ChangePicture) {
    val app = LocalApp.current
    val context = LocalContext.current
    val load = keep("photo") {
        Load(app) {
            withContext(Dispatchers.IO) {
                ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, Uri.parse(screen.photo))) { decoder, info, _ ->
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    val most = maxOf(info.size.width, info.size.height)
                    if (most > 2048) decoder.setTargetSize(maxOf(1, info.size.width * 2048 / most), maxOf(1, info.size.height * 2048 / most))
                }
            }
        }
    }
    var waiting by keep("waiting") { mutableStateOf(false) }
    val frame = keep("frame") { floatArrayOf(1f) }

    fun send(photo: Bitmap, framing: Framing) = app.act {
        if (!app.web.active) { waiting = true; app.open(WebLogin); return@act }
        waiting = false
        val bytes = withContext(Dispatchers.Default) { framing.cut(photo, frame[0], SIDE) }
        try {
            val seen = PictureUpload(app.web, runCatching { WebSettings.getDefaultUserAgent(context) }.getOrDefault("Mozilla/5.0 (Linux; Android)")).send(app.me, bytes, SIDE)
            app.picture = bytes
            app.back()
            app.toast(if (seen) "Your picture is changed" else "GitHub took the picture. It can take a few minutes to show.")
        } catch (_: SessionEnded) {
            waiting = true
            app.open(WebLogin)
        }
    }

    Page("Change picture", flat = true) { padding ->
        Loaded(load, Modifier.padding(padding)) { photo ->
            val framing = keep("framing") { Framing(photo.width, photo.height) }
            val image = keep("image") { photo.asImageBitmap() }
            LaunchedEffect(Unit) { if (waiting && app.web.active) send(photo, framing) else waiting = false }
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), Arrangement.spacedBy(16.dp), Alignment.CenterHorizontally) {
                BoxWithConstraints(Modifier.widthIn(max = 480.dp).fillMaxWidth().aspectRatio(1f).clipToBounds()) {
                    val size = constraints.maxWidth.toFloat()
                    frame[0] = size
                    val cover = MaterialTheme.colorScheme.surfaceContainer
                    Canvas(Modifier.fillMaxSize().pointerInput(size) { detectTransformGestures { _, pan, by, _ -> framing.move(size, pan, by) } }) {
                        val to = framing.target(size)
                        drawImage(image, IntOffset.Zero, IntSize(photo.width, photo.height), IntOffset(to.left.roundToInt(), to.top.roundToInt()), IntSize(to.width().roundToInt(), to.height().roundToInt()))
                    }
                    Canvas(Modifier.fillMaxSize().graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }) {
                        drawRect(cover.copy(alpha = .75f), size = Size(size, size))
                        drawCircle(Color.Black, size / 2, blendMode = BlendMode.Clear)
                    }
                }
                Small("Drag to move, pinch to zoom.")
                Button({ send(photo, framing) }, Modifier.fillMaxWidth().height(56.dp), enabled = !app.busy) {
                    Text(if (app.busy) "Uploading…" else "Use this picture", style = MaterialTheme.typography.titleMedium)
                }
            }
        }
    }
}

private const val SIDE = 800
