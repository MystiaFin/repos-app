package dev.repos.client

import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.json.JSONArray
import org.json.JSONObject

/** GraphQL names the place where the next page starts instead of numbering pages. */
private fun cursorPages(app: AppState, ask: suspend (after: String?) -> JSONObject): Pages {
    var after: String? = null
    return Pages(app) { page ->
        val answer = ask(if (page == 1) null else after)
        after = answer.need("pageInfo").str("endCursor")
        answer.list("nodes")
    }
}

/** Lists the discussions on all of GitHub that match [words]. */
fun findDiscussions(app: AppState, words: String) = cursorPages(app) { after -> app.api!!.graph(Queries.FIND_DISCUSSIONS, "words" to words, "after" to after).need("search") }

suspend fun Api.graphRepo(query: String, repo: String, vararg more: Pair<String, Any?>): JSONObject =
    graph(query, "owner" to repo.substringBefore('/'), "name" to repo.substringAfter('/'), *more).need("repository")

/** The inbox only gives the title of a discussion and not its number, so the number has to be searched for. */
suspend fun AppState.discussionCalled(title: String, repo: String): Screen {
    val words = title.replace(Regex("[\":]"), " ")
    val hits = try {
        api!!.graph(Queries.FIND_DISCUSSIONS, "words" to "repo:$repo in:title $words", "after" to null).need("search").list("nodes")
    } catch (_: ApiError) {
        emptyList()
    }
    return hits.firstOrNull { it.str("title") == title }?.let { DiscussionView(repo, it.optInt("number")) } ?: DiscussionList(repo)
}

@Composable
fun DiscussionRow(discussion: JSONObject, pos: Pos, showRepo: Boolean = false, repo: String = discussion.need("repository").text("full_name")) {
    val app = LocalApp.current
    val number = discussion.optInt("number")
    val about = listOfNotNull((if (showRepo) repo else "") + "#$number", discussion.at("category")?.str("name"), ago(discussion.str("updated_at"))).joinToString(" · ")
    val answers = listOf(count(discussion.need("comments").optInt("totalCount"), "comment"), count(discussion.optInt("upvoteCount"), "upvote")).joinToString(" · ")
    Item(
        discussion.text("title"), "$about\n$answers", pos = pos, face = Face(discussion.at("user")),
        badge = { DiscussionBadge(discussion) },
    ) { app.open(DiscussionView(repo, number)) }
}

@Composable
private fun DiscussionBadge(discussion: JSONObject) {
    if (discussion.optBoolean("isAnswered")) Badge("Answered", MaterialTheme.colorScheme.primary)
    else if (discussion.optBoolean("closed")) Badge("Closed", MaterialTheme.colorScheme.error)
}

@Composable
fun DiscussionListScreen(screen: DiscussionList) {
    val app = LocalApp.current
    var state by keep("state") { mutableStateOf("Open") }
    var category by keep("category") { mutableStateOf("All") }
    val about = keep("categories") { Load(app) { app.api!!.graphRepo(Queries.CATEGORIES, screen.repo) } }
    val categories = about.value?.need("discussionCategories")?.list("nodes").orEmpty()
    val pages = keep("pages:$state:$category") {
        val states = JSONArray(listOf(state.uppercase()))
        val id = categories.firstOrNull { it.text("name") == category }?.str("id")
        cursorPages(app) { after -> app.api!!.graphRepo(Queries.DISCUSSIONS, screen.repo, "states" to states, "category" to id, "after" to after).need("discussions") }
    }
    Page("Discussions", screen.repo, fab = {
        if (categories.isNotEmpty()) ExtendedFloatingActionButton({ app.form = newDiscussion(app, screen.repo, about.value!!, pages) }) {
            Icon(Icons.Rounded.Add, null)
            Text("New discussion", Modifier.padding(start = 12.dp))
        }
    }) { padding ->
        PagedList(pages, "No discussions here.", Modifier.padding(padding), {
            Column {
                Chips(listOf("Open", "Closed"), state) { state = it }
                if (categories.isNotEmpty()) Chips(listOf("All") + categories.map { it.text("name") }, category) { category = it }
            }
        }) { discussion, pos -> DiscussionRow(discussion, pos, repo = screen.repo) }
    }
}

private fun newDiscussion(app: AppState, repo: String, about: JSONObject, pages: Pages): Form {
    val categories = about.need("discussionCategories").list("nodes")
    val names = categories.map { it.text("name") }
    return Form(
        "New discussion", fields = listOf(TextInput("Title", required = true), TextInput("Text", lines = 5, required = true), Choice("Category", names.firstOrNull { it == "General" } ?: names[0], names)), ok = "Create",
    ) { a ->
        val category = categories.first { it.text("name") == a.text(2) }.text("id")
        val made = app.api!!.graph(Queries.NEW_DISCUSSION, "repo" to about.text("id"), "category" to category, "title" to a.text(0), "body" to a.text(1)).need("createDiscussion").need("discussion")
        pages.reload()
        app.open(DiscussionView(repo, made.optInt("number")))
    }
}

@Composable
fun MyDiscussionsScreen() {
    val app = LocalApp.current
    var kind by keep("kind") { mutableStateOf("Started") }
    val pages = keep("pages$kind") { findDiscussions(app, (if (kind == "Started") "author:" else "commenter:") + app.me + " sort:updated") }
    Page("Discussions", "Yours") { padding ->
        PagedList(pages, "Nothing here yet.", Modifier.padding(padding), { Chips(listOf("Started", "Commented"), kind) { kind = it } }) { discussion, pos -> DiscussionRow(discussion, pos, true) }
    }
}

private class Topic(val info: JSONObject, val comments: List<JSONObject>, val more: Boolean) {
    /** The question, the comments and the replies below them. */
    val everything get() = listOf(info) + comments.flatMap { listOf(it) + it.need("replies").list("nodes") }
}

private const val ALL = Int.MAX_VALUE

private suspend fun topic(api: Api, screen: DiscussionView, wanted: Int): Topic {
    var info: JSONObject? = null
    var after: String? = null
    val comments = mutableListOf<JSONObject>()
    do {
        val part = api.graphRepo(Queries.DISCUSSION, screen.repo, "number" to screen.number, "after" to after).at("discussion") ?: throw ApiError(404, "This discussion does not exist.")
        if (info == null) info = part
        val page = part.need("comments")
        comments += page.list("nodes")
        after = page.need("pageInfo").let { if (it.optBoolean("hasNextPage")) it.str("endCursor") else null }
    } while (after != null && comments.size < wanted)
    return Topic(info, comments, after != null)
}

/** Every post of a discussion as HTML. Only comments can be replied to, because GitHub has no replies to replies. */
private fun posts(topic: Topic, focus: String): List<Pair<String, String>> {
    val locked = topic.info.optBoolean("locked")

    fun post(p: JSONObject, comment: Boolean, reply: Boolean): Pair<String, String> {
        val id = if (comment) "discussioncomment-${p.optLong("id")}" else ""
        val hidden = when {
            p.str("deletedAt") != null -> "This comment was deleted."
            p.optBoolean("isMinimized") -> "Hidden as ${p.text("minimizedReason").ifEmpty { "not useful" }.lowercase().replace('_', ' ')}."
            else -> null
        }
        if (hidden != null) return id to postHtml(json("user" to p.at("user"), "created_at" to p.str("created_at"), "body_html" to "<p class=when>$hidden</p>"), id, focus, reply = reply)
        val upvoted = p.optBoolean("viewerHasUpvoted")
        val tools = listOfNotNull(
            if (upvoted || p.optBoolean("viewerCanUpvote")) Tool("upvote", "▲ ${p.optInt("upvoteCount")}", upvoted) else null,
            if (comment && !reply && !locked) Tool("reply", "Reply") else null,
            if (p.optBoolean("viewerCanMarkAsAnswer")) Tool("answer", "Mark as answer") else null,
            if (p.optBoolean("viewerCanUnmarkAsAnswer")) Tool("unanswer", "Not the answer") else null,
            if (comment && p.optBoolean("viewerCanUpdate")) Tool("edit", "Edit") else null,
            if (comment && p.optBoolean("viewerCanDelete")) Tool("delete", "Delete") else null,
        )
        return id to postHtml(p, id, focus, if (p.optBoolean("isAnswer")) "✓ Answer" else null, tools = tools, reply = reply)
    }

    return listOf(post(topic.info, false, false)) + topic.comments.flatMap { comment ->
        val replies = comment.need("replies")
        val shown = replies.list("nodes")
        val missing = replies.optInt("totalCount") - shown.size
        listOf(post(comment, true, false)) + shown.map { post(it, true, true) } +
            if (missing > 0) listOf("" to "<div class=event>${count(missing, "more reply", "more replies")} on github.com</div>") else emptyList()
    }
}

@Composable
fun DiscussionScreen(screen: DiscussionView) {
    val app = LocalApp.current
    val wanted = keep("wanted") { mutableIntStateOf(if (screen.focus.isEmpty()) 50 else ALL) }
    val load = keep("load") { Load(app) { topic(app.api!!, screen, wanted.intValue) } }
    val draft = keep("draft") { TextFieldState() }
    var replyTo by keep("replyTo") { mutableStateOf<JSONObject?>(null) }
    val info = load.value?.info
    val id = info?.text("node_id").orEmpty()
    suspend fun change(query: String, vararg values: Pair<String, Any?>) { app.api!!.graph(query, *values); load.reload(); app.reloadLists() }

    Page("#${screen.number}", screen.repo, flat = true, actions = {
        if (info != null) Menu(
            if (info.optBoolean("viewerCanUpdate")) "Edit" to {
                app.form = Form("Edit", fields = listOf(TextInput("Title", info.text("title"), required = true), TextInput("Text", info.text("body"), 6, true))) { a ->
                    change(Queries.EDIT_DISCUSSION, "id" to id, "title" to a.text(0), "body" to a.text(1))
                }
            } else null,
            if (info.optBoolean("closed")) (if (info.optBoolean("viewerCanReopen")) "Reopen" to { app.act { change(Queries.REOPEN_DISCUSSION, "id" to id) } } else null)
            else if (info.optBoolean("viewerCanClose")) "Close" to {
                app.form = Form("Close this discussion?", fields = listOf(Choice("", "Resolved", listOf("Resolved", "Outdated", "Duplicate"))), ok = "Close") { a -> change(Queries.CLOSE_DISCUSSION, "id" to id, "reason" to a.text(0).uppercase()) }
            } else null,
            if (info.optBoolean("viewerCanDelete")) "Delete" to {
                app.form = Form("Delete this discussion?", "All of its comments are deleted too.", ok = "Delete", danger = true) { app.api!!.graph(Queries.DELETE_DISCUSSION, "id" to id); app.backAndReload() }
            } else null,
            "All discussions" to { app.open(DiscussionList(screen.repo)) },
        )
    }, bottom = {
        val answered = replyTo
        if (info != null && !info.optBoolean("locked")) CommentBar(draft, if (answered == null) "Write a comment" else "Write a reply", {
            if (answered != null) Row(Modifier.fillMaxWidth().padding(20.dp, 8.dp, 16.dp, 0.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                Small("Reply to ${Face(answered.at("user")).name}")
                IconButton({ replyTo = null }) { Icon(Icons.Rounded.Close, "Don't reply") }
            }
        }) { text ->
            app.api!!.graph(Queries.ADD_COMMENT, "discussion" to id, "body" to text, "reply" to answered?.str("node_id"))
            // A new comment comes last, so everything before it has to be loaded to see it.
            if (answered == null) wanted.intValue = ALL
            replyTo = null
            load.reload()
        }
    }) { padding ->
        Loaded(load, Modifier.padding(padding)) { now ->
            val scroll = rememberScrollState()
            Column(Modifier.fillMaxSize().verticalScroll(scroll)) {
                Column(Modifier.padding(20.dp, 4.dp, 20.dp, 12.dp), Arrangement.spacedBy(8.dp)) {
                    Text(now.info.text("title"), style = MaterialTheme.typography.headlineSmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        DiscussionBadge(now.info)
                        now.info.at("category")?.str("name")?.let { Badge(it) }
                        now.info.need("labels").list("nodes").take(3).forEach { Badge(it.text("name")) }
                    }
                }
                now.info.at("poll")?.let { Poll(it) { option -> app.act { change(Queries.VOTE, "id" to option) } } }
                PostList(posts(now, screen.focus), screen.focus, screen.repo, scroll) { link ->
                    val key = link.lastPathSegment.orEmpty()
                    now.everything.firstOrNull { it.text("node_id") == key }?.let { post -> run(app, link, post, ::change, { replyTo = post }, load::reload) }
                }
                if (now.more) FilledTonalButton({ wanted.intValue = now.comments.size + 50; load.reload() }, Modifier.fillMaxWidth().padding(16.dp, 0.dp, 16.dp, 24.dp), enabled = !load.loading) {
                    Text(if (load.loading) "Loading…" else "Show more comments")
                }
            }
        }
    }
}

/** Does what a link under a post asks for. */
private fun run(app: AppState, link: Uri, post: JSONObject, change: suspend (String, Array<out Pair<String, Any?>>) -> Unit, reply: () -> Unit, reload: () -> Unit) {
    val id = post.text("node_id")
    val same = arrayOf<Pair<String, Any?>>("id" to id)
    when (link.host) {
        "react" -> react(app, id, reload)
        "reply" -> reply()
        "upvote" -> app.act { change(if (post.optBoolean("viewerHasUpvoted")) Queries.REMOVE_UPVOTE else Queries.ADD_UPVOTE, same) }
        "answer" -> app.act { change(Queries.MARK_ANSWER, same) }
        "unanswer" -> app.act { change(Queries.UNMARK_ANSWER, same) }
        "edit" -> app.form = Form("Edit comment", fields = listOf(TextInput("Text", post.text("body"), 5, true))) { a -> change(Queries.EDIT_COMMENT, arrayOf("id" to id, "body" to a.text(0))) }
        "delete" -> app.form = Form("Delete this comment?", ok = "Delete", danger = true) { change(Queries.DELETE_COMMENT, same) }
    }
}

@Composable
private fun Poll(poll: JSONObject, vote: (String) -> Unit) {
    val total = poll.optInt("totalVoteCount")
    val open = poll.optBoolean("viewerCanVote")
    Group("${poll.text("question")} · ${count(total, "vote")}", *poll.need("options").list("nodes").map<JSONObject, @Composable (Pos) -> Unit> { option ->
        { pos ->
            val votes = option.optInt("totalVoteCount")
            Item(
                option.text("option"), "${if (total == 0) 0 else votes * 100 / total}% · ${count(votes, "vote")}", if (option.optBoolean("viewerHasVoted")) Icons.Rounded.Check else null, pos,
                onClick = if (open) ({ vote(option.text("id")) }) else null,
            )
        }
    }.toTypedArray())
}
