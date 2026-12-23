package dev.repos.client

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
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

private val Words = setOf(
    "abstract", "and", "as", "async", "await", "break", "case", "catch", "class", "const", "continue", "crate", "data", "def", "default", "defer", "do", "elif", "else", "enum", "except", "export", "extends", "extern",
    "false", "final", "finally", "fn", "for", "foreach", "from", "fun", "func", "function", "go", "if", "impl", "implements", "import", "in", "inherit", "interface", "internal", "is", "lambda", "let", "loop", "match", "mod",
    "move", "mut", "namespace", "new", "nil", "None", "not", "null", "object", "or", "override", "package", "pass", "private", "protected", "pub", "public", "raise", "ref", "rec", "return", "sealed", "self", "Self", "static",
    "struct", "super", "suspend", "switch", "then", "this", "throw", "trait", "true", "True", "False", "try", "type", "typeof", "undefined", "unsafe", "use", "using", "val", "var", "void", "when", "where", "while", "with", "yield",
)
private val HashComments = setOf("py", "sh", "bash", "zsh", "fish", "yml", "yaml", "toml", "nix", "rb", "pl", "conf", "ini", "dockerfile", "makefile", "r", "ex", "exs")
private val DashComments = setOf("sql", "lua", "hs", "elm")
private val Plain = setOf("md", "markdown", "txt", "rst", "lock", "csv", "log", "")
private const val STRINGS = "\"(?:[^\"\\\\]|\\\\.)*\"?|'(?:[^'\\\\]|\\\\.)*'|`[^`]*`"
private const val REST = "|\\b\\d[\\w.]*\\b|[A-Za-z_]\\w*"
private val SlashCode = Regex("//.*|/\\*.*?(?:\\*/|$)|^\\s*\\*(?: .*|/)?$|$STRINGS$REST")
private val HashCode = Regex("#.*|$STRINGS$REST")
private val DashCode = Regex("--.*|$STRINGS$REST")

/** Colors code one line at a time. It knows words, texts, numbers and comments, which is enough to read by and works for every language. */
fun paint(line: String, file: String, scheme: ColorScheme): AnnotatedString {
    val kind = file.substringAfterLast('/').substringAfterLast('.').lowercase()
    if (kind in Plain || line.length > 1000) return AnnotatedString(line)
    val rule = when (kind) { in HashComments -> HashCode; in DashComments -> DashCode; else -> SlashCode }
    return buildAnnotatedString {
        append(line)
        for (part in rule.findAll(line)) {
            val text = part.value
            val color = when {
                text[0] == '"' || text[0] == '\'' || text[0] == '`' -> scheme.tertiary
                text[0].isDigit() -> scheme.secondary
                text[0].isLetter() || text[0] == '_' -> if (text in Words) scheme.primary else if (text[0].isUpperCase()) scheme.secondary else continue
                else -> scheme.outline
            }
            addStyle(SpanStyle(color), part.range.first, part.range.last + 1)
        }
    }
}

/** A line of a change. Long ones wrap, because scrolling sideways while reading down is what makes this tiring on a phone. */
@Composable
fun DiffRow(line: DiffLine, file: String, picked: Boolean = false, onClick: (() -> Unit)? = null) {
    val scheme = MaterialTheme.colorScheme
    if (line.kind == '@') {
        Text(line.text.ifEmpty { "⋯" }, Modifier.fillMaxWidth().background(scheme.surfaceContainerHigh).padding(12.dp, 6.dp), scheme.onSurfaceVariant, style = CodeStyle, maxLines = 1)
        return
    }
    val mark = when (line.kind) { '+' -> Added; '-' -> Removed; else -> null }
    val text = remember(line, scheme) {
        buildAnnotatedString {
            append(paint(line.text, file, scheme))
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
