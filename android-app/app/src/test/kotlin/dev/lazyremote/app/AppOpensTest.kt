package dev.lazyremote.app

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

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
}
