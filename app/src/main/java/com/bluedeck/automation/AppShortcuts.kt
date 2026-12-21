package com.bluedeck.automation

import android.content.Context
import android.content.Intent
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import com.bluedeck.EXTRA_ROUTE
import com.bluedeck.MainActivity
import com.bluedeck.R
import com.bluedeck.tiles.QuickActionActivity

/**
 * Launcher shortcuts (long-press the app icon): Lock, Start climate, Find car, Battery.
 * Lock and Start climate go through [QuickActionActivity]; Start climate asks for the device's biometric or screen lock.
 * Find car and Battery open the app on that screen and use only the cached status.
 *
 * AppFunctions / Gemini: this is where an AppFunction for "lock my car" or "how much charge does the car have"
 * would be declared, reusing [QuickCommands] for commands (with the same [AuthGate] for anything risky) and the
 * cached widget snapshot for reads. Not built yet.
 */
object AppShortcuts {
    fun publish(context: Context) {
        val app = context.applicationContext
        fun action(id: String, label: String, command: String, icon: Int) = ShortcutInfoCompat.Builder(app, id)
            .setShortLabel(label)
            .setLongLabel(label)
            .setIcon(IconCompat.createWithResource(app, icon))
            .setIntent(Intent(app, QuickActionActivity::class.java).setAction(Intent.ACTION_VIEW).putExtra(QuickCommands.EXTRA_ACTION, command))
            .build()
        fun screen(id: String, label: String, route: String, icon: Int) = ShortcutInfoCompat.Builder(app, id)
            .setShortLabel(label)
            .setLongLabel(label)
            .setIcon(IconCompat.createWithResource(app, icon))
            .setIntent(Intent(app, MainActivity::class.java).setAction(Intent.ACTION_VIEW).putExtra(EXTRA_ROUTE, route))
            .build()
        val shortcuts = listOf(
            action("lock", "Lock", QuickCommands.LOCK, R.drawable.ic_widget_lock),
            action("climate", "Start climate", QuickCommands.CLIMATE_ON, R.drawable.ic_tile_climate),
            screen("find", "Find car", "location", R.drawable.ic_shortcut_location),
            screen("battery", "Battery", "ev_charging", R.drawable.ic_tile_charge)
        )
        runCatching { ShortcutManagerCompat.setDynamicShortcuts(app, shortcuts) }
    }
}
