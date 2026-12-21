package com.bluedeck.tiles

import android.os.Bundle
import android.widget.Toast
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import com.bluedeck.automation.AuthGate
import com.bluedeck.automation.QuickCommands
import kotlinx.coroutines.launch

/**
 * Invisible activity behind Quick Settings tiles and launcher shortcuts. Not exported: only this app's own
 * PendingIntents and shortcuts reach it. Unlock and climate-on ask for the device's biometric or screen lock first.
 */
class QuickActionActivity : FragmentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val action = intent.getStringExtra(QuickCommands.EXTRA_ACTION)
        if (action == null) { finish(); return }
        if (QuickCommands.needsAuth(action)) {
            AuthGate.unlockAndRun(
                this, QuickCommands.title(action), "Confirm it's you",
                onDenied = { toast(it); finish() },
                block = { run(action) }
            )
        } else run(action)
    }

    private fun run(action: String) {
        toast("${QuickCommands.title(action)}…")
        lifecycleScope.launch {
            val msg = QuickCommands.run(applicationContext, action)
            toast(msg)
            ChargeTileService.requestRefresh(applicationContext)
            finish()
        }
    }

    private fun toast(text: String) = Toast.makeText(applicationContext, text, Toast.LENGTH_SHORT).show()
}
