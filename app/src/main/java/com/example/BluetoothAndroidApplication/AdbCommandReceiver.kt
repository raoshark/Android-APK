package com.example.BluetoothAndroidApplication

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.core.content.ContextCompat

/**
 * Custom broadcast receiver to receive arguments and method name from other components.
 */
class AdbCommandReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == "com.example.BluetoothAndroidApplication.receiveArgument") {
            val serviceIntent = Intent(context, BluetoothService::class.java).apply {
                putExtras(intent.extras ?: Bundle())
            }
            ContextCompat.startForegroundService(context, serviceIntent)
        }
    }
}