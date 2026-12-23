package dev.repos.client

import kotlinx.coroutines.CancellationException
import androidx.compose.ui.platform.LocalContext
import androidx.compose.material.icons.rounded.Person
import androidx.compose.foundation.lazy.itemsIndexed
import android.text.TextUtils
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
    var order by keep("order") { mutableStateOf("Newest") }
    val words = keep("words") { TextFieldState() }
    var asked by keep("asked") { mutableStateOf("") }
    val sort = when (order) { "Newest" -> "created"; "Recently updated" -> "updated"; else -> "comments" }
    val pages = keep("pages$filter$order:$asked") {
        // Search can look for words but misses what is only seconds old, so the plain list is used where it is enough.
        if (asked.isEmpty() && filter != "Merged" && !(screen.pulls && sort == "comments")) Pages(app, { screen.pulls || !it.has("pull_request") }) {
            app.api!!.get("$address/${if (screen.pulls) "pulls" else "issues"}?state=${filter.lowercase()}&sort=$sort&direction=desc&per_page=${Pages.SIZE}&page=$it").arr.objects()
        } else {
            val query = "repo:${screen.repo} is:${if (screen.pulls) "pr" else "issue"} is:${filter.lowercase()} $asked"
            Pages(app) { app.api!!.get("/search/issues?q=${q(query)}&sort=$sort&order=desc&per_page=${Pages.SIZE}&page=$it").obj.list("items") }
        }
    }
    Page(if (screen.pulls) "Pull requests" else "Issues", screen.repo, fab = {
        ExtendedFloatingActionButton({ if (screen.pulls) newPull(app, screen.repo) else newIssue(app, screen.repo) }) {
            Icon(Icons.Rounded.Add, null)
            Text(if (screen.pulls) "New pull request" else "New issue", Modifier.padding(start = 12.dp))
        }
    }) { padding ->
        PagedList(pages, "Nothing here.", Modifier.padding(padding), {
            Column {
                Finder(words, "Words, or label:bug author:name") { asked = words.text.trim().toString() }
                Chips(if (screen.pulls) listOf("Open", "Closed", "Merged") else listOf("Open", "Closed"), filter) { filter = it }
                Chips(listOf("Newest", "Recently updated", "Most comments"), order) { order = it }
            }
        }) { issue, pos -> IssueRow(screen.repo, issue, pos) }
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

@Composable
fun MyCommitsScreen() {
    val app = LocalApp.current
    val pages = keep("pages") { Pages(app) { app.api!!.get("/search/commits?q=${q("author:${app.me}")}&sort=author-date&order=desc&per_page=${Pages.SIZE}&page=$it").obj.list("items") } }
    Page("Commits", "Yours, in every repo") { padding ->
        PagedList(pages, "No commits found.", Modifier.padding(padding)) { commit, pos ->
            val repo = commit.need("repository").text("full_name")
            val info = commit.need("commit")
            Item(info.text("message").lineSequence().first(), "$repo · ${ago(info.at("author")?.str("date"))}", HistoryIcon, pos) { app.open(CommitView(repo, commit.text("sha"))) }
        }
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

private class Talk(val issue: JSONObject, val pull: JSONObject?, val posts: List<JSONObject>, val checks: List<JSONObject>, val mayEdit: Boolean)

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
                // An answer is sorted right behind the comment it belongs to, whenever it was written.
                val notes = pages(api, "$repo/pulls/${screen.number}/comments").onEach { it.put("line_note", true) }
                val times = notes.associate { it.optLong("id") to it.str("created_at") }
                posts += notes.onEach { note ->
                    if (note.optLong("in_reply_to_id") in times) note.put("answer", true).put("sort", times[note.optLong("in_reply_to_id")] + "." + note.str("created_at"))
                }
            }
            // These two only add to the page, so it is shown without them if they fail.
            posts += optional { pages(api, "$address/timeline").filter { event(it) != null }.onEach { it.put("event_line", true) } }.orEmpty()
            val checks = if (pull == null) emptyList() else optional { checksOf(api, screen.repo, pull.need("head").text("sha")) }.orEmpty()
            val home = app.repos[screen.repo]?.takeIf { it.has("permissions") } ?: optional { api.get(repo).obj.also { app.remember(it) } }
            Talk(issue, pull, posts.sortedBy { it.str("sort") ?: it.str("created_at") }, checks, home?.at("permissions")?.let { it.optBoolean("push") || it.optBoolean("triage") } == true)
        }
    }
    val draft = keep("draft") { TextFieldState() }
    val talk = load.value
    val mine = talk != null && (talk.mayEdit || Face(talk.issue.at("user")).name == app.me)
    fun change(vararg values: Pair<String, Any?>) = app.act { app.api!!.patch(address, json(*values)); load.reload(); app.reloadLists() }

    Page("#${screen.number}", screen.repo, flat = true, actions = {
        if (talk != null) Menu(
            if (!mine) null else if (talk.issue.str("state") == "closed") "Reopen" to { change("state" to "open") } else "Close" to { change("state" to "closed") },
            if (!mine || talk.pull != null || talk.issue.str("state") == "closed") null else "Close as not planned" to { change("state" to "closed", "state_reason" to "not_planned") },
            if (!mine) null else "Edit" to {
                app.form = Form("Edit", fields = listOf(TextInput("Title", talk.issue.text("title"), required = true), TextInput("Text", talk.issue.str("body").orEmpty(), 6))) { a ->
                    app.api!!.patch(address, json("title" to a.text(0), "body" to a.text(1)))
                    load.reload()
                }
            },
            if (!talk.mayEdit) null else "Labels" to {
                app.act {
                    val all = app.api!!.all("$repo/labels").map { it.text("name") }
                    val on = talk.issue.list("labels").map { it.text("name") }
                    app.form = Form("Labels", fields = all.map { Check(it, it in on) }) { a ->
                        app.api!!.put("$address/labels", json("labels" to JSONArray(all.filterIndexed { i, _ -> a.checked(i) })))
                        load.reload()
                    }
                }
            },
            if (!talk.mayEdit || talk.pull == null) null else "Reviewers" to { app.act { app.form = reviewers(app, repo, talk.pull, load::reload) } },
            if (!talk.mayEdit) null else "Assignees" to {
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
            if (!talk.mayEdit) null else if (talk.issue.optBoolean("locked")) "Unlock" to { app.act { app.api!!.delete("$address/lock"); load.reload() } }
            else "Lock" to { app.act { app.api!!.put("$address/lock"); load.reload() } },
        )
    }, bottom = {
        if (talk != null && (talk.mayEdit || !talk.issue.optBoolean("locked"))) CommentBar(draft) { text ->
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
                now.pull?.let { PullActions(app, screen, it, now.checks, now.mayEdit) { load.reload(); app.reloadLists() } }
                PostList(posts(app.me, now, screen.focus), screen.focus, screen.repo, scroll) { link ->
                    val key = link.lastPathSegment.orEmpty()
                    if (link.host == "react") return@PostList react(app, key, load::reload)
                    if (link.host == "code") return@PostList app.open(PullFiles(screen.repo, screen.number, now.posts.firstOrNull { it.str("node_id") == key }?.text("path").orEmpty()))
                    if (link.host == "quote") {
                        val quoted = (listOf(now.issue) + now.posts).firstOrNull { it.str("node_id") == key }?.str("body") ?: return@PostList
                        draft.edit { append((if (length == 0) "" else "\n\n") + quoted.trim().lines().joinToString("\n") { "> $it" } + "\n\n") }
                        return@PostList
                    }
                    val id = key.toLongOrNull() ?: return@PostList
                    val post = now.posts.firstOrNull { it.optLong("id") == id && !it.has("review") && !it.has("line_note") && !it.has("event_line") } ?: return@PostList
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

/** Every post as HTML, with the name that addresses use for it. The person can change their own, and everything in a repo they help run. */
private fun posts(me: String, talk: Talk, focus: String): List<Pair<String, String>> = listOf("" to postHtml(talk.issue, "", focus, tools = listOf(Tool("quote", "Quote")))) + talk.posts.map {
    val number = it.optLong("id")
    fun post(id: String, note: String?, links: String = "", tools: List<Tool> = emptyList()) = id to postHtml(it, id, focus, note, links, tools)
    when {
        it.has("event_line") -> "" to "<div class=event>${event(it)}</div>"
        it.has("review") -> post("pullrequestreview-$number", when (it.str("state")) { "APPROVED" -> "approved"; "CHANGES_REQUESTED" -> "asked for changes"; else -> "reviewed" })
        it.has("line_note") -> {
            val id = "discussion_r$number"
            // the last lines are the ones that the comment is about
            val code = it.str("diff_hunk")?.lines()?.takeLast(4)?.joinToString("\n").orEmpty()
            val answer = it.has("answer")
            // a copy, because this runs again every time the page is drawn
            val shown = JSONObject(it.toString())
            if (!answer) shown.put("body_html", "<pre>${TextUtils.htmlEncode(code)}</pre>" + it.str("body_html").orEmpty())
            id to postHtml(shown, id, focus, if (answer) null else "on ${it.str("path")}", tools = listOf(Tool("code", "Open in the code")), reply = answer)
        }
        else -> post(
            "issuecomment-$number", null,
            if (talk.mayEdit || Face(it.at("user")).name == me) " · <a href='app://edit/$number'>Edit</a> · <a href='app://delete/$number'>Delete</a>" else "", listOf(Tool("quote", "Quote")),
        )
    }
}

/** What happened between the comments, in words, or null for things that are not worth a line. */
private fun event(e: JSONObject): String? {
    fun safe(text: String) = TextUtils.htmlEncode(text)
    val other = e.at("source")?.at("issue")
    val what = when (e.str("event")) {
        "closed" -> if (e.str("state_reason") == "not_planned") "closed this as not planned" else "closed this"
        "reopened" -> "opened this again"
        "merged" -> "merged this"
        "labeled" -> "added the label ${safe(e.need("label").text("name"))}"
        "unlabeled" -> "removed the label ${safe(e.need("label").text("name"))}"
        "assigned" -> "assigned ${safe(e.need("assignee").text("login"))}"
        "unassigned" -> "unassigned ${safe(e.need("assignee").text("login"))}"
        "milestoned" -> "added this to ${safe(e.need("milestone").text("title"))}"
        "renamed" -> "changed the title from ${safe(e.need("rename").text("from"))}"
        "review_requested" -> "asked ${safe(e.at("requested_reviewer")?.str("login") ?: "a team")} for a review"
        "head_ref_force_pushed" -> "force-pushed the branch"
        "head_ref_deleted" -> "deleted the branch"
        "convert_to_draft" -> "made this a draft"
        "ready_for_review" -> "marked this as ready for review"
        "locked" -> "locked this"
        "cross-referenced" -> other?.str("html_url")?.let { "mentioned this in <a href='${safe(it)}'>${safe(other.text("title"))}</a>" }
        else -> null
    } ?: return null
    return "<b>${safe(Face(e.at("actor")).name)}</b> $what · ${safe(ago(e.str("created_at")))}"
}

/** Runs something the page can do without. A sign-in that ended is still reported by the request that the page needs. */
private suspend fun <T> optional(block: suspend () -> T): T? = try { block() } catch (e: CancellationException) { throw e } catch (_: Exception) { null }

/** Checks come in two kinds, and both can stop a merge. The older kind is given the names of the newer one here. */
private suspend fun checksOf(api: Api, repo: String, sha: String): List<JSONObject> {
    val commit = path("/repos/", repo) + "/commits/" + path(sha)
    val runs = api.get("$commit/check-runs?per_page=100").obj.list("check_runs")
    val old = optional { api.get("$commit/status?per_page=100").obj.list("statuses") }.orEmpty().map {
        val state = it.str("state")
        json("name" to it.str("context"), "status" to if (state == "pending") "in_progress" else "completed", "conclusion" to if (state == "success") "success" else "failure", "details_url" to it.str("target_url"), "about" to it.str("description"))
    }
    return runs + old
}

private val Bad = setOf("failure", "timed_out", "cancelled", "action_required", "startup_failure", "stale")

@Composable
fun ChecksScreen(screen: Checks) {
    val app = LocalApp.current
    val context = LocalContext.current
    val load = keep("load") { Load(app) { checksOf(app.api!!, screen.repo, screen.sha).sortedBy { it.str("conclusion") !in Bad } } }
    Page("Checks", screen.sha.take(7)) { padding ->
        Loaded(load, Modifier.padding(padding)) { all ->
            LazyColumn(Modifier.fillMaxSize(), contentPadding = ListPadding, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                itemsIndexed(all) { i, check ->
                    Item(check.text("name"), check.str("about") ?: check.at("app")?.str("name"), pos = Pos(i, all.size), badge = { RunBadge(check) }) {
                        // the number of a check by GitHub Actions is also the number of its job
                        if (check.at("app")?.str("slug") == "github-actions") app.open(JobLog(screen.repo, check.optLong("id"), check.text("name")))
                        else check.str("details_url")?.let { context.browse(it) }
                    }
                }
                if (all.isEmpty()) item { Message("No checks.") }
            }
        }
    }
}

@Composable
fun PullCommitsScreen(screen: PullCommits) {
    val app = LocalApp.current
    val pages = keep("pages") { Pages(app) { app.api!!.get("${path("/repos/", screen.repo)}/pulls/${screen.number}/commits?per_page=${Pages.SIZE}&page=$it").arr.objects() } }
    Page("Commits", "${screen.repo} #${screen.number}") { padding -> PagedList(pages, "No commits.", Modifier.padding(padding)) { commit, pos -> CommitRow(screen.repo, commit, pos) } }
}

private suspend fun reviewers(app: AppState, repo: String, pull: JSONObject, reload: () -> Unit): Form {
    val author = Face(pull.at("user")).name
    val people = app.api!!.all("$repo/collaborators").filter { it.text("login") != author }
    if (people.isEmpty()) throw ApiError(0, "There is nobody else who can review here.")
    val asked = pull.list("requested_reviewers").map { it.text("login") }
    return Form("Reviewers", fields = people.map { Check(it.text("login"), it.text("login") in asked, Face(it)) }) { a ->
        val on = people.map { it.text("login") }.filterIndexed { i, _ -> a.checked(i) }
        val address = "$repo/pulls/${pull.optInt("number")}/requested_reviewers"
        (on - asked.toSet()).takeIf { it.isNotEmpty() }?.let { app.api!!.post(address, json("reviewers" to JSONArray(it))) }
        (asked - on.toSet()).takeIf { it.isNotEmpty() }?.let { app.api!!.delete(address, json("reviewers" to JSONArray(it))) }
        reload()
    }
}

@Composable
private fun PullActions(app: AppState, screen: IssueView, pull: JSONObject, checks: List<JSONObject>, mayMerge: Boolean, reload: () -> Unit) {
    val address = path("/repos/", screen.repo) + "/pulls/${screen.number}"
    val name = pull.at("head")?.str("ref").orEmpty()
    val open = pull.str("state") == "open"
    fun done(block: suspend () -> Unit): suspend () -> Unit = { block(); reload() }
    Group(
        null,
        { Item("Review the changes", "${count(pull.optInt("changed_files"), "file")} · +${pull.optInt("additions")} −${pull.optInt("deletions")}", FileIcon, it) { app.open(PullFiles(screen.repo, screen.number)) } },
        { Item(name, "into ${pull.at("base")?.str("ref")} · ${count(pull.optInt("commits"), "commit")}", BranchIcon, it) { app.open(PullCommits(screen.repo, screen.number)) } },
        pull.list("requested_reviewers").takeIf { it.isNotEmpty() }?.let { people -> { Item("Waiting for a review", people.joinToString { p -> p.text("login") }, Icons.Rounded.Person, it) } },
        if (checks.isEmpty()) null else ({
            val failed = checks.filter { c -> c.str("conclusion") in Bad }
            val running = checks.count { c -> c.str("status") != "completed" }
            Item(
                when { failed.isNotEmpty() -> "${failed.size} of ${checks.size} checks failed"; running > 0 -> "$running checks running"; else -> "All ${checks.size} checks passed" },
                failed.joinToString { c -> c.text("name") }.ifEmpty { null },
                if (failed.isNotEmpty()) Icons.Rounded.Close else if (running > 0) Icons.Rounded.Refresh else Icons.Rounded.Check, it, danger = failed.isNotEmpty(),
            ) { app.open(Checks(screen.repo, pull.need("head").text("sha"))) }
        }),
        if (!open) null else ({
            Item("Finish review", "Approve, ask for changes, or comment", Icons.Rounded.Check, it) {
                finishReview(app, screen.repo, screen.number, reload)
            }
        }),
        if (!open || pull.str("mergeable_state") != "behind") null else ({
            Item("Update branch", "It is behind ${pull.at("base")?.str("ref")}", Icons.Rounded.Refresh, it) { app.act(done { app.api!!.put("$address/update-branch", JSONObject()) }) }
        }),
    )
    if (open && mayMerge) Button({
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
                if (sameRepo && a.checked(1)) try {
                    app.api!!.delete(path("/repos/", screen.repo) + "/git/refs/heads/" + path(name))
                } catch (e: ApiError) {
                    if (e.code != 422) throw e // the repo deletes merged branches by itself
                }
            }
        }
    }, Modifier.fillMaxWidth().padding(16.dp, 12.dp), enabled = pull.optBoolean("draft") || pull.str("mergeable_state") != "dirty") {
        Text(if (pull.optBoolean("draft")) "Mark as ready for review" else if (pull.str("mergeable_state") == "dirty") "Has conflicts" else "Merge")
    }
}
