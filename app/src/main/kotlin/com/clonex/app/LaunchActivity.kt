package com.clonex.app

import android.os.Bundle
import android.widget.Toast
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import com.clonex.app.data.CloneRepository
import com.clonex.app.data.VaultPrefs
import com.clonex.app.util.LockAuth
import com.clonex.engine.VirtualCore
import kotlinx.coroutines.launch

/** Ana ekran kisayolu girisi: kilitliyse dogrular, klonu baslatir. Kasayi acmaz. */
class LaunchActivity : FragmentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pkg = intent.getStringExtra(EXTRA_PKG)
        val slot = intent.getIntExtra(EXTRA_SLOT, -1)
        if (pkg == null || slot < 0) { finish(); return }
        lifecycleScope.launch {
            val e = CloneRepository(applicationContext).find(pkg, slot)
            if (e == null) { Toast.makeText(this@LaunchActivity, "Klon bulunamadı", Toast.LENGTH_SHORT).show(); finish(); return@launch }
            val go = {
                VirtualCore.launch(pkg, slot, this@LaunchActivity)?.let { Toast.makeText(this@LaunchActivity, it, Toast.LENGTH_LONG).show() }
                finish()
            }
            if (e.locked) LockAuth.authenticate(this@LaunchActivity, VaultPrefs(this@LaunchActivity), "Kilitli klon", go) { finish() } else go()
        }
    }

    companion object { const val EXTRA_PKG = "pkg"; const val EXTRA_SLOT = "slot" }
}
