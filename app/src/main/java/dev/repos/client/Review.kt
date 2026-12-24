package dev.repos.client

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.List
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.fromHtml
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/** The lines a comment is about, as places in the list of [DiffLine]s of one file. */
private data class Pick(val path: String, val first: Int, val last: Int)

/** What GitHub knows about the review besides the files. [pending] is a review that was started and not sent yet. Only its author can see it, on the website too. */
private class ReviewState(val pull: JSONObject, val threads: List<JSONObject>, val viewed: Set<String>) {
    val id get() = pull.text("id")
    val pending = pull.need("reviews").list("nodes").firstOrNull()
    val waiting get() = pending?.need("comments")?.optInt("totalCount") ?: 0
}

private suspend fun reviewState(api: Api, repo: String, number: Int): ReviewState {
    val threads = mutableListOf<JSONObject>()
    val viewed = HashSet<String>()
    var pull = JSONObject()
    var files: String? = null
    var notes: String? = null
    do {
        pull = api.graphRepo(Queries.REVIEW, repo, "number" to number, "files" to files, "threads" to notes).need("pullRequest")
        viewed += pull.need("files").list("nodes").filter { it.str("viewerViewedState") == "VIEWED" }.map { it.text("path") }
        pull.need("reviewThreads").list("nodes").filterTo(threads) { new -> threads.none { it.text("id") == new.text("id") } }
        // a list that is finished keeps its last place, so that it answers with nothing while the other one goes on
        val nextFiles = pull.need("files").need("pageInfo")
        val nextNotes = pull.need("reviewThreads").need("pageInfo")
        files = nextFiles.str("endCursor") ?: files
        notes = nextNotes.str("endCursor") ?: notes
    } while (nextFiles.optBoolean("hasNextPage") || nextNotes.optBoolean("hasNextPage"))
    return ReviewState(pull, threads, viewed)
}

/** Asks for the verdict and sends the review, with every comment that was collected for it. */
fun finishReview(app: AppState, repo: String, number: Int, done: () -> Unit) = app.act {
    val pull = app.api!!.graphRepo(Queries.PENDING, repo, "number" to number).need("pullRequest")
    val started = pull.need("reviews").list("nodes").firstOrNull()
    val waiting = started?.need("comments")?.optInt("totalCount") ?: 0
    // GitHub lets nobody approve their own pull request.
    val ways = if (pull.optBoolean("viewerDidAuthor")) listOf("Comment") else listOf("Approve", "Ask for changes", "Comment")
    app.form = Form(
        "Finish review", if (waiting > 0) "${count(waiting, "comment")} will be sent with it." else null, listOf(Choice("", ways[0], ways), TextInput("Summary", lines = 3)), "Send",
    ) { a ->
        val event = when (a.text(0)) { "Approve" -> "APPROVE"; "Comment" -> "COMMENT"; else -> "REQUEST_CHANGES" }
        app.api!!.graph(if (started != null) Queries.SEND_REVIEW else Queries.NEW_REVIEW, "id" to (started ?: pull).text("id"), "event" to event, "body" to a.text(1).ifEmpty { null })
        app.toast("Review sent")
        done()
    }
}

/**
 * Made for one thumb: each file is a page to swipe through, code wraps instead of scrolling sideways, and everything to press is at the bottom.
 * Tapping a line starts a comment, and tapping another one stretches it to there.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PullFilesScreen(screen: PullFiles) {
    val app = LocalApp.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val address = "${path("/repos/", screen.repo)}/pulls/${screen.number}"
    val load = keep("load") { Load(app) { app.api!!.all("$address/files") } }
    val review = keep("review") {
        Load(app) { reviewState(app.api!!, screen.repo, screen.number) }
    }
    val state = review.value
    // Shown at once and corrected by GitHub's answer, because waiting for it after every file would feel slow.
    val viewed = keep("viewed") { mutableStateMapOf<String, Boolean>() }
    fun seen(path: String) = viewed[path] ?: (state != null && path in state.viewed)
    var pick by keep("pick") { mutableStateOf<Pick?>(null) }
    val draft = keep("draft") { TextFieldState() }
    var list by remember { mutableStateOf(false) }

    val files = load.value.orEmpty()
    val names = files.map { it.text("filename") }
    val pager = rememberPagerState { files.size }
    LaunchedEffect(files.isNotEmpty()) { if (screen.path.isNotEmpty() && pager.currentPage == 0) names.indexOf(screen.path).takeIf { it > 0 }?.let { pager.scrollToPage(it) } }
    val file = files.getOrNull(pager.currentPage)
    val name = file?.text("filename").orEmpty()
    val finish = { finishReview(app, screen.repo, screen.number) { review.reload(); app.stack.filter { it.screen is IssueView }.forEach { it.reload() } } }

    fun mark(path: String, on: Boolean) {
        val pull = state ?: return
        viewed[path] = on
        app.scope.launch {
            try { app.api!!.graph(if (on) Queries.VIEWED else Queries.NOT_VIEWED, "pull" to pull.id, "path" to path) } catch (e: ApiError) { viewed[path] = !on; app.toast(app.failed(e)) } catch (e: java.io.IOException) { viewed[path] = !on; app.toast(app.failed(e)) }
        }
    }

    Page(name.substringAfterLast('/').ifEmpty { "Files changed" }, name.substringBeforeLast('/', "").ifEmpty { "${screen.repo} #${screen.number}" }, flat = true, actions = {
        if (files.isNotEmpty()) IconButton({ list = true }) { Icon(Icons.AutoMirrored.Rounded.List, "All files") }
        if (file != null) Menu(
            if (state != null) (if (seen(name)) "Not viewed" else "Viewed") to { mark(name, !seen(name)) } else null,
            "Copy file name" to { app.copyText(name) },
            if (state?.pending != null) "Throw away my review" to {
                app.form = Form("Throw away your review?", "${count(state.waiting, "comment")} that you have not sent will be deleted.", ok = "Throw away", danger = true) {
                    app.api!!.graph(Queries.DROP_REVIEW, "id" to state.pending.text("id"))
                    review.reload()
                }
            } else null,
        )
    }, bottom = {
        val picked = pick
        Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)) {
            Column(Modifier.navigationBarsPadding().padding(16.dp, 12.dp).animateContentSize()) {
                if (picked != null && state != null && file != null) NoteBox(app, state, file, picked, draft, { pick = null }) { review.reload() }
                else if (files.isNotEmpty()) Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                    val left = names.filterNot(::seen)
                    val last = left.isEmpty() || (left.size == 1 && left[0] == name)
                    FilledTonalButton({ finish() }, Modifier.height(56.dp)) { Text(if (state != null && state.waiting > 0) "Finish · ${state.waiting}" else "Finish") }
                    Button({
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        val here = pager.currentPage
                        if (!seen(name)) mark(name, true)
                        // the next one that is still unread, and from the start again after the last
                        val next = (names.indices.drop(here + 1) + names.indices.take(here)).firstOrNull { !seen(names[it]) }
                        if (next != null) scope.launch { pager.animateScrollToPage(next) } else finish()
                    }, Modifier.weight(1f).height(56.dp), enabled = state != null) {
                        Icon(Icons.Rounded.Check, null)
                        Text(if (last) "All read" else "Viewed, next", Modifier.padding(start = 8.dp), style = MaterialTheme.typography.titleMedium)
                    }
                }
            }
        }
    }) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            if (files.isNotEmpty()) {
                val read = names.count(::seen)
                LinearProgressIndicator({ read.toFloat() / files.size }, Modifier.fillMaxWidth().padding(horizontal = 20.dp))
                Row(Modifier.fillMaxWidth().padding(20.dp, 6.dp), Arrangement.SpaceBetween) {
                    Small("File ${pager.currentPage + 1} of ${files.size}")
                    Small("$read viewed")
                }
            }
            review.error?.let { Message("Comments can't be shown: $it", review::reload) }
            Loaded(load, Modifier.weight(1f)) {
                if (files.isEmpty()) Message("No files changed.")
                else HorizontalPager(pager, Modifier.fillMaxSize(), beyondViewportPageCount = 1, key = { names.getOrElse(it) { _ -> "$it" } }) { page ->
                    val shown = files[page]
                    FilePage(app, screen, shown, state, pick?.takeIf { it.path == shown.text("filename") }, { review.reload() }) { pick = it }
                }
            }
        }
    }

    if (list) ModalBottomSheet({ list = false }) {
        LazyColumn(contentPadding = PaddingValues(16.dp, 0.dp, 16.dp, 32.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            itemsIndexed(files) { i, one ->
                val path = one.text("filename")
                val notes = state?.threads?.count { it.str("path") == path && !it.optBoolean("isResolved") } ?: 0
                Item(
                    path.substringAfterLast('/'), listOfNotNull(path.substringBeforeLast('/', "").ifEmpty { null }, changes(one), if (notes > 0) count(notes, "open comment") else null).joinToString(" · "),
                    if (seen(path)) Icons.Rounded.Check else FileIcon, Pos(i, files.size), badge = if (i == pager.currentPage) ({ Badge("Here", MaterialTheme.colorScheme.primary) }) else null,
                ) {
                    list = false
                    scope.launch { pager.scrollToPage(i) }
                }
            }
        }
    }
}

private fun changes(file: JSONObject) = "+${file.optInt("additions")} −${file.optInt("deletions")}"

@Composable
private fun FilePage(app: AppState, screen: PullFiles, file: JSONObject, state: ReviewState?, pick: Pick?, reload: () -> Unit, choose: (Pick?) -> Unit) {
    val name = file.text("filename")
    val lines = remember(file) { readPatch(file.str("patch").orEmpty()) }
    val colors = keep("colors") { DiffColors(app, screen.repo) }
    LaunchedEffect(file) { colors.load(file, lines) }
    val threads = state?.threads.orEmpty().filter { it.str("path") == name }
    val here = threads.filter { !it.optBoolean("isOutdated") }.groupBy { it.str("diffSide") to it.optInt("line") }
    val known = lines.map { it.side to it.number }.toSet()
    // Comments on code that has changed since, or that is not part of this view, have no line to stand under.
    val loose = threads.filter { it.optBoolean("isOutdated") || (it.str("diffSide") to it.optInt("line")) !in known }
    LazyColumn(Modifier.fillMaxSize(), rememberLazyListState(), PaddingValues(bottom = 24.dp)) {
        item {
            Small(listOfNotNull(when (file.str("status")) { "added" -> "New file"; "removed" -> "Deleted"; "renamed" -> "Renamed from ${file.text("previous_filename")}"; else -> null }, changes(file)).joinToString(" · "), Modifier.padding(20.dp, 4.dp, 20.dp, 8.dp))
        }
        loose.forEach { thread -> item(thread.text("id")) { ThreadCard(app, screen, state!!, thread, reload) } }
        if (lines.isEmpty()) item {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                // GitHub leaves the lines out both for pictures and for changes that are too big.
                Message(if (file.optInt("changes") > 0) "This change is too big for GitHub to send." else "There are no lines to show, for example because it is a picture.")
                val context = LocalContext.current
                FilledTonalButton({ context.browse(addressOf(screen)!!) }) { Text("Open in browser") }
            }
        }
        itemsIndexed(lines) { i, line ->
            val picked = pick != null && i in pick.first..pick.last
            DiffRow(line, name, colors.of(name, line), picked, if (state == null || line.kind == '@') null else ({
                val old = pick
                choose(
                    when {
                        old == null || lines[old.first].hunk != line.hunk -> Pick(name, i, i)
                        old.first == i && old.last == i -> null
                        i < old.first -> Pick(name, i, old.last)
                        else -> Pick(name, old.first, i)
                    },
                )
            }))
            here[line.side to line.number]?.forEach { ThreadCard(app, screen, state!!, it, reload) }
        }
    }
}

/** Writing a comment on the picked lines, with the code still in sight above it. */
@Composable
private fun NoteBox(app: AppState, state: ReviewState, file: JSONObject, pick: Pick, draft: TextFieldState, close: () -> Unit, reload: () -> Unit) {
    val lines = remember(file) { readPatch(file.str("patch").orEmpty()) }
    val first = lines.getOrNull(pick.first) ?: return
    val last = lines.getOrNull(pick.last) ?: return
    val many = pick.first != pick.last
    val code = lines.subList(pick.first, pick.last + 1)

    fun place() = arrayOf(
        "path" to pick.path, "line" to last.number, "side" to last.side,
        "startLine" to if (many) first.number else null, "startSide" to if (many) first.side else null,
    )
    fun send(message: String, block: suspend (String) -> Unit) = app.act {
        block(draft.text.toString())
        draft.clearText()
        close()
        app.toast(message)
        reload()
    }

    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(if (many) "Lines ${first.number}–${last.number}" else "Line ${last.number}", style = MaterialTheme.typography.titleMedium)
            Small("Tap another line to include more")
        }
        IconButton(close) { Icon(Icons.Rounded.Close, "Cancel") }
    }
    OutlinedTextField(draft, Modifier.fillMaxWidth().padding(vertical = 8.dp), placeholder = { Text("What do you think?") }, shape = MaterialTheme.shapes.large, lineLimits = TextFieldLineLimits.MultiLine(2, 6))
    val ready = draft.text.isNotBlank() && !app.busy
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
        // Only lines that exist after the change can be replaced by a suggestion.
        if (code.none { it.kind == '-' }) TextButton({
            draft.setTextAndPlaceCursorAtEnd(listOf(draft.text.toString().trim(), "```suggestion\n${code.joinToString("\n") { it.text }}\n```").filter { it.isNotEmpty() }.joinToString("\n\n"))
        }) { Text("Suggest") }
        Column(Modifier.weight(1f)) {}
        // GitHub allows one open review for each person, so a single comment can't be sent past it.
        if (state.pending == null) TextButton({
            send("Comment sent") { body ->
                val thread = json(*place(), "body" to body)
                listOf("startLine", "startSide").forEach { if (thread.isNull(it)) thread.remove(it) }
                app.api!!.graph(Queries.NOTE_NOW, "pull" to state.id, "threads" to JSONArray(listOf(thread)))
            }
        }, enabled = ready) { Text("Send now") }
        Button({ send("Added. Finish the review to send it.") { body -> app.api!!.graph(Queries.ADD_NOTE, "pull" to state.id, "body" to body, *place()) } }, enabled = ready) { Text("Add to review") }
    }
}

/** A conversation about a piece of code. Settled ones fold up so that they do not get in the way. */
@Composable
private fun ThreadCard(app: AppState, screen: PullFiles, state: ReviewState, thread: JSONObject, reload: () -> Unit) {
    val notes = thread.need("comments").list("nodes")
    val resolved = thread.optBoolean("isResolved")
    var open by keep("open${thread.text("id")}") { mutableStateOf(!resolved) }
    fun change(query: String, vararg values: Pair<String, Any?>) = app.act { app.api!!.graph(query, *values); reload() }

    Surface(Modifier.fillMaxWidth().padding(12.dp, 6.dp), RoundedCornerShape(20.dp), MaterialTheme.colorScheme.surfaceContainerHigh) {
        Column(Modifier.padding(16.dp, 12.dp), Arrangement.spacedBy(10.dp)) {
            if (thread.optBoolean("isOutdated")) Small("On line ${thread.optInt("originalLine")} of an older version")
            if (!open) Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                Small("${if (resolved) "Resolved" else "Hidden"} · ${count(notes.size, "comment")}")
                TextButton({ open = true }) { Text("Show") }
            } else {
                notes.forEach { Note(app, it, reload) }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (thread.optBoolean("viewerCanReply")) TextButton({
                        app.form = Form("Reply", fields = listOf(TextInput("Text", lines = 4, required = true)), ok = "Send") { a ->
                            val started = state.pending
                            if (started != null) app.api!!.graph(Queries.REPLY_IN_REVIEW, "thread" to thread.text("id"), "review" to started.text("id"), "body" to a.text(0))
                            else app.api!!.post("${path("/repos/", screen.repo)}/pulls/${screen.number}/comments/${notes.first().optLong("databaseId")}/replies", json("body" to a.text(0)))
                            reload()
                        }
                    }) { Text("Reply") }
                    if (!resolved && thread.optBoolean("viewerCanResolve")) TextButton({ open = false; change(Queries.RESOLVE, "id" to thread.text("id")) }) { Text("Resolve") }
                    if (resolved && thread.optBoolean("viewerCanUnresolve")) TextButton({ change(Queries.UNRESOLVE, "id" to thread.text("id")) }) { Text("Reopen") }
                    if (resolved) TextButton({ open = false }) { Text("Hide") }
                }
            }
        }
    }
}

@Composable
private fun Note(app: AppState, note: JSONObject, reload: () -> Unit) {
    val face = Face(note.at("user"))
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            Avatar(face.name, face.url, 32.dp)
            Column(Modifier.weight(1f)) {
                Text(face.name, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium)
                Small(ago(note.str("created_at")))
            }
            if (note.str("state") == "PENDING") Badge("Not sent yet", MaterialTheme.colorScheme.tertiary)
            Menu(
                "Copy text" to { app.copyText(note.text("body")) },
                if (note.optBoolean("viewerCanUpdate")) "Edit" to {
                    app.form = Form("Edit comment", fields = listOf(TextInput("Text", note.text("body"), 5, true))) { a -> app.api!!.graph(Queries.EDIT_NOTE, "id" to note.text("id"), "body" to a.text(0)); reload() }
                } else null,
                if (note.optBoolean("viewerCanDelete")) "Delete" to {
                    app.form = Form("Delete this comment?", ok = "Delete", danger = true) { app.api!!.graph(Queries.DELETE_NOTE, "id" to note.text("id")); reload() }
                } else null,
            )
        }
        NoteBody(note)
    }
}

/** Code in a comment gets a box of its own. A web view for each comment would make swiping stutter. */
@Composable
private fun NoteBody(note: JSONObject) {
    val body = note.text("body").replace("\r\n", "\n")
    if ("```" !in body) {
        Text(remember(body) { AnnotatedString.fromHtml(note.str("body_html") ?: body) }.let { it.subSequence(0, it.text.trimEnd().length) }, style = MaterialTheme.typography.bodyMedium)
        return
    }
    body.split("```").forEachIndexed { i, part ->
        if (i % 2 == 0) part.trim().takeIf { it.isNotEmpty() }?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
        else {
            val suggestion = part.startsWith("suggestion")
            if (suggestion) Small("Suggested change", color = Added)
            Text(
                part.substringAfter('\n').trimEnd('\n'), style = CodeStyle,
                modifier = Modifier.fillMaxWidth().background(if (suggestion) Added.copy(alpha = .15f) else MaterialTheme.colorScheme.surfaceContainerHighest, RoundedCornerShape(12.dp)).padding(12.dp, 8.dp),
            )
        }
    }
}
