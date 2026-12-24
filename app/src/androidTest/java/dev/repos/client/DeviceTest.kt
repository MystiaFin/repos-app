package dev.repos.client

import android.graphics.Bitmap
import android.os.SystemClock
import android.util.Log
import android.view.InputDevice
import android.view.MotionEvent
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.File

class DeviceTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    private val touch = InstrumentationRegistry.getInstrumentation().uiAutomation

    private fun say(text: String) {
        Log.i("DEVICE", text)
    }

    // a real finger is never quite still, so this one shakes while it holds
    private fun drag(name: String, rows: Float, hold: Long, shake: Float) {
        ui.waitForIdle()

        val box = ui.onNodeWithText(name).fetchSemanticsNode().boundsInWindow
        val origin = IntArray(2)

        ui.activity.window.decorView.getLocationOnScreen(origin)

        val x = box.center.x + origin[0]
        val y = box.center.y + origin[1]
        val down = SystemClock.uptimeMillis()

        fun send(kind: Int, x: Float, y: Float) {
            val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), kind, x, y, 1f, 1f, 0, 1f, 1f, 5, 0)

            event.source = InputDevice.SOURCE_TOUCHSCREEN
            touch.injectInputEvent(event, true)
            event.recycle()
        }

        send(MotionEvent.ACTION_DOWN, x, y)

        var step = 0

        while (SystemClock.uptimeMillis() - down < hold) {
            step++

            if (shake > 0) send(MotionEvent.ACTION_MOVE, x + shake * (step % 3 - 1), y + shake * (step % 2))

            SystemClock.sleep(8)
        }

        val far = rows * box.height

        for (part in 1..40) {
            send(MotionEvent.ACTION_MOVE, x, y + far * part / 40)
            SystemClock.sleep(8)
        }

        SystemClock.sleep(200)
        send(MotionEvent.ACTION_UP, x, y + far)
        ui.waitForIdle()
    }

    @Test fun pinsFollowAShakyFinger() {
        val hub = FakeGitHub()

        for (number in 1..14) hub.add("repo-$number", about = "About $number")

        val app = AppState(MemoryStore(TOKEN), hub.url, WebSession(MemoryStore(null)))

        ui.setContent { Root(app) }
        ui.waitUntil(20_000) { ui.onAllNodes(hasText("Hold a repo", substring = true)).fetchSemanticsNodes().isNotEmpty() }

        fun reset() {
            ui.runOnUiThread {
                app.home()
                app.pins.names.clear()
                app.pins.names += (1..4).map { "me/repo-$it" }
            }
            ui.waitForIdle()
        }

        fun order() = app.pins.names.joinToString { it.removePrefix("me/repo-") } + " on " + app.stack.last().screen

        for (shake in listOf(0f, 2f, 5f, 12f)) {
            for ((rows, wanted) in listOf(.6f to "2, 1, 3, 4", 1.2f to "2, 1, 3, 4", 2.6f to "2, 3, 4, 1")) {
                reset()
                drag("repo-1", rows, 900, shake)
                assertEquals("repo-1 down $rows, shake $shake", "$wanted on Home", order())
            }
        }

        for ((rows, wanted) in listOf(-.6f to "1, 2, 4, 3", -5f to "4, 1, 2, 3")) {
            reset()
            drag("repo-4", rows, 900, 2f)
            assertEquals("repo-4 up $rows", "$wanted on Home", order())
        }

        reset()

        val loose = (5..14).map { "repo-$it" }.first { ui.onAllNodes(hasText(it)).fetchSemanticsNodes().isNotEmpty() }

        drag(loose, -4f, 900, 2f)
        assertTrue("$loose pinned: ${order()}", "me/$loose" in app.pins.names)

        reset()
        drag("repo-4", 2.5f, 900, 2f)
        assertEquals("dragged out", "1, 2, 3 on Home", order())
    }

    @Test fun treeSitterRunsOnAPhone() {
        val code = "use std::env;\n\n/*\n long\n*/\nfn send(request: &Value) -> Option<UnixStream> {\n    let path = env::var_os(\"SOCKET\")?;\n    Mutex::new(Vec::new());\n}\n"
        val start = SystemClock.elapsedRealtime()
        val lines = runBlocking { readColors(code, "a.rs") }

        say("read in ${SystemClock.elapsedRealtime() - start} ms")

        code.split("\n").forEachIndexed { index, line ->
            val spans = lines.getOrNull(index).orEmpty()

            say("$line   " + spans.joinToString { "${line.substring(it.start, it.end)}=${it.kind}" })
        }

        for (ending in listOf("kt", "java", "go", "py", "rb", "swift", "js", "ts", "tsx", "html", "css", "xml", "json", "yml", "toml", "sh", "nix")) {
            val spans = runBlocking { readColors("\"a\": 1 # x\n", "a.$ending") }.first()

            say("$ending: " + spans.joinToString { "${it.start}-${it.end}=${it.kind}" })
        }

        assertTrue(lines.any { line -> line.any { it.kind == CodeKind.FUNCTION } })
    }

    // left on the phone for someone to look at
    @Test fun codeCanBeLookedAt() {
        val code = "use std::env;\nuse std::sync::Mutex;\n\nuse crate::Workspace;\n\n// monitor names keep their slots after unplugging\nstatic OUTPUTS: Mutex<Vec<String>> = Mutex::new(Vec::new());\n\n/*\n  umbriel reads one request per line\n  and answers on the same connection\n*/\nfn send(request: &Value) -> Option<UnixStream> {\n    let path = env::var_os(\"UMBRIEL_SOCKET\")?;\n    let mut stream = UnixStream::connect(path).ok()?;\n\n    stream.write_all(format!(\"{request}\\n\").as_bytes()).ok()?;\n\n    if self.count > 42 { return None; }\n    Some(stream)\n}\n"
        val hub = FakeGitHub()

        hub.add("shell")
        hub.files["send.rs"] = code.encodeToByteArray()

        val app = AppState(MemoryStore(TOKEN), hub.url, WebSession(MemoryStore(null)))

        ui.setContent { Root(app) }
        ui.waitUntil(20_000) { ui.onAllNodes(hasText("shell")).fetchSemanticsNodes().isNotEmpty() }
        ui.runOnUiThread { app.open(FileView("me/shell", "main", "send.rs")) }
        ui.waitUntil(20_000) { ui.onAllNodes(hasText("use std::env;")).fetchSemanticsNodes().isNotEmpty() }
        SystemClock.sleep(2_000)

        val picture = File(ui.activity.getExternalFilesDir(null), "72-code.png")

        picture.outputStream().use { touch.takeScreenshot().compress(Bitmap.CompressFormat.PNG, 100, it) }
        say("saved $picture")
    }
}
