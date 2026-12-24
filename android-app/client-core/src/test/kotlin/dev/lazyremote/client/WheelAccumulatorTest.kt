package dev.lazyremote.client

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class WheelAccumulatorTest {

    @Test
    fun `um passo de rolagem vale 120 unidades`() {
        val wheel = WheelAccumulator()
        assertEquals(listOf<Short>(120), wheel.add(40f))
    }

    @Test
    fun `movimentos pequenos acumulam ate um passo`() {
        val wheel = WheelAccumulator()
        assertTrue(wheel.add(20f).isEmpty())
        assertEquals(listOf<Short>(120), wheel.add(20f))
    }

    @Test
    fun `direcao negativa preserva o sinal`() {
        val wheel = WheelAccumulator()
        assertEquals(listOf<Short>(-120), wheel.add(-40f))
    }

    @Test
    fun `passos grandes sao divididos abaixo de 1200 por evento`() {
        val wheel = WheelAccumulator()
        assertEquals(listOf<Short>(1200, 1200), wheel.add(800f))
    }

    @Test
    fun `reset zera o acumulado`() {
        val wheel = WheelAccumulator()
        wheel.add(20f)
        wheel.reset()
        assertTrue(wheel.add(20f).isEmpty())
    }
}
