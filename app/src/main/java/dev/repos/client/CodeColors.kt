package dev.repos.client

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import io.github.mataku.compose.highlight.api.Language
import io.github.mataku.compose.highlight.api.Languages
import io.github.mataku.compose.highlight.bash.Bash
import io.github.mataku.compose.highlight.core.highlightLines
import io.github.mataku.compose.highlight.css.Css
import io.github.mataku.compose.highlight.go.Go
import io.github.mataku.compose.highlight.html.Html
import io.github.mataku.compose.highlight.java.Java
import io.github.mataku.compose.highlight.javascript.Javascript
import io.github.mataku.compose.highlight.json.Json
import io.github.mataku.compose.highlight.kotlin.Kotlin
import io.github.mataku.compose.highlight.python.Python
import io.github.mataku.compose.highlight.ruby.Ruby
import io.github.mataku.compose.highlight.rust.Rust
import io.github.mataku.compose.highlight.swift.Swift
import io.github.mataku.compose.highlight.toml.Toml
import io.github.mataku.compose.highlight.tsx.Tsx
import io.github.mataku.compose.highlight.typescript.Typescript
import io.github.mataku.compose.highlight.xml.Xml
import io.github.mataku.compose.highlight.yaml.Yaml
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val MAX_COLORED_CHARS = 500_000 // bigger files are nearly always generated
private const val MAX_COLORED_LINE = 1_000

// github is the color GitHub has for the same thing on a dark page
enum class CodeKind(val github: Int) {
    KEYWORD(0xFFF97583.toInt()),
    FUNCTION(0xFFB392F0.toInt()),
    TYPE(0xFFFFAB70.toInt()),
    TEXT(0xFF9ECBFF.toInt()),
    VALUE(0xFF79B8FF.toInt()),
    NAME(0xFF85E89D.toInt()),
    COMMENT(0xFF959DA5.toInt())
}

// a part of one line. end is the place after the last letter
class CodeSpan(val start: Int, val end: Int, val kind: CodeKind)

fun colorLine(text: String, spans: List<CodeSpan>, scheme: ColorScheme): AnnotatedString = buildAnnotatedString {
    append(text)

    val dark = scheme.surface.luminance() < .5f
    val theme = scheme.primary.toArgb()

    for (span in spans) {
        val color = if (span.kind == CodeKind.COMMENT) scheme.outline else Color(blend(span.kind.github, theme, dark))

        addStyle(SpanStyle(color), span.start, span.end.coerceAtMost(text.length))
    }
}

// the spans of every line of a whole file, in the order of the lines
suspend fun readColors(text: String, file: String): List<List<CodeSpan>> = withContext(Dispatchers.Default) {
    if (text.length > MAX_COLORED_CHARS) return@withContext emptyList()

    parseColors(text, file) ?: guessColors(text, file)
}

/*
 * what tree-sitter finds in the file, or null when there is no parser for its language. the
 * parsers are not Kotlin, so a phone they were not built for can't load them
 */
private fun parseColors(text: String, file: String): List<List<CodeSpan>>? {
    val ending = endingOf(file)

    val lines = try {
        val language = findLanguage(ending) ?: return null

        highlightLines(text, language)
    } catch (e: LinkageError) {
        android.util.Log.i("DEVICE", "failed $e")
        return null
    }

    return lines.map { line ->
        line.spans.mapNotNull { span ->
            findKind(span.captureName, ending)?.let { CodeSpan(span.start, span.end, it) }
        }
    }
}

private fun endingOf(file: String) = file.substringAfterLast('/').substringAfterLast('.').lowercase()

private fun findLanguage(ending: String): Language? = when (ending) {
    "rs" -> Languages.Rust
    "kt", "kts" -> Languages.Kotlin
    "java" -> Languages.Java
    "go" -> Languages.Go
    "py", "pyi" -> Languages.Python
    "rb" -> Languages.Ruby
    "swift" -> Languages.Swift
    "js", "mjs", "cjs", "jsx" -> Languages.Javascript
    "ts", "mts", "cts" -> Languages.Typescript
    "tsx" -> Languages.Tsx
    "html", "htm" -> Languages.Html
    "css" -> Languages.Css
    "xml", "svg" -> Languages.Xml
    "json" -> Languages.Json
    "yml", "yaml" -> Languages.Yaml
    "toml" -> Languages.Toml
    "sh", "bash", "zsh" -> Languages.Bash
    else -> null
}

private val DATA_FILES = setOf("json", "yml", "yaml", "toml", "css", "xml", "svg", "html", "htm")

// tree-sitter names parts like "function.macro". null for parts that look best as plain text
private fun findKind(name: String, ending: String): CodeKind? {
    // the names in a data file are what one looks for there. in code they would color nearly everything
    if (ending in DATA_FILES && (name.startsWith("property") || name == "string.special.key")) return CodeKind.NAME

    return when (name.substringBefore('.')) {
        "keyword", "conditional", "repeat", "include", "exception" -> CodeKind.KEYWORD
        "function", "method" -> CodeKind.FUNCTION
        "type", "constructor" -> CodeKind.TYPE
        "string", "character", "escape" -> CodeKind.TEXT
        "number", "float", "boolean", "constant" -> CodeKind.VALUE
        "variable" -> if (name == "variable.builtin") CodeKind.VALUE else null
        "tag" -> CodeKind.NAME
        "attribute", "label" -> CodeKind.FUNCTION
        "comment" -> CodeKind.COMMENT
        else -> null
    }
}

private val KEYWORDS = setOf(
    "abstract", "and", "as", "assert", "async", "await", "break", "case", "catch", "class", "const", "continue",
    "def", "default", "defer", "delete", "do", "echo", "elif", "else", "elseif", "enum", "except", "export",
    "extends", "extern", "final", "finally", "fn", "for", "foreach", "from", "function", "global", "if",
    "implements", "import", "in", "include", "inherit", "inline", "interface", "is", "lambda", "let", "library",
    "local", "loop", "match", "mixin", "module", "namespace", "new", "not", "operator", "or", "override",
    "package", "part", "pass", "private", "protected", "pub", "public", "rec", "ref", "repeat", "require",
    "return", "sealed", "select", "signed", "static", "struct", "super", "switch", "template", "then", "throw",
    "trait", "try", "type", "typedef", "typename", "union", "unsigned", "until", "use", "using", "val", "var",
    "virtual", "void", "volatile", "when", "where", "while", "with", "yield"
)

private val VALUES = setOf("true", "false", "null", "nil", "None", "True", "False", "undefined", "self", "this")

private val HASH_COMMENTS = setOf("nix", "pl", "conf", "ini", "dockerfile", "makefile", "r", "ex", "exs", "fish", "cmake")
private val DASH_COMMENTS = setOf("sql", "lua", "hs", "elm")
private val PLAIN = setOf("md", "markdown", "txt", "rst", "lock", "csv", "log", "")

private const val STRINGS = "\"(?:[^\"\\\\\\n]|\\\\.)*\"?|'(?:[^'\\\\\\n]|\\\\.)*'|`[^`]*`"
private const val REST = "|\\b\\d[\\w.]*\\b|[A-Za-z_]\\w*"
private const val BLOCK_COMMENT = "/\\*[\\s\\S]*?(?:\\*/|$)"

private val SLASH_CODE = Regex("//.*|$BLOCK_COMMENT|$STRINGS$REST")
private val HASH_CODE = Regex("#.*|$BLOCK_COMMENT|$STRINGS$REST")
private val DASH_CODE = Regex("--.*|$BLOCK_COMMENT|$STRINGS$REST")

/*
 * colors that need no parser: it knows words, texts, numbers and comments, which is enough to read
 * by. it is there at once, and stays for languages without a parser
 */
fun guessColors(text: String, file: String): List<List<CodeSpan>> {
    val lines = text.split('\n')
    val ending = endingOf(file)

    if (ending in PLAIN) return lines.map { emptyList() }

    val rule = when (ending) {
        in HASH_COMMENTS -> HASH_CODE
        in DASH_COMMENTS -> DASH_CODE
        else -> SLASH_CODE
    }

    val found = lines.map { mutableListOf<CodeSpan>() }
    var line = 0
    var lineStart = 0

    for (part in rule.findAll(text)) {
        val kind = guessKind(part.value, text, part.range.last + 1) ?: continue
        var start = part.range.first
        val end = part.range.last + 1

        while (start > lineStart + lines[line].length) {
            lineStart += lines[line].length + 1
            line++
        }

        // a comment can go on over several lines
        while (start < end) {
            val lineEnd = lineStart + lines[line].length
            val stop = minOf(end, lineEnd)

            if (stop > start && lines[line].length <= MAX_COLORED_LINE) {
                found[line] += CodeSpan(start - lineStart, stop - lineStart, kind)
            }

            if (end <= lineEnd) break

            start = lineEnd + 1
            lineStart = start
            line++
        }
    }

    return found
}

// after is where the text goes on behind this part
private fun guessKind(part: String, text: String, after: Int): CodeKind? {
    val first = part[0]

    if (first == '"' || first == '\'' || first == '`') return CodeKind.TEXT

    if (first.isDigit()) return CodeKind.VALUE

    if (!first.isLetter() && first != '_') return CodeKind.COMMENT

    return when {
        part in KEYWORDS -> CodeKind.KEYWORD
        part in VALUES -> CodeKind.VALUE
        first.isUpperCase() -> CodeKind.TYPE
        text.startsWith("(", after) || text.startsWith("!(", after) -> CodeKind.FUNCTION
        else -> null
    }
}

fun findLanguageWorks(end: String): String = try { "${parseColors("a", "a.$end") != null}" } catch (e: Throwable) { "$e" }
