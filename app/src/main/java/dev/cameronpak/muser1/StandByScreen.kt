package dev.cameronpak.muser1

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.text.format.DateFormat
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.util.Calendar

/**
 * StandBy mode screen - looks like Apple's iPhone StandBy mode.
 * Shows a clock and Home Assistant controls.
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
    private val accent = Color.rgb(255, 139, 66)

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

    private val clockContainer = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        addView(clockText)
        addView(dateText)
    }

    private val mainLayout = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER
    }

    private val clockWrapper = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        weightSum = 1f
        addView(clockContainer, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
    }

    private val haWrapper = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_VERTICAL
        weightSum = 1f
        addView(haTitle, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        addView(haScrollView, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        addView(signInPrompt, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
    }

    private var clockRunnable: Runnable? = null

    init {
        setBackgroundColor(background)
        contentDescription = "StandBy mode. Tap to return to Muse."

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
        clockText.text = String.format("%d:%02d", displayHour, minute)
        // Add AM/PM indicator
        clockText.text = String.format("%d:%02d %s", displayHour, minute, amPm)

        val dayOfWeek = DateFormat.format("EEEE", cal).toString()
        val month = DateFormat.format("MMMM", cal).toString()
        val day = cal.get(Calendar.DAY_OF_MONTH)
        dateText.text = "$dayOfWeek, $month $day"
    }

    private fun startClock() {
        clockRunnable = object : Runnable {
            override fun run() {
                updateClock()
                postDelayed(this, 1000)
            }
        }
        post(clockRunnable)
    }

    fun updateHaUI() {
        haContainer.removeAllViews()
        if (homeAssistant.isSignedIn) {
            signInPrompt.visibility = View.GONE
            haTitle.visibility = View.VISIBLE
            haScrollView.visibility = View.VISIBLE

            homeAssistant.getStates { entities ->
                post {
                    haContainer.removeAllViews()
                    entities.take(8).forEach { entity ->
                        val row = LinearLayout(context).apply {
                            orientation = LinearLayout.HORIZONTAL
                            gravity = Gravity.CENTER_VERTICAL
                            setPadding(16, 12, 16, 12)
                            setOnClickListener {
                                if (entity.isOn) onToggleEntity(entity.id)
                                else onToggleEntity(entity.id)
                            }
                        }
                        val icon = TextView(context).apply {
                            text = entity.icon
                            textSize = 20f
                            setPadding(0, 0, 12, 0)
                        }
                        val name = TextView(context).apply {
                            text = entity.name
                            textSize = 14f
                            setTextColor(cream)
                            typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
                            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                        }
                        val state = TextView(context).apply {
                            text = if (entity.isOn) "On" else "Off"
                            textSize = 12f
                            setTextColor(if (entity.isOn) orange else muted)
                            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                        }
                        row.addView(icon)
                        row.addView(name)
                        row.addView(state)
                        haContainer.addView(row)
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
                            setPadding(16, 16, 16, 8)
                        }
                        haContainer.addView(sceneTitle)
                        scenes.take(4).forEach { scene ->
                            val row = LinearLayout(context).apply {
                                orientation = LinearLayout.HORIZONTAL
                                gravity = Gravity.CENTER_VERTICAL
                                setPadding(16, 12, 16, 12)
                                setOnClickListener { onTriggerScene(scene.id) }
                            }
                            val icon = TextView(context).apply {
                                text = "🎬"
                                textSize = 20f
                                setPadding(0, 0, 12, 0)
                            }
                            val name = TextView(context).apply {
                                text = scene.name
                                textSize = 14f
                                setTextColor(cream)
                                typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
                            }
                            row.addView(icon)
                            row.addView(name)
                            haContainer.addView(row)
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

    fun stopClock() {
        clockRunnable?.let { removeCallbacks(it) }
    }

    override fun onDetachedFromWindow() {
        stopClock()
        super.onDetachedFromWindow()
    }
}