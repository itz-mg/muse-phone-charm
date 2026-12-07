package dev.cameronpak.muser1

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.format.DateFormat
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.animation.AnimationUtils
import android.widget.*
import java.util.Calendar

/**
 * StandBy mode screen - Apple iPhone StandBy style.
 * Modern clock + interactive Home Assistant control cards.
 */
class StandByScreen(
    context: Context,
    private val homeAssistant: HomeAssistant,
    private val onExitStandby: () -> Unit,
    private val onHaSignIn: () -> Unit,
    private val onHaSignOut: () -> Unit,
    private val onToggleEntity: (String) -> Unit,
    private val onTriggerScene: (String) -> Unit
) : FrameLayout(context) {

    private val background = Color.rgb(5, 5, 5)
    private val cream = Color.rgb(242, 233, 221)
    private val muted = Color.rgb(120, 115, 105)
    private val orange = Color.rgb(255, 139, 66)
    private val cardBg = Color.rgb(18, 18, 18)
    private val cardHover = Color.rgb(28, 28, 28)

    private val clockText = TextView(context).apply {
        textSize = 72f
        setTextColor(cream)
        typeface = Typeface.create("sans-serif-thin", Typeface.NORMAL)
        gravity = Gravity.CENTER
    }

    private val dateText = TextView(context).apply {
        textSize = 18f
        setTextColor(muted)
        typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
        gravity = Gravity.CENTER
    }

    private val haTitle = TextView(context).apply {
        text = "Home Assistant"
        textSize = 16f
        setTextColor(muted)
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        gravity = Gravity.START
    }

    private val haContainer = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.START
    }

    private val haScrollView = ScrollView(context).apply {
        isVerticalScrollBarEnabled = false
        overScrollMode = View.OVER_SCROLL_NEVER
        addView(haContainer)
    }

    private val signInPrompt = TextView(context).apply {
        text = "Tap to sign in to Home Assistant"
        textSize = 14f
        setTextColor(orange)
        typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
        gravity = Gravity.CENTER
        setOnClickListener { onHaSignIn() }
    }

    private val clockWrapper = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        addView(clockText)
        addView(dateText)
    }

    private val haWrapper = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_VERTICAL
        addView(haTitle, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        addView(haScrollView, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        addView(signInPrompt, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
    }

    private val mainLayout = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER
    }

    private var clockHandler: Handler? = null
    private var clockRunnable: Runnable? = null

    init {
        setBackgroundColor(background)
        contentDescription = "StandBy mode. Tap anywhere to return to Muse."

        setOnClickListener { onExitStandby() }

        mainLayout.addView(clockWrapper, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f))
        mainLayout.addView(haWrapper, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f))
        addView(mainLayout, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))

        updateClock()
        startClock()
        updateHaUI()
    }

    private fun updateClock() {
        val cal = Calendar.getInstance()
        val hour = cal.get(Calendar.HOUR)
        val minute = cal.get(Calendar.MINUTE)
        val amPm = if (cal.get(Calendar.AM_PM) == Calendar.AM) "AM" else "PM"
        val displayHour = if (hour == 0) 12 else hour
        clockText.text = String.format("%d:%02d %s", displayHour, minute, amPm)

        val dayOfWeek = DateFormat.format("EEEE", cal).toString()
        val month = DateFormat.format("MMMM", cal).toString()
        val day = cal.get(Calendar.DAY_OF_MONTH)
        dateText.text = "$dayOfWeek, $month $day"
    }

    private fun startClock() {
        clockHandler = Handler(Looper.getMainLooper())
        clockRunnable = object : Runnable {
            override fun run() {
                updateClock()
                postDelayed(this, 1000)
            }
        }
        post(clockRunnable)
    }

    fun stopClock() {
        clockRunnable?.let { removeCallbacks(it) }
    }

    fun updateHaUI() {
        post {
        haContainer.removeAllViews()
        if (homeAssistant.isSignedIn) {
            signInPrompt.visibility = View.GONE
            haTitle.visibility = View.VISIBLE
            haScrollView.visibility = View.VISIBLE

            homeAssistant.getStates { entities ->
                post {
                    haContainer.removeAllViews()
                    entities.take(8).forEach { entity ->
                        val card = createEntityCard(entity)
                        haContainer.addView(card)
                    }
                }
            }

            homeAssistant.getScenes { scenes ->
                post {
                    if (scenes.isNotEmpty()) {
                        val sceneTitle = TextView(context).apply {
                            text = "Scenes"
                            textSize = 14f
                            setTextColor(muted)
                            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                            setPadding(dp(16), dp(16), dp(16), dp(8))
                        }
                        haContainer.addView(sceneTitle)
                        scenes.take(4).forEach { scene ->
                            val card = createSceneCard(scene)
                            haContainer.addView(card)
                        }
                    }
                }
            }
        } else {
            haTitle.visibility = View.GONE
            haScrollView.visibility = View.GONE
            signInPrompt.visibility = View.VISIBLE
        }
        }
    }

    private fun createEntityCard(entity: HomeAssistantEntity): View {
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = roundedBg(cardBg, dp(12).toFloat())
            elevation = dp(4).toFloat()
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                setMargins(dp(12), dp(8), dp(12), dp(8))
            }
        }

        val icon = TextView(context).apply {
            text = entity.icon
            textSize = 24f
            setPadding(0, 0, dp(12), 0)
        }
        card.addView(icon)

        val name = TextView(context).apply {
            text = entity.name
            textSize = 14f
            setTextColor(cream)
            typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        card.addView(name)

        val state = TextView(context).apply {
            text = if (entity.isOn) "On" else "Off"
            textSize = 12f
            setTextColor(if (entity.isOn) orange else muted)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            gravity = Gravity.CENTER
            setPadding(dp(12), 0, 0, 0)
        }
        card.addView(state)

        // Click listener - toggle entity
        card.setOnClickListener {
            animatePress(card)
            onToggleEntity(entity.id)
        }

        // Long press for additional actions
        card.setOnLongClickListener {
            animatePress(card)
            onToggleEntity(entity.id)
            true
        }

        return card
    }

    private fun createSceneCard(scene: HomeAssistantEntity): View {
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = roundedBg(cardBg, dp(12).toFloat())
            elevation = dp(4).toFloat()
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                setMargins(dp(12), dp(8), dp(12), dp(8))
            }
        }

        val icon = TextView(context).apply {
            text = "🎬"
            textSize = 24f
            setPadding(0, 0, dp(12), 0)
        }
        card.addView(icon)

        val name = TextView(context).apply {
            text = scene.name
            textSize = 14f
            setTextColor(cream)
            typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        card.addView(name)

        val trigger = TextView(context).apply {
            text = "Play"
            textSize = 12f
            setTextColor(orange)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            gravity = Gravity.CENTER
            setPadding(dp(12), 0, 0, 0)
        }
        card.addView(trigger)

        card.setOnClickListener {
            animatePress(card)
            onTriggerScene(scene.id)
        }

        return card
    }

    private fun animatePress(view: View) {
        view.animate()
            .scaleX(0.95f)
            .scaleY(0.95f)
            .setDuration(80)
            .withEndAction {
                view.animate()
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(80)
                    .start()
            }
            .start()
    }

    private fun roundedBg(color: Int, radius: Float): GradientDrawable {
        return GradientDrawable().apply {
            setColor(color)
            cornerRadius = radius
        }
    }

    private fun dp(value: Int): Int {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            resources.displayMetrics
        ).toInt()
    }

    override fun onDetachedFromWindow() {
        stopClock()
        super.onDetachedFromWindow()
    }
}