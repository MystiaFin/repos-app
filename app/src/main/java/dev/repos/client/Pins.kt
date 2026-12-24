package dev.repos.client

import android.content.SharedPreferences
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.roundToInt

/** The repos that stay on top of the list, in the person's own order. GitHub has no place for this, so it lives on the phone. */
class Pins(private val prefs: SharedPreferences?) {
    val names = mutableStateListOf<String>().apply { prefs?.getString("names", null)?.let { addAll(JSONArray(it).strings()) } }

    fun save() { prefs?.edit()?.putString("names", JSONArray(names.toList()).toString())?.apply() }
    fun toggle(name: String) { if (!names.remove(name)) names.add(name); save() }
    fun clear() { names.clear(); save() }

    fun rename(old: String, new: String?) {
        val at = names.indexOf(old)
        if (at < 0) return
        if (new == null) names.removeAt(at) else names[at] = new
        save()
    }

    /** Puts [name] at a place among the others, or takes it out when [place] is null. */
    fun move(name: String, place: Int?) {
        val others = names - name
        val wanted = if (place == null) others else others.take(place) + name + others.drop(place)
        if (wanted != names.toList()) { names.clear(); names += wanted }
    }
}

private const val SPLIT = "zone:rest"

/**
 * Holding a repo lifts it off the list. Above the line between the two parts it is pinned where it is let go, and below the line it is not pinned.
 * What moves under the finger is a copy, because the real row can be anywhere in the list by then.
 */
@Composable
fun PinnedList(repos: List<JSONObject>, state: LazyListState, header: @Composable () -> Unit) {
    val app = LocalApp.current
    val haptic = LocalHapticFeedback.current
    val names = app.pins.names
    val pinned = names.mapNotNull { app.repos[it] }
    val rest = repos.filter { it.text("full_name") !in names }
    var held by remember { mutableStateOf<JSONObject?>(null) }
    var top by remember { mutableFloatStateOf(0f) }
    var height by remember { mutableFloatStateOf(0f) }
    val pinnedNow by rememberUpdatedState(pinned.map { it.text("full_name") })
    val all by rememberUpdatedState(pinned + rest)

    fun place() {
        val name = held?.text("full_name") ?: return
        val seen = state.layoutInfo.visibleItemsInfo
        val middle = top + height / 2
        val line = seen.firstOrNull { it.key == SPLIT }
        val above = if (line != null) middle < line.offset + line.size / 2 else seen.any { info -> pinnedNow.any { "repo:$it" == info.key } }
        val others = pinnedNow - name
        val before = names.size

        if (!above) {
            app.pins.move(name, null)
        } else {
            // -1 when it is not pinned yet
            val current = pinnedNow.indexOf(name)

            val place = others.count { other ->
                val row = seen.firstOrNull { it.key == "repo:$other" }

                // a pinned row that is not on the screen can only have been scrolled away at the top
                if (row == null) return@count (seen.firstOrNull()?.index ?: 0) > 1

                val otherMiddle = row.offset + row.size / 2

                /*
                 * the edge that leads the way decides, so half a row is far enough. measuring both
                 * from the middle would need a whole one
                 */
                when {
                    current < 0 -> otherMiddle < middle
                    pinnedNow.indexOf(other) > current -> otherMiddle < top + height
                    else -> otherMiddle < top
                }
            }

            app.pins.move(name, place)
        }

        if (names.size != before) haptic.performHapticFeedback(HapticFeedbackType.LongPress)
    }

    // Keeps the list moving while the repo is held near the top or the bottom.
    LaunchedEffect(held != null) {
        while (held != null) {
            withFrameNanos { }
            val end = state.layoutInfo.viewportEndOffset
            val push = when { top < 0 -> top / 6; top + height > end -> (top + height - end) / 6; else -> 0f }
            if (push != 0f && state.scrollBy(push.coerceIn(-28f, 28f)) != 0f) place()
        }
    }

    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            Modifier.fillMaxSize().pointerInput(Unit) {
                awaitEachGesture {
                    val finger = awaitFirstDown(requireUnconsumed = false)

                    if (!awaitHold(finger)) return@awaitEachGesture

                    // rows are measured from the end of the space at the top
                    val y = finger.position.y + state.layoutInfo.viewportStartOffset
                    val row = state.layoutInfo.visibleItemsInfo.firstOrNull { y >= it.offset && y < it.offset + it.size }
                    val repo = row?.let { info -> all.firstOrNull { "repo:${it.text("full_name")}" == info.key } } ?: return@awaitEachGesture
                    top = row.offset.toFloat()
                    height = row.size.toFloat()
                    held = repo
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    try {
                        while (true) {
                            // The first pass comes before scrolling, pulling to refresh and tapping, so that none of them can take the finger away.
                            val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == finger.id } ?: break
                            top += change.positionChange().y
                            change.consume()
                            if (!change.pressed) break
                            place()
                        }
                    } finally {
                        held = null
                        app.pins.save()
                    }
                }
            },
            state, ListPadding, verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            item("finder") { header() }
            item("zone:pinned") { Title("Pinned") }
            if (pinned.isEmpty()) item("zone:hint") {
                Text(
                    if (held == null) "Hold a repo and drag it up here to pin it." else "Drop it here",
                    Modifier.padding(4.dp, 4.dp, 4.dp, 12.dp), if (held == null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary,
                )
            }
            itemsIndexed(pinned, { _, it -> "repo:${it.text("full_name")}" }) { i, repo -> Box(Modifier.animateItem().alpha(if (held?.text("full_name") == repo.text("full_name")) .3f else 1f)) { RepoRow(repo, Pos(i, pinned.size), held != null) } }
            item(SPLIT) { Title(if (held != null && held!!.text("full_name") in names) "Drag below here to unpin" else "All repos") }
            itemsIndexed(rest, { _, it -> "repo:${it.text("full_name")}" }) { i, repo -> Box(Modifier.animateItem().alpha(if (held?.text("full_name") == repo.text("full_name")) .3f else 1f)) { RepoRow(repo, Pos(i, rest.size), held != null) } }
            if (repos.isEmpty()) item { Message("No repos yet.") }
        }
        held?.let { repo ->
            Box(Modifier.offset { IntOffset(0, (top - state.layoutInfo.viewportStartOffset).roundToInt()) }.padding(horizontal = 16.dp).scale(1.03f).shadow(12.dp, RoundedCornerShape(20.dp))) { RepoRow(repo, Pos(), true) }
        }
    }
}

@Composable
private fun Title(text: String) = Text(text, Modifier.padding(4.dp, 10.dp, 4.dp, 6.dp), color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleSmall)

/*
 * true when the finger stayed down in one place long enough. compose has awaitLongPressOrCancellation
 * for this, but that gives up as soon as a row uses the touch for its own tap, which every row does
 */
private suspend fun AwaitPointerEventScope.awaitHold(finger: PointerInputChange): Boolean {
    val gaveUp = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
        while (true) {
            val changes = awaitPointerEvent(PointerEventPass.Initial).changes
            val current = changes.firstOrNull { it.id == finger.id } ?: break
            val moved = (current.position - finger.position).getDistance()

            // moving means scrolling, and a second finger means something else altogether
            if (!current.pressed || moved > viewConfiguration.touchSlop || changes.size > 1) break
        }

        true
    }

    // nothing comes back when the time ran out first
    return gaveUp == null
}
