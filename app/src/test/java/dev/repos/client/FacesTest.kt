package dev.repos.client

import android.graphics.Bitmap
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.github.takahirom.roborazzi.captureScreenRoboImage
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okio.Buffer
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-night-420dpi")
class FacesTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()
    private val asked = CopyOnWriteArrayList<RecordedRequest>()
    private val pictures = MockWebServer().also {
        it.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                asked += request
                if (request.url.encodedPath == "/none") return MockResponse.Builder().code(404).build()
                val image = Bitmap.createBitmap(120, 120, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF000000.toInt() or request.url.encodedPath.hashCode() * 7919) }
                return MockResponse.Builder().addHeader("Cache-Control", "max-age=300").body(Buffer().write(ByteArrayOutputStream().also { out -> image.compress(Bitmap.CompressFormat.PNG, 100, out) }.toByteArray())).build()
            }
        }
        it.start()
    }
    private fun user(name: String) = json("login" to name, "avatar_url" to pictures.url("/$name?v=4").toString())
    private val time = "2026-12-22T01:00:00Z"
    private fun issue(n: Int, who: String) = json("number" to n, "title" to "Issue $n", "state" to "open", "user" to user(who), "updated_at" to time, "created_at" to time, "body_html" to "<p>What happened with <code>lock()</code>?</p>")
    private val hub = FakeGitHub().apply {
        add("nice-app")
        extra = { _, _, p, _ ->
            when {
                p.endsWith("/issues") -> ok(JSONArray((1..12).map { issue(it, if (it % 3 == 0) "none" else if (it % 3 == 1) "ann" else "bob") }))
                p.endsWith("/issues/1") -> ok(issue(1, "ann"))
                p.endsWith("/comments") -> ok(JSONArray(listOf(json("id" to 5, "user" to user("bob"), "created_at" to time, "body_html" to "<p>Same here.</p>"), json("id" to 6, "user" to user("me"), "created_at" to time, "body_html" to "<p>Fixed.</p>"), json("id" to 7, "user" to null, "created_at" to time, "body_html" to "<p>Thanks.</p>"))))
                p.endsWith("/commits") -> ok(JSONArray(listOf(json("sha" to "abc1234", "author" to user("bob"), "commit" to json("message" to "Linked", "author" to json("name" to "Bob B", "date" to time), "committer" to json("date" to time))), json("sha" to "def5678", "author" to null, "commit" to json("message" to "Not linked", "author" to json("name" to "Zoe", "date" to time), "committer" to json("date" to time))))))
                p == "/users/bob" -> ok(user("bob"))
                p == "/users/bob/repos" -> ok(JSONArray())
                else -> null
            }
        }
    }
    private fun see(text: String) = ui.waitUntilAtLeastOneExists(hasText(text, substring = true), 10_000)
    private fun tap(text: String) { see(text); ui.onAllNodesWithText(text).onLast().performClick() }
    private fun shot(name: String) { ui.waitForIdle(); captureScreenRoboImage("/tmp/shots/$name.png") }
    private fun shown(who: String) = Faces.ready(Faces.address(pictures.url("/$who?v=4").toString())) != null
    private fun start() { ui.setContent { Root(AppState(MemoryStore(TOKEN), hub.url, WebSession(MemoryStore(null)))) }; tap("nice-app"); see("Pull requests") }
    private fun web(view: View): WebView? = view as? WebView ?: (view as? ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { web(g.getChildAt(it)) } }

    @Test fun showsFacesInIssuesAndTheirConversation() {
        start(); ui.onNodeWithText("Issues").performScrollTo(); tap("Issues"); see("Issue 5")
        ui.waitUntil("faces", 10_000) { ui.waitForIdle(); shown("ann") && shown("bob") }
        shot("40-faces-issues")
        assertEquals("one download for each person", listOf("/ann", "/bob"), asked.map { it.url.encodedPath }.filter { it != "/none" }.sorted())
        assertTrue(asked.all { it.headers["Authorization"] == null && it.headers["Cookie"] == null && it.url.queryParameter("s") == "120" && it.url.queryParameter("v") == "4" })
        tap("Issue 1"); see("Write a comment"); shot("41-faces-issue")
        lateinit var html: String
        ui.waitUntil("page", 10_000) { ui.waitForIdle(); web(ui.activity.window.decorView)?.let { html = Shadows.shadowOf(it).lastLoadDataWithBaseURL.data } != null }
        File("/tmp/shots/posts.html").writeText(html)
        for (who in listOf("ann", "bob", "me")) assertTrue(who, "/$who?v=4&amp;s=120&quot;)'></i>" in html && "href='app://user/$who'" in html)
        assertTrue("G</span>" in html && ">ghost</a>" in html)
        assertEquals("in my own repo I can edit all of them", listOf("app://edit/5", "app://edit/6", "app://edit/7"), Regex("app://edit/\\d+").findAll(html).map { it.value }.toList())
    }

    @Test fun showsALetterForCommitsWithoutAnAccount() {
        start(); tap("Commits"); see("Not linked"); ui.waitUntil("face", 10_000) { ui.waitForIdle(); shown("bob") }
        ui.onNodeWithText("Z").assertExists(); shot("42-faces-commits")
    }

    @Test fun badAddressesAreHarmless() {
        assertNull(Faces.address(null))
        assertNull(Faces.address("not an address"))
        assertEquals("https://avatars.githubusercontent.com/u/1?v=4&s=400", Faces.address("https://avatars.githubusercontent.com/u/1?v=4", true).toString())
        val html = android.text.TextUtils.htmlEncode(Faces.address("https://x.example/a'onerror='b").toString())
        assertFalse("'" in html)
    }
}
