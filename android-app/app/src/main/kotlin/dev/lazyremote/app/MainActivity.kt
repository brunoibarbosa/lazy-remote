package dev.lazyremote.app

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.KeyEvent
import android.view.MotionEvent
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.ComposeView
import dev.lazyremote.app.session.HardwareInput
import dev.lazyremote.app.session.LiveSession
import dev.lazyremote.app.session.RootView
import dev.lazyremote.app.ui.LazyRemoteApp
import dev.lazyremote.app.ui.LazyRemoteTheme
import dev.lazyremote.app.ui.NightMode

class MainActivity : ComponentActivity() {
    private val vm: SessionViewModel by viewModels()
    private val hardware = HardwareInput { vm.session.value }
    private lateinit var root: RootView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The app draws behind the system bars. Each screen picks the icons that show over it and keeps clear of them.
        val style = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
        enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
        // The developer option for measuring the video: `am start ... --ez instrumented true`.
        vm.setInstrumented(intent?.getBooleanExtra(SessionViewModel.EXTRA_INSTRUMENTED, false) == true)

        root = RootView(
            this,
            hardware,
            hidesPointer = { x, y -> vm.session.value?.hidesPointer(x, y) == true },
            onWindow = vm::onWindow,
        )
        root.addView(ComposeView(this).apply { setContent { AppContent() } })
        setContentView(root)
    }

    @Composable
    private fun AppContent() {
        val session by vm.session.collectAsState()
        FollowSession(session)
        val settings by vm.settings.collectAsState()
        NightMode(settings.theme)
        LazyRemoteTheme(settings.theme) {
            LazyRemoteApp(vm)
        }
    }

    /** What depends on the session outside Compose. */
    @Composable
    private fun FollowSession(session: LiveSession?) {
        LaunchedEffect(session) {
            root.takesKeys = session != null
            root.refreshPointer()
            // The mouse can stand still while what is under it changes.
            if (session != null) snapshotFlow { session.view }.collect { root.refreshPointer() }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // `am start` on a task that exists gives the extra here, not in `onCreate`.
        vm.setInstrumented(intent.getBooleanExtra(SessionViewModel.EXTRA_INSTRUMENTED, false))
    }

    override fun onStart() {
        super.onStart()
        vm.onAppForeground()
    }

    override fun onStop() {
        // Android stops the activity to make it again too, and then nobody left the app.
        if (!isChangingConfigurations) vm.onAppBackground()
        super.onStop()
    }

    override fun onDestroy() {
        // The session outlives an activity that Android makes again.
        if (isFinishing) vm.onAppClosing()
        super.onDestroy()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        vm.onFocus(hasFocus)
    }

    // ---------------------------------------------------------------- keyboards and mice connected to the phone

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean =
        root.here(ev, hardware::onTouch) || super.dispatchTouchEvent(ev)

    override fun dispatchGenericMotionEvent(ev: MotionEvent): Boolean =
        root.here(ev, hardware::onMotion) || super.dispatchGenericMotionEvent(ev)

    // What is restricted is an interface of AndroidX that has the same function. For an activity it is public.
    @SuppressLint("RestrictedApi")
    override fun dispatchKeyEvent(event: KeyEvent): Boolean = hardware.onKey(event) || super.dispatchKeyEvent(event)
}
