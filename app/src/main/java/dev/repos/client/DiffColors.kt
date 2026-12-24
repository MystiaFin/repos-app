package dev.repos.client

import android.net.Uri
import androidx.compose.runtime.mutableStateMapOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONObject

// the whole file before and after a change, as one list of lines each
private class BothSides(val old: List<String>, val new: List<String>)

private class SideColors(val sides: BothSides, val old: List<List<CodeSpan>>, val new: List<List<CodeSpan>>)

/*
 * colors for the lines of a change. a patch has only pieces of a file, where a parser can't tell
 * what a line belongs to, so this gets the whole file. until then the lines have guessed colors
 */
class DiffColors(private val app: AppState, private val repo: String) {
    private val ready = mutableStateMapOf<String, SideColors>()
    private val asked = HashSet<String>()

    fun load(file: JSONObject, lines: List<DiffLine>) {
        val name = file.text("filename")

        if (lines.isEmpty() || !asked.add(name)) return

        app.scope.launch {
            try {
                val sides = readSides(file, lines) ?: return@launch
                val old = readColors(sides.old.joinToString("\n"), name)
                val new = readColors(sides.new.joinToString("\n"), name)

                ready[name] = SideColors(sides, old, new)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // the guessed colors stay, and the next visit tries again
                asked -= name
            }
        }
    }

    // null while the real ones are not there
    fun of(name: String, line: DiffLine): List<CodeSpan>? {
        val colors = ready[name] ?: return null
        val isOld = line.kind == '-'
        val texts = if (isOld) colors.sides.old else colors.sides.new

        // a branch can move on while the change is open, and then the colors belong to other text
        if (texts.getOrNull(line.number - 1) != line.text) return null

        val spans = if (isOld) colors.old else colors.new

        return spans.getOrNull(line.number - 1)
    }

    // null when the file can't be asked for
    private suspend fun readSides(file: JSONObject, lines: List<DiffLine>): BothSides? {
        // the patch of a new or deleted file already has all of it
        when (file.text("status")) {
            "added" -> return BothSides(emptyList(), lines.filter { it.kind == '+' }.map { it.text })
            "removed" -> return BothSides(lines.filter { it.kind == '-' }.map { it.text }, emptyList())
        }

        val ref = Uri.parse(file.str("contents_url") ?: return null).getQueryParameter("ref") ?: return null
        val address = path("/repos/", repo) + "/contents/" + path(file.text("filename")) + "?ref=" + q(ref)
        val new = app.github.get(address, Api.RAW).text.lines()

        return BothSides(undoChange(new, lines), new)
    }
}

// the lines of a file as they were before a change, made from the new ones and the patch
fun undoChange(new: List<String>, patch: List<DiffLine>): List<String> {
    val old = mutableListOf<String>()

    // how many of the new lines are done
    var done = 0

    for (hunk in patch.filter { it.kind != '@' }.groupBy { it.hunk }.values) {
        // removed lines have no place in the new file, so the first other line says where this part is
        val start = hunk.firstOrNull { it.kind != '-' }?.let { it.new - 1 } ?: done

        while (done < start && done < new.size) old += new[done++]

        for (line in hunk) {
            if (line.kind != '+') old += line.text

            if (line.kind != '-') done++
        }
    }

    old += new.drop(done)

    return old
}
