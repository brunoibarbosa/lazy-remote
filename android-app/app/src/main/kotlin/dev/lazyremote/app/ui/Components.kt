package dev.lazyremote.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.BasicAlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.lazyremote.app.R

/** A screen outside the session: what stays at the top, what scrolls and the actions at the bottom. */
@Composable
internal fun ScreenLayout(
    topBar: @Composable () -> Unit = {},
    bottom: @Composable ColumnScope.() -> Unit = {},
    verticalArrangement: Arrangement.Vertical = Arrangement.Top,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(Modifier.fillMaxSize()) {
        topBar()
        Column(
            modifier = Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
            verticalArrangement = verticalArrangement,
            horizontalAlignment = Alignment.CenterHorizontally,
            content = content,
        )
        Column(
            modifier = Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            content = bottom,
        )
    }
}

/** An `IP:port` that stands alone. Without room for it in a line, the port goes whole to the next one. */
internal fun shownAddress(address: String): String =
    if (':' in address) address.substringBeforeLast(':') + ":\u200B" + address.substringAfterLast(':') else address

/** The back arrow and the title. [inset] is the space around the arrow. */
@Composable
internal fun BackTopBar(title: String, onBack: () -> Unit, inset: Dp = 8.dp) {
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = inset),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onBack) {
            Icon(AppIcons.Back, contentDescription = stringResource(R.string.screen_back))
        }
        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.padding(start = inset).semantics { heading() },
        )
    }
}

/** The main action of a screen, as wide as the space it has. */
@Composable
internal fun PrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: ImageVector? = null,
    minHeight: Dp = 52.dp,
) {
    val colors = MaterialTheme.colorScheme
    Button(
        onClick = onClick,
        enabled = enabled,
        colors = ButtonDefaults.buttonColors(
            disabledContainerColor = colors.primary.copy(alpha = 0.4f),
            disabledContentColor = colors.onPrimary.copy(alpha = 0.4f).compositeOver(colors.background),
        ),
        modifier = modifier.fillMaxWidth().heightIn(min = minHeight),
    ) { ButtonLabel(text, icon) }
}

/** A wide action of less weight than the main one. */
@Composable
internal fun TonalButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    containerColor: Color = MaterialTheme.colorScheme.surfaceContainerHigh,
) {
    Button(
        onClick = onClick,
        colors = ButtonDefaults.buttonColors(
            containerColor = containerColor,
            contentColor = MaterialTheme.colorScheme.onSurface,
        ),
        modifier = modifier.fillMaxWidth().heightIn(min = 52.dp),
    ) { ButtonLabel(text, icon) }
}

/** An action shown as text only. */
@Composable
internal fun PlainButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.onSurface,
) {
    TextButton(
        onClick = onClick,
        colors = ButtonDefaults.textButtonColors(contentColor = color),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
        modifier = modifier.heightIn(min = 48.dp),
    ) { Text(text, textAlign = TextAlign.Center) }
}

@Composable
private fun ButtonLabel(text: String, icon: ImageVector?) {
    if (icon != null) Icon(icon, contentDescription = null, modifier = Modifier.padding(end = 12.dp).size(20.dp))
    Text(text, textAlign = TextAlign.Center)
}

/** A short notice or error with its icon, so it does not depend on color alone. */
@Composable
internal fun Notice(
    text: String,
    error: Boolean,
    modifier: Modifier = Modifier,
    textColor: Color? = null,
    alignment: Alignment.Vertical = Alignment.CenterVertically,
) {
    val color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
    Row(modifier.fillMaxWidth(), verticalAlignment = alignment) {
        Icon(
            imageVector = if (error) AppIcons.Error else AppIcons.Info,
            contentDescription = null,
            tint = color,
            modifier = Modifier.padding(2.dp).size(16.dp),
        )
        Text(
            text = text,
            color = textColor ?: color,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(start = 12.dp),
        )
    }
}

/** The name of a group of items. */
@Composable
internal fun SectionTitle(text: String, top: Dp, bottom: Dp = 0.dp) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 20.dp, top = top, end = 20.dp, bottom = bottom)
            .semantics { heading() },
    )
}

/** An error that stands on its own, as why the last attempt to reach a computer did not work. */
@Composable
internal fun ErrorCard(message: String, modifier: Modifier = Modifier, verticalPadding: Dp = 16.dp) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        contentColor = MaterialTheme.colorScheme.onSurface,
        modifier = modifier.fillMaxWidth().padding(horizontal = 20.dp),
    ) {
        Notice(
            text = message,
            error = true,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = verticalPadding),
            textColor = MaterialTheme.colorScheme.onSurface,
            alignment = Alignment.Top,
        )
    }
}

/** How wide a dialog of the designs is. */
internal val DIALOG_WIDTH = 312.dp

/** Puts a [DialogCard] in a window of its own. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AppDialog(onDismiss: () -> Unit, card: @Composable () -> Unit) {
    BasicAlertDialog(onDismissRequest = onDismiss, modifier = Modifier.widthIn(max = DIALOG_WIDTH), content = card)
}

/**
 * What there is to see of a dialog. With the phone lying down or large letters, the [content] scrolls and the [actions]
 * stay in sight under it.
 */
@Composable
internal fun DialogCard(
    actions: @Composable ColumnScope.() -> Unit,
    bottom: Dp = 24.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.padding(start = 24.dp, top = 24.dp, end = 24.dp, bottom = bottom)) {
            Column(
                modifier = Modifier.weight(1f, fill = false).fillMaxWidth().verticalScroll(rememberScrollState()),
                content = content,
            )
            actions()
        }
    }
}

/** The card of a dialog that asks before something that can't be taken back. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun QuestionCard(title: String, text: String, action: String, onCancel: () -> Unit, onConfirm: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    DialogCard(
        actions = {
            // Large letters put each one in its own line.
            FlowRow(
                modifier = Modifier.fillMaxWidth().padding(top = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            ) {
                PlainButton(stringResource(R.string.session_cancel), onCancel)
                Button(
                    onClick = onConfirm,
                    colors = ButtonDefaults.buttonColors(containerColor = colors.error, contentColor = colors.onError),
                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp),
                    modifier = Modifier.heightIn(min = 48.dp),
                ) { Text(action, textAlign = TextAlign.Center) }
            }
        },
    ) {
        DialogTitle(title)
        DialogText(text)
    }
}

@Composable
internal fun DialogTitle(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleLarge.copy(fontSize = 20.sp),
        modifier = Modifier.semantics { heading() },
    )
}

@Composable
internal fun DialogText(text: String, top: Dp = 12.dp) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = top),
    )
}
