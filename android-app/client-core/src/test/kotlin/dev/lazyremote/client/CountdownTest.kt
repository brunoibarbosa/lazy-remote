package dev.lazyremote.client

import kotlin.test.assertEquals
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

/** SPEC-002, "Erros": the wait that the computer asks for after too many wrong PINs. */
@OptIn(ExperimentalCoroutinesApi::class)
class CountdownTest {
    @Test
    fun `it tells every second that is left, rounded up, and then zero`() = runTest {
        val told = mutableListOf<Pair<Long, Int>>()
        countdown({ currentTime }, 2_500) { told += currentTime to it }
        assertEquals(listOf(0L to 3, 500L to 2, 1_500L to 1, 2_500L to 0), told)
    }

    /** The clock of the phone goes on while it sleeps, and the app doesn't. */
    @Test
    fun `the time that the phone sleeps counts`() = runTest {
        var asleepMs = 0L
        val told = mutableListOf<Int>()
        countdown({ currentTime + asleepMs }, 300_000) {
            told += it
            if (it == 299) asleepMs = 200_000
            if (it == 97) asleepMs = 900_000
        }
        assertEquals(listOf(300, 299, 98, 97, 0), told)
    }

    @Test
    fun `without a wait there is only the zero`() = runTest {
        val told = mutableListOf<Int>()
        countdown({ currentTime }, 0) { told += it }
        assertEquals(listOf(0), told)
        assertEquals(0, currentTime)
    }
}
