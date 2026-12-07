package dev.cameronpak.muser1

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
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
    private val onManageEntities: () -> Unit
) : FrameLayout(context) {

    private val cream = Color.rgb(244, 242, 238)
    private val muted = Color.rgb(151, 154, 160)
    private val orange = Color.rgb(255, 159, 67)
    private val handler = Handler(Looper.getMainLooper())
    private var requestGeneration = 0
    private var knownEntities: List<HomeAssistantEntity> = emptyList()
    private val pendingEntities = mutableSetOf<String>()

    private val clockText = TextView(context).apply {
        textSize = 76f
        setTextColor(cream)
        typeface = Typeface.create("sans-serif-thin", Typeface.NORMAL)
        gravity = Gravity.CENTER
        includeFontPadding = false
        letterSpacing = -.035f
    }

    private val dateText = TextView(context).apply {
        textSize = 17f
        setTextColor(muted)
        typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
        gravity = Gravity.CENTER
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

    private fun updateClock() {
        val now = Calendar.getInstance()
        clockText.text = DateFormat.getTimeFormat(context).format(now.time)
        dateText.text = DateFormat.format("EEEE, MMMM d", now).toString()
    }

    fun updateHaUI() {
        if (!homeAssistant.isSignedIn) {
            requestGeneration++
            haHeader.visibility = View.GONE
            haScrollView.visibility = View.GONE
            infoText.visibility = View.GONE
            signInPrompt.visibility = View.VISIBLE
            return
        }

        haHeader.visibility = View.VISIBLE
        haScrollView.visibility = View.VISIBLE
        signInPrompt.visibility = View.GONE
        val generation = ++requestGeneration
        homeAssistant.getStates { result ->
            post {
                if (generation != requestGeneration || !isAttachedToWindow) return@post
                result.fold(
                    onSuccess = { entities ->
                        knownEntities = entities
                        val selected = homeAssistant.selectedEntityIds
                        val availableIds = entities.mapTo(mutableSetOf()) { it.id }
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
            }
        }
    }

    private fun renderEntities(entities: List<HomeAssistantEntity>) {
        haContainer.removeAllViews()
        entities.forEach { entity ->
            haContainer.addView(createEntityCard(entity))
        }
    }

    private fun showInfo(value: String) {
        infoText.text = value
        infoText.visibility = View.VISIBLE
    }

    fun commandFinished(entityId: String, succeeded: Boolean) {
        pendingEntities.remove(entityId)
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
            val control = Switch(context).apply {
                isChecked = entity.desiredOn
                isEnabled = !pendingEntities.contains(entity.id) && entity.state != "unavailable"
                thumbTintList = ColorStateList(
                    arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                    intArrayOf(orange, Color.rgb(174, 178, 184))
                )
                trackTintList = ColorStateList(
                    arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                    intArrayOf(Color.argb(130, 255, 159, 67), Color.argb(90, 160, 164, 170))
                )
                setOnCheckedChangeListener { _, checked ->
                    if (pendingEntities.add(entity.id)) {
                        onControlEntity(entity.id, checked)
                        updateHaUIAfterCommandPending()
                    }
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
            card.setOnClickListener {
                if (!pendingEntities.contains(entity.id) && entity.state != "unavailable") {
                    pendingEntities.add(entity.id)
                    onControlEntity(entity.id, !entity.desiredOn)
                    updateHaUIAfterCommandPending()
                }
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
        requestGeneration++
    }

    override fun onDetachedFromWindow() {
        stopClock()
        super.onDetachedFromWindow()
    }
}
