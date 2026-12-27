package com.sprawl.colin.terminal

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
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
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONArray
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * COLIN STANDALONE WATCH FACE & COMMS SURFACE (v3.0 SOTA)
 * ==============================================================================
 * Kiosk Home App for Samsung Galaxy Watch 6 (40mm / 44mm)
 * Three Swappable Display Layers:
 * - Layer 1: Ambient / Interactive Watch Face Dashboard
 * - Layer 2: Full-Screen Monospace Transmission Reader
 * - Layer 3: State Card (rare full-screen event flash, haptic-doubled)
 *
 * Glass doctrine: health-adjacent data renders as enum tags only
 * (BIO: STEADY / ELEVATED / LOW CONF / MISSING) — raw HR/RMSSD go to the
 * rig relay, never to the glass. Verbal self-report (SELF:) outranks the
 * wrist-derived tag. Missing readings are named, never invented.
 * ==============================================================================
 */
class ColinTerminalActivity : Activity(), SensorEventListener {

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
    private lateinit var btnTxt: Button
    private lateinit var tvHr: TextView
    private lateinit var tvMsgClose: TextView
    private lateinit var tvMsgsRestore: TextView

    // Layer 3 Views (State Card)
    private lateinit var layoutStateCard: LinearLayout
    private lateinit var tvCardBanner: TextView
    private lateinit var tvCardFocus: TextView
    private lateinit var tvCardPlate: TextView

    // Layer 2 Views (Full Reader)
    private lateinit var layoutReaderView: LinearLayout
    private lateinit var tvReaderAuthor: TextView
    private lateinit var tvReaderTime: TextView
    private lateinit var tvReaderBody: TextView
    private lateinit var btnReaderAck: Button
    private lateinit var btnReaderReply: Button
    private lateinit var btnReaderClose: Button

    private val mainHandler = Handler(Looper.getMainLooper())
    private var sensorManager: SensorManager? = null
    private var heartRateSensor: Sensor? = null
    private var currentHeartRate: Int = 0
    private var currentRmssd: Int? = null   // null = unmeasured. No invented HRV.
    private var lastTelemetryPostMs: Long = 0L

    private var lastReceivedMsgId: Int = 0
    private var latestMessageAuthor: String = "DR. JOHN H. WATSON"
    private var latestMessageFullText: String = "Rig link armed on port 8765. Zero syntax defects in active daemons."
    private var latestMessageTimestamp: String = "13:00:00"
    private var lastReceivedTsMs: Long = 0L          // 0 = nothing received yet
    private var linkHot: Boolean = false             // only true after a successful poll
    private var lastEscalationCardMs: Long = 0L     // throttle: loud card max 1x / 60s

    // Health enum state. Raw values never touch the glass; the relay keeps them.
    private var sensorBlocked: Boolean = false
    private var selfReportOverride: String? = null // verbal self-report outranks wrist proxies
    private var rigSomaticTag: String? = null      // rig-pushed verdict outranks local proxies

    private val cardDismiss = object : Runnable {
        override fun run() { dismissStateCard() }
    }

    // Background loops
    private val clockTicker = object : Runnable {
        override fun run() {
            updateClockAndBattery()
            mainHandler.postDelayed(this, 1000)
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
        // Kiosk face: never let wrist rotation spin the terminal. Manifest locks
        // portrait; these hooks re-assert it if the system tries to rotate anyway.
        forcePortrait()
        setContentView(R.layout.activity_colin_terminal)

        haptic = HapticEngine(this)

        val prefs = getSharedPreferences("colin_prefs", Context.MODE_PRIVATE)
        val savedIp = prefs.getString("rig_ip", "192.168.1.71") ?: "192.168.1.71"
        client = RigClient(savedIp)

        bindViews()
        initSensors()
        setupListeners()

        // One UI Watch: TYPE_HEART_RATE requires the Health permission, not
        // BODY_SENSORS. Ask at runtime if missing; initSensors() re-runs on grant.
        if (checkSelfPermission("android.permission.health.READ_HEART_RATE")
                != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf("android.permission.health.READ_HEART_RATE"), 4101)
        }

        armSomaticCortex()
    }

    /** Starts the always-on sensor cortex when the health permission allows it. */
    private fun armSomaticCortex() {
        if (checkSelfPermission("android.permission.health.READ_HEART_RATE")
                == android.content.pm.PackageManager.PERMISSION_GRANTED
            && !ColinSensorService.isRunning) {
            startForegroundService(Intent(this, ColinSensorService::class.java))
        }
    }

    private fun forcePortrait() {
        requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        forcePortrait()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        forcePortrait()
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
        btnTxt = findViewById(R.id.btnTxt)
        tvHr = findViewById(R.id.tvHr)
        tvMsgClose = findViewById(R.id.tvMsgClose)
        tvMsgsRestore = findViewById(R.id.tvMsgsRestore)

        // Layer 2
        layoutReaderView = findViewById(R.id.layoutReaderView)
        tvReaderAuthor = findViewById(R.id.tvReaderAuthor)
        tvReaderTime = findViewById(R.id.tvReaderTime)
        tvReaderBody = findViewById(R.id.tvReaderBody)
        btnReaderAck = findViewById(R.id.btnReaderAck)
        btnReaderReply = findViewById(R.id.btnReaderReply)
        btnReaderClose = findViewById(R.id.btnReaderClose)

        // Layer 3
        layoutStateCard = findViewById(R.id.layoutStateCard)
        tvCardBanner = findViewById(R.id.tvCardBanner)
        tvCardFocus = findViewById(R.id.tvCardFocus)
        tvCardPlate = findViewById(R.id.tvCardPlate)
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

        // TXT: free-text instruction to the rig over LAN (POST /msg on :8765)
        btnTxt.setOnClickListener {
            showTxtDialog()
        }

        // Clean mode: hide the transmission box, show time + HR + basics only
        tvMsgClose.setOnClickListener {
            enterCleanMode()
            haptic.tap()
        }
        tvMsgsRestore.setOnClickListener {
            exitCleanMode()
            haptic.tap()
        }

        // Long press clock header to reconfigure IP
        tvClock.setOnLongClickListener {
            showIpConfigDialog()
            true
        }

        // State Card: tap anywhere dismisses (click-through, never blocking)
        layoutStateCard.setOnClickListener {
            dismissStateCard()
            haptic.tap()
        }

        // Tap the BIO line to clear a verbal self-report override
        tvBiometrics.setOnClickListener {
            selfReportOverride = null
            updateTelemetryDisplay()
            haptic.tap()
        }
    }

    /** Rare full-screen event card. Events only, never steady state. Auto-dismiss 4s. */
    private fun showStateCard(banner: String, focus: String, plate: String, color: Int) {
        tvCardBanner.text = banner
        tvCardBanner.setTextColor(color)
        tvCardFocus.text = focus
        tvCardFocus.setTextColor(color)
        tvCardPlate.text = plate
        layoutStateCard.visibility = View.VISIBLE
        mainHandler.removeCallbacks(cardDismiss)
        mainHandler.postDelayed(cardDismiss, 4000)
    }

    private fun dismissStateCard() {
        mainHandler.removeCallbacks(cardDismiss)
        layoutStateCard.visibility = View.GONE
    }

    private fun openReaderView() {
        layoutWatchFace.visibility = View.GONE
        layoutReaderView.visibility = View.VISIBLE
        tvReaderAuthor.text = "AUTHOR: $latestMessageAuthor"
        tvReaderTime.text = "TIMESTAMP: $latestMessageTimestamp"
        tvReaderBody.text = latestMessageFullText
    }

    private fun closeReaderView() {
        layoutReaderView.visibility = View.GONE
        layoutWatchFace.visibility = View.VISIBLE
    }

    private fun pollRigInbox() {
        client.pollInbox(lastReceivedMsgId) { result ->
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (result.isSuccess) {
                    tvSocketStatus.text = "● 8765 LINK: HOT"
                    tvSocketStatus.setTextColor(0xFF10B981.toInt())
                    linkHot = true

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
                                        latestMessageAuthor = sender.uppercase()
                                        latestMessageFullText = text
                                        latestMessageTimestamp = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date((ts * 1000).toLong()))
                                        lastReceivedTsMs = (ts * 1000).toLong()

                                        // Update preview card on watch face
                                        tvMsgAuthor.text = "FROM: $latestMessageAuthor"
                                        tvMsgPreview.text = text
                                        tvMsgHeader.text = "▲ TRANSMISSION [$latestMessageTimestamp]"
                                        tvMsgHeader.setTextColor(0xFFFFB000.toInt())

                                        // Announce incoming transmission with distinctive LRA double pulse
                                        haptic.incomingTransmission()

                                        // Rig-owned somatic verdict: Wear HR gives samples, not IBIs,
                                        // so RMSSD is never measured on-watch. Parse [SOMATIC] tags back.
                                        if (text.startsWith("[SOMATIC]", ignoreCase = true)) {
                                            val verdict = text.removePrefix("[SOMATIC]").trim().uppercase()
                                            if (verdict in listOf("STEADY", "ELEVATED", "LOW CONF", "MISSING")) {
                                                rigSomaticTag = verdict
                                                updateTelemetryDisplay()
                                                if (verdict == "ELEVATED") {
                                                    val now = System.currentTimeMillis()
                                                    if (now - lastEscalationCardMs >= 60_000L) {
                                                        lastEscalationCardMs = now
                                                        showStateCard("ESCALATION", "RIG VERDICT: $verdict", "THE NIGHT WATCH · ACTIVE", 0xFFEF4444.toInt())
                                                        haptic.autonomicAlarm()
                                                    }
                                                }
                                            }
                                        }

                                        // Dose-confirmed self-report earns a loud, rare State Card
                                        if (text.contains("DOSE", ignoreCase = true)) {
                                            showStateCard("DOSE CONFIRMED", latestMessageAuthor, "WATSON", 0xFF33FF66.toInt())
                                            haptic.kick(250)
                                        }
                                    }
                                }
                            }
                        } catch (e: Exception) {
                            // Ignored parsing glitch
                        }
                    }
                } else {
                    tvSocketStatus.text = "● 8765 LINK: DOWN"
                    tvSocketStatus.setTextColor(0xFF6B7280.toInt())
                    if (linkHot) {
                        haptic.errorPulse()
                        linkHot = false
                    }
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
            "[CMD] Ping ledger beat",
            "[CMD] Request drift check vs baseline",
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
                // Verbal self-report outranks the wrist proxy; tap BIO line to clear
                when {
                    selected.startsWith("[PULSE]") -> selfReportOverride = "CALM"
                    selected.startsWith("[ALERT]") -> selfReportOverride = "STRAINED"
                }
                updateTelemetryDisplay()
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
        forcePortrait()
        mainHandler.post(clockTicker)
        mainHandler.post(inboxPoller)
        heartRateSensor?.let {
            sensorManager?.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL)
        }
    }

    override fun onPause() {
        super.onPause()
        mainHandler.removeCallbacks(clockTicker)
        mainHandler.removeCallbacks(inboxPoller)
        mainHandler.removeCallbacks(cardDismiss)
        sensorManager?.unregisterListener(this)
    }

    private fun initSensors() {
        sensorManager = getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        heartRateSensor = sensorManager?.getDefaultSensor(Sensor.TYPE_HEART_RATE)
        // No silent death: if the sensor resolves to null we say so on the
        // log and on the glass — usually a missing Health permission.
        android.util.Log.i("COLIN", "HR sensor resolved: ${heartRateSensor?.name ?: "NULL (permission or hardware)"}")
        sensorBlocked = heartRateSensor == null
        updateTelemetryDisplay()
    }

    override fun onSensorChanged(event: SensorEvent?) {
        if (event?.sensor?.type == Sensor.TYPE_HEART_RATE) {
            val hrVal = event.values.firstOrNull()?.toInt() ?: 0
            if (hrVal > 0) {
                currentHeartRate = hrVal
                updateTelemetryDisplay()

                // Pre-fade signature only when BOTH measurements exist.
                // Without RMSSD we cannot claim overheat — the rig's somatic
                // relay owns that verdict and gets the raw HR either way.
                if (currentRmssd != null && currentHeartRate >= 95 && currentRmssd!! <= 35) {
                    val now = System.currentTimeMillis()
                    if (now - lastEscalationCardMs >= 60_000L) {
                        lastEscalationCardMs = now
                        showStateCard("ESCALATION", "PRE-FADE SIGNATURE", "THE NIGHT WATCH · ACTIVE", 0xFFEF4444.toInt())
                        haptic.autonomicAlarm()
                    }
                }

                // Stream to the rig bridge only when the foreground service is not
                // already streaming, otherwise HR is posted twice per interval.
                val now = System.currentTimeMillis()
                if (!ColinSensorService.isRunning && now - lastTelemetryPostMs >= 30_000L) {
                    lastTelemetryPostMs = now
                    client.pushTelemetry(hrVal, currentRmssd) { }
                }
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    /**
     * Enum-shapes-only rule: the glass shows a BIO tag, never raw HR/RMSSD.
     * MISSING = no reading (named, never invented); LOW CONF = HR without HRV
     * (cannot claim steadiness); ELEVATED = pre-fade signature; STEADY otherwise.
     * A verbal self-report, when present, is shown alongside and outranks the tag.
     */
    private fun updateTelemetryDisplay() {
        val localTag = when {
            sensorBlocked || heartRateSensor == null -> "MISSING"
            currentHeartRate <= 0 -> "MISSING"
            // No RMSSD exists on this hardware path; until the rig pushes a
            // verdict, an HR reading is honestly LOW CONF, never invented STEADY.
            else -> "LOW CONF"
        }
        val tag = rigSomaticTag ?: localTag
        val self = selfReportOverride?.let { " │ SELF: $it" } ?: ""
        tvBiometrics.text = "BIO: $tag$self"
        tvBiometrics.setTextColor(
            if (tag == "ELEVATED") 0xFFEF4444.toInt() else 0xFF059669.toInt()
        )
        // Clean mode shows pulse as what it measures (permitted by the wrist-confidence
        // ruling); NO BEAT is named, never invented. Sculptor-requested exception to
        // the enum-only glass default, 2026-12-27.
        tvHr.text = if (currentHeartRate > 0) "HR $currentHeartRate" else "HR NO BEAT"
    }

    /** Clean mode: transmission box hidden, face collapses to time + HR + basics. */
    private fun enterCleanMode() {
        boxIncomingMessage.visibility = View.GONE
        tvMsgsRestore.visibility = View.VISIBLE
        tvHr.visibility = View.VISIBLE
    }

    private fun exitCleanMode() {
        boxIncomingMessage.visibility = View.VISIBLE
        tvMsgsRestore.visibility = View.GONE
        tvHr.visibility = View.GONE
    }

    /** Free-text wrist -> rig message. POST /msg via RigClient; LAN only. */
    private fun showTxtDialog() {
        val input = EditText(this).apply {
            setTextColor(0xFF33FF66.toInt())
            setText("")
            textSize = 12f
            isSingleLine = true
        }
        AlertDialog.Builder(this)
            .setTitle("TXT -> RIG :8765")
            .setView(input)
            .setPositiveButton("SEND") { _, _ ->
                val text = input.text.toString().trim()
                if (text.isEmpty()) return@setPositiveButton
                client.sendMessage("COLIN_TXT", text) { result ->
                    runOnUiThread {
                        if (result.isSuccess) {
                            haptic.tap()
                            showStateCard("SENT", "TXT -> RIG", "COLIN · TXT", 0xFF33FF66.toInt())
                        } else {
                            haptic.errorPulse()
                            showStateCard("SEND FAIL", "NO BRIDGE?", "COLIN · TXT", 0xFFEF4444.toInt())
                        }
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun updateClockAndBattery() {
        val timeStr = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())
        val batLevel = getBatteryLevel()
        val batText = if (batLevel >= 0) "$batLevel%" else "--%"
        tvClock.text = "$timeStr // $batText"
        updateMessageAge()
    }

    /** Age gate: a transmission older than 10 min is named STALE, not TRANSMISSION. */
    private fun updateMessageAge() {
        if (lastReceivedTsMs <= 0L) return
        val stale = System.currentTimeMillis() - lastReceivedTsMs > 600_000L
        if (stale) {
            tvMsgHeader.text = "▲ STALE [$latestMessageTimestamp]"
            tvMsgHeader.setTextColor(0xFF6B7280.toInt())
        } else {
            tvMsgHeader.text = "▲ TRANSMISSION [$latestMessageTimestamp]"
            tvMsgHeader.setTextColor(0xFFFFB000.toInt())
        }
    }

    private fun getBatteryLevel(): Int {
        val filter = IntentFilter(Intent.ACTION_BATTERY_CHANGED)
        val status = registerReceiver(null, filter)
        val level = status?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = status?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        return if (level >= 0 && scale > 0) (level * 100) / scale else -1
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
