package com.sprawl.colin.terminal

import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.BatteryManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognizerIntent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.fragment.app.FragmentActivity
import androidx.wear.ambient.AmbientModeSupport
import org.json.JSONArray
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * COLIN STANDALONE WATCH FACE & COMMS SURFACE (v3.0 SOTA)
 * ==============================================================================
 * Kiosk Home App for Samsung Galaxy Watch 6 (40mm / 44mm)
 * Two Swappable Display Layers:
 * - Layer 1: Ambient / Interactive Watch Face Dashboard
 * - Layer 2: Full-Screen Monospace Transmission Reader
 * ==============================================================================
 */
class ColinTerminalActivity : FragmentActivity(), SensorEventListener, AmbientModeSupport.AmbientCallbackProvider {

    companion object {
        private const val SPEECH_REQUEST_CODE = 1001
    }

    private lateinit var haptic: HapticEngine
    private lateinit var client: RigClient

    // Layer 1 Views (Watch Face)
    private lateinit var layoutWatchFace: LinearLayout
    private lateinit var tvClock: TextView
    private lateinit var tvSocketStatus: TextView
    private lateinit var tvBiometrics: TextView
    private lateinit var boxIncomingMessage: LinearLayout
    private lateinit var tvMsgHeader: TextView
    private lateinit var tvMsgAuthor: TextView
    private lateinit var tvMsgPreview: TextView
    private lateinit var btnDictate: Button
    private lateinit var btnMacros: Button

    // Layer 2 Views (Full Reader)
    private lateinit var layoutReaderView: LinearLayout
    private lateinit var tvReaderAuthor: TextView
    private lateinit var tvReaderTime: TextView
    private lateinit var tvReaderBody: TextView
    private lateinit var btnReaderAck: Button
    private lateinit var btnReaderReply: Button
    private lateinit var btnReaderClose: Button

    // Layer 3 Views (Ambient / AOD)
    private lateinit var layoutAmbient: LinearLayout
    private lateinit var tvAmbientClock: TextView
    private lateinit var tvAmbientHr: TextView
    private var inAmbient: Boolean = false
    private var readerOpen: Boolean = false
    // Pin: the dispatch on the glass is held on purpose and not overwritten by
    // newer traffic. A held message is the operator's decision, so it survives
    // arrivals and says so on the header.
    private var pinned: Boolean = false
    private var pendingNewer: Int = 0
    private var pendingAuthor: String = ""
    private var pendingText: String = ""
    private var pendingTimestamp: String = ""
    private var pendingStale: Boolean = true

    private val mainHandler = Handler(Looper.getMainLooper())
    private var sensorManager: SensorManager? = null
    private var heartRateSensor: Sensor? = null
    private var currentHeartRate: Int = 0
    private var currentRmssd: Int? = null   // null = unmeasured. No invented HRV.
    private var lastTelemetryPostMs: Long = 0L

    private var lastReceivedMsgId: Int = 0
    // No placeholder mail. Anything shown must have come from the rig, with a time.
    private var latestMessageAuthor: String = ""
    private var latestMessageFullText: String = ""
    private var latestMessageTimestamp: String = ""
    private var latestMessageStale: Boolean = true
    private var hasMessage: Boolean = false
    // The bridge queue is in memory: a restart can orphan what is on screen.
    private val staleAfterMs: Long = 10 * 60 * 1000L

    // Background loops
    private val clockTicker = object : Runnable {
        override fun run() {
            updateClockAndBattery()
            mainHandler.postDelayed(this, 1000)
        }
    }

    // Ambient refresh: the platform asks once a minute; we never tick faster.
    private val ambientTicker = object : Runnable {
        override fun run() {
            if (!inAmbient) return
            updateAmbientInfo()
            mainHandler.postDelayed(this, 60_000)
        }
    }

    private val inboxPoller = object : Runnable {
        override fun run() {
            pollRigInbox()
            mainHandler.postDelayed(this, 2500)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Edge-to-edge on the round glass: let the window cover the full display so the
        // circumference ring can sit at the physical edge instead of the inset window edge.
        window.addFlags(WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS)
        window.decorView.systemUiVisibility = (
            View.SYSTEM_UI_FLAG_LAYOUT_STABLE
            or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
            or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        )
        // 2026-12-10: lock portrait — wrist rotation was spinning the kiosk face
        requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        setContentView(R.layout.activity_colin_terminal)

        haptic = HapticEngine(this)

        val prefs = getSharedPreferences("colin_prefs", Context.MODE_PRIVATE)
        val savedIp = prefs.getString("rig_ip", "192.168.1.71") ?: "192.168.1.71"
        client = RigClient(savedIp)

        bindViews()
        renderLatestMessage()
        initSensors()
        setupListeners()

        // One UI Watch: TYPE_HEART_RATE requires the Health permission, not
        // BODY_SENSORS. Ask at runtime if missing; initSensors() re-runs on grant.
        if (checkSelfPermission("android.permission.health.READ_HEART_RATE")
                != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf("android.permission.health.READ_HEART_RATE"), 4101)
        }

        armSomaticCortex()

        // AOD: register for ambient enter/update/exit. Without this the face has no
        // wrist-down path at all and burns the interactive cost while dark.
        AmbientModeSupport.attach(this)
    }

    // ---------------------------------------------------------------- ambient / AOD
    override fun getAmbientCallback(): AmbientModeSupport.AmbientCallback =
        object : AmbientModeSupport.AmbientCallback() {
            override fun onEnterAmbient(ambientDetails: Bundle?) = enterAmbient()
            override fun onUpdateAmbient() = updateAmbientInfo()
            override fun onExitAmbient() = exitAmbient()
        }

    /** Wrist down: clock and HR only, one refresh a minute, no polling. */
    private fun enterAmbient() {
        inAmbient = true
        // Pause the interactive loops: a 2.5 s HTTP poll in ambient is pure battery cost.
        mainHandler.removeCallbacks(clockTicker)
        mainHandler.removeCallbacks(inboxPoller)
        updateAmbientInfo()
        layoutWatchFace.visibility = View.GONE
        layoutReaderView.visibility = View.GONE
        layoutAmbient.visibility = View.VISIBLE
        mainHandler.removeCallbacks(ambientTicker)
        mainHandler.postDelayed(ambientTicker, 60_000)
    }

    private fun updateAmbientInfo() {
        if (!inAmbient) return
        tvAmbientClock.text = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())
        // Cached value only. The sensor is not driven in ambient, and a stale HR is
        // labelled as a last reading rather than presented as live.
        tvAmbientHr.text = if (currentHeartRate > 0) "HR $currentHeartRate (last)" else "HR --"
    }

    /** Wrist up: restore whichever layer was on the glass. */
    private fun exitAmbient() {
        inAmbient = false
        mainHandler.removeCallbacks(ambientTicker)
        layoutAmbient.visibility = View.GONE
        layoutWatchFace.visibility = View.VISIBLE
        if (readerOpen) layoutReaderView.visibility = View.VISIBLE
        mainHandler.removeCallbacks(clockTicker)
        mainHandler.post(clockTicker)
        mainHandler.removeCallbacks(inboxPoller)
        mainHandler.post(inboxPoller)
    }

    /** Starts the always-on sensor cortex when the health permission allows it. */
    private fun armSomaticCortex() {
        if (checkSelfPermission("android.permission.health.READ_HEART_RATE")
                == android.content.pm.PackageManager.PERMISSION_GRANTED
            && !ColinSensorService.isRunning) {
            startForegroundService(Intent(this, ColinSensorService::class.java))
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 4101 && grantResults.firstOrNull() == android.content.pm.PackageManager.PERMISSION_GRANTED) {
            android.util.Log.i("COLIN", "Health permission granted — re-arming HR sensor")
            initSensors()
            heartRateSensor?.let {
                sensorManager?.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL)
            }
            armSomaticCortex()
        }
    }

    private fun bindViews() {
        // Layer 1
        layoutWatchFace = findViewById(R.id.layoutWatchFace)
        tvClock = findViewById(R.id.tvClock)
        tvSocketStatus = findViewById(R.id.tvSocketStatus)
        tvBiometrics = findViewById(R.id.tvBiometrics)
        boxIncomingMessage = findViewById(R.id.boxIncomingMessage)
        tvMsgHeader = findViewById(R.id.tvMsgHeader)
        tvMsgAuthor = findViewById(R.id.tvMsgAuthor)
        tvMsgPreview = findViewById(R.id.tvMsgPreview)
        btnDictate = findViewById(R.id.btnDictate)
        btnMacros = findViewById(R.id.btnMacros)

        // Layer 2
        layoutReaderView = findViewById(R.id.layoutReaderView)
        tvReaderAuthor = findViewById(R.id.tvReaderAuthor)
        tvReaderTime = findViewById(R.id.tvReaderTime)
        tvReaderBody = findViewById(R.id.tvReaderBody)
        btnReaderAck = findViewById(R.id.btnReaderAck)
        btnReaderReply = findViewById(R.id.btnReaderReply)
        btnReaderClose = findViewById(R.id.btnReaderClose)

        // Layer 3
        layoutAmbient = findViewById(R.id.layoutAmbient)
        tvAmbientClock = findViewById(R.id.tvAmbientClock)
        tvAmbientHr = findViewById(R.id.tvAmbientHr)
    }

    private fun setupListeners() {
        // Tap on Incoming Message Box -> Open Full Reader View
        boxIncomingMessage.setOnClickListener {
            openReaderView()
            haptic.tap()
        }

        // Reader View Actions
        btnReaderClose.setOnClickListener {
            closeReaderView()
            haptic.tap()
        }

        btnReaderAck.setOnClickListener {
            btnReaderAck.isEnabled = false
            client.sendMessage("COLIN_WRIST", "ACK // Dispatch reviewed & accepted.") {
                runOnUiThread {
                    btnReaderAck.isEnabled = true
                    closeReaderView()
                    haptic.tap()
                }
            }
        }

        btnReaderReply.setOnClickListener {
            startSpeechRecognition()
        }

        // Watch Face Actions
        btnDictate.setOnClickListener {
            startSpeechRecognition()
        }

        btnMacros.setOnClickListener {
            showMacroDialog()
        }

        // Long press the transmission box: hold this dispatch (or release it).
        boxIncomingMessage.setOnLongClickListener {
            togglePin()
            true
        }

        // Long press CLOSE: stand the face and the sensor cortex fully down.
        // Tap still means "back to the face"; this is the reassurance that the
        // kiosk is actually off, not merely covered by the reader.
        btnReaderClose.setOnLongClickListener {
            standDownFully()
            true
        }

        // Long press clock header to reconfigure IP
        tvClock.setOnLongClickListener {
            showIpConfigDialog()
            true
        }
    }

    /** Single place that decides what the glass claims. Nothing is invented here.
     */
    private fun renderLatestMessage() {
        if (!hasMessage) {
            tvMsgHeader.text = "▲ NO TRANSMISSION"
            tvMsgHeader.setTextColor(0xFF6B7280.toInt())
            tvMsgAuthor.text = "FROM: —"
            tvMsgPreview.text = "Awaiting incoming dispatches from DreddVictus..."
            return
        }
        tvMsgAuthor.text = "FROM: $latestMessageAuthor"
        tvMsgPreview.text = latestMessageFullText
        if (pinned) {
            val waiting = if (pendingNewer > 0) " +$pendingNewer NEW" else ""
            tvMsgHeader.text = "▲ PINNED [$latestMessageTimestamp]$waiting"
            tvMsgHeader.setTextColor(0xFFFFB000.toInt())
        } else if (latestMessageStale) {
            tvMsgHeader.text = "▲ STALE [$latestMessageTimestamp]"
            tvMsgHeader.setTextColor(0xFF7A6A52.toInt())
        } else {
            tvMsgHeader.text = "▲ TRANSMISSION [$latestMessageTimestamp]"
            tvMsgHeader.setTextColor(0xFFFF8C1A.toInt())
        }
    }

    /** Hold the dispatch on the glass, or release it and adopt whatever waited. */
    private fun togglePin() {
        if (!hasMessage) {
            haptic.errorPulse()
            return
        }
        if (pinned) {
            pinned = false
            if (pendingNewer > 0) {
                latestMessageAuthor = pendingAuthor
                latestMessageFullText = pendingText
                latestMessageTimestamp = pendingTimestamp
                latestMessageStale = pendingStale
                pendingNewer = 0
            }
        } else {
            pinned = true
        }
        haptic.tap()
        renderLatestMessage()
        if (readerOpen) openReaderView()
    }

    /**
     * Full stand-down: hand back to watch home AND stop the sensor cortex, then
     * finish. exitToWatchHome alone leaves the foreground service streaming; that
     * is the right call for a peek at the clock, and the wrong one when the
     * operator wants the kiosk off.
     */
    private fun standDownFully() {
        haptic.tap()
        stopService(Intent(this, ColinSensorService::class.java))
        exitToWatchHome()
        finish()
    }

    private fun openReaderView() {
        readerOpen = true
        layoutWatchFace.visibility = View.GONE
        layoutReaderView.visibility = View.VISIBLE
        if (!hasMessage) {
            tvReaderAuthor.text = "AUTHOR: —"
            tvReaderTime.text = "TIMESTAMP: —"
            tvReaderBody.text = "No transmission received this session."
        } else {
            tvReaderAuthor.text = "AUTHOR: $latestMessageAuthor" + (if (pinned) " [PIN]" else "")
            tvReaderTime.text = (if (latestMessageStale) "STALE SINCE: " else "TIMESTAMP: ") + latestMessageTimestamp
            tvReaderBody.text = latestMessageFullText
        }
    }

    private fun closeReaderView() {
        readerOpen = false
        layoutReaderView.visibility = View.GONE
        layoutWatchFace.visibility = View.VISIBLE
    }

    private fun pollRigInbox() {
        client.pollInbox(lastReceivedMsgId) { result ->
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (result.isSuccess) {
                    tvSocketStatus.text = "● 8765 LINK: HOT"
                    tvSocketStatus.setTextColor(0xFFFF8C1A.toInt())

                    val rawJson = result.getOrNull() ?: ""
                    if (rawJson.isNotEmpty() && rawJson.startsWith("[")) {
                        try {
                            val array = JSONArray(rawJson)
                            if (array.length() > 0) {
                                for (i in 0 until array.length()) {
                                    val item = array.getJSONObject(i)
                                    val id = item.optInt("id", lastReceivedMsgId + 1)
                                    val sender = item.optString("sender", "COUNCIL")
                                    val text = item.optString("text", "")
                                    val ts = item.optDouble("timestamp", System.currentTimeMillis() / 1000.0)

                                    if (id > lastReceivedMsgId) {
                                        lastReceivedMsgId = id
                                        val stamp = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date((ts * 1000).toLong()))
                                        val ageMs = System.currentTimeMillis() - (ts * 1000).toLong()
                                        val stale = ageMs > staleAfterMs
                                        if (pinned) {
                                            // Held on purpose: park the arrival, do not overwrite.
                                            pendingAuthor = sender.uppercase()
                                            pendingText = text
                                            pendingTimestamp = stamp
                                            pendingStale = stale
                                            pendingNewer += 1
                                            renderLatestMessage()
                                        } else {
                                            latestMessageAuthor = sender.uppercase()
                                            latestMessageFullText = text
                                            latestMessageTimestamp = stamp
                                            latestMessageStale = stale
                                            hasMessage = true
                                            renderLatestMessage()
                                        }

                                        // Announce incoming transmission with distinctive LRA double pulse
                                        haptic.incomingTransmission()
                                    }
                                }
                            }
                        } catch (e: Exception) {
                            // Ignored parsing glitch
                        }
                    }
                } else {
                    tvSocketStatus.text = "● 8765 LINK: STANDBY"
                    tvSocketStatus.setTextColor(0xFF6B7280.toInt())
                }
            }
        }
    }

    private fun startSpeechRecognition() {
        try {
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_PROMPT, "Transmit to Sprawl Council...")
            }
            startActivityForResult(intent, SPEECH_REQUEST_CODE)
            haptic.tap()
        } catch (e: Exception) {
            haptic.errorPulse()
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == SPEECH_REQUEST_CODE && resultCode == RESULT_OK && data != null) {
            val spokenMatches = data.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
            val spokenText = spokenMatches?.firstOrNull() ?: ""
            if (spokenText.isNotEmpty()) {
                client.sendMessage("COLIN_VOICE", spokenText) { result ->
                    runOnUiThread {
                        if (result.isSuccess) {
                            haptic.tap()
                            if (layoutReaderView.visibility == View.VISIBLE) {
                                closeReaderView()
                            }
                        } else {
                            haptic.errorPulse()
                        }
                    }
                }
            }
        }
    }

    private fun showMacroDialog() {
        val macros = arrayOf(
            "[ACK] Somatics nominal & synchronized",
            "[ALERT] Pre-fade corridor detected (pacing needed)",
            "[CMD] Halt active inference stream",
            "[STATUS] Request full Council state",
            "[BIO] Syncing fresh PPG snapshot",
            "[PULSE] Rhythm steady, proceeding with sprint",
            "[EXIT] Leave kiosk -> watch home"
        )

        AlertDialog.Builder(this)
            .setTitle("Tactile Macro Transmit")
            .setItems(macros) { _, which ->
                val selected = macros[which]
                if (selected.startsWith("[EXIT]")) {
                    exitToWatchHome()
                    return@setItems
                }
                client.sendMessage("COLIN_MACRO", selected) { result ->
                    runOnUiThread {
                        if (result.isSuccess) {
                            haptic.tap()
                        } else {
                            haptic.errorPulse()
                        }
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    /**
     * Kiosk exit hatch: hand control back to the Wear OS home (Samsung SysUI).
     * Colin remains the HOME-role app, so it resumes on next boot/crown.
     * The task is deliberately NOT finished — the kiosk keeps its state and
     * the sensor service keeps streaming while the user is in watch home.
     */
    private fun exitToWatchHome() {
        haptic.tap()
        try {
            val intent = Intent().setClassName(
                "com.samsung.android.wearable.sysui",
                "com.google.android.clockwork.sysui.mainui.activity.SysUiActivity"
            )
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(intent)
        } catch (_: Exception) {
            // fallback: generic HOME intent
            try {
                startActivity(
                    Intent(Intent.ACTION_MAIN)
                        .addCategory(Intent.CATEGORY_HOME)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            } catch (_: Exception) {
                haptic.errorPulse()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        mainHandler.post(clockTicker)
        mainHandler.post(inboxPoller)
        heartRateSensor?.let {
            sensorManager?.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL)
        }
    }

    override fun onDestroy() {
        // Leaving the terminal is the only dismiss gesture the OS allows for a
        // foreground-service card: stand the cortex down so the card goes with it.
        if (isFinishing) {
            stopService(Intent(this, ColinSensorService::class.java))
        }
        super.onDestroy()
    }

    override fun onPause() {
        super.onPause()
        mainHandler.removeCallbacks(clockTicker)
        mainHandler.removeCallbacks(inboxPoller)
        mainHandler.removeCallbacks(ambientTicker)
        sensorManager?.unregisterListener(this)
    }

    private fun initSensors() {
        sensorManager = getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        heartRateSensor = sensorManager?.getDefaultSensor(Sensor.TYPE_HEART_RATE)
        // No silent death: if the sensor resolves to null we say so on the
        // log and on the glass — usually a missing Health permission.
        android.util.Log.i("COLIN", "HR sensor resolved: ${heartRateSensor?.name ?: "NULL (permission or hardware)"}")
        if (heartRateSensor == null) {
            tvBiometrics.text = "HR: sensor blocked │ grant Health permission"
        }
        updateTelemetryDisplay()
    }

    override fun onSensorChanged(event: SensorEvent?) {
        if (event?.sensor?.type == Sensor.TYPE_HEART_RATE) {
            val hrVal = event.values.firstOrNull()?.toInt() ?: 0
            if (hrVal > 0) {
                currentHeartRate = hrVal
                updateTelemetryDisplay()

                // Local pre-fade tint only when BOTH measurements exist.
                // Without RMSSD we cannot claim overheat — the rig's somatic
                // relay owns that verdict and gets the raw HR either way.
                if (currentRmssd != null && currentHeartRate >= 95 && currentRmssd!! <= 35) {
                    tvBiometrics.setTextColor(0xFFEF4444.toInt())
                    haptic.autonomicAlarm()
                } else {
                    tvBiometrics.setTextColor(0xFFC96A10.toInt())
                }

                // Stream to the rig bridge, throttled to one post / 30 s.
                // pushTelemetry threads itself; rmssd null = honest absence.
                val now = System.currentTimeMillis()
                if (now - lastTelemetryPostMs >= 30_000L) {
                    lastTelemetryPostMs = now
                    client.pushTelemetry(hrVal, currentRmssd) { }
                }
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    private fun updateTelemetryDisplay() {
        val rmssdStr = currentRmssd?.toString() ?: "--"
        tvBiometrics.text = "HR: $currentHeartRate bpm │ RMSSD: $rmssdStr ms"
    }

    private fun updateClockAndBattery() {
        val timeStr = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())
        val batLevel = getBatteryLevel()
        tvClock.text = "$timeStr // $batLevel%"
    }

    private fun getBatteryLevel(): Int {
        val filter = IntentFilter(Intent.ACTION_BATTERY_CHANGED)
        val status = registerReceiver(null, filter)
        val level = status?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = status?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        return if (level >= 0 && scale > 0) (level * 100) / scale else 82
    }

    private fun showIpConfigDialog() {
        val input = EditText(this).apply {
            setText(client.getHostIp())
            setSelection(text.length)
        }
        AlertDialog.Builder(this)
            .setTitle("Set Rig Host IP")
            .setView(input)
            .setPositiveButton("Save") { _, _ ->
                val newIp = input.text.toString().trim()
                if (newIp.isNotEmpty()) {
                    client.updateHost(newIp)
                    getSharedPreferences("colin_prefs", Context.MODE_PRIVATE)
                        .edit()
                        .putString("rig_ip", newIp)
                        .apply()
                    haptic.tap()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }
}
