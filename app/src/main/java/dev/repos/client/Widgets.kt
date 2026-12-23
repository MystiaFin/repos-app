package dev.repos.client

import android.text.format.DateUtils
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.time.Instant

private fun icon(name: String, path: String) = ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f)
    .addPath(addPathNodes(path), fill = SolidColor(Color.Black)).build()

val FolderIcon = icon("folder", "M10,4H4C2.9,4 2,4.9 2,6v12c0,1.1 0.9,2 2,2h16c1.1,0 2,-0.9 2,-2V8c0,-1.1 -0.9,-2 -2,-2h-8L10,4z")
val FileIcon = icon("file", "M14,2H6C4.9,2 4,2.9 4,4v16c0,1.1 0.9,2 2,2h12c1.1,0 2,-0.9 2,-2V8L14,2zM6,20V4h7v5h5v11H6z")

val BranchIcon = icon("branch", "M6,3a3,3 0 0,0 -1,5.8v6.4a3,3 0 1,0 2,0V13.5c1,-1 2.5,-1.3 5,-1.5c3.2,-0.3 5.6,-1.2 5.9,-4.2A3,3 0 1,0 15.9,7.7c-0.3,1.6 -1.6,2 -4.1,2.3c-1.9,0.2 -3.5,0.5 -4.8,1.2V8.8A3,3 0 0,0 6,3z")
val HistoryIcon = icon("history", "M13,3a9,9 0 0,0 -9,9H1l4,4 4,-4H6a7,7 0 1,1 2.05,4.95l-1.42,1.42A9,9 0 1,0 13,3zM12,8v5l4.28,2.54 0.72,-1.21 -3.5,-2.08V8H12z")
val TagIcon = icon("tag", "M21.4,11.6l-9,-9C12,2.2 11.5,2 11,2H4C2.9,2 2,2.9 2,4v7c0,0.5 0.2,1 0.6,1.4l9,9c0.8,0.8 2,0.8 2.8,0l7,-7C22.2,13.6 22.2,12.4 21.4,11.6zM6.5,8A1.5,1.5 0 1,1 6.5,5A1.5,1.5 0 1,1 6.5,8z")
val ArchiveIcon = icon("archive", "M20.5,5.2l-1.4,-1.7C18.9,3.2 18.5,3 18,3H6C5.5,3 5.1,3.2 4.9,3.5L3.5,5.2C3.2,5.6 3,6 3,6.5V19c0,1.1 0.9,2 2,2h14c1.1,0 2,-0.9 2,-2V6.5C21,6 20.8,5.6 20.5,5.2zM12,17.5L6.5,12H10v-2h4v2h3.5L12,17.5zM5.1,5l0.8,-1h12l0.9,1H5.1z")

val PullIcon = icon("pull", "M6,3a3,3 0 0,0 -1,5.8v6.4a3,3 0 1,0 2,0V8.8A3,3 0 0,0 6,3zM13,2L9.5,5.5L13,9V6.5h2c1,0 2,0.7 2,2v6.7a3,3 0 1,0 2,0V8.5c0,-2.5 -1.8,-4 -4,-4h-2V2z")
val DotIcon = icon("issue", "M12,2a10,10 0 1,0 0,20a10,10 0 1,0 0,-20zM12,4a8,8 0 1,1 0,16a8,8 0 1,1 0,-16zM12,9.5a2.5,2.5 0 1,0 0,5a2.5,2.5 0 1,0 0,-5z")
val UploadIcon = icon("upload", "M9,16h6v-6h4l-7,-7 -7,7h4v6zM5,18h14v2H5v-2z")
val LinkIcon = icon("link", "M3.9,12c0,-1.71 1.39,-3.1 3.1,-3.1h4V7H7c-2.76,0 -5,2.24 -5,5s2.24,5 5,5h4v-1.9H7c-1.71,0 -3.1,-1.39 -3.1,-3.1zM8,13h8v-2H8v2zM17,7h-4v1.9h4c1.71,0 3.1,1.39 3.1,3.1s-1.39,3.1 -3.1,3.1h-4V17h4c2.76,0 5,-2.24 5,-5s-2.24,-5 -5,-5z")
val DownloadIcon = icon("download", "M19,9h-4V3H9v6H5l7,7 7,-7zM5,18v2h14v-2H5z")

val TalkIcon = icon("talk", "M4,2h12c1.1,0 2,0.9 2,2v8c0,1.1 -0.9,2 -2,2H8l-4,4v-4C2.9,14 2,13.1 2,12V4C2,2.9 2.9,2 4,2zM20,7c1.1,0 2,0.9 2,2v8c0,1.1 -0.9,2 -2,2v3l-3,-3h-6c-1.1,0 -2,-0.9 -2,-2v-1h7c2.2,0 4,-1.8 4,-4V7z")
val ForkIcon = icon("fork", "M6,2a3,3 0 0,0 -1,5.8V10c0,1.7 1.3,3 3,3h3v3.2a3,3 0 1,0 2,0V13h3c1.7,0 3,-1.3 3,-3V7.8a3,3 0 1,0 -2,0V10c0,0.6 -0.4,1 -1,1H8c-0.6,0 -1,-0.4 -1,-1V7.8A3,3 0 0,0 6,2z")
val EyeIcon = icon("eye", "M12,4.5C7,4.5 2.7,7.6 1,12c1.7,4.4 6,7.5 11,7.5s9.3,-3.1 11,-7.5C21.3,7.6 17,4.5 12,4.5zM12,17a5,5 0 1,1 0,-10a5,5 0 1,1 0,10zM12,9a3,3 0 1,0 0,6a3,3 0 1,0 0,-6z")
val PinIcon = icon("pin", "M16,9V4h1c0.55,0 1,-0.45 1,-1s-0.45,-1 -1,-1H7C6.45,2 6,2.45 6,3s0.45,1 1,1h1v5c0,1.66 -1.34,3 -3,3v2h5.97v7l1,1 1,-1v-7H19v-2C17.34,12 16,10.66 16,9z")
val ShareIcon = icon("share", "M18,16.1c-0.8,0 -1.4,0.3 -2,0.8L8.9,12.7C9,12.5 9,12.2 9,12s0,-0.5 -0.1,-0.7L16,7.2C16.5,7.7 17.2,8 18,8c1.7,0 3,-1.3 3,-3s-1.3,-3 -3,-3 -3,1.3 -3,3c0,0.2 0,0.5 0.1,0.7L8,9.8C7.5,9.3 6.8,9 6,9c-1.7,0 -3,1.3 -3,3s1.3,3 3,3c0.8,0 1.5,-0.3 2,-0.8l7.1,4.2c-0.1,0.2 -0.1,0.4 -0.1,0.6 0,1.6 1.3,2.9 2.9,2.9s2.9,-1.3 2.9,-2.9 -1.3,-2.9 -2.8,-2.9z")
val OrganizationIcon = icon("organization", "M12,7V3H2v18h20V7H12zM6,19H4v-2h2v2zM6,15H4v-2h2v2zM6,11H4V9h2v2zM6,7H4V5h2v2zM10,19H8v-2h2v2zM10,15H8v-2h2v2zM10,11H8V9h2v2zM10,7H8V5h2v2zM20,19h-8v-2h2v-2h-2v-2h2v-2h-2V9h8v10z")

val Mono = FontFamily.Monospace

/** Big titles shrink as the page scrolls. [flat] pages keep a small bar, to leave room for code. [link] is what the share button sends. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun Page(
    title: String,
    subtitle: String? = null,
    flat: Boolean = false,
    link: String? = addressOf(LocalEntry.current.screen),
    onBack: (() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
    fab: @Composable () -> Unit = {},
    bottom: @Composable () -> Unit = {},
    content: @Composable (PaddingValues) -> Unit,
) {
    val app = LocalApp.current
    val goBack = onBack ?: if (app.stack.size > 1) app::back else null
    val background = MaterialTheme.colorScheme.surfaceContainer
    val colors = TopAppBarDefaults.topAppBarColors(containerColor = background, scrolledContainerColor = background)
    val navigation = @Composable { if (goBack != null) IconButton(goBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") } }
    val context = LocalContext.current
    val buttons: @Composable RowScope.() -> Unit = {
        if (link != null) {
            var open by remember { mutableStateOf(false) }
            Box {
                IconButton({ open = true }) { Icon(ShareIcon, "Share") }
                DropdownMenu(open, { open = false }, shape = MaterialTheme.shapes.large) {
                    DropdownMenuItem({ Text("Share link") }, { open = false; context.share(link) })
                    DropdownMenuItem({ Text("Copy link") }, { open = false; context.copy(link) })
                    DropdownMenuItem({ Text("Open in browser") }, { open = false; context.browse(link) })
                }
            }
        }
        actions()
    }
    val heading = @Composable { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) }
    val under = subtitle?.let { @Composable { Text(it, maxLines = 1, overflow = TextOverflow.Ellipsis) } }
    val behavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    Scaffold(
        modifier = if (flat) Modifier else Modifier.nestedScroll(behavior.nestedScrollConnection),
        containerColor = background,
        topBar = {
            if (flat) TopAppBar(title = heading, subtitle = under ?: {}, navigationIcon = navigation, actions = buttons, colors = colors)
            else LargeFlexibleTopAppBar(
                title = heading, subtitle = under, navigationIcon = navigation, actions = buttons,
                colors = colors, scrollBehavior = behavior,
            )
        },
        floatingActionButton = fab,
        bottomBar = bottom,
        content = content,
    )
}

@Composable
fun Small(text: String, modifier: Modifier = Modifier, maxLines: Int = Int.MAX_VALUE, color: Color = MaterialTheme.colorScheme.onSurfaceVariant) =
    Text(text, modifier, color = color, style = MaterialTheme.typography.bodyMedium, maxLines = maxLines, overflow = TextOverflow.Ellipsis)

@Composable
fun Badge(text: String, color: Color = MaterialTheme.colorScheme.secondary) =
    Text(
        text,
        Modifier.clip(RoundedCornerShape(50)).background(color.copy(alpha = .16f)).padding(8.dp, 2.dp),
        color = color, style = MaterialTheme.typography.labelSmall, maxLines = 1,
    )

/** Place in a group, which decides which corners of the row are round. */
class Pos(val index: Int = 0, val count: Int = 1)

/** The one row shape used by every list and every setting. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun Item(
    title: String,
    detail: String? = null,
    icon: ImageVector? = null,
    pos: Pos = Pos(),
    danger: Boolean = false,
    mono: Boolean = false,
    badge: @Composable (() -> Unit)? = null,
    trailing: @Composable (() -> Unit)? = null,
    face: Face? = null,
    onClick: (() -> Unit)? = null,
) {
    val scheme = MaterialTheme.colorScheme
    val color = if (danger) scheme.error else scheme.onSurface
    val shapes = ListItemDefaults.segmentedShapes(pos.index, pos.count)
    val colors = ListItemDefaults.segmentedColors(
        containerColor = scheme.surfaceBright, contentColor = color, leadingContentColor = if (danger) color else scheme.primary,
    )
    val leading: @Composable (() -> Unit)? = when {
        face != null -> ({ FaceIcon(face, icon) })
        icon != null -> ({ Icon(icon, null, Modifier.size(24.dp)) })
        else -> null
    }
    val supporting: @Composable (() -> Unit)? = detail?.let { { Text(it, maxLines = 3, overflow = TextOverflow.Ellipsis) } }
    val content = @Composable {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, Modifier.weight(1f, fill = false), maxLines = 2, overflow = TextOverflow.Ellipsis, fontFamily = if (mono) Mono else null)
            badge?.invoke()
        }
    }
    if (onClick == null) SegmentedListItem(shapes, leadingContent = leading, trailingContent = trailing, supportingContent = supporting, colors = colors, content = content)
    else SegmentedListItem(onClick, shapes, leadingContent = leading, trailingContent = trailing, supportingContent = supporting, colors = colors, content = content)
}

/** The three-dot menu. */
@Composable
fun Menu(vararg entries: Pair<String, () -> Unit>?) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton({ open = true }) { Icon(Icons.Rounded.MoreVert, "More") }
        DropdownMenu(open, { open = false }, shape = MaterialTheme.shapes.large) {
            entries.filterNotNull().forEach { (label, action) -> DropdownMenuItem({ Text(label) }, { open = false; action() }) }
        }
    }
}

@Composable
fun Chips(options: List<String>, value: String, set: (String) -> Unit) = Row(
    Modifier.horizontalScroll(rememberScrollState()).padding(bottom = 10.dp), Arrangement.spacedBy(8.dp),
) { options.forEach { FilterChip(it == value, { set(it) }, { Text(it) }) } }

/** Asks where to save, then streams the file there. Call the result with a file name and an address. */
@Composable
fun rememberDownload(): (name: String, address: String, accept: String) -> Unit {
    val app = LocalApp.current
    val context = LocalContext.current
    val wanted = keep("download") { arrayOf("", "") }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        // This can take minutes, so it does not go through act, which would block every other button.
        if (uri != null) app.scope.launch {
            app.toast("Downloading…")
            try {
                app.api!!.download(wanted[0], context.contentResolver.openOutputStream(uri)!!, wanted[1])
                app.toast("Saved to your phone")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                app.toast(app.failed(e))
            }
        }
    }
    return { name, address, accept -> wanted[0] = address; wanted[1] = accept; launcher.launch(name) }
}

/** A titled block of rows. [inset] is the space at the sides, which a list already has. */
@Composable
fun Group(title: String? = null, vararg rows: (@Composable (Pos) -> Unit)?, inset: Dp = 16.dp) {
    val shown = rows.filterNotNull()
    if (shown.isEmpty()) return
    Column(Modifier.padding(horizontal = inset), Arrangement.spacedBy(2.dp)) {
        if (title != null) Text(
            title, Modifier.padding(4.dp, 20.dp, 4.dp, 8.dp),
            color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleSmall,
        )
        shown.forEachIndexed { i, row -> row(Pos(i, shown.size)) }
    }
}

@Composable
fun Message(text: String, retry: (() -> Unit)? = null) = Column(
    Modifier.fillMaxWidth().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally,
) {
    Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant)
    if (retry != null) TextButton(retry) { Text("Try again") }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun Spinner() = Box(Modifier.fillMaxWidth().padding(40.dp), Alignment.Center) { LoadingIndicator() }

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun Refreshable(refreshing: Boolean, refresh: () -> Unit, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val state = rememberPullToRefreshState()
    PullToRefreshBox(
        refreshing, refresh, modifier.fillMaxSize(), state,
        indicator = { PullToRefreshDefaults.LoadingIndicator(state, refreshing, Modifier.align(Alignment.TopCenter)) },
    ) { content() }
}

@Composable
fun <T : Any> Loaded(load: Load<T>, modifier: Modifier = Modifier, content: @Composable (T) -> Unit) {
    Refreshable(load.loading && load.value != null, load::reload, modifier) {
        val value = load.value
        val error = load.error
        when {
            value != null -> content(value)
            error != null -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) { Message(error, load::reload) }
            else -> Spinner()
        }
    }
}

@Composable
fun PagedList(pages: Pages, empty: String, modifier: Modifier = Modifier, header: @Composable (() -> Unit)? = null, refresh: () -> Unit = pages::reload, row: @Composable (JSONObject, Pos) -> Unit) {
    val state = keep("scroll${System.identityHashCode(pages)}") { LazyListState() }
    Refreshable(pages.loading && pages.page == 1 && pages.items.isNotEmpty(), refresh, modifier) {
        LazyColumn(Modifier.fillMaxSize(), state, ListPadding, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            if (header != null) item { header() }
            itemsIndexed(pages.items) { i, it -> row(it, Pos(i, pages.items.size)) }
            item {
                val error = pages.error
                when {
                    error != null -> Message(error, pages::more)
                    !pages.done -> { Spinner(); LaunchedEffect(pages.page) { pages.more() } }
                    pages.items.isEmpty() -> Message(empty)
                }
            }
        }
    }
}

val ListPadding = PaddingValues(16.dp, 8.dp, 16.dp, 112.dp)

fun ago(iso: String?): String = iso?.let {
    runCatching {
        DateUtils.getRelativeTimeSpanString(Instant.parse(it).toEpochMilli(), System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString()
    }.getOrNull()
}.orEmpty()

fun size(bytes: Long) = when {
    bytes < 1024 -> "$bytes B"
    bytes < 1024 * 1024 -> "${bytes / 1024} KB"
    else -> "%.1f MB".format(bytes / 1048576.0)
}

fun count(n: Int, one: String, many: String = one + "s") = "$n ${if (n == 1) one else many}"

/** 950, 1.2k, 48k */
fun short(n: Int) = when {
    n < 1000 -> "$n"
    n < 9_950 -> "%.1fk".format(n / 1000.0)
    else -> "${n / 1000}k"
}

/** A number at the end of a row. */
fun number(n: Int): @Composable () -> Unit = { Small(short(n)) }

/** People often leave out the https:// when they fill in their website. */
fun web(site: String) = if (site.startsWith("http://") || site.startsWith("https://")) site else "https://$site"

sealed class Field(val label: String)
class TextInput(label: String, val value: String = "", val lines: Int = 1, val required: Boolean = false) : Field(label)
class Check(label: String, val value: Boolean, val face: Face? = null) : Field(label)
class Choice(label: String, val value: String, val options: List<String>) : Field(label)

/** A question the app asks in a dialog. The answers arrive in the order of the fields. */
class Form(
    val title: String,
    val text: String? = null,
    val fields: List<Field> = emptyList(),
    val ok: String = "Save",
    val danger: Boolean = false,
    val submit: suspend (List<Any>) -> Unit,
)

fun List<Any>.text(i: Int) = (this[i] as String).trim()
fun List<Any>.checked(i: Int) = this[i] as Boolean

@Composable
fun FormDialog(form: Form) {
    val app = LocalApp.current
    val scope = rememberCoroutineScope()
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val answers = remember {
        mutableStateListOf<Any>().apply {
            form.fields.forEach { add(when (it) { is TextInput -> TextFieldState(it.value); is Check -> it.value; is Choice -> it.value }) }
        }
    }
    val ready = !busy && form.fields.withIndex().all { (i, f) -> f !is TextInput || !f.required || (answers[i] as TextFieldState).text.isNotBlank() }
    AlertDialog(
        // A tap next to the dialog must not throw away what was written.
        onDismissRequest = { if (!busy && !answers.withIndex().any { (i, a) -> a is TextFieldState && a.text.toString() != (form.fields[i] as TextInput).value }) app.form = null },
        title = { Text(form.title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(12.dp)) {
                if (form.text != null) Text(form.text)
                form.fields.forEachIndexed { i, field -> FieldInput(field, answers[i]) { answers[i] = it } }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            Button(
                enabled = ready,
                colors = if (form.danger) ButtonDefaults.buttonColors(MaterialTheme.colorScheme.error, MaterialTheme.colorScheme.surface) else ButtonDefaults.buttonColors(),
                onClick = {
                    busy = true
                    error = null
                    // The app's own scope: a half-sent change must not be cut off if the dialog goes away.
                    app.scope.launch {
                        try {
                            form.submit(answers.map { if (it is TextFieldState) it.text.toString() else it })
                            if (app.form === form) app.form = null
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            error = app.failed(e)
                        }
                        busy = false
                    }
                },
            ) { Text(if (busy) "Working…" else form.ok) }
        },
        dismissButton = { TextButton({ app.form = null }, enabled = !busy) { Text("Cancel") } },
    )
}

@Composable
private fun ColumnScope.FieldInput(field: Field, value: Any, set: (Any) -> Unit) {
    when (field) {
        is TextInput -> OutlinedTextField(
            value as TextFieldState, Modifier.fillMaxWidth(), label = { Text(field.label) }, shape = MaterialTheme.shapes.large,
            lineLimits = if (field.lines == 1) TextFieldLineLimits.SingleLine else TextFieldLineLimits.MultiLine(field.lines, field.lines + 6),
        )
        is Check -> Row(Modifier.fillMaxWidth().clickable { set(!(value as Boolean)) }, verticalAlignment = Alignment.CenterVertically) {
            Checkbox(value as Boolean, { set(it) })
            field.face?.let { Box(Modifier.padding(end = 10.dp)) { Avatar(it.name, it.url, 32.dp) } }
            Text(field.label)
        }
        is Choice -> Column {
            if (field.label.isNotEmpty()) Small(field.label)
            field.options.forEach { option ->
                Row(Modifier.fillMaxWidth().clickable { set(option) }, verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(value == option, { set(option) })
                    Text(option)
                }
            }
        }
    }
}
