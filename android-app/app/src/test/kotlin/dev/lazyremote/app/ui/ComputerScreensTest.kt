package dev.lazyremote.app.ui

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dev.lazyremote.app.R
import dev.lazyremote.client.EndReason
import dev.lazyremote.client.ReturnText
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private const val ADDRESS = "192.168.0.10:47321"

/** The screens outside the list that say which computer it is about, with ready data. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w360dp-h800dp-xhdpi")
class ComputerScreensTest {
    @get:Rule(order = 0)
    val activity = EmptyActivity()

    @get:Rule(order = 1)
    val compose = createComposeRule()

    /** What is on the screen, which a test changes. */
    private var content by mutableStateOf<@Composable () -> Unit>({})
    private lateinit var colors: ColorScheme

    @Test
    fun `SPEC-012 AC-38 - the PIN screen has the line that it gets, or none, and an error comes with it`() {
        var line by mutableStateOf<Int?>(R.string.pin_first_connection)
        var message by mutableStateOf<String?>(null)
        show { PinScreen("DESKTOP-SALA", line, pin = "", message, lockoutSeconds = 0, {}, {}, {}) }
        val lines = mapOf(
            R.string.pin_first_connection to "Primeira conexão com este endereço.",
            R.string.pin_first_connection_computer to "Primeira conexão com este computador.",
            R.string.pin_required to "O computador pediu um novo PIN para este celular.",
        )

        compose.onNodeWithText("Use o PIN de 6 dígitos mostrado no computador DESKTOP-SALA.").assertIsDisplayed()
        for ((id, words) in lines) {
            line = id
            message = null
            compose.onNodeWithText(words).assertIsDisplayed()
            message = "PIN incorreto. Confira o PIN mostrado no computador."
            compose.onNodeWithText("PIN incorreto. Confira o PIN mostrado no computador.").assertIsDisplayed()
            compose.onNodeWithText(words).assertIsDisplayed()
        }
        line = null
        lines.values.forEach { compose.onNodeWithText(it).assertDoesNotExist() }
        compose.onNodeWithText("PIN incorreto. Confira o PIN mostrado no computador.").assertIsDisplayed()
    }

    @Test
    fun `SPEC-002 - the PIN screen keeps the line and waits while the computer takes no PIN`() {
        var seconds by mutableStateOf(252)
        show {
            PinScreen(ADDRESS, R.string.pin_first_connection_computer, "123456", null, seconds, {}, {}, {})
        }

        compose.onNodeWithText("Muitas tentativas erradas. Tente de novo em 4 min 12 s.").assertIsDisplayed()
        compose.onNodeWithText("Primeira conexão com este computador.").assertIsDisplayed()
        compose.onNodeWithText("Conectar").assertIsNotEnabled()
        seconds = 0
        compose.onNodeWithText("Conectar").assertIsEnabled()
    }

    @Test
    fun `SPEC-012 AC-11 - the PIN, Conectando, the end and the question to forget say the name that they get`() {
        show { PinScreen("DESKTOP-SALA", null, "", null, 0, {}, {}, {}) }
        compose.onNodeWithText("Use o PIN de 6 dígitos mostrado no computador DESKTOP-SALA.").assertIsDisplayed()

        show { ConnectingScreen("DESKTOP-SALA", {}) }
        compose.onNodeWithText("DESKTOP-SALA").assertIsDisplayed()

        val endings = mapOf(
            EndReason.ENDED_BY_CLIENT to "Você encerrou a conexão com DESKTOP-SALA.",
            EndReason.ENDED_BY_HOST to "A sessão foi encerrada diretamente no computador DESKTOP-SALA.",
            EndReason.HOST_SHUTDOWN to "O Lazy Remote foi fechado no computador DESKTOP-SALA.",
        )
        for ((reason, words) in endings) {
            show { EndedScreen(reason, "DESKTOP-SALA", ReturnText.NEW_PIN, {}) }
            compose.onNodeWithText(words).assertIsDisplayed()
        }

        show { ForgetDialog("DESKTOP-SALA", {}, {}) }
        compose.onNodeWithText("Esquecer DESKTOP-SALA?").assertIsDisplayed()
    }

    @Test
    fun `SPEC-006 - after a lost connection, the end says how to come back`() {
        val texts = mapOf(
            ReturnText.NEW_PIN to
                "A conexão com o computador caiu. Peça um novo PIN no computador para conectar de novo.",
            ReturnText.WITHOUT_PIN to "A conexão com o computador caiu. Você pode voltar sem PIN.",
            ReturnText.SESSION_OVER to "A conexão com o computador caiu, e a sessão terminou.",
        )
        for ((lostText, words) in texts) {
            show { EndedScreen(EndReason.CONNECTION_LOST, "DESKTOP-SALA", lostText, {}) }
            compose.onNodeWithText("Conexão perdida").assertIsDisplayed()
            compose.onNodeWithText(words).assertIsDisplayed()
        }
    }

    @Test
    fun `SPEC-002 - the alert of a different computer cites the address and, when it has one, the name`() {
        var expected by mutableStateOf<String?>(null)
        show { DifferentComputerDialog(ADDRESS, expected, forgets = true, {}, {}) }

        compose.onNodeWithText("Computador diferente do esperado").assertIsDisplayed()
        compose.onNodeWithText(
            "O computador em $ADDRESS não é o mesmo do último pareamento. Pode ser outro computador nesse " +
                "endereço ou alguém tentando interceptar a conexão. Nada foi enviado.",
        ).assertIsDisplayed()

        expected = "DESKTOP-SALA"
        compose.onNodeWithText(
            "Quem respondeu em $ADDRESS não é DESKTOP-SALA. Pode ser outro computador nesse endereço ou alguém " +
                "tentando interceptar a conexão. Nada foi enviado.",
        ).assertIsDisplayed()
    }

    @Test
    fun `SPEC-002 - forgetting from the alert asks first, naming the computer or the address`() {
        var expected by mutableStateOf<String?>("DESKTOP-SALA")
        var cancelled = 0
        var paired = 0
        show { DifferentComputerDialog(ADDRESS, expected, forgets = true, { cancelled++ }, { paired++ }) }

        compose.onNodeWithText("Esquecer e parear de novo").performClick()
        compose.onNodeWithText("Esquecer DESKTOP-SALA?").assertIsDisplayed()
        compose.onNodeWithText("Cancelar").performClick()
        compose.onNodeWithText("Computador diferente do esperado").assertIsDisplayed()
        assertEquals(0, paired + cancelled)

        compose.onNodeWithText("Esquecer e parear de novo").performClick()
        compose.onNodeWithText("Esquecer").performClick()
        assertEquals(1, paired)
        expected = null
        compose.onNodeWithText("Esquecer $ADDRESS?").assertIsDisplayed()
        assertEquals(0, cancelled)
    }

    @Test
    fun `SPEC-012 AC-40 - Parear mesmo assim pairs at once, without the question of forgetting`() {
        var forgets by mutableStateOf(false)
        var cancelled = 0
        var paired = 0
        show { DifferentComputerDialog(ADDRESS, "DESKTOP-SALA", forgets, { cancelled++ }, { paired++ }) }

        compose.onNodeWithText("Esquecer e parear de novo").assertDoesNotExist()
        // In the approved design both second actions have the color of an error: neither is the safe way out.
        assertEquals(colors.error, compose.onNodeWithText("Parear mesmo assim", useUnmergedTree = true).textColor())
        compose.onNodeWithText("Parear mesmo assim").performClick()
        assertEquals(1, paired)
        compose.onNodeWithText("Esquecer DESKTOP-SALA?").assertDoesNotExist()
        compose.onNodeWithText("Cancelar").performClick()
        assertEquals(1, cancelled)

        forgets = true
        val second = compose.onNodeWithText("Esquecer e parear de novo", useUnmergedTree = true)
        assertEquals(colors.error, second.textColor())
        compose.onNodeWithText("Parear mesmo assim").assertDoesNotExist()
    }

    private var isShown = false

    private fun show(screen: @Composable () -> Unit) {
        content = screen
        if (!isShown) {
            isShown = true
            compose.setContent {
                Outside {
                    colors = MaterialTheme.colorScheme
                    content()
                }
            }
        }
    }
}
