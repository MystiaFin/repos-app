package dev.repos.client

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.io.IOException

private const val OFFICIAL = "com.github.android"
private val Gist = Regex("[0-9a-f]{20,}")
private val Sha = Regex("[0-9a-f]{40}")

/** First parts of github.com addresses that are pages of the website and not the name of an account. */
private val Website = setOf(
    "about", "account", "apps", "codespaces", "collections", "contact", "copilot", "customer-stories", "dashboard", "enterprise", "events", "explore", "features", "issues", "join", "login",
    "logout", "marketplace", "new", "notifications", "organizations", "password_reset", "pricing", "pulls", "search", "security", "session", "sessions", "settings", "signup", "site",
    "solutions", "sponsors", "topics", "trending", "user-attachments", "watching",
)

fun isGitHub(uri: Uri) = uri.scheme in setOf("https", "http") && uri.host?.lowercase() in setOf("github.com", "www.github.com", "gist.github.com")

/** Opens a GitHub address on the screen that shows the same thing, or calls [elsewhere] when the app has none. */
fun AppState.follow(uri: Uri, outside: Boolean = false, elsewhere: () -> Unit) {
    if (following) return
    following = true
    scope.launch {
        try {
            when (val screen = screenFor(uri)) {
                null -> elsewhere()
                Home -> home()
                else -> open(screen, outside)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            toast(failed(e))
        } finally {
            following = false
        }
    }
}

/** The github.com address of what a screen shows, or null when there is no such page. It is the opposite of [screenFor]. */
fun addressOf(screen: Screen): String? {
    val site = "https://github.com"
    fun repo(name: String, vararg rest: String) = site + path("/", name) + path(*rest)
    return when (screen) {
        is Repo -> repo(screen.name)
        is Branches -> repo(screen.repo, "/branches")
        is Tags -> repo(screen.repo, "/tags")
        is Commits -> if (screen.ref.isEmpty()) repo(screen.repo, "/commits") + (if (screen.author.isEmpty()) "" else "?author=${q(screen.author)}") else repo(screen.repo, "/commits/", screen.ref, if (screen.path.isEmpty()) "" else "/", screen.path)
        is Folder -> repo(screen.repo, "/tree/", screen.ref, if (screen.path.isEmpty()) "" else "/", screen.path)
        is FileView -> repo(screen.repo, "/blob/", screen.ref, "/", screen.path)
        is CommitView -> repo(screen.repo, "/commit/", screen.sha)
        is IssueList -> repo(screen.repo, if (screen.pulls) "/pulls" else "/issues")
        is IssueView -> repo(screen.repo, if (screen.pull) "/pull/" else "/issues/", "${screen.number}")
        is PullCommits -> repo(screen.repo, "/pull/", "${screen.number}", "/commits")
        is Checks -> repo(screen.repo, "/commit/", screen.sha, "/checks")
        is PullFiles -> repo(screen.repo, "/pull/", "${screen.number}", "/files")
        is DiscussionList -> repo(screen.repo, "/discussions")
        is DiscussionView -> repo(screen.repo, "/discussions/", "${screen.number}")
        is ReleaseList -> repo(screen.repo, "/releases")
        is RunList -> repo(screen.repo, "/actions")
        is RunView -> repo(screen.repo, "/actions/runs/", "${screen.id}")
        is UserView -> site + path("/", screen.login)
        is Stars -> site + path("/", screen.login) + "?tab=stars"
        is GistView -> "https://gist.github.com" + path("/", screen.id)
        else -> null
    }
}

fun Context.copy(text: String) = getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(android.content.ClipData.newPlainText("", text))

/** Opens Android's own list of apps to send something to. */
fun Context.share(address: String) {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, address)
    startActivity(Intent.createChooser(send, null))
}

suspend fun AppState.screenFor(uri: Uri): Screen? {
    val api = api ?: return null
    if (!isGitHub(uri)) return null
    val parts = uri.pathSegments.filter { it.isNotEmpty() }
    // Without this, a link that starts the app would open pages that do not know which comments and repos are the person's own.
    online { loadMe() }
    if (uri.host.equals("gist.github.com", true)) return parts.take(2).lastOrNull()?.takeIf { it.matches(Gist) }?.let(::GistView)
    val first = parts.firstOrNull() ?: return Home
    if (first == "orgs" && parts.size == 2) return UserView(parts[1])
    if (first == "orgs" && parts.size == 3 && parts[2] == "people") return PeopleList("Members", parts[1], path("/orgs/", parts[1]) + "/members")
    if (first == "stars") return Stars(parts.getOrNull(1) ?: me)
    if (parts.size == 1) when (first) {
        "issues" -> return MyIssues(false)
        "pulls" -> return MyIssues(true)
        "discussions" -> return MyDiscussions
    }
    if (first in Website || first == "orgs") return null
    if (parts.size == 1) return when (uri.getQueryParameter("tab")) {
        "stars" -> Stars(first)
        "followers" -> followers(first)
        "following" -> following(first)
        else -> UserView(first)
    }.takeIf { online { api.exists(path("/users/", first)) } != false }

    val asked = "$first/${parts[1].removeSuffix(".git")}"
    val info = repos[asked] ?: try {
        online { api.get(path("/repos/", asked)).obj.also { remember(it) } }
    } catch (e: ApiError) {
        if (e.code == 404) return null else throw e
    }
    val repo = info?.str("full_name") ?: asked
    val address = path("/repos/", repo)
    val rest = parts.drop(3)
    val number = rest.firstOrNull()?.toIntOrNull()
    val focus = uri.fragment.orEmpty()
    return when (parts.getOrNull(2)) {
        null -> Repo(repo)
        "tree" -> split(api, address, rest)?.let { (ref, path) -> Folder(repo, ref, path) }
        "blob", "raw", "blame", "edit" -> split(api, address, rest)?.takeIf { it.second.isNotEmpty() }?.let { (ref, path) -> FileView(repo, ref, path) }
        "commits" -> (split(api, address, rest) ?: ((info?.str("default_branch") ?: "HEAD") to "")).let { (ref, path) -> Commits(repo, ref, path) }
        "commit" -> rest.firstOrNull()?.let { CommitView(repo, it) }
        "issues" -> if (rest.isEmpty()) IssueList(repo, false) else number?.let { IssueView(repo, it, false, focus) }
        "pulls" -> if (rest.isEmpty()) IssueList(repo, true) else null
        "pull" -> when {
            number == null -> null
            rest.getOrNull(1) == "commits" && rest.size > 2 -> CommitView(repo, rest[2])
            rest.getOrNull(1) in setOf("files", "changes") && !focus.startsWith("discussion_r") -> PullFiles(repo, number)
            else -> IssueView(repo, number, true, focus)
        }
        "releases" -> when {
            rest.isEmpty() -> ReleaseList(repo)
            rest[0] == "latest" && rest.size == 1 -> release(api, repo, "latest")
            rest[0] == "tag" && rest.size > 1 -> release(api, repo, "tags/" + rest.drop(1).joinToString("/"))
            else -> null
        }
        "actions" -> if (rest.firstOrNull() == "runs") rest.getOrNull(1)?.toLongOrNull()?.let { RunView(repo, it) } else RunList(repo)
        "branches" -> Branches(repo)
        "tags" -> Tags(repo)
        "stargazers" -> stargazers(repo)
        "watchers" -> watchers(repo)
        "forks" -> forks(repo)
        "network" -> if (rest.firstOrNull() == "members") forks(repo) else null
        "graphs" -> if (rest.firstOrNull() == "contributors") contributors(repo) else null
        "discussions" -> when {
            rest.isEmpty() || rest[0] == "categories" -> DiscussionList(repo)
            else -> number?.let { DiscussionView(repo, it, focus) }
        }
        else -> null
    }
}

/** Runs [block], or gives null without a connection. The screen then opens anyway and offers to try again. */
private suspend fun <T> online(block: suspend () -> T): T? = try { block() } catch (_: IOException) { null }

private suspend fun release(api: Api, repo: String, which: String): Screen? = try {
    ReleaseView(repo, api.get(path("/repos/", repo) + "/releases/" + path(which)).obj.getLong("id"))
} catch (e: ApiError) {
    if (e.code == 404) null else throw e
}

/** Finds where the branch name ends and the file path begins, because both can contain slashes. */
private suspend fun split(api: Api, address: String, parts: List<String>): Pair<String, String>? {
    val rest = if (parts.size > 2 && parts[0] == "refs" && parts[1] in setOf("heads", "tags")) parts.drop(2) else parts
    val first = rest.firstOrNull() ?: return null
    val all = rest.joinToString("/")
    if (rest.size > 1 && !first.matches(Sha)) for (kind in listOf("heads", "tags")) {
        val names = try {
            api.get("$address/git/matching-refs/$kind/" + path(first)).arr.objects().map { it.text("ref").removePrefix("refs/$kind/") }
        } catch (_: ApiError) {
            emptyList()
        } catch (_: IOException) {
            emptyList()
        }
        names.filter { all == it || all.startsWith("$it/") }.maxByOrNull { it.length }?.let { return it to all.removePrefix(it).trim('/') }
    }
    return first to rest.drop(1).joinToString("/")
}

/** The app that Android opens a GitHub link with right now. */
private fun Context.linkHandler(): String? =
    packageManager.resolveActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/a/b")).addCategory(Intent.CATEGORY_BROWSABLE), android.content.pm.PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName

private fun Context.has(app: String) = runCatching { packageManager.getPackageInfo(app, 0) }.isSuccess

/** Opens the page of Android's settings that decides which links an app opens. */
private fun Context.linkSettings(app: String) {
    val target = Uri.parse("package:$app")
    if (Build.VERSION.SDK_INT >= 31 && runCatching { startActivity(Intent(Settings.ACTION_APP_OPEN_BY_DEFAULT_SETTINGS, target)) }.isSuccess) return
    // Some phones do not have that page. The app's info page leads to it.
    runCatching { startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, target)) }
}

@Composable
fun LinksScreen() {
    val context = LocalContext.current
    var handler by remember { mutableStateOf(context.linkHandler()) }
    LifecycleResumeEffect(Unit) { handler = context.linkHandler(); onPauseOrDispose { } }
    val on = handler == context.packageName
    Page("GitHub links") { padding ->
        Column(Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 32.dp)) {
            Text(
                if (on) "On. GitHub links open in this app." else "Off. Android only lets you turn this on yourself, in its settings.",
                Modifier.padding(20.dp, 0.dp, 20.dp, 16.dp), style = MaterialTheme.typography.bodyLarge,
            )
            if (on) Group(null, { Item("Phone settings", "To turn it off again", Icons.Rounded.Settings, it) { context.linkSettings(context.packageName) } })
            else Group(
                null,
                if (!context.has(OFFICIAL)) null else ({
                    val done = handler != OFFICIAL
                    Item("1. Turn it off for the GitHub app", if (done) "Done" else "Turn off \"Open supported links\", then come back", if (done) Icons.Rounded.Check else Icons.Rounded.Settings, it) { context.linkSettings(OFFICIAL) }
                }),
                { Item(if (context.has(OFFICIAL)) "2. Turn it on for this app" else "Turn it on for this app", "Turn on \"Open supported links\" and tick github.com in the list of web addresses", Icons.Rounded.Settings, it) { context.linkSettings(context.packageName) } },
            )
            if (!on) Small("If the phone shows the app's info page instead, tap \"Set as default\" there. The addresses can be under \"Supported web addresses\" or \"Add link\".", Modifier.padding(20.dp, 14.dp))
        }
    }
}
