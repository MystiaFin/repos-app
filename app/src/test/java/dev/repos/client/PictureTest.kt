package dev.repos.client

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.github.takahirom.roborazzi.captureScreenRoboImage
import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

/** Plays the pages and upload addresses behind github.com/settings/profile, as public clients describe them. */
class FakeWebsite : Dispatcher() {
    class Call(val line: String, val cookies: String, val body: String, val headers: okhttp3.Headers)

    val calls = CopyOnWriteArrayList<Call>()
    var user = "me"
    var loggedIn = true
    var page: (String) -> String = { it }
    var refuse = ""
    private var turn = 0
    private var picture = "https://avatars.githubusercontent.com/u/1?v=1"
    val storage = MockWebServer().also { it.dispatcher = this; it.start() }
    val site = MockWebServer().also { it.dispatcher = this; it.start() }

    override fun dispatch(request: RecordedRequest): MockResponse {
        val path = request.url.encodedPath
        val own = request.url.port == site.port
        val call = Call("${request.method} ${if (own) "" else "storage"}$path", request.headers["Cookie"].orEmpty(), request.body?.string(Charsets.ISO_8859_1).orEmpty(), request.headers)
        calls += call
        fun page(html: String) = MockResponse.Builder().code(200).addHeader("Set-Cookie", "_gh_sess=turn${++turn}; path=/; HttpOnly").body(page.invoke(html)).build()
        fun json(code: Int, text: String) = MockResponse.Builder().code(code).body(text).build()
        if (refuse.isNotEmpty() && call.line.startsWith(refuse)) return json(401, "{}")
        if (own && !loggedIn) return MockResponse.Builder().code(302).addHeader("Location", "/login?return_to=x").build()
        // Like GitHub, only accept the newest session cookie.
        if (own && turn > 0 && "_gh_sess=turn$turn" !in call.cookies) return json(422, "{}")
        return when (call.line) {
            "GET /settings/profile" -> page("""<meta name="user-login" content="$user"><meta name="fetch-nonce" content="v2:n1">
                <div class="avatar-upload-container"><img class="avatar-user" src="$picture"></div>
                <file-attachment input="avatar_upload" data-alambic-owner-id="77" data-alambic-owner-type="User" data-upload-policy-url="/upload/policies/avatars">
                <input type="hidden" value="tok&#43;policy==" data-csrf="true" class="js-data-upload-policy-url-csrf"></file-attachment>""")
            "POST /upload/policies/avatars" -> if ("tok+policy==" !in call.body) json(422, "{}") else json(201, """{"upload_url":"${storage.url("/avatars")}","header":{"GitHub-Remote-Auth":"ticket"},
                "form":{"key":"abc","acl":null},"same_origin":false,"upload_authenticity_token":"secret-form-token","asset":{},"asset_upload_url":"/upload/avatars/5","asset_upload_authenticity_token":"tok-confirm"}""")
            "POST storage/avatars" -> json(201, """{"id":4242,"cropped_dimensions":"10,20,300,300"}""")
            "PUT /upload/avatars/5" -> json(200, "{}")
            "GET /settings/avatars/4242" -> page("""<form id="avatar-crop-form" action="/settings/avatars/4242" method="post"><input type="hidden" name="authenticity_token" value="tok-crop">
                <input type="hidden" name="cropped_x" value="0"><input type="hidden" name="cropped_y" value="0"><input type="hidden" name="cropped_width" value="0"><input type="hidden" name="cropped_height" value="0"></form>""")
            "POST /settings/avatars/4242" -> { picture = picture.replace("v=1", "v=2"); MockResponse.Builder().code(302).addHeader("Location", "/settings/profile").build() }
            else -> json(404, "")
        }
    }
}

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-420dpi")
class PictureTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()
    private val website = FakeWebsite()
    private val store = MemoryStore(null)
    private val web = WebSession(store, website.site.url("/")).apply { accept("user_session=login-secret; logged_in=yes") }
    private val picture = ByteArray(3000) { (it % 100 + 20).toByte() }

    private fun send() = runBlocking { PictureUpload(web, "test").send("me", picture, 800) }
    private fun error(): String = assertThrows(ApiError::class.java) { send() }.message!!

    @Test fun sendsTheSameRequestsAsTheWebsite() {
        assertTrue(send())
        assertEquals(listOf("GET /settings/profile", "POST /upload/policies/avatars", "POST storage/avatars", "PUT /upload/avatars/5", "GET /settings/avatars/4242", "POST /settings/avatars/4242", "GET /settings/profile"), website.calls.map { it.line })
        val policy = website.calls[1].body
        for (part in listOf("name=\"size\"" to "3000", "name=\"content_type\"" to "image/jpeg", "name=\"owner_id\"" to "77", "name=\"owner_type\"" to "User")) assertTrue(part.first, Regex(Regex.escape(part.first) + "[\\s\\S]{0,60}?\\r\\n\\r\\n" + part.second).containsMatchIn(policy))
        assertEquals("v2:n1", website.calls[1].headers["X-Fetch-Nonce"])
        val upload = website.calls[2]
        assertEquals("ticket", upload.headers["GitHub-Remote-Auth"])
        assertTrue(upload.body.indexOf("name=\"key\"") in 0 until upload.body.indexOf("name=\"file\""))
        assertTrue(picture.toString(Charsets.ISO_8859_1) in upload.body)
        assertEquals("authenticity_token=tok-crop&cropped_x=10&cropped_y=20&cropped_width=300&cropped_height=300&op=save", website.calls[5].body)
    }

    @Test fun theLoginGoesToGitHubOnly() {
        send()
        val upload = website.calls.single { "storage" in it.line }
        assertEquals("", upload.cookies)
        assertFalse(listOf("login-secret", "secret-form-token", "_gh_sess").any { it in upload.body || it in upload.headers.toString() })
        assertTrue(website.calls.filter { "storage" !in it.line }.all { "user_session=login-secret" in it.cookies })
        assertTrue("_gh_sess=turn3" in store.load()!!)
    }

    @Test fun asksForANewLoginWhenTheSessionEnded() {
        website.loggedIn = false
        assertThrows(SessionEnded::class.java) { send() }
        assertFalse(web.active)
        assertNull(store.load())
    }

    @Test fun refusesAnotherAccount() {
        website.user = "someone"
        assertTrue("someone" in error())
        assertFalse(web.active)
        assertEquals(1, website.calls.size)
    }

    @Test fun saysSoWhenGitHubChangedThePage() {
        website.page = { "<html><p>New design</p></html>" }
        assertTrue("step 1" in error())
        website.page = { if ("file-attachment" in it) it else "<p>New design</p>" }
        assertTrue("step 5" in error())
        assertTrue(web.active)
        website.page = { it.replace("/upload/policies/avatars", "https://elsewhere.example/upload/policies/avatars") }
        assertTrue("outside GitHub" in error())
    }

    @Test fun aRefusedUploadKeepsTheAppSignedIn() {
        val tokens = MemoryStore(TOKEN)
        val app = AppState(tokens, FakeGitHub().url, web)
        for (step in listOf("POST /upload", "POST storage", "PUT", "POST /settings")) {
            website.refuse = step
            assertThrows(step, ApiError::class.java) { send() }.let { app.failed(it) }
            assertEquals(TOKEN, tokens.load())
        }
        app.signOut()
        assertNull(tokens.load())
        assertNull(store.load())
        assertFalse(web.active)
    }

    @Test fun waitsForAFinishedLogin() {
        val fresh = WebSession(MemoryStore(null))
        assertFalse(fresh.accept(null))
        assertFalse(fresh.accept("_gh_sess=a; logged_in=no"))
        assertFalse(fresh.accept("_gh_sess=a; user_session=; __Host-user_session_same_site=b"))
        assertTrue(fresh.accept("_gh_sess=a; user_session=b"))
    }

    @Test fun picksCutsAndUploads() {
        val hub = FakeGitHub().apply { add("nice-app"); extra = { _, _, p, _ -> if (p.startsWith("/users/")) ok(json("login" to "me", "name" to "Me")) else null } }
        val photo = File.createTempFile("photo", ".png").apply {
            val image = Bitmap.createBitmap(1200, 800, Bitmap.Config.ARGB_8888)
            for (x in 0 until 1200) for (y in 0 until 800) image.setPixel(x, y, if (x < 200 || x >= 1000) android.graphics.Color.RED else android.graphics.Color.rgb(20, 60 + y / 8, 200))
            outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        val app = AppState(MemoryStore(TOKEN), hub.url, web)
        ui.setContent { Root(app) }
        ui.waitUntilAtLeastOneExists(hasText("nice-app"), 10_000)
        ui.runOnUiThread { app.open(ChangePicture(Uri.fromFile(photo).toString())) }
        ui.waitUntilAtLeastOneExists(hasText("Use this picture"), 10_000)
        ui.waitForIdle(); captureScreenRoboImage("/tmp/shots/picture.png")
        ui.onNodeWithText("Use this picture").performScrollTo().performClick()
        ui.waitUntilAtLeastOneExists(hasText("Your picture is changed"), 10_000)
        val sent = BitmapFactory.decodeByteArray(app.picture, 0, app.picture!!.size)
        assertEquals(800 to 800, sent.width to sent.height)
        // The middle square of the photo has no red left in it.
        for (x in listOf(5, 400, 794)) assertTrue(android.graphics.Color.red(sent.getPixel(x, 400)) < 90)
        ui.onNodeWithText("You").performClick()

        ui.waitUntilAtLeastOneExists(hasText("Change picture"), 10_000)
        ui.waitForIdle(); captureScreenRoboImage("/tmp/shots/you.png")
    }

    @Test fun framingNeverLeavesAGap() {
        val framing = Framing(1200, 800)
        framing.move(500f, androidx.compose.ui.geometry.Offset(9000f, -9000f), 1f)
        framing.target(500f).let { assertEquals(0f, it.left, .01f); assertEquals(0f, it.top, .01f); assertEquals(750f, it.right, .01f) }
        framing.move(500f, androidx.compose.ui.geometry.Offset(-9000f, -9000f), 2f)
        framing.target(500f).let { assertEquals(500f, it.right, .01f); assertEquals(500f, it.bottom, .01f) }
    }

    @Test fun opensTheLoginPageWhenNotLoggedIn() {
        web.clear()
        val hub = FakeGitHub().apply { add("nice-app") }
        val photo = File.createTempFile("photo", ".png").apply { outputStream().use { Bitmap.createBitmap(300, 300, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, it) } }
        val app = AppState(MemoryStore(TOKEN), hub.url, web)
        ui.setContent { Root(app) }
        ui.waitUntilAtLeastOneExists(hasText("nice-app"), 10_000)
        ui.runOnUiThread { app.open(ChangePicture(Uri.fromFile(photo).toString())) }
        ui.waitUntilAtLeastOneExists(hasText("Use this picture"), 10_000)
        ui.onNodeWithText("Use this picture").performScrollTo().performClick()
        ui.waitUntilAtLeastOneExists(hasText("Log in to GitHub"), 10_000)
        assertTrue(website.calls.isEmpty())
        // The login finishes, and the upload goes on by itself.
        ui.runOnUiThread { web.accept("user_session=x"); app.back() }
        ui.waitUntilAtLeastOneExists(hasText("Your picture is changed"), 10_000)
        assertNotNull(app.picture)
    }
}
