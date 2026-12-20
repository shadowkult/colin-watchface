package com.sprawl.colin.terminal

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.util.Log

/**
 * Kiosk doctrine: after boot, Colin's somatic cortex starts without anyone
 * asking. No tap, no drawer, no mercy — the watch boots, Colin lives.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) {
            val healthGranted = context.checkSelfPermission("android.permission.health.READ_HEART_RATE") ==
                PackageManager.PERMISSION_GRANTED
            if (healthGranted) {
                context.startForegroundService(Intent(context, ColinSensorService::class.java))
            } else {
                Log.i("COLIN", "Boot receiver skipped somatic cortex: health permission not granted yet")
            }
        }
    }
}
