package dev.repos.client

import androidx.compose.material3.Badge as CountBadge
import androidx.compose.material3.BadgedBox
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ExitToApp
import androidx.compose.material.icons.automirrored.rounded.List
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ShortNavigationBar
import androidx.compose.material3.ShortNavigationBarItem
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import org.json.JSONObject

@Composable
fun HomeScreen() {
    val app = LocalApp.current
    var tab by keep("tab") { mutableStateOf("Repos") }
    val entry = LocalEntry.current
    LifecycleResumeEffect(tab) { entry.freshen(); onPauseOrDispose { } }
    val unread = keep("unread") { Load(app) { app.api!!.get("/notifications?per_page=50").arr.length() } }.value ?: 0
    val bar = @Composable {
        ShortNavigationBar {
            listOf("Repos" to Icons.Rounded.Home, "Inbox" to Icons.Rounded.Notifications, "Search" to Icons.Rounded.Search, "You" to Icons.Rounded.Person)
                .forEach { (name, icon) -> ShortNavigationBarItem(tab == name, { tab = name }, {
                    if (name == "You" && app.me.isNotEmpty()) Avatar(app.me, app.face, 24.dp, app.picture)
                    else if (name == "Inbox" && unread > 0) BadgedBox({ CountBadge { Text(if (unread < 50) "$unread" else "50+") } }) { Icon(icon, null) }
                    else Icon(icon, null)
                }, { Text(name) }) }
        }
    }
    when (tab) {
        "Inbox" -> Inbox(bar)
        "Search" -> SearchPage(bar)
        "You" -> You(bar)
        else -> RepoList(bar)
    }
}

/** The round text box used for finding things. */
@Composable
fun Finder(state: TextFieldState, hint: String, submit: (() -> Unit)? = null) = TextField(
    state, Modifier.fillMaxWidth().padding(bottom = 14.dp), lineLimits = TextFieldLineLimits.SingleLine, shape = CircleShape,
    placeholder = { Text(hint) }, leadingIcon = { Icon(Icons.Rounded.Search, null) },
    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), onKeyboardAction = submit?.let { go -> { _ -> go() } },
    colors = TextFieldDefaults.colors(
        focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
        focusedContainerColor = MaterialTheme.colorScheme.surfaceBright, unfocusedContainerColor = MaterialTheme.colorScheme.surfaceBright,
    ),
)

/** Why GitHub sent a notification. The reasons that say nothing useful are left out. */
private val reasons = mapOf(
    "mention" to "mentioned you", "team_mention" to "mentioned your team", "review_requested" to "wants your review", "assign" to "assigned to you", "author" to "yours",
    "comment" to "you commented", "ci_activity" to "checks", "approval_requested" to "needs your approval", "security_alert" to "security", "invitation" to "invitation",
)

@Composable
private fun Inbox(bar: @Composable () -> Unit) {
    val app = LocalApp.current
    val entry = LocalEntry.current
    var all by keep("inboxAll") { mutableStateOf("Unread") }
    val pages = keep("inbox$all") {
        val which = when (all) { "All" -> "all=true"; "Taking part" -> "all=false&participating=true"; else -> "all=false" }
        Pages(app) { app.api!!.get("/notifications?$which&per_page=${Pages.SIZE}&page=$it").arr.objects() }
    }
    Page("Inbox", bottom = bar, actions = {
        IconButton({
            app.form = Form("Mark everything as read?", ok = "Mark as read") { app.api!!.put("/notifications", json("read" to true)); entry.reload() }
        }) { Icon(Icons.Rounded.Check, "Mark all as read") }
    }) { padding ->
        PagedList(pages, "Nothing new.", Modifier.padding(padding), { Chips(listOf("Unread", "Taking part", "All"), all) { all = it } }) { note, pos ->
            val subject = note.need("subject")
            val repo = note.need("repository").text("full_name")
            val kind = subject.str("type")
            Item(
                subject.text("title"), listOfNotNull(repo, reasons[note.str("reason")], ago(note.str("updated_at")).ifEmpty { null }).joinToString(" · "),
                when (kind) { "PullRequest" -> PullIcon; "Issue" -> DotIcon; "Commit" -> HistoryIcon; "Release" -> TagIcon; "Discussion" -> TalkIcon; else -> Icons.Rounded.Notifications },
                pos, badge = if (note.optBoolean("unread")) ({ Badge("New", MaterialTheme.colorScheme.primary) }) else null,
                face = Face(note.need("repository").at("owner")),
                trailing = {
                    val thread = "/notifications/threads/${note.text("id")}"
                    fun handle(message: String, send: suspend (Api) -> Unit) = app.act { send(app.api!!); app.toast(message); entry.reload() }
                    Menu(
                        "Done" to { handle("Removed from your inbox") { it.delete(thread) } },
                        if (note.optBoolean("unread")) "Mark as read" to { handle("Marked as read") { it.patch(thread, JSONObject()) } } else null,
                        "Mute" to { handle("You won't hear about this again") { it.put("$thread/subscription", json("ignored" to true)); it.delete(thread) } },
                        "Open repo" to { app.open(Repo(repo)) },
                    )
                },
            ) {
                val unread = note.optBoolean("unread")
                suspend fun read() {
                    app.api!!.patch("/notifications/threads/${note.text("id")}", JSONObject())
                    entry.reload()
                }
                if (kind == "Discussion") return@Item app.act {
                    app.open(app.discussionCalled(subject.text("title"), repo))
                    if (unread) read()
                }
                val last = subject.str("url")?.substringAfterLast('/').orEmpty()
                app.open(
                    when {
                        kind == "PullRequest" && last.toIntOrNull() != null -> IssueView(repo, last.toInt(), true)
                        kind == "Issue" && last.toIntOrNull() != null -> IssueView(repo, last.toInt(), false)
                        kind == "Commit" && last.isNotEmpty() -> CommitView(repo, last)
                        kind == "Release" && last.toLongOrNull() != null -> ReleaseView(repo, last.toLong())
                        kind == "CheckSuite" -> RunList(repo)
                        else -> Repo(repo)
                    },
                )
                if (unread) app.act { read() }
            }
        }
    }
}

@Composable
private fun SearchPage(bar: @Composable () -> Unit) {
    val app = LocalApp.current
    val text = keep("searchText") { TextFieldState() }
    var kind by keep("searchKind") { mutableStateOf("Repos") }
    var asked by keep("searchAsked") { mutableStateOf("") }
    val header = @Composable {
        Column {
            Finder(text, "Search GitHub") { asked = text.text.trim().toString() }
            Chips(listOf("Repos", "Code", "Issues", "Pull requests", "Discussions", "People"), kind) { kind = it }
        }
    }
    Page("Search", bottom = bar) { padding ->
        if (asked.isEmpty()) Column(Modifier.padding(padding).padding(16.dp, 8.dp)) { header() }
        else {
            val pages = keep("search:$kind:$asked") {
                val (type, words) = when (kind) { "Repos" -> "repositories" to asked; "Code" -> "code" to asked; "Issues" -> "issues" to "is:issue $asked"; "Pull requests" -> "issues" to "is:pr $asked"; else -> "users" to asked }
                if (kind == "Discussions") findDiscussions(app, asked)
                else Pages(app) { app.api!!.get("/search/$type?q=${q(words)}&per_page=${Pages.SIZE}&page=$it").obj.list("items") }
            }
            PagedList(pages, "Nothing found.", Modifier.padding(padding), header) { hit, pos ->
                when (kind) {
                    "Repos" -> RepoRow(hit, pos)
                    "Code" -> {
                        val repo = hit.need("repository").text("full_name")
                        Item(hit.text("path"), repo, FileIcon, pos) { app.open(FileView(repo, "HEAD", hit.text("path"))) }
                    }
                    "Discussions" -> DiscussionRow(hit, pos, true)
                    "Issues", "Pull requests" -> IssueRow(hit.text("repository_url").substringAfter("/repos/"), hit, pos, true)
                    else -> PersonRow(hit, null, pos)
                }
            }
        }
    }
}

@Composable
private fun You(bar: @Composable () -> Unit) {
    val app = LocalApp.current
    val load = keep("you") { Load(app) { app.api!!.get("/user").obj } }
    Page("You", app.me.ifEmpty { null }, bottom = bar) { padding ->
        Loaded(load, Modifier.padding(padding)) { me ->
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 32.dp)) {
                fun edit(title: String, key: String, lines: Int = 1): @Composable (Pos) -> Unit = {
                    Item(title, me.str(key) ?: "Empty", Icons.Rounded.Edit, it) {
                        app.form = Form(title, fields = listOf(TextInput(title, me.str(key).orEmpty(), lines))) { a ->
                            load.value = app.api!!.patch("/user", json(key to a.text(0))).obj
                        }
                    }
                }
                val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { if (it != null) app.open(ChangePicture(it.toString())) }
                Column(Modifier.fillMaxWidth().padding(top = 8.dp), Arrangement.spacedBy(12.dp), Alignment.CenterHorizontally) {
                    Avatar(me.text("login"), me.str("avatar_url"), 112.dp, app.picture)
                    FilledTonalButton({ pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }) { Text("Change picture") }
                }
                val login = me.text("login")
                val year = keep("year") { Load(app) { app.api!!.graph(Queries.USER, "login" to login).need("user").need("contributionsCollection").need("contributionCalendar") } }.value
                if (year != null) Box(Modifier.padding(16.dp, 20.dp, 16.dp, 0.dp)) { Contributions(year) }
                Group(
                    "People",
                    { Item("Followers", icon = Icons.Rounded.Person, pos = it, trailing = number(me.optInt("followers"))) { app.open(followers(login)) } },
                    { Item("Following", icon = Icons.Rounded.Person, pos = it, trailing = number(me.optInt("following"))) { app.open(following(login)) } },
                    { Item("Organizations", icon = OrganizationIcon, pos = it) { app.open(organizations(app, login)) } },
                )
                Group(
                    "Your work",
                    { Item("Commits", icon = HistoryIcon, pos = it) { app.open(MyCommits) } },
                    { Item("Issues", icon = DotIcon, pos = it) { app.open(MyIssues(false)) } },
                    { Item("Pull requests", icon = PullIcon, pos = it) { app.open(MyIssues(true)) } },
                    { Item("Discussions", icon = TalkIcon, pos = it) { app.open(MyDiscussions) } },
                )
                Group(
                    "Yours",
                    { Item("Starred repos", icon = Icons.Rounded.Star, pos = it) { app.open(Stars(login)) } },
                    { Item("Watched repos", icon = EyeIcon, pos = it) { app.open(RepoPages("Watching", "/user/subscriptions")) } },
                    { Item("Gists", icon = FileIcon, pos = it) { app.open(Gists) } },
                    { Item("Public profile", icon = Icons.Rounded.Person, pos = it) { app.open(UserView(login)) } },
                )
                Group("Profile, visible to everyone", edit("Name", "name"), edit("Bio", "bio", 3), edit("Website", "blog"), edit("Company", "company"), edit("Location", "location"))
                Group(
                    "App",
                    { Item("Open GitHub links here", "Instead of the GitHub app or the browser", LinkIcon, it) { app.open(Links) } },
                    {
                        Item("Sign out", "Removes the token from this phone", Icons.AutoMirrored.Rounded.ExitToApp, it) {
                            app.form = Form("Sign out?", "The token is removed from this phone.", ok = "Sign out") { app.signOut() }
                        }
                    },
                )
            }
        }
    }
}

@Composable
fun RepoPagesScreen(screen: RepoPages) {
    val app = LocalApp.current
    val pages = keep("pages") { Pages(app) { app.api!!.get("${screen.address}?per_page=${Pages.SIZE}&page=$it").arr.objects() } }
    Page(screen.title) { padding -> PagedList(pages, "Nothing here yet.", Modifier.padding(padding)) { repo, pos -> RepoRow(repo, pos) } }
}

@Composable
fun GistListScreen(login: String? = null) {
    val app = LocalApp.current
    val own = login == null || login == app.me
    val address = if (own) "/gists" else path("/users/", login) + "/gists"
    val pages = keep("pages") { Pages(app) { app.api!!.get("$address?per_page=${Pages.SIZE}&page=$it").arr.objects() } }
    Page("Gists", login, fab = {
        if (own) ExtendedFloatingActionButton({
            app.form = Form(
                "New gist", fields = listOf(TextInput("File name", required = true), TextInput("Text", lines = 6, required = true), TextInput("About"), Check("Public", false)), ok = "Create",
            ) { a ->
                app.api!!.post("/gists", json("description" to a.text(2), "public" to a.checked(3), "files" to json(a.text(0) to json("content" to a[1]))))
                pages.reload()
            }
        }) { Icon(Icons.Rounded.Add, null); Text("New gist", Modifier.padding(start = 12.dp)) }
    }) { padding ->
        PagedList(pages, "No gists yet.", Modifier.padding(padding)) { gist, pos ->
            val name = gist.need("files").keys().asSequence().firstOrNull() ?: "Empty"
            Item(gist.str("description") ?: name, "$name · ${ago(gist.str("updated_at"))}", FileIcon, pos, badge = { Badge(if (gist.optBoolean("public")) "Public" else "Secret") }) {
                app.open(GistView(gist.text("id")))
            }
        }
    }
}

@Composable
fun GistScreen(screen: GistView) {
    val app = LocalApp.current
    val address = path("/gists/", screen.id)
    val load = keep("load") { Load(app) { app.api!!.get(address).obj } }
    Page("Gist", load.value?.str("description"), flat = true, actions = {
        val gist = load.value
        if (gist?.at("owner")?.str("login") == app.me) IconButton({
            app.form = Form("Delete this gist?", ok = "Delete", danger = true) { app.api!!.delete(address); app.backAndReload() }
        }) { Icon(Icons.Rounded.Delete, "Delete") }
    }) { padding ->
        Loaded(load, Modifier.padding(padding)) { gist ->
            val files = gist.need("files").let { all -> all.keys().asSequence().map { all.getJSONObject(it) }.toList() }
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 48.dp)) {
                files.forEach { file ->
                    val name = file.text("filename")
                    val content = file.optString("content")
                    Group(null, {
                        Item(name, size(file.optLong("size")), Icons.AutoMirrored.Rounded.List, it, trailing = {
                            if (gist.at("owner")?.str("login") == app.me && !file.optBoolean("truncated")) IconButton({
                                app.form = Form(name, fields = listOf(TextInput("Text", content, 8))) { a ->
                                    load.value = app.api!!.patch(address, json("files" to json(name to json("content" to a[0])))).obj
                                }
                            }) { Icon(Icons.Rounded.Edit, "Edit $name") }
                        })
                    })
                    Box(Modifier.padding(20.dp, 10.dp)) { Text(content, style = CodeStyle) }
                }
            }
        }
    }
}
