package dev.lazyremote.app.qr

import androidx.camera.core.Camera
import androidx.camera.core.CameraState
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.SurfaceOrientedMeteringPointFactory
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.lifecycle.Observer
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlin.math.roundToInt

/** The part of the width and of the height of the image where the light is measured: about where the code goes. */
private const val MIDDLE = 0.25f

/** How much darker than the camera would choose, in stops. */
private const val EXPOSURE = -1f

/**
 * Keeps the light of the [camera] right for a code on a bright screen, as measured in RES-009. By itself the camera
 * looks at the whole image, often much darker than the screen, and the white of the code grows over the black of a
 * small one.
 *
 * CameraX gives up both choices when the app leaves the screen, so they are made each time the camera opens.
 */
@Composable
internal fun MeasuresLightWhereTheCodeGoes(camera: Camera) {
    val owner = LocalLifecycleOwner.current
    DisposableEffect(camera, owner) {
        val states = camera.cameraInfo.cameraState
        val observer = Observer<CameraState> { state ->
            if (state.type == CameraState.Type.OPEN) camera.measureLightInTheMiddle()
        }
        states.observe(owner, observer)
        onDispose { states.removeObserver(observer) }
    }
}

/** A camera that can't do one of the two keeps the way it has: the code is still read, from closer. */
internal fun Camera.measureLightInTheMiddle() {
    val middle = SurfaceOrientedMeteringPointFactory(1f, 1f).createPoint(0.5f, 0.5f, MIDDLE)
    cameraControl.startFocusAndMetering(
        FocusMeteringAction.Builder(middle, FocusMeteringAction.FLAG_AE).disableAutoCancel().build(),
    )
    val exposure = cameraInfo.exposureState
    if (!exposure.isExposureCompensationSupported) return
    val index = (EXPOSURE / exposure.exposureCompensationStep.toFloat()).roundToInt()
    val range = exposure.exposureCompensationRange
    cameraControl.setExposureCompensationIndex(index.coerceIn(range.lower, range.upper))
}
