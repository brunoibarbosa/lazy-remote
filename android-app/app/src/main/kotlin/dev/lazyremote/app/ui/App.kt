package dev.lazyremote.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import dev.lazyremote.app.Screen
import dev.lazyremote.app.SessionViewModel
import dev.lazyremote.app.qr.QrScannerScreen
import dev.lazyremote.client.BackAction
import dev.lazyremote.client.HomePage
import dev.lazyremote.client.backAction
import dev.lazyremote.client.isDark
import dev.lazyremote.client.pageBehind

@Composable
fun LazyRemoteApp(vm: SessionViewModel) {
    val ui by vm.ui.collectAsState()
    val settings by vm.settings.collectAsState()
    val session by vm.session.collectAsState()
    // The pages around the first screen, which the session state does not know about.
    var page by rememberSaveable { mutableStateOf(HomePage.HOME) }
    val onFirstScreen = ui.screen == Screen.CONNECT

    val alwaysDark = ui.screen == Screen.SESSION || (onFirstScreen && page == HomePage.SCANNER)
    SystemBars(dark = settings.theme.isDark(isSystemInDarkTheme(), alwaysDark))

    val back = backAction(ui.state)
    val behind = if (onFirstScreen) pageBehind(page) else null
    BackHandler(enabled = back != null || behind != null) {
        when (back) {
            BackAction.EDIT_ADDRESS -> vm.backToConnectFromPin()
            BackAction.CANCEL_CONNECTING -> vm.cancelConnecting()
            BackAction.CONFIRM_END -> session?.back()
            BackAction.LEAVE_ENDED -> {
                page = HomePage.HOME
                vm.leaveEnded()
            }
            null -> behind?.let { page = it }
        }
    }

    when (ui.screen) {
        Screen.CONNECT -> when (page) {
            HomePage.HOME -> Page {
                HomeScreen(
                    ui = ui,
                    onConnect = vm::connectTo,
                    onForget = vm::forgetHost,
                    onScan = { page = HomePage.SCANNER },
                    onTypeAddress = { page = HomePage.ADDRESS },
                    onSettings = { page = HomePage.SETTINGS },
                )
            }
            HomePage.ADDRESS -> Page {
                AddressScreen(ui, vm::onAddressChange, vm::connect, onBack = { page = HomePage.HOME })
            }
            HomePage.SCANNER -> SessionTheme {
                QrScannerScreen(
                    onCode = { content ->
                        val accepted = vm.onQrResult(content)
                        if (accepted) {
                            page = HomePage.ADDRESS
                            vm.connect()
                        }
                        accepted
                    },
                    onTypeAddress = { page = HomePage.ADDRESS },
                )
            }
            HomePage.SETTINGS -> Page {
                SettingsScreen(
                    settings = settings,
                    onChange = vm::changeSettings,
                    onLicenses = { page = HomePage.LICENSES },
                    onBack = { page = HomePage.HOME },
                )
            }
            HomePage.LICENSES -> Page { LicensesScreen(onBack = { page = HomePage.SETTINGS }) }
        }
        Screen.PIN -> Page { PinScreen(ui, vm::onPinChange, vm::pair, onBack = vm::backToConnectFromPin) }
        Screen.CONNECTING -> Page { ConnectingScreen(ui.connectingAddress, onCancel = vm::cancelConnecting) }
        Screen.SESSION -> SessionTheme {
            // Between the end of a session and the next screen there is only the background.
            session?.let {
                key(it) {
                    SessionScreen(
                        session = it,
                        attempt = Attempt(ui.reconnectAttempt.coerceAtLeast(1), ui.reconnectTotal.coerceAtLeast(1)),
                        canReturnWithoutPin = ui.canReturnWithoutPin,
                        onEnd = vm::endSession,
                        onTiming = vm::onFrameTiming,
                    )
                }
            }
        }
        Screen.ENDED -> Page {
            EndedScreen(
                ui = ui,
                onPrimary = {
                    // Where the new connection comes back to when it fails, and where the others land.
                    val incompatible = ui.endedReason?.incompatible == true
                    page = if (incompatible || ui.canReturnWithoutPin) HomePage.HOME else HomePage.ADDRESS
                    vm.connectAgain()
                },
            )
        }
    }
    if (ui.hostChanged) {
        HostChangedDialog(
            address = ui.address,
            onCancel = vm::dismissHostChanged,
            onForget = vm::forgetAndPair,
        )
    }
}

/** The background of a screen, with its content kept clear of the system bars and the keyboard. */
@Composable
private fun Page(content: @Composable () -> Unit) {
    Surface(Modifier.fillMaxSize()) {
        Box(Modifier.safeDrawingPadding()) { content() }
    }
}
