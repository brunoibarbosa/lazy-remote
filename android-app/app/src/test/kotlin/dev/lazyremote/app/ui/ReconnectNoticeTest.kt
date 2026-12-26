package dev.lazyremote.app.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import dev.lazyremote.app.session.Computer
import dev.lazyremote.app.session.LABEL_LINE_SP
import dev.lazyremote.app.session.LiveSession
import dev.lazyremote.client.AppSettings
import dev.lazyremote.client.ClientInput
import dev.lazyremote.client.ReturnText
import dev.lazyremote.client.ScreenMode
import dev.lazyremote.client.SessionWindow
import dev.lazyremote.protocol.Message
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private const val PORTRAIT = "w360dp-h800dp-port-xhdpi"
private const val LANDSCAPE = "w800dp-h360dp-land-xhdpi"

/** The notice over the video of a session that lost its connection, in the three shapes of the screen. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ReconnectNoticeTest {
    @get:Rule(order = 0)
    val activity = EmptyActivity()

    @get:Rule(order = 1)
    val compose = createComposeRule()

    private var attempt by mutableStateOf<Attempt?>(null)

    @Test
    @Config(qualifiers = PORTRAIT)
    fun `SPEC-009 AC-27 - in portrait, waiting for the network takes the place of the attempt`() =
        check(ScreenMode.PORTRAIT, width = 720f, height = 1600f)

    @Test
    @Config(qualifiers = LANDSCAPE)
    fun `SPEC-009 AC-27 - in landscape, waiting for the network takes the place of the attempt`() =
        check(ScreenMode.LANDSCAPE, width = 1600f, height = 720f)

    @Test
    @Config(qualifiers = LANDSCAPE)
    fun `SPEC-008 SPEC-009 AC-27 - in the immersive mode, waiting for the network takes the place of the attempt`() =
        check(ScreenMode.IMMERSIVE, width = 1600f, height = 720f)

    private fun check(mode: ScreenMode, width: Float, height: Float) {
        val session = LiveSession(AppSettings(), { usualMs, _ -> usualMs }, Nobody)
        val labelLine = LABEL_LINE_SP * 2f
        session.windowChanged(SessionWindow(width = width, height = height, density = 2f, labelLine = labelLine))
        session.connected(resumed = false)
        if (mode == ScreenMode.IMMERSIVE) session.enterImmersive()
        session.disconnected()
        assertEquals(mode, session.view.mode)
        compose.setContent {
            SessionTheme {
                SessionScreen(session, attempt, ReturnText.NEW_PIN, onEnd = {}, onTiming = { _, _, _ -> })
            }
        }

        compose.onNodeWithText("Conexão perdida. Esperando a rede voltar…").assertIsDisplayed()
        compose.onNodeWithText("Reconectando…", substring = true).assertDoesNotExist()
        attempt = Attempt(2, 5)
        compose.onNodeWithText("Conexão perdida. Reconectando… (tentativa 2 de 5)").assertIsDisplayed()
        compose.onNodeWithText("Esperando a rede voltar…", substring = true).assertDoesNotExist()
        session.end()
    }

    /** A computer that takes nothing: the session lost it. */
    private object Nobody : Computer {
        override fun send(input: ClientInput): Long? = null

        override fun isConfirmed(seq: Long): Boolean = true

        override fun send(message: Message) = Unit
    }
}
