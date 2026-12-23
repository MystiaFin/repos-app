package dev.repos.client

import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private val TOKEN = Regex("(ghp_|github_pat_)[A-Za-z0-9_]{20,}")

/** Opens a page in the browser, even when this app or another one claims github.com links. Returns false without a browser. */
fun Context.browse(url: String, newTask: Boolean = false): Boolean {
    // An address without a host is something only browsers open.
    val probe = Intent(Intent.ACTION_VIEW, Uri.fromParts("https", "", null)).addCategory(Intent.CATEGORY_BROWSABLE)
    val chosen = packageManager.resolveActivity(probe, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName
    val browsers = packageManager.queryIntentActivities(probe, PackageManager.MATCH_ALL).map { it.activityInfo.packageName }.filter { it != packageName }
    val view = Intent(Intent.ACTION_VIEW, Uri.parse(url))
    // This extra asks for a tab on top of this app instead of the full browser.
    if (newTask) view.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) else view.putExtras(Bundle().apply { putBinder("android.support.customtabs.extra.SESSION", null) })
    return (listOfNotNull(chosen?.takeIf { it in browsers }) + browsers).any { browser -> runCatching { startActivity(Intent(view).setPackage(browser)) }.isSuccess }
}

@Composable
fun SignIn(app: AppState) {
    val context = LocalContext.current
    val focused = LocalWindowInfo.current.isWindowFocused
    var opened by remember { mutableStateOf(false) }
    var openedAt by remember { mutableIntStateOf(0) }
    var returned by remember { mutableStateOf(false) }
    val typed = remember { TextFieldState() }
    var resumed by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    fun use(token: String, after: () -> Unit = {}) {
        if (busy) return
        busy = true
        error = null
        app.scope.launch {
            try {
                app.signIn(token)
                after()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = if (e is ApiError && e.code == 401) "GitHub did not accept that token. Copy it again." else explain(e)
            }
            busy = false
        }
    }

    // Coming back from GitHub with a copied token signs in by itself, then wipes it from the clipboard.
    LifecycleResumeEffect(Unit) { resumed++; onPauseOrDispose { } }
    LaunchedEffect(focused, resumed) {
        if (!focused || !opened) return@LaunchedEffect
        val clipboard = context.getSystemService(ClipboardManager::class.java)
        val copied = clipboard.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)
        val token = TOKEN.find(copied ?: "")
        if (token != null) use(token.value) { clipboard.clearPrimaryClip() }
        else returned = resumed > openedAt
    }

    Column(
        Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(28.dp),
        Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
    ) {
        Text("UnsuckHub", style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold)
        app.notice?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            val steps = listOf(
                "Tap Open GitHub" to "Everything is already ticked there.",
                "Tap Generate token" to "It is at the bottom of the page. Then tap the copy icon.",
                "Come back here" to "The rest happens by itself.",
            )
            steps.forEachIndexed { i, (title, detail) -> Item(title, detail, pos = Pos(i, steps.size)) }
        }
        Button({
            opened = true
            openedAt = resumed
            returned = false
            context.browse("https://github.com/settings/tokens/new?description=UnsuckHub&default_expires_at=none&scopes=${AppState.SCOPES}")
        }, Modifier.fillMaxWidth().height(56.dp), enabled = !busy) { Text(if (busy) "Signing in…" else "Open GitHub", style = MaterialTheme.typography.titleMedium) }
        // When GitHub first asks for the password it can drop the form and show an empty list. The second try then works.
        if (returned && !busy && error == null) Text("No token was copied. If GitHub showed an empty list, it only checked that it was you. Tap Open GitHub once more and it will make the token.")
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        OutlinedSecureTextField(typed, Modifier.fillMaxWidth(), label = { Text("Or paste a token here") }, shape = MaterialTheme.shapes.large)
        if (typed.text.isNotBlank()) TextButton({ use(typed.text.trim().toString()) }, enabled = !busy) { Text("Sign in") }
        Small("The token is encrypted on this phone and is only ever sent to GitHub.")
    }
}
