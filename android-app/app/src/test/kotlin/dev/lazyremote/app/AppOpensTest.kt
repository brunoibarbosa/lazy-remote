package dev.lazyremote.app

import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsAnimation
import android.view.WindowManager
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import dev.lazyremote.app.ui.KeepsScreenOn
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.util.ReflectionHelpers

/**
 * Opens the real app on the JVM, without a phone. A mistake that closes it at the start passes the compiler, lint and
 * the tests of the other modules.
 */
@RunWith(RobolectricTestRunner::class)
class AppOpensTest {
    @get:Rule
    val app = createAndroidComposeRule<MainActivity>()

    @Test
    fun `SPEC-002 - opens on the first screen, and the address can be typed from it`() {
        app.onNodeWithText("Nenhum computador ainda").assertIsDisplayed()
        app.onNodeWithText("Digitar endereço").performClick()
        app.onNodeWithText("Endereço do computador").assertIsDisplayed()
    }

    /**
     * SPEC-006 AC-11: Android can cancel the animation of its keyboard before the first step, and never says that it
     * ended. The question about ending the session, which has the same margins as this screen, was left without room.
     */
    @Test
    fun `an animation that never ends doesn't leave the margins of the keyboard on the screen`() {
        val button = app.onNodeWithText("Digitar endereço")
        val place = button.getUnclippedBoundsInRoot()
        keyboard(height = 200)
        assertNotEquals(place, button.getUnclippedBoundsInRoot())

        val hiding = WindowInsetsAnimation(WindowInsets.Type.ime(), null, 285)
        app.runOnUiThread { content.dispatchWindowInsetsAnimationPrepare(hiding) }
        keyboard(height = 0)
        assertEquals(place, button.getUnclippedBoundsInRoot())
    }

    /**
     * SPEC-003 AC-27: when the user comes back to the app, Android takes everything that the window asks at that moment
     * as asked by the app for good. The phone's screen stayed on after the end of a session that had gone through it.
     */
    @Test
    fun `the phone's screen can turn off after a session that the user left and came back to`() {
        var isInSession by mutableStateOf(true)
        app.runOnUiThread { app.activity.setContent { if (isInSession) KeepsScreenOn(app.activity.window) } }
        app.waitForIdle()
        assertTrue(staysOn)

        app.runOnUiThread { app.activity.windowManager.updateViewLayout(decor, asked) }
        app.waitForIdle()
        assertTrue(staysOn)

        isInSession = false
        app.waitForIdle()
        assertFalse(staysOn)
    }

    private val decor: View get() = app.activity.window.decorView

    /** What Android really has for the window, with what the app and each view ask. */
    private val asked: WindowManager.LayoutParams get() = ReflectionHelpers.getField(decor.parent, "mWindowAttributes")

    private val staysOn: Boolean get() = asked.flags and WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON != 0

    private val content: ViewGroup get() = app.activity.findViewById(android.R.id.content)

    private fun keyboard(height: Int) {
        val insets = WindowInsetsCompat.Builder()
            .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, height))
            .build()
        app.runOnUiThread { ViewCompat.dispatchApplyWindowInsets(content, insets) }
        app.waitForIdle()
    }
}
