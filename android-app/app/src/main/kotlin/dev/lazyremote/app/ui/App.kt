package dev.lazyremote.app.ui

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import dev.lazyremote.app.R
import dev.lazyremote.app.SessionViewModel
import dev.lazyremote.app.qr.QrScannerScreen
import dev.lazyremote.client.AppSettings
import dev.lazyremote.client.ComputerRow
import dev.lazyremote.client.ConnectFlow
import dev.lazyremote.client.ConnectView
import dev.lazyremote.client.FailureCause
import dev.lazyremote.client.HomePage
import dev.lazyremote.client.PinLine
import dev.lazyremote.client.PinProblem
import dev.lazyremote.client.ReturnText
import dev.lazyremote.client.Warning
import dev.lazyremote.client.WarningAction
import dev.lazyremote.client.isDark

@Composable
fun LazyRemoteApp(vm: SessionViewModel) {
    val settings by vm.settings.collectAsState()
    val flow = vm.flow
    if (flow == null) {
        // For the moment it takes to read what the phone keeps, only the background.
        SystemBars(dark = settings.theme.isDark(isSystemInDarkTheme()))
        Page {}
    } else {
        Screens(vm, flow, settings)
    }
}

/** Draws what [flow] says and tells it what the user does: which screen, which text and which name are its to say. */
@Composable
private fun Screens(vm: SessionViewModel, flow: ConnectFlow, settings: AppSettings) {
    val view by flow.view.collectAsState()
    val rows by flow.rows.collectAsState()
    val session by vm.session.collectAsState()
    val current = view

    val alwaysDark = current is ConnectView.InSession || (current as? ConnectView.Home)?.page == HomePage.SCANNER
    SystemBars(dark = settings.theme.isDark(isSystemInDarkTheme(), alwaysDark))

    // Only the first screen with nothing over it leaves Back to Android, which then closes the app. What the flow does
    // not take is the session's, which asks before ending (SPEC-006, AC-11).
    val isHome = current is ConnectView.Home && current.page == HomePage.HOME && current.warning == null
    BackHandler(enabled = !isHome) { if (!flow.back()) session?.back() }

    when (current) {
        is ConnectView.Home -> FirstScreen(vm, flow, current, rows, settings)
        is ConnectView.Pin -> Page {
            PinScreen(
                computer = current.computer,
                line = current.line?.let(::textOf),
                pin = current.digits,
                message = current.problem?.let { stringResource(textOf(it)) },
                lockoutSeconds = current.lockoutSeconds,
                onPinChange = flow::typePin,
                onPair = flow::confirmPin,
                onBack = { flow.back() },
            )
        }
        is ConnectView.Connecting -> Page { ConnectingScreen(current.computer, onCancel = flow::cancel) }
        is ConnectView.InSession -> SessionTheme {
            // Between the end of a session and the next screen there is only the background.
            session?.let {
                key(it) {
                    SessionScreen(
                        session = it,
                        // Without an attempt, the notice says that the phone waits for the network (SPEC-009, AC-27).
                        attempt = current.reconnecting?.takeUnless { way -> way.isWaitingForNetwork }
                            ?.let { way -> Attempt(way.attempt.coerceAtLeast(1), way.total) },
                        endText = current.endText,
                        onEnd = flow::endSession,
                        onTiming = vm::onFrameTiming,
                    )
                }
            }
        }
        is ConnectView.Ended -> Page {
            EndedScreen(
                reason = current.reason,
                computer = current.computer,
                // Only a lost connection says how to come back, and it always brings the text.
                lostText = current.returnText ?: ReturnText.NEW_PIN,
                onPrimary = flow::connectAgain,
            )
        }
    }
}

/** The pages of the first screen, with the warning of a different computer over them. */
@Composable
private fun FirstScreen(
    vm: SessionViewModel,
    flow: ConnectFlow,
    home: ConnectView.Home,
    rows: List<ComputerRow>,
    settings: AppSettings,
) {
    when (home.page) {
        HomePage.HOME -> Page {
            HomeScreen(
                rows = rows,
                // Under the row of its computer; without one, the field of the address says it.
                failure = home.failure?.let { failure ->
                    failure.computer?.let { RowFailure(it, stringResource(textOf(failure.cause))) }
                },
                onConnect = flow::connectTo,
                onForget = flow::forget,
                onScan = { flow.open(HomePage.SCANNER) },
                onTypeAddress = { flow.open(HomePage.ADDRESS) },
                onSettings = { flow.open(HomePage.SETTINGS) },
            )
        }
        HomePage.ADDRESS -> Page {
            AddressScreen(
                address = home.address,
                message = home.failure?.takeIf { it.computer == null }?.let { stringResource(textOf(it.cause)) },
                onAddressChange = flow::typeAddress,
                onContinue = flow::confirmAddress,
                onBack = { flow.back() },
            )
        }
        HomePage.SCANNER -> SessionTheme {
            QrScannerScreen(onCode = flow::qrScanned, onTypeAddress = { flow.open(HomePage.ADDRESS) })
        }
        HomePage.SETTINGS -> Page {
            SettingsScreen(
                settings = settings,
                onChange = vm::changeSettings,
                onLicenses = { flow.open(HomePage.LICENSES) },
                onBack = { flow.back() },
            )
        }
        HomePage.LICENSES -> Page { LicensesScreen(onBack = { flow.back() }) }
    }
    home.warning?.let { DifferentComputer(flow, it) }
}

@Composable
private fun DifferentComputer(flow: ConnectFlow, warning: Warning) {
    val forgets = warning.action == WarningAction.FORGET_AND_PAIR
    DifferentComputerDialog(
        address = warning.address,
        expected = warning.computerName,
        forgets = forgets,
        onCancel = flow::dismissWarning,
        onPair = if (forgets) flow::forgetAndPair else flow::pairAnyway,
    )
}

@StringRes
private fun textOf(line: PinLine): Int = when (line) {
    PinLine.FIRST_CONNECTION_TO_ADDRESS -> R.string.pin_first_connection
    PinLine.FIRST_CONNECTION_TO_COMPUTER -> R.string.pin_first_connection_computer
    PinLine.NEW_PIN_ASKED -> R.string.pin_required
}

@StringRes
private fun textOf(problem: PinProblem): Int = when (problem) {
    PinProblem.WRONG_PIN -> R.string.pin_invalid
    PinProblem.EXPIRED_PIN -> R.string.pin_expired
    PinProblem.LOCKED_OUT -> R.string.pin_locked_out_generic
}

@StringRes
private fun textOf(cause: FailureCause): Int = when (cause) {
    FailureCause.BAD_ADDRESS -> R.string.connect_invalid_address
    FailureCause.NO_ANSWER -> R.string.connect_failed
    FailureCause.SESSION_BUSY -> R.string.session_busy
}

/** The background of a screen, with its content kept clear of the system bars and the keyboard. */
@Composable
private fun Page(content: @Composable () -> Unit) {
    Surface(Modifier.fillMaxSize()) {
        Box(Modifier.safeDrawingPadding()) { content() }
    }
}
