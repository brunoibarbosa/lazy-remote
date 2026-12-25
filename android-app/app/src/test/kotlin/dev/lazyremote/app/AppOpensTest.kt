package dev.lazyremote.app

import android.util.SparseArray
import android.view.InputDevice
import android.view.MotionEvent
import android.view.PointerIcon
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
import dev.lazyremote.app.session.HardwareInput
import dev.lazyremote.app.session.RootView
import dev.lazyremote.app.ui.KeepsScreenOn
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.InputDeviceBuilder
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

    /**
     * SPEC-007 AC-19: when the app asks again which pointer to show, because the screen changed under a mouse that
     * stands still, Android 10 to 14 comes back with an event that doesn't say it is from a mouse. Its own pointer
     * showed up over the video until the mouse moved.
     */
    @Test
    fun `Android's pointer stays hidden when the screen changes under a mouse that stands still`() {
        val root = rootWithVideo()
        connect(MOUSE)
        for (from in listOf(InputDevice.SOURCE_MOUSE) + androids) {
            assertEquals(hidden, root.onResolvePointerIcon(hover(x = 100f, from), 0))
            assertNotEquals(hidden, root.onResolvePointerIcon(hover(x = 600f, from), 0))
        }
        assertNotEquals(hidden, root.onResolvePointerIcon(hover(x = 100f, InputDevice.SOURCE_STYLUS), 0))
    }

    /**
     * SPEC-007 AC-19: Android asks in the same way when a mouse is connected, and then its pointer has to show. When it
     * was hidden from the start, nothing that the mouse did got to the app while the phone was lying down.
     */
    @Test
    fun `Android's pointer shows when a mouse is connected and hides when it moves over the video`() {
        for (from in androids) {
            val root = rootWithVideo()
            connect(MOUSE)
            assertNotEquals(hidden, root.onResolvePointerIcon(hover(x = 100f, from), 0))
            assertEquals(hidden, root.onResolvePointerIcon(hover(x = 100f, InputDevice.SOURCE_MOUSE), 0))
            assertEquals(hidden, root.onResolvePointerIcon(hover(x = 100f, from), 0))
            // A mouse that went away comes back as another device.
            connect(MOUSE + 1)
            assertNotEquals(hidden, root.onResolvePointerIcon(hover(x = 100f, from), 0))
        }
    }

    /** The computer has the mouse in the first 500 pixels, and the app in the rest. */
    private fun rootWithVideo() =
        RootView(app.activity, HardwareInput { null }, hidesPointer = { x, _ -> x < 500 }, onWindow = {})

    private val hidden: PointerIcon get() = PointerIcon.getSystemIcon(app.activity, PointerIcon.TYPE_NULL)

    /** Where the events that Android makes to ask for the pointer say they are from: 10 to 12, and then up to 14. */
    private val androids = listOf(InputDevice.SOURCE_UNKNOWN, InputDevice.SOURCE_CLASS_POINTER)

    private fun hover(x: Float, from: Int): MotionEvent {
        val device = if (from in androids) 0 else MOUSE
        return MotionEvent.obtain(0, 0, MotionEvent.ACTION_HOVER_MOVE, x, 100f, 1f, 1f, 0, 1f, 1f, device, 0)
            .apply { source = from }
    }

    /** Makes this the only device that Android says is connected. */
    private fun connect(device: Int) {
        // Its list only exists after somebody asks for a device.
        InputDevice.getDevice(device)
        val inputs: Any = ReflectionHelpers.callStaticMethod(
            Class.forName("android.hardware.input.InputManagerGlobal"),
            "getInstance",
        )
        val devices: SparseArray<InputDevice> = ReflectionHelpers.getField(inputs, "mInputDevices")
        devices.clear()
        devices.put(device, InputDeviceBuilder.newBuilder().setId(device).setSources(InputDevice.SOURCE_MOUSE).build())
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

    private companion object {
        const val MOUSE = 5
    }
}
