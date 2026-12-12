package dev.lazyremote.client

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Limiares de SPEC-004: pinça a partir de 12 dp de variação de distância, deslocamento a partir de 10 dp. */
private const val PINCH = 36f // 12 dp a 3x
private const val SLOP = 30f // 10 dp a 3x

private fun gesture() = TwoFingerGesture(PINCH, SLOP)

class TwoFingerGestureTest {

    @Test
    fun `afastar os dedos e pinca e nao emite rolagem`() {
        val g = gesture()
        g.begin(400f, 500f, 600f, 500f) // distância 200
        val early = g.move(395f, 500f, 605f, 500f) // variação 10 < 36
        assertEquals(TwoFingerGesture.Kind.UNDECIDED, early.kind)
        val step = g.move(350f, 500f, 650f, 500f) // distância 300
        assertEquals(TwoFingerGesture.Kind.PINCH, step.kind)
        assertEquals(1.5f, step.zoomFactor, 0.001f)
        assertEquals(500f, step.focusX, 0.001f)
        assertEquals(0f, step.panDx)
        assertEquals(0f, step.panDy)
    }

    @Test
    fun `deslize paralelo e deslocamento mesmo com zoom`() {
        val g = gesture()
        g.begin(400f, 500f, 600f, 500f)
        assertEquals(TwoFingerGesture.Kind.UNDECIDED, g.move(400f, 510f, 600f, 510f).kind)
        val step = g.move(400f, 540f, 600f, 540f)
        assertEquals(TwoFingerGesture.Kind.PAN, step.kind)
        // O que se acumulou antes da decisão é entregue de uma vez.
        assertEquals(40f, step.panDy, 0.001f)
        assertEquals(1f, step.zoomFactor)
        val next = g.move(400f, 560f, 600f, 560f)
        assertEquals(20f, next.panDy, 0.001f)
    }

    @Test
    fun `decisao e definitiva ate os dedos sairem`() {
        val g = gesture()
        g.begin(400f, 500f, 600f, 500f)
        g.move(400f, 540f, 600f, 540f) // PAN
        val step = g.move(300f, 540f, 700f, 540f) // depois abre os dedos: continua PAN
        assertEquals(TwoFingerGesture.Kind.PAN, step.kind)
        assertEquals(1f, step.zoomFactor)
        assertFalse(g.end(heldMs = 200))
    }

    @Test
    fun `translacao maior que a variacao de distancia nao e pinca`() {
        val g = gesture()
        g.begin(400f, 500f, 600f, 500f)
        // Distância varia 40 (>= 36), mas o ponto médio anda 80: predomina a translação.
        val step = g.move(480f, 500f, 720f, 500f)
        assertEquals(TwoFingerGesture.Kind.PAN, step.kind)
    }

    @Test
    fun `toque curto sem variacao e clique direito`() {
        val g = gesture()
        g.begin(400f, 500f, 600f, 500f)
        assertEquals(TwoFingerGesture.Kind.UNDECIDED, g.move(402f, 503f, 598f, 502f).kind)
        assertTrue(g.end(heldMs = 150))
    }

    @Test
    fun `toque longo nao e clique direito`() {
        val g = gesture()
        g.begin(400f, 500f, 600f, 500f)
        assertFalse(g.end(heldMs = 450))
    }

    @Test
    fun `pinca nao termina em clique ao levantar os dedos`() {
        val g = gesture()
        g.begin(400f, 500f, 600f, 500f)
        assertEquals(TwoFingerGesture.Kind.PINCH, g.move(300f, 500f, 700f, 500f).kind)
        assertFalse(g.end(heldMs = 100))
    }

    @Test
    fun `pinca fechando os dedos reduz o zoom`() {
        val g = gesture()
        g.begin(300f, 500f, 700f, 500f) // 400
        val step = g.move(380f, 500f, 620f, 500f) // 240
        assertEquals(TwoFingerGesture.Kind.PINCH, step.kind)
        assertEquals(0.6f, step.zoomFactor, 0.001f)
    }

    @Test
    fun `durante o arrastar a pinca e ignorada`() {
        val g = gesture()
        g.pinchAllowed = false
        g.begin(400f, 500f, 600f, 500f)
        val step = g.move(300f, 500f, 700f, 500f)
        assertTrue(step.kind != TwoFingerGesture.Kind.PINCH)
        assertEquals(1f, step.zoomFactor)
    }

    @Test
    fun `novo gesto comeca indeciso`() {
        val g = gesture()
        g.begin(400f, 500f, 600f, 500f)
        g.move(300f, 500f, 700f, 500f)
        g.end(100)
        g.begin(400f, 500f, 600f, 500f)
        assertEquals(TwoFingerGesture.Kind.UNDECIDED, g.kind)
    }
}
