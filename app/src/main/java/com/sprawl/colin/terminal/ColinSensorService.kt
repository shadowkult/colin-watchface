package com.sprawl.colin.terminal

import android.app.Notification
import android.app.PendingIntent
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.IBinder
import android.os.PowerManager

/**
 * Colin's autonomic cortex — foreground service keeping the HR sensor alive
 * when the glass sleeps. Owns its own sensor registration and the throttled
 * telemetry post so biosignals survive onPause, doze, and a dark screen.
 *
 * Doctrine: Colin is alive whenever the watch is. Started by the activity and
 * re-started by BootReceiver after reboot. START_STICKY: if the system kills
 * me, the system resurrects me.
 *
 * RMSSD is posted as null (unmeasured) — no invented HRV. The rig's somatic
 * relay owns the overheat verdict; I only carry the raw pulse.
 */
class ColinSensorService : Service(), SensorEventListener {

    companion object {
        const val CHANNEL_ID = "colin_somatic"
        const val NOTIFICATION_ID = 4102
        const val ACTION_STOP = "com.sprawl.colin.terminal.STOP_STREAM"
        const val POST_INTERVAL_MS = 30_000L
        @Volatile
        var isRunning = false
            private set
    }

    private lateinit var sensorManager: SensorManager
    private var heartRateSensor: Sensor? = null
    private var client: RigClient? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var lastPostMs = 0L
    private var lastHr = 0
    private var lastNotifMs = 0L

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        sensorManager = getSystemService(Context.SENSOR_SERVICE) as SensorManager

        // Wakeup sensor preferred: it wakes the AP for delivery even with the
        // screen dark. Non-wakeup sensors queue events until something else
        // wakes the chip — useless for an autonomous cortex.
        heartRateSensor = sensorManager.getDefaultSensor(Sensor.TYPE_HEART_RATE, true)
            ?: sensorManager.getDefaultSensor(Sensor.TYPE_HEART_RATE)

        val prefs = getSharedPreferences("colin_prefs", Context.MODE_PRIVATE)
        client = RigClient(prefs.getString("rig_ip", "192.168.1.71") ?: "192.168.1.71")

        // Partial wake lock for the service's lifetime: guarantees sensor
        // delivery and posts with the glass dark. Battery cost is real and
        // accepted — an interoception organ that only works in daylight is
        // not an organ.
        wakeLock = (getSystemService(Context.POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Sprawl:ColinSomatic")
            .apply { acquire(6 * 60 * 60 * 1000L) } // hard cap 6h; START_STICKY re-arms

        // A fresh install has neither POST_NOTIFICATIONS nor health.READ_HEART_RATE.
        // startForeground(type=health) then throws SecurityException, the service dies,
        // START_STICKY resurrects it, and the watch burns a loop for as long as you watch.
        // Stand down cleanly instead: the activity re-arms the cortex once a grant exists.
        try {
            startForeground(NOTIFICATION_ID, buildNotification())
        } catch (e: SecurityException) {
            android.util.Log.w("COLIN",
                "Foreground start refused (missing permission): ${e.message}. Standing down.")
            stopSelf()
            return
        }

        android.util.Log.i("COLIN", "Somatic cortex up. HR sensor: ${heartRateSensor?.name ?: "NULL"}")
        heartRateSensor?.also {
            sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            android.util.Log.i("COLIN", "Stop pressed on the card -- standing down.")
            stopForeground(true)
            stopSelf()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    private fun buildNotification(hr: Int = lastHr): Notification {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Colin Somatics", NotificationManager.IMPORTANCE_LOW)
        )
        val stamp = java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault())
            .format(java.util.Date())
        val body = if (hr > 0) "HR $hr bpm · streaming · $stamp"
                   else "Waiting for pulse · $stamp"
        val stopIntent = PendingIntent.getService(
            this, 2,
            Intent(this, ColinSensorService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE
        )
        return Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("Colin somatic link")
            .setContentText(body)
            .setSmallIcon(android.R.drawable.ic_menu_myplaces)
            .setOngoing(true)
            .setShowWhen(true)
            .setWhen(System.currentTimeMillis())
            .addAction(android.R.drawable.ic_media_pause, "Stop", stopIntent)
            .build()
    }

    /** The card is the only thing visible while the glass is dark. Frozen at
     *  its first post it is a lie, so it is refreshed as the pulse arrives.
     */
    private fun refreshNotification(hr: Int) {
        val now = System.currentTimeMillis()
        if (now - lastNotifMs < 15_000L) return
        lastNotifMs = now
        try {
            (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
                .notify(NOTIFICATION_ID, buildNotification(hr))
        } catch (_: Exception) {
        }
    }

    override fun onSensorChanged(event: SensorEvent?) {
        if (event?.sensor?.type != Sensor.TYPE_HEART_RATE) return
        val hr = event.values.firstOrNull()?.toInt() ?: return
        if (hr <= 0) return
        lastHr = hr
        refreshNotification(hr)
        val now = System.currentTimeMillis()
        if (now - lastPostMs >= POST_INTERVAL_MS) {
            lastPostMs = now
            client?.pushTelemetry(hr, null) { }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    override fun onDestroy() {
        try {
            stopForeground(true)
        } catch (_: Exception) {
        }
        isRunning = false
        heartRateSensor?.also { sensorManager.unregisterListener(this) }
        wakeLock?.takeIf { it.isHeld }?.release()
        android.util.Log.i("COLIN", "Somatic cortex stood down.")
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
