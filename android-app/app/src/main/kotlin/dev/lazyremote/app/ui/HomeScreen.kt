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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.lazyremote.app.R
import dev.lazyremote.app.UiState

/** The first screen: the known computers and the ways to reach a new one. */
@Composable
internal fun HomeScreen(
    ui: UiState,
    onConnect: (String) -> Unit,
    onForget: (String) -> Unit,
    onScan: () -> Unit,
    onTypeAddress: () -> Unit,
    onSettings: () -> Unit,
) {
    var menuFor by rememberSaveable { mutableStateOf<String?>(null) }
    var forgetTarget by rememberSaveable { mutableStateOf<String?>(null) }
    val empty = ui.knownHosts.isEmpty()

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
            ui.knownHosts.forEach { host ->
                val selected = host == ui.address
                ComputerRow(
                    host = host,
                    noAnswer = selected && ui.noAnswer,
                    menuOpen = menuFor == host,
                    onConnect = { onConnect(host) },
                    onMenu = { open -> menuFor = if (open) host else null },
                    onForget = { forgetTarget = host },
                )
                val message = ui.message
                if (selected && message != null) ErrorCard(message)
            }
        }
    }

    forgetTarget?.let { host ->
        ForgetDialog(
            address = host,
            onCancel = { forgetTarget = null },
            onConfirm = {
                forgetTarget = null
                onForget(host)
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

@Composable
private fun ComputerRow(
    host: String,
    noAnswer: Boolean,
    menuOpen: Boolean,
    onConnect: () -> Unit,
    onMenu: (Boolean) -> Unit,
    onForget: () -> Unit,
) {
    val connect = stringResource(R.string.home_connect)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClickLabel = connect, onClick = onConnect)
            .heightIn(min = 72.dp)
            .padding(start = 20.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(AppIcons.Computer, contentDescription = null, modifier = Modifier.size(24.dp))
        TextsAndAction(
            modifier = Modifier.weight(1f).padding(start = 16.dp, top = 8.dp, bottom = 8.dp),
            texts = {
                Column(Modifier.padding(end = 4.dp)) {
                    Text(shownAddress(host), style = MaterialTheme.typography.bodyLarge)
                    if (noAnswer) {
                        Text(
                            text = stringResource(R.string.home_no_answer),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.padding(top = 2.dp),
                        )
                    }
                }
            },
            action = {
                Button(onClick = onConnect, contentPadding = PaddingValues(horizontal = 18.dp)) { Text(connect) }
            },
        )
        Box {
            IconButton(onClick = { onMenu(true) }) {
                Icon(
                    imageVector = AppIcons.More,
                    contentDescription = stringResource(R.string.home_options, host),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            DropdownMenu(
                expanded = menuOpen,
                onDismissRequest = { onMenu(false) },
                offset = DpOffset((-4).dp, 0.dp),
                shape = RoundedCornerShape(12.dp),
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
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

/** The [action] goes beside the [texts], or under them when large letters would leave a word of theirs in pieces. */
@Composable
private fun TextsAndAction(modifier: Modifier, texts: @Composable () -> Unit, action: @Composable () -> Unit) {
    Layout(
        content = {
            Box { texts() }
            Box { action() }
        },
        modifier = modifier,
    ) { (texts, action), constraints ->
        val width = constraints.maxWidth
        val button = action.measure(Constraints(maxWidth = width))
        val left = width - button.width
        val isBeside = texts.minIntrinsicWidth(Constraints.Infinity) <= left
        val text = texts.measure(Constraints(maxWidth = if (isBeside) left else width))
        if (isBeside) {
            val height = maxOf(text.height, button.height)
            layout(width, height) {
                text.placeRelative(0, (height - text.height) / 2)
                button.placeRelative(left, (height - button.height) / 2)
            }
        } else {
            layout(width, text.height + button.height) {
                text.placeRelative(0, 0)
                button.placeRelative(0, text.height)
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
