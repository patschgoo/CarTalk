package com.cartalk.app

import android.Manifest
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat

/** Switches CarTalk on when your car's Bluetooth connects and off when it disconnects. */
class CarBluetoothReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (!Prefs.carAuto(context)) return
        if (Build.VERSION.SDK_INT >= 31 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED
        ) return
        val device: BluetoothDevice = (if (Build.VERSION.SDK_INT >= 33) {
            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
        }) ?: return
        val address = try { device.address } catch (e: SecurityException) { return }
        if (address !in Prefs.carDevices(context)) return

        when (intent.action) {
            BluetoothDevice.ACTION_ACL_CONNECTED -> if (!Prefs.isEnabled(context)) {
                Prefs.setEnabled(context, true)
                Prefs.setOnByCar(context, true)
            }
            BluetoothDevice.ACTION_ACL_DISCONNECTED ->
                // Only switch off if the car switched it on, not if you turned it on yourself.
                if (Prefs.isEnabled(context) && Prefs.onByCar(context)) Prefs.setEnabled(context, false)
        }
    }
}
