package dev.repos.client

import java.io.File
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import android.os.Bundle
import android.os.SystemClock
import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.expressiveLightColorScheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.json.JSONObject

sealed interface Screen
data object Home : Screen
data class Repo(val name: String) : Screen
data class Branches(val repo: String) : Screen
/** Without a [ref] it is the main branch. [author] leaves only the commits of one person. */
data class Commits(val repo: String, val ref: String, val path: String = "", val author: String = "", val day: String = "") : Screen
data class Folder(val repo: String, val ref: String, val path: String) : Screen
data class FileView(val repo: String, val ref: String, val path: String) : Screen
data class Editor(val repo: String, val branch: String, val path: String?, val sha: String?, val text: String) : Screen
data class IssueList(val repo: String, val pulls: Boolean) : Screen
/** [focus] is the part of an address after the #, which names one comment. */
data class IssueView(val repo: String, val number: Int, val pull: Boolean, val focus: String = "") : Screen
/** [path] is the file to start at. */
data class PullFiles(val repo: String, val number: Int, val path: String = "") : Screen
data class ReleaseList(val repo: String) : Screen
data class ReleaseView(val repo: String, val id: Long) : Screen
data class RunList(val repo: String) : Screen
data class RunView(val repo: String, val id: Long) : Screen
data class JobLog(val repo: String, val id: Long, val name: String) : Screen
data class People(val repo: String) : Screen
data class UserView(val login: String) : Screen
data class RepoPages(val title: String, val address: String) : Screen
/** A list of accounts, such as followers. [about] says whose list it is. */
data class PeopleList(val title: String, val about: String, val address: String) : Screen
data class Stars(val login: String) : Screen
data class UserGists(val login: String) : Screen
data class RepoOptions(val repo: String) : Screen
data class Tags(val repo: String) : Screen
/** Every file of a branch in one list, to find one by its name. */
data class FindFile(val repo: String, val ref: String) : Screen
data class PullCommits(val repo: String, val number: Int) : Screen
data class Checks(val repo: String, val sha: String) : Screen
data class MyIssues(val pulls: Boolean) : Screen
data object MyCommits : Screen
data object MyDiscussions : Screen
data class DiscussionList(val repo: String) : Screen
data class DiscussionView(val repo: String, val number: Int, val focus: String = "") : Screen
data object WebLogin : Screen
data class ChangePicture(val photo: String) : Screen
data object Links : Screen
data object Gists : Screen
data class GistView(val id: String) : Screen
data class CommitView(val repo: String, val sha: String) : Screen

/** One open screen, with the data it has loaded, so that going back shows it as it was left. [outside] is one that a link in another app opened. */
class Entry(val screen: Screen, val outside: Boolean = false) {
    val kept = HashMap<String, Any>()

    /** Names the place where Compose keeps the scroll positions of this screen. */
    val id = ids++

    /** Loads again what is older than a minute, for when the person comes back to it. */
    fun freshen() {
        val old = SystemClock.elapsedRealtime() - 60_000
        kept.values.toList().forEach { if (it is Load<*> && it.at < old) it.reload() else if (it is Pages && it.at < old) it.reload() }
    }

    fun reload() = kept.values.toList().forEach { if (it is Load<*>) it.reload() else if (it is Pages) it.reload() }

    private companion object { var ids = 0 }
}

class AppState(private val store: TokenStore, private val base: String = Api.PUBLIC, val web: WebSession, val pins: Pins = Pins(null), val readmes: Readmes = Readmes(null)) {
    val scope: CoroutineScope = MainScope()

    // for work that only makes sense when signed in
    val github: Api get() = api ?: throw ApiError(401, "You are signed out.")

    val snackbar = SnackbarHostState()
    val stack = mutableStateListOf(Entry(Home))
    val repos = mutableStateMapOf<String, JSONObject>()
    val deleted = HashSet<Long>()

    /** The names in [repos] that GitHub listed as the person's. The others are only there because they were opened. */
    private val listed = mutableStateListOf<String>()
    var api by mutableStateOf<Api?>(null)
    var me by mutableStateOf("")
    var form by mutableStateOf<Form?>(null)
    var busy by mutableStateOf(false)
    var face by mutableStateOf<String?>(null)
    var picture by mutableStateOf<ByteArray?>(null)
    var following by mutableStateOf(false)

    /** A GitHub link from another app that still has to be opened. It waits here until the person is signed in. */
    var link by mutableStateOf<Uri?>(null)
    var notice by mutableStateOf<String?>(null)

    init {
        store.load()?.let { api = Api(it, base) }
    }

    suspend fun signIn(token: String) {
        val candidate = Api(token, base)
        val answer = candidate.get("/user")
        val missing = REQUIRED_SCOPES - answer.scopes.orEmpty().split(",").map { it.trim() }.toSet()
        if (answer.scopes != null && missing.isNotEmpty())
            throw ApiError(403, "This token is missing: ${missing.joinToString()}. Make a new one with the button above.")
        store.save(token)
        meet(answer.obj)
        notice = null
        api = candidate
    }

    private fun meet(user: JSONObject) {
        me = user.getString("login")
        face = user.str("avatar_url")
    }

    suspend fun loadMe() { if (me.isEmpty()) meet(api!!.get("/user").obj) }

    fun signOut(message: String? = null) {
        store.clear()
        web.clear()
        readmes.clear()
        // a sign-in that ran out keeps the pins for when the person is back
        if (message == null) pins.clear()
        picture = null
        api = null
        me = ""
        face = null
        form = null
        repos.clear()
        stack.clear()
        stack.add(Entry(Home))
        notice = message
    }

    fun open(screen: Screen, outside: Boolean = false) { stack.add(Entry(screen, outside)) }
    fun back() { if (stack.size > 1) stack.removeAt(stack.lastIndex) }

    private var handed = "" to 0L

    /** Gives a link that the app has no screen for to the browser. If the browser sends it straight back, it stops here. */
    fun handOver(activity: Activity, link: Uri) {
        val now = SystemClock.elapsedRealtime()
        val again = handed.first == "$link" && now - handed.second < 5_000
        handed = "$link" to now
        if (again || !activity.browse("$link", newTask = true)) toast("This app can't show that page. Open it in your browser.")
        else activity.moveTaskToBack(true)
    }

    fun home() { while (stack.size > 1) stack.removeAt(stack.lastIndex) }

    /** Makes the screen below load again, for when what it shows has just been changed. */
    fun backAndReload() {
        back()
        stack.last().reload()
    }

    fun remember(repo: JSONObject): String = repo.getString("full_name").also { repos[it] = repo }

    /** GitHub's list can lag a few seconds behind, so deleted repos are also hidden here. */
    suspend fun loadRepos() {
        loadMe()
        val list = api!!.all("/user/repos?sort=pushed").filter { it.getLong("id") !in deleted }
        repos.clear()
        listed.clear()
        listed += list.map(::remember)
        // Repos of others can be pinned too, and GitHub's list does not have those.
        for (name in pins.names.filter { it !in repos }) try { remember(api!!.get(path("/repos/", name)).obj) } catch (_: ApiError) { }
    }

    /** Repos that were just made are not listed yet, but they always belong to the person. */
    fun ownRepos(): List<JSONObject> {
        val names = listed.toSet()
        return repos.filter { (name, repo) -> name in names || repo.at("owner")?.str("login") == me }.values.toList()
    }

    /** Lists that are open behind this screen would otherwise still show an issue as it was before. */
    fun reloadLists() = stack.dropLast(1).filter { it.screen is IssueList || it.screen is MyIssues || it.screen is DiscussionList || it.screen is MyDiscussions }.forEach { it.reload() }

    /** Set by the activity, which owns the clipboard. */
    var clipboard: (String) -> Unit = {}
    fun copyText(text: String) { clipboard(text); toast("Copied") }

    fun toast(message: String) { scope.launch { snackbar.currentSnackbarData?.dismiss(); snackbar.showSnackbar(message) } }

    /** Turns a failure into words, and ends the session when GitHub no longer accepts the token. */
    fun failed(e: Throwable): String {
        if (e is ApiError && e.code == 401 && api != null) signOut("GitHub ended this sign-in. Please sign in again.")
        return explain(e)
    }

    fun act(block: suspend () -> Unit) {
        if (busy) return toast("Wait a moment, the last thing is still being sent.")
        busy = true
        scope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                toast(failed(e))
            } finally {
                busy = false
            }
        }
    }

    companion object {
        val REQUIRED_SCOPES = setOf("repo", "delete_repo")
        const val SCOPES = "repo,workflow,delete_repo,user,notifications,gist"
    }
}

class Load<T : Any>(private val app: AppState, private val block: suspend () -> T) {
    var value by mutableStateOf<T?>(null)
    var error by mutableStateOf<String?>(null)
    var loading by mutableStateOf(false)
    var at = 0L
    private var job: Job? = null

    init { reload() }

    fun reload() {
        at = SystemClock.elapsedRealtime()
        job?.cancel()
        loading = true
        error = null
        job = app.scope.launch {
            try {
                value = block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = app.failed(e)
            }
            loading = false
        }
    }
}

/** A list that fetches the next page when the end is reached. */
class Pages(
    private val app: AppState,
    private val wanted: (JSONObject) -> Boolean = { true },
    private val fetch: suspend (page: Int) -> List<JSONObject>,
) {
    val items = mutableStateListOf<JSONObject>()
    var error by mutableStateOf<String?>(null)
    var loading by mutableStateOf(false)
    var done by mutableStateOf(false)
    var page by mutableIntStateOf(1)
    var at = SystemClock.elapsedRealtime()
    private var job: Job? = null

    init { more() }

    fun more() {
        if (loading || done) return
        loading = true
        error = null
        job = app.scope.launch {
            try {
                val part = fetch(page)
                if (page == 1) items.clear()
                items += part.filter(wanted)
                page++
                done = part.size < SIZE
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = app.failed(e)
            }
            loading = false
        }
    }

    fun reload() {
        job?.cancel()
        at = SystemClock.elapsedRealtime()
        page = 1
        done = false
        loading = false
        more()
    }

    companion object { const val SIZE = 30 }
}

val LocalApp = staticCompositionLocalOf<AppState> { error("no app") }
val LocalEntry = staticCompositionLocalOf<Entry> { error("no entry") }

/** Keeps a value for as long as its screen is open. The type is part of the key, so different things can't be mixed up. */
@Composable
inline fun <reified T : Any> keep(key: String, noinline make: () -> T): T =
    LocalEntry.current.kept.getOrPut("${T::class.java.name}:$key", make) as T

class MainActivity : ComponentActivity() {
    private lateinit var app: AppState

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Thread {
            for (end in listOf("rs", "kt", "java", "go", "py", "rb", "swift", "js", "ts", "tsx", "html", "css", "xml", "json", "yml", "toml", "sh")) {
                val lines = kotlinx.coroutines.runBlocking { readColors("\n/* a\n b */ fn x() { \"s\" }\n<a b='c'>1</a>\n", "a.$end") }
                android.util.Log.i("DEVICE", "$end parsed ${findLanguageWorks(end)} spans ${lines.sumOf { it.size }}")
            }
            android.util.Log.i("DEVICE", "all done")
        }.start()
        enableEdgeToEdge()
        app = AppState(KeystoreTokenStore(applicationContext), web = WebSession(KeystoreTokenStore(applicationContext, "web")), pins = Pins(getSharedPreferences("pins", MODE_PRIVATE)), readmes = Readmes(File(cacheDir, "readmes")))
        val crashes = CrashLog(applicationContext)
        crashes.watch()
        setContent { Root(app, crashes) }
        if (savedInstanceState == null) arrive(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        arrive(intent)
    }

    private fun arrive(intent: Intent) {
        // Opening the app from the list of recent apps repeats the old link, which must not count again.
        if (intent.action == Intent.ACTION_VIEW && intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0) app.link = intent.data?.takeIf(::isGitHub)
    }

    override fun onDestroy() {
        app.scope.cancel()
        super.onDestroy()
    }
}

/** Colors come from the phone's wallpaper, as in the system apps. Older phones get the Material defaults. */
@Composable
private fun colors() = when {
    Build.VERSION.SDK_INT >= 31 && isSystemInDarkTheme() -> dynamicDarkColorScheme(LocalContext.current)
    Build.VERSION.SDK_INT >= 31 -> dynamicLightColorScheme(LocalContext.current)
    isSystemInDarkTheme() -> darkColorScheme()
    else -> expressiveLightColorScheme()
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun Root(app: AppState, crashes: CrashLog? = null) {
    var crash by remember { mutableStateOf(crashes?.last()) }
    MaterialExpressiveTheme(colors(), MotionScheme.expressive()) {
        CompositionLocalProvider(LocalApp provides app) {
            Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surfaceContainer) {
                Box(Modifier.imePadding()) {
                    val broken = crash
                    if (broken != null) CrashPage(broken) { crashes?.clear(); crash = null }
                    else if (app.api == null) SignIn(app) else {
                        val activity = LocalActivity.current
                        if (activity != null) app.clipboard = { activity.copy(it) }
                        BackHandler(app.stack.size > 1) {
                            val outside = app.stack.last().outside
                            app.back()
                            if (outside) activity?.moveTaskToBack(true) // back to the app with the link
                        }
                        LaunchedEffect(app.link) {
                            val link = app.link ?: return@LaunchedEffect
                            app.link = null
                            app.form = null
                            app.follow(link, outside = true) { if (activity != null) app.handOver(activity, link) }
                        }
                        Screens(app)
                    }
                    if (app.busy || app.following) LinearWavyProgressIndicator(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 16.dp))
                    // Above whatever can be pressed at the bottom, so that a message never blocks it.
                    val tabs = if (app.api == null) 0.dp else when (app.stack.last().screen) { Home -> 64.dp; is PullFiles -> 88.dp; is IssueView, is DiscussionView -> 72.dp; else -> 0.dp }
                    SnackbarHost(app.snackbar, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = tabs))
                }
            }
            app.form?.let { form -> key(form) { FormDialog(form) } }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun Screens(app: AppState) {
    val move = MaterialTheme.motionScheme.defaultSpatialSpec<IntOffset>()
    val fade = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
    val depth = app.stack.size
    var last by remember { mutableIntStateOf(depth) }
    val way = if (depth >= last) 1 else -1
    LaunchedEffect(depth) { last = depth }
    val places = rememberSaveableStateHolder()
    AnimatedContent(app.stack.last(), transitionSpec = {
        (slideInHorizontally(move) { way * it / 5 } + fadeIn(fade)) togetherWith (slideOutHorizontally(move) { -way * it / 5 } + fadeOut(fade))
    }, label = "screen") { entry ->
        places.SaveableStateProvider(entry.id) { CompositionLocalProvider(LocalEntry provides entry) { Show(entry.screen) } }
    }
}

@Composable
private fun Show(screen: Screen) = when (screen) {
    Home -> HomeScreen()
    is IssueList -> IssueListScreen(screen)
    is IssueView -> IssueScreen(screen)
    is PullFiles -> PullFilesScreen(screen)
    is ReleaseList -> ReleaseListScreen(screen)
    is ReleaseView -> ReleaseScreen(screen)
    is RunList -> RunListScreen(screen)
    is RunView -> RunScreen(screen)
    is JobLog -> JobLogScreen(screen)
    is People -> PeopleScreen(screen)
    is UserView -> UserScreen(screen)
    is RepoPages -> RepoPagesScreen(screen)
    is PeopleList -> PeopleListScreen(screen)
    is Stars -> StarsScreen(screen)
    is UserGists -> GistListScreen(screen.login)
    is RepoOptions -> RepoOptionsScreen(screen)
    is Tags -> TagsScreen(screen)
    is FindFile -> FindFileScreen(screen)
    is PullCommits -> PullCommitsScreen(screen)
    is Checks -> ChecksScreen(screen)
    is MyIssues -> MyIssuesScreen(screen)
    MyDiscussions -> MyDiscussionsScreen()
    MyCommits -> MyCommitsScreen()
    is DiscussionList -> DiscussionListScreen(screen)
    is DiscussionView -> DiscussionScreen(screen)
    WebLogin -> WebLoginScreen()
    is ChangePicture -> PictureScreen(screen)
    Links -> LinksScreen()
    Gists -> GistListScreen()
    is GistView -> GistScreen(screen)
    is Repo -> RepoScreen(screen)
    is Branches -> BranchList(screen)
    is Commits -> CommitList(screen)
    is Folder -> FolderScreen(screen)
    is FileView -> FileScreen(screen)
    is Editor -> EditorScreen(screen)
    is CommitView -> CommitScreen(screen)
}
