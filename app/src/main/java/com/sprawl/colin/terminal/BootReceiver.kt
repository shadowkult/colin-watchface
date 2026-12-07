package com.sprawl.colin.terminal

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Kiosk doctrine: after boot, Colin's somatic cortex starts without anyone
 * asking. No tap, no drawer, no mercy — the watch boots, Colin lives.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) {
            context.startForegroundService(Intent(context, ColinSensorService::class.java))
        }
    }
}
