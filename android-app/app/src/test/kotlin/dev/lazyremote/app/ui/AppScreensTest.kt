package dev.lazyremote.app.ui

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import dev.lazyremote.app.FakePhone
import dev.lazyremote.app.SessionViewModel
import dev.lazyremote.app.advance
import dev.lazyremote.app.session.LABEL_LINE_SP
import dev.lazyremote.app.waitFor
import dev.lazyremote.client.SessionWindow
import dev.lazyremote.client.ThemeChoice
import dev.lazyremote.protocol.AuthRejectReason
import dev.lazyremote.protocol.AuthRejected
import dev.lazyremote.protocol.Close
import dev.lazyremote.protocol.CloseReason
import dev.lazyremote.protocol.Codec
import dev.lazyremote.protocol.Hello
import dev.lazyremote.protocol.PROTOCOL_VERSION
import dev.lazyremote.protocol.PairRequest
import dev.lazyremote.protocol.Role
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private const val NO_ANSWER =
    "Não foi possível conectar. Confira se o Lazy Remote está aberto no computador e se o celular está na mesma " +
        "rede Wi-Fi."

/**
 * The screens of the app over its view model and flow, on a phone whose computers, search and keys are made up: each
 * screen shows what the flow says and tells it what the user does.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w360dp-h800dp-port-xhdpi")
class AppScreensTest {
    @get:Rule(order = 0)
    val activity = EmptyActivity()

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val phone = FakePhone()
    private val computer = phone.computer(1, "192.168.0.10:47321")
    private lateinit var vm: SessionViewModel

    @Before
    fun open() {
        phone.wifiUp()
        vm = phone.viewModel()
        // As the window of the activity says it, for the session screen to lay out.
        vm.onWindow(SessionWindow(width = 720f, height = 1600f, density = 2f, labelLine = LABEL_LINE_SP * 2f))
        vm.onAppForeground()
        compose.setContent { LazyRemoteTheme(ThemeChoice.DARK) { LazyRemoteApp(vm) } }
        awaitText("Nenhum computador ainda")
    }

    @After
    fun close() = phone.close()

    @Test
    fun `SPEC-002 AC-18 SPEC-011 AC-13 - from the address and the PIN to a session, its end and back to the list`() {
        compose.onNodeWithText("Digitar endereço").performClick()
        compose.onNode(hasSetTextAction()).performTextInput(computer.address)
        compose.onNodeWithText("Continuar").performClick()
        compose.onNodeWithText("Primeira conexão com este endereço.").assertIsDisplayed()
        compose.onNodeWithText("Use o PIN de 6 dígitos mostrado no computador ${computer.address}.")
            .assertIsDisplayed()
        compose.onNodeWithContentDescription("PIN").performTextInput("000000")
        compose.onNodeWithText("Conectar").performClick()
        awaitText("PIN incorreto. Confira o PIN mostrado no computador.")
        compose.onNodeWithContentDescription("PIN").performTextReplacement(computer.pin)
        compose.onNodeWithText("Conectar").performClick()

        awaitDescription("Encerrar sessão")
        // Back asks before ending, and once more closes the question (SPEC-006, AC-11).
        back()
        compose.onNodeWithText("Encerrar sessão?").assertIsDisplayed()
        back()
        compose.onNodeWithText("Encerrar sessão?").assertDoesNotExist()
        compose.onNodeWithContentDescription("Encerrar sessão").performClick()
        compose.onNodeWithText("Você pode voltar sem PIN.", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Encerrar sessão").performClick()
        awaitText("Você encerrou a conexão com PC-1.")

        compose.onNodeWithText("Conectar de novo").performClick()
        awaitDescription("Encerrar sessão")
        computer.link.push(Close(CloseReason.ENDED_BY_HOST))
        awaitText("Sessão encerrada pelo computador")
        back()
        compose.onNodeWithText("PC-1").assertIsDisplayed()
        back()
        compose.runOnUiThread { assertTrue(compose.activity.isFinishing) }
    }

    @Test
    fun `SPEC-002 AC-18 - Back goes one step at a time, and only the first screen leaves it to Android`() {
        compose.onNodeWithContentDescription("Abrir configurações").performClick()
        compose.onNodeWithText("Licenças de terceiros").performScrollTo().performClick()
        compose.onNodeWithText("O Lazy Remote usa os componentes abaixo", substring = true).assertIsDisplayed()
        back()
        compose.onNodeWithText("Licenças de terceiros").assertExists()
        back()
        compose.onNodeWithText("Nenhum computador ainda").assertIsDisplayed()

        compose.onNodeWithText("Digitar endereço").performClick()
        compose.onNode(hasSetTextAction()).performTextInput(computer.address)
        compose.onNodeWithText("Continuar").performClick()
        compose.onNodeWithText("Digite o PIN").assertIsDisplayed()
        back()
        compose.onNodeWithText("Endereço do computador").assertIsDisplayed()
        back()
        compose.onNodeWithText("Nenhum computador ainda").assertIsDisplayed()
        compose.runOnUiThread { assertFalse(compose.activity.isFinishing) }
    }

    @Test
    fun `SPEC-002 AC-20 - what is wrong with an address is said at its field`() {
        compose.onNodeWithText("Digitar endereço").performClick()
        compose.onNode(hasSetTextAction()).performTextInput("abc")
        compose.onNodeWithText("Continuar").performClick()
        compose.onNodeWithText("Use o formato IP:porta", substring = true).assertIsDisplayed()

        compose.onNode(hasSetTextAction()).performTextReplacement("192.168.0.99:47321")
        compose.onNodeWithText("Continuar").performClick()
        compose.onNodeWithContentDescription("PIN").performTextInput("123456")
        compose.onNodeWithText("Conectar").performClick()
        awaitText(NO_ANSWER)
        compose.onNode(hasSetTextAction()).assertTextContains("192.168.0.99:47321")
    }

    @Test
    fun `SPEC-002 AC-20 SPEC-012 AC-21 - a computer of the list that doesn't answer says so on its row`() {
        pair()
        leaveSession()
        phone.unplug(computer)
        compose.onNodeWithText("PC-1").performClick()
        awaitText(NO_ANSWER)
        compose.onNodeWithText("Não respondeu").assertIsDisplayed()
    }

    @Test
    fun `SPEC-012 AC-15 - the warning of a different computer asks before it forgets the other`() {
        pair()
        leaveSession()
        phone.unplug(computer)
        phone.computer(2, computer.address)
        compose.onNodeWithText("PC-1").performClick()
        awaitText("Computador diferente do esperado")
        compose.onNodeWithText("Cancelar").performClick()
        compose.onNodeWithText("Computador diferente do esperado").assertDoesNotExist()

        compose.onNodeWithText("PC-1").performClick()
        awaitText("Computador diferente do esperado")
        compose.onNodeWithText("Esquecer e parear de novo").performClick()
        compose.onNodeWithText("Esquecer").performClick()
        awaitText("Primeira conexão com este computador.")
    }

    @Test
    fun `SPEC-012 AC-40 - for a typed address the warning offers to pair anyway`() {
        pair()
        leaveSession()
        phone.unplug(computer)
        phone.computer(2, computer.address)
        compose.onNodeWithText("Digitar endereço").performClick()
        // The field still has the address of the session before.
        compose.onNode(hasSetTextAction()).assertTextContains(computer.address)
        compose.onNodeWithText("Continuar").performClick()
        awaitText("Computador diferente do esperado")
        compose.onNodeWithText("Parear mesmo assim").performClick()
        compose.onNodeWithText("Digite o PIN").assertIsDisplayed()
    }

    @Test
    fun `SPEC-006 AC-14 - without a known computer, Conectar de novo shows the address again`() {
        computer.greeting = Close(CloseReason.HOST_SHUTDOWN)
        compose.onNodeWithText("Digitar endereço").performClick()
        compose.onNode(hasSetTextAction()).performTextInput(computer.address)
        compose.onNodeWithText("Continuar").performClick()
        compose.onNodeWithContentDescription("PIN").performTextInput(computer.pin)
        compose.onNodeWithText("Conectar").performClick()
        awaitText("Computador desconectado")
        compose.onNodeWithText("Conectar de novo").performClick()
        compose.onNode(hasSetTextAction()).assertTextContains(computer.address)
    }

    @Test
    fun `SPEC-006 AC-14 - after incompatible versions there is only the way back to the first screen`() {
        computer.greeting = Hello(PROTOCOL_VERSION + 1, Role.HOST, listOf(Codec.H264))
        compose.onNodeWithText("Digitar endereço").performClick()
        compose.onNode(hasSetTextAction()).performTextInput(computer.address)
        compose.onNodeWithText("Continuar").performClick()
        compose.onNodeWithContentDescription("PIN").performTextInput(computer.pin)
        compose.onNodeWithText("Conectar").performClick()
        awaitText("Versões incompatíveis")
        compose.onNodeWithText("Conectar de novo").assertDoesNotExist()
        compose.onNodeWithText("Voltar ao início").performClick()
        compose.onNodeWithText("Nenhum computador ainda").assertIsDisplayed()
    }

    @Test
    fun `SPEC-002 AC-18 - from the QR code reader, its button and Back go to typing the address`() {
        compose.onNodeWithText("Ler QR Code do computador").performClick()
        compose.onNodeWithText("Digitar endereço").performClick()
        compose.onNodeWithText("Endereço do computador").assertIsDisplayed()
        back()
        compose.onNodeWithText("Ler QR Code do computador").performClick()
        back()
        compose.onNodeWithText("Endereço do computador").assertIsDisplayed()
    }

    @Test
    fun `SPEC-012 AC-8 - forgetting a computer from its row takes it off the list, with its key`() {
        pair()
        leaveSession()
        compose.onNodeWithContentDescription("Opções de PC-1").performClick()
        compose.onNodeWithText("Esquecer computador").performClick()
        compose.onNodeWithText("Esquecer").performClick()
        awaitText("Nenhum computador ainda")
        waitFor("its key to go") { phone.keys.isEmpty() }
    }

    @Test
    fun `SPEC-002 AC-16 - Cancelar on the way in goes back to the PIN screen`() {
        computer.isSilent = true
        compose.onNodeWithText("Digitar endereço").performClick()
        compose.onNode(hasSetTextAction()).performTextInput(computer.address)
        compose.onNodeWithText("Continuar").performClick()
        compose.onNodeWithContentDescription("PIN").performTextInput(computer.pin)
        compose.onNodeWithText("Conectar").performClick()
        awaitText("Conectando ao computador…")
        waitFor("the PIN to arrive") { computer.links.isNotEmpty() && computer.link.sent.any { it is PairRequest } }
        compose.onNodeWithText("Cancelar").performClick()
        compose.onNodeWithText("Digite o PIN").assertIsDisplayed()
        waitFor("the connection to close") { computer.link.isClosed }
    }

    @Test
    fun `SPEC-002 - a computer that takes no PIN for a while says for how long, and then takes one again`() {
        computer.nextAnswer = AuthRejected(AuthRejectReason.LOCKED_OUT, 90_000)
        compose.onNodeWithText("Digitar endereço").performClick()
        compose.onNode(hasSetTextAction()).performTextInput(computer.address)
        compose.onNodeWithText("Continuar").performClick()
        compose.onNodeWithContentDescription("PIN").performTextInput(computer.pin)
        compose.onNodeWithText("Conectar").performClick()
        awaitText("Muitas tentativas erradas. Tente de novo em 1 min 30 s.")
        advance(91_000)
        compose.onNodeWithText("Muitas tentativas erradas", substring = true).assertDoesNotExist()
    }

    @Test
    fun `SPEC-006 AC-14 SPEC-011 AC-13 - a computer that didn't authorize the phone asks for a PIN again`() {
        computer.authorizesOnPairing = false
        pair()
        compose.onNodeWithContentDescription("Encerrar sessão").performClick()
        compose.onNodeWithText("será preciso usar um novo PIN", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Encerrar sessão").performClick()
        awaitText("Conectar de novo")
        compose.onNodeWithText("Conectar de novo").performClick()
        compose.onNodeWithText("Use o PIN de 6 dígitos mostrado no computador PC-1.").assertIsDisplayed()
    }

    @Test
    fun `SPEC-009 AC-27 - on the way back the notice tells the attempt, or that it waits for the network`() {
        pair()
        phone.unplug(computer)
        computer.link.breakWith()
        awaitText("Conexão perdida. Reconectando… (tentativa 1 de 5)")
        phone.wifiDown()
        awaitText("Conexão perdida. Esperando a rede voltar…")
    }

    // ---------------------------------------------------------------- helpers

    private fun awaitText(text: String) = waitFor("\"$text\" on screen") {
        compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
    }

    private fun awaitDescription(text: String) = waitFor("\"$text\" on screen") {
        compose.onAllNodesWithContentDescription(text).fetchSemanticsNodes().isNotEmpty()
    }

    /** Android's Back, once the screen that answers it is there. */
    private fun back() {
        compose.waitForIdle()
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        advance(10)
    }

    private fun pair() {
        compose.onNodeWithText("Digitar endereço").performClick()
        compose.onNode(hasSetTextAction()).performTextInput(computer.address)
        compose.onNodeWithText("Continuar").performClick()
        compose.onNodeWithContentDescription("PIN").performTextInput(computer.pin)
        compose.onNodeWithText("Conectar").performClick()
        awaitDescription("Encerrar sessão")
    }

    private fun leaveSession() {
        vm.flow!!.endSession()
        vm.flow!!.leaveEnded()
        awaitText("PC-1")
    }
}
