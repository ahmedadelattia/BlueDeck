package com.bluedeck.automation

import android.Manifest
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/**
 * Asks Android whether the car is on the phone's calls or media channel right now. A single "disconnected"
 * broadcast is not proof the owner left: phones drop one channel while connecting (Android Auto closes media
 * audio, for one) and the digital key's low-energy link comes and goes on its own.
 */
internal object CarLinkCheck {
    /** True when connected, false when not, null when Android would not say. */
    suspend fun isConnected(context: Context, address: String): Boolean? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED
        ) return null
        val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter ?: return null
        if (!adapter.isEnabled) return false
        var answered = false
        for (profile in intArrayOf(BluetoothProfile.HEADSET, BluetoothProfile.A2DP)) {
            val here = withTimeoutOrNull(3_000L) {
                suspendCancellableCoroutine<Boolean> { cont ->
                    val listener = object : BluetoothProfile.ServiceListener {
                        override fun onServiceConnected(p: Int, proxy: BluetoothProfile) {
                            val found = runCatching {
                                proxy.connectedDevices.any { it.address.equals(address, ignoreCase = true) }
                            }.getOrDefault(false)
                            adapter.closeProfileProxy(p, proxy)
                            if (cont.isActive) cont.resume(found)
                        }
                        override fun onServiceDisconnected(p: Int) = Unit
                    }
                    if (!adapter.getProfileProxy(context.applicationContext, listener, profile) && cont.isActive) cont.resume(false)
                }
            } ?: continue
            answered = true
            if (here) return true
        }
        return if (answered) false else null
    }
}
