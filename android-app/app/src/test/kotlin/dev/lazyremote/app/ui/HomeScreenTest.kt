package dev.lazyremote.app.ui

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.graphics.ColorUtils
import dev.lazyremote.client.ComputerId
import dev.lazyremote.client.ComputerRow
import dev.lazyremote.client.LastSeen
import dev.lazyremote.client.RowStatus
import dev.lazyremote.client.ThemeChoice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The list of computers of SPEC-012, with ready data. The graphics of Android measure the letters as a phone does, so
 * the places and sizes count.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w360dp-h800dp-xhdpi")
class HomeScreenTest {
    @get:Rule(order = 0)
    val activity = EmptyActivity()

    @get:Rule(order = 1)
    val compose = createComposeRule()

    private var rows by mutableStateOf(emptyList<ComputerRow>())
    private var failure by mutableStateOf<RowFailure?>(null)
    private var theme by mutableStateOf(ThemeChoice.DARK)
    private var fontScale by mutableStateOf(1f)
    private val connected = mutableListOf<ComputerId>()
    private val forgotten = mutableListOf<ComputerId>()
    private var scans = 0
    private lateinit var colors: ColorScheme

    private val desktop = ComputerRow(ComputerId("aa"), "DESKTOP-SALA", RowStatus.AVAILABLE, lastSeen = null)
    private val notebook =
        ComputerRow(ComputerId("bb"), "NOTEBOOK", RowStatus.OUT_OF_REACH, lastSeen = LastSeen.Yesterday)

    @Test
    fun `SPEC-012 AC-23 - a line has the name, the situation, Conectar and the three dots, and a tap connects`() {
        home(desktop)

        compose.onNodeWithText("Seus computadores").assertIsDisplayed()
        line("DESKTOP-SALA").assertTextEquals("DESKTOP-SALA", "Disponível")
        compose.onNodeWithContentDescription("Opções de DESKTOP-SALA").assertIsDisplayed()
        line("DESKTOP-SALA").performClick()
        compose.onNodeWithText("Conectar").performClick()
        assertEquals(listOf(desktop.id, desktop.id), connected)
    }

    @Test
    fun `SPEC-012 AC-23 - out of reach, the line has no Conectar and a tap still connects`() {
        home(notebook)

        compose.onNodeWithText("Conectar").assertDoesNotExist()
        line("NOTEBOOK").assertTextEquals("NOTEBOOK", "Fora da rede, visto ontem")
        compose.onNodeWithContentDescription("Opções de NOTEBOOK").assertIsDisplayed()
        line("NOTEBOOK").performClick()
        assertEquals(listOf(notebook.id), connected)
    }

    @Test
    fun `SPEC-012 AC-24 - a screen reader reads name and situation in one stop, and calls the tap Conectar`() {
        home(desktop, notebook)

        line("DESKTOP-SALA").assertTextEquals("DESKTOP-SALA", "Disponível")
        line("NOTEBOOK").assertTextEquals("NOTEBOOK", "Fora da rede, visto ontem")
        for (name in listOf("DESKTOP-SALA", "NOTEBOOK")) {
            assertEquals("Conectar", line(name).fetchSemanticsNode().config[SemanticsActions.OnClick].label)
        }
    }

    @Test
    fun `SPEC-012 AC-24 - a line doesn't talk when its situation changes by itself`() {
        home(desktop, notebook)

        for (status in RowStatus.entries) {
            rows = listOf(desktop.copy(status = status), notebook)
            compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion), useUnmergedTree = true)
                .assertCountEquals(0)
        }
    }

    @Test
    fun `SPEC-012 AC-19 - each situation has its words and its color, and out of reach dims the name too`() {
        home(desktop)

        val cases = listOf(
            Triple(RowStatus.SEARCHING, "Procurando…", colors.onSurfaceVariant),
            Triple(RowStatus.AVAILABLE, "Disponível", colors.primary),
            Triple(RowStatus.NO_ANSWER, "Não respondeu", colors.error),
            Triple(RowStatus.OUT_OF_REACH, "Fora da rede", colors.onSurfaceVariant),
        )
        for ((status, words, color) in cases) {
            rows = listOf(desktop.copy(status = status))
            assertEquals(words, color, text(words).textColor())
            val name = if (status == RowStatus.OUT_OF_REACH) colors.onSurfaceVariant else colors.onSurface
            assertEquals(words, name, text("DESKTOP-SALA").textColor())
        }
    }

    @Test
    fun `SPEC-012 AC-20 - out of reach says when the computer was last seen, in two digits`() {
        home(notebook)

        val cases = listOf(
            LastSeen.Today(4, 5) to "Fora da rede, visto hoje às 04:05",
            LastSeen.Today(14, 32) to "Fora da rede, visto hoje às 14:32",
            LastSeen.Yesterday to "Fora da rede, visto ontem",
            LastSeen.Date(2, 3) to "Fora da rede, visto em 02/03",
            LastSeen.Date(12, 12) to "Fora da rede, visto em 12/12",
            LastSeen.FullDate(1, 2, 2025) to "Fora da rede, visto em 01/02/2025",
            null to "Fora da rede",
        )
        for ((seen, words) in cases) {
            rows = listOf(notebook.copy(lastSeen = seen))
            text(words).assertIsDisplayed()
            // With the usual letters, it is in one line, as in the design.
            assertEquals(words, 1, text(words).textLayout().lineCount)
        }
    }

    @Test
    fun `SPEC-012 AC-23 - with the usual letters a line is 72 dp high in every situation`() {
        home(desktop)

        for (status in RowStatus.entries) {
            rows = listOf(desktop.copy(status = status, lastSeen = LastSeen.FullDate(12, 12, 2025)))
            line("DESKTOP-SALA").assertHeightIsEqualTo(72.dp)
        }
    }

    @Test
    fun `SPEC-012 AC-23 - a line keeps its height when the button leaves, also with large letters`() {
        home(desktop)

        // A short name leaves the situation as what decides where the button goes.
        for (name in listOf("DESKTOP-SALA", "PC")) {
            for (scale in listOf(1f, 1.15f, 1.3f, 1.5f, 1.8f, 2f)) {
                fontScale = scale
                val heights = listOf(RowStatus.AVAILABLE, RowStatus.SEARCHING, RowStatus.OUT_OF_REACH).map {
                    rows = listOf(desktop.copy(name = name, status = it))
                    line(name).height()
                }
                assertEquals("$name at $scale", List(heights.size) { heights.first() }, heights)
            }
        }
    }

    @Test
    fun `SPEC-012 AC-24 - Conectar goes under the texts when large letters leave no room beside them`() {
        home(desktop)
        val button = compose.onNodeWithText("Conectar")

        assertTrue(button.getUnclippedBoundsInRoot().left >= text("DESKTOP-SALA").getUnclippedBoundsInRoot().right)
        fontScale = 2f
        assertTrue(button.getUnclippedBoundsInRoot().top >= text("Disponível").getUnclippedBoundsInRoot().bottom)
    }

    @Test
    fun `SPEC-012 AC-23 - a long name breaks into lines and leaves the button and the dots on the screen`() {
        home(desktop)

        val names = listOf(
            "N".repeat(64),
            "NOTEBOOK (10.0.0.5:47321)",
            "Computador da sala de reuniões do segundo andar",
        )
        for (name in names) {
            rows = listOf(desktop.copy(name = name))
            val shown = text(shownAddress(name))
            assertTrue(name, shown.textLayout().lineCount > 1)
            assertFalse(name, shown.textLayout().hasVisualOverflow)
            val dots = compose.onNodeWithContentDescription("Opções de $name")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val button = compose.onNodeWithText("Conectar").assertIsDisplayed().getUnclippedBoundsInRoot()
            assertTrue(name, dots.right <= 360.dp && button.right <= dots.left)
            assertTrue(name, shown.getUnclippedBoundsInRoot().right <= dots.left)
        }
    }

    @Test
    fun `SPEC-012 AC-23 - forgetting asks first, by the name of the computer`() {
        home(desktop, notebook)

        askToForget("NOTEBOOK")
        compose.onNodeWithText("Esquecer NOTEBOOK?").assertIsDisplayed()
        compose.onNodeWithText("Na próxima conexão será preciso conferir o computador de novo.").assertIsDisplayed()
        compose.onNodeWithText("Cancelar").performClick()
        compose.onNodeWithText("Esquecer NOTEBOOK?").assertDoesNotExist()
        assertEquals(emptyList<ComputerId>(), forgotten)

        askToForget("NOTEBOOK")
        compose.onNodeWithText("Esquecer").performClick()
        assertEquals(listOf(notebook.id), forgotten)
        assertEquals(emptyList<ComputerId>(), connected)
    }

    @Test
    fun `SPEC-012 AC-23 - the menu and the question are of the computer, not of its place in the list`() {
        home(desktop, notebook)

        compose.onNodeWithContentDescription("Opções de NOTEBOOK").performClick()
        rows = listOf(notebook, desktop)
        compose.onNodeWithText("Esquecer computador").performClick()
        compose.onNodeWithText("Esquecer NOTEBOOK?").assertIsDisplayed()
        rows = listOf(desktop.copy(id = ComputerId("cc"), name = "PC"), desktop, notebook)
        compose.onNodeWithText("Esquecer NOTEBOOK?").assertIsDisplayed()
        compose.onNodeWithText("Esquecer").performClick()
        assertEquals(listOf(notebook.id), forgotten)
    }

    @Test
    fun `SPEC-012 AC-23 - the menu and the question close with their computer, and don't come back with it`() {
        home(desktop, notebook)

        compose.onNodeWithContentDescription("Opções de NOTEBOOK").performClick()
        rows = listOf(desktop)
        compose.onNodeWithText("Esquecer computador").assertDoesNotExist()
        rows = listOf(desktop, notebook)
        compose.onNodeWithText("Esquecer computador").assertDoesNotExist()

        askToForget("NOTEBOOK")
        rows = listOf(desktop)
        compose.onNodeWithText("Esquecer NOTEBOOK?").assertDoesNotExist()
        rows = listOf(desktop, notebook)
        compose.onNodeWithText("Esquecer NOTEBOOK?").assertDoesNotExist()
        assertEquals(emptyList<ComputerId>(), forgotten)
    }

    @Test
    fun `SPEC-012 AC-21 - the error of an attempt is under its computer, and is said when it appears`() {
        val message = "Não foi possível conectar. Confira se o Lazy Remote está aberto no computador."
        home(desktop.copy(status = RowStatus.NO_ANSWER), notebook)

        failure = RowFailure(desktop.id, message)
        val card = compose.onNodeWithText(message).assertIsDisplayed()
        card.assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
        assertTrue(card.getUnclippedBoundsInRoot().top >= line("DESKTOP-SALA").getUnclippedBoundsInRoot().bottom)
        assertTrue(card.getUnclippedBoundsInRoot().bottom <= line("NOTEBOOK").getUnclippedBoundsInRoot().top)

        failure = RowFailure(ComputerId("zz"), message)
        card.assertDoesNotExist()
    }

    @Test
    fun `SPEC-012 AC-23 - without computers, reading a QR Code is the way in`() {
        home()

        compose.onNodeWithText("Nenhum computador ainda").assertIsDisplayed()
        compose.onNodeWithText("Abra o Lazy Remote no computador.").assertIsDisplayed()
        compose.onNodeWithText("Ler QR Code de outro computador").assertDoesNotExist()
        compose.onNodeWithText("Ler QR Code do computador").performClick()
        assertEquals(1, scans)
    }

    @Test
    fun `SPEC-012 Interface - a dimmed line keeps a contrast of 4,5 to 1 in both themes`() {
        home(notebook)

        for (choice in listOf(ThemeChoice.DARK, ThemeChoice.LIGHT)) {
            theme = choice
            compose.waitForIdle()
            for (words in listOf("NOTEBOOK", "Fora da rede, visto ontem")) {
                val ratio = ColorUtils.calculateContrast(text(words).textColor().toArgb(), colors.background.toArgb())
                assertTrue("$words, $choice: $ratio", ratio >= 4.5)
            }
        }
    }

    private fun home(vararg computers: ComputerRow) {
        rows = computers.toList()
        compose.setContent {
            Outside(theme, fontScale) {
                colors = MaterialTheme.colorScheme
                HomeScreen(rows, failure, connected::add, forgotten::add, { scans++ }, {}, {})
            }
        }
    }

    /** The whole line of a computer, which is where a screen reader stops. */
    private fun line(name: String) = compose.onNode(hasClickAction() and hasText(name))

    /** One text by itself, also when the line reads it together with another. */
    private fun text(words: String) = compose.onNodeWithText(words, useUnmergedTree = true)

    private fun askToForget(name: String) {
        compose.onNodeWithContentDescription("Opções de $name").performClick()
        compose.onNodeWithText("Esquecer computador").performClick()
    }

    private fun SemanticsNodeInteraction.height(): Dp = getUnclippedBoundsInRoot().let { it.bottom - it.top }
}
