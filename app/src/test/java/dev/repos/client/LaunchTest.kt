package dev.repos.client

import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Starts the app the way a phone does, on the oldest and on newer Android versions. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [29, 33, 36])
class LaunchTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    @Test fun opensOnTheSignInPage() { ui.onNodeWithText("Open GitHub").assertExists() }
}
