package dev.repos.client

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

val Added = Color(0xFF2EA043)
val Removed = Color(0xFFE5534B)

/** One line of a change. [old] and [new] are its numbers before and after, and 0 where it does not exist. [changed] is the part that differs from the line it replaces. */
class DiffLine(val kind: Char, val text: String, val old: Int, val new: Int, val hunk: Int, var changed: IntRange? = null) {
    /** GitHub counts removed lines on the left side and everything else on the right. */
    val side get() = if (kind == '-') "LEFT" else "RIGHT"
    val number get() = if (kind == '-') old else new
}

private val Hunk = Regex("^@@ -(\\d+)(?:,\\d+)? \\+(\\d+)(?:,\\d+)? @@ ?(.*)")

fun readPatch(patch: String): List<DiffLine> {
    val out = mutableListOf<DiffLine>()
    var old = 0
    var new = 0
    var hunk = -1
    for (line in patch.lines()) {
        val start = Hunk.find(line)
        if (start != null) {
            old = start.groupValues[1].toInt()
            new = start.groupValues[2].toInt()
            hunk++
            out += DiffLine('@', start.groupValues[3], 0, 0, hunk)
        } else when (line.firstOrNull()) {
            '+' -> out += DiffLine('+', line.drop(1), 0, new++, hunk)
            '-' -> out += DiffLine('-', line.drop(1), old++, 0, hunk)
            '\\' -> {} // "No newline at end of file"
            else -> if (hunk >= 0) out += DiffLine(' ', line.drop(1), old++, new++, hunk)
        }
    }
    return out.also(::markChanges)
}

/** Pairs every removed line with the added one that replaces it, and marks only what differs, when enough is the same. */
private fun markChanges(lines: List<DiffLine>) {
    var i = 0
    while (i < lines.size) {
        if (lines[i].kind != '-') { i++; continue }
        val removed = lines.drop(i).takeWhile { it.kind == '-' }
        val added = lines.drop(i + removed.size).takeWhile { it.kind == '+' }
        removed.zip(added).forEach { (a, b) ->
            val head = a.text.commonPrefixWith(b.text).length
            val tail = a.text.drop(head).commonSuffixWith(b.text.drop(head)).length
            if (head + tail >= maxOf(a.text.length, b.text.length) * .3f) {
                a.changed = head until a.text.length - tail
                b.changed = head until b.text.length - tail
            }
        }
        i += removed.size + added.size
    }
}

/** A line of a change. [spans] is null until its real colors are known. Long ones wrap, because scrolling sideways while reading down is what makes this tiring on a phone. */
@Composable
fun DiffRow(line: DiffLine, file: String, spans: List<CodeSpan>? = null, picked: Boolean = false, onClick: (() -> Unit)? = null) {
    val scheme = MaterialTheme.colorScheme
    if (line.kind == '@') {
        Text(line.text.ifEmpty { "⋯" }, Modifier.fillMaxWidth().background(scheme.surfaceContainerHigh).padding(12.dp, 6.dp), scheme.onSurfaceVariant, style = CodeStyle, maxLines = 1)
        return
    }
    val mark = when (line.kind) { '+' -> Added; '-' -> Removed; else -> null }
    val text = remember(line, spans, scheme) {
        buildAnnotatedString {
            append(colorLine(line.text, spans ?: guessColors(line.text, file).first(), scheme))
            val range = line.changed
            if (mark != null && range != null && !range.isEmpty()) addStyle(SpanStyle(background = mark.copy(alpha = .38f)), range.first, range.last + 1)
        }
    }
    Row(
        Modifier.fillMaxWidth().background(if (picked) scheme.primaryContainer else mark?.copy(alpha = .13f) ?: scheme.surfaceBright)
            // a solid edge tells added from removed even where the colors look alike
            .drawBehind { if (mark != null || picked) drawRect(if (picked) scheme.primary else mark!!, size = Size(4.dp.toPx(), size.height)) }
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(vertical = 2.dp),
    ) {
        Text("${line.number}", Modifier.width(44.dp).padding(end = 8.dp), scheme.outline, style = CodeStyle, textAlign = TextAlign.End, maxLines = 1)
        Text(when (line.kind) { '+' -> "+"; '-' -> "−"; else -> " " }, Modifier.width(14.dp), mark ?: scheme.outline, style = CodeStyle)
        Text(text, Modifier.weight(1f).padding(end = 10.dp), scheme.onSurface, style = CodeStyle)
    }
}
