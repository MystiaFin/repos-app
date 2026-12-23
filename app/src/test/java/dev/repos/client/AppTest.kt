package dev.repos.client

import android.content.ClipData
import android.content.ClipboardManager
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.espresso.IdlingPolicies
import androidx.lifecycle.Lifecycle
import com.github.takahirom.roborazzi.captureScreenRoboImage
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.concurrent.TimeUnit

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-420dpi")
class AppTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()
    private val hub = FakeGitHub()
    private val store = MemoryStore(TOKEN)
    private lateinit var app: AppState

    @Before fun fill() {
        IdlingPolicies.setMasterPolicyTimeout(8, TimeUnit.SECONDS)
        hub.add("old-homework", about = "Things from last year", language = "Java")
        hub.add("nice-app", private = true, about = "A small app")
        hub.add("dotfiles", language = "Nix")
        hub.files["README.md"] = "# Readme".encodeToByteArray()
        hub.files["src/Main.kt"] = "fun main() {\r\n    println(\"hi\")\r\n}\r\n".encodeToByteArray()
        hub.files["blob.bin"] = byteArrayOf(0, 1, 2)
    }

    private fun start() { app = AppState(store, hub.url, WebSession(MemoryStore(null))); ui.setContent { Root(app) } }
    private fun until(what: String, ready: () -> Boolean) = ui.waitUntil(what, 10_000) { ui.waitForIdle(); ready() }
    private fun see(text: String) = ui.waitUntilAtLeastOneExists(hasText(text, substring = true), 10_000)
    private fun gone(text: String) = ui.waitUntilDoesNotExist(hasText(text, substring = true), 10_000)
    private fun tap(text: String) { see(text); ui.onAllNodesWithText(text).onLast().performClick() }
    private fun row(text: String) { see(text); ui.onNodeWithText(text).performScrollTo().performClick() }
    private fun shot(name: String) { ui.waitForIdle(); File("/tmp/shots").mkdirs(); captureScreenRoboImage("/tmp/shots/$name.png") }
    private fun field(label: String) = ui.onNode(hasSetTextAction() and hasText(label))
    private fun called(prefix: String) = hub.calls.filter { it.startsWith(prefix) && "/graphql" !in it }

    @Test fun deletesOnlyAfterConfirming() {
        hub.staleList = true
        start(); see("old-homework"); shot("1-repos")
        tap("old-homework"); see("Files"); shot("2-repo"); row("Settings"); row("Delete repo"); see("Delete old-homework?"); shot("4-delete")
        tap("Cancel"); gone("Delete old-homework?")
        assertTrue(called("DELETE").isEmpty())
        row("Delete repo"); tap("Delete"); see("was deleted"); 
        assertEquals(listOf("DELETE /repos/me/old-homework"), called("DELETE"))
        assertEquals(setOf("me/nice-app", "me/dotfiles"), hub.repos.keys)
        gone("Things from last year"); see("nice-app")
        app.act { app.loadRepos() }; until("reload") { !app.busy }
        assertFalse(app.repos.containsKey("me/old-homework"))
    }

    @Test fun changesVisibilityBothWays() {
        start(); tap("old-homework"); row("Settings"); row("Private"); see("Make old-homework private?"); tap("Make private"); gone("Make old-homework private?")
        assertTrue(hub.repos["me/old-homework"]!!.getBoolean("private"))
        row("Private"); see("all of its history"); tap("Make public"); see("Anyone can see this repo")
        assertFalse(hub.repos["me/old-homework"]!!.getBoolean("private"))
        assertEquals(listOf("PATCH /repos/me/old-homework {\"private\":true}", "PATCH /repos/me/old-homework {\"private\":false}"), called("PATCH"))
    }

    @Test fun renamesAndEditsAbout() {
        start(); tap("old-homework"); row("Settings"); row("About"); field("About").performTextReplacement("Fresh text"); shot("3-about"); tap("Save"); gone("Save")
        assertEquals("Fresh text", hub.repos["me/old-homework"]!!.str("description"))
        row("Name"); field("Name").performTextReplacement("new-name"); tap("Rename"); gone("The old address")
        see("new-name"); assertTrue("me/new-name" in hub.repos); assertFalse(app.repos.containsKey("me/old-homework")); row("Settings")
        row("Topics"); field("Topics").performTextReplacement("One, two"); tap("Save"); see("one, two")
        row("Archive"); tap("Archive"); see("Unarchive")
    }

    @Test fun createsRepoAndShowsGitHubsErrorInTheDialog() {
        start(); tap("New repo"); field("Name").performTextInput("dotfiles"); tap("Create"); see("name already exists"); shot("5-new")
        field("Name").performTextReplacement("brand-new"); tap("Create"); see("Pull requests")
        assertTrue(hub.repos["me/brand-new"]!!.getBoolean("private"))
    }

    @Test fun browsesAndEditsFilesKeepingWindowsLineEnds() {
        start(); tap("nice-app"); row("Files"); see("src"); shot("6-files"); tap("src"); tap("Main.kt"); see("println"); shot("7-code")
        ui.onNodeWithContentDescription("Edit").performClick(); see("Save")
        ui.onNode(hasSetTextAction()).performTextReplacement("fun main() {\n}\n"); tap("Save"); see("What changed?"); ui.onAllNodesWithText("Save").onLast().performClick()
        gone("What changed?"); gone("println")
        assertEquals("fun main() {\r\n}\r\n", hub.files["src/Main.kt"]!!.decodeToString())
    }

    @Test fun addsAndDeletesFiles() {
        start(); tap("nice-app"); row("Files"); see("src"); ui.onNodeWithContentDescription("Add").performClick(); see("New file"); shot("8-add"); tap("New file")
        field("File name").performTextInput("docs/a b#1.txt"); ui.onAllNodes(hasSetTextAction()).onLast().performTextInput("text"); tap("Save"); see("What changed?")
        ui.onAllNodesWithText("Save").onLast().performClick(); see("docs")
        assertEquals("text", hub.files["docs/a b#1.txt"]!!.decodeToString())
        tap("blob.bin"); see("not a text file"); ui.onNodeWithContentDescription("More").performClick(); tap("Delete"); see("What changed?"); tap("Delete"); gone("blob.bin")
        assertFalse("blob.bin" in hub.files)
    }

    @Test fun showsCommitsAndBranches() {
        start(); tap("nice-app"); row("Commits"); tap("Change number 1"); see("val name"); shot("9-commit")
        app.back(); app.back(); row("Branches"); see("feature/one"); shot("10-branches"); ui.onNodeWithContentDescription("Delete feature/one").performClick(); tap("Delete")
        gone("Delete branch"); assertEquals(listOf("DELETE /repos/me/nice-app/git/refs/heads/feature/one"), called("DELETE"))
    }

    @Test fun signsInFromTheClipboard() {
        store.token = null; start(); see("Open GitHub"); shot("0-signin"); tap("Open GitHub")
        val clipboard = ui.activity.getSystemService(ClipboardManager::class.java)
        clipboard.setPrimaryClip(ClipData.newPlainText("", TOKEN))
        ui.activityRule.scenario.moveToState(Lifecycle.State.STARTED).moveToState(Lifecycle.State.RESUMED)
        see("nice-app"); assertEquals(TOKEN, store.token); assertFalse(clipboard.hasPrimaryClip())
    }

    @Test fun explainsWhenComingBackWithoutAToken() {
        store.token = null; start(); tap("Open GitHub"); assertEquals(0, ui.onAllNodesWithText("No token was copied", substring = true).fetchSemanticsNodes().size)
        ui.activityRule.scenario.moveToState(Lifecycle.State.STARTED).moveToState(Lifecycle.State.RESUMED)
        see("No token was copied"); shot("30-no-token")
    }

    @Test fun refusesTokenThatCannotDelete() {
        store.token = null; hub.scopes = "repo"; start()
        ui.onNode(hasSetTextAction()).performTextInput(TOKEN); tap("Sign in"); see("missing: delete_repo"); assertNull(store.token)
    }

    @Test fun endsSessionWhenTokenIsRevoked() {
        start(); see("nice-app"); hub.valid = false; tap("nice-app"); see("sign in again"); assertNull(store.token)
    }

    @Test @Config(qualifiers = "+night") fun dark() { start(); see("nice-app"); shot("11-dark"); tap("old-homework"); see("Pull requests"); shot("12-dark-repo") }

    private val now = "2026-12-21T08:00:00Z"
    private fun issue(n: Int, title: String, pull: Boolean) = json(
        "number" to n, "title" to title, "state" to "open", "user" to json("login" to "me"), "created_at" to now, "updated_at" to now, "body" to "Body", "body_html" to "<p>Body</p>",
        "labels" to JSONArray(listOf(json("name" to "bug"))), "assignees" to JSONArray(), "locked" to false,
    ).apply { if (pull) put("pull_request", json()) }

    private fun more(entry: String) { ui.onNodeWithContentDescription("More").performClick(); tap(entry) }

    @Test fun issuesCanBeReadAnsweredAndClosed() {
        val one = issue(1, "It crashes", false)
        hub.extra = { r, m, p, b ->
            when {
                p.endsWith("/issues") && m == "GET" -> hub.ok(JSONArray(if (r.url.queryParameter("state") == "open") listOf(one, issue(2, "A pull", true)) else emptyList()))
                p.endsWith("/issues/1") && m == "PATCH" -> { b.keys().forEach { one.put(it, b[it]) }; hub.ok(one) }
                p.endsWith("/issues/1") -> hub.ok(one)
                p.endsWith("/issues/1/comments") -> hub.ok(if (m == "GET") JSONArray() else json())
                p.endsWith("/labels") && m == "GET" -> hub.ok(JSONArray(listOf("bug", "idea").map { json("name" to it) }))
                p.endsWith("/labels") -> hub.ok(JSONArray())
                else -> null
            }
        }
        start(); tap("nice-app"); row("Issues"); see("It crashes"); shot("20-issues"); assertEquals(0, ui.onAllNodesWithText("A pull").fetchSemanticsNodes().size)
        tap("It crashes"); see("Write a comment"); shot("21-issue")
        ui.onNode(hasSetTextAction()).performTextInput("On it"); ui.onNodeWithContentDescription("Send").performClick()
        until("comment") { called("POST").isNotEmpty() && !app.busy }; assertEquals("POST /repos/me/nice-app/issues/1/comments {\"body\":\"On it\"}", called("POST").single())
        more("Labels"); tap("idea"); tap("Save"); gone("Save"); assertTrue(called("PUT").single().endsWith("{\"labels\":[\"bug\",\"idea\"]}"))
        more("Close"); see("Closed"); assertEquals("closed", one.getString("state"))
    }

    @Test fun pullRequestsCanBeMerged() {
        val side = json("ref" to "feature/one", "sha" to "abc", "repo" to json("full_name" to "me/nice-app"))
        val pull = issue(2, "Add a thing", false).put("head", side).put("base", json("ref" to "main", "repo" to json())).put("mergeable_state", "clean").put("changed_files", 1).put("additions", 5).put("deletions", 2).put("commits", 1)
        hub.extra = { _, m, p, _ ->
            when {
                p.endsWith("/pulls") -> hub.ok(JSONArray(listOf(pull)))
                p.endsWith("/pulls/2") -> hub.ok(pull)
                p.endsWith("/issues/2") -> hub.ok(issue(2, "Add a thing", true))
                p.endsWith("/merge") -> { pull.put("state", "closed").put("merged_at", now); hub.ok(json()) }
                p.endsWith("/check-runs") -> hub.ok(json("check_runs" to JSONArray(listOf(json("name" to "build", "status" to "completed", "conclusion" to "failure")))))
                p.endsWith("/comments") || p.endsWith("/reviews") -> hub.ok(if (m == "GET") JSONArray() else json())
                else -> null
            }
        }
        start(); tap("nice-app"); row("Pull requests"); tap("Add a thing"); see("1 of 1 checks failed"); shot("22-pull")
        tap("Merge"); see("Merge into main?"); shot("23-merge"); tap("Squash into one"); tap("Delete branch feature/one after"); tap("Merge"); gone("Merge into main?"); see("Merged")
        assertEquals("PUT /repos/me/nice-app/pulls/2/merge {\"merge_method\":\"squash\",\"sha\":\"abc\"}", called("PUT").single())
        assertEquals("DELETE /repos/me/nice-app/git/refs/heads/feature/one", called("DELETE").single())
    }

    @Test fun actionsAndReleases() {
        val run = json("id" to 7, "name" to "Build", "display_title" to "Fix it", "run_number" to 3, "status" to "completed", "conclusion" to "failure", "head_branch" to "main", "created_at" to now)
        val release = json("id" to 9, "name" to "First", "tag_name" to "v1", "published_at" to now, "body_html" to "<p>Notes</p>", "assets" to JSONArray(listOf(json("id" to 1, "name" to "app.apk", "size" to 2048, "download_count" to 3))))
        hub.extra = { _, m, p, _ ->
            when {
                p.endsWith("/actions/runs") -> hub.ok(json("workflow_runs" to JSONArray(listOf(run))))
                p.endsWith("/runs/7") -> hub.ok(run)
                p.endsWith("/runs/7/jobs") -> hub.ok(json("jobs" to JSONArray(listOf(json("id" to 5, "name" to "test", "status" to "completed", "conclusion" to "failure", "steps" to JSONArray(listOf(json("name" to "Checkout", "status" to "completed", "conclusion" to "success"))))))))
                p.endsWith("/runs/7/artifacts") -> hub.ok(json("artifacts" to JSONArray()))
                p.endsWith("/logs") -> hub.ok("2026-12-21T08:00:00.1234567Z \u001B[31mboom")
                p.endsWith("/rerun-failed-jobs") -> hub.ok(json(), 201)
                p.endsWith("/releases") -> hub.ok(if (m == "GET") JSONArray(listOf(release)) else release)
                p.endsWith("/releases/9") -> hub.ok(release)
                else -> null
            }
        }
        start(); tap("nice-app"); row("Actions"); tap("Fix it"); see("Checkout"); shot("24-run"); tap("test"); see("boom"); assertEquals(1, ui.onAllNodesWithText("boom").fetchSemanticsNodes().size)
        app.back(); see("Checkout"); more("Run failed jobs again"); until("rerun") { called("POST").any { it.endsWith("/runs/7/rerun-failed-jobs") } && !app.busy }
        app.back(); app.back(); row("Releases"); see("First"); tap("First"); see("app.apk"); shot("25-release")
    }

    @Test fun movesAFolderInOneCommit() {
        hub.extra = { _, m, p, _ ->
            when {
                p.endsWith("/git/ref/heads/main") -> hub.ok(json("object" to json("sha" to "h1")))
                p.endsWith("/git/commits/h1") -> hub.ok(json("tree" to json("sha" to "t1")))
                p.endsWith("/git/trees/t1") -> hub.ok(json("tree" to JSONArray(listOf(json("path" to "src", "mode" to "040000", "type" to "tree", "sha" to "x"), json("path" to "src/run.sh", "mode" to "100755", "type" to "blob", "sha" to "b1"), json("path" to "srcs", "mode" to "100644", "type" to "blob", "sha" to "b2")))))
                p.endsWith("/git/trees") -> hub.ok(json("sha" to "t2"), 201)
                p.endsWith("/git/commits") -> hub.ok(json("sha" to "h2"), 201)
                p.endsWith("/git/refs/heads/main") && m == "PATCH" -> hub.ok(json())
                else -> null
            }
        }
        start(); tap("nice-app"); row("Files"); tap("src"); see("Main.kt"); more("Rename or move"); field("New path").performTextReplacement("tools"); tap("Move"); gone("New path")
        until("ref moved") { called("PATCH").isNotEmpty() }
        val tree = JSONObject(called("POST").first().substringAfter("trees "))
        assertEquals("t1", tree.getString("base_tree"))
        val changes = tree.getJSONArray("tree").objects()
        assertEquals(listOf("src/run.sh" to null, "tools/run.sh" to "b1"), changes.map { it.getString("path") to it.str("sha") })
        assertTrue(changes.all { it.getString("mode") == "100755" })
        assertEquals("PATCH /repos/me/nice-app/git/refs/heads/main {\"sha\":\"h2\",\"force\":false}", called("PATCH").single())
    }

    @Test fun inboxSearchAndProfile() {
        hub.extra = { _, m, p, b ->
            when {
                p == "/notifications" -> hub.ok(JSONArray(listOf(json("id" to "4", "unread" to true, "updated_at" to now, "repository" to json("full_name" to "me/nice-app"), "subject" to json("title" to "Something new", "type" to "Discussion")))))
                p == "/graphql" && "search(" in b.text("query") -> data("search" to json("nodes" to JSONArray(listOf(json("title" to "Something new too", "number" to 4), json("title" to "Something new", "number" to 5)))))
                p == "/graphql" && b.need("variables").optInt("number") == 5 -> data("repository" to json("discussion" to json("node_id" to "D", "title" to "All about it", "comments" to json())))
                p == "/notifications/threads/4" -> hub.ok(null, 205)
                p == "/search/repositories" -> hub.ok(json("items" to JSONArray(listOf(json("id" to 99, "name" to "kernel", "full_name" to "other/kernel", "owner" to json("login" to "other"), "private" to false, "permissions" to json("admin" to false))))))
                p == "/repos/other/kernel" -> hub.ok(json("id" to 99, "name" to "kernel", "full_name" to "other/kernel", "default_branch" to "main", "permissions" to json("admin" to false)))
                p == "/user/starred/other/kernel" -> hub.ok(null, if (m == "GET") 404 else 204)
                else -> null
            }
        }
        start(); see("nice-app"); tap("Inbox"); see("Something new"); shot("26-inbox"); tap("Something new"); see("All about it"); until("read") { called("PATCH /notifications/threads/4").size == 1 }; app.back()
        tap("Search"); ui.onNode(hasSetTextAction()).performTextInput("kernel"); ui.onNode(hasSetTextAction()).performImeAction(); see("other/kernel"); shot("27-search"); tap("other/kernel"); see("Releases")
        assertEquals("other people's repos have no delete", 0, ui.onAllNodesWithText("Delete repo").fetchSemanticsNodes().size)
        ui.waitUntilAtLeastOneExists(hasContentDescription("Star"), 5_000); ui.onNodeWithContentDescription("Star").performClick(); until("starred") { called("PUT /user/starred/other/kernel").size == 1 }
        app.back(); tap("Repos"); see("nice-app"); assertEquals("only looked at, so not the person's own", 0, ui.onAllNodesWithText("other/kernel").fetchSemanticsNodes().size)
        tap("You"); see("Starred repos"); shot("28-you")
    }

    private fun data(vararg parts: Pair<String, Any?>) = hub.ok(json("data" to json(*parts)))

    @Test fun profilesShowWhoTheyFollowAndWhatTheyStarred() {
        fun person(name: String) = json("login" to name, "type" to "User")
        hub.extra = { r, m, p, _ ->
            when {
                p == "/users/ann" -> hub.ok(person("ann").put("followers", 1200).put("following", 2).put("bio", "Hello"))
                p == "/users/ann/repos" -> hub.ok(JSONArray())
                p == "/user/following/ann" -> hub.ok(null, if (m == "GET") 404 else 204)
                p == "/users/ann/following" -> hub.ok(JSONArray(listOf(person("bob"), person("cleo"))))
                p == "/users/ann/followers" -> hub.ok(JSONArray(listOf(person("dan"))))
                p == "/users/ann/starred" -> hub.ok(JSONArray(listOf(json("id" to 5, "name" to "kernel", "full_name" to "other/kernel", "owner" to json("login" to "other"), "stargazers_count" to if (r.url.queryParameter("sort") == "created") 48_000 else 7))))
                p == "/graphql" -> data("user" to json(
                    "starredRepositories" to json("totalCount" to 31),
                    "contributionsCollection" to json("contributionYears" to JSONArray(listOf(2026, 2025)), "totalPullRequestContributions" to 9, "commitContributionsByRepository" to JSONArray((1..7).map { json("repository" to json("full_name" to "ann/repo-$it", "owner" to json("login" to "ann")), "contributions" to json("totalCount" to it * 10)) }), "contributionCalendar" to json("totalContributions" to 812, "weeks" to JSONArray((0..52).map { w -> json("contributionDays" to JSONArray((0..6).map { json("weekday" to it, "contributionLevel" to listOf("NONE", "FIRST_QUARTILE", "THIRD_QUARTILE", "FOURTH_QUARTILE")[(w * it) % 4]) })) }))),
                    "pinnedItems" to json("nodes" to JSONArray(listOf(json("id" to 6, "name" to "pinned-one", "full_name" to "ann/pinned-one", "owner" to json("login" to "ann"))))),
                ))
                else -> null
            }
        }
        start(); see("nice-app"); ui.runOnUiThread { app.open(UserView("ann")) }
        see("1.2k"); see("812 contributions"); see("31"); see("70 commits"); see("Show 2 more repos"); shot("33-profile")
        tap("Last year ▾"); see("Last 6 months"); tap("2025"); see("2025 ▾"); until("asked for the year") { hub.calls.any { "2025-01-01T00:00:00Z" in it } }
        tap("Following"); see("bob"); see("cleo"); shot("34-following"); app.back(); see("812 contributions")
        tap("Followers"); see("dan"); app.back(); see("812 contributions")
        tap("Stars"); see("48k"); shot("35-stars"); tap("Recently active"); see("★ 7")
        app.back(); see("812 contributions"); tap("Follow"); until("followed") { called("PUT /user/following/ann").size == 1 }
    }

    @Test fun discussionsCanBeReadAnsweredAndVotedOn() {
        fun post(id: String, number: Int, text: String) = json(
            "node_id" to id, "id" to number, "user" to json("login" to "ann"), "body" to text, "body_html" to "<p>$text</p>", "created_at" to now, "upvoteCount" to 3, "viewerCanUpvote" to true,
            "reactionGroups" to JSONArray(listOf(json("content" to "HEART", "viewerHasReacted" to true, "reactors" to json("totalCount" to 2)))),
        )
        val sent = mutableListOf<JSONObject>()
        val row = json("number" to 3, "title" to "How do I start?", "isAnswered" to true, "category" to json("name" to "Q&A"), "user" to json("login" to "ann"), "comments" to json("totalCount" to 1))
        val comment = post("C1", 11, "Like this").put("isAnswer", true).put("replies", json("totalCount" to 1, "nodes" to JSONArray(listOf(post("C2", 12, "Thanks")))))
        val topic = post("D1", 10, "Question").put("title", "How do I start?").put("isAnswered", true).put("category", json("name" to "Q&A"))
            .put("comments", json("totalCount" to 1, "pageInfo" to json("hasNextPage" to false), "nodes" to JSONArray(listOf(comment))))
        hub.extra = { _, _, p, b ->
            if (p != "/graphql") null else {
                val query = b.text("query")
                when {
                    query.startsWith("mutation") -> { sent += b; data() }
                    "discussionCategories" in query -> data("repository" to json("id" to "R", "discussionCategories" to json("nodes" to JSONArray(listOf("General", "Q&A").map { json("id" to "id-$it", "name" to it) }))))
                    "discussions(" in query -> data("repository" to json("discussions" to json("nodes" to JSONArray(listOf(row)))))
                    else -> data("repository" to json("discussion" to topic))
                }
            }
        }
        start(); tap("nice-app"); row("Discussions"); see("How do I start?"); see("Answered"); see("General"); shot("36-discussions")
        tap("How do I start?"); see("Write a comment"); shot("37-discussion")
        ui.onNode(hasSetTextAction()).performTextInput("Good answer"); ui.onNodeWithContentDescription("Send").performClick(); until("sent") { sent.isNotEmpty() && !app.busy }
        val values = sent.single().getJSONObject("variables")
        assertEquals(listOf("D1", "Good answer", null), listOf(values.str("discussion"), values.str("body"), values.str("reply")))
    }

    private fun reviewing(name: String, more: () -> Unit) {
        val patch = "@@ -10,6 +10,7 @@ impl Panel {\n     fn draw(&self) {\n-        let radius = 8;\n+        let radius = self.style.radius;\n+        // corners follow the theme\n         self.surface.clip(radius);\n         \"done\"\n     }"
        val note = json("id" to "N1", "databaseId" to 77, "body" to "Could this be `None`?\n\n```suggestion\n        let radius = self.style.radius.unwrap_or(8);\n```", "created_at" to now, "state" to "COMMENTED", "user" to json("login" to "ann"))
        val thread = json("id" to "T1", "path" to "src/panel.rs", "line" to 11, "diffSide" to "RIGHT", "viewerCanReply" to true, "viewerCanResolve" to true, "comments" to json("nodes" to JSONArray(listOf(note))))
        hub.extra = { _, _, p, b ->
            when {
                p.endsWith("/pulls/2/files") -> hub.ok(JSONArray(listOf(json("filename" to "src/panel.rs", "status" to "modified", "additions" to 2, "deletions" to 1, "changes" to 3, "patch" to patch), json("filename" to "README.md", "status" to "added", "additions" to 1, "deletions" to 0, "changes" to 1, "patch" to "@@ -0,0 +1 @@\n+# Hello"))))
                p == "/graphql" && b.text("query").startsWith("mutation") -> { sent += b; data() }
                p == "/graphql" -> data("repository" to json("pullRequest" to json("id" to "P", "files" to json("nodes" to JSONArray()), "reviewThreads" to json("nodes" to JSONArray(listOf(thread))))))
                else -> null
            }
        }
        start(); see("nice-app"); ui.runOnUiThread { app.open(PullFiles("me/nice-app", 2)) }
        see("let radius = self.style.radius;"); see("Suggested change"); see("0 viewed"); shot(name); more()
    }
    private val sent = java.util.concurrent.CopyOnWriteArrayList<JSONObject>()
    private fun values(i: Int) = sent[i].getJSONObject("variables")

    @Test fun reviewsFileByFileWithCommentsOnLines() = reviewing("60-review") {
        ui.onNodeWithText("        // corners follow the theme").performClick(); see("Line 12"); ui.onNodeWithText("        self.surface.clip(radius);").performClick(); see("Lines 12–13"); shot("61-review-comment")
        ui.onNode(hasSetTextAction()).performTextInput("Nice"); tap("Add to review"); until("note") { sent.isNotEmpty() && !app.busy }
        assertEquals(listOf("src/panel.rs", "13", "RIGHT", "12", "Nice"), listOf("path", "line", "side", "startLine", "body").map { values(0).get(it).toString() })
        tap("Viewed, next"); see("Hello"); until("viewed") { sent.size == 2 }; assertEquals("src/panel.rs", values(1).getString("path")); see("1 viewed"); shot("62-review-next")
        ui.onNodeWithContentDescription("All files").performClick(); see("Here"); shot("63-review-files")
    }

    @Test @Config(qualifiers = "+night") fun reviewInTheDark() = reviewing("64-review-dark") { tap("Resolve"); until("resolved") { sent.isNotEmpty() }; assertEquals("T1", values(0).getString("id")) }

    @Test fun patchesAreReadWithTheirNumbers() {
        val lines = readPatch("@@ -5,3 +5,3 @@ fun x\n a\n-old name\n+new name\n b\n\\ No newline at end of file")
        assertEquals(listOf("@0", " 5", "-6", "+6", " 7"), lines.map { "${it.kind}${it.number}" })
        assertEquals("old" to "new", lines[2].let { it.text.substring(it.changed!!) } to lines[3].let { it.text.substring(it.changed!!) })
    }

    @Test fun reposArePinnedByHoldingAndDragging() {
        fun drag(name: String, down: Float) { ui.onNodeWithText(name).performTouchInput { down(center); advanceEventTime(900); repeat(12) { moveBy(androidx.compose.ui.geometry.Offset(0f, down / 12)) }; up() }; ui.waitForIdle() }
        fun y(name: String) = ui.onNodeWithText(name).fetchSemanticsNode().positionInRoot.y
        start(); see("Hold a repo"); shot("65-unpinned"); drag("old-homework", y("Pinned") - y("old-homework")); assertEquals(listOf("me/old-homework"), app.pins.names.toList())
        assertEquals("holding does not open it", Home, app.stack.last().screen)
        drag("dotfiles", y("Pinned") - y("dotfiles")); assertEquals(listOf("me/dotfiles", "me/old-homework"), app.pins.names.toList()); shot("66-pinned")
        drag("dotfiles", y("old-homework") - y("dotfiles") + 60f); assertEquals(listOf("me/old-homework", "me/dotfiles"), app.pins.names.toList())
        drag("old-homework", y("All repos") - y("old-homework") + 300f); assertEquals(listOf("me/dotfiles"), app.pins.names.toList())
        tap("nice-app"); ui.waitUntilAtLeastOneExists(hasContentDescription("Pin"), 5_000); ui.onNodeWithContentDescription("Pin").performClick(); see("Pinned to your"); assertEquals(listOf("me/dotfiles", "me/nice-app"), app.pins.names.toList()); shot("67-pin-button")
    }

    private fun languages() = json("totalSize" to 100_000, "edges" to JSONArray(listOf(Triple("Rust", 97_000, "#dea584"), Triple("WGSL", 1_500, "#1a5e9a"), Triple("C", 800, "#555555"), Triple("Nix", 700, "#7e7eff")).map { (name, size, color) -> json("size" to size, "node" to json("name" to name, "color" to color)) }))

    private fun showLanguages(name: String) {
        hub.extra = { _, _, p, _ -> if (p == "/graphql") data("repository" to json("languages" to languages())) else null }
        start(); tap("old-homework"); see("97.0%"); see("WGSL"); see("0.7%"); shot(name)
    }

    @Test fun languagesAreABar() = showLanguages("38-languages")
    @Test @Config(qualifiers = "+night") fun languagesAreABarInTheDark() = showLanguages("39-languages-dark")

    @Test fun languageColorsMoveTowardTheThemeButStayApart() {
        val rust = blend(0xFFDEA584.toInt(), 0xFFA8C7FA.toInt(), true)
        val nix = blend(0xFF7E7EFF.toInt(), 0xFFA8C7FA.toInt(), true)
        assertTrue(rust != nix && android.graphics.Color.red(rust) > android.graphics.Color.blue(rust) && android.graphics.Color.blue(nix) > android.graphics.Color.red(nix))
        assertEquals(7, shares(json("totalSize" to 100, "edges" to JSONArray((1..10).map { json("size" to 10, "node" to json("name" to "L$it")) }))).size)
    }

    @Test fun postsHaveTheirReactionsAndTools() {
        val post = json("node_id" to "a/b", "user" to json("login" to "ann"), "body_html" to "<p>Hi</p>", "reactions" to json("+1" to 2, "eyes" to 0))
        val html = postHtml(post, "x-1", "x-1", tools = listOf(Tool("reply", "Reply")))
        assertTrue(html, "class='post here'" in html && "👍 2" in html && "👀" !in html && "app://reply/a%2Fb" in html)
        assertFalse("reviews can't have any", "class=foot" in postHtml(json("node_id" to "r"), "", ""))
    }

    /** Read notifications, several pages of them, of every kind and with the gaps that real ones have. */
    private fun notes(page: Int) = JSONArray((1..if (page < 3) 30 else 5).map { i ->
        val kind = listOf("Issue", "PullRequest", "CheckSuite", "Release", "Discussion", "Commit", "RepositoryInvitation")[i % 7]
        json(
            "id" to "$page$i", "unread" to false, "reason" to "ci_activity", "updated_at" to now, "last_read_at" to null, "repository" to json("full_name" to "me/nice-app"),
            "subject" to json("title" to "Note $page-$i", "url" to if (i % 2 == 0) null else "https://api.github.com/repos/me/nice-app/issues/$i", "latest_comment_url" to null, "type" to kind),
        )
    })

    @Test fun inboxAll() {
        hub.extra = { r, _, p, _ -> if (p == "/notifications") hub.ok(if (r.url.queryParameter("all") == "true") notes(r.url.queryParameter("page")!!.toInt()) else JSONArray()) else null }
        start(); see("nice-app"); tap("Inbox"); see("Nothing new"); tap("All"); see("Note 1-1"); shot("31-inbox-all")
        ui.onNode(hasScrollToIndexAction()).performScrollToIndex(25); see("Note 1-2"); ui.onNode(hasScrollToIndexAction()).performScrollToIndex(31); until("page 2") { called("GET /notifications").size >= 3 }
        ui.onNode(hasScrollToIndexAction()).performScrollToIndex(0); tap("Unread"); see("Nothing new"); tap("All"); see("Note 1-1")
    }

    private val everyScreen = listOf(
        Repo("me/nice-app"), Branches("me/nice-app"), Commits("me/nice-app", "main"), Folder("me/nice-app", "main", ""), FileView("me/nice-app", "main", "a.txt"), FileView("me/nice-app", "main", "a.md"),
        CommitView("me/nice-app", "abc"), IssueList("me/nice-app", false), IssueList("me/nice-app", true), IssueView("me/nice-app", 1, false), IssueView("me/nice-app", 1, true), PullFiles("me/nice-app", 1),
        ReleaseList("me/nice-app"), ReleaseView("me/nice-app", 1), RunList("me/nice-app"), RunView("me/nice-app", 1), JobLog("me/nice-app", 1, "job"), People("me/nice-app"), UserView("someone"),
        RepoPages("Starred", "/user/starred"), Gists, GistView("1"), followers("someone"), Stars("someone"), UserGists("someone"), RepoOptions("me/nice-app"), Tags("me/nice-app"), MyIssues(false), MyIssues(true),
        MyCommits, MyDiscussions, DiscussionList("me/nice-app"), DiscussionView("me/nice-app", 1),
    )

    private fun walk(what: String, answer: (String) -> Any) {
        start(); see("nice-app")
        hub.extra = { _, _, p, _ -> if (p == "/user/repos") null else hub.ok(answer(p)) }
        for (screen in everyScreen) {
            app.open(screen); ui.waitForIdle()
            until("$what $screen") { app.stack.last().kept.values.all { (it as? Load<*>)?.loading != true && (it as? Pages)?.loading != true } }
            for (chip in listOf("Closed", "Open")) if (ui.onAllNodesWithText(chip).fetchSemanticsNodes().size == 1) tap(chip)
            ui.waitForIdle(); app.home(); ui.waitForIdle()
        }
        for (tab in listOf("Inbox", "You", "Search")) { tap(tab); ui.waitForIdle() }
        ui.onNode(hasSetTextAction()).performTextInput("x"); ui.onNode(hasSetTextAction()).performImeAction(); ui.waitForIdle()
        for (chip in listOf("Code", "Issues", "Pull requests", "Discussions", "People")) { tap(chip); ui.waitForIdle(); Thread.sleep(50); ui.waitForIdle() }
        tap("Inbox"); tap("All"); ui.waitForIdle(); Thread.sleep(50); ui.waitForIdle()
    }

    private val lists = Regex(".*/(branches|commits|issues|pulls|comments|reviews|files|releases|collaborators|invitations|repos|starred|followers|tags|gists|notifications|labels|contents/?)$")
    private fun shape(p: String, item: JSONObject): Any = when {
        lists.matches(p) || p == "/user/starred" -> JSONArray(listOf(item))
        else -> JSONObject(item.toString()).apply { for (k in listOf("items", "workflow_runs", "jobs", "artifacts", "check_runs", "files", "assets", "labels", "steps")) if (k != "files" || !p.startsWith("/gists")) put(k, JSONArray(listOf(item))) }
    }

    @Test fun answersWithMissingFieldsDoNotCloseTheApp() = walk("missing") { shape(it, JSONObject()) }

    @Test fun answersWithNullsDoNotCloseTheApp() = walk("null") { p ->
        shape(p, JSONObject().apply {
            for (k in listOf("title", "name", "full_name", "user", "owner", "commit", "author", "head", "base", "subject", "repository", "body", "number", "id", "tag_name", "labels", "assignees", "assets", "steps", "url", "updated_at", "login", "path", "sha", "type", "files", "display_title", "content", "encoding", "permissions", "topics")) put(k, JSONObject.NULL)
        })
    }

    @Test fun answersOfTheWrongKindShowAnErrorInstead() = walk("wrong") { if (it.hashCode() % 2 == 0) "<html>oops</html>" else "42" }

    @Test fun showsWhatBrokeAfterACrash() {
        val log = CrashLog(ui.activity)
        ui.activity.getSharedPreferences("crash", 0).edit().putString("text", "java.lang.Example").commit()
        app = AppState(store, hub.url, WebSession(MemoryStore(null))); ui.setContent { Root(app, log) }; see("java.lang.Example"); shot("32-crash"); tap("Back to the app"); see("nice-app"); assertNull(log.last())
    }
}
