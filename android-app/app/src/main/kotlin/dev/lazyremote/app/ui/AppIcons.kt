package dev.lazyremote.app.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp
import kotlin.math.cos
import kotlin.math.sin

/** The thin line icons of the designs, drawn on a 24 by 24 grid and tinted where they are used. */
internal object AppIcons {
    val Settings by lazy {
        icon("settings") {
            line { gear() }
            fill { circle(12f, 12f, 2.25f) }
        }
    }

    val Computer by lazy {
        icon("computer") {
            line { box(3.5f, 4f, 20.5f, 16.75f, 1.2f) }
            line(width = 1.6f) {
                moveTo(12f, 16.75f)
                verticalLineTo(19.25f)
            }
            line {
                moveTo(9.25f, 19.5f)
                horizontalLineTo(14.75f)
            }
        }
    }

    val QrCode by lazy {
        icon("qr_code") {
            line {
                moveTo(3f, 6f)
                verticalLineTo(3f)
                horizontalLineTo(6f)
                moveTo(18f, 3f)
                horizontalLineTo(21f)
                verticalLineTo(6f)
                moveTo(21f, 18f)
                verticalLineTo(21f)
                horizontalLineTo(18f)
                moveTo(6f, 21f)
                horizontalLineTo(3f)
                verticalLineTo(18f)
            }
            line {
                box(6f, 6f, 10.3f, 10.3f, 0.3f)
                box(13.7f, 6f, 18f, 10.3f, 0.3f)
                box(6f, 13.7f, 10.3f, 18f, 0.3f)
            }
            fill {
                for ((column, row) in listOf(0 to 0, 2 to 0, 1 to 1, 0 to 2, 2 to 2)) {
                    val left = 13.5f + column * 1.5f
                    val top = 13.5f + row * 1.5f
                    box(left, top, left + 1.5f, top + 1.5f, 0f)
                }
            }
        }
    }

    val More by lazy {
        icon("more") {
            fill {
                circle(12f, 6.6f, 0.95f)
                circle(12f, 12f, 0.95f)
                circle(12f, 17.4f, 0.95f)
            }
        }
    }

    val Info by lazy {
        icon("info") {
            line { circle(12f, 12f, 11f) }
            fill { circle(12f, 8.4f, 0.9f) }
            line {
                moveTo(12f, 11f)
                verticalLineTo(17f)
            }
        }
    }

    val Error by lazy {
        icon("error") {
            line { circle(12f, 12f, 11f) }
            line {
                moveTo(12f, 7f)
                verticalLineTo(13.2f)
            }
            fill { circle(12f, 16.6f, 0.9f) }
        }
    }

    val Warning by lazy {
        icon("warning") {
            line(width = 0.9f) {
                moveTo(12f, 2.75f)
                lineTo(23f, 21.25f)
                horizontalLineTo(1f)
                close()
                moveTo(12f, 10f)
                verticalLineTo(16.3f)
            }
            fill { circle(12f, 18.3f, 0.9f) }
        }
    }

    val Delete by lazy {
        icon("delete") {
            line {
                moveTo(5.4f, 5.35f)
                horizontalLineTo(18.6f)
                moveTo(9f, 5.35f)
                verticalLineTo(4.3f)
                horizontalLineTo(15f)
                verticalLineTo(5.35f)
                moveTo(6.1f, 5.35f)
                verticalLineTo(18.7f)
                quadTo(6.1f, 19.7f, 7.1f, 19.7f)
                horizontalLineTo(16.9f)
                quadTo(17.9f, 19.7f, 17.9f, 18.7f)
                verticalLineTo(5.35f)
                moveTo(10.4f, 8f)
                verticalLineTo(16.8f)
                moveTo(13.6f, 8f)
                verticalLineTo(16.8f)
            }
        }
    }

    val Back by lazy {
        icon("back", autoMirror = true) {
            line {
                moveTo(18.5f, 12f)
                horizontalLineTo(5.65f)
                moveTo(12.1f, 5.75f)
                lineTo(5.65f, 12f)
                lineTo(12.1f, 18.25f)
            }
        }
    }

    val Next by lazy {
        icon("next", autoMirror = true) {
            line {
                moveTo(9.5f, 7f)
                lineTo(14.5f, 12f)
                lineTo(9.5f, 17f)
            }
        }
    }

    /** One of a group of options. */
    val Option by lazy { icon("option") { line { circle(12f, 12f, 8.35f) } } }

    /** The option of the group that is chosen. */
    val ChosenOption by lazy {
        icon("chosen_option") {
            line { circle(12f, 12f, 8.35f) }
            fill { circle(12f, 12f, 3.65f) }
        }
    }

    val NoCamera by lazy {
        icon("no_camera") {
            line {
                moveTo(8.2f, 3.9f)
                lineTo(9.3f, 2.7f)
                horizontalLineTo(15f)
                lineTo(17.2f, 5.4f)
                horizontalLineTo(20.7f)
                quadTo(22.2f, 5.4f, 22.2f, 6.9f)
                verticalLineTo(18.9f)
                moveTo(5.2f, 5.4f)
                horizontalLineTo(3.3f)
                quadTo(1.8f, 5.4f, 1.8f, 6.9f)
                verticalLineTo(18.9f)
                quadTo(1.8f, 20.4f, 3.3f, 20.4f)
                horizontalLineTo(19f)
                circle(12f, 12.9f, 4f)
                moveTo(1f, 1.2f)
                lineTo(23f, 23.2f)
            }
        }
    }
}

private const val LINE_WIDTH = 0.7f

internal fun icon(name: String, autoMirror: Boolean = false, draw: ImageVector.Builder.() -> Unit): ImageVector =
    ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f, autoMirror = autoMirror).apply(draw).build()

internal fun ImageVector.Builder.line(width: Float = LINE_WIDTH, shape: PathBuilder.() -> Unit) {
    path(
        stroke = SolidColor(Color.Black),
        strokeLineWidth = width,
        strokeLineCap = StrokeCap.Round,
        strokeLineJoin = StrokeJoin.Round,
        pathBuilder = shape,
    )
}

internal fun ImageVector.Builder.fill(shape: PathBuilder.() -> Unit) {
    path(fill = SolidColor(Color.Black), pathBuilder = shape)
}

internal fun PathBuilder.circle(x: Float, y: Float, radius: Float) {
    moveTo(x - radius, y)
    arcTo(radius, radius, 0f, isMoreThanHalf = true, isPositiveArc = true, x + radius, y)
    arcTo(radius, radius, 0f, isMoreThanHalf = true, isPositiveArc = true, x - radius, y)
    close()
}

internal fun PathBuilder.box(left: Float, top: Float, right: Float, bottom: Float, corner: Float) {
    moveTo(left + corner, top)
    horizontalLineTo(right - corner)
    quadTo(right, top, right, top + corner)
    verticalLineTo(bottom - corner)
    quadTo(right, bottom, right - corner, bottom)
    horizontalLineTo(left + corner)
    quadTo(left, bottom, left, bottom - corner)
    verticalLineTo(top + corner)
    quadTo(left, top, left + corner, top)
    close()
}

/** Six teeth around the center, the first one pointing up. */
private fun PathBuilder.gear() {
    // Degrees from the middle of a tooth and distance from the center, one tooth and the valley after it.
    val outline = listOf(-15f to 6.4f, -10f to 8.8f, 10f to 8.8f, 15f to 6.4f, 30f to 5.9f)
    for (tooth in 0 until 6) {
        outline.forEachIndexed { index, (offset, radius) ->
            val angle = Math.toRadians(-90.0 + tooth * 60 + offset)
            val x = 12f + radius * cos(angle).toFloat()
            val y = 12f + radius * sin(angle).toFloat()
            if (tooth == 0 && index == 0) moveTo(x, y) else lineTo(x, y)
        }
    }
    close()
}
