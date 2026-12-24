package dev.repos.client

import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.Box
import android.util.Base64
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import org.json.JSONArray
import org.json.JSONObject

@Composable
fun RepoList(bar: @Composable () -> Unit) {
    val app = LocalApp.current
    val load = keep("load") { Load(app) { app.loadRepos() } }
    val filter = keep("filter") { TextFieldState() }
    Page(
        "Repos", app.me.ifEmpty { null },
        bottom = bar,
        fab = {
            ExtendedFloatingActionButton({ app.form = newRepo(app) }) {
                Icon(Icons.Rounded.Add, null)
                Text("New repo", Modifier.padding(start = 12.dp))
            }
        },
    ) { padding ->
        Loaded(load, Modifier.padding(padding)) {
            val text = filter.text.trim()
            val shown = app.ownRepos().filter { text.isBlank() || it.text("full_name").contains(text, true) }
                .sortedByDescending { it.str("pushed_at") ?: it.str("created_at") }
            val state = keep("scroll") { LazyListState() }
            // A search shows one plain list, where dragging would have no meaning.
            if (text.isBlank()) PinnedList(shown, state) { Finder(filter, "Find a repo") }
            else LazyColumn(
                Modifier.fillMaxSize(), keep("searchScroll") { LazyListState() }, ListPadding,
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                item {
                    Finder(filter, "Find a repo")
                }
                itemsIndexed(shown, key = { _, it -> it.optLong("id") }) { i, repo -> RepoRow(repo, Pos(i, shown.size)) }
                if (shown.isEmpty()) item { Message(if (text.isBlank()) "No repos yet." else "Nothing found.") }
            }
        }
    }
}

@Composable
fun RepoRow(repo: JSONObject, pos: Pos, still: Boolean = false) {
    val app = LocalApp.current
    val full = repo.text("full_name")
    Item(
        if (repo.at("owner")?.str("login") == app.me) repo.text("name") else full,
        listOfNotNull(repo.str("description"), listOfNotNull(repo.str("language"), repo.optInt("stargazers_count").takeIf { it > 0 }?.let { "★ ${short(it)}" }, ago(repo.str("pushed_at")).ifEmpty { null }).joinToString(" · ").ifEmpty { null })
            .joinToString("\n").ifEmpty { null },
        pos = pos,
        face = if (repo.at("owner")?.str("login") == app.me) null else Face(repo.at("owner")),
        badge = {
            when {
                repo.optBoolean("archived") -> Badge("Archived")
                repo.optBoolean("private") -> Badge("Private")
                else -> Badge("Public", MaterialTheme.colorScheme.tertiary)
            }
        },
    ) { if (!still) { app.remember(repo); app.open(Repo(full)) } }
}

private fun newRepo(app: AppState) = Form(
    "New repo",
    fields = listOf(
        TextInput("Name", required = true), TextInput("About"), Check("Private", true), Check("Start with a README", true),
    ),
    ok = "Create",
) {
    val made = app.api!!.post("/user/repos", json("name" to it.text(0), "description" to it.text(1), "private" to it.checked(2), "auto_init" to it.checked(3))).obj
    app.open(Repo(app.remember(made)))
}

fun stargazers(repo: String) = PeopleList("Stargazers", repo, path("/repos/", repo) + "/stargazers")
fun watchers(repo: String) = PeopleList("Watchers", repo, path("/repos/", repo) + "/subscribers")
fun contributors(repo: String) = PeopleList("Contributors", repo, path("/repos/", repo) + "/contributors")
fun forks(repo: String) = RepoPages("Forks", path("/repos/", repo) + "/forks")

@Composable
fun RepoScreen(screen: Repo) {
    val app = LocalApp.current
    val context = LocalContext.current
    val entry = LocalEntry.current
    val address = path("/repos/", screen.name)
    val load = keep("load") { Load(app) { app.api!!.get(address).obj.also { app.remember(it) } } }
    val repo = app.repos[screen.name]
    val star = keep("star") { Load(app) { app.api!!.exists("/user/starred" + path("/", screen.name)) } }
    val watch = keep("watch") { Load(app) { app.api!!.exists("$address/subscription") } }
    val languages = keep("languages") { Load(app) { shares(app.api!!.graphRepo(Queries.LANGUAGES, screen.name).need("languages")) } }
    val readme = keep("readme") {
        val fresh = Load(app) {
            val html = try { app.github.get("$address/readme", Api.HTML).text } catch (e: ApiError) { if (e.code == 404) "" else throw e }

            app.readmes.save(screen.name, html)

            html
        }

        // the one from the last visit is there at once, and is replaced when it has changed
        fresh.value = app.readmes.load(screen.name)

        fresh
    }
    val download = rememberDownload()
    Page(screen.name.substringAfter('/'), screen.name.substringBefore('/'), actions = {
        val pinned = screen.name in app.pins.names
        IconButton({
            app.pins.toggle(screen.name)
            app.toast(if (pinned) "Not pinned any more" else "Pinned to your Repos page")
        }) { Icon(PinIcon, if (pinned) "Unpin" else "Pin", tint = if (pinned) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline) }
        val starred = star.value
        if (starred != null) IconButton({
            app.act {
                val target = "/user/starred" + path("/", screen.name)
                if (starred) app.api!!.delete(target) else app.api!!.put(target)
                star.value = !starred
                // The number on this page and any open list of stars would otherwise be out of date.
                load.reload()
                app.stack.filter { it.screen is Stars }.forEach { it.reload() }
            }
        }) { Icon(Icons.Rounded.Star, if (starred) "Remove star" else "Star", tint = if (starred) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline) }
        if (repo != null) Menu(
            watch.value?.let { watching ->
                (if (watching) "Stop watching" else "Watch") to {
                    app.act {
                        if (watching) app.api!!.delete("$address/subscription") else app.api!!.put("$address/subscription", json("subscribed" to true))
                        watch.value = !watching
                        load.reload()
                    }
                }
            },
            "Download as zip" to { download(repo.text("name") + ".zip", "$address/zipball", Api.JSON) },
            "Fork" to {
                app.form = Form("Fork ${repo.text("name")}?", "This makes your own copy.", listOf(TextInput("Name", repo.text("name"), required = true)), "Fork") { a ->
                    app.open(Repo(app.remember(app.api!!.post("$address/forks", json("name" to a.text(0))).obj)))
                }
            },
            if (repo.optBoolean("fork") && repo.at("permissions")?.optBoolean("push") == true) "Sync fork" to {
                app.act {
                    val branch = repo.text("default_branch")
                    app.toast(app.api!!.post("$address/merge-upstream", json("branch" to branch)).obj.str("message") ?: "$branch is up to date")
                    entry.reload()
                }
            } else null,
            "Owner" to { app.open(UserView(screen.name.substringBefore('/'))) },
        )
    }) { padding ->
        if (repo == null) Loaded(load, Modifier.padding(padding)) {}
        else Refreshable(load.loading && load.value != null, entry::reload, Modifier.padding(padding)) {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 32.dp), Arrangement.spacedBy(12.dp)) {
                Column(Modifier.padding(20.dp, 0.dp), Arrangement.spacedBy(6.dp)) {
                    repo.str("description")?.let { Text(it, style = MaterialTheme.typography.bodyLarge) }
                    repo.optJSONArray("topics")?.strings().orEmpty().takeIf { it.isNotEmpty() }?.let { Small(it.joinToString(" · ")) }
                    repo.at("license")?.str("name")?.let { Small(it) }
                    languages.value?.takeIf { it.isNotEmpty() }?.let { LanguageBar(it) }
                }
                load.error?.let { Message(it, load::reload) }
                val branch = repo.str("default_branch") ?: "main"
                Group(
                    null,
                    { Item("Files", icon = FolderIcon, pos = it) { app.open(Folder(screen.name, branch, "")) } },
                    { Item("Commits", icon = HistoryIcon, pos = it) { app.open(Commits(screen.name, branch)) } },
                    { Item("Branches", icon = BranchIcon, pos = it) { app.open(Branches(screen.name)) } },
                    { Item("Tags", icon = TagIcon, pos = it) { app.open(Tags(screen.name)) } },
                )
                Group(
                    null,
                    if (repo.optBoolean("has_issues", true)) ({ Item("Issues", icon = DotIcon, pos = it) { app.open(IssueList(screen.name, false)) } }) else null,
                    { Item("Pull requests", icon = PullIcon, pos = it) { app.open(IssueList(screen.name, true)) } },
                    if (repo.optBoolean("has_discussions")) ({ Item("Discussions", icon = TalkIcon, pos = it) { app.open(DiscussionList(screen.name)) } }) else null,
                    { Item("Actions", icon = Icons.Rounded.PlayArrow, pos = it) { app.open(RunList(screen.name)) } },
                    { Item("Releases", icon = DownloadIcon, pos = it) { app.open(ReleaseList(screen.name)) } },
                )
                Group(
                    null,
                    { Item("Stars", icon = Icons.Rounded.Star, pos = it, trailing = number(repo.optInt("stargazers_count"))) { app.open(stargazers(screen.name)) } },
                    { Item("Forks", icon = ForkIcon, pos = it, trailing = number(repo.optInt("forks_count"))) { app.open(forks(screen.name)) } },
                    // Only the full answer has the real number. In lists GitHub repeats the stars under this name.
                    { Item("Watchers", icon = EyeIcon, pos = it, trailing = if (repo.has("subscribers_count")) number(repo.optInt("subscribers_count")) else null) { app.open(watchers(screen.name)) } },
                    { Item("Contributors", icon = Icons.Rounded.Person, pos = it) { app.open(contributors(screen.name)) } },
                    repo.at("parent")?.str("full_name")?.let { parent -> { Item("Forked from", parent, ForkIcon, it) { app.open(Repo(parent)) } } },
                    repo.str("homepage")?.let { site -> { Item("Website", site, LinkIcon, it) { context.browse(web(site)) } } },
                )
                Group(
                    null,
                    if (repo.at("permissions")?.optBoolean("push") == true) ({ Item("People", "Who can change this repo", Icons.Rounded.Person, it) { app.open(People(screen.name)) } }) else null,
                    if (repo.at("permissions")?.optBoolean("admin") == true) ({ Item("Settings", icon = Icons.Rounded.Settings, pos = it) { app.open(RepoOptions(screen.name)) } }) else null,
                )
                // Pictures in it are read from the main branch, whose name is only certain once the full answer is here.
                if (load.value != null || repo.has("default_branch")) readme.value?.takeIf { it.isNotEmpty() }?.let {
                    Surface(Modifier.padding(horizontal = 16.dp).fillMaxWidth(), RoundedCornerShape(20.dp), MaterialTheme.colorScheme.surfaceBright) {
                        Box {
                            HtmlView(it, screen.name, branch)
                            if (repo.need("permissions").optBoolean("push") && !repo.optBoolean("archived")) {
                                IconButton({ editReadme(app, screen.name, branch) }, Modifier.align(Alignment.TopEnd).padding(4.dp)) { Icon(Icons.Rounded.Edit, "Edit README", tint = MaterialTheme.colorScheme.onSurfaceVariant) }
                            }
                        }
                    }
                }
            }
        }
    }
}

// the page only has the README as HTML, so its text is asked for when it is needed
private fun editReadme(app: AppState, repo: String, branch: String) = app.act {
    val file = app.github.get(path("/repos/", repo) + "/readme").obj
    val text = decode(Base64.decode(file.text("content"), Base64.DEFAULT)) ?: throw ApiError(0, "This README is not a text file.")

    app.open(Editor(repo, branch, file.text("path"), file.text("sha"), text))
}

@Composable
fun TagsScreen(screen: Tags) {
    val app = LocalApp.current
    val pages = keep("pages") { Pages(app) { app.api!!.get("${path("/repos/", screen.repo)}/tags?per_page=${Pages.SIZE}&page=$it").arr.objects() } }
    Page("Tags", screen.repo) { padding ->
        PagedList(pages, "No tags yet.", Modifier.padding(padding)) { tag, pos ->
            Item(tag.text("name"), tag.need("commit").text("sha").take(7), TagIcon, pos) { app.open(Folder(screen.repo, tag.text("name"), "")) }
        }
    }
}

@Composable
fun RepoOptionsScreen(screen: RepoOptions) {
    val app = LocalApp.current
    val repo = app.repos[screen.repo]
    Page("Settings", screen.repo) { padding ->
        // It is gone for a moment while a deleted or renamed repo closes.
        if (repo != null) Column(Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 32.dp)) { RepoSettings(app, repo, path("/repos/", screen.repo)) }
    }
}

@Composable
private fun RepoSettings(app: AppState, repo: JSONObject, address: String) {
    val name = repo.text("name")
    val private = repo.optBoolean("private")
    val archived = repo.optBoolean("archived")
    suspend fun save(vararg change: Pair<String, Any?>) { app.remember(app.api!!.patch(address, json(*change)).obj) }

    fun text(title: String, key: String, lines: Int = 1) {
        app.form = Form(title, fields = listOf(TextInput(title, repo.str(key).orEmpty(), lines))) { save(key to it.text(0)) }
    }

    Group(
        null,
        {
            val flip = {
                app.form = if (private) Form(
                    "Make $name public?", "Anyone will be able to see its files and all of its history.", ok = "Make public", danger = true,
                ) { save("private" to false) }
                else Form(
                    "Make $name private?", "Only you and people you invite will see it. Stars and watchers from others are lost.", ok = "Make private",
                ) { save("private" to true) }
            }
            Item(
                "Private", if (private) "Only you and people you invite" else "Anyone can see this repo", Icons.Rounded.Lock, it,
                trailing = { Switch(private, { flip() }) }, onClick = flip,
            )
        },
        { Item("About", repo.str("description") ?: "Empty", Icons.Rounded.Info, it) { text("About", "description", 3) } },
        {
            Item("Name", name, Icons.Rounded.Edit, it) {
                app.form = Form("Rename", "The old address will forward to the new one.", listOf(TextInput("Name", name, required = true)), "Rename") { answer ->
                    val old = repo.text("full_name")
                    val changed = app.api!!.patch(address, json("name" to answer.text(0))).obj
                    app.repos.remove(old)
                    app.pins.rename(old, changed.text("full_name"))
                    app.home()
                    app.open(Repo(app.remember(changed)))
                }
            }
        },
        { Item("Website", repo.str("homepage") ?: "Empty", Icons.Rounded.Home, it) { text("Website", "homepage") } },
        {
            val topics = repo.optJSONArray("topics")?.strings().orEmpty()
            Item("Topics", topics.joinToString().ifEmpty { "Empty" }, TagIcon, it) {
                app.form = Form("Topics", "Separate them with spaces.", listOf(TextInput("Topics", topics.joinToString(" ")))) { answer ->
                    val names = answer.text(0).lowercase().split(Regex("[\\s,]+")).filter { t -> t.isNotEmpty() }
                    val saved = app.api!!.put("$address/topics", json("names" to JSONArray(names))).obj
                    app.remember(JSONObject(repo.toString()).put("topics", saved.getJSONArray("names")))
                }
            }
        },
        {
            Item("Default branch", repo.str("default_branch"), BranchIcon, it) {
                app.act {
                    val names = app.api!!.all("$address/branches").map { b -> b.text("name") }
                    app.form = Form("Default branch", fields = listOf(Choice("", repo.text("default_branch"), names))) { answer -> save("default_branch" to answer.text(0)) }
                }
            }
        },
        {
            Item("Features", listOf("has_issues" to "Issues", "has_discussions" to "Discussions", "has_wiki" to "Wiki", "has_projects" to "Projects")
                .filter { (k, _) -> repo.optBoolean(k) }.joinToString { (_, v) -> v }.ifEmpty { "All off" }, Icons.Rounded.Add, it) {
                app.form = Form(
                    "Features",
                    fields = listOf(Check("Issues", repo.optBoolean("has_issues")), Check("Wiki", repo.optBoolean("has_wiki")), Check("Projects", repo.optBoolean("has_projects")), Check("Discussions", repo.optBoolean("has_discussions"))),
                ) { a ->
                    // This one can't be changed together with the others.
                    val discussions = a.checked(3)
                    if (discussions != repo.optBoolean("has_discussions")) app.api!!.graph(Queries.SET_DISCUSSIONS, "id" to repo.text("node_id"), "on" to discussions)
                    save("has_issues" to a.checked(0), "has_wiki" to a.checked(1), "has_projects" to a.checked(2))
                }
            }
        },
    )
    Group(
        "Danger zone",
        {
            Item(if (archived) "Unarchive" else "Archive", if (archived) "Allow changes again" else "Make it read-only", ArchiveIcon, it) {
                app.form = Form(if (archived) "Unarchive $name?" else "Archive $name?", ok = if (archived) "Unarchive" else "Archive") { save("archived" to !archived) }
            }
        },
        {
            Item("Transfer", "Give it to another account", Icons.Rounded.Person, it, danger = true) {
                app.form = Form("Transfer $name?", "The other account must accept. You then lose control of it.", listOf(TextInput("New owner", required = true)), "Transfer", true) { a ->
                    app.api!!.post("$address/transfer", json("new_owner" to a.text(0)))
                    app.toast("Transfer requested")
                }
            }
        },
        {
            Item("Delete repo", icon = Icons.Rounded.Delete, pos = it, danger = true) {
                app.form = Form(
                    "Delete $name?", "The files, history, issues and settings of ${repo.text("full_name")} will be gone. This can't be undone here.",
                    ok = "Delete", danger = true,
                ) {
                    app.api!!.delete(address)
                    app.deleted += repo.optLong("id")
                    app.pins.rename(repo.text("full_name"), null)
                    app.home()
                    app.repos.remove(repo.text("full_name"))
                    app.toast("$name was deleted")
                }
            }
        },
    )
}

@Composable
fun BranchList(screen: Branches) {
    val app = LocalApp.current
    val address = path("/repos/", screen.repo)
    val main = app.repos[screen.repo]?.str("default_branch")
    val load = keep("load") { Load(app) { app.api!!.all("$address/branches") } }
    Page(
        "Branches", screen.repo,
        fab = {
            val names = load.value.orEmpty()
            if (names.isNotEmpty()) ExtendedFloatingActionButton({
                app.form = Form(
                    "New branch",
                    fields = listOf(TextInput("Name", required = true), Choice("Start from", main ?: names[0].text("name"), names.map { it.text("name") })),
                    ok = "Create",
                ) { a ->
                    val sha = names.first { it.text("name") == a.text(1) }.need("commit").text("sha")
                    app.api!!.post("$address/git/refs", json("ref" to "refs/heads/${a.text(0)}", "sha" to sha))
                    load.reload()
                }
            }) { Icon(Icons.Rounded.Add, null); Text("New branch", Modifier.padding(start = 12.dp)) }
        },
    ) { padding ->
        Loaded(load, Modifier.padding(padding)) { branches ->
            LazyColumn(Modifier.fillMaxSize(), contentPadding = ListPadding, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                itemsIndexed(branches) { i, branch ->
                    val name = branch.text("name")
                    Item(
                        name, icon = BranchIcon, pos = Pos(i, branches.size),
                        badge = { if (name == main) Badge("Default") else if (branch.optBoolean("protected")) Badge("Protected") },
                        trailing = {
                            if (name != main) IconButton({
                                app.form = Form("Delete branch $name?", ok = "Delete", danger = true) {
                                    app.api!!.delete("$address/git/refs/heads/" + path(name))
                                    load.reload()
                                }
                            }) { Icon(Icons.Rounded.Delete, "Delete $name") }
                        },
                    ) { app.open(Folder(screen.repo, name, "")) }
                }
                if (branches.isEmpty()) item { Message("No branches yet. This repo is empty.") }
            }
        }
    }
}
