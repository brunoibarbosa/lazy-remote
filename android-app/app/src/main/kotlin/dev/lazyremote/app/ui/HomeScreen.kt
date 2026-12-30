package dev.lazyremote.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.lazyremote.app.R
import dev.lazyremote.client.ComputerId
import dev.lazyremote.client.ComputerRow
import dev.lazyremote.client.LastSeen
import dev.lazyremote.client.RowStatus

/** What is said under a computer of the list after an attempt that failed. */
internal data class RowFailure(val computer: ComputerId, val text: String)

/** The first screen: the known computers and the ways to reach a new one. */
@Composable
internal fun HomeScreen(
    rows: List<ComputerRow>,
    failure: RowFailure?,
    onConnect: (ComputerId) -> Unit,
    onForget: (ComputerId) -> Unit,
    onScan: () -> Unit,
    onTypeAddress: () -> Unit,
    onSettings: () -> Unit,
) {
    // The menu and the question belong to a computer, not to a place of the list, which changes under them. They keep
    // its identity as text, which Android can save.
    var menuFor by rememberSaveable { mutableStateOf<String?>(null) }
    var forgetTarget by rememberSaveable { mutableStateOf<String?>(null) }
    // What was open for a computer that left the list doesn't come back with it.
    LaunchedEffect(rows) {
        if (rows.none { it.id.hex == menuFor }) menuFor = null
        if (rows.none { it.id.hex == forgetTarget }) forgetTarget = null
    }
    val empty = rows.isEmpty()

    ScreenLayout(
        topBar = { HomeTopBar(onSettings) },
        verticalArrangement = if (empty) Arrangement.Center else Arrangement.Top,
        bottom = {
            // With no computer yet, reading its code is the way in.
            if (empty) {
                PrimaryButton(stringResource(R.string.connect_scan_qr), onScan, icon = AppIcons.QrCode)
            } else {
                TonalButton(stringResource(R.string.connect_scan_qr_other), onScan, icon = AppIcons.QrCode)
            }
            PlainButton(stringResource(R.string.qr_type_address), onTypeAddress, Modifier.padding(top = 4.dp))
        },
    ) {
        if (empty) {
            EmptyList()
        } else {
            SectionTitle(stringResource(R.string.connect_known_title), top = 12.dp)
            rows.forEach { row ->
                key(row.id) {
                    ComputerLine(
                        row = row,
                        menuOpen = menuFor == row.id.hex,
                        onConnect = { onConnect(row.id) },
                        onMenu = { open -> menuFor = if (open) row.id.hex else null },
                        onForget = { forgetTarget = row.id.hex },
                    )
                    // The screen reader says it when it appears. The line itself never talks on its own.
                    failure?.takeIf { it.computer == row.id }?.let { ErrorCard(it.text, Modifier.announced()) }
                }
            }
        }
    }

    rows.firstOrNull { it.id.hex == forgetTarget }?.let { row ->
        ForgetDialog(
            name = row.name,
            onCancel = { forgetTarget = null },
            onConfirm = {
                forgetTarget = null
                onForget(row.id)
            },
        )
    }
}

@Composable
private fun HomeTopBar(onSettings: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(start = 20.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(R.string.app_name),
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.weight(1f).semantics { heading() },
        )
        IconButton(onClick = onSettings) {
            Icon(AppIcons.Settings, contentDescription = stringResource(R.string.open_settings))
        }
    }
}

/** A computer of the list. A tap anywhere on the line connects, also when it has no button. */
@Composable
private fun ComputerLine(
    row: ComputerRow,
    menuOpen: Boolean,
    onConnect: () -> Unit,
    onMenu: (Boolean) -> Unit,
    onForget: () -> Unit,
) {
    val connect = stringResource(R.string.home_connect)
    val colors = MaterialTheme.colorScheme
    val isOutOfReach = row.status == RowStatus.OUT_OF_REACH
    // The line is dimmed by a color of its own, not by being see-through, so it stays easy to read.
    val ink = if (isOutOfReach) colors.onSurfaceVariant else colors.onSurface
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClickLabel = connect, onClick = onConnect)
            .heightIn(min = 72.dp)
            .padding(start = 20.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(AppIcons.Computer, contentDescription = null, tint = ink, modifier = Modifier.size(24.dp))
        TextsAndAction(
            hasAction = !isOutOfReach,
            modifier = Modifier.weight(1f).padding(start = 16.dp, top = 8.dp, bottom = 8.dp),
            name = {
                Text(
                    text = shownAddress(row.name),
                    style = MaterialTheme.typography.bodyLarge,
                    color = ink,
                    modifier = Modifier.padding(end = TEXT_END),
                )
            },
            situation = { Situation(row.status, row.lastSeen) },
            action = {
                Button(onClick = onConnect, contentPadding = PaddingValues(horizontal = 18.dp)) { Text(connect) }
            },
        )
        Box {
            IconButton(onClick = { onMenu(true) }) {
                Icon(
                    imageVector = AppIcons.More,
                    contentDescription = stringResource(R.string.home_options, row.name),
                    tint = colors.onSurfaceVariant,
                )
            }
            DropdownMenu(
                expanded = menuOpen,
                onDismissRequest = { onMenu(false) },
                offset = DpOffset((-4).dp, 0.dp),
                shape = RoundedCornerShape(12.dp),
                containerColor = colors.surfaceContainerHigh,
                modifier = Modifier.width(220.dp),
            ) {
                DropdownMenuItem(
                    text = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(AppIcons.Delete, contentDescription = null, Modifier.padding(end = 12.dp).size(20.dp))
                            Text(stringResource(R.string.connect_forget))
                        }
                    },
                    onClick = {
                        onMenu(false)
                        onForget()
                    },
                    contentPadding = PaddingValues(horizontal = 16.dp),
                )
            }
        }
    }
}

private val TEXT_END = 4.dp

/** How a computer is, in words, so that it doesn't depend on color alone. */
@Composable
private fun Situation(status: RowStatus, lastSeen: LastSeen?) {
    val colors = MaterialTheme.colorScheme
    val (text, color) = when (status) {
        RowStatus.SEARCHING -> stringResource(R.string.home_searching) to colors.onSurfaceVariant
        RowStatus.AVAILABLE -> stringResource(R.string.home_available) to colors.primary
        RowStatus.NO_ANSWER -> stringResource(R.string.home_no_answer) to colors.error
        RowStatus.OUT_OF_REACH -> outOfReachText(lastSeen) to colors.onSurfaceVariant
    }
    Text(
        text = text,
        style = MaterialTheme.typography.bodyMedium,
        color = color,
        modifier = Modifier.padding(top = 2.dp, end = TEXT_END),
    )
}

@Composable
private fun outOfReachText(lastSeen: LastSeen?): String = when (lastSeen) {
    null -> stringResource(R.string.home_out_of_reach)
    is LastSeen.Today -> stringResource(R.string.home_seen_today, lastSeen.hour, lastSeen.minute)
    LastSeen.Yesterday -> stringResource(R.string.home_seen_yesterday)
    is LastSeen.Date -> stringResource(R.string.home_seen_date, lastSeen.day, lastSeen.month)
    is LastSeen.FullDate -> stringResource(R.string.home_seen_full_date, lastSeen.day, lastSeen.month, lastSeen.year)
}

/**
 * The [name] and the [situation] under it, with the [action] beside them, or under them when large letters would leave
 * a word of theirs in pieces. Without [hasAction], the action isn't seen or touched but keeps its place, so that the
 * line is as high as with it, and the situation, then the longest, takes the whole width.
 */
@Composable
private fun TextsAndAction(
    hasAction: Boolean,
    modifier: Modifier,
    name: @Composable () -> Unit,
    situation: @Composable () -> Unit,
    action: @Composable () -> Unit,
) {
    // The words of the situations that come with the action: the line is arranged the same in all of them.
    val measurer = rememberTextMeasurer()
    val style = MaterialTheme.typography.bodyMedium
    val longestWord = listOf(R.string.home_available, R.string.home_searching, R.string.home_no_answer)
        .flatMap { stringResource(it).split(' ') }
        .maxOf { measurer.measure(it, style).size.width }
    Layout(
        content = {
            Box { name() }
            Box { situation() }
            Box(if (hasAction) Modifier else Modifier.clearAndSetSemantics {}) { action() }
        },
        modifier = modifier,
    ) { (name, situation, action), constraints ->
        val width = constraints.maxWidth
        val button = action.measure(Constraints(maxWidth = width))
        val left = width - button.width
        val word = longestWord + TEXT_END.roundToPx()
        val isBeside = maxOf(name.minIntrinsicWidth(Constraints.Infinity), word) <= left
        val first = name.measure(Constraints(maxWidth = if (isBeside) left else width))
        val second = situation.measure(Constraints(maxWidth = if (isBeside && hasAction) left else width))
        val texts = first.height + second.height
        val height = if (isBeside) maxOf(texts, button.height) else texts + button.height
        layout(width, height) {
            val top = if (isBeside) (height - texts) / 2 else 0
            first.placeRelative(0, top)
            second.placeRelative(0, top + first.height)
            if (hasAction) {
                if (isBeside) {
                    button.placeRelative(left, (height - button.height) / 2)
                } else {
                    button.placeRelative(0, texts)
                }
            }
        }
    }
}

@Composable
private fun EmptyList() {
    Column(
        modifier = Modifier.padding(horizontal = 40.dp, vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(
            imageVector = AppIcons.Computer,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(48.dp),
        )
        Text(
            text = stringResource(R.string.connect_known_empty),
            style = MaterialTheme.typography.titleMedium.copy(fontSize = 18.sp),
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 8.dp),
        )
        Text(
            text = stringResource(R.string.home_empty_body),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 8.dp),
        )
    }
}
