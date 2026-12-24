package dev.repos.client

import java.time.format.FormatStyle
import java.time.format.DateTimeFormatter
import java.time.LocalDate
import androidx.compose.material3.IconButton
import androidx.compose.material3.Icon
import androidx.compose.material.icons.rounded.Close
import androidx.compose.runtime.key
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTapGestures
import java.time.ZoneOffset
import java.time.Instant
import androidx.compose.runtime.remember
import androidx.compose.runtime.SideEffect
import androidx.compose.material3.TextButton
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DropdownMenu
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import org.json.JSONObject

/** A profile's followers and the like all come from GitHub in the same shape, so they share these pages. */
fun followers(login: String) = PeopleList("Followers", login, path("/users/", login) + "/followers")
fun following(login: String) = PeopleList("Following", login, path("/users/", login) + "/following")

/** The person's own list also has the organizations that they keep private. */
fun organizations(app: AppState, login: String) = PeopleList("Organizations", login, if (login == app.me) "/user/orgs" else path("/users/", login) + "/orgs")

@Composable
fun PeopleListScreen(screen: PeopleList) {
    val app = LocalApp.current
    val pages = keep("pages") {
        Pages(app) { page ->
            val answer = app.api!!.get("${screen.address}?per_page=${Pages.SIZE}&page=$page")
            // GitHub answers with nothing at all for the contributors of an empty repo.
            if (answer.bytes.isEmpty()) emptyList() else answer.arr.objects()
        }
    }
    Page(screen.title, screen.about) { padding ->
        PagedList(pages, "Nobody here yet.", Modifier.padding(padding)) { person, pos ->
            PersonRow(person, if (person.has("contributions")) count(person.optInt("contributions"), "commit") else person.str("description"), pos)
        }
    }
}

@Composable
fun StarsScreen(screen: Stars) {
    val app = LocalApp.current
    var order by keep("order") { mutableStateOf("Recently starred") }
    val pages = keep("pages$order") {
        val address = if (screen.login == app.me) "/user/starred" else path("/users/", screen.login) + "/starred"
        val sort = if (order == "Recently starred") "created" else "updated"
        Pages(app) { app.api!!.get("$address?sort=$sort&per_page=${Pages.SIZE}&page=$it").arr.objects() }
    }
    Page("Stars", screen.login) { padding ->
        PagedList(pages, "No stars yet.", Modifier.padding(padding), { Chips(listOf("Recently starred", "Recently active"), order) { order = it } }) { repo, pos -> RepoRow(repo, pos) }
    }
}

/** Turns a pinned repo into the shape that REST uses. */
private fun flat(repo: JSONObject): JSONObject = repo.put("language", repo.at("primaryLanguage")?.str("name")).put("default_branch", repo.at("defaultBranchRef")?.str("name"))

@Composable
fun UserScreen(screen: UserView) {
    val app = LocalApp.current
    val entry = LocalEntry.current
    val address = path("/users/", screen.login)
    val load = keep("load") {
        Load(app) {
            val user = app.api!!.get(address).obj
            if (user.str("type") == "User" && screen.login != app.me) user.put("following_them", app.api!!.exists("/user/following/" + path(screen.login)))
            user
        }
    }
    val pages = keep("pages") { Pages(app) {
            // The address for people leaves out the private repos of an organization.
            val user = load.value ?: app.api!!.get(address).obj
            val list = if (user.str("type") == "Organization") path("/orgs/", screen.login) else address
            app.api!!.get("$list/repos?sort=pushed&per_page=${Pages.SIZE}&page=$it").arr.objects()
        } }
    Page(screen.login, load.value?.str("name")) { padding ->
        PagedList(pages, "No public repos.", Modifier.padding(padding), {
            val user = load.value
            if (user != null) Column(Modifier.padding(bottom = 16.dp), Arrangement.spacedBy(16.dp)) { Profile(user, screen.login, load::reload) }
            else load.error?.let { Message(it, load::reload) }
        }, entry::reload) { repo, pos -> RepoRow(repo, pos) }
    }
}

@Composable
private fun Profile(user: JSONObject, login: String, reload: () -> Unit) {
    val app = LocalApp.current
    val context = LocalContext.current
    val person = user.str("type") != "Organization"
    // This part is extra. The profile is shown without waiting for it, and stays useful if it fails.
    val more = keep("more") {
        Load(app) {
            if (person) app.api!!.graph(Queries.USER, "login" to login).need("user").put("has_readme", app.api!!.exists(path("/repos/", login, "/", login) + "/contents/README.md"))
            else app.api!!.graph(Queries.ORGANIZATION, "login" to login).need("organization")
        }
    }.value

    Column(Modifier.padding(horizontal = 4.dp), Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth().padding(bottom = 6.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Avatar(login, user.str("avatar_url"), 88.dp, app.picture.takeIf { login == app.me })
            if (user.has("following_them")) {
                val follows = user.optBoolean("following_them")
                Button({
                    app.act {
                        val target = "/user/following/" + path(login)
                        if (follows) app.api!!.delete(target) else app.api!!.put(target)
                        reload()
                    }
                }) { Text(if (follows) "Unfollow" else "Follow") }
            }
        }
        user.str("bio")?.let { Text(it) }
        more?.at("status")?.str("message")?.let { Small(it) }
        listOfNotNull(user.str("company"), user.str("location")).joinToString(" · ").takeIf { it.isNotEmpty() }?.let { Small(it) }
    }

    Group(
        null,
        if (person) ({ Item("Followers", icon = Icons.Rounded.Person, pos = it, trailing = number(user.optInt("followers"))) { app.open(followers(login)) } }) else null,
        if (person) ({ Item("Following", icon = Icons.Rounded.Person, pos = it, trailing = number(user.optInt("following"))) { app.open(following(login)) } }) else null,
        if (person) ({ Item("Stars", icon = Icons.Rounded.Star, pos = it, trailing = more?.let { m -> number(m.need("starredRepositories").optInt("totalCount")) }) { app.open(Stars(login)) } }) else null,
        if (person) ({ Item("Organizations", icon = OrganizationIcon, pos = it) { app.open(organizations(app, login)) } }) else null,
        if (person) null else ({ Item("Members", icon = Icons.Rounded.Person, pos = it) { app.open(PeopleList("Members", login, path("/orgs/", login) + "/members")) } }),
        if (user.optInt("public_gists") > 0) ({ Item("Gists", icon = FileIcon, pos = it, trailing = number(user.optInt("public_gists"))) { app.open(UserGists(login)) } }) else null,
        if (more?.optBoolean("has_readme") == true) ({ Item("About me", "Their README", Icons.Rounded.Info, it) { app.open(FileView("$login/$login", "HEAD", "README.md")) } }) else null,
        user.str("blog")?.let { site -> { Item("Website", site, LinkIcon, it) { context.browse(web(site)) } } },
        inset = 0.dp,
    )
    if (person) Activity(login)
    val pinned = more?.at("pinnedItems")?.list("nodes").orEmpty().filter { it.has("full_name") }.map(::flat)
    if (pinned.isNotEmpty()) Group("Pinned", *pinned.map<JSONObject, @Composable (Pos) -> Unit> { repo -> { RepoRow(repo, it) } }.toTypedArray(), inset = 0.dp)
    Text("Repos", Modifier.padding(horizontal = 4.dp), color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleSmall)
}

private val Spans = listOf("Last year" to 12L, "Last 6 months" to 6L, "Last 3 months" to 3L, "Last month" to 1L)

/** What someone did in a period of time: the squares, and below them how much of it went where. */
@Composable
fun Activity(login: String) {
    val app = LocalApp.current
    var span by keep("span") { mutableStateOf(Spans[0].first) }
    var all by keep("allRepos") { mutableStateOf(false) }

    // the picked square as 2026-12-24, empty when none is
    var day by keep("day") { mutableStateOf("") }
    val load = keep("activity$span") {
        Load(app) {
            val months = Spans.firstOrNull { it.first == span }?.second
            val now = Instant.now().atOffset(ZoneOffset.UTC)
            // anything that is not one of the spans is a calendar year
            val (from, to) = if (months != null) "${now.minusMonths(months).plusDays(1).toInstant()}" to "${now.toInstant()}" else "$span-01-01T00:00:00Z" to "$span-12-31T23:59:59Z"
            app.api!!.graph(Queries.CONTRIBUTIONS, "login" to login, "from" to from, "to" to to).need("user").need("contributionsCollection")
        }
    }
    val scheme = MaterialTheme.colorScheme
    // The last answer stays until the new one is there, so that the page does not jump.
    var shown by keep("shownActivity") { mutableStateOf<JSONObject?>(null) }
    load.value?.let { if (shown !== it) SideEffect { shown = it } }
    val done = load.value ?: shown
    val repos = done?.list("commitContributionsByRepository").orEmpty().sortedByDescending { it.need("contributions").optInt("totalCount") }
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Surface(Modifier.fillMaxWidth(), if (repos.isEmpty() && day.isEmpty()) RoundedCornerShape(20.dp) else RoundedCornerShape(20.dp, 20.dp, 4.dp, 4.dp), scheme.surfaceBright) {
            Column(Modifier.padding(16.dp, 8.dp, 16.dp, 16.dp), Arrangement.spacedBy(8.dp)) {
                Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                    Text(done?.at("contributionCalendar")?.let { count(it.optInt("totalContributions"), "contribution") } ?: "Contributions", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    val years = done?.optJSONArray("contributionYears")?.let { y -> (0 until y.length()).map { "${y.optInt(it)}" } }.orEmpty()
                    Picker(span, Spans.map { it.first } + years) { span = it; all = false; day = "" }
                }
                done?.at("contributionCalendar")?.let { calendar -> Squares(calendar, day) { day = if (it == day) "" else it } }
                val other = listOfNotNull(
                    done?.optInt("totalPullRequestContributions")?.takeIf { it > 0 }?.let { count(it, "pull request") }, done?.optInt("totalPullRequestReviewContributions")?.takeIf { it > 0 }?.let { count(it, "review") },
                    done?.optInt("totalIssueContributions")?.takeIf { it > 0 }?.let { count(it, "issue") },
                )
                if (day.isNotEmpty()) DayTitle(day, done) { day = "" }
                else if (other.isNotEmpty()) Small("Also " + other.joinToString(" · "))
                load.error?.let { Message(it, load::reload) }
            }
        }
        if (day.isNotEmpty()) {
            key(day) { DayRows(login, day) }
            return@Column
        }
        val rows = if (all) repos else repos.take(5)
        val total = rows.size + 1 + if (repos.size > rows.size) 1 else 0
        rows.forEachIndexed { i, one ->
            val repo = one.need("repository")
            val name = repo.text("full_name")
            Item(name, count(one.need("contributions").optInt("totalCount"), "commit"), pos = Pos(i + 1, total), face = Face(repo.at("owner"))) { app.open(Commits(name, "", author = login)) }
        }
        if (repos.size > rows.size) Item("Show ${repos.size - rows.size} more repos", icon = HistoryIcon, pos = Pos(total - 1, total)) { all = true }
    }
}

/** A small button that opens a list to choose one thing from. */
@Composable
private fun Picker(value: String, options: List<String>, set: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        TextButton({ open = true }) { Text("$value ▾") }
        DropdownMenu(open, { open = false }, shape = MaterialTheme.shapes.large) { options.forEach { DropdownMenuItem({ Text(it) }, { open = false; set(it) }) } }
    }
}

@Composable
private fun DayTitle(day: String, activity: JSONObject?, close: () -> Unit) {
    val days = activity?.at("contributionCalendar")?.list("weeks").orEmpty().flatMap { it.list("contributionDays") }
    val total = days.firstOrNull { it.text("date") == day }?.optInt("contributionCount") ?: 0
    val name = LocalDate.parse(day).format(DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL))

    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(name, style = MaterialTheme.typography.titleSmall)
            Small(if (total == 0) "Nothing on this day" else count(total, "contribution"))
        }

        IconButton(close) { Icon(Icons.Rounded.Close, "Show everything again") }
    }
}

// what someone did on one day, and where. every row opens it
@Composable
private fun DayRows(login: String, day: String) {
    val app = LocalApp.current
    val load = keep("day$day") {
        Load(app) {
            app.github.graph(Queries.DAY, "login" to login, "from" to "${day}T00:00:00Z", "to" to "${day}T23:59:59Z")
                .need("user").need("contributionsCollection")
        }
    }

    load.error?.let { Message(it, load::reload) }

    val done = load.value

    if (done == null) {
        if (load.error == null) Spinner()

        return
    }

    val rows = mutableListOf<@Composable (Pos) -> Unit>()

    for (entry in done.list("commitContributionsByRepository")) {
        val repo = entry.need("repository")
        val name = repo.text("full_name")
        val commits = count(entry.need("contributions").optInt("totalCount"), "commit")

        rows += { pos ->
            Item(name, commits, pos = pos, face = Face(repo.at("owner"))) { app.open(Commits(name, "", author = login, day = day)) }
        }
    }

    fun add(key: String, inside: String, what: String, icon: ImageVector) {
        for (node in done.need(key).list("nodes")) {
            val post = node.need(inside)
            val repo = post.need("repository").text("full_name")
            val number = post.optInt("number")

            rows += { pos ->
                Item(post.text("title"), "$what $repo#$number", icon, pos) { app.open(IssueView(repo, number, inside == "pullRequest")) }
            }
        }
    }

    add("pullRequestContributions", "pullRequest", "Opened", PullIcon)
    add("pullRequestReviewContributions", "pullRequest", "Reviewed", EyeIcon)
    add("issueContributions", "issue", "Opened", DotIcon)

    // GitHub only says how many these are
    val hidden = done.optInt("restrictedContributionsCount")

    if (hidden > 0) rows += { pos -> Item("$hidden more in private repos", pos = pos) }

    // the card with the squares is the first of this group
    rows.forEachIndexed { index, row -> row(Pos(index + 1, rows.size + 1)) }
}

/** The small squares, one column for each week. It starts scrolled to the newest one. */
@Composable
private fun Squares(calendar: JSONObject, picked: String, pick: (String) -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val choose by rememberUpdatedState(pick)
    val weeks = calendar.list("weeks").map { it.list("contributionDays") }
    Row(Modifier.horizontalScroll(rememberScrollState(Int.MAX_VALUE))) {
        Canvas(
            Modifier.size((weeks.size * 13).dp, (7 * 13).dp).pointerInput(calendar) {
                detectTapGestures { place ->
                    val step = 13.dp.toPx()
                    val week = weeks.getOrNull((place.x / step).toInt())
                    // the first and the last week can be shorter
                    val day = week?.firstOrNull { it.optInt("weekday") == (place.y / step).toInt() }
                    if (day != null) choose(day.text("date"))
                }
            }.semantics { contentDescription = "Contributions by day" },
        ) {
            val step = 13.dp.toPx()
            val side = 10.dp.toPx()
            weeks.forEachIndexed { x, days ->
                days.forEach { day ->
                    val color = when (day.str("contributionLevel")) {
                        "FIRST_QUARTILE" -> scheme.primary.copy(alpha = .3f)
                        "SECOND_QUARTILE" -> scheme.primary.copy(alpha = .5f)
                        "THIRD_QUARTILE" -> scheme.primary.copy(alpha = .75f)
                        "FOURTH_QUARTILE" -> scheme.primary
                        else -> scheme.surfaceContainerHighest
                    }
                    drawRoundRect(color, Offset(x * step, day.optInt("weekday") * step), Size(side, side), CornerRadius(3.dp.toPx()))
                    if (picked.isNotEmpty() && day.text("date") == picked) {
                        val corner = Offset(x * step, day.optInt("weekday") * step)
                        drawRoundRect(scheme.onSurface, corner, Size(side, side), CornerRadius(3.dp.toPx()), Stroke(2.dp.toPx()))
                    }
                }
            }
        }
    }
}
