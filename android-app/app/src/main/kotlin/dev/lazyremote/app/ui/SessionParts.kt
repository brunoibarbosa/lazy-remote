package dev.lazyremote.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.layout
import androidx.compose.ui.node.GlobalPositionAwareModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import dev.lazyremote.app.session.LABEL_LINE_SP
import dev.lazyremote.app.session.LiveSession
import dev.lazyremote.client.Rect
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** The letters of the session's screen, by the weight of what they say. */
internal object SessionText {
    val Title = letters(size = 16, line = 24)
    val Body = letters(size = 14, line = 20)
    val Detail = letters(size = 13, line = 18)
    val Small = letters(size = 12, line = 16)

    private fun letters(size: Int, line: Int) = TextStyle(
        fontSize = size.sp,
        // It follows the letters when they get smaller to fit.
        lineHeight = (line.toFloat() / size).em,
        lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None),
    )
}

/** How much of a control shows while it has no effect. */
internal const val DISABLED_ALPHA = 0.4f

/** Cards, panels and lists. */
internal val CardShape = RoundedCornerShape(16.dp)

/** What floats over the video casts a soft shadow on it. */
internal val FLOATING = 8.dp

// ---------------------------------------------------------------- places

/** Puts something exactly at a [place] of the window. Its parent fills the window. */
internal fun Modifier.at(place: Rect): Modifier = at { place }

/** The same for a place that changes often: only the layout follows it. */
internal fun Modifier.at(place: () -> Rect): Modifier = layout { measurable, _ ->
    val area = place()
    val left = area.x.roundToInt()
    val top = area.y.roundToInt()
    val width = max(0, area.right.roundToInt() - left)
    val height = max(0, area.bottom.roundToInt() - top)
    val placeable = measurable.measure(Constraints.fixed(width, height))
    layout(placeable.width, placeable.height) { placeable.place(left, top) }
}

/**
 * Makes the content smaller, as a picture of itself, when it is taller than the room there is. Unlike something that
 * scrolls, it lets the touches through.
 */
internal fun Modifier.shrinkToFit(): Modifier = shrink { Constraints(maxWidth = it.maxWidth) }

/** The same for a single line that is longer than the room there is. */
internal fun Modifier.shrinkLineToFit(): Modifier = shrink { Constraints(maxHeight = it.maxHeight) }

/** The content takes the size that it needs, in the direction that [limits] leaves free, and then shrinks. */
private fun Modifier.shrink(limits: (Constraints) -> Constraints): Modifier = layout { measurable, constraints ->
    val whole = measurable.measure(limits(constraints))
    val inWidth = constraints.maxWidth / max(1f, whole.width.toFloat())
    val inHeight = constraints.maxHeight / max(1f, whole.height.toFloat())
    val scale = min(1f, min(inWidth, inHeight))
    layout((whole.width * scale).roundToInt(), (whole.height * scale).roundToInt()) {
        whole.placeWithLayer(0, 0) {
            scaleX = scale
            scaleY = scale
            transformOrigin = TransformOrigin(0f, 0f)
        }
    }
}

/** Something over the video that a mouse can click: there, the mouse is the phone's and not the computer's. */
internal fun Modifier.clickedByMouse(session: LiveSession): Modifier = this then ClickedByMouse(session)

private data class ClickedByMouse(val session: LiveSession) : ModifierNodeElement<ClickedByMouseNode>() {
    override fun create() = ClickedByMouseNode(session)

    override fun update(node: ClickedByMouseNode) {
        node.session = session
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "clickedByMouse"
    }
}

private class ClickedByMouseNode(var session: LiveSession) : Modifier.Node(), GlobalPositionAwareModifierNode {
    override fun onGloballyPositioned(coordinates: LayoutCoordinates) {
        val place = coordinates.boundsInRoot()
        session.controlPlaced(this, Rect(place.left, place.top, place.width, place.height))
    }

    override fun onDetach() = session.controlPlaced(this, null)
}

// ---------------------------------------------------------------- buttons

/**
 * A button of the session. It never takes the focus, so that a connected keyboard keeps writing on the computer. The
 * [content] knows whether a finger is on it, to get lighter.
 */
@Composable
internal fun SessionButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    /** What the screen reader says in place of the texts inside. */
    description: String? = null,
    content: @Composable BoxScope.(isDown: Boolean) -> Unit,
) {
    val interactions = remember { MutableInteractionSource() }
    val isDown by interactions.collectIsPressedAsState()
    Box(
        modifier = modifier
            .enabledLook(enabled)
            .focusProperties { canFocus = false }
            .clickable(interactions, indication = null, enabled = enabled, role = Role.Button, onClick = onClick)
            .describedAs(description),
        contentAlignment = Alignment.Center,
    ) { content(isDown) }
}

/** Dims what has no effect now. */
internal fun Modifier.enabledLook(enabled: Boolean): Modifier = if (enabled) this else alpha(DISABLED_ALPHA)

/** Goes after what makes a button of something: its texts give way to [description]. */
internal fun Modifier.describedAs(description: String?): Modifier =
    if (description == null) this else clearAndSetSemantics { contentDescription = description }

/** An icon of the bars grows a little with the letters beside it. */
@Composable
internal fun iconSize(usual: Dp): Dp = usual * LocalDensity.current.fontScale.coerceIn(1f, 1.25f)

/**
 * These letters, or smaller ones if one of the [texts] would need more than [width] pixels in a line. All the texts of
 * things that go side by side are given together, so that they get smaller together.
 */
@Composable
internal fun TextStyle.fitting(texts: List<String>, width: Float): TextStyle {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    return remember(this, texts, width, measurer, density) {
        val part = max(1f, width) / max(1f, texts.maxOf { measurer.widthOf(it, this) })
        if (part >= 1f) this else copy(fontSize = with(density) { (fontSize.toPx() * part).toSp() })
    }
}

/** The same for [texts] that can go in several lines, as long as no word is cut. */
@Composable
internal fun TextStyle.fittingWords(texts: List<String>, width: Float): TextStyle =
    fitting(texts.flatMap { it.split(' ') }, width)

private fun TextMeasurer.widthOf(text: String, style: TextStyle): Float =
    measure(text, style, softWrap = false).size.width.toFloat()

/** The letters of the [names] of a row of buttons, each one [width] pixels wide. */
@Composable
internal fun nameLetters(names: List<String>, width: Float): TextStyle =
    SessionText.Small.fittingWords(names, width - with(LocalDensity.current) { 4.dp.toPx() })

/** The name under an icon, in up to two lines and [width] pixels, with the [letters] of its row. */
@Composable
internal fun ButtonName(text: String, width: Float, letters: TextStyle, color: Color, modifier: Modifier = Modifier) {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val (room, isShort) = remember(text, width, letters, measurer, density) {
        // A name that would touch the ones beside it goes in two lines, although it fits.
        val room = max(text.split(' ').maxOf { measurer.widthOf(it, letters) }, width - with(density) { 12.dp.toPx() })
        min(width, ceil(room)) to (measurer.widthOf(text, letters) <= room)
    }
    Text(
        text = text,
        color = color,
        style = letters.copy(
            lineHeight = ((if (isShort) ONE_LINE_SP else LABEL_LINE_SP) / SessionText.Small.fontSize.value).em,
            lineBreak = LineBreak.Heading,
        ),
        textAlign = TextAlign.Center,
        overflow = TextOverflow.Ellipsis,
        maxLines = 2,
        modifier = modifier
            .width(with(density) { room.toDp() })
            // Each line takes a whole number of pixels, so two of them may need one more than the row has. A text loses
            // the line that doesn't fit, even if it is by one pixel.
            .wrapContentHeight(Alignment.Top, unbounded = true),
    )
}

private const val ONE_LINE_SP = 18f

// ---------------------------------------------------------------- messages

/**
 * A short message over the video, as wide as what it says. The screen reader says it when it appears. Fingers on it
 * touch what is underneath.
 */
@Composable
internal fun Message(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(24.dp),
    maxWidth: Dp = 480.dp,
    padding: PaddingValues = PaddingValues(horizontal = 20.dp, vertical = 14.dp),
    content: @Composable RowScope.() -> Unit,
) {
    Row(
        modifier = modifier
            .widthIn(max = maxWidth)
            .shadow(FLOATING, shape)
            .background(MaterialTheme.colorScheme.surfaceContainer, shape)
            .heightIn(min = 48.dp)
            .padding(padding)
            .announced(),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

/** The screen reader says it by itself, in one go, as soon as it appears. */
internal fun Modifier.announced(): Modifier =
    semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }

/** A text as wide as its longest line. By itself, a text in more than one line takes all the room there is. */
@Composable
internal fun HuggingText(
    text: String,
    modifier: Modifier = Modifier,
    style: TextStyle = SessionText.Body,
    color: Color = Color.Unspecified,
) {
    val result = remember { TextResult() }
    Text(
        text = text,
        style = style.copy(lineBreak = LineBreak.Heading),
        color = color,
        onTextLayout = { result.value = it },
        modifier = modifier.layout { measurable, constraints ->
            val placeable = measurable.measure(constraints)
            val lines = result.value
            val left = lines?.edge { getLineLeft(it) }?.minOrNull()?.let(::floor)?.toInt() ?: 0
            val right = lines?.edge { getLineRight(it) }?.maxOrNull()?.let(::ceil)?.toInt() ?: placeable.width
            layout(max(constraints.minWidth, right - left), placeable.height) { placeable.place(-left, 0) }
        },
    )
}

/** What the text gives while it is measured, for whoever measures it to read right away. */
private class TextResult(var value: TextLayoutResult? = null)

private fun TextLayoutResult.edge(of: TextLayoutResult.(line: Int) -> Float): List<Float> = List(lineCount) { of(it) }
