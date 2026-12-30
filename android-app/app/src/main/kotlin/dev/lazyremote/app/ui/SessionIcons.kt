package dev.lazyremote.app.ui

import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder

/** The icons of the session's screen, on the same grid and with the same line as [AppIcons]. */
internal object SessionIcons {
    val Keyboard by lazy { icon("keyboard") { keyboard(top = 6.25f) } }

    val HideKeyboard by lazy {
        icon("hide_keyboard") {
            keyboard(top = 4.5f)
            fill {
                moveTo(9.25f, 18.75f)
                horizontalLineTo(14.75f)
                lineTo(12f, 21.75f)
                close()
            }
        }
    }

    val Mouse by lazy {
        icon("mouse") {
            line {
                moveTo(6.5f, 9f)
                arcTo(5.5f, 5.5f, 0f, isMoreThanHalf = false, isPositiveArc = true, 17.5f, 9f)
                verticalLineTo(15f)
                arcTo(5.5f, 5.5f, 0f, isMoreThanHalf = false, isPositiveArc = true, 6.5f, 15f)
                close()
                moveTo(6.5f, 9.4f)
                horizontalLineTo(17.5f)
                moveTo(12f, 3.5f)
                verticalLineTo(9.4f)
            }
        }
    }

    val Shortcuts by lazy {
        icon("shortcuts") {
            line {
                moveTo(13.8f, 3.9f)
                lineTo(7.2f, 13.1f)
                horizontalLineTo(11.5f)
                lineTo(10.2f, 20.1f)
                lineTo(17.2f, 11f)
                horizontalLineTo(12.6f)
                close()
            }
        }
    }

    val Trackpad by lazy {
        icon("trackpad") {
            line {
                // The pad, open where the hand is.
                moveTo(6.8f, 17.2f)
                horizontalLineTo(4.8f)
                quadTo(3.5f, 17.2f, 3.5f, 15.9f)
                verticalLineTo(5.6f)
                quadTo(3.5f, 4.3f, 4.8f, 4.3f)
                horizontalLineTo(17.9f)
                quadTo(19.2f, 4.3f, 19.2f, 5.6f)
                verticalLineTo(8.7f)
                // The hand.
                moveTo(12.6f, 8.2f)
                verticalLineTo(16f)
                lineTo(9f, 15.3f)
                lineTo(12.9f, 19.4f)
                quadTo(13.5f, 20.1f, 14.5f, 20.1f)
                horizontalLineTo(17.9f)
                quadTo(20.8f, 20.1f, 20.8f, 17.2f)
                verticalLineTo(14f)
                moveTo(15.35f, 10f)
                verticalLineTo(14.1f)
                moveTo(18.05f, 11.5f)
                verticalLineTo(14.1f)
            }
        }
    }

    val DirectTouch by lazy {
        icon("direct_touch") {
            line {
                // The mark of the touch, around the tip of the finger.
                moveTo(5.55f, 8.5f)
                arcTo(3.7f, 3.7f, 0f, isMoreThanHalf = true, isPositiveArc = true, 11.75f, 8.5f)
                // The hand.
                moveTo(8.65f, 6.6f)
                verticalLineTo(15f)
                lineTo(4.1f, 12.9f)
                lineTo(8.6f, 19.2f)
                quadTo(9.4f, 20.2f, 10.7f, 20.2f)
                horizontalLineTo(15.4f)
                quadTo(18.3f, 20.2f, 18.3f, 17.3f)
                verticalLineTo(14.2f)
                quadTo(18.3f, 11.75f, 15.85f, 11.75f)
                horizontalLineTo(12f)
            }
        }
    }

    val PhoneLying by lazy {
        icon("phone_lying") {
            line { box(2.4f, 6.3f, 21.6f, 17.7f, 1.2f) }
            fill {
                circle(5.6f, 12f, 0.75f)
                moveTo(7f, 6.3f)
                quadTo(7f, 5.1f, 8.2f, 5.1f)
                horizontalLineTo(9.2f)
                quadTo(10.4f, 5.1f, 10.4f, 6.3f)
                close()
            }
        }
    }

    val PhoneStanding by lazy {
        icon("phone_standing") {
            line { box(6.3f, 2.4f, 17.7f, 21.6f, 1.2f) }
            fill {
                circle(12f, 5.6f, 0.75f)
                moveTo(17.7f, 7f)
                quadTo(18.9f, 7f, 18.9f, 8.2f)
                verticalLineTo(9.2f)
                quadTo(18.9f, 10.4f, 17.7f, 10.4f)
                close()
            }
        }
    }

    /** The four corners of the screen: only the video is left. */
    val Immersive by lazy {
        icon("immersive") {
            line {
                moveTo(8.4f, 4.6f)
                horizontalLineTo(4.6f)
                verticalLineTo(8.4f)
                moveTo(15.6f, 4.6f)
                horizontalLineTo(19.4f)
                verticalLineTo(8.4f)
                moveTo(19.4f, 15.6f)
                verticalLineTo(19.4f)
                horizontalLineTo(15.6f)
                moveTo(8.4f, 19.4f)
                horizontalLineTo(4.6f)
                verticalLineTo(15.6f)
            }
        }
    }

    val End by lazy {
        icon("end") {
            line {
                moveTo(11.8f, 4.6f)
                horizontalLineTo(5.6f)
                quadTo(4.4f, 4.6f, 4.4f, 5.8f)
                verticalLineTo(18.2f)
                quadTo(4.4f, 19.4f, 5.6f, 19.4f)
                horizontalLineTo(11.8f)
                moveTo(9.3f, 12f)
                horizontalLineTo(19.3f)
                moveTo(16.4f, 9.1f)
                lineTo(19.3f, 12f)
                lineTo(16.4f, 14.9f)
            }
        }
    }

    val ChevronDown by lazy {
        icon("chevron_down") {
            line {
                moveTo(7.9f, 10f)
                lineTo(12f, 14.2f)
                lineTo(16.1f, 10f)
            }
        }
    }

    val ChevronUp by lazy {
        icon("chevron_up") {
            line {
                moveTo(7.9f, 14f)
                lineTo(12f, 9.8f)
                lineTo(16.1f, 14f)
            }
        }
    }

    val Close by lazy {
        icon("close") {
            line {
                moveTo(6.1f, 6.1f)
                lineTo(17.9f, 17.9f)
                moveTo(17.9f, 6.1f)
                lineTo(6.1f, 17.9f)
            }
        }
    }

    val Check by lazy {
        icon("check") {
            line {
                moveTo(5.2f, 12.4f)
                lineTo(9.4f, 16.6f)
                lineTo(18.75f, 7.25f)
            }
        }
    }

    val Pause by lazy {
        icon("pause") {
            line {
                box(6.65f, 6.65f, 10.05f, 17.35f, 0f)
                box(13.95f, 6.65f, 17.35f, 17.35f, 0f)
            }
        }
    }

    val Play by lazy {
        icon("play") {
            line {
                moveTo(8.7f, 7.6f)
                verticalLineTo(16.4f)
                lineTo(15.5f, 12f)
                close()
            }
        }
    }

    val Reconnect by lazy {
        icon("reconnect") {
            line {
                moveTo(9f, 4.1f)
                arcTo(8.45f, 8.45f, 0f, isMoreThanHalf = false, isPositiveArc = false, 8.8f, 19.8f)
                moveTo(3.8f, 19.8f)
                horizontalLineTo(8.8f)
                verticalLineTo(14.9f)
                moveTo(15f, 19.9f)
                arcTo(8.45f, 8.45f, 0f, isMoreThanHalf = false, isPositiveArc = false, 15.2f, 4.2f)
                moveTo(20.2f, 4.2f)
                horizontalLineTo(15.2f)
                verticalLineTo(9.1f)
            }
        }
    }

    val Protected by lazy {
        icon("protected") {
            line {
                moveTo(12f, 1f)
                lineTo(20.8f, 4.4f)
                verticalLineTo(11.2f)
                quadTo(20.8f, 19.4f, 12f, 23f)
                quadTo(3.2f, 19.4f, 3.2f, 11.2f)
                verticalLineTo(4.4f)
                close()
            }
            line(width = 1f) {
                moveTo(10f, 11.2f)
                verticalLineTo(9.8f)
                arcTo(2f, 2f, 0f, isMoreThanHalf = false, isPositiveArc = true, 14f, 9.8f)
                verticalLineTo(11.2f)
            }
            fill { box(8.5f, 11.2f, 15.5f, 17.2f, 0.7f) }
        }
    }

    val Locked by lazy {
        icon("locked") {
            line(width = 0.85f) {
                box(5.4f, 9.6f, 18.6f, 20.6f, 1.2f)
                moveTo(8.7f, 9.6f)
                verticalLineTo(7.2f)
                arcTo(3.3f, 3.3f, 0f, isMoreThanHalf = false, isPositiveArc = true, 15.3f, 7.2f)
                verticalLineTo(9.6f)
            }
            fill { circle(12f, 15.1f, 1.3f) }
        }
    }

    val SlowConnection by lazy {
        icon("slow_connection") {
            line {
                moveTo(18.2f, 11.6f)
                lineTo(20.2f, 9.5f)
                quadTo(12f, 3.4f, 3.8f, 9.5f)
                lineTo(12f, 17.7f)
                lineTo(13.7f, 16f)
                moveTo(15.6f, 13.5f)
                lineTo(19.5f, 17.4f)
                moveTo(19.5f, 13.5f)
                lineTo(15.6f, 17.4f)
            }
        }
    }

    /** The bars of the connection, from none that reaches the computer to all of them. */
    val SignalGood by lazy { signal("signal_good", bars = 3) }
    val SignalSlow by lazy { signal("signal_slow", bars = 1) }

    val SignalNone by lazy {
        icon("signal_none") {
            line {
                moveTo(5.5f, 5.5f)
                lineTo(18.5f, 18.5f)
            }
            line(width = BAR_WIDTH) {
                moveTo(6.2f, 15.6f)
                verticalLineTo(18.6f)
            }
        }
    }
}

private const val BAR_WIDTH = 1.3f

private fun signal(name: String, bars: Int): ImageVector = icon(name) {
    line(width = BAR_WIDTH) {
        listOf(6.2f to 15.6f, 12f to 10.5f, 17.8f to 5.4f).take(bars).forEach { (x, top) ->
            moveTo(x, top)
            verticalLineTo(18.6f)
        }
    }
}

/** A keyboard of 17 by 11 with its two rows of keys and the space bar. */
private fun ImageVector.Builder.keyboard(top: Float) {
    line(width = 0.9f) { box(3.6f, top + 0.45f, 20.4f, top + 11.05f, 1.2f) }
    fill {
        for (row in 0..1) for (column in 0..4) key(6f + column * 3f, top + 2.7f + row * 3f, width = 1.3f)
        key(12f, top + 8.7f, width = 7.5f)
    }
}

private fun PathBuilder.key(x: Float, y: Float, width: Float) =
    box(x - width / 2f, y - 0.65f, x + width / 2f, y + 0.65f, 0.35f)
