package dev.repos.client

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
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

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
            for (rows in listOf(.6f, 1.2f, 2.5f)) {
                reset()
                drag("repo-1", rows, 900, shake)
                say("repo-1 down $rows, shake $shake: ${order()}")
            }
        }

        for (rows in listOf(-.6f, -1.2f, -5f)) {
            reset()
            drag("repo-4", rows, 900, 2f)
            say("repo-4 up $rows: ${order()}")
        }

        reset()

        val loose = (5..14).map { "repo-$it" }.first { ui.onAllNodes(hasText(it)).fetchSemanticsNodes().isNotEmpty() }

        drag(loose, -4f, 900, 2f)
        say("$loose pinned: ${order()}")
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
}
