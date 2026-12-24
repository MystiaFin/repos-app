package dev.repos.client

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.json.JSONObject
import java.time.LocalDate
import java.time.ZoneId

// the start and end of one day on this phone's clock, or nothing for commits of any time
private fun rangeOf(day: String): String {
    if (day.isEmpty()) return ""

    val start = LocalDate.parse(day).atStartOfDay(ZoneId.systemDefault())
    val end = start.plusDays(1).minusSeconds(1)

    return "&since=${start.toInstant()}&until=${end.toInstant()}"
}

@Composable
fun CommitList(screen: Commits) {
    val app = LocalApp.current
    val pages = keep("pages") {
        Pages(app) { page ->
            try {
                app.api!!.get("${path("/repos/", screen.repo)}/commits?${if (screen.ref.isEmpty()) "" else "sha=${q(screen.ref)}&"}path=${q(screen.path)}${if (screen.author.isEmpty()) "" else "&author=${q(screen.author)}"}${rangeOf(screen.day)}&per_page=${Pages.SIZE}&page=$page").arr.objects()
            } catch (e: ApiError) {
                if (e.code == 409) emptyList() else throw e // 409: the repo has no commits yet
            }
        }
    }
    Page("Commits", listOf(screen.author, if (screen.ref.isEmpty()) screen.repo else screen.ref, screen.path).filter { it.isNotEmpty() }.joinToString(" · ")) { padding ->
        PagedList(pages, "No commits yet.", Modifier.padding(padding)) { commit, pos -> CommitRow(screen.repo, commit, pos) }
    }
}

/** A commit is only linked to an account when its email belongs to one. Otherwise there is just a name. */
private fun author(commit: JSONObject): Face = commit.at("author")?.takeIf { it.has("login") }?.let(::Face) ?: Face(commit.need("commit").at("author")?.str("name") ?: "Unknown", null)

@Composable
fun CommitRow(repo: String, commit: JSONObject, pos: Pos) {
    val app = LocalApp.current
    val info = commit.need("commit")
    val author = author(commit)
    Item(info.text("message").lineSequence().first(), listOfNotNull(author.name, ago(info.at("committer")?.str("date"))).joinToString(" · "), pos = pos, face = author) {
        app.open(CommitView(repo, commit.text("sha")))
    }
}

@Composable
fun CommitScreen(screen: CommitView) {
    val app = LocalApp.current
    val load = keep("load") { Load(app) { app.api!!.get("${path("/repos/", screen.repo)}/commits/${screen.sha}").obj } }
    val colors = keep("colors") { DiffColors(app, screen.repo) }
    Page("Commit ${screen.sha.take(7)}", screen.repo, flat = true) { padding ->
        Loaded(load, Modifier.padding(padding)) { commit ->
            val info = commit.need("commit")
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 48.dp)) {
                item {
                    SelectionContainer {
                        Column(Modifier.padding(20.dp, 4.dp, 20.dp, 12.dp), Arrangement.spacedBy(6.dp)) {
                            Text(info.text("message"), style = MaterialTheme.typography.titleMedium)
                        }
                    }
                    Group(null, { pos ->
                        val face = author(commit)
                        Item(face.name, ago(info.at("author")?.str("date")), pos = pos, face = face, onClick = if (commit.at("author")?.has("login") != true) null else ({ app.open(UserView(face.name)) }))
                    })
                    Box(Modifier.height(16.dp))
                }
                diff(commit.list("files"), colors)
            }
        }
    }
}

/** The changed files of a commit or a pull request, line by line. */
fun LazyListScope.diff(files: List<JSONObject>, colors: DiffColors) {
    item { Small("${files.size} changed ${if (files.size == 1) "file" else "files"}", Modifier.padding(20.dp, 4.dp)) }
    files.forEach { file ->
        val lines = readPatch(file.text("patch"))
        item {
            // only the files that come into view are asked for
            LaunchedEffect(file) { colors.load(file, lines) }
            Column(Modifier.fillMaxWidth().padding(top = 12.dp).background(MaterialTheme.colorScheme.surfaceContainerHighest).padding(20.dp, 10.dp)) {
                Text(file.text("filename"), fontWeight = FontWeight.Medium, style = MaterialTheme.typography.bodyMedium)
                Small(listOfNotNull(file.str("status"), file.str("previous_filename")?.let { "from $it" }, "+${file.optInt("additions")} −${file.optInt("deletions")}").joinToString(" · "))
            }
        }
        val patch = file.str("patch")
        if (patch == null) item { Small("No text changes to show.", Modifier.padding(20.dp, 10.dp)) }
        else items(lines) { line -> DiffRow(line, file.text("filename"), colors.of(file.text("filename"), line)) }
    }
}
