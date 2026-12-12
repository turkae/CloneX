package com.clonex.app

import android.graphics.Color
import android.os.Bundle
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.fragment.app.FragmentActivity
import com.clonex.app.theme.C
import com.clonex.app.theme.CloneXTheme
import com.clonex.app.ui.CloneXApp
import com.clonex.app.ui.PrimaryButton
import com.clonex.app.util.LockAuth

class MainActivity : FragmentActivity() {
    private val vm: MainViewModel by viewModels()
    private var unlocked by mutableStateOf(false)
    private var authenticating = false

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        // Durum çubuğu simgeleri açık (beyaz) kalsın.
        WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightStatusBars = false
        unlocked = !vm.prefs.lockApp
        setContent {
            CloneXTheme {
                if (unlocked) CloneXApp(vm) else LockScreen()
            }
        }
    }

    @androidx.compose.runtime.Composable
    private fun LockScreen() {
        Column(
            Modifier.fillMaxSize().background(C.Bg).statusBarsPadding().padding(32.dp),
            Arrangement.Center, Alignment.CenterHorizontally,
        ) {
            Text("CloneX kilitli", color = C.Text, style = androidx.compose.material3.MaterialTheme.typography.headlineSmall)
            Text("Devam etmek için kimliğinizi doğrulayın", color = C.Muted, modifier = Modifier.padding(vertical = 12.dp))
            PrimaryButton("Kilidi Aç") { askUnlock() }
        }
    }

    private fun askUnlock() {
        if (authenticating) return
        authenticating = true
        LockAuth.authenticate(this, vm.prefs, "CloneX", { authenticating = false; unlocked = true }, { authenticating = false })
    }

    override fun onStart() {
        super.onStart()
        if (!unlocked) askUnlock()
    }

    /** Arka plana alinip geri gelindiginde kasa tekrar kilitlenir. */
    override fun onStop() {
        super.onStop()
        if (vm.prefs.lockApp && !isChangingConfigurations) unlocked = false
    }
}
