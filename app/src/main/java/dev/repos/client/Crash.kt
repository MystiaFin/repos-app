package dev.repos.client

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Process
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

/** Remembers what went wrong, on this phone only, and opens the app again instead of leaving the person at the home screen. */
class CrashLog(private val context: Context) {
    private val prefs = context.getSharedPreferences("crash", Context.MODE_PRIVATE)

    fun last(): String? = prefs.getString("text", null)
    fun clear() = prefs.edit().remove("text").apply()

    fun watch() {
        val system = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            val now = System.currentTimeMillis()
            val again = now - prefs.getLong("at", 0) < 5_000
            prefs.edit().putString("text", describe(error)).putLong("at", now).commit()
            val start = context.packageManager.getLaunchIntentForPackage(context.packageName)
            if (again || start == null) system?.uncaughtException(thread, error)
            else {
                context.startActivity(start.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
                Process.killProcess(Process.myPid())
            }
        }
    }

    /** Where it broke. Messages are cut short because they can quote what GitHub sent. */
    private fun describe(error: Throwable): String = buildString {
        val version = context.packageManager.getPackageInfo(context.packageName, 0).versionName
        appendLine("UnsuckHub $version, Android ${Build.VERSION.RELEASE}")
        generateSequence(error) { it.cause }.take(3).forEach { e ->
            appendLine("${e.javaClass.name}: ${e.message.orEmpty().take(120)}")
            e.stackTrace.take(12).forEach { appendLine("  $it") }
        }
    }
}

@Composable
fun CrashPage(details: String, close: () -> Unit) {
    val context = LocalContext.current
    Column(
        Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp), Arrangement.spacedBy(12.dp),
    ) {
        Text("Something broke", style = MaterialTheme.typography.headlineMedium)
        Text("You are still signed in. Copy the details and send them to get this fixed.")
        Button(close, Modifier.fillMaxWidth().height(56.dp)) { Text("Back to the app") }
        OutlinedButton({
            context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Details", details))
        }, Modifier.fillMaxWidth()) { Text("Copy details") }
        Text(details, style = CodeStyle)
    }
}
