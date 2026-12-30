package dev.lazyremote.app.qr

import android.util.Range
import android.util.Rational
import androidx.camera.core.Camera
import androidx.camera.core.CameraControl
import androidx.camera.core.CameraInfo
import androidx.camera.core.CameraState
import androidx.camera.core.ExposureState
import androidx.camera.core.FocusMeteringAction
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.lifecycle.MutableLiveData
import dev.lazyremote.app.ui.EmptyActivity
import java.lang.reflect.Proxy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/** SPEC-002, QR code reader: the light that the reader asks of the camera, as measured on a phone in RES-009. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class QrLightTest {
    @get:Rule(order = 0)
    val activity = EmptyActivity()

    @get:Rule(order = 1)
    val compose = createComposeRule()

    @Test
    fun `SPEC-002 AC-26 - measures the light only in the middle, until the reader closes`() {
        val camera = FakeCamera()

        camera.asCamera().measureLightInTheMiddle()

        val asked = camera.metered.single()
        val point = asked.meteringPointsAe.single()
        assertEquals(listOf(0.5f, 0.5f, 0.25f), listOf(point.x, point.y, point.size))
        assertEquals(0, asked.meteringPointsAf.size + asked.meteringPointsAwb.size)
        assertFalse(asked.isAutoCancelEnabled)
    }

    @Test
    fun `SPEC-002 AC-26 - asks for one stop less, in the steps of the camera`() {
        for ((step, index) in listOf(Rational(1, 6) to -6, Rational(1, 3) to -3, Rational(1, 2) to -2)) {
            val camera = FakeCamera(step, Range(-24, 24))
            camera.asCamera().measureLightInTheMiddle()
            assertEquals("step $step", listOf(index), camera.exposures)
        }
    }

    @Test
    fun `SPEC-002 AC-26 - asks only for what the camera can do`() {
        val short = FakeCamera(Rational(1, 6), Range(-4, 4))
        short.asCamera().measureLightInTheMiddle()
        assertEquals(listOf(-4), short.exposures)

        val fixed = FakeCamera(Rational.ZERO, Range(0, 0))
        fixed.asCamera().measureLightInTheMiddle()
        assertEquals(emptyList<Int>(), fixed.exposures)
        assertEquals(1, fixed.metered.size)
    }

    /** CameraX gives up the light when the app leaves the screen. */
    @Test
    fun `SPEC-002 AC-26 - asks for the light again each time the camera opens, while the reader is here`() {
        val camera = FakeCamera()
        var isHere by mutableStateOf(true)
        compose.setContent { if (isHere) MeasuresLightWhereTheCodeGoes(camera.asCamera()) }

        fun askedAfter(type: CameraState.Type): Pair<Int, Int> {
            compose.runOnIdle { camera.state.value = CameraState.create(type) }
            return compose.runOnIdle { camera.exposures.size to camera.metered.size }
        }
        assertEquals(0 to 0, askedAfter(CameraState.Type.OPENING))
        assertEquals(1 to 1, askedAfter(CameraState.Type.OPEN))
        assertEquals(1 to 1, askedAfter(CameraState.Type.CLOSED))
        assertEquals(2 to 2, askedAfter(CameraState.Type.OPEN))

        isHere = false
        assertEquals(2 to 2, askedAfter(CameraState.Type.OPEN))
    }
}

/** Writes down what is asked of a camera that has these exposures. */
private class FakeCamera(
    private val step: Rational = Rational(1, 6),
    private val range: Range<Int> = Range(-24, 24),
) {
    val metered = mutableListOf<FocusMeteringAction>()
    val exposures = mutableListOf<Int>()
    val state = MutableLiveData<CameraState>()

    private val camera by lazy {
        fake<Camera> { name, _ ->
            when (name) {
                "getCameraControl" -> control
                "getCameraInfo" -> info
                else -> null
            }
        }
    }

    private val control = fake<CameraControl> { name, arguments ->
        when (name) {
            "startFocusAndMetering" -> metered += arguments.single() as FocusMeteringAction
            "setExposureCompensationIndex" -> exposures += arguments.single() as Int
        }
        null
    }

    private val info = fake<CameraInfo> { name, _ ->
        when (name) {
            "getCameraState" -> state
            "getExposureState" -> exposure
            else -> null
        }
    }

    private val exposure = object : ExposureState {
        override fun getExposureCompensationIndex() = exposures.lastOrNull() ?: 0
        override fun getExposureCompensationRange() = range
        override fun getExposureCompensationStep() = step
        override fun isExposureCompensationSupported() = range.lower != range.upper
    }

    fun asCamera(): Camera = camera
}

/** The interfaces of CameraX have members that only CameraX may use; here they answer null. */
private inline fun <reified T> fake(crossinline answer: (name: String, arguments: List<Any?>) -> Any?): T =
    Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { self, method, arguments ->
        when (method.name) {
            "equals" -> self === arguments[0]
            "hashCode" -> System.identityHashCode(self)
            "toString" -> T::class.java.simpleName
            else -> answer(method.name, arguments?.toList().orEmpty())
        }
    } as T
