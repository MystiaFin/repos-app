package dev.repos.client

import android.net.Uri
import android.text.TextUtils
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import org.json.JSONObject

/** [name] is what GraphQL calls a reaction and [key] is what REST calls the same one. */
private class Reaction(val name: String, val key: String, val emoji: String, val label: String)

private val Reactions = listOf(
    Reaction("THUMBS_UP", "+1", "👍", "Thumbs up"), Reaction("THUMBS_DOWN", "-1", "👎", "Thumbs down"), Reaction("LAUGH", "laugh", "😄", "Laugh"), Reaction("HOORAY", "hooray", "🎉", "Hooray"),
    Reaction("CONFUSED", "confused", "😕", "Confused"), Reaction("HEART", "heart", "❤️", "Heart"), Reaction("ROCKET", "rocket", "🚀", "Rocket"), Reaction("EYES", "eyes", "👀", "Eyes"),
)

/** One link under a post. Tapping it calls the screen with app://[action]/ and the key of the post. */
class Tool(val action: String, val label: String, val on: Boolean = false)

private fun reactions(post: JSONObject): List<Tool> {
    val counts = post.at("reactions")
    val groups = post.list("reactionGroups")
    return Reactions.mapNotNull { r ->
        val group = groups.firstOrNull { it.str("content") == r.name }
        val count = counts?.optInt(r.key) ?: group?.need("reactors")?.optInt("totalCount") ?: 0
        if (count == 0) null else Tool("react", "${r.emoji} $count", group?.optBoolean("viewerHasReacted") == true)
    }
}

/** A post as HTML. One page with all of them is much lighter than one web view for each. */
fun postHtml(post: JSONObject, id: String, focus: String, note: String? = null, links: String = "", tools: List<Tool> = emptyList(), reply: Boolean = false): String = buildString {
    val face = Face(post.at("user"))
    val profile = "app://user/${Uri.encode(face.name)}"
    val kinds = listOfNotNull("post", "reply".takeIf { reply }, "here".takeIf { id.isNotEmpty() && id == focus })
    append(if (kinds.size == 1) "<div class=post>" else "<div class='${kinds.joinToString(" ")}'>")
    append("<div class=head><a href='$profile'><span class=face>").append(TextUtils.htmlEncode(face.name.take(1).uppercase()))
    Faces.address(face.url)?.let { append("<i style='background-image:url(").append(TextUtils.htmlEncode("\"$it\"")).append(")'></i>") }
    append("</span></a><div><a class=who href='$profile'>").append(TextUtils.htmlEncode(face.name)).append("</a><div class=when>")
    append(TextUtils.htmlEncode(listOfNotNull(note, ago(post.str("created_at"))).joinToString(" · "))).append(links)
    append("</div></div></div>")
    append(post.str("body_html") ?: if (note == null) "<p class=when>No text.</p>" else "")

    val key = Uri.encode(post.text("node_id"))
    // GitHub leaves reactions out of the posts that can't have any.
    val canReact = key.isNotEmpty() && (post.has("reactions") || post.has("reactionGroups"))
    val all = (if (canReact) reactions(post) + Tool("react", "React") else emptyList()) + tools
    val share = if (id.isEmpty()) "" else "<a class=pill href='app://share/${Uri.encode(id)}'>Share</a>"
    if (all.isNotEmpty() || share.isNotEmpty()) all.joinTo(this, "", "<div class=foot>", "$share</div>") { "<a class='pill${if (it.on) " on" else ""}' href='app://${it.action}/$key'>${TextUtils.htmlEncode(it.label)}</a>" }
    append("</div>")
}

/** Asks which reactions the person wants on a post, starting from the ones already there, and sends only the difference. */
fun react(app: AppState, subject: String, reload: () -> Unit) = app.act {
    val mine = app.api!!.graph(Queries.MY_REACTIONS, "id" to subject).need("node").list("reactionGroups").filter { it.optBoolean("viewerHasReacted") }.map { it.text("content") }
    app.form = Form("React", fields = Reactions.map { Check("${it.emoji}  ${it.label}", it.name in mine) }) { a ->
        Reactions.forEachIndexed { i, reaction ->
            val wanted = a.checked(i)
            if (wanted != reaction.name in mine) app.api!!.graph(if (wanted) Queries.ADD_REACTION else Queries.REMOVE_REACTION, "id" to subject, "content" to reaction.name)
        }
        reload()
    }
}

/** Shows [posts], which are pairs of the name that addresses use and the HTML, and scrolls to the one called [focus]. Must be directly inside the column that [scroll] moves. */
@Composable
fun PostList(posts: List<Pair<String, String>>, focus: String, repo: String, scroll: ScrollState, tap: (Uri) -> Unit) {
    val context = LocalContext.current
    val page = addressOf(LocalEntry.current.screen)
    val action: (Uri) -> Unit = { if (it.host == "share") context.share("$page#${it.lastPathSegment}") else tap(it) }
    var target by remember { mutableIntStateOf(0) }
    var moved by keep("moved") { mutableStateOf(false) }
    if (scroll.interactionSource.collectIsDraggedAsState().value) moved = true
    // Text and pictures above it are still being laid out at first, so this follows the comment until the person scrolls.
    LaunchedEffect(target, scroll.maxValue) { if (target > 0 && !moved) scroll.scrollTo(target) }
    val at = posts.indexOfFirst { it.first == focus }
    if (at <= 0) HtmlView(posts.joinToString("") { it.second }, repo, action = action)
    else {
        // The linked comment starts a page of its own, so that its place on the screen is known.
        HtmlView("<style>body{padding-bottom:0}</style>" + posts.take(at).joinToString("") { it.second }, repo, action = action)
        Box(Modifier.onGloballyPositioned { target = it.positionInParent().y.toInt() }) {
            HtmlView("<style>body{padding-top:0}</style>" + posts.drop(at).joinToString("") { it.second }, repo, action = action)
        }
    }
}

/** The box at the bottom for writing a comment. The text is only cleared once GitHub has taken it. */
@Composable
fun CommentBar(draft: TextFieldState, hint: String = "Write a comment", above: @Composable () -> Unit = {}, send: suspend (String) -> Unit) {
    val app = LocalApp.current
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Column(Modifier.navigationBarsPadding()) {
            above()
            Row(Modifier.padding(16.dp, 8.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                OutlinedTextField(draft, Modifier.weight(1f), placeholder = { Text(hint) }, shape = MaterialTheme.shapes.extraLarge, lineLimits = TextFieldLineLimits.MultiLine(1, 5))
                FilledIconButton({
                    app.act {
                        send(draft.text.toString())
                        draft.clearText()
                    }
                }, enabled = draft.text.isNotBlank() && !app.busy) { Icon(Icons.AutoMirrored.Rounded.Send, "Send") }
            }
        }
    }
}
