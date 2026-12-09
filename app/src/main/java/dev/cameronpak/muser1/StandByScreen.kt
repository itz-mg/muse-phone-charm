package dev.cameronpak.muser1

import android.content.Context
import android.animation.ValueAnimator
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.LinearGradient
import android.graphics.Path
import android.graphics.Shader
import android.view.animation.DecelerateInterpolator
import kotlin.math.cos
import kotlin.math.sin
import android.os.Handler
import android.os.Looper
import android.text.format.DateFormat
import android.view.Gravity
import android.view.View
import android.widget.*
import java.util.Calendar

/**
 * StandBy mode: a quiet clock beside a configurable, state-synchronised
 * Home Assistant dashboard.
 */
class StandByScreen(
    context: Context,
    private val homeAssistant: HomeAssistant,
    private val onExitStandby: () -> Unit,
    private val onHaSignIn: () -> Unit,
    private val onControlEntity: (String, Boolean?) -> Unit,
    private val onManageEntities: () -> Unit,
    private val onToggleWakeWord: () -> Unit,
    private val onDimScreen: () -> Unit,
    private val onAlarmSettings: () -> Unit
) : FrameLayout(context) {

    private val cream = Color.rgb(244, 242, 238)
    private val muted = Color.rgb(151, 154, 160)
    private val orange = Color.rgb(255, 159, 67)
    private val handler = Handler(Looper.getMainLooper())
    private var requestGeneration = 0
    private var refreshInFlight = false
    private var refreshAgain = false
    private var knownEntities: List<HomeAssistantEntity> = emptyList()
    private val pendingEntities = mutableSetOf<String>()
    private val lastDisplayedStates = mutableMapOf<String, Boolean>()
    private var lastRenderedSignature: List<String> = emptyList()
    private val clockText = LiquidGlassClockView(context)

    private val dateText = TextView(context).apply {
        textSize = 17f
        setTextColor(muted)
        typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
        gravity = Gravity.CENTER
    }

    private val contextText = TextView(context).apply {
        textSize = 11f
        setTextColor(Color.rgb(181, 187, 198))
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        gravity = Gravity.CENTER
        letterSpacing = .025f
        maxLines = 1
        ellipsize = android.text.TextUtils.TruncateAt.END
        alpha = .86f
    }

    private val wakeWordButton = StandbyIconButton(context, StandbyIcon.MIC, "Wake word microphone off") { onToggleWakeWord() }
    private val dimButton = StandbyIconButton(context, StandbyIcon.DIM, "Dim screen") { onDimScreen() }
    private val alarmButton = StandbyIconButton(context, StandbyIcon.ALARM, "Morning alarm settings") { onAlarmSettings() }

    private val quickControls = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER
        addView(wakeWordButton, LinearLayout.LayoutParams(dp(52), dp(48)).apply { marginEnd = dp(12) })
        addView(dimButton, LinearLayout.LayoutParams(dp(52), dp(48)).apply { marginEnd = dp(12) })
        addView(alarmButton, LinearLayout.LayoutParams(dp(52), dp(48)))
    }

    private val clockCaption = TextView(context).apply {
        text = "MUSE PHONE"
        textSize = 10f
        letterSpacing = .24f
        setTextColor(Color.rgb(112, 115, 121))
        gravity = Gravity.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }

    private val haTitle = TextView(context).apply {
        text = "Home"
        textSize = 25f
        setTextColor(cream)
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        gravity = Gravity.CENTER_VERTICAL
    }

    private val manageButton = TextView(context).apply {
        text = "Edit"
        textSize = 13f
        setTextColor(Color.rgb(224, 229, 236))
        gravity = Gravity.CENTER
        setPadding(dp(16), dp(8), dp(16), dp(8))
        background = glassBackground(0.18f, 18f)
        isClickable = true
        isFocusable = true
        setOnClickListener { onManageEntities() }
    }

    private val haHeader = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        addView(haTitle, LinearLayout.LayoutParams(0, dp(48), 1f))
        addView(manageButton, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, dp(38)
        ))
    }

    private val haContainer = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.TOP
        setPadding(0, dp(8), 0, dp(12))
    }

    private val haScrollView = ScrollView(context).apply {
        isVerticalScrollBarEnabled = false
        overScrollMode = View.OVER_SCROLL_NEVER
        clipToPadding = false
        addView(haContainer)
    }

    private val infoText = TextView(context).apply {
        textSize = 14f
        setTextColor(muted)
        typeface = Typeface.create("sans-serif", Typeface.NORMAL)
        gravity = Gravity.CENTER
        setPadding(dp(20), dp(20), dp(20), dp(20))
        visibility = View.GONE
    }

    private val signInPrompt = TextView(context).apply {
        text = "Connect Home Assistant"
        textSize = 14f
        setTextColor(orange)
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        gravity = Gravity.CENTER
        setPadding(dp(18), dp(14), dp(18), dp(14))
        background = glassBackground(0.16f, 18f)
        isClickable = true
        isFocusable = true
        setOnClickListener { onHaSignIn() }
    }

    private val clockWrapper = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        addView(clockCaption)
        addView(clockText, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(8) })
        addView(dateText, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(4) })
        addView(contextText, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(10) })
        addView(quickControls, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(48)
        ).apply { topMargin = dp(22) })
    }

    private val haWrapper = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(18), dp(16), dp(18), dp(16))
        background = glassBackground(0.12f, 28f)
        addView(haHeader)
        addView(haScrollView, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
        ))
        addView(infoText)
        addView(signInPrompt, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(8) })
    }

    private val mainLayout = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER
        setPadding(dp(24), dp(20), dp(24), dp(20))
        addView(clockWrapper, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f))
        addView(haWrapper, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1.05f).apply {
            setMargins(dp(18), dp(4), dp(4), dp(4))
        })
    }

    private val clockRunnable = object : Runnable {
        override fun run() {
            updateClock()
            handler.postDelayed(this, 30_000L)
        }
    }

    private val refreshRunnable = object : Runnable {
        override fun run() {
            if (isAttachedToWindow && homeAssistant.isSignedIn) updateHaUI()
            handler.postDelayed(this, 2_500L)
        }
    }

    init {
        setBackgroundColor(Color.rgb(7, 9, 12))
        contentDescription = "StandBy mode. Tap the clock area to return to Muse."
        clockWrapper.setOnClickListener { onExitStandby() }
        addView(mainLayout, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        updateClock()
        handler.postDelayed(clockRunnable, 30_000L)
        updateHaUI()
        handler.postDelayed(refreshRunnable, 2_500L)
    }

    fun setWakeWordEnabled(enabled: Boolean) {
        wakeWordButton.setMicrophoneEnabled(enabled)
    }

    private fun updateClock() {
        val now = Calendar.getInstance()
        clockText.setTime(DateFormat.getTimeFormat(context).format(now.time))
        dateText.text = DateFormat.format("EEEE, MMMM d", now).toString()
        val greeting = when (now.get(Calendar.HOUR_OF_DAY)) {
            in 5..11 -> "Good morning"
            in 12..16 -> "Good afternoon"
            in 17..21 -> "Good evening"
            else -> "Rest easy"
        }
        val alarmContext = if (MuseAlarm.enabled(context)) {
            "Alarm set · %02d:%02d".format(MuseAlarm.hour(context), MuseAlarm.minute(context))
        } else {
            "Your space is ready"
        }
        contextText.text = if (homeAssistant.isSignedIn) {
            "$greeting  ·  Home Assistant linked  ·  $alarmContext"
        } else {
            "$greeting  ·  $alarmContext"
        }
    }

    fun updateHaUI() {
        updateClock()
        if (!homeAssistant.isSignedIn) {
            requestGeneration++
            refreshInFlight = false
            refreshAgain = false
            haHeader.visibility = View.GONE
            haScrollView.visibility = View.GONE
            infoText.visibility = View.GONE
            signInPrompt.visibility = View.VISIBLE
            return
        }

        haHeader.visibility = View.VISIBLE
        haScrollView.visibility = View.VISIBLE
        signInPrompt.visibility = View.GONE
        if (refreshInFlight) {
            refreshAgain = true
            return
        }
        refreshInFlight = true
        val generation = ++requestGeneration
        homeAssistant.getStates { result ->
            post {
                if (generation != requestGeneration || !isAttachedToWindow) return@post
                refreshInFlight = false
                result.fold(
                    onSuccess = { entities ->
                        knownEntities = entities
                        val selected = homeAssistant.selectedEntityIds
                        val visible = entities.filter { it.id in selected }
                        renderEntities(visible)
                        if (selected.isEmpty()) {
                            showInfo("Choose the Home Assistant devices and automations you want here.")
                        } else if (visible.isEmpty()) {
                            showInfo("Your selected entities are not currently available.")
                        } else {
                            infoText.visibility = View.GONE
                        }
                    },
                    onFailure = { error ->
                        if (knownEntities.isEmpty()) {
                            showInfo("Can't reach Home Assistant. Check the connection and token, then tap Edit to retry.")
                        } else {
                            showInfo("Connection interrupted · showing the last confirmed states")
                        }
                    }
                )
                if (refreshAgain) {
                    refreshAgain = false
                    postDelayed({ updateHaUI() }, 160)
                }
            }
        }
    }

    private fun renderEntities(entities: List<HomeAssistantEntity>) {
        val signature = entities.map {
            "${it.id}|${it.name}|${it.state}|${pendingEntities.contains(it.id)}"
        }
        if (signature == lastRenderedSignature) return
        val previousScroll = haScrollView.scrollY
        lastRenderedSignature = signature
        haContainer.removeAllViews()
        entities.forEach { entity ->
            haContainer.addView(createEntityCard(entity))
        }
        haScrollView.post { haScrollView.scrollTo(0, previousScroll) }
    }

    private fun showInfo(value: String) {
        infoText.text = value
        infoText.visibility = View.VISIBLE
    }

    fun commandFinished(entityId: String, succeeded: Boolean) {
        pendingEntities.remove(entityId)
        // Re-enable controls using the last confirmed state before starting
        // another read. A failed refresh must never leave a control stuck.
        renderEntities(knownEntities.filter { it.id in homeAssistant.selectedEntityIds })
        if (!succeeded) {
            infoText.text = "Couldn't control that device. Check Home Assistant permissions."
            infoText.visibility = View.VISIBLE
        }
        // Never paint an assumed state: immediately read the real HA state again.
        updateHaUI()
    }

    private fun createEntityCard(entity: HomeAssistantEntity): View {
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = glassBackground(0.20f, 21f)
            elevation = dp(3).toFloat()
            isClickable = true
            isFocusable = true
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(76)
            ).apply {
                setMargins(dp(2), dp(5), dp(2), dp(5))
            }
        }

        val icon = TextView(context).apply {
            text = entity.icon
            textSize = 23f
            gravity = Gravity.CENTER
            setTextColor(if (entity.desiredOn) orange else Color.rgb(193, 198, 205))
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.argb(58, 255, 255, 255), Color.argb(20, 255, 255, 255))
            ).apply {
                cornerRadius = dp(15).toFloat()
                setStroke(dp(1), Color.argb(36, 255, 255, 255))
            }
            layoutParams = LinearLayout.LayoutParams(dp(46), dp(46)).apply {
                marginEnd = dp(12)
            }
        }
        card.addView(icon)

        val labels = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f)
        }
        val name = TextView(context).apply {
            text = entity.name
            textSize = 14f
            setTextColor(cream)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        val state = TextView(context).apply {
            text = if (pendingEntities.contains(entity.id)) "Updating…" else entity.displayState
            textSize = 11f
            setTextColor(if (entity.desiredOn) orange else muted)
            typeface = Typeface.create("sans-serif", Typeface.NORMAL)
            maxLines = 1
            setPadding(0, dp(3), 0, 0)
        }
        labels.addView(name)
        labels.addView(state)
        card.addView(labels)

        if (entity.hasSwitch) {
            val previousState = lastDisplayedStates.put(entity.id, entity.desiredOn)
            val animateConfirmedChange = previousState != null && previousState != entity.desiredOn
            val control = GlassToggle(
                context,
                entity.desiredOn,
                animateConfirmedChange,
                !pendingEntities.contains(entity.id) && entity.state !in setOf("unavailable", "unknown"),
                entity.name
            ) { checked ->
                if (pendingEntities.add(entity.id)) {
                    onControlEntity(entity.id, checked)
                    updateHaUIAfterCommandPending()
                }
            }
            card.addView(control)
            if (entity.domain == "automation") {
                val runButton = TextView(context).apply {
                    text = "RUN"
                    textSize = 10f
                    letterSpacing = .08f
                    setTextColor(orange)
                    gravity = Gravity.CENTER
                    setPadding(dp(11), dp(8), dp(11), dp(8))
                    background = glassBackground(0.25f, 14f)
                    isEnabled = !pendingEntities.contains(entity.id)
                    setOnClickListener { runEntity(entity) }
                }
                card.addView(runButton)
            }
        } else {
            val runButton = TextView(context).apply {
                text = if (pendingEntities.contains(entity.id)) "…" else "RUN"
                textSize = 10f
                letterSpacing = .08f
                setTextColor(orange)
                gravity = Gravity.CENTER
                setPadding(dp(13), dp(8), dp(13), dp(8))
                background = glassBackground(0.25f, 14f)
                isEnabled = !pendingEntities.contains(entity.id)
                setOnClickListener { runEntity(entity) }
            }
            card.addView(runButton)
            card.setOnClickListener { runEntity(entity) }
        }
        card.alpha = 0f
        card.translationY = dp(8).toFloat()
        card.animate().alpha(1f).translationY(0f)
            .setStartDelay((haContainer.childCount * 32L).coerceAtMost(180L))
            .setDuration(280L).start()
        return card
    }

    private fun runEntity(entity: HomeAssistantEntity) {
        if (pendingEntities.add(entity.id)) {
            onControlEntity(entity.id, null)
            updateHaUIAfterCommandPending()
        }
    }

    private fun updateHaUIAfterCommandPending() {
        // A short immediate refresh keeps the rest of the dashboard current;
        // the command completion triggers another authoritative read.
        postDelayed({ updateHaUI() }, 350)
    }

    /** A compact iOS-inspired toggle drawn natively for the glass dashboard. */
    private inner class GlassToggle(
        context: Context,
        initialState: Boolean,
        animateConfirmedChange: Boolean,
        enabled: Boolean,
        entityName: String,
        private val onChanged: (Boolean) -> Unit
    ) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private var checked = initialState
        private var progress = if (animateConfirmedChange) {
            if (initialState) 0f else 1f
        } else if (initialState) 1f else 0f
        private val track = RectF()

        init {
            isEnabled = enabled
            alpha = if (enabled) 1f else .48f
            isClickable = true
            isFocusable = true
            contentDescription = "$entityName, ${if (initialState) "on" else "off"}. Double-tap to change."
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
            layoutParams = LinearLayout.LayoutParams(dp(54), dp(32))
            if (animateConfirmedChange) animateToConfirmedState()
            setOnClickListener {
                if (!isEnabled) return@setOnClickListener
                isEnabled = false
                alpha = .5f
                contentDescription = "$entityName, updating"
                // Keep the thumb on the last server-confirmed value until HA
                // reports the new state. This deliberately avoids optimistic UI.
                onChanged(!checked)
            }
        }

        private fun animateToConfirmedState() {
            post {
                ValueAnimator.ofFloat(progress, if (checked) 1f else 0f).apply {
                    duration = 220
                    interpolator = DecelerateInterpolator()
                    addUpdateListener {
                        progress = it.animatedValue as Float
                        invalidate()
                    }
                    start()
                }
            }
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val h = height.toFloat()
            val w = width.toFloat()
            val inset = dp(1).toFloat()
            track.set(inset, inset, w - inset, h - inset)
            paint.color = if (checked) Color.argb(235, 255, 159, 67) else Color.argb(150, 116, 121, 130)
            canvas.drawRoundRect(track, h / 2f, h / 2f, paint)
            paint.color = Color.argb(65, 255, 255, 255)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = dp(1).toFloat()
            canvas.drawRoundRect(track, h / 2f, h / 2f, paint)
            paint.style = Paint.Style.FILL
            val radius = h * .36f
            val left = h / 2f
            val right = w - h / 2f
            val cx = left + (right - left) * progress
            paint.color = Color.rgb(250, 250, 249)
            paint.setShadowLayer(dp(2).toFloat(), 0f, dp(1).toFloat(), Color.argb(90, 0, 0, 0))
            canvas.drawCircle(cx, h / 2f, radius, paint)
            paint.clearShadowLayer()
        }
    }

    private fun glassBackground(opacity: Float, radiusDp: Float): GradientDrawable {
        val alpha = (255 * opacity).toInt().coerceIn(0, 255)
        return GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(
                Color.argb(alpha, 55, 60, 69),
                Color.argb((alpha * .68f).toInt(), 25, 29, 36)
            )
        ).apply {
            cornerRadius = dp(radiusDp.toInt()).toFloat()
            setStroke(dp(1), Color.argb(48, 255, 255, 255))
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    fun stopClock() {
        handler.removeCallbacks(clockRunnable)
        handler.removeCallbacks(refreshRunnable)
        clockText.stopAnimation()
        requestGeneration++
    }

    override fun onDetachedFromWindow() {
        stopClock()
        super.onDetachedFromWindow()
    }
}


private enum class StandbyIcon { MIC, DIM, ALARM }

/** A compact, accessible glass icon control for the StandBy dock. */
private class StandbyIconButton(
    context: Context,
    private val icon: StandbyIcon,
    initialDescription: String,
    private val action: () -> Unit
) : View(context) {
    private val density = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var micEnabled = false

    init {
        contentDescription = initialDescription
        isClickable = true
        isFocusable = true
        setOnClickListener {
            animate().cancel()
            animate().scaleX(.91f).scaleY(.91f).setDuration(85L).withEndAction {
                animate().scaleX(1f).scaleY(1f).setDuration(190L)
                    .setInterpolator(android.view.animation.OvershootInterpolator(1.35f)).start()
                action()
            }.start()
        }
    }

    fun setMicrophoneEnabled(enabled: Boolean) {
        micEnabled = enabled
        contentDescription = if (enabled) "Turn off wake word microphone" else "Turn on wake word microphone"
        invalidate()
    }

    private fun dp(value: Float) = value * density

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val rect = RectF(dp(1f), dp(1f), width - dp(1f), height - dp(1f))
        paint.style = Paint.Style.FILL
        paint.shader = LinearGradient(rect.left, rect.top, rect.right, rect.bottom,
            intArrayOf(
                if (isPressed) Color.argb(100, 255, 255, 255) else Color.argb(66, 255, 255, 255),
                Color.argb(24, 145, 158, 180),
                Color.argb(40, 255, 255, 255)
            ), null, Shader.TileMode.CLAMP)
        canvas.drawRoundRect(rect, dp(17f), dp(17f), paint)
        paint.shader = null
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = dp(1f)
        paint.color = Color.argb(72, 255, 255, 255)
        canvas.drawRoundRect(rect, dp(17f), dp(17f), paint)
        paint.style = Paint.Style.FILL
        paint.color = if (icon == StandbyIcon.MIC && micEnabled) Color.rgb(255, 177, 112)
            else Color.rgb(238, 241, 247)
        paint.strokeWidth = dp(1.8f)
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeJoin = Paint.Join.ROUND
        val cx = width / 2f
        val cy = height / 2f
        when (icon) {
            StandbyIcon.MIC -> {
                val mic = RectF(cx - dp(4.5f), cy - dp(11f), cx + dp(4.5f), cy + dp(4f))
                canvas.drawRoundRect(mic, dp(5f), dp(5f), paint)
                paint.style = Paint.Style.STROKE
                canvas.drawArc(cx - dp(9f), cy - dp(4f), cx + dp(9f), cy + dp(12f),
                    0f, 180f, false, paint)
                canvas.drawLine(cx, cy + dp(12f), cx, cy + dp(16f), paint)
                canvas.drawLine(cx - dp(5f), cy + dp(16f), cx + dp(5f), cy + dp(16f), paint)
                if (!micEnabled) {
                    paint.color = Color.rgb(190, 196, 207)
                    paint.strokeWidth = dp(2.2f)
                    canvas.drawLine(cx - dp(12f), cy - dp(13f), cx + dp(12f), cy + dp(13f), paint)
                }
            }
            StandbyIcon.DIM -> {
                paint.style = Paint.Style.STROKE
                canvas.drawCircle(cx, cy, dp(6f), paint)
                for (i in 0 until 8) {
                    val angle = Math.PI * i / 4.0
                    val x1 = cx + kotlin.math.cos(angle).toFloat() * dp(10f)
                    val y1 = cy + kotlin.math.sin(angle).toFloat() * dp(10f)
                    val x2 = cx + kotlin.math.cos(angle).toFloat() * dp(14f)
                    val y2 = cy + kotlin.math.sin(angle).toFloat() * dp(14f)
                    canvas.drawLine(x1, y1, x2, y2, paint)
                }
            }
            StandbyIcon.ALARM -> {
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = dp(1.8f)
                canvas.drawCircle(cx, cy + dp(1f), dp(9f), paint)
                canvas.drawLine(cx, cy + dp(1f), cx, cy - dp(5f), paint)
                canvas.drawLine(cx, cy + dp(1f), cx + dp(5f), cy + dp(4f), paint)
                canvas.drawArc(cx - dp(13f), cy - dp(14f), cx - dp(3f), cy - dp(5f),
                    205f, 125f, false, paint)
                canvas.drawArc(cx + dp(3f), cy - dp(14f), cx + dp(13f), cy - dp(5f),
                    210f, 125f, false, paint)
                paint.style = Paint.Style.FILL
                canvas.drawCircle(cx, cy - dp(11f), dp(1.5f), paint)
            }
        }
    }
}

/**
 * A real text-rendered glass clock: translucent multi-stop lettering, bright
 * refractive edge, soft bloom and a slowly travelling specular highlight.
 */
private class LiquidGlassClockView(context: Context) : View(context) {
    private val density = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val outline = Paint(Paint.ANTI_ALIAS_FLAG)
    private val textPath = Path()
    private var timeText = ""
    private var sweep = 0f
    private var breath = 0f
    private var animator: ValueAnimator? = null

    init {
        setLayerType(View.LAYER_TYPE_SOFTWARE, null)
        contentDescription = "Liquid glass clock"
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
    }

    private fun dp(value: Float) = value * density
    private fun sp(value: Float) = value * resources.displayMetrics.scaledDensity

    fun setTime(value: String) {
        if (timeText == value) return
        timeText = value
        contentDescription = "Current time, $value"
        invalidate()
    }

    fun stopAnimation() {
        animator?.cancel()
        animator = null
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (animator?.isRunning == true) return
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 7200L
            repeatCount = ValueAnimator.INFINITE
            addUpdateListener {
                val value = it.animatedValue as Float
                sweep = value
                breath = (sin(value * Math.PI * 2.0) * .5 + .5).toFloat()
                invalidate()
            }
            start()
        }
    }

    override fun onDetachedFromWindow() {
        stopAnimation()
        super.onDetachedFromWindow()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val desiredHeight = dp(116f).toInt()
        val measuredWidth = MeasureSpec.getSize(widthMeasureSpec)
        val measuredHeight = when (MeasureSpec.getMode(heightMeasureSpec)) {
            MeasureSpec.EXACTLY -> MeasureSpec.getSize(heightMeasureSpec)
            MeasureSpec.AT_MOST -> minOf(desiredHeight, MeasureSpec.getSize(heightMeasureSpec))
            else -> desiredHeight
        }
        setMeasuredDimension(measuredWidth, measuredHeight)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (timeText.isEmpty()) return
        val textSize = sp(84f)
        paint.reset()
        paint.isAntiAlias = true
        paint.typeface = Typeface.create("sans-serif-thin", Typeface.NORMAL)
        paint.textSize = textSize
        paint.textAlign = Paint.Align.CENTER
        paint.textScaleX = .985f
        val metrics = paint.fontMetrics
        val baseline = height / 2f - (metrics.ascent + metrics.descent) / 2f + dp(1.4f) * (breath - .5f)
        val centerX = width / 2f
        val measured = paint.measureText(timeText)
        val left = centerX - measured / 2f
        val top = baseline + metrics.ascent
        val bottom = baseline + metrics.descent

        canvas.save()
        canvas.translate(0f, dp(1.2f) * (breath - .5f))

        paint.style = Paint.Style.FILL
        paint.color = Color.WHITE
        paint.setShadowLayer(dp(19f), 0f, dp(4f), Color.argb(72 + (breath * 28).toInt(), 176, 205, 255))
        canvas.drawText(timeText, centerX, baseline, paint)
        paint.clearShadowLayer()
        paint.shader = LinearGradient(0f, top, 0f, bottom,
            intArrayOf(
                Color.argb(252, 255, 255, 255),
                Color.argb(224, 225, 235, 248),
                Color.argb(198, 169, 187, 211),
                Color.argb(246, 250, 252, 255)
            ), floatArrayOf(0f, .32f, .72f, 1f), Shader.TileMode.CLAMP)
        canvas.drawText(timeText, centerX, baseline, paint)
        paint.shader = null

        textPath.rewind()
        paint.getTextPath(timeText, 0, timeText.length, left, baseline, textPath)
        outline.reset()
        outline.isAntiAlias = true
        outline.style = Paint.Style.STROKE
        outline.strokeWidth = dp(.75f)
        outline.color = Color.argb(118, 255, 255, 255)
        canvas.drawPath(textPath, outline)

        canvas.save()
        canvas.clipPath(textPath)
        paint.shader = LinearGradient(
            left + measured * (sweep - .24f), top,
            left + measured * (sweep + .10f), bottom,
            intArrayOf(
                Color.TRANSPARENT,
                Color.argb(0, 255, 255, 255),
                Color.argb(88, 255, 255, 255),
                Color.argb(18, 220, 236, 255),
                Color.TRANSPARENT
            ), floatArrayOf(0f, .28f, .5f, .72f, 1f), Shader.TileMode.CLAMP
        )
        paint.style = Paint.Style.FILL
        canvas.drawRect(left, top, left + measured, bottom, paint)
        paint.shader = null
        canvas.restore()

        paint.color = Color.argb(58, 255, 255, 255)
        paint.style = Paint.Style.FILL
        canvas.drawText(timeText, centerX, baseline - dp(1.1f), paint)
        canvas.restore()
    }
}
