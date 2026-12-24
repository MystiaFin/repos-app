package dev.repos.client

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.material.icons.rounded.Search
import androidx.compose.foundation.text.selection.DisableSelection
import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Base64
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Create
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material3.Button
import androidx.compose.material3.FloatingActionButtonMenu
import androidx.compose.material3.FloatingActionButtonMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ToggleFloatingActionButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction

private fun contents(repo: String, file: String) = path("/repos/", repo) + "/contents/" + path(file)
private fun List<JSONObject>.sorted() = sortedWith(compareBy({ it.str("type") != "dir" }, { it.text("name").lowercase() }))
private fun join(folder: String, name: String) = if (folder.isEmpty()) name else "$folder/$name"
private val IMAGES = setOf("png", "jpg", "jpeg", "gif", "webp", "bmp")

class Listing(val entries: List<JSONObject>, val readme: String?)

@Composable
fun FolderScreen(screen: Folder) {
    val app = LocalApp.current
    val context = LocalContext.current
    val canWrite = app.repos[screen.repo]?.let { it.at("permissions")?.optBoolean("push") == true && !it.optBoolean("archived") } == true && screen.ref != "HEAD"
    val load = keep("load") {
        Load(app) {
            val api = app.api!!
            val entries = try {
                api.get(contents(screen.repo, screen.path) + "?ref=" + q(screen.ref)).arr.objects().sorted()
            } catch (e: ApiError) {
                if (e.code == 404 && screen.path.isEmpty()) emptyList() else throw e
            }
            val readme = entries.firstOrNull { it.str("type") == "file" && it.text("name").matches(Regex("readme(\\.\\w+)?", RegexOption.IGNORE_CASE)) }
            Listing(entries, readme?.let { api.get(contents(screen.repo, it.text("path")) + "?ref=" + q(screen.ref), Api.HTML).text })
        }
    }
    val upload = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { files ->
        if (files.isNotEmpty()) app.form = uploadForm(app, context, screen, files, load)
    }
    Page(
        screen.path.substringAfterLast('/').ifEmpty { screen.repo.substringAfter('/') }, screen.ref, flat = true,
        actions = {
            if (screen.path.isEmpty()) IconButton({ app.open(FindFile(screen.repo, screen.ref)) }) { Icon(Icons.Rounded.Search, "Find a file") }
            if (screen.path.isEmpty()) IconButton({
                app.act {
                    val names = app.api!!.all(path("/repos/", screen.repo) + "/branches").map { it.text("name") }
                    app.form = Form("Switch branch", fields = listOf(Choice("", screen.ref, names)), ok = "Switch") {
                        app.back()
                        app.open(screen.copy(ref = it.text(0)))
                    }
                }
            }) { Icon(BranchIcon, "Switch branch") }
            IconButton({ app.open(Commits(screen.repo, screen.ref, screen.path)) }) { Icon(HistoryIcon, "History") }
            if (canWrite && screen.path.isNotEmpty()) Menu(
                "Rename or move" to { app.form = moveForm(app, screen.repo, screen.ref, screen.path) },
                "Delete folder" to {
                    val name = screen.path.substringAfterLast('/')
                    app.form = Form("Delete $name?", "Everything in this folder is deleted.", listOf(TextInput("What changed?", "Delete $name", required = true)), "Delete", true) {
                        app.api!!.deleteFolder(screen.repo, screen.ref, screen.path, it.text(0))
                        app.backAndReload()
                    }
                },
            )
        },
        fab = { if (canWrite && load.value != null) AddMenu({ app.open(Editor(screen.repo, screen.ref, screen.path.ifEmpty { null }, null, "")) }) { upload.launch(arrayOf("*/*")) } },
    ) { padding ->
        Loaded(load, Modifier.padding(padding)) { listing ->
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 112.dp)) {
                if (listing.entries.isEmpty()) Message("This repo is empty.")
                Group(null, *listing.entries.map<JSONObject, @Composable (Pos) -> Unit> { entry ->
                    { pos ->
                        val dir = entry.str("type") == "dir"
                        Item(entry.text("name"), if (dir) null else size(entry.optLong("size")), if (dir) FolderIcon else FileIcon, pos) {
                            val target = entry.text("path")
                            app.open(if (dir) Folder(screen.repo, screen.ref, target) else FileView(screen.repo, screen.ref, target))
                        }
                    }
                }.toTypedArray())
                listing.readme?.let {
                    Surface(Modifier.padding(16.dp).fillMaxWidth(), RoundedCornerShape(20.dp), MaterialTheme.colorScheme.surfaceBright) {
                        HtmlView(it, screen.repo, screen.ref, screen.path)
                    }
                }
            }
        }
    }
}

@Composable
private fun AddMenu(newFile: () -> Unit, upload: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    BackHandler(open) { open = false }
    FloatingActionButtonMenu(open, button = {
        ToggleFloatingActionButton(open, { open = it }) {
            Icon(
                if (checkedProgress > .5f) Icons.Rounded.Close else Icons.Rounded.Add, "Add",
                tint = if (checkedProgress > .5f) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onPrimaryContainer,
            )
        }
    }) {
        FloatingActionButtonMenuItem({ open = false; newFile() }, { Text("New file") }, { Icon(Icons.Rounded.Create, null) })
        FloatingActionButtonMenuItem({ open = false; upload() }, { Text("Upload files") }, { Icon(UploadIcon, null) })
    }
}

private fun Context.nameOf(uri: Uri): String = contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
    ?.use { if (it.moveToFirst()) it.getString(0) else null } ?: uri.lastPathSegment.orEmpty().substringAfterLast('/')

private fun uploadForm(app: AppState, context: Context, screen: Folder, files: List<Uri>, load: Load<Listing>): Form {
    val named = files.associateBy { context.nameOf(it) }
    val existing = load.value!!.entries.associate { it.text("name") to it.str("sha") }
    val replaced = named.keys.filter { it in existing }
    return Form(
        "Upload ${if (named.size == 1) named.keys.first() else "${named.size} files"}",
        if (replaced.isEmpty()) null else "This replaces: ${replaced.joinToString()}",
        listOf(TextInput("What changed?", "Add ${named.keys.joinToString().take(60)}", required = true)), "Upload", replaced.isNotEmpty(),
    ) { answers ->
        for ((name, uri) in named) {
            val bytes = withContext(Dispatchers.IO) { context.contentResolver.openInputStream(uri)!!.use { it.readBytes() } }
            if (bytes.size > 25_000_000) throw ApiError(0, "$name is larger than 25 MB.")
            app.api!!.put(
                contents(screen.repo, join(screen.path, name)),
                json("message" to answers.text(0), "branch" to screen.ref, "content" to Base64.encodeToString(bytes, Base64.NO_WRAP))
                    .apply { existing[name]?.let { put("sha", it) } },
            )
        }
        load.reload()
        app.toast("Uploaded")
    }
}

/**
 * Makes one commit that changes several files at once. [change] gets every file on the branch and returns the new state
 * of the ones that differ, with a null sha for those to remove.
 */
suspend fun Api.commitTree(repo: String, branch: String, message: String, change: (List<JSONObject>) -> List<JSONObject>) {
    val address = path("/repos/", repo) + "/git"
    val head = get("$address/ref/heads/" + path(branch)).obj.getJSONObject("object").getString("sha")
    val base = get("$address/commits/$head").obj.getJSONObject("tree").getString("sha")
    val tree = get("$address/trees/$base?recursive=1").obj
    if (tree.optBoolean("truncated")) throw ApiError(0, "This repo has too many files to do this from the phone.")
    val changes = change(tree.getJSONArray("tree").objects().filter { it.str("type") != "tree" })
    if (changes.isEmpty()) throw ApiError(0, "Nothing to change. Refresh and try again.")
    val made = post("$address/trees", json("base_tree" to base, "tree" to JSONArray(changes))).obj.getString("sha")
    val commit = post("$address/commits", json("message" to message, "tree" to made, "parents" to JSONArray(listOf(head)))).obj.getString("sha")
    patch("$address/refs/heads/" + path(branch), json("sha" to commit, "force" to false))
}

private fun entry(old: JSONObject, path: String, keep: Boolean) =
    json("path" to path, "mode" to old.getString("mode"), "type" to old.getString("type"), "sha" to if (keep) old.getString("sha") else null)

/** Moves a file, or a folder with everything in it, in one commit. */
suspend fun Api.move(repo: String, branch: String, from: String, to: String, message: String) = commitTree(repo, branch, message) { files ->
    if (files.any { it.text("path") == to || it.text("path").startsWith("$to/") }) throw ApiError(0, "$to already exists.")
    files.filter { it.text("path") == from || it.text("path").startsWith("$from/") }
        .flatMap { listOf(entry(it, it.text("path"), false), entry(it, to + it.text("path").removePrefix(from), true)) }
}

suspend fun Api.deleteFolder(repo: String, branch: String, folder: String, message: String) = commitTree(repo, branch, message) { files ->
    files.filter { it.text("path").startsWith("$folder/") }.map { entry(it, it.text("path"), false) }
}

private fun moveForm(app: AppState, repo: String, ref: String, from: String) = Form(
    "Rename or move", fields = listOf(TextInput("New path", from, required = true), TextInput("What changed?", "Move ${from.substringAfterLast('/')}", required = true)), ok = "Move",
) { a ->
    app.api!!.move(repo, ref, from, a.text(0).trim('/'), a.text(1))
    app.backAndReload()
}

/** The text of a file, or null when it is not valid UTF-8 and editing it would damage it. */
fun decode(bytes: ByteArray): String? = runCatching {
    if (bytes.any { it == 0.toByte() }) return null
    Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
        .decode(ByteBuffer.wrap(bytes)).toString()
}.getOrNull()

class Opened(val sha: String, val bytes: ByteArray, val text: String?, val html: String?)

@Composable
fun FileScreen(screen: FileView) {
    val app = LocalApp.current
    val context = LocalContext.current
    val name = screen.path.substringAfterLast('/')
    val extension = name.substringAfterLast('.', "").lowercase()
    val address = contents(screen.repo, screen.path)
    val query = "?ref=" + q(screen.ref)
    val load = keep("load") {
        Load(app) {
            val api = app.api!!
            val answer = api.get(address + query)
            if (answer.text.startsWith("[")) {
                // A link in a README can point to a folder.
                app.back()
                app.open(Folder(screen.repo, screen.ref, screen.path))
                return@Load Opened("", ByteArray(0), "", null)
            }
            val file = answer.obj
            val bytes = if (file.str("encoding") == "base64") Base64.decode(file.text("content"), Base64.DEFAULT)
            else if (file.optLong("size") > 0) api.get(address + query, Api.RAW).bytes else ByteArray(0)
            val html = if (extension in setOf("md", "markdown", "rst", "ipynb")) api.get(address + query, Api.HTML).text else null
            Opened(file.text("sha"), bytes, if (extension in IMAGES) null else decode(bytes), html)
        }
    }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        if (uri != null) app.act {
            withContext(Dispatchers.IO) { context.contentResolver.openOutputStream(uri)!!.use { it.write(load.value!!.bytes) } }
            app.toast("Saved to your phone")
        }
    }
    val source = keep("source") { mutableStateOf(false) }
    val repo = app.repos[screen.repo]
    val canWrite = repo?.at("permissions")?.optBoolean("push") == true && !repo.optBoolean("archived") && screen.ref != "HEAD"
    Page(name, screen.ref, flat = true, actions = {
        val file = load.value ?: return@Page
        if (file.html != null) TextButton({ source.value = !source.value }) { Text(if (source.value) "Preview" else "Source") }
        if (canWrite && file.text != null) IconButton({ app.open(Editor(screen.repo, screen.ref, screen.path, file.sha, file.text)) }) { Icon(Icons.Rounded.Edit, "Edit") }
        Menu(
            if (file.text != null) "Copy everything" to { context.copy(file.text) } else null,
            "Save to phone" to { save.launch(name) },
            "History" to { app.open(Commits(screen.repo, screen.ref, screen.path)) },
            if (canWrite) "Rename or move" to { app.form = moveForm(app, screen.repo, screen.ref, screen.path) } else null,
            if (canWrite) "Delete" to {
                app.form = Form("Delete $name?", fields = listOf(TextInput("What changed?", "Delete $name", required = true)), ok = "Delete", danger = true) {
                    app.api!!.delete(address, json("message" to it.text(0), "sha" to file.sha, "branch" to screen.ref))
                    app.backAndReload()
                }
            } else null,
        )
    }) { padding ->
        Loaded(load, Modifier.padding(padding)) { file ->
            when {
                file.html != null && !source.value -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                    HtmlView(file.html, screen.repo, screen.ref, screen.path.substringBeforeLast('/', ""))
                }
                extension in IMAGES -> Picture(file.bytes)
                file.text == null -> Message("This is not a text file (${size(file.bytes.size.toLong())}). You can save it to your phone.")
                else -> Code(file.text, name)
            }
        }
    }
}

@Composable
private fun Picture(bytes: ByteArray) {
    val bitmap = remember(bytes) {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        options.inSampleSize = generateSequence(1) { it * 2 }.first { maxOf(options.outWidth, options.outHeight) / it <= 4096 }
        options.inJustDecodeBounds = false
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
    }
    if (bitmap == null) Message("This picture can't be shown.")
    else Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Image(bitmap.asImageBitmap(), null, Modifier.fillMaxWidth().padding(16.dp), contentScale = ContentScale.FillWidth)
    }
}

val CodeStyle = TextStyle(fontFamily = Mono, fontSize = 12.sp, lineHeight = 18.sp)

@Composable
fun Code(text: String, file: String = "") {
    val scheme = MaterialTheme.colorScheme
    // tree-sitter ends lines only at \n, and numbers them the same way
    val clean = remember(text) { text.replace("\r\n", "\n") }
    val lines = remember(clean) { clean.split('\n') }

    // empty until the whole file has been read
    var colors by remember(clean, file) { mutableStateOf(emptyList<List<CodeSpan>>()) }

    LaunchedEffect(clean, file) { colors = readColors(clean, file) }

    SelectionContainer {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(0.dp, 8.dp, 12.dp, 48.dp)) {
            itemsIndexed(lines) { i, line ->
                Row {
                    // copied code must not have the numbers in it
                    DisableSelection { Text("${i + 1}", Modifier.width(44.dp).padding(end = 10.dp), MaterialTheme.colorScheme.outline, style = CodeStyle, textAlign = TextAlign.End) }
                    val spans = colors.getOrNull(i)
                    Text(remember(line, spans, scheme) { colorLine(line, spans ?: guessColors(line, file).first(), scheme) }, Modifier.weight(1f), scheme.onSurface, style = CodeStyle)
                }
            }
        }
    }
}

@Composable
fun FindFileScreen(screen: FindFile) {
    val app = LocalApp.current
    val words = keep("words") { TextFieldState() }
    val load = keep("load") {
        Load(app) { app.api!!.get("${path("/repos/", screen.repo)}/git/trees/${q(screen.ref)}?recursive=1").obj.list("tree").filter { it.str("type") == "blob" }.map { it.text("path") } }
    }
    Page("Find a file", "${screen.repo} · ${screen.ref}", flat = true) { padding ->
        Loaded(load, Modifier.padding(padding)) { files ->
            val asked = words.text.trim().split(' ').filter { it.isNotEmpty() }
            // a match in the name itself is nearly always the wanted one
            val found = files.filter { file -> asked.all { file.contains(it, true) } }.sortedBy { file -> if (asked.all { file.substringAfterLast('/').contains(it, true) }) 0 else 1 }
            LazyColumn(Modifier.fillMaxSize(), contentPadding = ListPadding, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                item { Finder(words, "File name") }
                itemsIndexed(found) { i, file -> Item(file.substringAfterLast('/'), file.substringBeforeLast('/', "").ifEmpty { null }, FileIcon, Pos(i, found.size)) { app.open(FileView(screen.repo, screen.ref, file)) } }
                if (found.isEmpty()) item { Message("Nothing found.") }
            }
        }
    }
}

/** Edits a file, or makes a new one when there is no sha. Then [Editor.path] is the folder to put it in. */
@Composable
fun EditorScreen(screen: Editor) {
    val app = LocalApp.current
    val new = screen.sha == null
    val windows = "\r\n" in screen.text
    val start = remember { screen.text.replace("\r\n", "\n") }
    val text = keep("text") { TextFieldState(start) }
    val name = keep("name") { TextFieldState(if (new) screen.path?.let { "$it/" }.orEmpty() else screen.path!!) }
    val changed by remember { derivedStateOf { !text.text.contentEquals(start) } }
    val leave: () -> Unit = {
        if (changed) app.form = Form("Throw away your changes?", ok = "Throw away", danger = true) { app.back() } else app.back()
    }
    BackHandler(changed) { leave() }
    Page(if (new) "New file" else screen.path!!.substringAfterLast('/'), screen.branch, flat = true, onBack = leave, actions = {
        val target = name.text.toString().trim().trim('/')
        Button(enabled = if (new) target.isNotEmpty() && !name.text.endsWith("/") else changed, modifier = Modifier.padding(end = 12.dp), onClick = {
            val file = target.substringAfterLast('/')
            app.form = Form(
                "Save to ${screen.branch}", fields = listOf(TextInput("What changed?", "${if (new) "Add" else "Update"} $file", required = true)),
            ) {
                val body = text.text.toString().let { t -> if (windows) t.replace("\n", "\r\n") else t }
                app.api!!.put(
                    contents(screen.repo, target),
                    json("message" to it.text(0), "branch" to screen.branch, "content" to Base64.encodeToString(body.encodeToByteArray(), Base64.NO_WRAP))
                        .apply { screen.sha?.let { sha -> put("sha", sha) } },
                )
                app.backAndReload()
                app.toast("Saved")
            }
        }) { Text("Save") }
    }) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            if (new) OutlinedTextField(name, Modifier.fillMaxWidth().padding(16.dp, 4.dp), label = { Text("File name") }, shape = MaterialTheme.shapes.large, lineLimits = TextFieldLineLimits.SingleLine)
            BasicTextField(
                text, Modifier.weight(1f).fillMaxWidth().padding(16.dp, 8.dp),
                textStyle = CodeStyle.copy(color = MaterialTheme.colorScheme.onSurface, fontSize = 13.sp),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
            )
        }
    }
}
