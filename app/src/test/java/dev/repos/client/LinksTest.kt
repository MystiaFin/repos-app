package dev.repos.client

import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.pm.PackageInfo
import android.net.Uri
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.github.takahirom.roborazzi.captureScreenRoboImage
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-420dpi")
class LinksTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()
    private val time = "2026-12-22T01:00:00Z"
    private fun post(id: Int, text: String) = json("id" to id, "user" to json("login" to "ann"), "created_at" to time, "body_html" to "<p>$text</p>")
    private val hub = FakeGitHub().apply {
        add("nice-app")
        extra = { r, _, p, _ ->
            when {
                p.startsWith("/repos/me/nice-app/git/matching-refs/heads/") -> ok(JSONArray(listOf("main", "feature/one", "feature").filter { it.startsWith(p.substringAfter("heads/")) }.map { json("ref" to "refs/heads/$it") }))
                p.startsWith("/repos/me/nice-app/git/matching-refs/tags/") -> ok(JSONArray(listOf("v1").filter { it.startsWith(p.substringAfter("tags/")) }.map { json("ref" to "refs/tags/$it") }))
                p == "/repos/me/nice-app/releases/tags/v1" -> ok(json("id" to 11))
                p == "/repos/me/nice-app/releases/latest" -> ok(json("id" to 12))
                p.startsWith("/repos/me/nice-app/releases/tags/") -> ok(json(), 404)
                p in listOf("/users/ann", "/users/acme", "/users/me") -> ok(json("login" to p.substringAfterLast('/')))
                p.startsWith("/users/") -> ok(json(), 404)
                p.endsWith("/issues/7") -> ok(json("number" to 7, "title" to "Linked issue", "state" to "open", "user" to json("login" to "ann"), "created_at" to time, "body_html" to "<p>Top</p>"))
                p.endsWith("/issues/7/comments") -> ok(JSONArray(listOf(post(1, "First"), post(2, "Second"), post(3, "Third"))))
                else -> null
            }
        }
    }
    private fun state(store: TokenStore = MemoryStore(TOKEN)) = AppState(store, hub.url, WebSession(MemoryStore(null)))
    private fun see(text: String) = ui.waitUntilAtLeastOneExists(hasText(text, substring = true), 10_000)

    @Test fun findsTheScreenForEachKindOfLink() = runBlocking {
        val app = state()
        val r = "me/nice-app"
        val cases = mapOf(
            "https://github.com" to Home,
            "https://github.com/ann" to UserView("ann"),
            "https://github.com/ann?tab=repositories" to UserView("ann"),
            "https://github.com/orgs/acme" to UserView("acme"),
            "https://www.github.com/$r" to Repo(r),
            "http://github.com/$r.git" to Repo(r),
            "https://github.com/$r/tree/main" to Folder(r, "main", ""),
            "https://github.com/$r/tree/feature/one/src/ui" to Folder(r, "feature/one", "src/ui"),
            "https://github.com/$r/tree/feature/src" to Folder(r, "feature", "src"),
            "https://github.com/$r/blob/main/src/Main%20App.kt#L3" to FileView(r, "main", "src/Main App.kt"),
            "https://github.com/$r/blob/v1/README.md" to FileView(r, "v1", "README.md"),
            "https://github.com/$r/blob/refs/heads/main/README.md" to FileView(r, "main", "README.md"),
            "https://github.com/$r/blob/${"a".repeat(40)}/a/b.txt" to FileView(r, "a".repeat(40), "a/b.txt"),
            "https://github.com/$r/commits" to Commits(r, "main"),
            "https://github.com/$r/commits/main/src" to Commits(r, "main", "src"),
            "https://github.com/$r/commit/abc123" to CommitView(r, "abc123"),
            "https://github.com/$r/issues" to IssueList(r, false),
            "https://github.com/$r/issues/7" to IssueView(r, 7, false),
            "https://github.com/$r/issues/7#issuecomment-2" to IssueView(r, 7, false, "issuecomment-2"),
            "https://github.com/$r/pulls" to IssueList(r, true),
            "https://github.com/$r/pull/8" to IssueView(r, 8, true),
            "https://github.com/$r/pull/8/files" to PullFiles(r, 8),
            "https://github.com/$r/pull/8/files#discussion_r5" to IssueView(r, 8, true, "discussion_r5"),
            "https://github.com/$r/pull/8/commits/abc" to CommitView(r, "abc"),
            "https://github.com/$r/releases" to ReleaseList(r),
            "https://github.com/$r/releases/tag/v1" to ReleaseView(r, 11),
            "https://github.com/$r/releases/latest" to ReleaseView(r, 12),
            "https://github.com/$r/actions" to RunList(r),
            "https://github.com/$r/actions/runs/99/job/5" to RunView(r, 99),
            "https://github.com/$r/branches" to Branches(r),
            "https://github.com/$r/tags" to Tags(r),
            "https://github.com/$r/stargazers" to stargazers(r),
            "https://github.com/$r/watchers" to watchers(r),
            "https://github.com/$r/forks" to forks(r),
            "https://github.com/$r/network/members" to forks(r),
            "https://github.com/$r/graphs/contributors" to contributors(r),
            "https://github.com/$r/discussions" to DiscussionList(r),
            "https://github.com/$r/discussions/categories/q-a" to DiscussionList(r),
            "https://github.com/$r/discussions/3" to DiscussionView(r, 3),
            "https://github.com/$r/discussions/3#discussioncomment-9" to DiscussionView(r, 3, "discussioncomment-9"),
            "https://github.com/ann?tab=stars" to Stars("ann"),
            "https://github.com/ann?tab=followers" to followers("ann"),
            "https://github.com/ann?tab=following" to following("ann"),
            "https://github.com/stars" to Stars("me"),
            "https://github.com/stars/ann" to Stars("ann"),
            "https://github.com/issues" to MyIssues(false),
            "https://github.com/pulls" to MyIssues(true),
            "https://github.com/discussions" to MyDiscussions,
            "https://github.com/orgs/acme/people" to PeopleList("Members", "acme", "/orgs/acme/members"),
            "https://gist.github.com/ann/0123456789abcdef0123" to GistView("0123456789abcdef0123"),
        )
        for ((link, screen) in cases) assertEquals(link, screen, app.screenFor(Uri.parse(link)))
        for (screen in cases.values) addressOf(screen)?.let { assertEquals("shared as $it", (screen as? IssueView)?.copy(focus = "") ?: (screen as? DiscussionView)?.copy(focus = "") ?: screen, app.screenFor(Uri.parse(it))) }
        assertEquals("me", app.me)
        for (link in listOf(
            "https://github.com/login", "https://github.com/login/oauth/authorize?client_id=x", "https://github.com/settings/tokens/new", "https://github.com/settings/profile", "https://github.com/$r/wiki", "https://github.com/$r/network",
            "https://github.com/$r/issues/new", "https://github.com/$r/settings", "https://github.com/$r/releases/download/v1/a.zip", "https://github.com/$r/releases/tag/none", "https://github.com/me/unknown", "https://github.com/nobody-here",
            "https://github.com.evil.example/$r", "https://evil.example/$r", "file:///github.com/$r", "https://gist.github.com/ann",
        )) assertNull(link, app.screenFor(Uri.parse(link)))
    }

    /** Registers another app, so that Android has something to choose from. */
    private fun install(name: String, vararg hosts: String?) {
        val packages = shadowOf(ui.activity.packageManager)
        packages.installPackage(PackageInfo().apply { packageName = name })
        val part = ComponentName(name, "$name.Main")
        packages.addOrUpdateActivity(ActivityInfo().apply { packageName = name; this.name = part.className; exported = true })
        packages.addIntentFilterForActivity(part, IntentFilter(Intent.ACTION_VIEW).apply {
            addCategory(Intent.CATEGORY_DEFAULT); addCategory(Intent.CATEGORY_BROWSABLE); addDataScheme("https"); hosts.filterNotNull().forEach { addDataAuthority(it, null) }
        })
    }

    @Test fun otherPagesGoToTheBrowserAndNeverBackToThisApp() {
        install("com.github.android", "github.com"); install("org.example.browser")
        val out = shadowOf(ui.activity as Activity)
        assertTrue(ui.activity.browse("https://github.com/settings/tokens/new"))
        assertEquals("org.example.browser", out.nextStartedActivity.`package`)
        val app = state()
        ui.runOnUiThread { app.link = Uri.parse("https://github.com/me/nice-app/wiki") }
        ui.setContent { Root(app) }
        var sent: Intent? = null
        ui.waitUntil("browser", 10_000) { ui.waitForIdle(); sent = out.nextStartedActivity; sent != null }
        assertEquals("org.example.browser" to "https://github.com/me/nice-app/wiki", sent!!.`package` to sent!!.dataString)
        assertEquals(1, app.stack.size)
        // A browser that sends the link straight back must not start an endless loop.
        ui.runOnUiThread { app.link = Uri.parse("https://github.com/me/nice-app/wiki") }
        see("Open it in your browser"); assertNull(out.nextStartedActivity)
    }

    @Test fun withoutABrowserNothingIsOpened() { install("com.github.android", "github.com"); assertFalse(ui.activity.browse("https://github.com/login")) }

    @Test fun opensTheLinkedComment() {
        val app = state()
        ui.runOnUiThread { app.link = Uri.parse("https://github.com/me/nice-app/issues/7#issuecomment-2") }
        ui.setContent { Root(app) }
        see("Linked issue"); see("Write a comment")
        assertTrue(app.stack.last().outside)
        val pages = mutableListOf<String>()
        fun walk(v: android.view.View) { if (v is android.webkit.WebView) pages += shadowOf(v).lastLoadDataWithBaseURL.data; (v as? android.view.ViewGroup)?.let { g -> for (i in 0 until g.childCount) walk(g.getChildAt(i)) } }
        ui.waitUntil("pages", 10_000) { ui.waitForIdle(); pages.clear(); walk(ui.activity.window.decorView); pages.size == 2 }
        val (before, after) = pages.sortedBy { "Second" in it }
        assertTrue("Top" in before && "First" in before && "Second" !in before && "class='post here'" !in before)
        assertTrue("Third" in after && Regex("post here.*Second", RegexOption.DOT_MATCHES_ALL).containsMatchIn(after))
        assertEquals("nothing is left out", 4, pages.sumOf { Regex("<div class=('post here'|post)>").findAll(it).count() })
        ui.runOnUiThread { ui.activity.onBackPressedDispatcher.onBackPressed() }; ui.waitForIdle()
        assertEquals(Home, app.stack.last().screen)
    }

    @Test fun everyPageCanBeShared() {
        val app = state()
        ui.setContent { Root(app) }; see("nice-app"); ui.runOnUiThread { app.open(Repo("me/nice-app")) }
        see("Pull requests"); ui.onNodeWithContentDescription("Share").performClick(); see("Copy link"); ui.onNodeWithText("Share link").performClick(); ui.waitForIdle()
        val sheet = shadowOf(ui.activity as Activity).nextStartedActivity
        assertEquals(Intent.ACTION_CHOOSER, sheet.action)
        assertEquals("https://github.com/me/nice-app", sheet.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)!!.getStringExtra(Intent.EXTRA_TEXT))
    }

    @Test fun waitsForTheSignIn() {
        val app = state(MemoryStore(null))
        ui.runOnUiThread { app.link = Uri.parse("https://github.com/me/nice-app") }
        ui.setContent { Root(app) }; see("Open GitHub"); assertEquals("https://github.com/me/nice-app", app.link.toString())
        ui.runOnUiThread { app.act { app.signIn(TOKEN) } }
        see("Pull requests"); assertEquals(Repo("me/nice-app"), app.stack.last().screen)
    }

    @Test fun guidesThroughThePhoneSettings() {
        install("com.github.android", "github.com")
        val out = shadowOf(ui.activity as Activity)
        val app = state()
        ui.setContent { Root(app) }; see("nice-app")
        ui.runOnUiThread { app.open(Links) }
        see("Turn it off for the GitHub app"); ui.waitForIdle(); captureScreenRoboImage("/tmp/shots/50-links.png")
        ui.onNodeWithText("1. Turn it off for the GitHub app").performClick(); ui.waitForIdle()
        out.nextStartedActivity.let { assertEquals(Settings.ACTION_APP_OPEN_BY_DEFAULT_SETTINGS to "package:com.github.android", it.action to it.dataString) }
        ui.onNodeWithText("2. Turn it on for this app").performClick(); ui.waitForIdle()
        assertEquals("package:" + ui.activity.packageName, out.nextStartedActivity.dataString)
    }

    @Test fun theAppIsOfferedForGitHubLinksOnly() {
        fun offered(link: String) = ui.activity.packageManager.queryIntentActivities(Intent(Intent.ACTION_VIEW, Uri.parse(link)).addCategory(Intent.CATEGORY_BROWSABLE), 0).any { it.activityInfo.name.endsWith("MainActivity") }
        for (link in listOf("https://github.com/a/b", "http://github.com/a", "https://www.github.com/a/b", "https://gist.github.com/a/1")) assertTrue(link, offered(link))
        for (link in listOf("https://example.com/", "https://raw.githubusercontent.com/a/b/c", "https://docs.github.com/x")) assertFalse(link, offered(link))
    }
}
