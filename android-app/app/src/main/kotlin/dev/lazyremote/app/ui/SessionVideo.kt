package dev.lazyremote.app.ui

import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import dev.lazyremote.app.session.LiveSession
import dev.lazyremote.app.video.VideoDecoder
import dev.lazyremote.client.Rect
import dev.lazyremote.client.ScreenPoint
import dev.lazyremote.client.SessionView
import dev.lazyremote.client.StateNotice
import dev.lazyremote.client.TouchZone
import dev.lazyremote.client.VideoOutput
import dev.lazyremote.protocol.VideoFrame
import kotlin.math.roundToInt

/** Called for each frame, with the times in microseconds at which it was captured, decoded and shown. */
internal typealias OnTiming = (captureUs: Long, decodedUs: Long, displayedUs: Long) -> Unit

/** The image of the computer and its arrow, in a shade while something keeps the image from being current. */
@Composable
internal fun SessionVideo(session: LiveSession, view: SessionView, background: Color, onTiming: OnTiming) {
    val area = view.layout.video.area
    VideoSurface(session, onTiming)
    OverImage(area, session, view.covered, background)
    Box(Modifier.touchZone(session, TouchZone.VIDEO, area))
}

// ---------------------------------------------------------------- the image

/** A view whose surface keeps refusing the drawings never recovers, so another one takes its place. */
@Composable
private fun VideoSurface(session: LiveSession, onTiming: OnTiming) {
    var replaced by remember { mutableIntStateOf(0) }
    key(replaced) { VideoView(session, onTiming, onRefused = { replaced++ }) }
}

@Composable
private fun VideoView(session: LiveSession, onTiming: OnTiming, onRefused: () -> Unit) {
    val context = LocalContext.current
    val surfaceView = remember { SurfaceView(context) }
    val output = remember(surfaceView) {
        VideoOutput(
            VideoDecoder(surfaceView, onTiming),
            object : VideoOutput.Listener {
                override fun onKeyframeNeeded() = session.keyframeNeeded()

                override fun onShown(frame: VideoFrame) = session.frameShown(frame)

                override fun onFailed() = session.decodingFailed()

                override fun onRefused() {
                    surfaceView.post(onRefused)
                }
            },
        )
    }

    DisposableEffect(output) {
        val callback = object : SurfaceHolder.Callback {
            override fun surfaceCreated(holder: SurfaceHolder) = output.surfaceCreated()

            override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) =
                output.surfaceChanged(width, height)

            override fun surfaceDestroyed(holder: SurfaceHolder) = output.surfaceDestroyed()
        }
        surfaceView.holder.addCallback(callback)
        session.drawOn(output)
        onDispose {
            session.stopDrawing(output)
            surfaceView.holder.removeCallback(callback)
            output.release()
        }
    }

    // `MediaCodec` always fills the surface, so for its images the surface has their size. The others are drawn where
    // they go on one that covers the whole area, because changing the size of a surface is slow.
    val place by remember(session) {
        derivedStateOf { session.scene.geometry.run { if (resizable) area else image } }
    }
    AndroidView(factory = { surfaceView }, modifier = Modifier.at { place })
}

/** What is drawn over the image without taking its touches: the bars around it, the shade of a state and the arrow. */
@Composable
private fun OverImage(area: Rect, session: LiveSession, covered: StateNotice?, background: Color) {
    val shade = covered?.let { shadeOf(it) }
    val density = LocalDensity.current
    val arrow = remember(density) { arrowOf(density) }
    Canvas(Modifier.at(area).clipToBounds()) {
        translate(-area.x.roundToInt().toFloat(), -area.y.roundToInt().toFloat()) {
            // Read here, so that a movement of the cursor only draws again.
            val scene = session.scene
            val geometry = scene.geometry
            if (!geometry.isEmpty) drawBars(area, geometry.visible, background)
            if (shade != null) drawRect(shade, Offset(area.x, area.y), Size(area.w, area.h))
            scene.arrow?.let { drawArrow(it, arrow, scene.isDragging) }
        }
    }
}

/** The surface is black where there is no image. The rest of the screen is not. */
private fun DrawScope.drawBars(area: Rect, image: Rect, color: Color) {
    clipRect(image.x, image.y, image.right, image.bottom, ClipOp.Difference) {
        drawRect(color, Offset(area.x, area.y), Size(area.w, area.h))
    }
}

/** Without an image of this session there is nothing to dim, and a failure has no image to trust. */
@Composable
private fun shadeOf(covered: StateNotice): Color = when (covered) {
    StateNotice.RECONNECTING, StateNotice.PROTECTED -> Color.Black.copy(alpha = 0.79f)
    StateNotice.PAUSED, StateNotice.SWITCHING -> Color.Black.copy(alpha = 0.65f)
    StateNotice.CAPTURE_FAILED, StateNotice.FIRST_FRAME -> MaterialTheme.colorScheme.surfaceContainer
}

private fun DrawScope.drawArrow(tip: ScreenPoint, path: Path, isDragging: Boolean) {
    if (isDragging) drawCircle(Color.White, 14.dp.toPx(), Offset(tip.x, tip.y), style = Stroke(2.dp.toPx()))
    translate(tip.x, tip.y) {
        drawPath(path, Color.White, style = Stroke(4.dp.toPx()))
        drawPath(path, Color.Black)
    }
}

/** The arrow of Windows, from its tip. */
private fun arrowOf(density: Density): Path = with(density) {
    val corners = listOf(0f to 0f, 0f to 18f, 4.5f to 13.5f, 7.5f to 20f, 10.5f to 18.5f, 7.5f to 12f, 13f to 12f)
    Path().apply {
        corners.forEachIndexed { index, (x, y) ->
            if (index == 0) moveTo(x.dp.toPx(), y.dp.toPx()) else lineTo(x.dp.toPx(), y.dp.toPx())
        }
        close()
    }
}
