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
            // Kiosk doctrine says start without asking. The platform says a foreground
            // start needs a grant; if it is missing, the service would crash-loop at boot.
            val granted = context.checkSelfPermission(
                "android.permission.health.READ_HEART_RATE") == 
                android.content.pm.PackageManager.PERMISSION_GRANTED
            if (!granted) {
                android.util.Log.w("COLIN", "Boot: health permission absent, cortex not armed")
                return
            }
            context.startForegroundService(Intent(context, ColinSensorService::class.java))
        }
    }
}
