package dev.lazyremote.app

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

    override fun onStop() {
        // Girar o aparelho não é ir para segundo plano.
        if (!isChangingConfigurations) vm.onAppBackground()
        super.onStop()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    LazyRemoteApp(vm)
                }
            }
        }
    }
}
