package dev.repos.client

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.RequestBody
import okio.BufferedSink
import okio.source
import org.json.JSONObject

private fun form(title: String, old: JSONObject?, target: String, send: suspend (JSONObject) -> Unit) = Form(
    title,
    fields = listOf(
        TextInput("Tag, for example v1.0", old?.str("tag_name").orEmpty(), required = true), TextInput("Title", old?.str("name").orEmpty()), TextInput("Notes", old?.str("body").orEmpty(), 5),
        TextInput("Branch", old?.str("target_commitish") ?: target), Check("Draft", old?.optBoolean("draft") == true), Check("Pre-release", old?.optBoolean("prerelease") == true),
    ),
) { a ->
    send(json("tag_name" to a.text(0), "name" to a.text(1).ifEmpty { a.text(0) }, "body" to a.text(2), "target_commitish" to a.text(3), "draft" to a.checked(4), "prerelease" to a.checked(5)))
}

@Composable
fun ReleaseListScreen(screen: ReleaseList) {
    val app = LocalApp.current
    val address = path("/repos/", screen.repo) + "/releases"
    val pages = keep("pages") { Pages(app) { app.api!!.get("$address?per_page=${Pages.SIZE}&page=$it").arr.objects() } }
    val repo = app.repos[screen.repo]
    Page("Releases", screen.repo, fab = {
        if (repo?.at("permissions")?.optBoolean("push") == true) ExtendedFloatingActionButton({
            app.form = form("New release", null, repo.text("default_branch")) { app.api!!.post(address, it); pages.reload() }
        }) { Icon(Icons.Rounded.Add, null); Text("New release", Modifier.padding(start = 12.dp)) }
    }) { padding ->
        PagedList(pages, "No releases yet.", Modifier.padding(padding)) { release, pos ->
            Item(
                release.str("name") ?: release.text("tag_name"), listOfNotNull(release.text("tag_name"), release.at("author")?.str("login"), ago(release.str("published_at") ?: release.str("created_at"))).joinToString(" · "), pos = pos,
                face = Face(release.at("author")),
                badge = { if (release.optBoolean("draft")) Badge("Draft") else if (release.optBoolean("prerelease")) Badge("Pre-release", MaterialTheme.colorScheme.tertiary) },
            ) { app.open(ReleaseView(screen.repo, release.optLong("id"))) }
        }
    }
}

@Composable
fun ReleaseScreen(screen: ReleaseView) {
    val app = LocalApp.current
    val context = LocalContext.current
    val address = path("/repos/", screen.repo) + "/releases"
    val load = keep("load") { Load(app) { app.api!!.get("$address/${screen.id}", Api.FULL).obj } }
    val download = rememberDownload()
    val canWrite = app.repos[screen.repo]?.at("permissions")?.optBoolean("push") == true
    val upload = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) app.act {
            val (name, size) = context.nameAndSize(uri)
            app.api!!.upload(load.value!!.text("upload_url").substringBefore('{') + "?name=" + q(name), UriBody(context, uri, size))
            load.reload()
            app.toast("Added $name")
        }
    }
    val release = load.value
    Page(release?.str("name") ?: "Release", release?.str("tag_name"), flat = true, link = release?.str("html_url"), actions = {
        if (release != null && canWrite) Menu(
            "Add a file" to { upload.launch(arrayOf("*/*")) },
            "Edit" to { app.form = form("Edit release", release, "") { app.api!!.patch("$address/${screen.id}", it); load.reload() } },
            "Delete" to {
                app.form = Form("Delete this release?", "The tag ${release.str("tag_name")} stays.", ok = "Delete", danger = true) { app.api!!.delete("$address/${screen.id}"); app.backAndReload() }
            },
        )
    }) { padding ->
        Loaded(load, Modifier.padding(padding)) { now ->
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 48.dp)) {
                val files = now.list("assets").map<JSONObject, @Composable (Pos) -> Unit> { file ->
                    { pos ->
                        val target = "$address/assets/${file.optLong("id")}"
                        Item(file.text("name"), "${size(file.optLong("size"))} · ${file.optInt("download_count")} downloads", DownloadIcon, pos, trailing = if (!canWrite) null else ({
                            IconButton({ app.form = Form("Delete ${file.text("name")}?", ok = "Delete", danger = true) { app.api!!.delete(target); load.reload() } }) { Icon(Icons.Rounded.Delete, "Delete ${file.text("name")}") }
                        })) { download(file.text("name"), target, "application/octet-stream") }
                    }
                }
                Group("Files", *files.toTypedArray(), { pos ->
                    val tag = now.text("tag_name")
                    Item("Source code (zip)", icon = DownloadIcon, pos = pos) { download("${screen.repo.substringAfter('/')}-$tag.zip", path("/repos/", screen.repo) + "/zipball/" + path(tag), Api.JSON) }
                })
                Group("Published by", { PersonRow(now.at("author"), ago(now.str("published_at") ?: now.str("created_at")), it) })
                now.str("body_html")?.let { HtmlView(it, screen.repo) }
            }
        }
    }
}

private fun Context.nameAndSize(uri: Uri): Pair<String, Long> = contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)!!
    .use { it.moveToFirst(); it.getString(0) to if (it.isNull(1)) -1L else it.getLong(1) }

private class UriBody(private val context: Context, private val uri: Uri, private val size: Long) : RequestBody() {
    override fun contentType() = (context.contentResolver.getType(uri) ?: "application/octet-stream").toMediaTypeOrNull()
    override fun contentLength() = size
    override fun writeTo(sink: BufferedSink) { context.contentResolver.openInputStream(uri)!!.source().use { sink.writeAll(it) } }
}
