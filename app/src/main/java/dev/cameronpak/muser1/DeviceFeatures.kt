package dev.cameronpak.muser1

import android.app.*
import android.animation.ValueAnimator
import android.content.*
import android.content.pm.ServiceInfo
import android.media.Ringtone
import android.media.RingtoneManager
import android.os.*
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.view.Gravity
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import java.util.Calendar

/**
 * Fully on-device wake phrase listener. It deliberately uses Android's on-device
 * recognizer only; there is no network recognizer fallback.
 */
class WakeWordService : Service() {
    private var recognizer: SpeechRecognizer? = null
    private val handler = Handler(Looper.getMainLooper())
    private var listening = false
    private var requestInFlight = false
    private val restart = Runnable { startRecognition() }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            isStopped = true
            getSharedPreferences("muse_wake", MODE_PRIVATE).edit().putBoolean("enabled", false).apply()
            sendBroadcast(Intent(ACTION_PRIVACY_DISABLED).setPackage(packageName))
            stopSelf()
            return START_NOT_STICKY
        }
        createChannel()
        val stopIntent = PendingIntent.getService(this, NOTIFICATION_ID + 1,
            Intent(this, WakeWordService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val notification = Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("Muse · On-device wake word")
            .setContentText("Listening locally for “Hey Muse”")
            .setOngoing(true)
            .setCategory(Notification.CATEGORY_SERVICE)
            .addAction(Notification.Action.Builder(android.R.drawable.ic_lock_silent_mode, "Turn mic off", stopIntent).build())
            .build()
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } else startForeground(NOTIFICATION_ID, notification)

        if (Build.VERSION.SDK_INT < 31 || !SpeechRecognizer.isOnDeviceRecognitionAvailable(this)) {
            sendBroadcast(Intent(ACTION_UNAVAILABLE).setPackage(packageName))
            stopSelf()
            return START_NOT_STICKY
        }
        if (recognizer == null || !requestInFlight) startRecognition()
        return START_STICKY
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel(CHANNEL, "Muse wake word", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun startRecognition() {
        if (!isActive || Build.VERSION.SDK_INT < 31 || requestInFlight) return
        try {
            if (recognizer == null) {
                recognizer = SpeechRecognizer.createOnDeviceSpeechRecognizer(this).also { speech ->
                    speech.setRecognitionListener(object : RecognitionListener {
                        override fun onReadyForSpeech(params: Bundle?) { listening = true; requestInFlight = true }
                        override fun onBeginningOfSpeech() = Unit
                        override fun onRmsChanged(rmsdB: Float) = Unit
                        override fun onBufferReceived(buffer: ByteArray?) = Unit
                        override fun onEndOfSpeech() { listening = false }
                        override fun onError(error: Int) {
                            listening = false
                            requestInFlight = false
                            if (error == SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE) {
                                sendBroadcast(Intent(ACTION_UNAVAILABLE).setPackage(packageName))
                                stopSelf()
                            } else if (isActive) handler.postDelayed(restart, 700L)
                        }
                        override fun onResults(results: Bundle?) {
                            listening = false
                            requestInFlight = false
                            val phrases = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
                            if (phrases.any { it.lowercase().replace(Regex("[^a-z ]"), " ").contains(Regex("\\bhey\\s+muse\\b")) }) {
                                triggerWakeWord()
                            } else if (isActive) handler.postDelayed(restart, 250L)
                        }
                        override fun onPartialResults(partialResults: Bundle?) {
                            val phrases = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
                            if (phrases.any { it.lowercase().replace(Regex("[^a-z ]"), " ").contains(Regex("\\bhey\\s+muse\\b")) }) {
                                triggerWakeWord()
                            }
                        }
                        override fun onEvent(eventType: Int, params: Bundle?) = Unit
                    })
                }
            }
            val request = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-US")
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
                putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, packageName)
            }
            requestInFlight = true
            recognizer?.startListening(request)
        } catch (_: Exception) {
            requestInFlight = false
            sendBroadcast(Intent(ACTION_UNAVAILABLE).setPackage(packageName))
            stopSelf()
        }
    }

    private fun triggerWakeWord() {
        if (!isActive) return
        isStopped = true
        handler.removeCallbacksAndMessages(null)
        try { recognizer?.cancel() } catch (_: Exception) { }
        recognizer?.destroy()
        recognizer = null
        sendBroadcast(Intent(ACTION_TRIGGERED).setPackage(packageName))
        stopSelf()
    }

    private val isActive get() = !isFinishing && !isStopped
    private var isFinishing = false
    private var isStopped = false

    override fun onDestroy() {
        isFinishing = true
        isStopped = true
        handler.removeCallbacksAndMessages(null)
        recognizer?.destroy()
        recognizer = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?) = null

    companion object {
        const val ACTION_TRIGGERED = "dev.cameronpak.muser1.WAKE_TRIGGERED"
        const val ACTION_UNAVAILABLE = "dev.cameronpak.muser1.WAKE_UNAVAILABLE"
        const val ACTION_PRIVACY_DISABLED = "dev.cameronpak.muser1.WAKE_PRIVACY_DISABLED"
        const val ACTION_STOP = "dev.cameronpak.muser1.WAKE_STOP"
        private const val CHANNEL = "muse_wake_word"
        private const val NOTIFICATION_ID = 712

        fun start(context: Context) {
            val intent = Intent(context, WakeWordService::class.java)
            if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(intent) else context.startService(intent)
        }
        fun stop(context: Context) {
            context.stopService(Intent(context, WakeWordService::class.java))
        }
    }
}

/** Alarm scheduling is local and uses Android's alarm-clock mechanism. */
object MuseAlarm {
    private const val PREFS = "muse_alarm"
    private const val REQUEST = 811
    const val ACTION_RING = "dev.cameronpak.muser1.ALARM_RING"

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun enabled(context: Context) = prefs(context).getBoolean("enabled", false)
    fun hour(context: Context) = prefs(context).getInt("hour", 7)
    fun minute(context: Context) = prefs(context).getInt("minute", 0)
    fun days(context: Context): Set<Int> = prefs(context).getString("days", "")!!.split(",").mapNotNull { it.toIntOrNull() }.toSet()
    fun sound(context: Context): String? = prefs(context).getString("sound", null)

    fun saveTime(context: Context, hour: Int, minute: Int) {
        prefs(context).edit().putInt("hour", hour).putInt("minute", minute).apply()
        schedule(context)
    }
    fun saveDays(context: Context, days: Set<Int>) {
        prefs(context).edit().putString("days", days.sorted().joinToString(",")).apply()
        schedule(context)
    }
    fun saveSound(context: Context, uri: String?) {
        prefs(context).edit().putString("sound", uri).apply()
    }
    fun setEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean("enabled", enabled).apply()
        schedule(context)
    }

    fun schedule(context: Context) {
        val manager = context.getSystemService(AlarmManager::class.java)
        val alarmIntent = Intent(context, MuseAlarmReceiver::class.java).setAction(ACTION_RING)
        val pending = PendingIntent.getBroadcast(context, REQUEST, alarmIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        if (!enabled(context)) {
            manager.cancel(pending)
            return
        }
        if (Build.VERSION.SDK_INT >= 31 && !manager.canScheduleExactAlarms()) return
        val now = Calendar.getInstance()
        val next = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, hour(context))
            set(Calendar.MINUTE, minute(context))
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val selectedDays = days(context)
        if (selectedDays.isEmpty()) {
            if (!next.after(now)) next.add(Calendar.DAY_OF_YEAR, 1)
        } else {
            var found = false
            for (offset in 0..7) {
                val candidate = (next.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, offset) }
                if (candidate.get(Calendar.DAY_OF_WEEK) in selectedDays && candidate.after(now)) {
                    next.timeInMillis = candidate.timeInMillis
                    found = true
                    break
                }
            }
            if (!found) next.add(Calendar.DAY_OF_YEAR, 7)
        }
        val show = PendingIntent.getActivity(context, REQUEST + 1,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        manager.setAlarmClock(AlarmManager.AlarmClockInfo(next.timeInMillis, show), pending)
    }

    fun snooze(context: Context, minutes: Int = 5) {
        val intent = Intent(context, MuseAlarmReceiver::class.java).setAction(ACTION_RING).putExtra("snooze", true)
        val pending = PendingIntent.getBroadcast(context, REQUEST + 2, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val trigger = System.currentTimeMillis() + minutes * 60_000L
        context.getSystemService(AlarmManager::class.java).setAlarmClock(AlarmManager.AlarmClockInfo(trigger, pending), pending)
    }
}

class MuseAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.getBooleanExtra("snooze", false) != true) {
            if (MuseAlarm.days(context).isEmpty()) MuseAlarm.setEnabled(context, false)
            else MuseAlarm.schedule(context)
        }
        val channelId = "muse_morning_alarm"
        val manager = context.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel(channelId, "Morning alarm", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Muse morning alarm"
                setSound(null, null)
                enableVibration(true)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
            manager.createNotificationChannel(channel)
        }
        val open = Intent(context, MuseAlarmActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val fullScreen = PendingIntent.getActivity(context, 901, open,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val notification = Notification.Builder(context, channelId)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle("Muse · Morning alarm")
            .setContentText("Your alarm is ringing")
            .setCategory(Notification.CATEGORY_ALARM)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setAutoCancel(false)
            .setFullScreenIntent(fullScreen, true)
            .setContentIntent(fullScreen)
            .setPriority(Notification.PRIORITY_MAX)
            .build()
        manager.notify(902, notification)
    }
}

class MuseAlarmActivity : Activity() {
    private var ringtone: Ringtone? = null
    private var clockPulse: ValueAnimator? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or
            WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)
        window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.BLACK))
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(36, 36, 36, 36)
            background = android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TL_BR,
                intArrayOf(android.graphics.Color.rgb(8, 10, 14), android.graphics.Color.rgb(25, 22, 20))
            )
        }
        root.addView(TextView(this).apply {
            text = "GOOD MORNING"
            textSize = 13f
            letterSpacing = .24f
            setTextColor(0xFFFFA45C.toInt())
            gravity = Gravity.CENTER
        })
        val alarmClock = TextView(this).apply {
            text = java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault()).format(java.util.Date())
            textSize = 88f
            typeface = android.graphics.Typeface.create("sans-serif-thin", 0)
            setTextColor(0xFFF4F0E9.toInt())
            gravity = Gravity.CENTER
            letterSpacing = -.06f
            setLayerType(android.view.View.LAYER_TYPE_SOFTWARE, null)
            paint.shader = android.graphics.LinearGradient(0f, 0f, 0f, 112f,
                intArrayOf(0xFFFFFFFF.toInt(), 0xFFBBC8D8.toInt(), 0xFFF8F9FC.toInt()),
                null, android.graphics.Shader.TileMode.CLAMP)
            setShadowLayer(24f, 0f, 0f, 0x665D80B0)
            setPadding(0, 20, 0, 34)
        }
        root.addView(alarmClock)
        clockPulse = ValueAnimator.ofFloat(.97f, 1f).apply {
            duration = 2200L
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            addUpdateListener {
                val value = it.animatedValue as Float
                alarmClock.alpha = value
                alarmClock.scaleX = .998f + (value - .97f) * .1f
                alarmClock.scaleY = alarmClock.scaleX
            }
            start()
        }
        fun action(label: String, click: () -> Unit) {
            root.addView(Button(this).apply {
                text = label
                isAllCaps = false
                textSize = 16f
                setTextColor(0xFFF4F0E9.toInt())
                background = android.graphics.drawable.GradientDrawable(
                    android.graphics.drawable.GradientDrawable.Orientation.TL_BR,
                    intArrayOf(0x443B414A, 0x22212630)
                ).apply {
                    cornerRadius = 28f
                    setStroke(1, 0x55FFFFFF)
                }
                elevation = 6f
                setOnClickListener { click() }
            }, LinearLayout.LayoutParams(-1, 58).apply { topMargin = 10 })
        }
        action("Snooze · 5 minutes") {
            stopSound()
            getSystemService(NotificationManager::class.java).cancel(902)
            MuseAlarm.snooze(this)
            finish()
        }
        action("Dismiss") {
            stopSound()
            getSystemService(NotificationManager::class.java).cancel(902)
            finish()
        }
        setContentView(root)
        playSound()
    }

    private fun playSound() {
        val defaultUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
        val selectedUri = MuseAlarm.sound(this)?.let { android.net.Uri.parse(it) } ?: defaultUri
        ringtone = try { RingtoneManager.getRingtone(this, selectedUri) } catch (_: Exception) { null }
            ?: RingtoneManager.getRingtone(this, defaultUri)
        ringtone?.apply {
            if (Build.VERSION.SDK_INT >= 28) isLooping = true
            play()
        }
    }

    private fun stopSound() {
        ringtone?.stop()
        ringtone = null
    }

    override fun onDestroy() {
        clockPulse?.cancel()
        clockPulse = null
        stopSound()
        super.onDestroy()
    }
}

class MuseAlarmBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action == Intent.ACTION_BOOT_COMPLETED) MuseAlarm.schedule(context)
    }
}
