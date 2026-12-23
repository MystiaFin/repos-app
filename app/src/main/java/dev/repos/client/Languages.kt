package dev.repos.client

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.graphics.ColorUtils
import org.json.JSONObject
import java.util.Locale
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.sign

/** One language of a repo. [part] is between 0 and 1, and [color] is the one GitHub uses, if it has one. */
class Share(val name: String, val part: Float, val color: Int?) {
    val percent get() = if (part < .001f) "<0.1%" else "%.1f%%".format(Locale.ENGLISH, part * 100)
}

/** Everything after the first six is counted together, as on GitHub. */
fun shares(languages: JSONObject): List<Share> {
    val total = languages.optLong("totalSize")
    if (total <= 0) return emptyList()
    val all = languages.list("edges").map { edge ->
        val language = edge.need("node")
        val color = language.str("color")?.takeIf { it.matches(Regex("#[0-9a-fA-F]{6}")) }?.let { 0xFF000000.toInt() or it.drop(1).toInt(16) }
        Share(language.text("name"), edge.optLong("size").toFloat() / total, color)
    }.filter { it.part > 0 }
    return if (all.size <= 7) all else all.take(6) + Share("Other", all.drop(6).sumOf { it.part.toDouble() }.toFloat(), null)
}

/** Moves GitHub's color a little toward the hue of the theme and keeps it as bright as the text around it needs. A language stays recognizable. */
fun blend(color: Int, theme: Int, dark: Boolean): Int {
    val own = FloatArray(3).also { ColorUtils.colorToM3HCT(color, it) }
    val target = FloatArray(3).also { ColorUtils.colorToM3HCT(theme, it) }
    // the short way around the color wheel
    val apart = (target[0] - own[0] + 540f) % 360f - 180f
    val hue = (own[0] + sign(apart) * min(abs(apart) / 2, 15f) + 360f) % 360f
    val tone = if (dark) own[2].coerceIn(60f, 82f) else own[2].coerceIn(42f, 66f)
    return ColorUtils.M3HCTToColor(hue, min(own[1], 56f), tone)
}

@Composable
fun LanguageBar(shares: List<Share>) {
    val scheme = MaterialTheme.colorScheme
    val dark = scheme.surface.luminance() < .5f
    fun color(share: Share) = share.color?.let { Color(blend(it, scheme.primary.toArgb(), dark)) } ?: scheme.outline
    Column(Modifier.fillMaxWidth().padding(top = 6.dp), Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth().height(10.dp).clip(CircleShape), Arrangement.spacedBy(2.dp)) {
            // the smallest ones would otherwise be too thin to see
            shares.forEach { Box(Modifier.weight(it.part.coerceAtLeast(.012f)).fillMaxHeight().background(color(it), RoundedCornerShape(2.dp))) }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            shares.forEach { share ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(Modifier.size(10.dp).background(color(share), CircleShape))
                    Text(share.name, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                    Small(share.percent)
                }
            }
        }
    }
}
