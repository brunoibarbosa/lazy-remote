package dev.lazyremote.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import dev.lazyremote.app.ui.LazyRemoteApp

class MainActivity : ComponentActivity() {
    private val vm: SessionViewModel by viewModels()

    override fun onStart() {
        super.onStart()
        vm.onAppForeground()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // `am start` em uma task existente entrega o extra por aqui, não por onCreate.
        vm.setInstrumented(intent.getBooleanExtra(SessionViewModel.EXTRA_INSTRUMENTED, false))
    }

    override fun onDestroy() {
        // Girar o aparelho recria a activity, mas a sessão continua no ViewModel.
        if (isFinishing) vm.onAppClosing()
        super.onDestroy()
    }

    override fun onStop() {
        // Girar o aparelho não é ir para segundo plano.
        if (!isChangingConfigurations) vm.onAppBackground()
        super.onStop()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Opção de desenvolvedor do modo instrumentado (SPEC-003), via adb:
        // `am start ... --ez instrumented true`.
        vm.setInstrumented(intent?.getBooleanExtra(SessionViewModel.EXTRA_INSTRUMENTED, false) == true)
        setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    LazyRemoteApp(vm)
                }
            }
        }
    }
}
