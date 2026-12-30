package dev.lazyremote.app.session

import android.annotation.SuppressLint
import android.app.Activity
import android.content.res.Configuration
import android.util.TypedValue
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.PointerIcon
import android.view.ViewTreeObserver
import android.widget.FrameLayout
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsAnimationCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsCompat.Type
import dev.lazyremote.client.Edges
import dev.lazyremote.client.Rect
import dev.lazyremote.client.SessionWindow

/**
 * Holds the whole interface of the app, for what Compose doesn't give: the keys before the phone's keyboard gets them,
 * the pointer of the mouse, and the window with everything that Android puts over it.
 */
@SuppressLint("ViewConstructor")
class RootView(
    private val activity: Activity,
    private val hardware: HardwareInput,
    private val hidesPointer: (x: Float, y: Float) -> Boolean,
    private val onWindow: (SessionWindow) -> Unit,
) : FrameLayout(activity) {
    private var insets: WindowInsetsCompat? = null

    /**
     * Whether the keys are for the session. Android only shows them to this view while it, or something inside it, has
     * the focus, so it takes the focus whenever nothing else wants it.
     */
    var takesKeys = false
        set(value) {
            if (value == field) return
            field = value
            if (value) isFocusableInTouchMode = true else isFocusable = false
            keepFocus()
        }

    private val onFocusChange = ViewTreeObserver.OnGlobalFocusChangeListener { _, now ->
        if (now == null) post(::keepFocus)
    }

    init {
        // The focus here says nothing to the user, nor to a screen reader.
        defaultFocusHighlightEnabled = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        ViewCompat.setOnApplyWindowInsetsListener(this) { _, value ->
            insets = value
            tellWindow()
            value
        }
        ViewCompat.setWindowInsetsAnimationCallback(this, NoInsetsAnimation)
    }

    private val place = IntArray(2)

    /**
     * Gives [event] to [action] with the coordinates of this view. The window has others when Android draws a title bar
     * on it.
     */
    fun <T> here(event: MotionEvent, action: (MotionEvent) -> T): T {
        getLocationInWindow(place)
        val x = place[0].toFloat()
        val y = place[1].toFloat()
        event.offsetLocation(-x, -y)
        return action(event).also { event.offsetLocation(x, y) }
    }

    /** Android asks again which pointer it should show. */
    fun refreshPointer() {
        pointerIcon = null
    }

    override fun dispatchKeyEventPreIme(event: KeyEvent): Boolean =
        hardware.onKeyFirst(event) || super.dispatchKeyEventPreIme(event)

    /** The mouse that moved last over the app. */
    private var mouse: Int? = null

    override fun onResolvePointerIcon(event: MotionEvent, pointerIndex: Int): PointerIcon? {
        val isMouse = event.isFromSource(InputDevice.SOURCE_MOUSE)
        if (isMouse) mouse = event.deviceId
        val counts = isMouse || (isMadeByAndroid(event) && mouse?.let(InputDevice::getDevice) != null)
        return if (counts && hidesPointer(event.getX(pointerIndex), event.getY(pointerIndex))) {
            PointerIcon.getSystemIcon(context, PointerIcon.TYPE_NULL)
        } else {
            super.onResolvePointerIcon(event, pointerIndex)
        }
    }

    /**
     * Android 10 to 14 also asks for the pointer with events of its own, which don't say what kind of device they are
     * from: after [refreshPointer], if the last device used was a mouse, and, from Android 13 on, when a mouse is
     * connected.
     *
     * When it is connected, the pointer has to show until the mouse moves. If it is hidden from the start, Android 13
     * and the first versions of 14 lose everything that the mouse does while the phone is lying down, until a window
     * opens or closes.
     */
    private fun isMadeByAndroid(event: MotionEvent): Boolean =
        event.source == InputDevice.SOURCE_CLASS_POINTER || event.source == InputDevice.SOURCE_UNKNOWN

    // ---------------------------------------------------------------- focus

    private fun keepFocus() {
        if (takesKeys && findFocus() == null) requestFocus()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        viewTreeObserver.addOnGlobalFocusChangeListener(onFocusChange)
    }

    override fun onDetachedFromWindow() {
        viewTreeObserver.removeOnGlobalFocusChangeListener(onFocusChange)
        super.onDetachedFromWindow()
    }

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        if (hasWindowFocus) keepFocus()
    }

    // ---------------------------------------------------------------- the window

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        tellWindow()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // Sharing the screen with another app may change nothing else.
        tellWindow()
    }

    private fun tellWindow() {
        val insets = insets ?: return
        if (width == 0 || height == 0) return
        val bars = insets.getInsets(Type.systemBars())
        val cutout = insets.displayCutout
        val holes = cutout?.boundingRects.orEmpty()
        onWindow(
            SessionWindow(
                width.toFloat(),
                height.toFloat(),
                bars = edges(bars.left, bars.top, bars.right, bars.bottom),
                cutouts = holes.map {
                    Rect(it.left.toFloat(), it.top.toFloat(), it.width().toFloat(), it.height().toFloat())
                },
                cutoutEdges = cutout
                    ?.run { edges(safeInsetLeft, safeInsetTop, safeInsetRight, safeInsetBottom) }
                    ?: Edges(),
                keyboard = insets.getInsets(Type.ime()).bottom.toFloat(),
                isShared = activity.isInMultiWindowMode,
                labelLine = TypedValue.applyDimension(
                    TypedValue.COMPLEX_UNIT_SP,
                    LABEL_LINE_SP,
                    resources.displayMetrics,
                ),
                density = resources.displayMetrics.density,
            ),
        )
    }

    private fun edges(left: Int, top: Int, right: Int, bottom: Int) =
        Edges(left.toFloat(), top.toFloat(), right.toFloat(), bottom.toFloat())
}

/**
 * Keeps the movement of Android's bars and keyboard from the interface, which gets only the places where they stop.
 * Compose takes no new place between the start and the end of a movement, and Android may not tell the end of one that
 * it gives up before the first step: the interface would keep clear of a keyboard that is no longer there.
 */
private object NoInsetsAnimation : WindowInsetsAnimationCompat.Callback(DISPATCH_MODE_STOP) {
    override fun onProgress(
        insets: WindowInsetsCompat,
        runningAnimations: List<WindowInsetsAnimationCompat>,
    ): WindowInsetsCompat = insets
}

/** The height of a line of text under an icon, for letters of the usual size. */
const val LABEL_LINE_SP = 14f
