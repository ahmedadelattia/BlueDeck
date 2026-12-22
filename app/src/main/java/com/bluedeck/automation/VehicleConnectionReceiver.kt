package com.bluedeck.automation

import android.Manifest
import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHeadset
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat
import com.bluedeck.data.repository.PreferencesManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Watches the chosen car's Bluetooth link. Registered in the manifest and again at runtime by the monitor service
 * (profile connection-state broadcasts are not delivered to manifest receivers on Android 8+, and some phones
 * are stricter still). Both can fire for one drop; [WalkAwayLockScheduler] ignores the duplicate.
 */
class VehicleConnectionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent == null) return
        val action = intent.action ?: return
        if (action !in HANDLED_ACTIONS) return

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            Log.w(TAG, "BLUETOOTH_CONNECT missing; ignoring Bluetooth event")
            WalkAwayStatus.error(context, "Bluetooth event ignored: Nearby devices permission is off")
            return
        }

        val device = bluetoothDevice(intent) ?: return
        val kind = when (action) {
            BluetoothDevice.ACTION_ACL_CONNECTED -> "connected"
            BluetoothDevice.ACTION_ACL_DISCONNECTED -> "disconnected"
            else -> "audio/call profile changed"
        }
        val deviceLabel = runCatching { device.name }.getOrNull()?.takeIf { it.isNotBlank() } ?: "a device"
        val state = intent.getIntExtra(BluetoothProfile.EXTRA_STATE, -1)
        val previous = intent.getIntExtra(BluetoothProfile.EXTRA_PREVIOUS_STATE, -1)
        // The digital key talks to the car over low-energy Bluetooth and drops it at will; that is not leaving.
        val lowEnergy = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            intent.getIntExtra(BluetoothDevice.EXTRA_TRANSPORT, -1) == BluetoothDevice.TRANSPORT_LE
        val detail = when {
            action == BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED -> "calls ${stateName(previous)} → ${stateName(state)}"
            action == BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED -> "media ${stateName(previous)} → ${stateName(state)}"
            lowEnergy -> "$kind (low energy)"
            else -> kind
        }
        WalkAwayStatus.event(context, "$deviceLabel $detail")
        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val prefs = PreferencesManager(context.applicationContext)
                if (!prefs.walkAwayLockEnabled.first()) return@launch
                val selected = prefs.walkAwayBluetoothAddress.first()
                if (selected.isNullOrBlank() ||
                    !device.address.equals(selected, ignoreCase = true)
                ) {
                    return@launch
                }

                when (action) {
                    // A bare link coming up is not the owner coming back: the phone retries the car as it powers
                    // down and the digital key connects on its own. Only calls or media connecting cancels.
                    BluetoothDevice.ACTION_ACL_CONNECTED -> Unit
                    BluetoothDevice.ACTION_ACL_DISCONNECTED -> {
                        if (lowEnergy) return@launch
                        if (stillConnected(context, selected, deviceLabel)) return@launch
                        Log.i(TAG, "Selected vehicle Bluetooth ACL disconnected")
                        WalkAwayStatus.disconnect(context, "Car Bluetooth dropped")
                        WalkAwayLockScheduler.schedule(
                            context,
                            prefs.walkAwayLockDelaySeconds.first()
                        )
                    }
                    BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED,
                    BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED -> {
                        when (state) {
                            BluetoothProfile.STATE_CONNECTED -> {
                                Log.i(TAG, "Selected vehicle profile connected; cancelling pending lock")
                                if (WalkAwayLockScheduler.isPending()) {
                                    WalkAwayStatus.action(context, "Cancelled: the car reconnected")
                                }
                                WalkAwayLockScheduler.cancel(context)
                            }
                            BluetoothProfile.STATE_DISCONNECTED -> {
                                // A connection attempt that failed is not a car that went away.
                                if (previous == BluetoothProfile.STATE_CONNECTING) return@launch
                                if (stillConnected(context, selected, deviceLabel)) return@launch
                                Log.i(TAG, "Selected vehicle profile disconnected")
                                WalkAwayStatus.disconnect(context, "Car audio link dropped")
                                WalkAwayLockScheduler.schedule(
                                    context,
                                    prefs.walkAwayLockDelaySeconds.first()
                                )
                            }
                        }
                    }
                }
            } finally {
                pendingResult.finish()
            }
        }
    }

    /**
     * One channel closing while the car is connecting is normal, so look again before calling it a departure:
     * no "dropped" status, notification or lock while calls or media are still up. A few seconds is all a
     * receiver gets; [WalkAwayLockWorker] checks again before it locks.
     */
    private suspend fun stillConnected(context: Context, address: String, label: String): Boolean {
        delay(CONFIRM_MS)
        if (CarLinkCheck.isConnected(context, address) != true) return false
        WalkAwayStatus.event(context, "$label still connected; ignored that drop")
        return true
    }

    private fun stateName(state: Int) = when (state) {
        BluetoothProfile.STATE_CONNECTED -> "connected"
        BluetoothProfile.STATE_CONNECTING -> "connecting"
        BluetoothProfile.STATE_DISCONNECTING -> "disconnecting"
        BluetoothProfile.STATE_DISCONNECTED -> "off"
        else -> "?"
    }

    private fun bluetoothDevice(intent: Intent): BluetoothDevice? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
        }
    }

    companion object {
        private const val TAG = "WalkAwayLock"
        private const val CONFIRM_MS = 4_000L

        val HANDLED_ACTIONS = setOf(
            BluetoothDevice.ACTION_ACL_CONNECTED,
            BluetoothDevice.ACTION_ACL_DISCONNECTED,
            BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED,
            BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED
        )
    }
}
