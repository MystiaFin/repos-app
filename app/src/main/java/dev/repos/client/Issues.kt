package dev.repos.client

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.json.JSONArray
import org.json.JSONObject

private fun state(issue: JSONObject) = when {
    issue.str("merged_at") != null || issue.at("pull_request")?.str("merged_at") != null -> "Merged"
    issue.str("state") == "closed" -> "Closed"
    issue.optBoolean("draft") -> "Draft"
    else -> "Open"
}

@Composable
private fun StateBadge(issue: JSONObject) = state(issue).let {
    Badge(it, when (it) { "Open" -> MaterialTheme.colorScheme.primary; "Merged" -> MaterialTheme.colorScheme.tertiary; "Closed" -> MaterialTheme.colorScheme.error; else -> MaterialTheme.colorScheme.secondary })
}

@Composable
fun IssueRow(repo: String, issue: JSONObject, pos: Pos, showRepo: Boolean = false) {
    val app = LocalApp.current
    val number = issue.optInt("number")
    val pull = issue.has("pull_request") || issue.has("head")
    val labels = issue.list("labels").map { it.text("name") }
    Item(
        issue.text("title"),
        listOfNotNull((if (showRepo) repo else "") + "#$number", issue.at("user")?.str("login"), ago(issue.str("updated_at"))).joinToString(" · ") + if (labels.isEmpty()) "" else "\n" + labels.joinToString(),
        // Only a list that mixes both kinds has to say which one a row is.
        if (!showRepo) null else if (pull) PullIcon else DotIcon, pos, badge = { StateBadge(issue) }, face = Face(issue.at("user")),
    ) { app.open(IssueView(repo, number, pull)) }
}

@Composable
fun IssueListScreen(screen: IssueList) {
    val app = LocalApp.current
    val address = path("/repos/", screen.repo)
    var filter by keep("filter") { mutableStateOf("Open") }
    val pages = keep("pages$filter") {
        val state = filter.lowercase()
        Pages(app, { screen.pulls || !it.has("pull_request") }) {
            app.api!!.get("$address/${if (screen.pulls) "pulls" else "issues"}?state=$state&per_page=${Pages.SIZE}&page=$it").arr.objects()
        }
    }
    Page(if (screen.pulls) "Pull requests" else "Issues", screen.repo, fab = {
        ExtendedFloatingActionButton({ if (screen.pulls) newPull(app, screen.repo) else newIssue(app, screen.repo) }) {
            Icon(Icons.Rounded.Add, null)
            Text(if (screen.pulls) "New pull request" else "New issue", Modifier.padding(start = 12.dp))
        }
    }) { padding ->
        PagedList(pages, "Nothing here.", Modifier.padding(padding), { Chips(listOf("Open", "Closed"), filter) { filter = it } }) { issue, pos -> IssueRow(screen.repo, issue, pos) }
    }
}

/** Issues or pull requests in any repo that have to do with the person. */
@Composable
fun MyIssuesScreen(screen: MyIssues) {
    val app = LocalApp.current
    val kinds = listOfNotNull("Created" to "author", "Assigned" to "assignee", "Mentioned" to "mentions", if (screen.pulls) "To review" to "review-requested" else null)
    var kind by keep("kind") { mutableStateOf("Created") }
    var state by keep("state") { mutableStateOf("Open") }
    val pages = keep("pages$kind$state") {
        val words = "is:${if (screen.pulls) "pr" else "issue"} is:${state.lowercase()} archived:false ${kinds.first { it.first == kind }.second}:${app.me}"
        Pages(app) { app.api!!.get("/search/issues?q=${q(words)}&sort=updated&per_page=${Pages.SIZE}&page=$it").obj.list("items") }
    }
    Page(if (screen.pulls) "Pull requests" else "Issues", "Yours") { padding ->
        PagedList(pages, "Nothing here.", Modifier.padding(padding), {
            Column {
                Chips(kinds.map { it.first }, kind) { kind = it }
                Chips(listOf("Open", "Closed"), state) { state = it }
            }
        }) { issue, pos -> IssueRow(issue.text("repository_url").substringAfter("/repos/"), issue, pos, true) }
    }
}

private fun newIssue(app: AppState, repo: String) {
    app.form = Form("New issue", fields = listOf(TextInput("Title", required = true), TextInput("Text", lines = 5)), ok = "Create") { a ->
        val made = app.api!!.post(path("/repos/", repo) + "/issues", json("title" to a.text(0), "body" to a.text(1))).obj
        app.stack.last().reload()
        app.open(IssueView(repo, made.optInt("number"), false))
    }
}

private fun newPull(app: AppState, repo: String) = app.act {
    val address = path("/repos/", repo)
    val info = app.repos[repo] ?: app.api!!.get(address).obj.also { app.remember(it) }
    val main = info.text("default_branch")
    val names = app.api!!.all("$address/branches").map { it.text("name") }
    if (names.size < 2) throw ApiError(0, "Make a second branch first. A pull request needs two.")
    app.form = Form(
        "New pull request",
        fields = listOf(TextInput("Title", required = true), TextInput("Text", lines = 4), Choice("Take changes from", names.first { it != main }, names), Choice("Put them into", main, names), Check("Draft", false)),
        ok = "Create",
    ) { a ->
        val made = app.api!!.post("$address/pulls", json("title" to a.text(0), "body" to a.text(1), "head" to a.text(2), "base" to a.text(3), "draft" to a.checked(4))).obj
        app.stack.last().reload()
        app.open(IssueView(repo, made.optInt("number"), true))
    }
}

private class Talk(val issue: JSONObject, val pull: JSONObject?, val posts: List<JSONObject>, val checks: List<JSONObject>)

@Composable
fun IssueScreen(screen: IssueView) {
    val app = LocalApp.current
    val repo = path("/repos/", screen.repo)
    val address = "$repo/issues/${screen.number}"
    val load = keep("load") {
        Load(app) {
            val api = app.api!!
            val issue = api.get(address, Api.FULL).obj
            // GitHub also uses /issues/ addresses for pull requests.
            val pull = if (issue.at("pull_request") != null) api.get("$repo/pulls/${screen.number}").obj else null
            val posts = pages(api, "$address/comments").toMutableList()
            if (pull != null) {
                posts += pages(api, "$repo/pulls/${screen.number}/reviews").filter { it.str("body_html") != null || it.str("state") in setOf("APPROVED", "CHANGES_REQUESTED") }
                    .onEach { it.put("created_at", it.str("submitted_at")).put("review", true) }
                posts += pages(api, "$repo/pulls/${screen.number}/comments").onEach { it.put("line_note", true) }
            }
            val checks = if (pull == null) emptyList() else runCatching {
                api.get("$repo/commits/${pull.need("head").text("sha")}/check-runs?per_page=100").obj.list("check_runs")
            }.getOrDefault(emptyList())
            Talk(issue, pull, posts.sortedBy { it.str("created_at") }, checks)
        }
    }
    val draft = keep("draft") { TextFieldState() }
    val talk = load.value
    fun change(vararg values: Pair<String, Any?>) = app.act { app.api!!.patch(address, json(*values)); load.reload() }

    Page("#${screen.number}", screen.repo, flat = true, actions = {
        if (talk != null) Menu(
            if (talk.issue.str("state") == "closed") "Reopen" to { change("state" to "open") } else "Close" to { change("state" to "closed") },
            "Edit" to {
                app.form = Form("Edit", fields = listOf(TextInput("Title", talk.issue.text("title"), required = true), TextInput("Text", talk.issue.str("body").orEmpty(), 6))) { a ->
                    app.api!!.patch(address, json("title" to a.text(0), "body" to a.text(1)))
                    load.reload()
                }
            },
            "Labels" to {
                app.act {
                    val all = app.api!!.all("$repo/labels").map { it.text("name") }
                    val on = talk.issue.list("labels").map { it.text("name") }
                    app.form = Form("Labels", fields = all.map { Check(it, it in on) }) { a ->
                        app.api!!.put("$address/labels", json("labels" to JSONArray(all.filterIndexed { i, _ -> a.checked(i) })))
                        load.reload()
                    }
                }
            },
            "Assignees" to {
                app.act {
                    val people = app.api!!.all("$repo/assignees")
                    val all = people.map { it.text("login") }
                    val on = talk.issue.list("assignees").map { it.text("login") }
                    app.form = Form("Assignees", fields = people.map { Check(it.text("login"), it.text("login") in on, Face(it)) }) { a ->
                        app.api!!.patch(address, json("assignees" to JSONArray(all.filterIndexed { i, _ -> a.checked(i) })))
                        load.reload()
                    }
                }
            },
            if (talk.issue.optBoolean("locked")) "Unlock" to { app.act { app.api!!.delete("$address/lock"); load.reload() } }
            else "Lock" to { app.act { app.api!!.put("$address/lock"); load.reload() } },
        )
    }, bottom = {
        if (talk != null && !talk.issue.optBoolean("locked")) CommentBar(draft) { text ->
            app.api!!.post("$address/comments", json("body" to text))
            load.reload()
        }
    }) { padding ->
        Loaded(load, Modifier.padding(padding)) { now ->
            val scroll = rememberScrollState()
            Column(Modifier.fillMaxSize().verticalScroll(scroll)) {
                Column(Modifier.padding(20.dp, 4.dp, 20.dp, 12.dp), Arrangement.spacedBy(8.dp)) {
                    Text(now.issue.text("title"), style = MaterialTheme.typography.headlineSmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        StateBadge(now.pull ?: now.issue)
                        now.issue.list("labels").take(4).forEach { Badge(it.text("name")) }
                    }
                }
                now.pull?.let { PullActions(app, screen, it, now.checks, load::reload) }
                PostList(posts(app.me, now, screen.focus), screen.focus, screen.repo, scroll) { link ->
                    val key = link.lastPathSegment.orEmpty()
                    if (link.host == "react") return@PostList react(app, key, load::reload)
                    val id = key.toLongOrNull() ?: return@PostList
                    val post = now.posts.firstOrNull { it.optLong("id") == id && !it.has("review") && !it.has("line_note") } ?: return@PostList
                    val target = "$repo/issues/comments/$id"
                    app.form = if (link.host == "edit") Form("Edit comment", fields = listOf(TextInput("Text", post.str("body").orEmpty(), 5, true))) { a ->
                        app.api!!.patch(target, json("body" to a.text(0)))
                        load.reload()
                    } else Form("Delete this comment?", ok = "Delete", danger = true) { app.api!!.delete(target); load.reload() }
                }
            }
        }
    }
}

private suspend fun pages(api: Api, address: String): List<JSONObject> {
    val out = mutableListOf<JSONObject>()
    do {
        val part = api.get("$address?per_page=100&page=${out.size / 100 + 1}", Api.FULL).arr.objects()
        out += part
    } while (part.size == 100)
    return out
}

/** Every post as HTML, with the name that addresses use for it. */
private fun posts(me: String, talk: Talk, focus: String): List<Pair<String, String>> = listOf("" to postHtml(talk.issue, "", focus)) + talk.posts.map {
    val number = it.optLong("id")
    fun post(id: String, note: String?, links: String = "") = id to postHtml(it, id, focus, note, links)
    when {
        it.has("review") -> post("pullrequestreview-$number", when (it.str("state")) { "APPROVED" -> "approved"; "CHANGES_REQUESTED" -> "asked for changes"; else -> "reviewed" })
        it.has("line_note") -> post("discussion_r$number", "on ${it.str("path")}")
        else -> post("issuecomment-$number", null, if (Face(it.at("user")).name == me) " · <a href='app://edit/$number'>Edit</a> · <a href='app://delete/$number'>Delete</a>" else "")
    }
}

@Composable
private fun PullActions(app: AppState, screen: IssueView, pull: JSONObject, checks: List<JSONObject>, reload: () -> Unit) {
    val address = path("/repos/", screen.repo) + "/pulls/${screen.number}"
    val name = pull.at("head")?.str("ref").orEmpty()
    val open = pull.str("state") == "open"
    fun done(block: suspend () -> Unit): suspend () -> Unit = { block(); reload() }
    Group(
        null,
        { Item("Files changed", "${pull.optInt("changed_files")} files · +${pull.optInt("additions")} −${pull.optInt("deletions")}", FileIcon, it) { app.open(PullFiles(screen.repo, screen.number)) } },
        { Item(name, "into ${pull.at("base")?.str("ref")} · ${pull.optInt("commits")} commits", BranchIcon, it) },
        if (checks.isEmpty()) null else ({
            val failed = checks.filter { c -> c.str("conclusion") in setOf("failure", "timed_out", "cancelled", "action_required") }
            val running = checks.count { c -> c.str("status") != "completed" }
            Item(
                when { failed.isNotEmpty() -> "${failed.size} of ${checks.size} checks failed"; running > 0 -> "$running checks running"; else -> "All ${checks.size} checks passed" },
                failed.joinToString { c -> c.text("name") }.ifEmpty { null },
                if (failed.isNotEmpty()) Icons.Rounded.Close else if (running > 0) Icons.Rounded.Refresh else Icons.Rounded.Check, it, danger = failed.isNotEmpty(),
            ) { app.open(RunList(screen.repo)) }
        }),
        if (!open) null else ({
            Item("Review", "Approve, ask for changes, or comment", Icons.Rounded.Check, it) {
                app.form = Form("Review", fields = listOf(Choice("", "Approve", listOf("Approve", "Ask for changes", "Comment")), TextInput("Text", lines = 3)), ok = "Send") { a ->
                    val event = when (a.text(0)) { "Approve" -> "APPROVE"; "Comment" -> "COMMENT"; else -> "REQUEST_CHANGES" }
                    done { app.api!!.post("$address/reviews", json("event" to event, "body" to a.text(1))) }()
                }
            }
        }),
        if (!open || pull.str("mergeable_state") != "behind") null else ({
            Item("Update branch", "It is behind ${pull.at("base")?.str("ref")}", Icons.Rounded.Refresh, it) { app.act(done { app.api!!.put("$address/update-branch", JSONObject()) }) }
        }),
    )
    if (open) Button({
        if (pull.optBoolean("draft")) app.act(done {
            app.api!!.graph("mutation(\$id: ID!) { markPullRequestReadyForReview(input: {pullRequestId: \$id}) { clientMutationId } }", "id" to pull.text("node_id"))
        }) else {
            val repo = pull.need("base").need("repo")
            val ways = listOfNotNull(
                "Merge commit".takeIf { repo.optBoolean("allow_merge_commit", true) }, "Squash into one".takeIf { repo.optBoolean("allow_squash_merge", true) }, "Rebase".takeIf { repo.optBoolean("allow_rebase_merge", true) },
            )
            val sameRepo = pull.at("head")?.at("repo")?.str("full_name") == screen.repo
            app.form = Form("Merge into ${pull.at("base")?.str("ref")}?", fields = listOf(Choice("", ways.first(), ways)) + if (sameRepo) listOf(Check("Delete branch $name after", false)) else emptyList(), ok = "Merge") { a ->
                val method = when (a.text(0)) { "Rebase" -> "rebase"; "Merge commit" -> "merge"; else -> "squash" }
                app.api!!.put("$address/merge", json("merge_method" to method, "sha" to pull.at("head")!!.str("sha")))
                reload()
                if (sameRepo && a.checked(1)) app.api!!.delete(path("/repos/", screen.repo) + "/git/refs/heads/" + path(name))
            }
        }
    }, Modifier.fillMaxWidth().padding(16.dp, 12.dp), enabled = pull.optBoolean("draft") || pull.str("mergeable_state") != "dirty") {
        Text(if (pull.optBoolean("draft")) "Mark as ready for review" else if (pull.str("mergeable_state") == "dirty") "Has conflicts" else "Merge")
    }
}

@Composable
fun PullFilesScreen(screen: PullFiles) {
    val app = LocalApp.current
    val load = keep("load") { Load(app) { app.api!!.all("${path("/repos/", screen.repo)}/pulls/${screen.number}/files") } }
    Page("Files changed", "${screen.repo} #${screen.number}", flat = true) { padding ->
        Loaded(load, Modifier.padding(padding)) { files -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 48.dp)) { diff(files) } }
    }
}
