package dev.cameronpak.muser1

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.BroadcastReceiver
import android.content.IntentFilter
import android.app.TimePickerDialog
import android.media.RingtoneManager
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.os.Handler
import android.os.Looper
import android.view.WindowManager
import android.widget.TextView
import dev.cameronpak.muser1.pairing.PairingServer
import dev.cameronpak.muser1.transport.MuseConnection
import kotlinx.coroutines.*
import java.util.Calendar

class MainActivity : Activity() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val store get() = (application as MuseApp).store
    private var pairing: PairingServer? = null
    private var connection: MuseConnection? = null
    private var recorder: VoiceRecorder? = null
    private var connected = false
    private var recording = false
    private var sending = false
    private var pairingRequested = false
    private var pairingWindow: Job? = null
    private var reconnectJob: Job? = null
    private var reconnectAttempt = 0
    private var turnTimeout: Job? = null
    private var transcriptFetch: Job? = null
    private var controls: AlertDialog? = null
    private var clearDialog: AlertDialog? = null
    private var transcriptPending = false
    private val history = mutableListOf<ConversationTurn>()
    private var activeTurn: ConversationTurn? = null
    private var historyLoaded = false
    private var historyLoad: Job? = null
    private val hasConversation get() = history.isNotEmpty()
    private val historyStore get() = (application as MuseApp).displayHistory
    private val shake = ShakeDetector()
    private val sensors by lazy { getSystemService(SensorManager::class.java) }
    private val shakeListener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) {
            if (!historyLoaded || !hasConversation || recording || sending ||
                clearDialog?.isShowing == true || controls?.isShowing == true) {
                shake.reset()
                return
            }
            if (shake.sample(event.timestamp / 1_000_000, event.values[0], event.values[1], event.values[2]))
                confirmClearHistory()
        }
        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
    }
    private var turn = 0L
    private lateinit var speech: SpeechOutput
    private lateinit var screen: MuseScreen
    private lateinit var status: TextView
    private lateinit var message: TextView
    private lateinit var homeAssistant: HomeAssistant
    private var standByScreen: StandByScreen? = null
    private var inStandbyMode = false
    private val idleHandler = Handler(Looper.getMainLooper())
    private val idleRunnable = Runnable { enterStandbyMode() }
    private val idleTimeoutMs = 30_000L
    private var ultraDim = false
    private var speechActive = false
    private var activityResumed = false
    private val displayPreferences get() = getSharedPreferences("muse_display", MODE_PRIVATE)
    private val keepScreenOnEnabled get() = displayPreferences.getBoolean("keep_screen_on", false)
    private var consumeDimTap = false
    private var originalScreenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
    private val wakePreferences get() = getSharedPreferences("muse_wake", MODE_PRIVATE)
    private val wakeReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: android.content.Context?, intent: Intent?) {
            when (intent?.action) {
                WakeWordService.ACTION_TRIGGERED -> {
                    if (foreground === this@MainActivity && !recording && !sending) beginRecording()
                }
                WakeWordService.ACTION_PRIVACY_DISABLED -> {
                    wakePreferences.edit().putBoolean("enabled", false).apply()
                    standByScreen?.setWakeWordEnabled(false)
                    screen.setWakeWordEnabled(false)
                }
                WakeWordService.ACTION_UNAVAILABLE -> {
                    wakePreferences.edit().putBoolean("enabled", false).apply()
                    standByScreen?.setWakeWordEnabled(false)
                    screen.setWakeWordEnabled(false)
                    android.widget.Toast.makeText(this@MainActivity,
                        "On-device speech recognition is unavailable. No cloud fallback was used.",
                        android.widget.Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun refreshKeepScreenOn() {
        val keepOn = activityResumed && (keepScreenOnEnabled || recording || sending || speechActive)
        if (keepOn) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    private fun toggleKeepScreenOn() {
        val enabled = !keepScreenOnEnabled
        displayPreferences.edit().putBoolean("keep_screen_on", enabled).apply()
        refreshKeepScreenOn()
        android.widget.Toast.makeText(this,
            if (enabled) "Keep Screen On enabled while Muse is open." else "Normal screen timeout restored.",
            android.widget.Toast.LENGTH_SHORT).show()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        volumeControlStream = AudioManager.STREAM_MUSIC
        homeAssistant = HomeAssistant(this)
        val wakeFilter = IntentFilter().apply {
            addAction(WakeWordService.ACTION_TRIGGERED)
            addAction(WakeWordService.ACTION_UNAVAILABLE)
            addAction(WakeWordService.ACTION_PRIVACY_DISABLED)
        }
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(wakeReceiver, wakeFilter, android.content.Context.RECEIVER_NOT_EXPORTED)
        else registerReceiver(wakeReceiver, wakeFilter)
        screen = MuseScreen(this, ::beginRecording, ::finishRecording, ::showControls, ::confirmClearHistory, ::toggleWakeWord)
        screen.setWakeWordEnabled(wakePreferences.getBoolean("enabled", false))
        status = screen.status
        message = screen.message
        setContentView(screen)
        enterFullscreen()
        resetIdleTimer()
        speech = SpeechOutput(this) { state ->
            if (recording || sending) return@SpeechOutput
            updateStatus(state)
            speechActive = state == "MUSE IS SPEAKING"
            refreshKeepScreenOn()
            if (state in setOf("READY", "SPEECH FAILED", "SPEECH UNAVAILABLE", "VOICE NEEDS DOWNLOAD", "AUDIO BUSY"))
                resumeWakeWordIfEnabled()
        }
    }

    private fun loadHistory() {
        if (historyLoaded || historyLoad?.isActive == true) return
        historyLoad = scope.launch {
            try {
                history.addAll(historyStore.load())
                historyLoaded = true
                if (hasConversation) { renderConversation(); screen.jumpToLatest() }
                screen.setHistoryState(hasConversation, !recording && !sending)
            } catch (error: CancellationException) { throw error }
            catch (_: Exception) {
                updateStatus("HISTORY UNAVAILABLE")
                screen.showNotice("Couldn't open display history. Reopen Muse to try again.")
            }
        }
    }

    private fun resetIdleTimer() {
        idleHandler.removeCallbacks(idleRunnable)
        if (!inStandbyMode) {
            idleHandler.postDelayed(idleRunnable, idleTimeoutMs)
        }
    }

    private fun enterStandbyMode() {
        if (inStandbyMode) return
        inStandbyMode = true
        standByScreen = StandByScreen(
            this,
            homeAssistant,
            ::exitStandbyMode,
            ::showHaSignInDialog,
            ::controlHaEntity,
            ::showHaEntityPicker,
            ::toggleWakeWord,
            ::toggleUltraDim,
            ::showAlarmSettings
        )
        standByScreen?.setWakeWordEnabled(wakePreferences.getBoolean("enabled", false))
        setContentView(standByScreen)
        standByScreen?.updateHaUI()
        enterFullscreen()
    }

    private fun exitStandbyMode() {
        if (!inStandbyMode) return
        inStandbyMode = false
        standByScreen?.stopClock()
        standByScreen = null
        setContentView(screen)
        enterFullscreen()
        resetIdleTimer()
    }

    private fun showHaSignInDialog() {
        val dialogView = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(48, 32, 48, 32)
        }
        val urlInput = android.widget.EditText(this).apply {
            hint = "Home Assistant URL (e.g., http://192.168.1.100:8123)"
            setText(homeAssistant.url ?: "")
        }
        val tokenInput = android.widget.EditText(this).apply {
            hint = "Long-lived access token"
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
            setText(homeAssistant.token ?: "")
        }
        dialogView.addView(urlInput)
        dialogView.addView(tokenInput)

        AlertDialog.Builder(this)
            .setTitle("Sign in to Home Assistant")
            .setView(dialogView)
            .setPositiveButton("Sign In") { _, _ ->
                val url = urlInput.text.toString().trim()
                val token = tokenInput.text.toString().trim()
                if (url.isNotEmpty() && token.isNotEmpty()) {
                    val parsed = android.net.Uri.parse(url)
                    val scheme = parsed.scheme?.lowercase()
                    val host = parsed.host?.lowercase().orEmpty()
                    val isPrivateHost = host == "localhost" || host == "127.0.0.1" || host.startsWith("127.") || host.endsWith(".local") ||
                        host.startsWith("10.") || host.startsWith("192.168.") ||
                        (host.startsWith("172.") && host.split(".").getOrNull(1)?.toIntOrNull()?.let { it in 16..31 } == true)
                    if (scheme != "https" && !(scheme == "http" && isPrivateHost)) {
                        android.widget.Toast.makeText(this, "Use HTTPS, or HTTP only for a trusted local Home Assistant address.", android.widget.Toast.LENGTH_LONG).show()
                        return@setPositiveButton
                    }
                    homeAssistant.signIn(url, token)
                    homeAssistant.testConnection { result ->
                        runOnUiThread {
                            if (result.isSuccess) {
                                standByScreen?.updateHaUI()
                                android.widget.Toast.makeText(this, "Home Assistant connected", android.widget.Toast.LENGTH_SHORT).show()
                            } else {
                                android.widget.Toast.makeText(this, "Home Assistant connection failed: ${result.exceptionOrNull()?.message}", android.widget.Toast.LENGTH_LONG).show()
                            }
                        }
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun signInHa() {
        showHaSignInDialog()
    }

    private fun signOutHa() {
        homeAssistant.signOut()
        standByScreen?.updateHaUI()
    }

    private fun controlHaEntity(entityId: String, desiredOn: Boolean?) {
        homeAssistant.controlEntity(entityId, desiredOn) { result ->
            runOnUiThread {
                standByScreen?.commandFinished(entityId, result.isSuccess)
                if (result.isFailure) {
                    android.widget.Toast.makeText(
                        this,
                        result.exceptionOrNull()?.message ?: "Home Assistant command failed",
                        android.widget.Toast.LENGTH_LONG
                    ).show()
                }
            }
        }
    }

    private fun showHaEntityPicker() {
        if (!homeAssistant.isSignedIn) {
            showHaSignInDialog()
            return
        }
        homeAssistant.getStates { result ->
            runOnUiThread {
                val entities = result.getOrElse {
                    android.widget.Toast.makeText(
                        this,
                        "Couldn't load Home Assistant entities: ${it.message ?: "connection error"}",
                        android.widget.Toast.LENGTH_LONG
                    ).show()
                    return@runOnUiThread
                }
                if (entities.isEmpty()) {
                    android.widget.Toast.makeText(this, "No supported Home Assistant entities were found.", android.widget.Toast.LENGTH_LONG).show()
                    return@runOnUiThread
                }

                val availableIds = entities.mapTo(mutableSetOf()) { it.id }
                val selected = homeAssistant.selectedEntityIds.intersect(availableIds).toMutableSet()
                val root = android.widget.LinearLayout(this).apply {
                    orientation = android.widget.LinearLayout.VERTICAL
                    setPadding(24, 8, 24, 8)
                }
                val search = android.widget.EditText(this).apply {
                    hint = "Search devices and automations"
                    isSingleLine = true
                    setPadding(18, 8, 18, 8)
                }
                val list = android.widget.LinearLayout(this).apply {
                    orientation = android.widget.LinearLayout.VERTICAL
                }
                val scroll = android.widget.ScrollView(this).apply {
                    addView(list)
                }
                root.addView(search)
                root.addView(scroll, android.widget.LinearLayout.LayoutParams(
                    android.widget.LinearLayout.LayoutParams.MATCH_PARENT, (minOf(resources.displayMetrics.heightPixels * .55f, 520f * resources.displayMetrics.density)).toInt()
                ))

                fun renderOptions(query: String) {
                    list.removeAllViews()
                    val matches = entities.filter {
                        query.isBlank() || it.name.contains(query, true) || it.id.contains(query, true)
                    }
                    matches.forEach { entity ->
                        val checkbox = android.widget.CheckBox(this).apply {
                            text = "${entity.name}\n${entity.id} · ${entity.displayState}"
                            textSize = 14f
                            isChecked = entity.id in selected
                            setPadding(8, 10, 8, 10)
                            setOnCheckedChangeListener { _, checked ->
                                if (checked) selected.add(entity.id) else selected.remove(entity.id)
                            }
                        }
                        list.addView(checkbox)
                    }
                    if (matches.isEmpty()) {
                        list.addView(android.widget.TextView(this).apply {
                            text = "No matching entities"
                            setPadding(16, 24, 16, 24)
                        })
                    }
                }
                renderOptions("")
                search.addTextChangedListener(object : android.text.TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                    override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = renderOptions(s?.toString().orEmpty())
                    override fun afterTextChanged(s: android.text.Editable?) = Unit
                })

                val dialog = AlertDialog.Builder(this)
                    .setTitle("Choose Home controls")
                    .setMessage("Select the devices, scenes and automations to show on your Muse screen.")
                    .setView(root)
                    .setPositiveButton("Save", null)
                    .setNegativeButton("Cancel", null)
                    .create()
                dialog.setOnShowListener {
                    dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                        homeAssistant.saveSelectedEntities(selected)
                        dialog.dismiss()
                        standByScreen?.updateHaUI()
                    }
                }
                dialog.show()
            }
        }
    }

    private fun resumeWakeWordIfEnabled() {
        if (!wakePreferences.getBoolean("enabled", false) || recording || sending ||
            checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return
        idleHandler.postDelayed({
            if (foreground === this && !recording && !sending &&
                wakePreferences.getBoolean("enabled", false)) {
                try { WakeWordService.start(this) } catch (_: Exception) { }
            }
        }, 900L)
    }

    private fun toggleWakeWord() {
        val currentlyEnabled = wakePreferences.getBoolean("enabled", false)
        if (currentlyEnabled) {
            wakePreferences.edit().putBoolean("enabled", false).apply()
            WakeWordService.stop(this)
            standByScreen?.setWakeWordEnabled(false)
            screen.setWakeWordEnabled(false)
            android.widget.Toast.makeText(this, "Microphone privacy enabled · wake word stopped.", android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 3)
            return
        }
        wakePreferences.edit().putBoolean("enabled", true).apply()
        try {
            WakeWordService.start(this)
            standByScreen?.setWakeWordEnabled(true)
            screen.setWakeWordEnabled(true)
            android.widget.Toast.makeText(this, "Hey Muse · on-device listening enabled.", android.widget.Toast.LENGTH_SHORT).show()
        } catch (_: Exception) {
            wakePreferences.edit().putBoolean("enabled", false).apply()
            android.widget.Toast.makeText(this, "Couldn't start on-device wake word.", android.widget.Toast.LENGTH_LONG).show()
        }
    }

    private fun toggleUltraDim() {
        if (ultraDim) { restoreScreenBrightness(); return }
        originalScreenBrightness = window.attributes.screenBrightness
        ultraDim = true
        window.attributes = window.attributes.apply { screenBrightness = 0.01f }
        android.widget.Toast.makeText(this, "Ultra-dim · tap anywhere to restore brightness.", android.widget.Toast.LENGTH_SHORT).show()
    }

    private fun restoreScreenBrightness() {
        if (!ultraDim) return
        ultraDim = false
        window.attributes = window.attributes.apply { screenBrightness = originalScreenBrightness }
        originalScreenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
    }

    private fun showAlarmSettings() {
        val dayNames = arrayOf("Sunday", "Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday")
        val dayValues = (Calendar.SUNDAY..Calendar.SATURDAY).toList()
        val days = MuseAlarm.days(this).toMutableSet()
        val items = arrayOf(
            "Time · %02d:%02d".format(MuseAlarm.hour(this), MuseAlarm.minute(this)),
            "Repeat · " + if (days.isEmpty()) "Once" else dayValues.filter { it in days }.joinToString(", ") { dayNames[it - 1].take(3) },
            "Alarm sound · choose ringtone",
            "Choose custom audio file",
            if (MuseAlarm.enabled(this)) "Turn alarm off" else "Enable alarm"
        )
        AlertDialog.Builder(this).setTitle("Morning alarm")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> TimePickerDialog(this, { _, hour, minute ->
                        MuseAlarm.saveTime(this, hour, minute)
                        showAlarmSettings()
                    }, MuseAlarm.hour(this), MuseAlarm.minute(this), android.text.format.DateFormat.is24HourFormat(this)).show()
                    1 -> {
                        val checked = BooleanArray(7) { dayValues[it] in days }
                        AlertDialog.Builder(this).setTitle("Repeat on")
                            .setMultiChoiceItems(dayNames, checked) { _, index, value ->
                                if (value) days.add(dayValues[index]) else days.remove(dayValues[index])
                            }
                            .setPositiveButton("Save") { _, _ ->
                                MuseAlarm.saveDays(this, days)
                                showAlarmSettings()
                            }.setNegativeButton("Cancel", null).show()
                    }
                    2 -> {
                        val pick = Intent(RingtoneManager.ACTION_RINGTONE_PICKER).apply {
                            putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_ALARM)
                            putExtra(RingtoneManager.EXTRA_RINGTONE_TITLE, "Choose Muse alarm sound")
                            putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT, true)
                            putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, false)
                            MuseAlarm.sound(this@MainActivity)?.let {
                                putExtra(RingtoneManager.EXTRA_RINGTONE_EXISTING_URI, android.net.Uri.parse(it))
                            }
                        }
                        startActivityForResult(pick, 44)
                    }
                    3 -> {
                        val pick = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                            addCategory(Intent.CATEGORY_OPENABLE)
                            type = "audio/*"
                        }
                        startActivityForResult(pick, 45)
                    }
                    4 -> {
                        val enabling = !MuseAlarm.enabled(this)
                        if (enabling && Build.VERSION.SDK_INT >= 33 &&
                            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 4)
                            return@setItems
                        }
                        val alarmManager = getSystemService(android.app.AlarmManager::class.java)
                        if (enabling && Build.VERSION.SDK_INT >= 31 && !alarmManager.canScheduleExactAlarms()) {
                            val permissionIntent = Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                                android.net.Uri.parse("package:$packageName"))
                            startActivity(permissionIntent)
                            android.widget.Toast.makeText(this, "Allow exact alarms, then return and enable the alarm.", android.widget.Toast.LENGTH_LONG).show()
                        } else {
                            MuseAlarm.setEnabled(this, enabling)
                            showAlarmSettings()
                        }
                    }
                }
            }.setNegativeButton("Done", null).show()
    }

    @Deprecated("Ringtone picker result")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 44 && resultCode == RESULT_OK) {
            val uri = data?.getParcelableExtra<android.net.Uri>(RingtoneManager.EXTRA_RINGTONE_PICKED_URI)
            MuseAlarm.saveSound(this, uri?.toString())
            showAlarmSettings()
        } else if (requestCode == 45 && resultCode == RESULT_OK) {
            data?.data?.let { uri ->
                try {
                    contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    MuseAlarm.saveSound(this, uri.toString())
                } catch (_: Exception) {
                    android.widget.Toast.makeText(this, "Couldn't keep access to that audio file.", android.widget.Toast.LENGTH_LONG).show()
                }
            }
            showAlarmSettings()
        }
    }

    private fun enterFullscreen() {
        if (Build.VERSION.SDK_INT >= 30) {
            window.insetsController?.apply {
                systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                hide(WindowInsets.Type.systemBars())
            }
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) enterFullscreen()
    }

    override fun dispatchTouchEvent(ev: android.view.MotionEvent?): Boolean {
        if (ultraDim && ev?.actionMasked == android.view.MotionEvent.ACTION_DOWN) {
            restoreScreenBrightness()
            consumeDimTap = true
            return true
        }
        if (consumeDimTap) {
            if (ev?.actionMasked == android.view.MotionEvent.ACTION_UP ||
                ev?.actionMasked == android.view.MotionEvent.ACTION_CANCEL) consumeDimTap = false
            return true
        }
        resetIdleTimer()
        return super.dispatchTouchEvent(ev)
    }

    private fun updateStatus(value: String) {
        screen.setState(value)
        screen.setHistoryState(hasConversation, historyLoaded && !recording && !sending)
    }

    private fun confirmClearHistory() {
        if (!historyLoaded || !hasConversation || recording || sending ||
            controls?.isShowing == true || clearDialog?.isShowing == true) return
        clearDialog = AlertDialog.Builder(this)
            .setTitle("Clear display history?")
            .setMessage("This clears only this phone's display history. Your conversation remains in Meta Muse, and Muse still remembers earlier turns.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Clear") { _, _ ->
                if (recording || sending) return@setPositiveButton
                speech.stop()
                transcriptFetch?.cancel()
                transcriptPending = false
                turn++
                activeTurn = null
                history.clear()
                historyStore.save(history)
                screen.message.text = ""
                screen.showIdle()
                screen.setHistoryState(false, false)
            }
            .show()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun showControls() {
        if (recording || controls?.isShowing == true || clearDialog?.isShowing == true) return
        resetIdleTimer()
        val paired = store.credentials() != null
        val menuItems = mutableListOf<String>()
        val menuActions = mutableListOf<() -> Unit>()
        fun addItem(label: String, action: () -> Unit) {
            menuItems.add(label)
            menuActions.add(action)
        }
        addItem("Muse account & connection") { showMuseConnectionSettings() }
        addItem(if (paired) "Reconnect to Muse" else "Pair with Muse") {
            if (paired) reconnectMuse() else startPairing()
        }
        addItem("Android settings") { startActivity(Intent(Settings.ACTION_SETTINGS)) }
        addItem("Return to idle") { screen.showIdle() }
        addItem("Show conversation") { if (hasConversation) renderConversation() }
        addItem("Exit to launcher") { openHomeSettings() }
        addItem(if (homeAssistant.isSignedIn) "Choose Home Assistant controls" else "Connect Home Assistant") {
            if (homeAssistant.isSignedIn) showHaEntityPicker() else signInHa()
        }
        if (homeAssistant.isSignedIn) addItem("Disconnect Home Assistant") { signOutHa() }
        addItem(if (wakePreferences.getBoolean("enabled", false)) "Disable Hey Muse · Privacy" else "Enable Hey Muse · On-device") { toggleWakeWord() }
        addItem("Ultra-dim screen") { toggleUltraDim() }
        addItem("Morning alarm") { showAlarmSettings() }
        addItem(if (keepScreenOnEnabled) "Allow screen to turn off" else "Keep screen on while Muse is open") { toggleKeepScreenOn() }
        controls = AlertDialog.Builder(this)
            .setTitle("Device controls")
            .setItems(menuItems.toTypedArray()) { _, item -> menuActions.getOrNull(item)?.invoke() }
            .setNegativeButton("Back to Muse", null)
            .show()
    }

    private fun showMuseConnectionSettings() {
        val token = store.sdkToken()
        val paired = store.credentials() != null
        val state = when {
            connected -> "Connected"
            paired -> "Pairing saved · connection offline"
            else -> "Not paired"
        }
        val tokenState = if (token == null) "Not added" else "Saved securely · ••••${token.takeLast(4)}"
        val options = arrayOf(
            "Paste or replace SDK token",
            if (paired) "Repair / re-pair Muse" else "Pair with Muse",
            "Reconnect now",
            "Forget SDK token and pairing"
        )
        AlertDialog.Builder(this)
            .setTitle("Muse connection")
            .setMessage("Connection: $state\nSDK token: $tokenState\n\nYour token is encrypted with Android Keystore and never included in the APK.")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> showSdkTokenDialog()
                    1 -> if (paired) repairMuseConnection() else startPairing()
                    2 -> reconnectMuse()
                    3 -> confirmForgetMuseSetup()
                }
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun showSdkTokenDialog(afterSave: (() -> Unit)? = null) {
        val input = android.widget.EditText(this).apply {
            hint = "mgst_…"
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
            setSingleLine(true)
            filters = arrayOf(android.text.InputFilter.LengthFilter(128))
            textSize = 16f
        }
        val pasteButton = android.widget.Button(this).apply {
            text = "Paste from clipboard"
            setOnClickListener {
                val clip = getSystemService(android.content.ClipboardManager::class.java).primaryClip
                val value = clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this@MainActivity)?.toString()
                if (!value.isNullOrBlank()) input.setText(value.trim())
                else android.widget.Toast.makeText(this@MainActivity, "Clipboard is empty.", android.widget.Toast.LENGTH_SHORT).show()
            }
        }
        val content = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(dp(22), dp(8), dp(22), dp(4))
            addView(input, android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.MATCH_PARENT, dp(54)))
            addView(pasteButton, android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.MATCH_PARENT, dp(48)).apply { topMargin = dp(8) })
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("Muse SDK token")
            .setMessage("Paste the 48-character token from gadgets.muse.ai → Account → SDK tokens. It is stored locally in encrypted app-private storage.")
            .setView(content)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save securely", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val value = input.text?.toString()?.trim().orEmpty()
                try {
                    val previous = store.sdkToken()
                    store.saveSdkToken(value)
                    if (previous != null && previous != value && store.credentials() != null) {
                        disconnect()
                        store.clearPairing()
                    }
                    dialog.dismiss()
                    android.widget.Toast.makeText(this, "SDK token saved securely.", android.widget.Toast.LENGTH_SHORT).show()
                    afterSave?.invoke()
                } catch (_: IllegalArgumentException) {
                    input.error = "That does not look like a valid Muse SDK token."
                } catch (_: Exception) {
                    input.error = "Couldn't save the token securely."
                }
            }
        }
        dialog.show()
    }

    private fun reconnectMuse() {
        if (recording || sending) {
            android.widget.Toast.makeText(this, "Finish the current voice note before reconnecting.", android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        if (store.credentials() == null) { startPairing(); return }
        disconnect()
        connect()
    }

    private fun repairMuseConnection() {
        if (recording || sending) {
            android.widget.Toast.makeText(this, "Finish the current voice note before repairing Muse.", android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        if (store.sdkToken() == null) {
            showSdkTokenDialog { repairMuseConnection() }
            return
        }
        disconnect()
        pairingWindow?.cancel()
        pairing?.close()
        pairing = null
        try {
            store.clearPairing()
            startPairing()
        } catch (_: Exception) {
            updateStatus("SECURE STORAGE ERROR")
            screen.showNotice("Couldn't reset the saved Muse pairing.")
        }
    }

    private fun confirmForgetMuseSetup() {
        AlertDialog.Builder(this)
            .setTitle("Forget Muse setup?")
            .setMessage("This removes the saved SDK token and device credentials from this phone. Your Muse account and conversations are not deleted. You will need to paste an SDK token and pair again.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Forget setup") { _, _ ->
                disconnect()
                pairingWindow?.cancel()
                pairing?.close()
                pairing = null
                try {
                    store.clearMuseSetup()
                    updateStatus("NOT PAIRED")
                    screen.showNotice("Muse setup cleared. Add your SDK token to pair again.")
                } catch (_: Exception) {
                    updateStatus("SECURE STORAGE ERROR")
                    screen.showNotice("Couldn't clear the saved Muse setup.")
                }
            }
            .show()
    }

    // Leave the Muse home screen: let the user pick another launcher as the
    // default Home app. Muse stays installed so pairing is preserved.
    private fun openHomeSettings() {
        try {
            startActivity(Intent(Settings.ACTION_HOME_SETTINGS))
        } catch (_: ActivityNotFoundException) {
            startActivity(Intent(Settings.ACTION_SETTINGS))
        }
    }

    private fun renderConversation() {
        screen.showConversation(history, transcriptPending)
        screen.setHistoryState(hasConversation, historyLoaded && !recording && !sending)
    }

    private fun receiveReply(id: String, text: String, done: Boolean) {
        val current = activeTurn ?: return
        current.replies[id] = if (done && text.isNotEmpty()) text else current.replies.getOrDefault(id, "") + text
        historyStore.save(history)
        renderConversation()
        if (done) {
            sending = false; turnTimeout?.cancel(); updateStatus("REPLY RECEIVED")
            speech.speak(current.replies.getValue(id))
        }
    }

    private fun receiveTranscript(text: String) {
        val current = activeTurn ?: return
        current.user = text
        transcriptPending = false
        transcriptFetch?.cancel()
        historyStore.save(history)
        renderConversation()
    }

    override fun onResume() {
        super.onResume()
        activityResumed = true
        foreground = this
        refreshKeepScreenOn()
        loadHistory()
        shake.reset()
        sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.let {
            sensors.registerListener(shakeListener, it, SensorManager.SENSOR_DELAY_UI)
        }
        resetIdleTimer()
        refreshKeepScreenOn()
        if (wakePreferences.getBoolean("enabled", false) &&
            checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            try { WakeWordService.start(this) } catch (_: Exception) { }
        }
        try {
            store.importPendingToken()
            if (store.credentials() == null) {
                updateStatus("NOT PAIRED")
                if (hasConversation) renderConversation()
                else screen.showNotice(if (store.sdkToken() == null) "SDK token needed.\nThen pair with Muse on your phone."
                    else "Hold the empty background, choose Pair with Muse, then add a gadget on your phone.")
                if (pairingRequested && getSystemService(android.bluetooth.BluetoothManager::class.java).adapter.isEnabled) startPairing()
            } else if (connection == null) connect()
        } catch (_: Exception) { updateStatus("SECURE STORAGE ERROR"); screen.showNotice("Couldn't open the device credentials.") }
    }

    private fun startPairing() {
        if (store.sdkToken() == null) { showSdkTokenDialog { startPairing() }; return }
        if (store.credentials() != null) { connect(); return }
        pairingRequested = true
        val needed = arrayOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_ADVERTISE)
            .filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (needed.isNotEmpty()) { requestPermissions(needed.toTypedArray(), 2); return }
        if (!getSystemService(android.bluetooth.BluetoothManager::class.java).adapter.isEnabled) {
            updateStatus("TURN ON BLUETOOTH"); startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)); return
        }
        pairingWindow?.cancel()
        pairing?.close()
        pairing = PairingServer(this, store.identity, store::sdkToken, { credentials ->
            try { store.save(credentials); runOnUiThread { connect() }; true } catch (_: Exception) { false }
        }, { value -> runOnUiThread { updateStatus(value.replace('_', ' ').uppercase()) } })
        if (pairing!!.start()) {
            pairingRequested = false
            screen.showNotice("In Muse on your phone, add a gadget.\n\nChoose ${store.identity.bleName}.\n\nThis phone uses its current Wi-Fi connection.")
            pairingWindow = scope.launch { delay(120_000); if (store.credentials() == null) { pairing?.close(); pairing = null; updateStatus("PAIRING CLOSED") } }
        }
    }

    private fun connect() {
        if (connection != null) return
        val credentials = store.credentials() ?: return
        lateinit var current: MuseConnection
        current = MuseConnection(credentials, store.sdkToken(), store::save,
            { value -> runOnUiThread {
                if (connection !== current) return@runOnUiThread
                updateStatus(value.uppercase())
                if (value == "Disconnected" || value == "Connection lost") {
                    connected = false
                    transcriptFetch?.cancel()
                    transcriptPending = false
                    if (hasConversation && !recording) renderConversation()
                }
                if (value == "Connection lost" && connection === current) {
                    connection = null
                    scheduleMuseReconnect()
                }
            } },
            { id, text, done -> runOnUiThread {
                if (connection !== current || recording) return@runOnUiThread
                receiveReply(id, text, done)
            } },
            { text -> runOnUiThread {
                if (connection !== current || recording) return@runOnUiThread
                receiveTranscript(text)
            } })
        connection = current
        scope.launch {
            try {
                withContext(Dispatchers.IO) { current.connect() }
                if (connection !== current) return@launch
                connected = true
                updateStatus("READY")
                if (hasConversation) renderConversation() else screen.showIdle()
            } catch (_: Exception) {
                if (connection === current) {
                    connection = null
                    connected = false
                    updateStatus("CONNECTION FAILED")
                    screen.showNotice("Couldn't connect to Muse.\n\nI'll retry automatically while Muse Phone is open.")
                    scheduleMuseReconnect()
                }
            }
        }
    }

    /** Reconnect with bounded exponential backoff, matching the upstream gadget service's recovery model. */
    private fun scheduleMuseReconnect() {
        if (!activityResumed || recording || sending || store.credentials() == null) return
        if (reconnectJob?.isActive == true) return
        reconnectJob = scope.launch {
            while (isActive && activityResumed && !connected && connection == null && store.credentials() != null) {
                val waitSeconds = 1L shl reconnectAttempt.coerceAtMost(5)
                reconnectAttempt = (reconnectAttempt + 1).coerceAtMost(6)
                updateStatus("RECONNECTING")
                delay(waitSeconds * 1_000L)
                if (!activityResumed || connection != null) break
                connect()
                var checks = 0
                while (isActive && checks < 240 && !connected && connection != null && activityResumed) {
                    delay(250L)
                    checks++
                }
                if (connected) {
                    reconnectAttempt = 0
                    break
                }
                if (connection != null && !connected) {
                    val stale = connection
                    connection = null
                    stale?.close()
                }
            }
            reconnectJob = null
        }
    }

    private fun beginRecording() {
        if (!historyLoaded || recording || controls?.isShowing == true || clearDialog?.isShowing == true) return
        if (!connected || sending) {
            if (!connected) screen.showNotice(if (store.credentials() == null) "Pair this phone with Muse on your other phone first."
                else "Not connected.\nHold the empty background to reconnect.")
            resumeWakeWordIfEnabled()
            return
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            updateStatus("MICROPHONE PERMISSION NEEDED")
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1)
            return
        }
        if (wakePreferences.getBoolean("enabled", false)) WakeWordService.stop(this)
        speech.stop()
        lateinit var capture: VoiceRecorder
        capture = VoiceRecorder({ runOnUiThread {
            if (recorder === capture) recordingLimitReached()
        } }, { runOnUiThread {
            if (recorder === capture) { finishRecording(false); updateStatus("MICROPHONE ERROR") }
        } })
        recorder = capture
        try {
            capture.start(); recording = true
            transcriptFetch?.cancel()
            transcriptPending = false
            turn++
            refreshKeepScreenOn()
            updateStatus("LISTENING")
            screen.showRecording(history)
        } catch (_: Exception) {
            recorder = null
            updateStatus("MICROPHONE UNAVAILABLE")
            resumeWakeWordIfEnabled()
        }
    }

    internal val hasPlayback get() = speech.hasPlayback

    private fun recordingLimitReached() {
        // Character/button recording auto-submits at the 20-second cap.
        finishRecording(true)
    }

    private fun finishRecording(send: Boolean) {
        if (!recording) return
        recording = false
        val wav = recorder?.finish()
        recorder = null
        refreshKeepScreenOn()
        if (!send || wav == null) {
            if (hasConversation) renderConversation() else screen.showIdle()
            updateStatus(if (send) "HOLD A LITTLE LONGER" else "READY")
            resumeWakeWordIfEnabled()
            return
        }
        refreshKeepScreenOn()
        screen.markVoiceUsed()
        startVoiceTurn()
        val current = connection
        val thisTurn = turn
        scope.launch {
            try {
                val userId = withContext(Dispatchers.IO) { checkNotNull(current).sendVoice(wav) }
                if (connection === current && turn == thisTurn && transcriptPending) fetchTranscript(current!!, userId, thisTurn)
            }
            catch (_: Exception) {
                currentCoroutineContext().ensureActive()
                if (connection === current && turn == thisTurn) {
                    sending = false
                    transcriptPending = false
                    refreshKeepScreenOn()
                    updateStatus("SEND FAILED")
                    screen.showNotice("Couldn't send. Hold the empty background to reconnect.")
                    resumeWakeWordIfEnabled()
                }
            }
        }
        turnTimeout?.cancel()
        turnTimeout = scope.launch {
            delay(300_000)
            if (sending) {
                sending = false
                disconnect()
                updateStatus("REPLY TIMED OUT")
                resumeWakeWordIfEnabled()
            }
        }
    }

    private fun startVoiceTurn() {
        activeTurn = ConversationTurn().also { history.add(it) }
        sending = true; transcriptPending = true
        historyStore.save(history)
        screen.jumpToLatest()
        renderConversation(); updateStatus("SENDING VOICE NOTE")
    }

    private fun fetchTranscript(current: MuseConnection, userId: String?, thisTurn: Long) {
        transcriptFetch = scope.launch {
            // History may be forbidden while live STT still arrives. Bound both paths together.
            withTimeoutOrNull(30_000) {
                var pollHistory = userId != null
                repeat(15) {
                    val text = if (pollHistory) {
                        try { withContext(Dispatchers.IO) { current.userTranscript(userId!!) } }
                        catch (_: Exception) {
                            currentCoroutineContext().ensureActive()
                            pollHistory = false
                            null
                        }
                    } else null
                    if (connection !== current || recording || turn != thisTurn) return@withTimeoutOrNull
                    if (!text.isNullOrBlank()) {
                        receiveTranscript(text); return@withTimeoutOrNull
                    }
                    delay(2_000)
                }
            }
            if (connection === current && !recording && turn == thisTurn && transcriptPending) {
                transcriptPending = false
                renderConversation()
            }
        }
    }

    private fun disconnect() {
        reconnectJob?.cancel()
        reconnectJob = null
        reconnectAttempt = 0
        connected = false; sending = false; turnTimeout?.cancel(); transcriptFetch?.cancel()
        transcriptPending = false
        if (hasConversation && !recording) renderConversation()
        refreshKeepScreenOn(); connection?.close(); connection = null
    }
    override fun onPause() {
        screen.hideVolume()
        if (ultraDim) restoreScreenBrightness()
        activityResumed = false
        refreshKeepScreenOn()
        if (foreground === this) foreground = null
        super.onPause()
    }
    override fun onStop() {
        sensors.unregisterListener(shakeListener)
        shake.reset()
        clearDialog?.dismiss()
        controls?.dismiss(); finishRecording(false); speech.stop(); pairing?.close(); pairing = null; disconnect()
        scope.coroutineContext.cancelChildren()
        super.onStop()
    }
    override fun onDestroy() {
        idleHandler.removeCallbacks(idleRunnable)
        try { unregisterReceiver(wakeReceiver) } catch (_: Exception) { }
        if (ultraDim) restoreScreenBrightness()
        speech.close()
        scope.cancel()
        super.onDestroy()
    }
    override fun onRequestPermissionsResult(code: Int, permissions: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(code, permissions, results)
        when (code) {
            1 -> {
                if (results.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
                    updateStatus("READY")
                    screen.showNotice("Microphone enabled.\n\nHold the orange button or Muse character to start talking.")
                    resumeWakeWordIfEnabled()
                } else {
                    updateStatus("MICROPHONE PERMISSION DENIED")
                    screen.showNotice("Microphone access is required for voice notes. Enable it in Android app permissions, then try again.")
                }
            }
            4 -> {
                if (results.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
                    val alarmManager = getSystemService(android.app.AlarmManager::class.java)
                    if (Build.VERSION.SDK_INT >= 31 && !alarmManager.canScheduleExactAlarms()) {
                        startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                            android.net.Uri.parse("package:$packageName")))
                        android.widget.Toast.makeText(this, "Allow exact alarms, then return and enable your morning alarm.", android.widget.Toast.LENGTH_LONG).show()
                    } else {
                        MuseAlarm.setEnabled(this, true)
                        showAlarmSettings()
                    }
                } else {
                    android.widget.Toast.makeText(this, "Notifications are needed to deliver the morning alarm.", android.widget.Toast.LENGTH_LONG).show()
                }
            }
            3 -> {
                if (results.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
                    wakePreferences.edit().putBoolean("enabled", true).apply()
                    try {
                        WakeWordService.start(this)
                        standByScreen?.setWakeWordEnabled(true)
                        screen.setWakeWordEnabled(true)
                        android.widget.Toast.makeText(this, "Hey Muse is listening locally on this phone.", android.widget.Toast.LENGTH_SHORT).show()
                    } catch (_: Exception) {
                        wakePreferences.edit().putBoolean("enabled", false).apply()
                        android.widget.Toast.makeText(this, "Couldn't start on-device wake word.", android.widget.Toast.LENGTH_LONG).show()
                    }
                } else {
                    wakePreferences.edit().putBoolean("enabled", false).apply()
                    screen.setWakeWordEnabled(false)
                    android.widget.Toast.makeText(this, "Microphone permission is required for Hey Muse.", android.widget.Toast.LENGTH_LONG).show()
                }
            }
            2 -> {
                if (results.isNotEmpty() && results.all { it == PackageManager.PERMISSION_GRANTED }) startPairing()
                else {
                    pairingRequested = false
                    updateStatus("BLUETOOTH PERMISSION DENIED")
                    screen.showNotice("Bluetooth permissions are required to pair this phone with Muse. Enable them in Android app permissions.")
                }
            }
        }
    }

    companion object {
        internal var foreground: MainActivity? = null
            private set
    }
}
