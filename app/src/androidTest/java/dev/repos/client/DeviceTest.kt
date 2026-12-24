package dev.repos.client

import android.graphics.Bitmap
import android.graphics.Rect
import android.os.SystemClock
import android.util.Log
import android.view.InputDevice
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.lazy.LazyListState
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/*
 * runs on a phone or emulator, in real time. compose's own test rule has a clock that stands still
 * while a finger is held down, so it can't tell whether holding works
 */
class DeviceTest {
    private val phone = InstrumentationRegistry.getInstrumentation()
    private val hub = FakeGitHub()
    private lateinit var app: AppState
    private lateinit var scenario: ActivityScenario<ComponentActivity>

    private fun start() {
        scenario = ActivityScenario.launch(ComponentActivity::class.java)

        scenario.onActivity { activity ->
            app = AppState(MemoryStore(TOKEN), hub.url, WebSession(MemoryStore(null)))
            activity.setContent { Root(app) }
        }
    }

    @After fun stop() {
        scenario.close()
    }

    private fun <T> onUi(block: () -> T): T {
        var result: T? = null

        phone.runOnMainSync { result = block() }

        @Suppress("UNCHECKED_CAST")
        return result as T
    }

    private fun findText(node: AccessibilityNodeInfo?, text: String): Rect? {
        if (node == null) return null

        if (node.text?.toString() == text) return Rect().also(node::getBoundsInScreen)

        for (index in 0 until node.childCount) {
            findText(node.getChild(index), text)?.let { return it }
        }

        return null
    }

    private fun waitFor(text: String): Rect {
        val end = SystemClock.uptimeMillis() + 20_000

        while (SystemClock.uptimeMillis() < end) {
            // android keeps old copies of what is on the screen
            phone.uiAutomation.clearCache()

            findText(phone.uiAutomation.rootInActiveWindow, text)?.let { return it }

            SystemClock.sleep(100)
        }

        savePicture("74-missing")
        error("$text is not on the screen. pins ${app.pins.names.toList()}, repos ${app.repos.keys.toList()}")
    }

    // far is in pixels. a real finger is never quite still, so this one shakes while it holds
    private fun drag(from: Rect, far: Float, shake: Float, hold: Long = 900) {
        val x = from.exactCenterX()
        val y = from.exactCenterY()
        val down = SystemClock.uptimeMillis()

        fun send(kind: Int, x: Float, y: Float) {
            val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), kind, x, y, 1f, 1f, 0, 1f, 1f, 5, 0)

            event.source = InputDevice.SOURCE_TOUCHSCREEN
            phone.uiAutomation.injectInputEvent(event, true)
            event.recycle()
        }

        send(MotionEvent.ACTION_DOWN, x, y)

        var step = 0

        while (SystemClock.uptimeMillis() - down < hold) {
            step++

            if (shake > 0) send(MotionEvent.ACTION_MOVE, x + shake * (step % 3 - 1), y + shake * (step % 2))

            SystemClock.sleep(8)
        }

        for (part in 1..40) {
            send(MotionEvent.ACTION_MOVE, x, y + far * part / 40)
            SystemClock.sleep(8)
        }

        SystemClock.sleep(200)
        send(MotionEvent.ACTION_UP, x, y + far)
        SystemClock.sleep(700)
    }

    @Test fun pinsFollowAShakyFinger() {
        for (number in 1..14) hub.add("repo-$number", about = "About $number")

        start()
        waitFor("Pinned")

        fun reset() {
            onUi {
                app.home()
                app.pins.names.clear()
                app.pins.names += (1..4).map { "me/repo-$it" }

                // the drag before can have moved the list
                for (value in app.stack.last().kept.values) {
                    if (value is LazyListState) value.requestScrollToItem(0)
                }
            }

            SystemClock.sleep(700)
        }

        fun order() = onUi { app.pins.names.joinToString { it.removePrefix("me/repo-") } + " on " + app.stack.last().screen }

        reset()

        val row = waitFor("repo-2").top - waitFor("repo-1").top
        val wrong = mutableListOf<String>()

        fun check(name: String, rows: Float, shake: Float, wanted: String) {
            reset()

            val place = waitFor(name)

            drag(place, rows * row, shake)

            val line = "$name by $rows rows, shake $shake: ${order()}, wanted $wanted, from ${place.top}-${place.bottom}"

            Log.i("DEVICE", line)

            if (order() != "$wanted on Home") wrong += line
        }

        for (shake in listOf(0f, 2f, 6f)) {
            check("repo-1", .6f, shake, "2, 1, 3, 4")
            check("repo-1", 1.2f, shake, "2, 1, 3, 4")
            check("repo-1", 2.6f, shake, "2, 3, 4, 1")
            check("repo-4", -.6f, shake, "1, 2, 4, 3")
            check("repo-4", -3f, shake, "4, 1, 2, 3")
            check("repo-4", 2.5f, shake, "1, 2, 3")
        }

        assertEquals(emptyList<String>(), wrong)
    }

    // leaves a picture on the phone for someone to look at
    @Test fun codeCanBeLookedAt() {
        val code = """
            use std::env;
            use std::sync::Mutex;

            use crate::Workspace;

            // monitor names keep their slots after unplugging
            static OUTPUTS: Mutex<Vec<String>> = Mutex::new(Vec::new());

            /*
              umbriel reads one request per line
              and answers on the same connection
            */
            fn send(request: &Value) -> Option<UnixStream> {
                let path = env::var_os("UMBRIEL_SOCKET")?;
                let mut stream = UnixStream::connect(path).ok()?;

                stream.write_all(format!("{request}\n").as_bytes()).ok()?;

                if self.count > 42 { return None; }
                Some(stream)
            }
        """.trimIndent()

        hub.add("shell")
        hub.files["send.rs"] = code.encodeToByteArray()

        start()
        waitFor("shell")
        onUi { app.open(FileView("me/shell", "main", "send.rs")) }
        waitFor("use std::env;")
        savePicture("72-code")
    }

    @Test fun theReadmeHasAPencil() {
        val text = "Tired of the official client? Here is another one, that lets you change everything in your repo."

        hub.add("shell")
        hub.extra = { _, _, path, _ ->
            if (path == "/repos/me/shell/readme") hub.ok("<article><h1>Shell</h1><p>$text</p><p>$text</p></article>") else null
        }

        start()
        waitFor("shell")
        onUi { app.open(Repo("me/shell")) }
        waitFor("Files")
        SystemClock.sleep(2_000)

        repeat(4) { drag(Rect(500, 1900, 600, 2000), -1_500f, 0f, hold = 0) }

        savePicture("73-readme")
    }

    private fun savePicture(name: String) {
        SystemClock.sleep(3_000)

        val picture = File(phone.targetContext.getExternalFilesDir(null), "$name.png")

        picture.outputStream().use { phone.uiAutomation.takeScreenshot().compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
