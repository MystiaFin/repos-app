package dev.repos.client

import androidx.activity.ComponentActivity
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureScreenRoboImage
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.Base64

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-night-420dpi")
class DaysAndReadmesTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()
    @get:Rule val folder = TemporaryFolder()

    private val hub = FakeGitHub()

    private fun start(readmes: Readmes = Readmes(null)): AppState {
        val app = AppState(MemoryStore(TOKEN), hub.url, WebSession(MemoryStore(null)), readmes = readmes)

        ui.setContent { Root(app) }

        return app
    }

    private fun see(text: String) = ui.waitUntilAtLeastOneExists(hasText(text, substring = true), 10_000)

    @Test fun tappingADayShowsWhatWasDoneOnIt() {
        val owner = json("login" to "ann")
        val repo = json("full_name" to "ann/panel", "owner" to owner)

        val year = json(
            "contributionYears" to JSONArray(),
            "commitContributionsByRepository" to JSONArray(),
            "contributionCalendar" to json(
                "totalContributions" to 4,
                "weeks" to JSONArray(listOf(json("contributionDays" to JSONArray(listOf(
                    json("date" to "2026-12-20", "weekday" to 0, "contributionCount" to 0, "contributionLevel" to "NONE"),
                    json("date" to "2026-12-21", "weekday" to 1, "contributionCount" to 4, "contributionLevel" to "FOURTH_QUARTILE")
                )))))
            )
        )

        val pull = json("number" to 7, "title" to "Round corners", "repository" to json("full_name" to "ann/panel"))

        val day = json(
            "restrictedContributionsCount" to 0,
            "commitContributionsByRepository" to JSONArray(listOf(json("repository" to repo, "contributions" to json("totalCount" to 3)))),
            "pullRequestContributions" to json("nodes" to JSONArray(listOf(json("pullRequest" to pull))))
        )

        hub.extra = { _, _, path, body ->
            when {
                path == "/users/ann" -> hub.ok(json("login" to "ann", "type" to "User"))
                path == "/users/ann/repos" -> hub.ok(JSONArray())
                path != "/graphql" -> null
                "restrictedContributionsCount" in body.text("query") -> hub.ok(json("data" to json("user" to json("contributionsCollection" to day))))
                else -> hub.ok(json("data" to json("user" to json("contributionsCollection" to year))))
            }
        }

        val app = start()

        ui.runOnUiThread { app.open(UserView("ann")) }
        see("4 contributions")

        // the second square from the top
        ui.onNodeWithContentDescription("Contributions by day").performScrollTo()
            .performTouchInput { click(Offset(5.dp.toPx(), 18.dp.toPx())) }

        see("3 commits")
        see("Round corners")
        captureScreenRoboImage("/tmp/shots/70-day.png")

        ui.onNodeWithText("ann/panel").performScrollTo().performClick()
        ui.waitUntil(10_000) { (app.stack.last().screen as? Commits)?.day == "2026-12-21" }
    }

    @Test fun theLastReadmeIsThereBeforeGitHubAnswers() {
        val readmes = Readmes(folder.root)

        readmes.save("me/panel", "<h1>Kept</h1>")

        assertEquals("<h1>Kept</h1>", Readmes(folder.root).load("me/panel"))
        assertNull(readmes.load("me/other"))

        readmes.clear()

        assertNull(readmes.load("me/panel"))
    }

    @Test fun thePencilOpensTheReadmeInTheEditor() {
        hub.add("panel")
        hub.extra = { request, _, path, _ ->
            val wantsHtml = "html" in request.headers["Accept"].orEmpty()
            val content = Base64.getEncoder().encodeToString("# Panel".encodeToByteArray())

            when {
                path != "/repos/me/panel/readme" -> null
                wantsHtml -> hub.ok("<h1>Panel</h1>")
                else -> hub.ok(json("path" to "README.md", "sha" to "abc", "content" to content))
            }
        }

        val app = start()

        see("panel")
        ui.runOnUiThread { app.open(Repo("me/panel")) }
        ui.waitUntilAtLeastOneExists(hasContentDescription("Edit README"), 10_000)

        ui.waitForIdle()

        // the page still grows while its parts arrive, so a tap on a place could miss
        ui.onNodeWithContentDescription("Edit README").performSemanticsAction(SemanticsActions.OnClick)

        ui.waitUntil(10_000) {
            // answers of the fake GitHub only arrive while the app gets time to run
            ui.waitForIdle()

            app.stack.last().screen is Editor
        }

        assertEquals(Editor("me/panel", "main", "README.md", "abc", "# Panel"), app.stack.last().screen)
    }

    @Test fun theOldFileIsMadeFromTheNewOneAndThePatch() {
        val patch = readPatch("@@ -2,3 +2,3 @@\n b\n-old\n+new\n d\n@@ -6,2 +6,3 @@\n f\n+more\n g")
        val new = listOf("a", "b", "new", "d", "e", "f", "more", "g", "h")

        assertEquals(listOf("a", "b", "old", "d", "e", "f", "g", "h"), undoChange(new, patch))
    }

    @Test fun guessedColorsFollowACommentOverSeveralLines() {
        val lines = guessColors("a /* one\ntwo\n*/ call(1)", "x.dart")

        assertEquals(CodeKind.COMMENT, lines[0].single().kind)
        assertEquals(CodeKind.COMMENT, lines[1].single().kind)
        assertTrue(lines[2].map { it.kind } == listOf(CodeKind.COMMENT, CodeKind.FUNCTION, CodeKind.VALUE))
    }
}
