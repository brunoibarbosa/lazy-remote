package dev.lazyremote.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import dev.lazyremote.app.R
import dev.lazyremote.client.AppSettings
import dev.lazyremote.client.CursorSpeed
import dev.lazyremote.client.ThemeChoice
import kotlin.math.roundToInt

@Composable
internal fun SettingsScreen(
    settings: AppSettings,
    onChange: ((AppSettings) -> AppSettings) -> Unit,
    onLicenses: () -> Unit,
    onBack: () -> Unit,
) {
    var choosingTheme by rememberSaveable { mutableStateOf(false) }

    ScreenLayout(topBar = { BackTopBar(stringResource(R.string.settings_title), onBack, inset = 4.dp) }) {
        SectionTitle(stringResource(R.string.settings_keyboard_group), top = 16.dp, bottom = 8.dp)
        SwitchRow(
            title = stringResource(R.string.settings_auto_immersive),
            description = stringResource(R.string.settings_auto_immersive_body),
            checked = settings.autoImmersive,
            onCheckedChange = { checked -> onChange { it.copy(autoImmersive = checked) } },
        )

        SectionTitle(stringResource(R.string.settings_touch_group), top = 24.dp, bottom = 8.dp)
        CursorSpeedRow(settings.cursorSpeed) { speed -> onChange { it.copy(cursorSpeed = speed) } }

        SectionTitle(stringResource(R.string.settings_appearance_group), top = 24.dp, bottom = 8.dp)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(role = Role.Button) { choosingTheme = true }
                .heightIn(min = 48.dp)
                .padding(horizontal = 20.dp),
        ) {
            Text(stringResource(R.string.settings_theme), style = MaterialTheme.typography.bodyLarge)
            Description(stringResource(themeName(settings.theme)))
        }

        SectionTitle(stringResource(R.string.settings_about_group), top = 24.dp)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(role = Role.Button, onClick = onLicenses)
                .heightIn(min = 56.dp)
                .padding(horizontal = 20.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.settings_licenses),
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.weight(1f),
            )
            Icon(AppIcons.Next, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        VersionRow()
    }

    if (choosingTheme) {
        ThemeDialog(
            current = settings.theme,
            onChoose = { theme ->
                choosingTheme = false
                onChange { it.copy(theme = theme) }
            },
            onDismiss = { choosingTheme = false },
        )
    }
}

@Composable
private fun SwitchRow(title: String, description: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .toggleable(value = checked, role = Role.Switch, onValueChange = onCheckedChange)
            .padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Description(description)
        }
        // The row is the control; the switch only shows its state.
        Switch(checked = checked, onCheckedChange = null, modifier = Modifier.padding(start = 16.dp))
    }
}

@Composable
private fun Description(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 2.dp),
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CursorSpeedRow(speed: CursorSpeed, onChange: (CursorSpeed) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val title = stringResource(R.string.settings_cursor_speed)
    val name = stringResource(speedName(speed))
    Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 4.dp)) {
        // The slider carries the name and the position for screen readers.
        Row(Modifier.fillMaxWidth().clearAndSetSemantics {}, verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
            Text(name, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
        }
        Slider(
            value = speed.ordinal.toFloat(),
            onValueChange = { position ->
                val chosen = CursorSpeed.entries[position.roundToInt()]
                if (chosen != speed) onChange(chosen)
            },
            valueRange = 0f..CursorSpeed.entries.lastIndex.toFloat(),
            steps = CursorSpeed.entries.size - 2,
            thumb = { Box(Modifier.size(20.dp).background(colors.primary, CircleShape)) },
            track = { slider ->
                val range = slider.valueRange
                val fraction = (slider.value - range.start) / (range.endInclusive - range.start)
                Canvas(Modifier.fillMaxWidth().height(4.dp)) {
                    // The track ends where the thumb's edge reaches, half a thumb beyond the track's own space.
                    // The round ends of the line add half of its width.
                    val reach = 10.dp.toPx() - size.height / 2
                    val start = Offset(-reach, center.y)
                    val end = Offset(size.width + reach, center.y)
                    val at = Offset(size.width * fraction, center.y)
                    drawLine(colors.outlineVariant, start, end, strokeWidth = size.height, cap = StrokeCap.Round)
                    drawLine(colors.primary, start, at, strokeWidth = size.height, cap = StrokeCap.Round)
                }
            },
            modifier = Modifier
                .padding(top = 4.dp)
                .semantics {
                    contentDescription = title
                    stateDescription = name
                },
        )
    }
}

@Composable
private fun VersionRow() {
    val context = LocalContext.current
    val version = remember { context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty() }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .semantics(mergeDescendants = true) {}
            .padding(start = 20.dp, top = 8.dp, end = 20.dp, bottom = 24.dp),
    ) {
        Text(stringResource(R.string.settings_version), style = MaterialTheme.typography.bodyLarge)
        Description(version)
    }
}

@Composable
private fun ThemeDialog(current: ThemeChoice, onChoose: (ThemeChoice) -> Unit, onDismiss: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    AppDialog(onDismiss = onDismiss) {
        DialogCard(
            actions = {
                PlainButton(
                    text = stringResource(R.string.session_cancel),
                    onClick = onDismiss,
                    modifier = Modifier.align(Alignment.End).padding(top = 8.dp).offset(x = 16.dp),
                )
            },
            bottom = 16.dp,
        ) {
            DialogTitle(stringResource(R.string.settings_theme))
            Column(Modifier.padding(top = 8.dp).selectableGroup()) {
                ThemeChoice.entries.forEach { choice ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .selectable(selected = choice == current, role = Role.RadioButton) { onChoose(choice) }
                            .heightIn(min = 52.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = if (choice == current) AppIcons.ChosenOption else AppIcons.Option,
                            contentDescription = null,
                            tint = if (choice == current) colors.primary else colors.onSurfaceVariant,
                            modifier = Modifier.size(24.dp),
                        )
                        Text(
                            text = stringResource(themeName(choice)),
                            style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier.padding(start = 16.dp),
                        )
                    }
                }
            }
            DialogText(stringResource(R.string.settings_theme_note), top = 8.dp)
        }
    }
}

private fun themeName(choice: ThemeChoice): Int = when (choice) {
    ThemeChoice.SYSTEM -> R.string.settings_theme_system
    ThemeChoice.LIGHT -> R.string.settings_theme_light
    ThemeChoice.DARK -> R.string.settings_theme_dark
}

private fun speedName(speed: CursorSpeed): Int = when (speed) {
    CursorSpeed.SLOWEST -> R.string.settings_speed_slowest
    CursorSpeed.SLOW -> R.string.settings_speed_slow
    CursorSpeed.NORMAL -> R.string.settings_speed_normal
    CursorSpeed.FAST -> R.string.settings_speed_fast
    CursorSpeed.FASTEST -> R.string.settings_speed_fastest
}
