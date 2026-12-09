package dev.cameronpak.muser1

import android.content.Context
import android.animation.ValueAnimator
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.animation.DecelerateInterpolator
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
    private var clockAnimator: ValueAnimator? = null

    private val clockText = TextView(context).apply {
        textSize = 86f
        setTextColor(cream)
        typeface = Typeface.create("sans-serif-thin", Typeface.NORMAL)
        gravity = Gravity.CENTER
        includeFontPadding = false
        letterSpacing = -.075f
        setLayerType(View.LAYER_TYPE_SOFTWARE, null)
        paint.shader = android.graphics.LinearGradient(0f, 0f, 0f, dp(112).toFloat(),
            intArrayOf(Color.rgb(255, 255, 255), Color.rgb(190, 202, 220), Color.rgb(248, 249, 252)),
            null, android.graphics.Shader.TileMode.CLAMP)
        setShadowLayer(dp(22).toFloat(), 0f, 0f, Color.argb(100, 205, 222, 255))
    }

    private val dateText = TextView(context).apply {
        textSize = 17f
        setTextColor(muted)
        typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
        gravity = Gravity.CENTER
    }

    private val wakeWordButton = quickButton("MIC OFF") { onToggleWakeWord() }
    private val dimButton = quickButton("DIM") { onDimScreen() }
    private val alarmButton = quickButton("ALARM") { onAlarmSettings() }

    private val quickControls = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER
        addView(wakeWordButton, LinearLayout.LayoutParams(0, dp(40), 1f).apply { marginEnd = dp(6) })
        addView(dimButton, LinearLayout.LayoutParams(0, dp(40), 1f).apply { marginEnd = dp(6) })
        addView(alarmButton, LinearLayout.LayoutParams(0, dp(40), 1f))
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
        ).apply { topMargin = dp(8) })
        addView(quickControls, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(44)
        ).apply { topMargin = dp(24) })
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
        clockAnimator = ValueAnimator.ofFloat(0.96f, 1.0f).apply {
            duration = 2600L
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            addUpdateListener {
                val value = it.animatedValue as Float
                clockText.alpha = value
                clockText.scaleX = 0.998f + (value - 0.96f) * .12f
                clockText.scaleY = clockText.scaleX
            }
            start()
        }
        handler.postDelayed(clockRunnable, 30_000L)
        updateHaUI()
        handler.postDelayed(refreshRunnable, 2_500L)
    }

    fun setWakeWordEnabled(enabled: Boolean) {
        wakeWordButton.text = if (enabled) "MIC ON · PRIVATE" else "MIC OFF"
        wakeWordButton.setTextColor(if (enabled) Color.rgb(255, 177, 112) else cream)
    }

    private fun quickButton(label: String, action: () -> Unit) = TextView(context).apply {
        text = label
        textSize = 10f
        letterSpacing = .06f
        gravity = Gravity.CENTER
        setTextColor(cream)
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        background = glassBackground(0.22f, 18f)
        isClickable = true
        isFocusable = true
        setOnClickListener {
            animate().scaleX(.96f).scaleY(.96f).setDuration(80).withEndAction {
                animate().scaleX(1f).scaleY(1f).setDuration(150).start()
                action()
            }.start()
        }
    }

    private fun updateClock() {
        val now = Calendar.getInstance()
        clockText.text = DateFormat.getTimeFormat(context).format(now.time)
        dateText.text = DateFormat.format("EEEE, MMMM d", now).toString()
    }

    fun updateHaUI() {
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
        clockAnimator?.cancel()
        clockAnimator = null
        requestGeneration++
    }

    override fun onDetachedFromWindow() {
        stopClock()
        super.onDetachedFromWindow()
    }
}
